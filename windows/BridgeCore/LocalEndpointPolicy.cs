using System.Net;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;

namespace Covenant.Bridge;

/// <summary>
/// Fail-closed address and certificate checks for the LAN-only HTTPS listener.
/// Only explicit RFC 1918 IPv4 addresses are accepted.
/// </summary>
public static class LocalEndpointPolicy
{
    public static bool IsAllowedAddress(IPAddress? address)
    {
        if (address is null || address.AddressFamily != System.Net.Sockets.AddressFamily.InterNetwork)
            return false;

        var bytes = address.GetAddressBytes();
        return bytes[0] == 10
            || (bytes[0] == 172 && bytes[1] is >= 16 and <= 31)
            || (bytes[0] == 192 && bytes[1] == 168);
    }

    public static void Validate(IPAddress? address, int port, X509Certificate2? certificate, DateTimeOffset? now = null)
    {
        if (!IsAllowedAddress(address))
            throw new ArgumentException("The listener must bind to an explicit RFC 1918 IPv4 address.", nameof(address));
        if (port is < 1 or > 65535)
            throw new ArgumentOutOfRangeException(nameof(port), "An explicit TCP port from 1 through 65535 is required.");
        if (certificate is null || !certificate.HasPrivateKey)
            throw new ArgumentException("A caller-supplied certificate with a private key is required.", nameof(certificate));

        var instant = now ?? DateTimeOffset.UtcNow;
        if (instant < certificate.NotBefore.ToUniversalTime() || instant > certificate.NotAfter.ToUniversalTime())
            throw new ArgumentException("The listener certificate is outside its validity period.", nameof(certificate));
    }
}

/// <summary>
/// In-memory QR field values. The protocol document does not define QR serialization or token format;
/// this type validates only the explicit field lengths and endpoint constraints. It does not consume tokens.
/// </summary>
public sealed record PairingQrFields(
    IPAddress Address,
    int Port,
    byte[] CertificateFingerprintSha256,
    byte[] PairSecret,
    byte[] PairId,
    string OneTimeToken)
{
    public void Validate()
    {
        if (!LocalEndpointPolicy.IsAllowedAddress(Address))
            throw new ArgumentException("Pairing endpoint must use an explicit RFC 1918 IPv4 address.", nameof(Address));
        if (Port is < 1 or > 65535)
            throw new ArgumentOutOfRangeException(nameof(Port));
        if (CertificateFingerprintSha256 is not { Length: 32 })
            throw new ArgumentException("Certificate SHA-256 fingerprint must be 32 bytes.", nameof(CertificateFingerprintSha256));
        if (PairSecret is not { Length: 32 })
            throw new ArgumentException("Pair secret must be 32 bytes.", nameof(PairSecret));
        if (PairId is not { Length: 16 })
            throw new ArgumentException("Pair ID must be 16 bytes.", nameof(PairId));
        if (string.IsNullOrWhiteSpace(OneTimeToken))
            throw new ArgumentException("An opaque one-time token value is required.", nameof(OneTimeToken));
    }
}

public static class CertificateFingerprint
{
    /// <summary>Returns the raw SHA-256 digest of the DER certificate. The wire encoding is intentionally unspecified.</summary>
    public static byte[] ComputeSha256(X509Certificate2 certificate)
    {
        ArgumentNullException.ThrowIfNull(certificate);
        return SHA256.HashData(certificate.RawData);
    }
}
