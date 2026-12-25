package io.github.m51hero.covenant

import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** QR credentials are single use. The token is kept in memory only until confirmation. */
internal class BridgeInvitation private constructor(
    val credentials: PairingCredentials,
    private val encodedPairId: String,
    private val token: String,
) {
    fun confirmationBody(): ByteArray = ProtocolV1Codec.canonicalJsonBytes(buildJsonObject {
        put("pairId", encodedPairId)
        put("token", token)
    })

    companion object {
        private val fields = setOf("version", "endpoint", "certificateSha256", "pairSecret", "pairId", "token")
        private val encoder = Base64.getUrlEncoder().withoutPadding()
        private val alphabet = Regex("[A-Za-z0-9_-]+")
        private const val MEMBER = """"[A-Za-z0-9]+":(?:1|"[A-Za-z0-9:/._-]+")"""
        private val flatJson = Regex("""[{]$MEMBER(?:,$MEMBER){5}[}]""")

        fun parse(raw: String): BridgeInvitation {
            require(raw.length in 1..1024) { "Invalid pairing QR." }
            require(flatJson.matches(raw)) { "Invalid pairing QR." }
            val json = try { Json.parseToJsonElement(raw) as? JsonObject }
            catch (_: IllegalArgumentException) { null }
            require(json != null && json.keys == fields && json["version"] == JsonPrimitive(1)) {
                "Invalid pairing QR."
            }
            fun field(name: String): String {
                val value = json[name] as? JsonPrimitive
                require(value?.isString == true) { "Invalid pairing QR field." }
                return value.content
            }
            fun decode(name: String, length: Int): ByteArray {
                val value = field(name)
                require(alphabet.matches(value)) { "Invalid pairing QR field encoding." }
                val decoded = Base64.getUrlDecoder().decode(value)
                require(decoded.size == length && encoder.encodeToString(decoded) == value) {
                    "Invalid pairing QR field length or encoding."
                }
                return decoded
            }
            val endpoint = field("endpoint")
            PairedBridgeTransport.bridgeUrl(endpoint)
            val fingerprint = decode("certificateSha256", 32)
            val pairId = decode("pairId", 16)
            decode("token", 16).fill(0)
            val secret = decode("pairSecret", 32)
            return try {
                BridgeInvitation(PairingCredentials(endpoint, fingerprint, pairId, secret), field("pairId"), field("token"))
            } finally {
                secret.fill(0)
            }
        }
    }
}
