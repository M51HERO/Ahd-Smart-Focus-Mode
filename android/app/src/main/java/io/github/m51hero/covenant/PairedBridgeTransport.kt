package io.github.m51hero.covenant

import java.io.IOException
import java.io.InputStream
import java.net.ProtocolException
import java.net.Proxy
import java.net.URL
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.PKIXParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509CertSelector
import java.security.cert.X509Certificate
import java.time.Clock
import java.util.Date
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Blocking, one-generation PROTOCOL_V1 HTTPS client. Call off the main thread and discard it on
 * re-pairing. Replies are authenticated, not replay-checked or applied; the caller owns that state.
 */
internal class PairedBridgeTransport(private val credentials: PairingCredentials) {
    private val endpoint = bridgeUrl(credentials.endpoint)

    fun exchange(request: ProtocolV1SignedMessage): ProtocolV1Message =
        submit(request, "poll_request") ?: throw ProtocolException("Missing bridge poll response.")

    fun acknowledge(request: ProtocolV1SignedMessage) {
        if (submit(request, "ack") != null) throw ProtocolException("Bridge did not accept the acknowledgement.")
    }

    fun pair(invitation: BridgeInvitation) {
        require(invitation.credentials === credentials) { "Invitation does not match these credentials." }
        val body = invitation.confirmationBody()
        try {
            post(URL(endpoint, "/v1/pair"), body, null) { connection ->
                requireEmptySuccess(connection, connection.responseCode)
            }
        } finally {
            body.fill(0)
        }
    }

    private fun submit(request: ProtocolV1SignedMessage, requestType: String): ProtocolV1Message? {
        require(request.body.size in 1..ProtocolV1Codec.MAX_BODY_BYTES) { "Invalid request body size." }
        val body = request.body.copyOf()
        val secret = credentials.pairSecret
        try {
            val pairId = credentials.pairId
            val sent = ProtocolV1Codec.verifyAndParse(secret, body, request.signature, pairId, "phone_to_pc")
            require(sent.messageType == requestType) {
                "Unsupported bridge request type."
            }

            return post(endpoint, body, request.signature) { connection ->
                val status = connection.responseCode
                if (requestType == "ack" && status == HttpsURLConnection.HTTP_NO_CONTENT) {
                    requireEmptySuccess(connection, status)
                    return@post null
                }
                if (status != HttpsURLConnection.HTTP_OK) {
                    throw ProtocolException("Unexpected bridge HTTP status: $status.")
                }
                val framing = BridgeResponseFraming.parse(connection.headerFields)
                val received = connection.inputStream.use(framing::readBody)
                val message = ProtocolV1Codec.verifyAndParse(
                    secret, received, framing.signature, pairId, "pc_to_phone",
                )
                if (message.messageType != "poll_response" && message.messageType != "error") {
                    throw ProtocolException("Unsupported bridge response type.")
                }
                message
            }
        } finally {
            secret.fill(0)
        }
    }

