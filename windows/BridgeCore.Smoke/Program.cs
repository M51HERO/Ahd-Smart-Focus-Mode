using System.Text;
using System.Text.Json;
using Covenant.Bridge;

var checks = 0;
void Check(bool condition, string message)
{
    if (!condition) throw new InvalidOperationException(message);
    checks++;
}

var secret = Enumerable.Range(1, 32).Select(value => (byte)value).ToArray();
var pairId = Enumerable.Range(33, 16).Select(value => (byte)value).ToArray();
var nonce = Enumerable.Range(49, 16).Select(value => (byte)value).ToArray();
var body = Encoding.UTF8.GetBytes("{\"direction\":\"phone_to_pc\",\"messageType\":\"poll_request\",\"nonce\":\"MTIzNDU2Nzg5MDEyMzQ1Ng\",\"pairId\":\"ISIjJCUmJygpKissLS4vMA\",\"payload\":{\"dayId\":\"2026-12-21\",\"manifestHash\":null,\"requestedTaskIds\":[],\"zoneId\":\"UTC\"},\"sequence\":1,\"version\":1}");
var signature = ProtocolV1MessageVerifier.Sign(secret, "phone_to_pc", body);
var verified = ProtocolV1MessageVerifier.Verify(body, signature, secret, pairId, "phone_to_pc");
Check(verified.IsValid, "A correctly signed canonical request must verify.");
const int maxPayloadBytes = 48 * 1024;
string RequestWithSingleTaskId(string taskId)
{
    var payloadJson = "{\"dayId\":\"2026-12-21\",\"manifestHash\":null,\"requestedTaskIds\":[\"" + taskId + "\"],\"zoneId\":\"UTC\"}";
    return "{\"direction\":\"phone_to_pc\",\"messageType\":\"poll_request\",\"nonce\":\"MTIzNDU2Nzg5MDEyMzQ1Ng\",\"pairId\":\"ISIjJCUmJygpKissLS4vMA\",\"payload\":" + payloadJson + ",\"sequence\":1,\"version\":1}";
}
var payloadOverheadBytes = Encoding.UTF8.GetByteCount(
    "{\"dayId\":\"2026-12-21\",\"manifestHash\":null,\"requestedTaskIds\":[\"\"],\"zoneId\":\"UTC\"}");
var maxSizeBody = Encoding.UTF8.GetBytes(RequestWithSingleTaskId(new string('a', maxPayloadBytes - payloadOverheadBytes)));
var maxSizeSignature = ProtocolV1MessageVerifier.Sign(secret, "phone_to_pc", maxSizeBody);
Check(ProtocolV1MessageVerifier.Verify(maxSizeBody, maxSizeSignature, secret, pairId, "phone_to_pc").IsValid,
    "A canonical payload at the 48 KiB limit must verify.");
var oversizedBody = Encoding.UTF8.GetBytes(RequestWithSingleTaskId(new string('a', maxPayloadBytes - payloadOverheadBytes + 1)));
Check(oversizedBody.Length < 64 * 1024, "The oversized-payload fixture must remain below the 64 KiB body limit.");
var oversizedSignature = ProtocolV1MessageVerifier.Sign(secret, "phone_to_pc", oversizedBody);
Check(ProtocolV1MessageVerifier.Verify(oversizedBody, oversizedSignature, secret, pairId, "phone_to_pc").Failure == MessageVerificationFailure.InvalidMessage,
    "A payload larger than 48 KiB must be rejected even when the full message is under 64 KiB.");
var unicodeTaskId = new string('é', (maxPayloadBytes - payloadOverheadBytes) / 2 + 1);
var unicodeOversizedBody = Encoding.UTF8.GetBytes(RequestWithSingleTaskId(unicodeTaskId));
Check(unicodeOversizedBody.Length < 64 * 1024, "The Unicode fixture must remain below the 64 KiB body limit.");
var unicodeOversizedSignature = ProtocolV1MessageVerifier.Sign(secret, "phone_to_pc", unicodeOversizedBody);
Check(ProtocolV1MessageVerifier.Verify(unicodeOversizedBody, unicodeOversizedSignature, secret, pairId, "phone_to_pc").Failure == MessageVerificationFailure.InvalidMessage,
    "The payload limit must count encoded UTF-8 bytes rather than UTF-16 characters.");
Check(ProtocolV1MessageVerifier.Verify(body, null, secret, pairId, "phone_to_pc").Failure == MessageVerificationFailure.Unauthorized, "Missing signatures must be unauthorized.");
var tamperedSignature = signature[..^1] + (signature[^1] == 'A' ? "B" : "A");
Check(ProtocolV1MessageVerifier.Verify(body, tamperedSignature, secret, pairId, "phone_to_pc").Failure == MessageVerificationFailure.Unauthorized, "Tampered signatures must be unauthorized.");

var path = Path.Combine(Path.GetTempPath(), "covenant-bridge-ledger-" + Guid.NewGuid().ToString("N") + ".json");
try
{
    var now = DateTimeOffset.UtcNow;
    var ledger = new DurableReplayLedger(path);
    var secondInstance = new DurableReplayLedger(path);
    Check(ledger.TryAccept(pairId, "phone_to_pc", nonce, 1, now) == ReplayDecision.Accepted, "The first message must be accepted.");
    Check(ledger.TryAccept(pairId, "phone_to_pc", nonce, 2, now) == ReplayDecision.ReplayDetected, "A reused nonce must be rejected.");
    Check(ledger.TryAccept(pairId, "phone_to_pc", Enumerable.Repeat((byte)99, 16).ToArray(), 1, now) == ReplayDecision.StaleSequence, "A stale sequence must be rejected.");
    var nextNonce = Enumerable.Repeat((byte)100, 16).ToArray();
    Check(secondInstance.TryAccept(pairId, "phone_to_pc", nextNonce, 2, now) == ReplayDecision.Accepted, "A second live instance must refresh persisted sequence state before accepting.");
    var reloaded = new DurableReplayLedger(path);
    Check(reloaded.TryAccept(pairId, "phone_to_pc", nextNonce, 3, now) == ReplayDecision.ReplayDetected, "Nonce state must survive reload.");
    Check(reloaded.TryAccept(pairId, "phone_to_pc", Enumerable.Repeat((byte)101, 16).ToArray(), 3, now) == ReplayDecision.Accepted, "Sequence state must survive reload.");
}
finally
{
    if (File.Exists(path)) File.Delete(path);
}

Console.WriteLine(JsonSerializer.Serialize(new { result = "passed", checks }));
