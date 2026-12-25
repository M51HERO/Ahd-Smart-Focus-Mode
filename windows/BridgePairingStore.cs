using System.IO;
using System.Net;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json;
using Covenant.Bridge;

namespace Covenant;

/// <summary>The active generation and its listener key share one current-user protected record.</summary>
internal sealed class BridgePairingStore(string path)
{
    private const int MaxFileBytes = 64 * 1024;
    private static byte[] Entropy => "Covenant Bridge v1"u8.ToArray();

    internal BridgeRuntimePairing? Load()
    {
        byte[] protectedBytes;
        try
        {
            using var stream = File.OpenRead(path);
            if (stream.Length is < 1 or > MaxFileBytes)
                throw new InvalidDataException("Invalid pairing file length.");
            protectedBytes = new byte[checked((int)stream.Length)];
            stream.ReadExactly(protectedBytes);
            if (stream.ReadByte() != -1) throw new InvalidDataException("The pairing file changed while reading.");
        }
        catch (FileNotFoundException) { return null; }
        catch (DirectoryNotFoundException) { return null; }

        var clear = ProtectedData.Unprotect(protectedBytes, Entropy, DataProtectionScope.CurrentUser);
        X509Certificate2? certificate = null;
        try
        {
            if (clear.Length <= 1 + 4 + 16 + 32 + 2)
                throw new InvalidDataException("Invalid pairing record length.");
            using var stream = new MemoryStream(clear, writable: false);
            using var reader = new BinaryReader(stream);
            if (reader.ReadByte() != 1) throw new InvalidDataException("Unsupported pairing file version.");
            var address = new IPAddress(reader.ReadBytes(4));
            var pairId = reader.ReadBytes(16);
            var secret = reader.ReadBytes(32);
            var port = reader.ReadUInt16();
            var pfx = reader.ReadBytes(checked((int)(stream.Length - stream.Position)));
            try
            {
                certificate = LoadListenerCertificate(pfx);
                LocalEndpointPolicy.Validate(address, port, certificate);
                var pairing = new BridgeRuntimePairing(address, port, certificate,
                    new BridgePairCredentials(secret, pairId), ProtocolV1MessageVerifier.EncodeBase64Url(pairId));
                certificate = null;
                return pairing;
            }
            finally
            {
                CryptographicOperations.ZeroMemory(secret);
                CryptographicOperations.ZeroMemory(pfx);
            }
        }
        finally
        {
            certificate?.Dispose();
            CryptographicOperations.ZeroMemory(clear);
        }
    }

    // Schannel needs access to the private key during the server handshake. A non-persistent
    // user key set provides that access until the loaded certificate is disposed.
    internal static X509Certificate2 LoadListenerCertificate(byte[] pkcs12) => X509CertificateLoader.LoadPkcs12(
        pkcs12, (string?)null, X509KeyStorageFlags.UserKeySet | X509KeyStorageFlags.Exportable);

    internal void Save(IPAddress address, int port, X509Certificate2 certificate, byte[] pairId, byte[] secret)
    {
        LocalEndpointPolicy.Validate(address, port, certificate);
        if (pairId.Length != 16 || secret.Length != 32) throw new ArgumentException("Invalid pairing credential length.");
        var pfx = certificate.Export(X509ContentType.Pkcs12);
        var clear = new byte[checked(1 + 4 + 16 + 32 + 2 + pfx.Length)];
        byte[] protectedBytes;
        try
        {
            using var stream = new MemoryStream(clear, writable: true);
            using var writer = new BinaryWriter(stream);
            writer.Write((byte)1);
            writer.Write(address.GetAddressBytes());
            writer.Write(pairId);
            writer.Write(secret);
            writer.Write((ushort)port);
            writer.Write(pfx);
            protectedBytes = ProtectedData.Protect(clear, Entropy, DataProtectionScope.CurrentUser);
        }
        finally
        {
            CryptographicOperations.ZeroMemory(pfx);
            CryptographicOperations.ZeroMemory(clear);
        }

        var directory = Path.GetDirectoryName(Path.GetFullPath(path))!;
        Directory.CreateDirectory(directory);
        var temporary = Path.Combine(directory, $".{Guid.NewGuid():N}.pairing.tmp");
        try
        {
            using (var stream = new FileStream(temporary, FileMode.CreateNew, FileAccess.Write, FileShare.None,
                       bufferSize: 4096, FileOptions.WriteThrough))
            {
                stream.Write(protectedBytes);
                stream.Flush(flushToDisk: true);
            }
            File.Move(temporary, path, overwrite: true);
        }
        finally
        {
            try { File.Delete(temporary); }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }
    }
}

