using System.Diagnostics;
using System.IO;
using System.Net;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using Covenant.Bridge;

namespace Covenant;

internal enum BridgeRuntimeState
{
    Stopped,
    DisabledNoPairing,
    Starting,
    Running,
    Stopping,
    Faulted
}

/// <summary>
/// Supplies already validated pairing material owned by a durable pairing implementation.
/// The runtime never generates, persists, or invents credentials.
/// </summary>
internal interface IBridgePairingProvider
{
    ValueTask<BridgeRuntimePairing?> LoadAsync(CancellationToken cancellationToken);
}

/// <summary>
/// Pairing material transferred from the provider to the runtime service.
/// The service owns and disposes the certificate and credentials after loading.
/// </summary>
internal sealed class BridgeRuntimePairing
{
    internal BridgeRuntimePairing(
        IPAddress bindAddress,
        int port,
        X509Certificate2 certificate,
        ReadOnlySpan<byte> certificateFingerprintSha256,
        BridgePairCredentials credentials)
    {
        ArgumentNullException.ThrowIfNull(bindAddress);
        ArgumentNullException.ThrowIfNull(certificate);
        ArgumentNullException.ThrowIfNull(credentials);
        if (certificateFingerprintSha256.Length != 32)
            throw new ArgumentException("Certificate SHA-256 fingerprint must be 32 bytes.", nameof(certificateFingerprintSha256));

        BindAddress = bindAddress;
        Port = port;
        Certificate = certificate;
        CertificateFingerprintSha256 = certificateFingerprintSha256.ToArray();
        Credentials = credentials;
    }

    internal IPAddress BindAddress { get; }
    internal int Port { get; }
    internal X509Certificate2 Certificate { get; }
    internal byte[] CertificateFingerprintSha256 { get; }
    internal BridgePairCredentials Credentials { get; }
}

/// <summary>
/// Explicit fail-closed provider used until QR pairing and secure persistence exist.
/// It intentionally returns no credentials and therefore cannot start a listener.
/// </summary>
internal sealed class UnconfiguredBridgePairingProvider : IBridgePairingProvider
{
    public ValueTask<BridgeRuntimePairing?> LoadAsync(CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        Trace.TraceInformation("Bridge runtime disabled: pairing persistence and QR enrollment are not configured.");
        return ValueTask.FromResult<BridgeRuntimePairing?>(null);
    }
}

/// <summary>
/// Owns the Windows bridge listener lifecycle. Pairing material is required before any
/// listener is constructed; failures leave the bridge stopped and do not affect the app UI.
/// </summary>
internal sealed class BridgeRuntimeService : IAsyncDisposable
{
    private readonly TaskStore _store;
    private readonly IBridgePairingProvider _pairingProvider;
    private readonly Action<BridgeRuntimeState, string>? _diagnosticSink;
    private readonly SemaphoreSlim _lifecycleGate = new(1, 1);
    private BridgeHttpsListener? _listener;
    private BridgePairGeneration? _pairGeneration;
    private X509Certificate2? _certificate;
    private bool _disposed;

    internal BridgeRuntimeService(
        TaskStore store,
        IBridgePairingProvider pairingProvider,
        Action<BridgeRuntimeState, string>? diagnosticSink = null)
    {
        _store = store ?? throw new ArgumentNullException(nameof(store));
        _pairingProvider = pairingProvider ?? throw new ArgumentNullException(nameof(pairingProvider));
        _diagnosticSink = diagnosticSink;
    }

    internal BridgeRuntimeState State { get; private set; } = BridgeRuntimeState.Stopped;
    internal string LastDiagnostic { get; private set; } = "Bridge runtime is stopped.";

