using System.Globalization;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Covenant.Bridge;

public enum MessageVerificationFailure
{
    None,
    Unauthorized,
    InvalidMessage
}

public sealed record BridgeMessage(
    string Direction,
    string MessageType,
    byte[] PairId,
    ulong Sequence,
    byte[] Nonce,
    JsonElement Payload);

public sealed record MessageVerificationResult(MessageVerificationFailure Failure, BridgeMessage? Message)
{
    public bool IsValid => Failure == MessageVerificationFailure.None && Message is not null;
}

/// <summary>Verifier for the canonical PROTOCOL_V1 envelope. It authenticates the original wire bytes.</summary>
public static class ProtocolV1MessageVerifier
{
    private const int MaxBodyBytes = 64 * 1024;
    private const int MaxPayloadBytes = 48 * 1024;
    private static readonly UTF8Encoding StrictUtf8 = new(false, true);
    private static readonly HashSet<string> MessageTypes = new(StringComparer.Ordinal)
        { "poll_request", "poll_response", "ack", "error" };

    public static MessageVerificationResult Verify(
        ReadOnlyMemory<byte> bodyBytes,
        string? signatureValue,
        ReadOnlySpan<byte> pairSecret,
        ReadOnlySpan<byte> expectedPairId,
        string expectedDirection)
    {
        if (pairSecret.Length != 32 || expectedPairId.Length != 16 || expectedDirection is not ("phone_to_pc" or "pc_to_phone"))
            throw new ArgumentException("Verifier credentials or expected direction are invalid.");
        if (signatureValue is null)
            return Unauthorized();
        if (bodyBytes.Length is 0 or > MaxBodyBytes)
            return Invalid();
        if (bodyBytes.Span.StartsWith(new byte[] { 0xef, 0xbb, 0xbf }))
            return Invalid();

        JsonDocument document;
        try
        {
            _ = StrictUtf8.GetString(bodyBytes.Span);
            document = JsonDocument.Parse(bodyBytes, new JsonDocumentOptions { MaxDepth = 64 });
        }
        catch (Exception ex) when (ex is DecoderFallbackException or JsonException)
        {
            return Invalid();
        }

        using (document)
        {
            if (document.RootElement.ValueKind != JsonValueKind.Object)
                return Invalid();

            string? direction = null;
            var directionCount = 0;
            foreach (var property in document.RootElement.EnumerateObject())
            {
                if (!string.Equals(property.Name, "direction", StringComparison.Ordinal)) continue;
                directionCount++;
                if (property.Value.ValueKind == JsonValueKind.String) direction = property.Value.GetString();
            }
            if (directionCount != 1 || direction is not ("phone_to_pc" or "pc_to_phone"))
                return Invalid();

            if (!TryDecodeBase64Url(signatureValue, 32, out var suppliedSignature))
                return Unauthorized();
            var directionBytes = Encoding.ASCII.GetBytes(direction);
            var signingInput = new byte[6 + directionBytes.Length + bodyBytes.Length];
            signingInput[0] = (byte)'C'; signingInput[1] = (byte)'O'; signingInput[2] = (byte)'V'; signingInput[3] = (byte)'1';
            signingInput[4] = 0;
            directionBytes.CopyTo(signingInput.AsSpan(5));
            signingInput[5 + directionBytes.Length] = 0;
            bodyBytes.Span.CopyTo(signingInput.AsSpan(6 + directionBytes.Length));
            var expectedSignature = HMACSHA256.HashData(pairSecret, signingInput);
            CryptographicOperations.ZeroMemory(signingInput);
            if (!CryptographicOperations.FixedTimeEquals(expectedSignature, suppliedSignature))
            {
                CryptographicOperations.ZeroMemory(expectedSignature);
                return Unauthorized();
            }
            CryptographicOperations.ZeroMemory(expectedSignature);

            try
            {
                ValidateNoDuplicateKeysAndNumbers(document.RootElement);
                var canonical = CanonicalJson(document.RootElement);
                if (!canonical.AsSpan().SequenceEqual(bodyBytes.Span))
                    return Invalid();

                var root = document.RootElement;
                RequireFields(root, "version", "messageType", "direction", "pairId", "sequence", "nonce", "payload");
                if (GetUInt64(root.GetProperty("version")) != 1) throw new FormatException();
                var messageType = GetString(root.GetProperty("messageType"));
                if (!MessageTypes.Contains(messageType)) throw new FormatException();
                if (!string.Equals(direction, expectedDirection, StringComparison.Ordinal)) throw new FormatException();
                if (!TryDecodeBase64Url(GetString(root.GetProperty("pairId")), 16, out var pairId)) throw new FormatException();
                if (!CryptographicOperations.FixedTimeEquals(pairId, expectedPairId)) return Unauthorized();
                if (!TryDecodeBase64Url(GetString(root.GetProperty("nonce")), 16, out var nonce)) throw new FormatException();
                var sequence = GetUInt64(root.GetProperty("sequence"));
                if (sequence == 0) throw new FormatException();
                var payload = root.GetProperty("payload");
                if (payload.ValueKind != JsonValueKind.Object) throw new FormatException();
                // Payload size is measured from its canonical UTF-8 JSON representation,
                // independently of the outer envelope's 64 KiB transport limit.
                if (CanonicalJson(payload).Length > MaxPayloadBytes) throw new FormatException();
                ValidatePayload(messageType, direction, payload);
                return new MessageVerificationResult(
                    MessageVerificationFailure.None,
                    new BridgeMessage(direction, messageType, pairId, sequence, nonce, payload.Clone()));
            }
            catch (Exception ex) when (ex is FormatException or InvalidOperationException or ArgumentException or TimeZoneNotFoundException or InvalidTimeZoneException or OverflowException)
            {
                return Invalid();
            }
        }
    }

