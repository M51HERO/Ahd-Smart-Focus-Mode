using System.Buffers;
using System.Buffers.Binary;
using System.Globalization;
using System.IO;
using System.Text.Encodings.Web;
using System.Text.Json;
using Microsoft.Data.Sqlite;

namespace Covenant;

internal enum BridgeInboundDecision
{
    Accepted,
    ReplayDetected,
    StaleSequence,
    ManifestMismatch,
    InvalidMessage
}

internal sealed record BridgePollResult(
    BridgeInboundDecision Decision, ulong ResponseSequence = 0, byte[]? CanonicalPayload = null);

internal enum CommitmentDelivery { NoManifest, Waiting, Delivered }

internal sealed partial class TaskStore
{
    private const string PhoneToPc = "phone_to_pc";
    private const int MaxBridgePayloadBytes = 48 * 1024;
    private const int MaxReplyRangesPerPairDay = 128;

    internal CommitmentDelivery GetCommitmentDelivery(DateOnly day, string? activePairId)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = """
            SELECT CASE
                WHEN NOT EXISTS (SELECT 1 FROM FrozenManifests WHERE Day = $day) THEN 0
                WHEN EXISTS (SELECT 1 FROM BridgeCommitmentReceipts WHERE Day = $day AND PairId = $pair) THEN 2
                ELSE 1 END
            """;
        command.Parameters.AddWithValue("$day", day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture));
        command.Parameters.Add("$pair", SqliteType.Blob).Value = activePairId is null ? DBNull.Value :
            Convert.FromBase64String(activePairId.Replace('-', '+').Replace('_', '/') + "==");
        return (CommitmentDelivery)Convert.ToInt32(command.ExecuteScalar(), CultureInfo.InvariantCulture);
    }

    internal static DateOnly GetBridgeDay(string zoneId, DateTimeOffset now)
    {
        var zone = GetIanaTimeZone(zoneId);
        return DateOnly.FromDateTime(TimeZoneInfo.ConvertTime(now, zone).DateTime);
    }

    private static void EnsureBridgeInboundSchema(SqliteConnection connection)
    {
        using var command = connection.CreateCommand();
        command.CommandText = """
            CREATE TABLE IF NOT EXISTS BridgeOutboundSequences (
                PairId BLOB PRIMARY KEY NOT NULL CHECK(length(PairId) = 16),
                LastSequence BLOB NOT NULL CHECK(length(LastSequence) = 8)
            );
            CREATE TABLE IF NOT EXISTS BridgeManifestReplies (
                PairId BLOB NOT NULL CHECK(length(PairId) = 16),
                FirstSequence BLOB NOT NULL CHECK(length(FirstSequence) = 8),
                LastSequence BLOB NOT NULL CHECK(length(LastSequence) = 8 AND LastSequence >= FirstSequence),
                Day TEXT NOT NULL REFERENCES FrozenManifests(Day),
                PRIMARY KEY (PairId, FirstSequence)
            );
            CREATE INDEX IF NOT EXISTS IX_BridgeManifestReplies_PairDay ON BridgeManifestReplies(PairId, Day);
            CREATE TABLE IF NOT EXISTS BridgeCommitmentReceipts (
                PairId BLOB NOT NULL,
                Day TEXT NOT NULL REFERENCES FrozenManifests(Day),
                ResponseSequence BLOB NOT NULL CHECK(length(ResponseSequence) = 8),
                ReceivedAt TEXT NOT NULL,
                PRIMARY KEY (PairId, Day)
            );
            CREATE INDEX IF NOT EXISTS IX_TaskHistory_BridgeManifestMissing
                ON TaskHistory(Detail) WHERE Action = 'bridge_manifest_missing';
            """;
        command.ExecuteNonQuery();
    }

    // Caller must authenticate and validate the wire message against the active pairing generation
    // and serialize its use against re-pairing. Use the PC clock, never a timestamp from the payload.
    internal BridgePollResult ProcessVerifiedBridgePoll(
        ReadOnlySpan<byte> authenticatedPairId, ulong sequence, ReadOnlySpan<byte> nonce,
        string zoneId, string? manifestHash, IReadOnlyList<string> requestedTaskIds, DateTimeOffset now,
        string? requestedDayId = null)
    {
        if (manifestHash is null && requestedTaskIds.Count != 0)
            return new(BridgeInboundDecision.InvalidMessage);

        DateOnly day;
        try { day = GetBridgeDay(zoneId, now); }
        catch (ArgumentException) { return new(BridgeInboundDecision.InvalidMessage); }
        var dayText = day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
        using var connection = Open();
        using var transaction = BeginBridgeWrite(connection);
        var decision = AcceptBridgeReplay(connection, transaction, authenticatedPairId, sequence, nonce, now);
        if (decision != BridgeInboundDecision.Accepted) return new(decision);

        var manifest = ReadFrozenManifest(connection, transaction, day);
        if (manifest is not null && !string.Equals(manifest.ZoneId, zoneId, StringComparison.Ordinal))
            return new(BridgeInboundDecision.ManifestMismatch);

        // Include the PC-derived date and time even across a date mismatch so the phone can
        // distinguish midnight rollover from clock skew. Do not apply task IDs from another day.
        var statusIds = requestedDayId is null || requestedDayId == dayText ? requestedTaskIds : [];
        var payload = BuildBridgePollPayload(connection, transaction, manifest, dayText, zoneId, statusIds, now);
        var pair = authenticatedPairId.ToArray();
        var responseSequence = ReserveBridgeResponseSequence(connection, transaction, pair);
        if (manifest is null)
        {
            using var record = connection.CreateCommand();
            record.Transaction = transaction;
            record.CommandText = """
                INSERT INTO TaskHistory (Action, Detail, OccurredAt)
                SELECT 'bridge_manifest_missing', $day, $now
                WHERE NOT EXISTS (SELECT 1 FROM TaskHistory WHERE Action = 'bridge_manifest_missing' AND Detail = $day)
                """;
            record.Parameters.AddWithValue("$day", dayText);
            record.Parameters.AddWithValue("$now", now.ToUniversalTime().ToString("O", CultureInfo.InvariantCulture));
            record.ExecuteNonQuery();
        }
        else
        {
            RecordBridgeManifestReply(connection, transaction, pair, dayText, responseSequence);
        }
        transaction.Commit();
        return new(BridgeInboundDecision.Accepted, responseSequence, payload);
    }

    // Uses the same authenticated caller contract as ProcessVerifiedBridgePoll.
    internal BridgeInboundDecision ProcessVerifiedBridgeAck(
        ReadOnlySpan<byte> authenticatedPairId, ulong sequence, ReadOnlySpan<byte> nonce,
        string manifestHash, ulong ackSequence, DateTimeOffset now)
    {
        using var connection = Open();
        using var transaction = BeginBridgeWrite(connection);
        var decision = AcceptBridgeReplay(connection, transaction, authenticatedPairId, sequence, nonce, now);
        if (decision != BridgeInboundDecision.Accepted) return decision;

        using var lookup = connection.CreateCommand();
        lookup.Transaction = transaction;
        lookup.CommandText = """
            SELECT R.Day FROM (
                SELECT Day, LastSequence FROM BridgeManifestReplies
                WHERE PairId = $pair AND FirstSequence <= $sequence ORDER BY FirstSequence DESC LIMIT 1
            ) R JOIN FrozenManifests M ON M.Day = R.Day
            WHERE R.LastSequence >= $sequence AND M.ManifestHash = $hash
            """;
        var pair = authenticatedPairId.ToArray();
        var response = EncodeBridgeSequence(ackSequence);
        lookup.Parameters.Add("$pair", SqliteType.Blob).Value = pair;
        lookup.Parameters.Add("$sequence", SqliteType.Blob).Value = response;
        lookup.Parameters.AddWithValue("$hash", manifestHash);
        if (lookup.ExecuteScalar() is not string day) return BridgeInboundDecision.ManifestMismatch;

        using var receipt = connection.CreateCommand();
        receipt.Transaction = transaction;
        receipt.CommandText = """
            INSERT INTO BridgeCommitmentReceipts (PairId, Day, ResponseSequence, ReceivedAt)
            VALUES ($pair, $day, $sequence, $now) ON CONFLICT(PairId, Day) DO NOTHING
            """;
        receipt.Parameters.Add("$pair", SqliteType.Blob).Value = pair;
        receipt.Parameters.AddWithValue("$day", day);
        receipt.Parameters.Add("$sequence", SqliteType.Blob).Value = response;
        receipt.Parameters.AddWithValue("$now", now.ToUniversalTime().ToString("O", CultureInfo.InvariantCulture));
        receipt.ExecuteNonQuery();
        transaction.Commit();
        return BridgeInboundDecision.Accepted;
    }

    private static SqliteTransaction BeginBridgeWrite(SqliteConnection connection)
    {
        using var command = connection.CreateCommand();
        command.CommandText = "PRAGMA synchronous = FULL";
        command.ExecuteNonQuery();
        return connection.BeginTransaction(deferred: false);
    }

    private static BridgeInboundDecision AcceptBridgeReplay(
        SqliteConnection connection, SqliteTransaction transaction, ReadOnlySpan<byte> pairId, ulong sequence,
        ReadOnlySpan<byte> nonce, DateTimeOffset now) =>
        BridgeReplayStateStore.TryAccept(connection, transaction, pairId, PhoneToPc, nonce, sequence, now) switch
        {
            BridgeReplayDecision.Accepted => BridgeInboundDecision.Accepted,
            BridgeReplayDecision.ReplayDetected => BridgeInboundDecision.ReplayDetected,
            BridgeReplayDecision.StaleSequence => BridgeInboundDecision.StaleSequence,
            _ => throw new InvalidOperationException("Unknown bridge replay decision.")
        };

    private static ulong ReserveBridgeResponseSequence(SqliteConnection connection, SqliteTransaction transaction, byte[] pair)
    {
        using var command = connection.CreateCommand();
        command.Transaction = transaction;
        command.Parameters.Add("$pair", SqliteType.Blob).Value = pair;
        command.CommandText = "SELECT LastSequence FROM BridgeOutboundSequences WHERE PairId = $pair";
        var last = command.ExecuteScalar();
        var next = last is null ? 1UL : checked(BinaryPrimitives.ReadUInt64BigEndian((byte[])last) + 1);
        command.CommandText = """
            INSERT INTO BridgeOutboundSequences (PairId, LastSequence) VALUES ($pair, $sequence)
            ON CONFLICT(PairId) DO UPDATE SET LastSequence = excluded.LastSequence
            """;
        command.Parameters.Add("$sequence", SqliteType.Blob).Value = EncodeBridgeSequence(next);
        command.ExecuteNonQuery();
        return next;
    }

    internal ulong ReserveBridgeErrorSequence(ReadOnlySpan<byte> pairId)
    {
        using var connection = Open();
        using var transaction = BeginBridgeWrite(connection);
        var sequence = ReserveBridgeResponseSequence(connection, transaction, pairId.ToArray());
        transaction.Commit();
        return sequence;
    }

    private static byte[] EncodeBridgeSequence(ulong sequence)
    {
        var bytes = new byte[sizeof(ulong)];
        BinaryPrimitives.WriteUInt64BigEndian(bytes, sequence);
        return bytes;
    }

    private static void RecordBridgeManifestReply(
        SqliteConnection connection, SqliteTransaction transaction, byte[] pair, string day, ulong sequence)
    {
        using var command = connection.CreateCommand();
        command.Transaction = transaction;
        command.Parameters.Add("$pair", SqliteType.Blob).Value = pair;
        command.Parameters.AddWithValue("$day", day);
        command.Parameters.Add("$sequence", SqliteType.Blob).Value = EncodeBridgeSequence(sequence);
        command.Parameters.Add("$previous", SqliteType.Blob).Value = EncodeBridgeSequence(sequence - 1);
        command.CommandText = """
            UPDATE BridgeManifestReplies SET LastSequence = $sequence
            WHERE PairId = $pair AND Day = $day AND LastSequence = $previous
            """;
        if (command.ExecuteNonQuery() != 0) return;

        // Never fill gaps (missing manifests or future non-poll replies), and do not evict ackable ranges.
        command.CommandText = """
            INSERT INTO BridgeManifestReplies (PairId, Day, FirstSequence, LastSequence)
            SELECT $pair, $day, $sequence, $sequence
            WHERE (SELECT COUNT(*) FROM BridgeManifestReplies WHERE PairId = $pair AND Day = $day) < $limit
            """;
        command.Parameters.AddWithValue("$limit", MaxReplyRangesPerPairDay);
        if (command.ExecuteNonQuery() != 1)
            throw new InvalidOperationException("The bridge manifest reply range limit for this pair and day was reached.");
    }

    private static byte[] BuildBridgePollPayload(
        SqliteConnection connection, SqliteTransaction transaction, FrozenManifest? manifest,
        string day, string zoneId, IReadOnlyList<string> requestedTaskIds, DateTimeOffset now)
    {
        if (manifest?.CanonicalJsonUtf8.Length > MaxBridgePayloadBytes)
            throw new InvalidDataException("The frozen manifest exceeds the bridge payload limit.");

        var output = new ArrayBufferWriter<byte>();
        using (var writer = new Utf8JsonWriter(output, new JsonWriterOptions
        {
            Encoder = JavaScriptEncoder.UnsafeRelaxedJsonEscaping
        }))
        {
            writer.WriteStartObject();
            writer.WriteString("dayId", day);
            writer.WritePropertyName("manifest");
            if (manifest is null) writer.WriteNullValue();
            else writer.WriteRawValue(manifest.CanonicalJsonUtf8);
            writer.WriteString("manifestHash", manifest?.Hash);
            writer.WriteString("pcTimeUtc", now.UtcDateTime.ToString("yyyy-MM-dd'T'HH:mm:ss'Z'", CultureInfo.InvariantCulture));
            writer.WriteStartArray("tasks");
            if (manifest is not null && requestedTaskIds.Count != 0)
                WriteBridgeTaskStatuses(connection, transaction, writer, manifest, requestedTaskIds);
            writer.WriteEndArray();
            writer.WriteString("zoneId", zoneId);
            writer.WriteEndObject();
        }
        if (output.WrittenCount > MaxBridgePayloadBytes)
            throw new InvalidDataException("The poll response exceeds the bridge payload limit.");
        return output.WrittenSpan.ToArray();
    }

    private static void WriteBridgeTaskStatuses(
        SqliteConnection connection, SqliteTransaction transaction, Utf8JsonWriter writer,
        FrozenManifest manifest, IReadOnlyList<string> requestedTaskIds)
    {
        using var json = JsonDocument.Parse(manifest.CanonicalJsonUtf8);
        var frozenIds = json.RootElement.GetProperty("tasks").EnumerateArray()
            .Select(task => task.GetProperty("id").GetString()!).ToHashSet(StringComparer.Ordinal);
        using var status = connection.CreateCommand();
        status.Transaction = transaction;
        status.CommandText = "SELECT IsCompleted FROM Tasks WHERE Id = $id";
        var taskId = status.Parameters.Add("$id", SqliteType.Integer);
        foreach (var id in requestedTaskIds)
        {
            if (!frozenIds.Contains(id)) continue;
            taskId.Value = int.Parse(id, CultureInfo.InvariantCulture);
            if (status.ExecuteScalar() is not long value)
                throw new InvalidDataException("A task in the frozen bridge manifest no longer exists.");
            var completed = value != 0;
            writer.WriteStartObject();
            writer.WriteString("id", id);
            writer.WriteString("state", completed ? "completed" : "locked");
            writer.WriteEndObject();
        }
    }
}
