package io.github.m51hero.covenant

import java.nio.charset.StandardCharsets
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolV1CodecTest {
    @Test
    fun fixedPythonVectorMatchesCanonicalBodySignatureAndManifestHash() {
        val signed = ProtocolV1Codec.buildMessage(
            secret = SECRET,
            messageType = "poll_request",
            direction = "phone_to_pc",
            pairId = PAIR_ID,
            sequence = 1u,
            nonce = NONCE,
            payload = bootstrapPayload(),
        )
        val expectedBody = """{"direction":"phone_to_pc","messageType":"poll_request","nonce":"ECAwQFBgcICQoLDA0ODwAA","pairId":"ABEiM0RVZneImaq7zN3u_w","payload":{"dayId":"2026-12-19","manifestHash":null,"requestedTaskIds":[],"zoneId":"Asia/Damascus"},"sequence":1,"version":1}"""
        assertEquals(expectedBody, signed.body.toString(StandardCharsets.UTF_8))
        assertEquals("qbkeJeH0Oi0YULF4pTrrjrx39TymtgERB7c1CkcoMuM", signed.signature)

        val parsed = ProtocolV1Codec.verifyAndParse(
            secret = SECRET,
            body = signed.body,
            signature = signed.signature,
            expectedPairId = PAIR_ID,
            expectedDirection = "phone_to_pc",
        )
        assertEquals("poll_request", parsed.messageType)
        assertEquals(1uL, parsed.sequence)
        assertArrayEquals(PAIR_ID, parsed.pairId)

        val manifest = buildJsonObject {
            put("zoneId", JsonPrimitive("Asia/Damascus"))
            put("tasks", JsonArray(listOf(
                buildJsonObject {
                    put("required", JsonPrimitive(true))
                    put("parentId", JsonNull)
                    put("ordinal", JsonPrimitive(0))
                    put("id", JsonPrimitive("focus"))
                },
                buildJsonObject {
                    put("required", JsonPrimitive(false))
                    put("parentId", JsonNull)
                    put("ordinal", JsonPrimitive(1))
                    put("id", JsonPrimitive("مهمة"))
                },
            )))
            put("policy", buildJsonObject { put("protection", JsonPrimitive("frozen")) })
            put("dayId", JsonPrimitive("2026-12-19"))
        }
        val expectedManifest = """{"dayId":"2026-12-19","policy":{"protection":"frozen"},"tasks":[{"id":"focus","ordinal":0,"parentId":null,"required":true},{"id":"مهمة","ordinal":1,"parentId":null,"required":false}],"zoneId":"Asia/Damascus"}"""
        assertEquals(expectedManifest, ProtocolV1Codec.canonicalJsonBytes(manifest).toString(StandardCharsets.UTF_8))
        assertEquals("B5sSmLoMaVP6jbKxcayYJrfiguTGANMBy93Hr1XaeiI", ProtocolV1Codec.manifestHash(manifest))
    }

    @Test
    fun canonicalKeysUseUnicodeCodePointOrderAndPythonCompatibleEscapes() {
        val supplementary = String(Character.toChars(0x10000))
        val value = buildJsonObject {
            put(supplementary, JsonPrimitive(2))
            put("\uE000", JsonPrimitive(1))
            put("control", JsonPrimitive("line\nzero\u0000"))
        }
        val expected = "{\"control\":\"line\\nzero\\u0000\",\"${'\uE000'}\":1,\"$supplementary\":2}"
        assertEquals(expected, ProtocolV1Codec.canonicalJsonBytes(value).toString(StandardCharsets.UTF_8))
    }

    @Test
    fun acceptsUnsigned64BitMaximumSequence() {
        val signed = ProtocolV1Codec.buildMessage(
            secret = SECRET,
            messageType = "poll_request",
            direction = "phone_to_pc",
            pairId = PAIR_ID,
            sequence = ULong.MAX_VALUE,
            nonce = NONCE,
            payload = bootstrapPayload(),
        )
        assertEquals(ULong.MAX_VALUE, ProtocolV1Codec.verifyAndParse(SECRET, signed.body, signed.signature).sequence)
    }

    @Test
    fun rejectsTamperedSignatureAndWrongPairOrDirection() {
        val signed = ProtocolV1Codec.buildMessage(SECRET, "poll_request", "phone_to_pc", PAIR_ID, 1u, NONCE, bootstrapPayload())
        val changed = signed.signature.dropLast(1) + if (signed.signature.last() == 'A') "B" else "A"
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolV1Codec.verifyAndParse(SECRET, signed.body, changed)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolV1Codec.verifyAndParse(SECRET, signed.body, signed.signature, expectedPairId = ByteArray(16) { 7 })
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolV1Codec.verifyAndParse(SECRET, signed.body, signed.signature, expectedDirection = "pc_to_phone")
        }
    }

    @Test
    fun rejectsSignedBodiesWithDuplicateKeysOrNonCanonicalWhitespace() {
        val duplicate = """{"direction":"phone_to_pc","direction":"phone_to_pc","messageType":"poll_request","nonce":"ECAwQFBgcICQoLDA0ODwAA","pairId":"ABEiM0RVZneImaq7zN3u_w","payload":{"dayId":"2026-12-19","manifestHash":null,"requestedTaskIds":[],"zoneId":"Asia/Damascus"},"sequence":1,"version":1}""".toByteArray(StandardCharsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolV1Codec.verifyAndParse(SECRET, duplicate, signatureFor(SECRET, "phone_to_pc", duplicate))
        }

        val spaced = """{ "direction":"phone_to_pc","messageType":"poll_request","nonce":"ECAwQFBgcICQoLDA0ODwAA","pairId":"ABEiM0RVZneImaq7zN3u_w","payload":{"dayId":"2026-12-19","manifestHash":null,"requestedTaskIds":[],"zoneId":"Asia/Damascus"},"sequence":1,"version":1}""".toByteArray(StandardCharsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolV1Codec.verifyAndParse(SECRET, spaced, signatureFor(SECRET, "phone_to_pc", spaced))
        }
    }

    @Test
    fun rejectsMalformedUtf8BomFloatingPointAndExcessiveNesting() {
        assertThrows(Exception::class.java) {
            ProtocolV1Codec.verifyAndParse(SECRET, byteArrayOf(0xc3.toByte(), 0x28), "invalid")
        }
        val bomBody = byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()) + "{}".toByteArray(StandardCharsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) { ProtocolV1Codec.verifyAndParse(SECRET, bomBody, "invalid") }
        val floatBody = """{"direction":"phone_to_pc","messageType":"poll_request","nonce":"ECAwQFBgcICQoLDA0ODwAA","pairId":"ABEiM0RVZneImaq7zN3u_w","payload":{"dayId":"2026-12-19","manifestHash":null,"requestedTaskIds":[],"zoneId":"Asia/Damascus"},"sequence":1.0,"version":1}""".toByteArray(StandardCharsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolV1Codec.verifyAndParse(SECRET, floatBody, signatureFor(SECRET, "phone_to_pc", floatBody))
        }
        val deeplyNested = ("[".repeat(40) + "0" + "]".repeat(40)).toByteArray(StandardCharsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolV1Codec.verifyAndParse(SECRET, deeplyNested, "invalid")
        }
    }

    @Test
    fun validatesManifestBindingNoPlanAndPermittedStateVocabularyWithoutApplyingStates() {
        val emptyPlan = buildJsonObject {
            put("pcTimeUtc", JsonPrimitive("2026-12-19T12:00:00Z"))
            put("zoneId", JsonPrimitive("Asia/Damascus"))
            put("dayId", JsonPrimitive("2026-12-19"))
            put("manifestHash", JsonNull)
            put("manifest", JsonNull)
            put("tasks", JsonArray(emptyList()))
        }
        val noPlan = ProtocolV1Codec.buildMessage(SECRET, "poll_response", "pc_to_phone", PAIR_ID, 1u, NONCE, emptyPlan)
        assertEquals("poll_response", ProtocolV1Codec.verifyAndParse(SECRET, noPlan.body, noPlan.signature).messageType)

        val manifest = buildJsonObject {
            put("dayId", JsonPrimitive("2026-12-19"))
            put("zoneId", JsonPrimitive("Asia/Damascus"))
            put("tasks", JsonArray(listOf(buildJsonObject {
                put("id", JsonPrimitive("focus"))
                put("parentId", JsonNull)
                put("required", JsonPrimitive(true))
                put("ordinal", JsonPrimitive(0))
            })))
            put("policy", buildJsonObject { put("protection", JsonPrimitive("frozen")) })
        }
        val digest = ProtocolV1Codec.manifestHash(manifest)
        val badHash = buildJsonObject {
            put("pcTimeUtc", JsonPrimitive("2026-12-19T12:00:00Z"))
            put("zoneId", JsonPrimitive("Asia/Damascus"))
            put("dayId", JsonPrimitive("2026-12-19"))
            put("manifestHash", JsonPrimitive("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
            put("manifest", manifest)
            put("tasks", JsonArray(emptyList()))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolV1Codec.buildMessage(SECRET, "poll_response", "pc_to_phone", PAIR_ID, 1u, NONCE, badHash)
        }

        val validStatus = buildJsonObject {
            put("pcTimeUtc", JsonPrimitive("2026-12-19T12:00:00Z"))
            put("zoneId", JsonPrimitive("Asia/Damascus"))
            put("dayId", JsonPrimitive("2026-12-19"))
            put("manifestHash", JsonPrimitive(digest))
            put("manifest", manifest)
            put("tasks", JsonArray(listOf(buildJsonObject {
                put("id", JsonPrimitive("focus"))
                put("state", JsonPrimitive("completed"))
            })))
        }
        assertTrue(ProtocolV1Codec.buildMessage(SECRET, "poll_response", "pc_to_phone", PAIR_ID, 1u, NONCE, validStatus).body.isNotEmpty())
        val unknownStatus = buildJsonObject {
            put("pcTimeUtc", JsonPrimitive("2026-12-19T12:00:00Z"))
            put("zoneId", JsonPrimitive("Asia/Damascus"))
            put("dayId", JsonPrimitive("2026-12-19"))
            put("manifestHash", JsonPrimitive(digest))
            put("manifest", manifest)
            put("tasks", JsonArray(listOf(buildJsonObject {
                put("id", JsonPrimitive("focus"))
                put("state", JsonPrimitive("made_up"))
            })))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolV1Codec.buildMessage(SECRET, "poll_response", "pc_to_phone", PAIR_ID, 1u, NONCE, unknownStatus)
        }
    }

    @Test
    fun rejectsInvalidManifestParentAndRepeatedRequestedIds() {
        val invalidManifest = buildJsonObject {
            put("dayId", JsonPrimitive("2026-12-19"))
            put("zoneId", JsonPrimitive("Asia/Damascus"))
            put("tasks", JsonArray(listOf(buildJsonObject {
                put("id", JsonPrimitive("focus"))
                put("parentId", JsonPrimitive("missing"))
                put("required", JsonPrimitive(true))
                put("ordinal", JsonPrimitive(0))
            })))
            put("policy", buildJsonObject {})
        }
        assertThrows(IllegalArgumentException::class.java) { ProtocolV1Codec.manifestHash(invalidManifest) }

        val repeatedIds = buildJsonObject {
            put("dayId", JsonPrimitive("2026-12-19"))
            put("zoneId", JsonPrimitive("Asia/Damascus"))
            put("manifestHash", JsonNull)
            put("requestedTaskIds", JsonArray(listOf(JsonPrimitive("focus"), JsonPrimitive("focus"))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolV1Codec.buildMessage(SECRET, "poll_request", "phone_to_pc", PAIR_ID, 1u, NONCE, repeatedIds)
        }
    }

    @Test
    fun responseStatusesMustBeRequestedSubsetInRequestOrder() {
        val manifest = buildJsonObject {
            put("dayId", JsonPrimitive("2026-12-19"))
            put("zoneId", JsonPrimitive("Asia/Damascus"))
            put("tasks", JsonArray(listOf("alpha", "beta").mapIndexed { index, id ->
                buildJsonObject {
                    put("id", JsonPrimitive(id))
                    put("parentId", JsonNull)
                    put("required", JsonPrimitive(index == 0))
                    put("ordinal", JsonPrimitive(index))
                }
            }))
            put("policy", buildJsonObject { put("protection", JsonPrimitive("frozen")) })
        }
        val responsePayload = buildJsonObject {
            put("pcTimeUtc", JsonPrimitive("2026-12-19T12:00:00Z"))
            put("zoneId", JsonPrimitive("Asia/Damascus"))
            put("dayId", JsonPrimitive("2026-12-19"))
            put("manifestHash", JsonPrimitive(ProtocolV1Codec.manifestHash(manifest)))
            put("manifest", manifest)
            put("tasks", JsonArray(listOf("alpha", "beta").map { id ->
                buildJsonObject {
                    put("id", JsonPrimitive(id))
                    put("state", JsonPrimitive("unlocked"))
                }
            }))
        }
        val signed = ProtocolV1Codec.buildMessage(SECRET, "poll_response", "pc_to_phone", PAIR_ID, 1u, NONCE, responsePayload)
        val response = ProtocolV1Codec.verifyAndParse(SECRET, signed.body, signed.signature)

        ProtocolV1Codec.validateRequestedTaskStatuses(listOf("not-returned", "alpha", "beta"), response)
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolV1Codec.validateRequestedTaskStatuses(listOf("beta", "alpha"), response)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolV1Codec.validateRequestedTaskStatuses(listOf("beta"), response)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolV1Codec.validateRequestedTaskStatuses(listOf("alpha", "alpha"), response)
        }
    }

    private fun bootstrapPayload() = buildJsonObject {
        put("dayId", JsonPrimitive("2026-12-19"))
        put("zoneId", JsonPrimitive("Asia/Damascus"))
        put("manifestHash", JsonNull)
        put("requestedTaskIds", JsonArray(emptyList()))
    }

    private fun signatureFor(secret: ByteArray, direction: String, body: ByteArray): String {
        val signingInput = "COV1\u0000${direction}\u0000".toByteArray(StandardCharsets.US_ASCII) + body
        val digest = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(secret, "HmacSHA256"))
            doFinal(signingInput)
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    companion object {
        private val SECRET = ByteArray(32) { it.toByte() }
        private val PAIR_ID = byteArrayOf(0, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88.toByte(), 0x99.toByte(), 0xaa.toByte(), 0xbb.toByte(), 0xcc.toByte(), 0xdd.toByte(), 0xee.toByte(), 0xff.toByte())
        private val NONCE = byteArrayOf(0x10, 0x20, 0x30, 0x40, 0x50, 0x60, 0x70, 0x80.toByte(), 0x90.toByte(), 0xa0.toByte(), 0xb0.toByte(), 0xc0.toByte(), 0xd0.toByte(), 0xe0.toByte(), 0xf0.toByte(), 0x00)
    }
}
