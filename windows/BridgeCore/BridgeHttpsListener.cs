using System.Net;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Http.Features;
using Microsoft.AspNetCore.Server.Kestrel.Core;
using Microsoft.AspNetCore.Server.Kestrel.Https;
using Microsoft.Extensions.Logging;

namespace Covenant.Bridge;

/// <summary>In-memory credentials supplied by the pairing store. This type does not create or persist secrets.</summary>
public sealed class BridgePairCredentials : IDisposable
{
    private readonly byte[] _secret;
    private readonly byte[] _pairId;
    private bool _disposed;

    public BridgePairCredentials(ReadOnlySpan<byte> pairSecret, ReadOnlySpan<byte> pairId)
    {
        if (pairSecret.Length != 32) throw new ArgumentException("Pair secret must be 32 bytes.", nameof(pairSecret));
        if (pairId.Length != 16) throw new ArgumentException("Pair ID must be 16 bytes.", nameof(pairId));
        _secret = pairSecret.ToArray();
        _pairId = pairId.ToArray();
    }

    internal ReadOnlySpan<byte> Secret => _disposed ? throw new ObjectDisposedException(nameof(BridgePairCredentials)) : _secret;
    internal ReadOnlySpan<byte> PairId => _disposed ? throw new ObjectDisposedException(nameof(BridgePairCredentials)) : _pairId;

    public void Dispose()
    {
        if (_disposed) return;
        CryptographicOperations.ZeroMemory(_secret);
        CryptographicOperations.ZeroMemory(_pairId);
        _disposed = true;
    }
}

public sealed record BridgeSignedResponse(byte[]? Body, string? Signature, int StatusCode = 200)
{
    public static BridgeSignedResponse NoContent() => new(null, null, StatusCodes.Status204NoContent);
}

/// <summary>
/// The implementation must durably check and record pair ID, nonce, and per-direction sequence before
/// applying the message, and must preserve the protocol's transactional event rules. The credentials
/// argument is the same generation snapshot that authenticated the request.
/// </summary>
public interface IBridgeRequestProcessor
{
    Task<BridgeSignedResponse> ProcessAsync(
        BridgeMessage message, BridgePairCredentials credentials, CancellationToken cancellationToken);
}

/// <summary>Consumes an enrollment offer and durably publishes the new pairing before returning it.</summary>
public interface IBridgePairEnrollment
{
    BridgePairCredentials? Consume(ReadOnlySpan<byte> body);
}

/// <summary>
/// Serializes request authentication/application with pairing replacement. A request holds this gate
/// from verification through response signing, so a replacement cannot race an authenticated message.
/// </summary>
public sealed class BridgePairGeneration : IDisposable
{
    private readonly SemaphoreSlim _gate = new(1, 1);
    private BridgePairCredentials? _credentials;
    private bool _disposed;

    public BridgePairGeneration(BridgePairCredentials? credentials = null)
    {
        _credentials = credentials;
    }

    internal async Task<T> ExecuteAsync<T>(
        Func<BridgePairCredentials?, Task<T>> operation, CancellationToken cancellationToken)
    {
        ArgumentNullException.ThrowIfNull(operation);
        await _gate.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            return await operation(_credentials).ConfigureAwait(false);
        }
        finally
        {
            _gate.Release();
        }
    }

    internal async Task ExecuteAsync(
        Func<BridgePairCredentials?, Task> operation, CancellationToken cancellationToken)
    {
        ArgumentNullException.ThrowIfNull(operation);
        await _gate.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            await operation(_credentials).ConfigureAwait(false);
        }
        finally
        {
            _gate.Release();
        }
    }

    /// <summary>Replaces the active generation. The caller must not invoke this from ExecuteAsync.</summary>
    public void Replace(BridgePairCredentials replacement)
    {
        ArgumentNullException.ThrowIfNull(replacement);
        _gate.Wait();
        try
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            var previous = _credentials;
            _credentials = replacement;
            previous?.Dispose();
        }
        catch
        {
            replacement.Dispose();
            throw;
        }
        finally
        {
            _gate.Release();
        }
    }

    internal async Task<bool> EnrollAsync(IBridgePairEnrollment enrollment, byte[] body, CancellationToken cancellationToken)
    {
        await _gate.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            var replacement = enrollment.Consume(body);
            if (replacement is null) return false;
            var previous = _credentials;
            _credentials = replacement;
            previous?.Dispose();
            return true;
        }
        finally
        {
            _gate.Release();
        }
    }

    public void Dispose()
    {
        _gate.Wait();
        try
        {
            if (_disposed) return;
            _disposed = true;
            _credentials?.Dispose();
        }
        finally
        {
            _gate.Release();
        }
    }
}

