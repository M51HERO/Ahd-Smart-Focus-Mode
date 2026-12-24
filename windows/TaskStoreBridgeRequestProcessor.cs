using System.Globalization;
using System.Security.Cryptography;
using System.Text.Json;
using Covenant.Bridge;

namespace Covenant;

internal sealed class TaskStoreBridgeRequestProcessor : IBridgeRequestProcessor
{
    private readonly TaskStore _store;
    private readonly Func<DateTimeOffset> _clock;

    internal TaskStoreBridgeRequestProcessor(TaskStore store, Func<DateTimeOffset>? clock = null)
    {
        _store = store ?? throw new ArgumentNullException(nameof(store));
        _clock = clock ?? (() => DateTimeOffset.UtcNow);
    }

    public Task<BridgeSignedResponse> ProcessAsync(
        BridgeMessage message, BridgePairCredentials credentials, CancellationToken cancellationToken)
    {
        ArgumentNullException.ThrowIfNull(message);
        ArgumentNullException.ThrowIfNull(credentials);
        cancellationToken.ThrowIfCancellationRequested();

        var response = message.MessageType switch
        {
            "poll_request" => ProcessPoll(message, credentials),
            "ack" => ProcessAck(message, credentials),
            _ => BridgeSignedResponse.NoContent()
        };
        return Task.FromResult(response);
    }

    private BridgeSignedResponse ProcessPoll(BridgeMessage message, BridgePairCredentials credentials)
    {
        var payload = message.Payload;
        var zoneId = payload.GetProperty("zoneId").GetString()!;
        var dayId = payload.GetProperty("dayId").GetString()!;
        var now = _clock();
        var hashElement = payload.GetProperty("manifestHash");
        var manifestHash = hashElement.ValueKind == JsonValueKind.Null ? null : hashElement.GetString();
        var requestedTaskIds = payload.GetProperty("requestedTaskIds")
            .EnumerateArray()
            .Select(item => item.GetString()!)
            .ToArray();
        var result = _store.ProcessVerifiedBridgePoll(
            message.PairId, message.Sequence, message.Nonce, zoneId, manifestHash, requestedTaskIds, now);
        if (result.Decision != BridgeInboundDecision.Accepted)
            return CreateError(credentials, result.Decision, result.ResponseSequence, message.Sequence);

        var actualDayId = TaskStore.GetBridgeDay(zoneId, now).ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
        if (!string.Equals(dayId, actualDayId, StringComparison.Ordinal))
            return CreateError(credentials, BridgeInboundDecision.InvalidMessage, result.ResponseSequence, message.Sequence);
        if (result.CanonicalPayload is null)
            return CreateError(credentials, BridgeInboundDecision.InvalidMessage, result.ResponseSequence, message.Sequence);

        using var responsePayload = JsonDocument.Parse(result.CanonicalPayload);
        return ProtocolV1MessageVerifier.CreateSignedMessage(
            credentials,
            "poll_response",
            result.ResponseSequence,
            RandomNumberGenerator.GetBytes(16),
            responsePayload.RootElement);
    }

    private BridgeSignedResponse ProcessAck(BridgeMessage message, BridgePairCredentials credentials)
    {
        var payload = message.Payload;
        var decision = _store.ProcessVerifiedBridgeAck(
            message.PairId,
            message.Sequence,
            message.Nonce,
            payload.GetProperty("manifestHash").GetString()!,
            payload.GetProperty("ackSequence").GetUInt64(),
            _clock());
        return decision == BridgeInboundDecision.Accepted
            ? BridgeSignedResponse.NoContent()
            : CreateError(credentials, decision, 0, message.Sequence);
    }

    private static BridgeSignedResponse CreateError(
        BridgePairCredentials credentials, BridgeInboundDecision decision, ulong responseSequence, ulong requestSequence)
    {
        var code = decision switch
        {
            BridgeInboundDecision.ReplayDetected => "replay_detected",
            BridgeInboundDecision.StaleSequence => "stale_sequence",
            BridgeInboundDecision.ManifestMismatch => "manifest_mismatch",
            BridgeInboundDecision.InvalidMessage => "invalid_message",
            _ => throw new ArgumentOutOfRangeException(nameof(decision))
        };
        var sequence = responseSequence == 0 ? requestSequence : responseSequence;
        using var payload = JsonDocument.Parse($"{{\"code\":\"{code}\"}}");
        return ProtocolV1MessageVerifier.CreateSignedMessage(
            credentials, "error", sequence, RandomNumberGenerator.GetBytes(16), payload.RootElement);
    }
}
