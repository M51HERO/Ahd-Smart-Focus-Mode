using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using Covenant.Bridge;

namespace Covenant;

internal enum BridgeRuntimeState
{
    Stopped,
    NotPaired,
    AwaitingPhone,
    Paired,
    Unavailable
}

/// <summary>Owns one pinned HTTPS listener, its certificate and its active generation.</summary>
internal sealed class BridgeRuntimeService : IAsyncDisposable
{
    private readonly TaskStore _tasks;
    private readonly BridgePairingStore _store;
    private readonly SemaphoreSlim _lifecycle = new(1, 1);
    private BridgeHttpsListener? _listener;
    private BridgePairGeneration? _generation;
    private BridgePairingOffers? _offers;
    private X509Certificate2? _certificate;
    private bool _disposed;

    internal const int DefaultPort = 55382;
    private BridgeRuntimeState _state = BridgeRuntimeState.Stopped;
    internal BridgeRuntimeState State => ActivePairId is not null ? BridgeRuntimeState.Paired : _state;
    internal IPAddress? Address => _listener?.BindAddress;
    internal string? ActivePairId => _offers?.ActivePairId;

    internal BridgeRuntimeService(TaskStore tasks, string? path = null)
    {
        _tasks = tasks;
        _store = new BridgePairingStore(path ?? Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Covenant", "pairing.dpapi"));
    }

    internal async Task StartAsync(CancellationToken cancellationToken = default)
    {
        await _lifecycle.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            if (_listener is not null) return;
            var pairing = _store.Load();
            if (pairing is null)
            {
                _state = BridgeRuntimeState.NotPaired;
                return;
            }
            await OpenAsync(pairing.Address, pairing.Port, pairing.Certificate, pairing.Credentials,
                pairing.PairId, cancellationToken).ConfigureAwait(false);
        }
        catch (OperationCanceledException) { throw; }
        catch (Exception exception)
        {
            _state = BridgeRuntimeState.Unavailable;
            Trace.TraceWarning("Covenant bridge unavailable ({0}).", exception.GetType().Name);
        }
        finally { _lifecycle.Release(); }
    }

    internal async Task<PairingInvitation> CreateInvitationAsync(IPAddress address, CancellationToken cancellationToken = default)
    {
        if (!LocalEndpointPolicy.IsAllowedAddress(address))
            throw new ArgumentException("Select an explicit private IPv4 address.", nameof(address));
        await _lifecycle.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            if (!Equals(Address, address) || _certificate is null || _certificate.NotAfter.ToUniversalTime() <= DateTime.UtcNow)
            {
                await CloseAsync().ConfigureAwait(false);
                var certificate = CreateCertificate(address, DateTimeOffset.UtcNow);
                await OpenAsync(address, DefaultPort, certificate, null, null, cancellationToken).ConfigureAwait(false);
            }
            return _offers!.Generate();
        }
        catch (OperationCanceledException) { throw; }
        catch
        {
            if (_listener is null) _state = BridgeRuntimeState.Unavailable;
            throw;
        }
        finally { _lifecycle.Release(); }
    }

    private async Task OpenAsync(IPAddress address, int port, X509Certificate2 certificate,
        BridgePairCredentials? credentials, string? pairId, CancellationToken cancellationToken)
    {
        var generation = new BridgePairGeneration(credentials);
        var offers = new BridgePairingOffers(_store, address, port, certificate, pairId);
        BridgeHttpsListener? listener = null;
        try
        {
            listener = new BridgeHttpsListener(address, port, certificate, generation,
                new TaskStoreBridgeRequestProcessor(_tasks), offers);
            await listener.StartAsync(cancellationToken).ConfigureAwait(false);
            _listener = listener;
            _generation = generation;
            _offers = offers;
            _certificate = certificate;
            _state = pairId is null ? BridgeRuntimeState.AwaitingPhone : BridgeRuntimeState.Paired;
        }
        catch
        {
            try { if (listener is not null) await listener.DisposeAsync().ConfigureAwait(false); }
            finally
            {
                generation.Dispose();
                offers.Dispose();
                certificate.Dispose();
            }
            throw;
        }
    }

    private async Task CloseAsync()
    {
        var listener = _listener;
        _listener = null;
        try
        {
            if (listener is not null)
            {
                using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(5));
                try { await listener.StopAsync(timeout.Token).ConfigureAwait(false); }
                finally { await listener.DisposeAsync().ConfigureAwait(false); }
            }
        }
        finally
        {
            _offers?.Dispose();
            _offers = null;
            _generation?.Dispose();
            _generation = null;
            _certificate?.Dispose();
            _certificate = null;
            _state = BridgeRuntimeState.Stopped;
        }
    }

    public async ValueTask DisposeAsync()
    {
        // Keep the semaphore alive so a concurrently queued caller can observe the disposed state.
        await _lifecycle.WaitAsync().ConfigureAwait(false);
        try
        {
            if (_disposed) return;
            _disposed = true;
            await CloseAsync().ConfigureAwait(false);
        }
        finally { _lifecycle.Release(); }
    }

    internal static X509Certificate2 CreateCertificate(IPAddress address, DateTimeOffset now)
    {
        using var signingKey = RSA.Create(2048);
        var request = new CertificateRequest("CN=The Covenant LAN", signingKey, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1);
        var san = new SubjectAlternativeNameBuilder();
        san.AddIpAddress(address);
        request.CertificateExtensions.Add(san.Build());
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(
            X509KeyUsageFlags.DigitalSignature | X509KeyUsageFlags.KeyEncipherment, true));
        request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(new OidCollection { new("1.3.6.1.5.5.7.3.1") }, false));
        using var created = request.CreateSelfSigned(now.AddMinutes(-5), now.AddYears(5));
        var pfx = created.Export(X509ContentType.Pkcs12);
        try { return BridgePairingStore.LoadListenerCertificate(pfx); }
        finally { CryptographicOperations.ZeroMemory(pfx); }
    }

    internal static IPAddress[] LocalAddresses() => NetworkInterface.GetAllNetworkInterfaces()
        .Where(adapter => adapter.OperationalStatus == OperationalStatus.Up &&
            adapter.NetworkInterfaceType is NetworkInterfaceType.Wireless80211 or NetworkInterfaceType.Ethernet
                or NetworkInterfaceType.GigabitEthernet or NetworkInterfaceType.FastEthernetFx or NetworkInterfaceType.FastEthernetT)
        .SelectMany(adapter => adapter.GetIPProperties().UnicastAddresses)
        .Select(item => item.Address)
        .Where(LocalEndpointPolicy.IsAllowedAddress)
        .Distinct()
        .ToArray();
}