/// <summary>HTTPS-only PROTOCOL_V1 transport bound to one explicit private IPv4 address and TCP port.</summary>
public sealed class BridgeHttpsListener : IAsyncDisposable
{
    private const int MaxBodyBytes = 64 * 1024;
    private readonly WebApplication _application;
    private readonly BridgePairGeneration _pairGeneration;
    private readonly IBridgeRequestProcessor _processor;
    private readonly X509Certificate2 _certificate;
    private readonly bool _ownsPairGeneration;
    private readonly IBridgePairEnrollment? _enrollment;
    private bool _started;

    public BridgeHttpsListener(
        IPAddress bindAddress,
        int port,
        X509Certificate2 certificate,
        BridgePairCredentials pair,
        IBridgeRequestProcessor processor)
        : this(bindAddress, port, certificate, new BridgePairGeneration(pair), processor, true)
    {
    }

    public BridgeHttpsListener(
        IPAddress bindAddress,
        int port,
        X509Certificate2 certificate,
        BridgePairGeneration pairGeneration,
        IBridgeRequestProcessor processor,
        IBridgePairEnrollment? enrollment = null)
        : this(bindAddress, port, certificate, pairGeneration, processor, false, enrollment)
    {
    }

    private BridgeHttpsListener(
        IPAddress bindAddress,
        int port,
        X509Certificate2 certificate,
        BridgePairGeneration pairGeneration,
        IBridgeRequestProcessor processor,
        bool ownsPairGeneration,
        IBridgePairEnrollment? enrollment = null)
    {
        LocalEndpointPolicy.Validate(bindAddress, port, certificate);
        ArgumentNullException.ThrowIfNull(pairGeneration);
        ArgumentNullException.ThrowIfNull(processor);
        _pairGeneration = pairGeneration;
        _processor = processor;
        _certificate = certificate;
        _ownsPairGeneration = ownsPairGeneration;
        _enrollment = enrollment;
        BindAddress = bindAddress;
        Port = port;

        var builder = WebApplication.CreateSlimBuilder();
        builder.Logging.ClearProviders();
        builder.WebHost.ConfigureKestrel(server =>
        {
            server.AddServerHeader = false;
            server.Limits.MaxRequestBodySize = MaxBodyBytes;
            server.Listen(bindAddress, port, listen =>
            {
                listen.Protocols = HttpProtocols.Http1;
                listen.UseHttps(https =>
                {
                    https.ServerCertificate = certificate;
                    https.SslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13;
                    https.ClientCertificateMode = ClientCertificateMode.NoCertificate;
                });
            });
        });
        _application = builder.Build();
        _application.Run(HandleRequestAsync);
    }

    public IPAddress BindAddress { get; }
    public int Port { get; }
    public Uri Endpoint => new($"https://{BindAddress}:{Port}/v1/bridge");

    public async Task StartAsync(CancellationToken cancellationToken = default)
    {
        if (_started) throw new InvalidOperationException("Listener is already started.");
        await _application.StartAsync(cancellationToken).ConfigureAwait(false);
        _started = true;
    }

    public async Task StopAsync(CancellationToken cancellationToken = default)
    {
        if (!_started) return;
        await _application.StopAsync(cancellationToken).ConfigureAwait(false);
        _started = false;
    }

    public async ValueTask DisposeAsync()
    {
        await _application.DisposeAsync().ConfigureAwait(false);
        if (_ownsPairGeneration) _pairGeneration.Dispose();
    }