internal sealed record BridgeRuntimePairing(
    IPAddress Address, int Port, X509Certificate2 Certificate, BridgePairCredentials Credentials, string PairId);

internal sealed record PairingInvitation(string QrPayload, DateTimeOffset ExpiresAt, Action Cancel);

/// <summary>In-memory offers disappear on restart. A successful consume persists exactly one new active generation.</summary>
internal sealed class BridgePairingOffers(
    BridgePairingStore store, IPAddress address, int port, X509Certificate2 certificate,
    string? initialPairId = null, TimeProvider? time = null) : IBridgePairEnrollment, IDisposable
{
    private readonly object _gate = new();
    private readonly TimeProvider _time = time ?? TimeProvider.System;
    private Offer? _offer;
    private ITimer? _expiry;
    private bool _disposed;
    private string? _activePairId = initialPairId;
    internal string? ActivePairId => Volatile.Read(ref _activePairId);

    internal PairingInvitation Generate()
    {
        lock (_gate)
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            ClearOffer();
            var current = new Offer(_time.GetTimestamp());
            var payload = JsonSerializer.Serialize(new
            {
                certificateSha256 = Encode(CertificateFingerprint.ComputeSha256(certificate)),
                endpoint = FormattableString.Invariant($"https://{address}:{port}/v1/bridge"),
                pairId = Encode(current.PairId),
                pairSecret = Encode(current.Secret),
                token = Encode(current.Token),
                version = 1
            });
            var expires = _time.GetUtcNow().AddMinutes(5);
            _offer = current;
            _expiry = _time.CreateTimer(_ => Cancel(current), null, TimeSpan.FromMinutes(5), Timeout.InfiniteTimeSpan);
            return new PairingInvitation(payload, expires, () => Cancel(current));
        }
    }

    public BridgePairCredentials? Consume(ReadOnlySpan<byte> body)
    {
        lock (_gate)
        {
            if (_disposed || _offer is not { } offer) return null;
            if (_time.GetElapsedTime(offer.Created) >= TimeSpan.FromMinutes(5))
            {
                ClearOffer();
                return null;
            }
            // Canonical ASCII JSON with fixed fields and base64url identifiers has one wire representation.
            var expected = System.Text.Encoding.ASCII.GetBytes($$"""{"pairId":"{{Encode(offer.PairId)}}","token":"{{Encode(offer.Token)}}"}""");
            try
            {
                if (!CryptographicOperations.FixedTimeEquals(body, expected)) return null;
                var replacement = new BridgePairCredentials(offer.Secret, offer.PairId);
                try
                {
                    store.Save(address, port, certificate, offer.PairId, offer.Secret);
                }
                catch
                {
                    replacement.Dispose();
                    throw;
                }
                Volatile.Write(ref _activePairId, Encode(offer.PairId));
                ClearOffer();
                return replacement;
            }
            finally { CryptographicOperations.ZeroMemory(expected); }
        }
    }

    private void Cancel(Offer expected)
    {
        lock (_gate) { if (ReferenceEquals(expected, _offer)) ClearOffer(); }
    }

    private void ClearOffer()
    {
        _expiry?.Dispose();
        _expiry = null;
        _offer?.Dispose();
        _offer = null;
    }

    public void Dispose()
    {
        lock (_gate)
        {
            _disposed = true;
            ClearOffer();
        }
    }

    private static string Encode(byte[] value) => ProtocolV1MessageVerifier.EncodeBase64Url(value);

    private sealed class Offer(long created) : IDisposable
    {
        internal long Created { get; } = created;
        internal byte[] PairId { get; } = RandomNumberGenerator.GetBytes(16);
        internal byte[] Secret { get; } = RandomNumberGenerator.GetBytes(32);
        internal byte[] Token { get; } = RandomNumberGenerator.GetBytes(16);
        public void Dispose()
        {
            CryptographicOperations.ZeroMemory(Secret);
            CryptographicOperations.ZeroMemory(Token);
        }
    }
}