    private fun <T> post(url: URL, body: ByteArray, signature: String?, receive: (HttpsURLConnection) -> T): T {
        // A fresh TLS context prevents session or connection reuse across exchanges.
        val tls = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(PairedBridgeTrustManager(endpoint.host, credentials.certificateSha256)), null)
        }
        val connection = (url.openConnection(Proxy.NO_PROXY) as HttpsURLConnection).apply {
            sslSocketFactory = tls.socketFactory
            // Keep the HTTPS client's hostname verification in addition to the pinned IP SAN check.
            instanceFollowRedirects = false
            useCaches = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "POST"
            doOutput = true
            setFixedLengthStreamingMode(body.size)
            setRequestProperty("Content-Type", CONTENT_TYPE)
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Connection", "close")
            signature?.let { setRequestProperty(SIGNATURE_HEADER, it) }
        }
        return try {
            connection.outputStream.use { it.write(body) }
            receive(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun requireEmptySuccess(connection: HttpsURLConnection, status: Int) {
        if (status != HttpsURLConnection.HTTP_NO_CONTENT) throw ProtocolException("Bridge did not confirm the request.")
        val headers = connection.headerFields.entries.filter { it.key != null }
        if (headers.any { it.key.equals("Transfer-Encoding", true) || it.key.equals("Content-Encoding", true) } ||
            headers.filter { it.key.equals("Content-Length", true) }.flatMap { it.value }.let { it.isNotEmpty() && it != listOf("0") }
        ) throw ProtocolException("Invalid framing for an empty bridge response.")
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val READ_TIMEOUT_MS = 5_000
        private const val BRIDGE_PATH = "/v1/bridge"
        private const val CONTENT_TYPE = "application/json; charset=utf-8"
        internal const val SIGNATURE_HEADER = "X-Covenant-Signature"

        internal fun bridgeUrl(value: String): URL {
            val uri = PairingCredentials.validateEndpoint(value)
            val host = uri.host
            val parts = host.split('.')
            require(parts.size == 4 && parts.all { part ->
                part.length in 1..3 && part.all { it in '0'..'9' } &&
                    (part.length == 1 || part[0] != '0') && part.toInt() <= 255
            }) { "Bridge endpoint must use a canonical private IPv4 literal." }
            val (first, second) = parts.map(String::toInt)
            require(first == 10 || first == 172 && second in 16..31 || first == 192 && second == 168) {
                "Bridge endpoint must use RFC 1918 IPv4."
            }
            require(uri.port in 1..65535 && uri.rawAuthority == "$host:${uri.port}" && uri.rawPath == BRIDGE_PATH) {
                "Bridge endpoint must specify an explicit port and $BRIDGE_PATH."
            }
            return uri.toURL()
        }
    }
}

/** The QR fingerprint authorizes only a single self-signed end-entity certificate for this IP. */
internal class PairedBridgeTrustManager(
    private val host: String,
    fingerprint: ByteArray,
    private val clock: Clock = Clock.systemUTC(),
) : X509TrustManager {
    private val pin = fingerprint.copyOf()

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        if (chain?.size != 1 || authType.isNullOrBlank()) {
            throw CertificateException("Expected one paired TLS server certificate.")
        }
        val leaf = chain[0]
        if (!MessageDigest.isEqual(pin, MessageDigest.getInstance("SHA-256").digest(leaf.encoded))) {
            throw CertificateException("Bridge certificate fingerprint mismatch.")
        }
        if (leaf.subjectX500Principal != leaf.issuerX500Principal || leaf.basicConstraints != -1 ||
            leaf.subjectAlternativeNames?.none { it[0] == 7 && it[1] == host } != false
        ) {
            throw CertificateException("Expected a self-signed end-entity certificate with the paired IP SAN.")
        }
        try {
            leaf.verify(leaf.publicKey)
        } catch (error: GeneralSecurityException) {
            throw CertificateException("Paired certificate self-signature is invalid.", error)
        }

        val usage = leaf.keyUsage
        val purposes = leaf.extendedKeyUsage
        if (usage != null && usage.firstOrNull() != true ||
            purposes != null && SERVER_AUTH !in purposes && ANY_EXTENDED_KEY_USAGE !in purposes
        ) {
            throw CertificateException("Paired certificate cannot authenticate a TLS server.")
        }

        // Validate the leaf as a path element, not an already trusted root. This checks its
        // signature, dates and critical extensions against the explicitly paired key.
        val anchor = TrustAnchor(leaf.subjectX500Principal, leaf.publicKey, null)
        val parameters = PKIXParameters(setOf(anchor)).apply {
            date = Date.from(clock.instant())
            isRevocationEnabled = false
            targetCertConstraints = X509CertSelector().apply { certificate = leaf }
        }
        try {
            CertificateFactory.getInstance("X.509").generateCertificate(leaf.encoded.inputStream())
            leaf.checkValidity(parameters.date)
        } catch (error: GeneralSecurityException) {
            throw CertificateException("Paired certificate validation failed.", error)
        }
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("This trust policy is for the paired server only.")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    private companion object {
        const val SERVER_AUTH = "1.3.6.1.5.5.7.3.1"
        const val ANY_EXTENDED_KEY_USAGE = "2.5.29.37.0"
    }
}

internal class BridgeResponseFraming private constructor(private val length: Int, val signature: String) {
    fun readBody(input: InputStream): ByteArray {
        val bytes = ByteArray(length)
        var offset = 0
        while (offset < bytes.size) {
            val count = input.read(bytes, offset, bytes.size - offset)
            if (count <= 0) throw IOException("Incomplete bridge response body.")
            offset += count
        }
        if (input.read() != -1) throw ProtocolException("Bridge response body exceeded Content-Length.")
        return bytes
    }

    companion object {
        private val JSON_UTF8 = Regex("application/json[ \\t]*;[ \\t]*charset=[ \\t]*(?:utf-8|\"utf-8\")", RegexOption.IGNORE_CASE)
        private val LENGTH = Regex("[0-9]{1,5}")
        private val SIGNATURE = Regex("[A-Za-z0-9_-]{43}")

        fun parse(headers: Map<String?, List<String>>): BridgeResponseFraming {
            fun has(name: String) = headers.keys.any { it.equals(name, ignoreCase = true) }
            fun single(name: String): String? = headers.entries
                .filter { it.key.equals(name, ignoreCase = true) }
                .flatMap { it.value }.singleOrNull()

            if (has("Content-Encoding") || has("Transfer-Encoding")) {
                throw ProtocolException("Encoded bridge responses are not allowed.")
            }
            if (single("Content-Type")?.matches(JSON_UTF8) != true) {
                throw ProtocolException("Invalid bridge response Content-Type.")
            }
            val length = single("Content-Length")?.takeIf(LENGTH::matches)?.toInt()
            if (length == null || length !in 1..ProtocolV1Codec.MAX_BODY_BYTES) {
                throw ProtocolException("Invalid bridge response Content-Length.")
            }
            val signature = single(PairedBridgeTransport.SIGNATURE_HEADER)?.takeIf(SIGNATURE::matches)
                ?: throw ProtocolException("Missing or invalid bridge response signature header.")
            return BridgeResponseFraming(length, signature)
        }
    }
}
