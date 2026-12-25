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
            message.PairId, message.Sequence, message.Nonce, zoneId, manifestHash, requestedTaskIds, now, dayId);
        if (result.Decision != BridgeInboundDecision.Accepted)
            return CreateError(credentials, message.PairId, result.Decision);

        if (result.CanonicalPayload is null)
            throw new InvalidOperationException("A successful poll must produce a payload.");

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
            : CreateError(credentials, message.PairId, decision);
    }

    private BridgeSignedResponse CreateError(
        BridgePairCredentials credentials, byte[] pairId, BridgeInboundDecision decision)
    {
        var code = decision switch
        {
            BridgeInboundDecision.ReplayDetected => "replay_detected",
            BridgeInboundDecision.StaleSequence => "stale_sequence",
            BridgeInboundDecision.ManifestMismatch => "manifest_mismatch",
            BridgeInboundDecision.InvalidMessage => "invalid_message",
            _ => throw new ArgumentOutOfRangeException(nameof(decision))
        };
        var sequence = _store.ReserveBridgeErrorSequence(pairId);
        using var payload = JsonDocument.Parse($"{{\"code\":\"{code}\"}}");
        return ProtocolV1MessageVerifier.CreateSignedMessage(
            credentials, "error", sequence, RandomNumberGenerator.GetBytes(16), payload.RootElement);
    }
}
