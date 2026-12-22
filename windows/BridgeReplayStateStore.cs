using System.Buffers.Binary;
using System.Globalization;
using Microsoft.Data.Sqlite;

namespace Covenant;

internal enum BridgeReplayDecision
{
    Accepted,
    ReplayDetected,
    StaleSequence
}

/// <summary>
/// SQLite replay-state primitives for use inside the same transaction as a future bridge
/// application update. This store never commits or rolls back the caller's transaction.
/// Pair secrets are deliberately not accepted or persisted here.
/// </summary>
internal static class BridgeReplayStateStore
{
    private const int MaxEntries = 8192;
    private const long RetentionTicks = 48 * TimeSpan.TicksPerHour;

    internal static void EnsureSchema(SqliteConnection connection)
    {
        ArgumentNullException.ThrowIfNull(connection);
        using var command = connection.CreateCommand();
        command.CommandText = """
            CREATE TABLE IF NOT EXISTS BridgeReplaySequences (
                PairId BLOB NOT NULL CHECK(length(PairId) = 16),
                Direction TEXT NOT NULL CHECK(Direction IN ('phone_to_pc', 'pc_to_phone')),
                LastSequence BLOB NOT NULL CHECK(length(LastSequence) = 8),
                PRIMARY KEY (PairId, Direction)
            );
            CREATE TABLE IF NOT EXISTS BridgeReplayNonces (
                PairId BLOB NOT NULL CHECK(length(PairId) = 16),
                Direction TEXT NOT NULL CHECK(Direction IN ('phone_to_pc', 'pc_to_phone')),
                Nonce BLOB NOT NULL CHECK(length(Nonce) = 16),
                AcceptedAtUtcTicks INTEGER NOT NULL,
                PRIMARY KEY (PairId, Direction, Nonce)
            );
            CREATE INDEX IF NOT EXISTS IX_BridgeReplayNonces_AcceptedAt
                ON BridgeReplayNonces(AcceptedAtUtcTicks);
            """;
        command.ExecuteNonQuery();
    }

    internal static BridgeReplayDecision TryAccept(
        SqliteConnection connection,
        SqliteTransaction transaction,
        ReadOnlySpan<byte> pairId,
        string direction,
        ReadOnlySpan<byte> nonce,
        ulong sequence,
        DateTimeOffset now)
    {
        ArgumentNullException.ThrowIfNull(connection);
        ArgumentNullException.ThrowIfNull(transaction);
        if (!ReferenceEquals(transaction.Connection, connection))
            throw new ArgumentException("The transaction must belong to the supplied connection.", nameof(transaction));
        if (pairId.Length != 16) throw new ArgumentException("Pair ID must be 16 bytes.", nameof(pairId));
        if (nonce.Length != 16) throw new ArgumentException("Nonce must be 16 bytes.", nameof(nonce));
        if (direction is not ("phone_to_pc" or "pc_to_phone")) throw new ArgumentException("Invalid direction.", nameof(direction));
        if (sequence == 0) throw new ArgumentOutOfRangeException(nameof(sequence));

        var pairBytes = pairId.ToArray();
        var nonceBytes = nonce.ToArray();
        var sequenceBytes = new byte[sizeof(ulong)];
        BinaryPrimitives.WriteUInt64BigEndian(sequenceBytes, sequence);
        var nowUtcTicks = now.UtcDateTime.Ticks;
        using (var expire = connection.CreateCommand())
        {
            expire.Transaction = transaction;
            expire.CommandText = "DELETE FROM BridgeReplayNonces WHERE AcceptedAtUtcTicks <= $cutoff";
            expire.Parameters.AddWithValue("$cutoff", nowUtcTicks - RetentionTicks);
            expire.ExecuteNonQuery();
        }

        using (var duplicate = connection.CreateCommand())
        {
            duplicate.Transaction = transaction;
            duplicate.CommandText = "SELECT 1 FROM BridgeReplayNonces WHERE PairId = $pair AND Direction = $direction AND Nonce = $nonce LIMIT 1";
            duplicate.Parameters.Add("$pair", SqliteType.Blob).Value = pairBytes;
            duplicate.Parameters.AddWithValue("$direction", direction);
            duplicate.Parameters.Add("$nonce", SqliteType.Blob).Value = nonceBytes;
            if (duplicate.ExecuteScalar() is not null) return BridgeReplayDecision.ReplayDetected;
        }

        using (var readSequence = connection.CreateCommand())
        {
            readSequence.Transaction = transaction;
            readSequence.CommandText = "SELECT LastSequence FROM BridgeReplaySequences WHERE PairId = $pair AND Direction = $direction";
            readSequence.Parameters.Add("$pair", SqliteType.Blob).Value = pairBytes;
            readSequence.Parameters.AddWithValue("$direction", direction);
            var persisted = readSequence.ExecuteScalar();
            if (persisted is byte[] persistedBytes && BinaryPrimitives.ReadUInt64BigEndian(persistedBytes) >= sequence)
                return BridgeReplayDecision.StaleSequence;
        }

        using (var count = connection.CreateCommand())
        {
            count.Transaction = transaction;
            count.CommandText = "SELECT COUNT(*) FROM BridgeReplayNonces";
            if (Convert.ToInt64(count.ExecuteScalar(), CultureInfo.InvariantCulture) >= MaxEntries)
                return BridgeReplayDecision.ReplayDetected;
        }

        using (var insertNonce = connection.CreateCommand())
        {
            insertNonce.Transaction = transaction;
            insertNonce.CommandText = "INSERT INTO BridgeReplayNonces (PairId, Direction, Nonce, AcceptedAtUtcTicks) VALUES ($pair, $direction, $nonce, $accepted)";
            insertNonce.Parameters.Add("$pair", SqliteType.Blob).Value = pairBytes;
            insertNonce.Parameters.AddWithValue("$direction", direction);
            insertNonce.Parameters.Add("$nonce", SqliteType.Blob).Value = nonceBytes;
            insertNonce.Parameters.AddWithValue("$accepted", nowUtcTicks);
            insertNonce.ExecuteNonQuery();
        }

        using (var upsertSequence = connection.CreateCommand())
        {
            upsertSequence.Transaction = transaction;
            upsertSequence.CommandText = "INSERT INTO BridgeReplaySequences (PairId, Direction, LastSequence) VALUES ($pair, $direction, $sequence) ON CONFLICT(PairId, Direction) DO UPDATE SET LastSequence = excluded.LastSequence";
            upsertSequence.Parameters.Add("$pair", SqliteType.Blob).Value = pairBytes;
            upsertSequence.Parameters.AddWithValue("$direction", direction);
            upsertSequence.Parameters.Add("$sequence", SqliteType.Blob).Value = sequenceBytes;
            upsertSequence.ExecuteNonQuery();
        }

        return BridgeReplayDecision.Accepted;
    }
}