    public static string Sign(ReadOnlySpan<byte> pairSecret, string direction, ReadOnlySpan<byte> bodyBytes)
    {
        if (pairSecret.Length != 32) throw new ArgumentException("Pair secret must be 32 bytes.", nameof(pairSecret));
        if (direction is not ("phone_to_pc" or "pc_to_phone")) throw new ArgumentException("Invalid protocol direction.", nameof(direction));
        var directionBytes = Encoding.ASCII.GetBytes(direction);
        var signingInput = new byte[6 + directionBytes.Length + bodyBytes.Length];
        signingInput[0] = (byte)'C'; signingInput[1] = (byte)'O'; signingInput[2] = (byte)'V'; signingInput[3] = (byte)'1';
        signingInput[4] = 0;
        directionBytes.CopyTo(signingInput.AsSpan(5));
        signingInput[5 + directionBytes.Length] = 0;
        bodyBytes.CopyTo(signingInput.AsSpan(6 + directionBytes.Length));
        var digest = HMACSHA256.HashData(pairSecret, signingInput);
        CryptographicOperations.ZeroMemory(signingInput);
        return EncodeBase64Url(digest);
    }

    /// <summary>Builds and signs a canonical protocol envelope using one pairing generation.</summary>
    public static BridgeSignedResponse CreateSignedMessage(
        BridgePairCredentials credentials,
        string messageType,
        ulong sequence,
        ReadOnlySpan<byte> nonce,
        JsonElement payload)
    {
        ArgumentNullException.ThrowIfNull(credentials);
        if (messageType is not ("poll_response" or "error"))
            throw new ArgumentException("Only response message types may be emitted by the PC.", nameof(messageType));
        if (sequence == 0) throw new ArgumentOutOfRangeException(nameof(sequence));
        if (nonce.Length != 16) throw new ArgumentException("Nonce must be 16 bytes.", nameof(nonce));
        if (payload.ValueKind != JsonValueKind.Object) throw new ArgumentException("Payload must be an object.", nameof(payload));

        using var stream = new MemoryStream();
        using (var writer = new Utf8JsonWriter(stream))
        {
            writer.WriteStartObject();
            writer.WriteNumber("version", 1);
            writer.WriteString("messageType", messageType);
            writer.WriteString("direction", "pc_to_phone");
            writer.WriteString("pairId", EncodeBase64Url(credentials.PairId));
            writer.WriteNumber("sequence", sequence);
            writer.WriteString("nonce", EncodeBase64Url(nonce));
            writer.WritePropertyName("payload");
            payload.WriteTo(writer);
            writer.WriteEndObject();
        }

        using var document = JsonDocument.Parse(stream.ToArray());
        var body = CanonicalJson(document.RootElement);
        return new BridgeSignedResponse(body, Sign(credentials.Secret, "pc_to_phone", body));
    }