    internal async Task StartAsync(CancellationToken cancellationToken = default)
    {
        await _lifecycleGate.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            if (State == BridgeRuntimeState.Running || State == BridgeRuntimeState.Starting)
                return;

            SetState(BridgeRuntimeState.Starting, "Bridge runtime is loading trusted pairing configuration.");
            BridgeRuntimePairing? pairing = null;
            BridgePairGeneration? generation = null;
            BridgeHttpsListener? listener = null;
            try
            {
                pairing = await _pairingProvider.LoadAsync(cancellationToken).ConfigureAwait(false);
                if (pairing is null)
                {
                    SetState(
                        BridgeRuntimeState.DisabledNoPairing,
                        "Bridge runtime disabled: no persisted pairing credentials are available; listener was not opened.");
                    return;
                }

                ValidatePairing(pairing);
                generation = new BridgePairGeneration(pairing.Credentials);
                listener = new BridgeHttpsListener(
                    pairing.BindAddress,
                    pairing.Port,
                    pairing.Certificate,
                    generation,
                    new TaskStoreBridgeRequestProcessor(_store));

                await listener.StartAsync(cancellationToken).ConfigureAwait(false);
                _pairGeneration = generation;
                _listener = listener;
                _certificate = pairing.Certificate;
                generation = null;
                listener = null;
                pairing = null;
                SetState(BridgeRuntimeState.Running, "Bridge runtime is listening with persisted pairing credentials.");
            }
            catch (OperationCanceledException)
            {
                listener = await DisposeListenerAsync(listener).ConfigureAwait(false);
                generation?.Dispose();
                pairing?.Credentials.Dispose();
                pairing?.Certificate.Dispose();
                SetState(BridgeRuntimeState.Stopped, "Bridge runtime start was cancelled; listener was not left running.");
                throw;
            }
            catch (Exception exception)
            {
                listener = await DisposeListenerAsync(listener).ConfigureAwait(false);
                generation?.Dispose();
                pairing?.Credentials.Dispose();
                pairing?.Certificate.Dispose();
                SetState(BridgeRuntimeState.Faulted, $"Bridge runtime failed closed: {exception.GetType().Name}: {exception.Message}");
            }
        }
        finally
        {
            _lifecycleGate.Release();
        }
    }

    internal async Task StopAsync(CancellationToken cancellationToken = default)
    {
        await _lifecycleGate.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            if (_disposed)
                return;
            if (_listener is null && _pairGeneration is null && _certificate is null)
            {
                SetState(BridgeRuntimeState.Stopped, "Bridge runtime is stopped.");
                return;
            }

            SetState(BridgeRuntimeState.Stopping, "Bridge runtime is stopping.");
            var listener = _listener;
            _listener = null;
            try
            {
                if (listener is not null)
                    await listener.StopAsync(cancellationToken).ConfigureAwait(false);
            }
            finally
            {
                if (listener is not null)
                    await listener.DisposeAsync().ConfigureAwait(false);
                _pairGeneration?.Dispose();
                _pairGeneration = null;
                _certificate?.Dispose();
                _certificate = null;
            }

            SetState(BridgeRuntimeState.Stopped, "Bridge runtime is stopped.");
        }
        finally
        {
            _lifecycleGate.Release();
        }
    }

    public async ValueTask DisposeAsync()
    {
        if (_disposed)
            return;

        await StopAsync().ConfigureAwait(false);
        _disposed = true;
        _lifecycleGate.Dispose();
    }

    private static void ValidatePairing(BridgeRuntimePairing pairing)
    {
        LocalEndpointPolicy.Validate(pairing.BindAddress, pairing.Port, pairing.Certificate);
        var computedFingerprint = CertificateFingerprint.ComputeSha256(pairing.Certificate);
        if (!CryptographicOperations.FixedTimeEquals(computedFingerprint, pairing.CertificateFingerprintSha256))
            throw new InvalidDataException("The persisted certificate fingerprint does not match the certificate private key.");
    }

    private static async Task<BridgeHttpsListener?> DisposeListenerAsync(BridgeHttpsListener? listener)
    {
        if (listener is not null)
            await listener.DisposeAsync().ConfigureAwait(false);
        return null;
    }

    private void SetState(BridgeRuntimeState state, string diagnostic)
    {
        State = state;
        LastDiagnostic = diagnostic;
        switch (state)
        {
            case BridgeRuntimeState.Faulted:
                Trace.TraceError(diagnostic);
                break;
            case BridgeRuntimeState.DisabledNoPairing:
            case BridgeRuntimeState.Stopped:
                Trace.TraceInformation(diagnostic);
                break;
            default:
                Trace.TraceInformation(diagnostic);
                break;
        }

        try
        {
            _diagnosticSink?.Invoke(state, diagnostic);
        }
        catch (Exception exception)
        {
            Trace.TraceWarning($"Bridge runtime diagnostic sink failed: {exception.Message}");
        }
    }
}
