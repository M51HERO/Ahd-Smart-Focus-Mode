using System.Globalization;
using System.Text.Json;
using Covenant.Bridge;
using Microsoft.Data.Sqlite;

namespace Covenant;

internal sealed class BridgeScenario
{
    private const int StepCount = 10;
    private const int RecoveryFirstAck = 6;
    private const string Zone = "Asia/Riyadh";
    private static readonly DateOnly PlanDay = new(2027, 1, 2);
    private static readonly DateTimeOffset Midnight = new(2027, 1, 1, 21, 0, 0, TimeSpan.Zero);
    private readonly string _databasePath;
    private readonly bool _recovery;
    private readonly CovenantTask[] _tasks;
    private readonly string[] _ids;
    private readonly FrozenManifest _manifest;
    private TaskStore _store;
    private ulong _lastResponseSequence;

    internal IEnumerable<int> RequestSteps => _recovery ? [1, 2, 5, 6, 7, 8, 9, 10] : Enumerable.Range(1, StepCount);

    internal BridgeScenario(string databasePath, bool recovery)
    {
        _databasePath = databasePath;
        _recovery = recovery;
        _store = new TaskStore(databasePath);
        _tasks = [
            _store.AddTask("First", "Test", true),
            _store.AddTask("Second", "Test", true),
            _store.AddTask("Optional", "Test", false)
        ];
        _ids = _tasks.Select(task => task.Id.ToString(CultureInfo.InvariantCulture)).ToArray();
        _manifest = _store.FreezeManifest(PlanDay, Zone, _tasks.Select(task => task.Id));
        using var document = JsonDocument.Parse(_manifest.CanonicalJsonUtf8);
        var entries = document.RootElement.GetProperty("tasks");
        Require(entries.GetArrayLength() == _tasks.Length);
        for (var index = 0; index < _tasks.Length; index++)
        {
            var entry = entries[index];
            Require(entry.GetProperty("id").GetString() == _ids[index] &&
                    entry.GetProperty("ordinal").GetInt32() == index &&
                    entry.GetProperty("parentId").ValueKind == JsonValueKind.Null &&
                    entry.GetProperty("required").GetBoolean() == (index < 2));
        }
        Require(_store.LoadTasks().All(task => !task.IsCompleted));
    }