    public static string EncodeBase64Url(ReadOnlySpan<byte> bytes) => Convert.ToBase64String(bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_');

    private static MessageVerificationResult Invalid() => new(MessageVerificationFailure.InvalidMessage, null);
    private static MessageVerificationResult Unauthorized() => new(MessageVerificationFailure.Unauthorized, null);

    private static bool TryDecodeBase64Url(string value, int expectedLength, out byte[] bytes)
    {
        bytes = Array.Empty<byte>();
        if (value.Length == 0 || value.Any(ch => !(ch is >= 'A' and <= 'Z' or >= 'a' and <= 'z' or >= '0' and <= '9' or '-' or '_'))) return false;
        try
        {
            var padded = value.Replace('-', '+').Replace('_', '/');
            padded += new string('=', (4 - padded.Length % 4) % 4);
            bytes = Convert.FromBase64String(padded);
            return bytes.Length == expectedLength && string.Equals(EncodeBase64Url(bytes), value, StringComparison.Ordinal);
        }
        catch (FormatException) { return false; }
    }

    private static string GetString(JsonElement value) => value.ValueKind == JsonValueKind.String ? value.GetString()! : throw new FormatException();
    private static ulong GetUInt64(JsonElement value) => value.ValueKind == JsonValueKind.Number && value.TryGetUInt64(out var number) ? number : throw new FormatException();

    private static void RequireFields(JsonElement obj, params string[] expected)
    {
        if (obj.ValueKind != JsonValueKind.Object) throw new FormatException();
        var found = new HashSet<string>(StringComparer.Ordinal);
        foreach (var property in obj.EnumerateObject()) found.Add(property.Name);
        if (found.Count != expected.Length || expected.Any(name => !found.Contains(name))) throw new FormatException();
    }

    private static void ValidateNoDuplicateKeysAndNumbers(JsonElement value)
    {
        switch (value.ValueKind)
        {
            case JsonValueKind.Object:
                var names = new HashSet<string>(StringComparer.Ordinal);
                foreach (var property in value.EnumerateObject())
                {
                    if (!names.Add(property.Name)) throw new FormatException();
                    ValidateNoDuplicateKeysAndNumbers(property.Value);
                }
                break;
            case JsonValueKind.Array:
                foreach (var item in value.EnumerateArray()) ValidateNoDuplicateKeysAndNumbers(item);
                break;
            case JsonValueKind.Number:
                _ = GetUInt64(value);
                break;
            case JsonValueKind.String: case JsonValueKind.True: case JsonValueKind.False: case JsonValueKind.Null:
                break;
            default:
                throw new FormatException();
        }
    }

    private static byte[] CanonicalJson(JsonElement value)
    {
        using var stream = new MemoryStream();
        WriteCanonical(stream, value);
        return stream.ToArray();
    }

    private static void WriteCanonical(Stream output, JsonElement value)
    {
        switch (value.ValueKind)
        {
            case JsonValueKind.Object:
                output.WriteByte((byte)'{');
                var properties = value.EnumerateObject().ToArray();
                Array.Sort(properties, static (left, right) => CompareUnicodeScalars(left.Name, right.Name));
                for (var i = 0; i < properties.Length; i++)
                {
                    if (i > 0) output.WriteByte((byte)',');
                    WriteString(output, properties[i].Name);
                    output.WriteByte((byte)':');
                    WriteCanonical(output, properties[i].Value);
                }
                output.WriteByte((byte)'}');
                break;
            case JsonValueKind.Array:
                output.WriteByte((byte)'[');
                var first = true;
                foreach (var item in value.EnumerateArray())
                {
                    if (!first) output.WriteByte((byte)',');
                    first = false;
                    WriteCanonical(output, item);
                }
                output.WriteByte((byte)']');
                break;
            case JsonValueKind.String:
                WriteString(output, value.GetString()!);
                break;
            case JsonValueKind.Number:
                WriteAscii(output, GetUInt64(value).ToString(CultureInfo.InvariantCulture));
                break;
            case JsonValueKind.True: WriteAscii(output, "true"); break;
            case JsonValueKind.False: WriteAscii(output, "false"); break;
            case JsonValueKind.Null: WriteAscii(output, "null"); break;
            default: throw new FormatException();
        }
    }

    private static int CompareUnicodeScalars(string left, string right)
    {
        var leftRunes = left.EnumerateRunes().GetEnumerator();
        var rightRunes = right.EnumerateRunes().GetEnumerator();
        while (true)
        {
            var hasLeft = leftRunes.MoveNext();
            var hasRight = rightRunes.MoveNext();
            if (!hasLeft || !hasRight) return hasLeft.CompareTo(hasRight);
            var comparison = leftRunes.Current.Value.CompareTo(rightRunes.Current.Value);
            if (comparison != 0) return comparison;
        }
    }

    private static void WriteString(Stream output, string value)
    {
        output.WriteByte((byte)'"');
        Span<byte> encoded = stackalloc byte[4];
        foreach (var rune in value.EnumerateRunes())
        {
            switch (rune.Value)
            {
                case 0x22: WriteAscii(output, "\\\""); break;
                case 0x5c: WriteAscii(output, "\\\\"); break;
                case 0x08: WriteAscii(output, "\\b"); break;
                case 0x09: WriteAscii(output, "\\t"); break;
                case 0x0a: WriteAscii(output, "\\n"); break;
                case 0x0c: WriteAscii(output, "\\f"); break;
                case 0x0d: WriteAscii(output, "\\r"); break;
                default:
                    if (rune.Value < 0x20) WriteAscii(output, $"\\u{rune.Value:x4}");
                    else
                    {
                        var count = rune.EncodeToUtf8(encoded);
                        output.Write(encoded[..count]);
                    }
                    break;
            }
        }
        output.WriteByte((byte)'"');
    }

    private static void WriteAscii(Stream output, string value) => output.Write(Encoding.ASCII.GetBytes(value));

    private static void ValidatePayload(string type, string direction, JsonElement payload)
    {
        if (type == "poll_request" && direction == "phone_to_pc")
        {
            RequireFields(payload, "dayId", "zoneId", "manifestHash", "requestedTaskIds");
            _ = GetDayId(payload.GetProperty("dayId"));
            _ = GetTimeZone(payload.GetProperty("zoneId"));
            ValidateOptionalHash(payload.GetProperty("manifestHash"));
            var ids = payload.GetProperty("requestedTaskIds");
            if (ids.ValueKind != JsonValueKind.Array || ids.GetArrayLength() > 128) throw new FormatException();
            var unique = new HashSet<string>(StringComparer.Ordinal);
            foreach (var idValue in ids.EnumerateArray())
            {
                var id = GetString(idValue);
                if (id.Length == 0 || !unique.Add(id)) throw new FormatException();
            }
            return;
        }

        if (type == "ack" && direction == "phone_to_pc")
        {
            RequireFields(payload, "manifestHash", "ackSequence");
            _ = DecodeHash(GetString(payload.GetProperty("manifestHash")));
            if (GetUInt64(payload.GetProperty("ackSequence")) == 0) throw new FormatException();
            return;
        }

        if (type == "error")
        {
            RequireFields(payload, "code");
            var code = GetString(payload.GetProperty("code"));
            if (code is not ("stale_sequence" or "replay_detected" or "manifest_mismatch" or "pairing_required" or "invalid_message")) throw new FormatException();
            return;
        }

        if (type == "poll_response" && direction == "pc_to_phone")
        {
            ValidatePollResponse(payload);
            return;
        }

        throw new FormatException();
    }

    private static void ValidatePollResponse(JsonElement payload)
    {
        RequireFields(payload, "pcTimeUtc", "zoneId", "dayId", "manifestHash", "manifest", "tasks");
        var pcTime = GetString(payload.GetProperty("pcTimeUtc"));
        if (!DateTimeOffset.TryParseExact(pcTime, "yyyy-MM-dd'T'HH:mm:ss'Z'", CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal | DateTimeStyles.AdjustToUniversal, out var instant)) throw new FormatException();
        var zone = GetTimeZone(payload.GetProperty("zoneId"));
        var day = GetDayId(payload.GetProperty("dayId"));
        if (DateOnly.FromDateTime(TimeZoneInfo.ConvertTime(instant, zone).DateTime) != day) throw new FormatException();

        var manifestHash = payload.GetProperty("manifestHash");
        var manifest = payload.GetProperty("manifest");
        var tasks = payload.GetProperty("tasks");
        if (tasks.ValueKind != JsonValueKind.Array) throw new FormatException();
        if (manifest.ValueKind == JsonValueKind.Null)
        {
            if (manifestHash.ValueKind != JsonValueKind.Null || tasks.GetArrayLength() != 0) throw new FormatException();
            return;
        }

        ValidateFrozenManifest(manifest);
        var manifestDay = GetDayId(manifest.GetProperty("dayId"));
        var manifestZone = GetString(manifest.GetProperty("zoneId"));
        if (manifestDay != day || !string.Equals(manifestZone, GetString(payload.GetProperty("zoneId")), StringComparison.Ordinal)) throw new FormatException();
        var hash = DecodeHash(GetString(manifestHash));
        var actualHash = SHA256.HashData(CanonicalJson(manifest));
        if (!CryptographicOperations.FixedTimeEquals(hash, actualHash)) throw new FormatException();

        var manifestIds = manifest.GetProperty("tasks").EnumerateArray().Select(task => GetString(task.GetProperty("id"))).ToHashSet(StringComparer.Ordinal);
        var statusIds = new HashSet<string>(StringComparer.Ordinal);
        foreach (var status in tasks.EnumerateArray())
        {
            RequireFields(status, "id", "state");
            var id = GetString(status.GetProperty("id"));
            var state = GetString(status.GetProperty("state"));
            if (!manifestIds.Contains(id) || !statusIds.Add(id) || state is not ("locked" or "unlocked" or "completed" or "exempt")) throw new FormatException();
        }
    }

    private static void ValidateFrozenManifest(JsonElement manifest)
    {
        RequireFields(manifest, "dayId", "zoneId", "tasks", "policy");
        _ = GetDayId(manifest.GetProperty("dayId"));
        _ = GetTimeZone(manifest.GetProperty("zoneId"));
        if (manifest.GetProperty("policy").ValueKind != JsonValueKind.Object) throw new FormatException();
        var tasks = manifest.GetProperty("tasks");
        if (tasks.ValueKind != JsonValueKind.Array) throw new FormatException();
        var ids = new HashSet<string>(StringComparer.Ordinal);
        var ordinals = new HashSet<ulong>();
        var requiredCount = 0;
        foreach (var task in tasks.EnumerateArray())
        {
            RequireFields(task, "id", "parentId", "required", "ordinal");
            var id = GetString(task.GetProperty("id"));
            var parent = task.GetProperty("parentId");
            var required = task.GetProperty("required");
            var ordinal = GetUInt64(task.GetProperty("ordinal"));
            if (id.Length == 0 || !ids.Add(id) || !ordinals.Add(ordinal)) throw new FormatException();
            if (parent.ValueKind is not (JsonValueKind.Null or JsonValueKind.String)) throw new FormatException();
            if (parent.ValueKind == JsonValueKind.String && string.IsNullOrEmpty(parent.GetString())) throw new FormatException();
            if (required.ValueKind is not (JsonValueKind.True or JsonValueKind.False)) throw new FormatException();
            if (required.ValueKind == JsonValueKind.True) requiredCount++;
        }
        if (requiredCount is < 1 or > 5) throw new FormatException();
        foreach (var task in tasks.EnumerateArray())
        {
            var parent = task.GetProperty("parentId");
            if (parent.ValueKind == JsonValueKind.String && !ids.Contains(parent.GetString()!)) throw new FormatException();
        }
    }

    private static DateOnly GetDayId(JsonElement element)
    {
        var value = GetString(element);
        return DateOnly.TryParseExact(value, "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out var date) ? date : throw new FormatException();
    }

    private static TimeZoneInfo GetTimeZone(JsonElement element)
    {
        var zoneId = GetString(element);
        if (zoneId.Length == 0) throw new FormatException();
        return TimeZoneInfo.FindSystemTimeZoneById(zoneId);
    }

    private static void ValidateOptionalHash(JsonElement element)
    {
        if (element.ValueKind != JsonValueKind.Null) _ = DecodeHash(GetString(element));
    }

    private static byte[] DecodeHash(string value) => TryDecodeBase64Url(value, 32, out var bytes) ? bytes : throw new FormatException();
}
