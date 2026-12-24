package io.github.m51hero.covenant

import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ProtocolException
import java.security.KeyFactory
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PairedBridgeTransportTest {
    @Test
    fun acceptsOnlyTheExplicitWindowsBridgeUrlOnCanonicalPrivateIpv4() {
        for (host in listOf("10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.0.1")) {
            val url = PairedBridgeTransport.bridgeUrl("https://$host:55382/v1/bridge")
            assertEquals(host, url.host)
            assertEquals(55382, url.port)
            assertEquals("/v1/bridge", url.path)
        }
        val invalid = listOf(
            "http://$HOST:443/v1/bridge", "https://$HOST/v1/bridge", "https://$HOST:0/v1/bridge",
            "https://$HOST:0443/v1/bridge", "https://$HOST:443/", "https://$HOST:443/v1/%62ridge",
            "https://$HOST:443/v1/../v1/bridge", "https://$HOST:443/v1/bridge?x",
            "https://$HOST:443/v1/bridge#x", "https://user@$HOST:443/v1/bridge",
        ) + listOf(
            "localhost", "example.com", "127.0.0.1", "169.254.1.1", "100.64.0.1", "8.8.8.8", "0.0.0.0",
            "172.15.0.1", "172.32.0.1", "010.20.30.40", "10.20.30.256", "10.20.7720", "10.20.30.40.",
            "[::1]", "[::ffff:10.20.30.40]",
        ).map { "https://$it:443/v1/bridge" }
        for (endpoint in invalid) {
            assertThrows(endpoint, IllegalArgumentException::class.java) { PairedBridgeTransport.bridgeUrl(endpoint) }
        }
    }

    @Test
    fun pinIsTheWholeLeafNotItsPublicKeyAndDoesNotOverrideIdentity() {
        val cert = certificate(SERVER_CERT)
        val clientOnly = certificate(CLIENT_CERT_SAME_KEY)
        assertArrayEquals(cert.publicKey.encoded, clientOnly.publicKey.encoded)
        assertThrows(CertificateException::class.java) { trust(cert).checkServerTrusted(arrayOf(clientOnly), "EC") }
        assertThrows(CertificateException::class.java) { trust(clientOnly).checkServerTrusted(arrayOf(clientOnly), "EC") }
        assertThrows(CertificateException::class.java) { trust(cert, "10.20.30.41").checkServerTrusted(arrayOf(cert), "EC") }
        assertThrows(CertificateException::class.java) { trust(cert).checkServerTrusted(arrayOf(cert, cert), "EC") }
        assertThrows(CertificateException::class.java) { trust(cert).checkClientTrusted(arrayOf(cert), "EC") }
    }

    @Test
    fun pinDoesNotOverrideDatesOrCertificateSignature() {
        val cert = certificate(SERVER_CERT)
        val chain = arrayOf(cert)
        trust(cert).checkServerTrusted(chain, "EC")
        for (date in listOf("2024-01-01T00:00:00Z", "2046-01-01T00:00:00Z")) {
            assertThrows(CertificateException::class.java) {
                trust(cert, date = date).checkServerTrusted(chain, "EC")
            }
        }
        val invalidDer = cert.encoded.also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        val invalidSignature = certificate(Base64.getEncoder().encodeToString(invalidDer))
        assertThrows(CertificateException::class.java) {
            trust(invalidSignature).checkServerTrusted(arrayOf(invalidSignature), "EC")
        }
    }

    @Test
    fun tlsHandshakeAcceptsThePairedCertificateAndRejectsADifferentPin() {
        val cert = certificate(SERVER_CERT)
        assertEquals(1, handshake(cert, trust(cert)))
        assertThrows(SSLException::class.java) { handshake(cert, trust(certificate(CLIENT_CERT_SAME_KEY))) }
        assertThrows(SSLException::class.java) { handshake(cert, trust(cert, "10.20.30.41")) }
    }

    @Test
    fun responseFramingBoundsBytesAndPreservesThemForTheCodec() {
        val bytes = ByteArray(ProtocolV1Codec.MAX_BODY_BYTES) { it.toByte() }
        val framing = BridgeResponseFraming.parse(headers(bytes.size.toString()))
        assertArrayEquals(bytes, framing.readBody(bytes.inputStream()))
        assertEquals(SIGNATURE, framing.signature)
        assertThrows(IOException::class.java) { framing.readBody(bytes.copyOf(bytes.size - 1).inputStream()) }
        assertThrows(ProtocolException::class.java) { framing.readBody((bytes + 0.toByte()).inputStream()) }
    }

    @Test
    fun rejectsAmbiguousEncodedAndNonProtocolResponseHeaders() {
        val base = headers("3")
        val invalid = listOf(
            base - "Content-Length", base + ("content-length" to listOf("3")),
            base + ("Content-Length" to listOf("3", "3")), base + ("Content-Length" to listOf("3, 3")),
            headers("0"), headers("65537"), headers("99999999999999999"), headers("+3"),
            base + ("Content-Encoding" to listOf("gzip")), base + ("content-encoding" to listOf("identity")),
            base + ("Transfer-Encoding" to listOf("chunked")),
            base + ("content-type" to listOf("application/json")),
            base + ("content-type" to listOf("application/json; charset=utf-16")),
            base - PairedBridgeTransport.SIGNATURE_HEADER,
            base + ("x-covenant-signature" to listOf(SIGNATURE)),
            base + (PairedBridgeTransport.SIGNATURE_HEADER to listOf("$SIGNATURE=")),
        )
        for (headers in invalid) {
            assertThrows(ProtocolException::class.java) { BridgeResponseFraming.parse(headers) }
        }
    }

    private fun handshake(cert: X509Certificate, manager: PairedBridgeTrustManager): Int {
        val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(decode(TEST_KEY)))
        val password = "test-only".toCharArray()
        val keys = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("bridge", key, password, arrayOf(cert))
        }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keys, password)
        }
        val server = SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
        val client = SSLContext.getInstance("TLS").apply { init(null, arrayOf(manager), null) }
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val executor = Executors.newSingleThreadExecutor()
        try {
            (server.serverSocketFactory.createServerSocket(0, 1, loopback) as SSLServerSocket).use { listener ->
                listener.soTimeout = 5_000
                val received = executor.submit<Int> {
                    listener.accept().use { peer ->
                        peer.soTimeout = 5_000
                        peer.inputStream.read()
                    }
                }
                (client.socketFactory.createSocket(loopback, listener.localPort) as SSLSocket).use { peer ->
                    peer.soTimeout = 5_000
                    peer.startHandshake()
                    peer.outputStream.write(1)
                }
                return received.get(5, TimeUnit.SECONDS)
            }
        } finally {
            executor.shutdownNow()
        }
    }

    private fun trust(cert: X509Certificate, host: String = HOST, date: String = "2030-01-01T00:00:00Z") =
        PairedBridgeTrustManager(
            host,
            MessageDigest.getInstance("SHA-256").digest(cert.encoded),
            Clock.fixed(Instant.parse(date), ZoneOffset.UTC),
        )

    private fun headers(length: String): Map<String?, List<String>> = mapOf(
        null to listOf("HTTP/1.1 200 OK"),
        "content-type" to listOf("application/json; charset=utf-8"),
        "Content-Length" to listOf(length),
        PairedBridgeTransport.SIGNATURE_HEADER to listOf(SIGNATURE),
    )

    private fun certificate(encoded: String): X509Certificate = CertificateFactory.getInstance("X.509")
        .generateCertificate(ByteArrayInputStream(decode(encoded))) as X509Certificate

    private fun decode(encoded: String): ByteArray = Base64.getMimeDecoder().decode(encoded)

    private companion object {
        const val HOST = "10.20.30.40"
        val SIGNATURE = "A".repeat(43)

        // keytool-generated fixtures; the private key is public test data and must not be reused.
        const val TEST_KEY = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgl89BDSXg1mkpTY2Tyvct" +
            "YO/IUlE9ekJ6eBJNWlqvK+2hRANCAASA3XX5nk9E369FsFRIWWMpmIy30+g4xQUbSy7h9O/NxAu4HH7ONpzm4lfSX33ikVmVnhMQeS9k8XdFkisgPRTk"
        const val SERVER_CERT = """
            MIIBiDCCAS6gAwIBAgIJAIfEfkcdJ8KBMAoGCCqGSM49BAMCMBYxFDASBgNVBAMT
            CzEwLjIwLjMwLjQwMB4XDTI0MTIzMTIxMDAwMFoXDTQ0MTIzMTIxMDAwMFowFjEU
            MBIGA1UEAxMLMTAuMjAuMzAuNDAwWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAASA
            3XX5nk9E369FsFRIWWMpmIy30+g4xQUbSy7h9O/NxAu4HH7ONpzm4lfSX33ikVmV
            nhMQeS9k8XdFkisgPRTko2UwYzAdBgNVHQ4EFgQUDZ+9oSKF05hd+RhS/FyrJOED
            2ncwDgYDVR0PAQH/BAQDAgeAMA8GA1UdEQQIMAaHBAoUHigwDAYDVR0TAQH/BAIw
            ADATBgNVHSUEDDAKBggrBgEFBQcDATAKBggqhkjOPQQDAgNIADBFAiEA+DbNL0DE
            iho5haBwIBDN/wOlaNDBvrmtmUvfBNW4hTICIGkpZPnLMjgiJuOfsoziZN605+Pj
            JevCUZXJxW0+714m
        """
        const val CLIENT_CERT_SAME_KEY = """
            MIIBhzCCAS2gAwIBAgIIHbMpfmeMAmYwCgYIKoZIzj0EAwIwFjEUMBIGA1UEAxML
            MTAuMjAuMzAuNDAwHhcNMjQxMjMxMjEwMDAwWhcNNDQxMjMxMjEwMDAwWjAWMRQw
            EgYDVQQDEwsxMC4yMC4zMC40MDBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABIDd
            dfmeT0Tfr0WwVEhZYymYjLfT6DjFBRtLLuH0783EC7gcfs42nObiV9JffeKRWZWe
            ExB5L2Txd0WSKyA9FOSjZTBjMB0GA1UdDgQWBBQNn72hIoXTmF35GFL8XKsk4QPa
            dzAOBgNVHQ8BAf8EBAMCB4AwDwYDVR0RBAgwBocEChQeKDAMBgNVHRMBAf8EAjAA
            MBMGA1UdJQQMMAoGCCsGAQUFBwMCMAoGCCqGSM49BAMCA0gAMEUCIQDhP3kwZvqq
            bN2JtVKl7kkkLqLNgPV+mBUNAWja/Kv3fAIgYhoLDZmGERnjMv8Do3dqQq3Dm9Ti
            /QiPIuLpx/hh5x0=
        """
    }
}