    private async Task HandleRequestAsync(HttpContext context)
    {
        context.Response.Headers.Connection = "close";
        context.Response.Headers.CacheControl = "no-store";
        context.Response.Headers.Pragma = "no-cache";

        var requestFeature = context.Features.Get<IHttpRequestFeature>();
        var isEnrollment = requestFeature?.RawTarget == "/v1/pair" && _enrollment is not null;
        if ((!isEnrollment && requestFeature?.RawTarget != "/v1/bridge") || !HttpMethods.IsPost(context.Request.Method))
        {
            context.Response.StatusCode = StatusCodes.Status404NotFound;
            return;
        }

        if (!IsRequiredContentType(context.Request.ContentType))
        {
            context.Response.StatusCode = StatusCodes.Status415UnsupportedMediaType;
            return;
        }
        if (context.Request.Headers.ContainsKey("Content-Encoding"))
        {
            context.Response.StatusCode = StatusCodes.Status415UnsupportedMediaType;
            return;
        }
        if (context.Request.Headers.ContainsKey("Transfer-Encoding") || context.Request.ContentLength is null)
        {
            context.Response.StatusCode = StatusCodes.Status411LengthRequired;
            return;
        }
        if (context.Request.Headers["Content-Length"].Count != 1)
        {
            await WriteGenericAsync(context, StatusCodes.Status400BadRequest, "{\"code\":\"invalid_message\"}").ConfigureAwait(false);
            return;
        }
        var bodyLimit = isEnrollment ? 256 : MaxBodyBytes;
        if (context.Request.ContentLength <= 0 || context.Request.ContentLength > bodyLimit)
        {
            context.Response.StatusCode = StatusCodes.Status413PayloadTooLarge;
            return;
        }

        byte[] body;
        try
        {
            body = new byte[checked((int)context.Request.ContentLength.Value)];
            await context.Request.Body.ReadExactlyAsync(body, context.RequestAborted).ConfigureAwait(false);
        }
        catch (Exception ex) when (ex is IOException or EndOfStreamException or OperationCanceledException or OverflowException)
        {
            context.Response.StatusCode = StatusCodes.Status400BadRequest;
            return;
        }

        if (isEnrollment)
        {
            try
            {
                if (await _pairGeneration.EnrollAsync(_enrollment!, body, context.RequestAborted).ConfigureAwait(false))
                    context.Response.StatusCode = StatusCodes.Status204NoContent;
                else
                    await WriteGenericAsync(context, StatusCodes.Status401Unauthorized, """{"code":"unauthorized"}""").ConfigureAwait(false);
            }
            catch (Exception) when (!context.RequestAborted.IsCancellationRequested)
            {
                context.Response.StatusCode = StatusCodes.Status503ServiceUnavailable;
            }
            finally
            {
                CryptographicOperations.ZeroMemory(body);
            }
            return;
        }

        await _pairGeneration.ExecuteAsync(async pair =>
        {
            if (pair is null)
            {
                await WriteGenericAsync(context, StatusCodes.Status401Unauthorized, """{"code":"unauthorized"}""").ConfigureAwait(false);
                return;
            }
            var signatures = context.Request.Headers["X-Covenant-Signature"];
            var verified = ProtocolV1MessageVerifier.Verify(body, signatures.Count == 1 ? signatures[0] : null, pair.Secret, pair.PairId, "phone_to_pc");
            if (!verified.IsValid)
            {
                if (verified.Failure == MessageVerificationFailure.Unauthorized)
                    await WriteGenericAsync(context, StatusCodes.Status401Unauthorized, "{\"code\":\"unauthorized\"}").ConfigureAwait(false);
                else
                    await WriteGenericAsync(context, StatusCodes.Status400BadRequest, "{\"code\":\"invalid_message\"}").ConfigureAwait(false);
                return;
            }

            try
            {
                var response = await _processor.ProcessAsync(verified.Message!, pair, context.RequestAborted).ConfigureAwait(false);
                if (response.Body is null || response.Signature is null)
                {
                    if (response.StatusCode != StatusCodes.Status204NoContent)
                    {
                        context.Response.StatusCode = StatusCodes.Status503ServiceUnavailable;
                        return;
                    }

                    context.Response.StatusCode = response.StatusCode;
                    return;
                }

                var responseCheck = ProtocolV1MessageVerifier.Verify(response.Body, response.Signature, pair.Secret, pair.PairId, "pc_to_phone");
                if (!responseCheck.IsValid || responseCheck.Message!.MessageType != "poll_response" && responseCheck.Message.MessageType != "error")
                {
                    context.Response.StatusCode = StatusCodes.Status503ServiceUnavailable;
                    return;
                }
                context.Response.StatusCode = response.StatusCode;
                context.Response.ContentType = "application/json; charset=utf-8";
                context.Response.ContentLength = response.Body.Length;
                context.Response.Headers["X-Covenant-Signature"] = response.Signature;
                await context.Response.Body.WriteAsync(response.Body, context.RequestAborted).ConfigureAwait(false);
            }
            catch (OperationCanceledException) when (context.RequestAborted.IsCancellationRequested)
            {
                // The client closed the single-request connection. Do not emit details or log message content.
            }
            catch
            {
                context.Response.StatusCode = StatusCodes.Status503ServiceUnavailable;
            }
        }, context.RequestAborted).ConfigureAwait(false);
    }

    private static bool IsRequiredContentType(string? contentType)
    {
        if (string.IsNullOrWhiteSpace(contentType)) return false;
        var parts = contentType.Split(';', StringSplitOptions.TrimEntries);
        return parts.Length == 2
            && string.Equals(parts[0], "application/json", StringComparison.OrdinalIgnoreCase)
            && parts[1].StartsWith("charset=", StringComparison.OrdinalIgnoreCase)
            && string.Equals(parts[1][8..].Trim(' ', '"'), "utf-8", StringComparison.OrdinalIgnoreCase);
    }

    private static async Task WriteGenericAsync(HttpContext context, int status, string body)
    {
        var bytes = System.Text.Encoding.UTF8.GetBytes(body);
        context.Response.StatusCode = status;
        context.Response.ContentType = "application/json; charset=utf-8";
        context.Response.ContentLength = bytes.Length;
        await context.Response.Body.WriteAsync(bytes, context.RequestAborted).ConfigureAwait(false);
    }
}