    internal async Task<BridgeSignedResponse> ProcessAsync(int step, BridgeMessage message, BridgePairCredentials credentials)
    {
        var now = _recovery ? Midnight.AddSeconds(step)
            : step == StepCount ? Midnight.AddDays(1) : Midnight.AddSeconds(step - 2);
        var day = _recovery ? PlanDay : PlanDay.AddDays(step switch { 1 => -1, StepCount => 1, _ => 0 });
        var dayId = day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
        var pair = ProtocolV1MessageVerifier.EncodeBase64Url(message.PairId);
        var request = message.Payload;
        var pinned = _recovery ? step is 5 or 7 or 9 : step is 4 or 6 or 8;
        var acknowledgement = _recovery ? step is 6 or 8 or 10 : step is 3 or 5 or 7 or 9;
        var firstAck = _recovery ? RecoveryFirstAck : 3;
        var firstCompletion = _recovery ? 7 : 6;
        var secondCompletion = _recovery ? 9 : 8;
        if (acknowledgement)
        {
            Require(message.MessageType == "ack" &&
                    request.GetProperty("ackSequence").GetUInt64() == _lastResponseSequence &&
                    request.GetProperty("manifestHash").GetString() == _manifest.Hash);
        }
        else
        {
            Require(message.MessageType == "poll_request" && request.GetProperty("dayId").GetString() == dayId &&
                    request.GetProperty("zoneId").GetString() == Zone &&
                    request.GetProperty("manifestHash").GetString() == (pinned ? _manifest.Hash : null));
            var ids = request.GetProperty("requestedTaskIds").EnumerateArray().Select(id => id.GetString()).ToArray();
            Require(pinned ? ids.SequenceEqual(_ids.Take(2)) : ids.Length == 0);
        }

        if (step == firstCompletion || step == secondCompletion)
        {
            var task = step == firstCompletion ? _tasks[0] : _tasks[1];
            task.IsCompleted = true;
            _store.UpdateTask(task);
        }

        var processor = new TaskStoreBridgeRequestProcessor(_store, () => now);
        var response = await processor.ProcessAsync(message, credentials, CancellationToken.None);
        if (acknowledgement) Require(response == BridgeSignedResponse.NoContent());
        if (step == firstAck)
        {
            SqliteConnection.ClearAllPools();
            _store = new TaskStore(_databasePath);
        }
        Require(_store.GetCommitmentDelivery(PlanDay, pair) ==
                (step < firstAck ? CommitmentDelivery.Waiting : CommitmentDelivery.Delivered));
        if (_recovery) CheckRecoveryReceipt(step, message.PairId);
        if (day != PlanDay) Require(_store.GetCommitmentDelivery(day, pair) == CommitmentDelivery.NoManifest);
        if (acknowledgement) return response;

        if (response.StatusCode != 200 || response.Body is null) throw new InvalidDataException();
        var verified = ProtocolV1MessageVerifier.Verify(response.Body, response.Signature, Program.Secret, Program.PairId, "pc_to_phone");
        if (!verified.IsValid || verified.Message is not { MessageType: "poll_response" } reply) throw new InvalidDataException();
        var payload = reply.Payload;
        Require(payload.GetProperty("dayId").GetString() == dayId && payload.GetProperty("zoneId").GetString() == Zone &&
                payload.GetProperty("pcTimeUtc").GetDateTimeOffset() == now &&
                payload.GetProperty("manifestHash").GetString() == (day == PlanDay ? _manifest.Hash : null));
        Require(reply.Sequence == _lastResponseSequence + 1);
        _lastResponseSequence = reply.Sequence;

        var states = payload.GetProperty("tasks");
        Require(states.GetArrayLength() == (pinned ? 2 : 0));
        if (pinned)
        {
            Require(states[0].GetProperty("id").GetString() == _ids[0] &&
                    states[0].GetProperty("state").GetString() == (step >= firstCompletion ? "completed" : "locked"));
            Require(states[1].GetProperty("id").GetString() == _ids[1] &&
                    states[1].GetProperty("state").GetString() == (step == secondCompletion ? "completed" : "locked"));
            Require(!_store.LoadTasks().Single(task => task.Id == _tasks[2].Id).IsCompleted);
        }
        return response;
    }

    private void CheckRecoveryReceipt(int step, byte[] pairId)
    {
        var settings = new SqliteConnectionStringBuilder
        {
            DataSource = _databasePath, Mode = SqliteOpenMode.ReadOnly, Pooling = false
        };
        using var connection = new SqliteConnection(settings.ConnectionString);
        connection.Open();
        using var command = connection.CreateCommand();
        command.CommandText = "SELECT PairId, Day, ResponseSequence, ReceivedAt FROM BridgeCommitmentReceipts";
        using var receipt = command.ExecuteReader();
        Require(receipt.Read() == (step >= RecoveryFirstAck));
        if (step < RecoveryFirstAck) return;

        Require(receipt.GetFieldValue<byte[]>(0).SequenceEqual(pairId) &&
                receipt.GetString(1) == PlanDay.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture) &&
                System.Buffers.Binary.BinaryPrimitives.ReadUInt64BigEndian(receipt.GetFieldValue<byte[]>(2)) == 3 &&
                receipt.GetString(3) == Midnight.AddSeconds(RecoveryFirstAck).ToString("O", CultureInfo.InvariantCulture));
        Require(!receipt.Read());
    }

    private static void Require(bool condition)
    {
        if (!condition) throw new InvalidDataException();
    }
}
