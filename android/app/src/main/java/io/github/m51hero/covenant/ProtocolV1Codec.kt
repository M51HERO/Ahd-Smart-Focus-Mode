package io.github.m51hero.covenant

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A parsed, authenticated PROTOCOL_V1 message. The payload remains an immutable JSON tree. */
data class ProtocolV1Message(
    val messageType: String,
    val direction: String,
    val pairId: ByteArray,
    val sequence: ULong,
    val nonce: ByteArray,
    val payload: JsonObject,
)

/** A canonical wire body and the header value that authenticates those exact bytes. */
data class ProtocolV1SignedMessage(val body: ByteArray, val signature: String)

/**
 * Pure Kotlin implementation of the frozen PROTOCOL_V1 wire codec. This class does not perform
 * networking, persist pairing credentials, or apply task states.
 *
 * Incoming bodies must be canonical. After strict UTF-8/JSON parsing, the parsed tree is encoded
 * again and compared to the original bytes. Besides rejecting whitespace and alternate escaping,
 * that comparison rejects duplicate object keys because the JSON tree is a map and cannot round
 * trip a body containing repeated members.
 */
object ProtocolV1Codec {
    const val VERSION = 1
    const val MAX_BODY_BYTES = 64 * 1024
    const val MAX_PAYLOAD_BYTES = 48 * 1024
    const val NONCE_BYTES = 16
    const val PAIR_ID_BYTES = 16
    const val SECRET_BYTES = 32

    private val json = Json {
        isLenient = false
        allowTrailingComma = false
        allowSpecialFloatingPointValues = false
        coerceInputValues = false
        explicitNulls = true
    }
    private val dayFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd")
        .withResolverStyle(ResolverStyle.STRICT)
    private val pcTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'")
        .withResolverStyle(ResolverStyle.STRICT)

    /** Canonical compact UTF-8 encoding with Unicode code-point key ordering. */
    fun canonicalJsonBytes(value: JsonElement): ByteArray =
        canonicalJson(value).toByteArray(StandardCharsets.UTF_8)

    /** Hashes only the immutable canonical manifest, with unpadded base64url output. */
    fun manifestHash(manifest: JsonObject): String {
        validateFrozenManifest(manifest)
        return encodeBase64Url(MessageDigest.getInstance("SHA-256").digest(canonicalJsonBytes(manifest)))
    }

    /** Checks the request-scoped ordering rule that cannot be proven from one response alone. */
    fun validateRequestedTaskStatuses(requestedTaskIds: List<String>, response: ProtocolV1Message) {
        require(response.messageType == "poll_response" && response.direction == "pc_to_phone") {
            "task statuses can only be checked on a poll_response"
        }
        require(requestedTaskIds.size <= MAX_REQUESTED_TASK_IDS &&
            requestedTaskIds.all { it.isNotEmpty() } && requestedTaskIds.distinct().size == requestedTaskIds.size) {
            "requested task IDs must be unique, non-empty, and within the protocol limit"
        }
        val taskStatuses = response.payload["tasks"] as? JsonArray
            ?: throw IllegalArgumentException("poll_response tasks must be an array")
        val returnedIds = taskStatuses.map {
            val task = it as? JsonObject ?: throw IllegalArgumentException("task status must be an object")
            task.requiredString("id")
        }
        val returnedIdSet = returnedIds.toSet()
        require(returnedIds == requestedTaskIds.filter { it in returnedIdSet }) {
            "task statuses must be a requested subset in request order"
        }
    }

    fun buildMessage(
        secret: ByteArray,
        messageType: String,
        direction: String,
        pairId: ByteArray,
        sequence: ULong,
        nonce: ByteArray,
        payload: JsonObject,
    ): ProtocolV1SignedMessage {
        require(secret.size == SECRET_BYTES) { "pair secret must be 32 bytes" }
        require(pairId.size == PAIR_ID_BYTES) { "pair ID must be 16 bytes" }
        require(nonce.size == NONCE_BYTES) { "nonce must be 16 bytes" }
        require(sequence > 0uL) { "sequence must be greater than zero" }
        requireDirection(direction)

        val message = buildJsonObject {
            put("version", JsonPrimitive(VERSION))
            put("messageType", JsonPrimitive(messageType))
            put("direction", JsonPrimitive(direction))
            put("pairId", JsonPrimitive(encodeBase64Url(pairId)))
            put("sequence", JsonPrimitive(sequence))
            put("nonce", JsonPrimitive(encodeBase64Url(nonce)))
            put("payload", payload)
        }
        validateMessage(message)
        val body = canonicalJsonBytes(message)
        require(body.size <= MAX_BODY_BYTES) { "message exceeds the 64 KiB body limit" }
        require(canonicalJsonBytes(payload).size <= MAX_PAYLOAD_BYTES) { "payload exceeds the 48 KiB limit" }
        return ProtocolV1SignedMessage(body, sign(secret, direction, body))
    }

    /** Verifies the MAC over the original bytes, then enforces canonical JSON and the full schema. */
    fun verifyAndParse(
        secret: ByteArray,
        body: ByteArray,
        signature: String,
        expectedPairId: ByteArray? = null,
        expectedDirection: String? = null,
    ): ProtocolV1Message {
        require(secret.size == SECRET_BYTES) { "pair secret must be 32 bytes" }
        require(body.isNotEmpty() && body.size <= MAX_BODY_BYTES) { "body size is invalid" }
        require(!body.startsWithUtf8Bom()) { "UTF-8 BOM is not allowed" }
        if (expectedPairId != null) require(expectedPairId.size == PAIR_ID_BYTES) { "expected pair ID must be 16 bytes" }
        if (expectedDirection != null) requireDirection(expectedDirection)
        ensureMaximumNesting(body, MAX_JSON_NESTING)

        val text = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(body))
            .toString()
        val root = json.parseToJsonElement(text) as? JsonObject
            ?: throw IllegalArgumentException("message must be a JSON object")
        val direction = root["direction"]?.asString("direction")
            ?: throw IllegalArgumentException("direction is required")
        requireDirection(direction)
        val signatureBytes = decodeBase64Url(signature, 32, "signature")
        val expectedSignature = hmac(secret, direction, body)
        require(MessageDigest.isEqual(signatureBytes, expectedSignature)) { "signature mismatch" }

        val canonical = canonicalJsonBytes(root)
        require(canonical.contentEquals(body)) { "body is not canonical JSON" }
        val payloadBytes = canonicalJsonBytes(root["payload"] ?: JsonNull)
        require(payloadBytes.size <= MAX_PAYLOAD_BYTES) { "payload exceeds the 48 KiB limit" }
        val message = validateMessage(root)
        if (expectedPairId != null) {
            require(MessageDigest.isEqual(expectedPairId, message.pairId)) { "pair ID mismatch" }
        }
        if (expectedDirection != null) {
            require(expectedDirection == message.direction) { "direction mismatch" }
        }
        return message
    }

    private fun sign(secret: ByteArray, direction: String, body: ByteArray): String =
        encodeBase64Url(hmac(secret, direction, body))

    private fun hmac(secret: ByteArray, direction: String, body: ByteArray): ByteArray {
        val directionBytes = direction.toByteArray(StandardCharsets.US_ASCII)
        val input = ByteArrayOutputStream(6 + directionBytes.size + body.size).apply {
            write(byteArrayOf('C'.code.toByte(), 'O'.code.toByte(), 'V'.code.toByte(), '1'.code.toByte(), 0))
            write(directionBytes)
            write(0)
            write(body)
        }.toByteArray()
        return Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(secret, "HmacSHA256"))
            doFinal(input)
        }.also { input.fill(0) }
    }

    private fun validateMessage(root: JsonObject): ProtocolV1Message {
        requireKeys(root, "version", "messageType", "direction", "pairId", "sequence", "nonce", "payload")
        require(root.requiredUnsigned("version") == VERSION.toULong()) { "unsupported protocol version" }
        val type = root.requiredString("messageType")
        val direction = root.requiredString("direction")
        requireDirection(direction)
        require(type in MESSAGE_TYPES) { "unknown message type" }
        val pairId = decodeBase64Url(root.requiredString("pairId"), PAIR_ID_BYTES, "pair ID")
        val sequence = root.requiredUnsigned("sequence")
        require(sequence > 0uL) { "sequence must be greater than zero" }
        val nonce = decodeBase64Url(root.requiredString("nonce"), NONCE_BYTES, "nonce")
        val payload = root["payload"] as? JsonObject ?: throw IllegalArgumentException("payload must be an object")
        validatePayload(type, direction, payload)
        return ProtocolV1Message(type, direction, pairId, sequence, nonce, payload)
    }

    private fun validatePayload(type: String, direction: String, payload: JsonObject) {
        when (type) {
            "poll_request" -> {
                require(direction == "phone_to_pc") { "poll_request direction is invalid" }
                requireKeys(payload, "dayId", "zoneId", "manifestHash", "requestedTaskIds")
                parseDay(payload.requiredString("dayId"))
                requireIanaZone(payload.requiredString("zoneId"))
                payload["manifestHash"]!!.let { if (it != JsonNull) decodeBase64Url(it.asString("manifestHash"), 32, "manifest hash") }
                val ids = payload["requestedTaskIds"] as? JsonArray
                    ?: throw IllegalArgumentException("requestedTaskIds must be an array")
                require(ids.size <= MAX_REQUESTED_TASK_IDS) { "too many requested task IDs" }
                val seen = HashSet<String>()
                ids.forEach { element ->
                    val id = element.asString("requested task ID")
                    require(id.isNotEmpty() && seen.add(id)) { "requested task IDs must be unique and non-empty" }
                }
            }
            "ack" -> {
                require(direction == "phone_to_pc") { "ack direction is invalid" }
                requireKeys(payload, "manifestHash", "ackSequence")
                decodeBase64Url(payload.requiredString("manifestHash"), 32, "manifest hash")
                require(payload.requiredUnsigned("ackSequence") > 0uL) { "ackSequence must be greater than zero" }
            }
            "error" -> {
                requireKeys(payload, "code")
                require(payload.requiredString("code") in ERROR_CODES) { "unknown error code" }
            }
            "poll_response" -> {
                require(direction == "pc_to_phone") { "poll_response direction is invalid" }
                validatePollResponse(payload)
            }
        }
    }

    private fun validatePollResponse(payload: JsonObject) {
        requireKeys(payload, "pcTimeUtc", "zoneId", "dayId", "manifestHash", "manifest", "tasks")
        val zoneId = payload.requiredString("zoneId")
        val zone = requireIanaZone(zoneId)
        val day = parseDay(payload.requiredString("dayId"))
        val instant = try { Instant.from(pcTimeFormatter.withZone(ZoneOffset.UTC).parse(payload.requiredString("pcTimeUtc"))) }
        catch (error: RuntimeException) { throw IllegalArgumentException("pcTimeUtc must use second-precision UTC Z format", error) }
        require(instant.atZone(zone).toLocalDate() == day) { "dayId does not match pcTimeUtc and zoneId" }

        val hashValue = payload["manifestHash"]!!
        val manifestValue = payload["manifest"]!!
        val statuses = payload["tasks"] as? JsonArray ?: throw IllegalArgumentException("tasks must be an array")
        if (manifestValue == JsonNull) {
            if (hashValue == JsonNull) {
                require(statuses.isEmpty()) { "a missing commitment cannot carry task statuses" }
                return
            }
            // A peer can omit the manifest after the phone sent a matching hash. The apply
            // layer must compare the hash and statuses with its saved manifest and request.
            decodeBase64Url(hashValue.asString("manifestHash"), 32, "manifest hash")
            validateStatuses(statuses, null)
            return
        }
        val manifest = manifestValue as? JsonObject ?: throw IllegalArgumentException("manifest must be an object or null")
        validateFrozenManifest(manifest)
        require(manifest.requiredString("dayId") == payload.requiredString("dayId")) { "manifest day mismatch" }
        require(manifest.requiredString("zoneId") == zoneId) { "manifest zone mismatch" }
        val suppliedHash = decodeBase64Url(hashValue.asString("manifestHash"), 32, "manifest hash")
        val actualHash = MessageDigest.getInstance("SHA-256").digest(canonicalJsonBytes(manifest))
        require(MessageDigest.isEqual(suppliedHash, actualHash)) { "manifest hash mismatch" }

        val manifestIds = (manifest["tasks"] as JsonArray).map { (it as JsonObject).requiredString("id") }.toHashSet()
        validateStatuses(statuses, manifestIds)
    }

    private fun validateStatuses(statuses: JsonArray, manifestIds: Set<String>?) {
        require(statuses.size <= MAX_REQUESTED_TASK_IDS) { "too many task statuses" }
        val statusIds = HashSet<String>()
        statuses.forEach { element ->
            val status = element as? JsonObject ?: throw IllegalArgumentException("task status must be an object")
            requireKeys(status, "id", "state")
            val id = status.requiredString("id")
            val state = status.requiredString("state")
            require(id.isNotEmpty() && (manifestIds == null || id in manifestIds) && statusIds.add(id)) {
                "task status ID is empty, absent from manifest, or duplicated"
            }
            require(state in TASK_STATES) { "unknown task state" }
        }
    }

    private fun validateFrozenManifest(manifest: JsonObject) {
        requireKeys(manifest, "dayId", "zoneId", "tasks", "policy")
        parseDay(manifest.requiredString("dayId"))
        requireIanaZone(manifest.requiredString("zoneId"))
        require(manifest["policy"] is JsonObject) { "manifest policy must be an object" }
        val tasks = manifest["tasks"] as? JsonArray ?: throw IllegalArgumentException("manifest tasks must be an array")
        val ids = HashSet<String>()
        val ordinals = HashSet<ULong>()
        var requiredCount = 0
        tasks.forEach { element ->
            val task = element as? JsonObject ?: throw IllegalArgumentException("manifest task must be an object")
            requireKeys(task, "id", "parentId", "required", "ordinal")
            val id = task.requiredString("id")
            require(id.isNotEmpty() && ids.add(id)) { "manifest task IDs must be unique and non-empty" }
            val parent = task["parentId"]!!
            if (parent != JsonNull) require(parent.asString("parentId").isNotEmpty()) { "parentId must be non-empty or null" }
            val required = task["required"] as? JsonPrimitive
            require(required != null && !required.isString && required.content in setOf("true", "false")) { "required must be boolean" }
            if (required!!.content == "true") requiredCount++
            require(ordinals.add(task.requiredUnsigned("ordinal"))) { "manifest ordinals must be unique" }
        }
        require(requiredCount in 1..5) { "manifest must contain one to five required tasks" }
        tasks.forEach { element ->
            val parent = (element as JsonObject)["parentId"]!!
            if (parent != JsonNull) require(parent.asString("parentId") in ids) { "parentId must reference a task" }
        }
    }

    private fun canonicalJson(value: JsonElement): String = when (value) {
        JsonNull -> "null"
        is JsonObject -> value.entries
            .sortedWith { left, right -> compareCodePoints(left.key, right.key) }
            .joinToString(prefix = "{", postfix = "}", separator = ",") { (key, child) ->
                "${quoteJsonString(key)}:${canonicalJson(child)}"
            }
        is JsonArray -> value.joinToString(prefix = "[", postfix = "]", separator = ",", transform = ::canonicalJson)
        is JsonPrimitive -> when {
            value.isString -> quoteJsonString(value.content)
            value.content == "true" || value.content == "false" -> value.content
            else -> {
                require(INTEGER_PATTERN.matches(value.content)) { "only canonical integer numbers are allowed" }
                value.content
            }
        }
    }

    private fun quoteJsonString(value: String): String {
        val output = StringBuilder(value.length + 2).append('"')
        var index = 0
        while (index < value.length) {
            val first = value[index]
            val codePoint = when {
                first.isHighSurrogate() -> {
                    require(index + 1 < value.length && value[index + 1].isLowSurrogate()) { "unpaired UTF-16 surrogate" }
                    Character.toCodePoint(first, value[index + 1]).also { index++ }
                }
                first.isLowSurrogate() -> throw IllegalArgumentException("unpaired UTF-16 surrogate")
                else -> first.code
            }
            when (codePoint) {
                '"'.code -> output.append("\\\"")
                '\\'.code -> output.append("\\\\")
                0x08 -> output.append("\\b")
                0x09 -> output.append("\\t")
                0x0a -> output.append("\\n")
                0x0c -> output.append("\\f")
                0x0d -> output.append("\\r")
                in 0..0x1f -> output.append("\\u").append(codePoint.toString(16).padStart(4, '0'))
                else -> output.appendCodePoint(codePoint)
            }
            index++
        }
        return output.append('"').toString()
    }

    private fun compareCodePoints(left: String, right: String): Int {
        var a = 0
        var b = 0
        while (a < left.length && b < right.length) {
            val leftPoint = left.codePointAt(a)
            val rightPoint = right.codePointAt(b)
            if (leftPoint != rightPoint) return leftPoint.compareTo(rightPoint)
            a += Character.charCount(leftPoint)
            b += Character.charCount(rightPoint)
        }
        return (left.length - a).compareTo(right.length - b)
    }

    private fun requireIanaZone(value: String): ZoneId {
        require(value in IANA_ZONE_IDS) { "zoneId must be an IANA time zone" }
        return try { ZoneId.of(value) }
        catch (error: RuntimeException) { throw IllegalArgumentException("invalid IANA time zone", error) }
    }

    private fun parseDay(value: String): LocalDate = try {
        LocalDate.parse(value, dayFormatter)
    } catch (error: RuntimeException) {
        throw IllegalArgumentException("dayId must be a real YYYY-MM-DD date", error)
    }

    private fun requireDirection(value: String) {
        require(value == "phone_to_pc" || value == "pc_to_phone") { "invalid message direction" }
    }

    private fun requireKeys(value: JsonObject, vararg expected: String) {
        require(value.keys == expected.toSet()) { "object fields do not match PROTOCOL_V1" }
    }

    private fun JsonObject.requiredString(key: String): String =
        (this[key] ?: throw IllegalArgumentException("${key} is required")).asString(key)

    private fun JsonObject.requiredUnsigned(key: String): ULong {
        val value = this[key] as? JsonPrimitive ?: throw IllegalArgumentException("${key} must be an unsigned integer")
        require(!value.isString && INTEGER_PATTERN.matches(value.content)) { "${key} must be an unsigned integer" }
        return value.content.toULongOrNull() ?: throw IllegalArgumentException("${key} is outside the unsigned 64-bit range")
    }

    private fun JsonElement.asString(label: String): String {
        val primitive = this as? JsonPrimitive
        require(primitive != null && primitive.isString) { "${label} must be a string" }
        return primitive.content
    }

    private fun decodeBase64Url(value: String, expectedBytes: Int, label: String): ByteArray {
        require(value.isNotEmpty() && BASE64URL_PATTERN.matches(value)) { "${label} must be unpadded base64url" }
        val decoded = try { Base64.getUrlDecoder().decode(value) }
        catch (error: IllegalArgumentException) { throw IllegalArgumentException("${label} is invalid base64url", error) }
        require(decoded.size == expectedBytes && encodeBase64Url(decoded) == value) { "${label} has invalid length or encoding" }
        return decoded
    }

    private fun encodeBase64Url(value: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(value)

    private fun ByteArray.startsWithUtf8Bom(): Boolean =
        size >= 3 && this[0] == 0xef.toByte() && this[1] == 0xbb.toByte() && this[2] == 0xbf.toByte()

    private fun ensureMaximumNesting(body: ByteArray, maximum: Int) {
        var depth = 0
        var inString = false
        var escaped = false
        for (byte in body) {
            val value = byte.toInt() and 0xff
            if (inString) {
                if (escaped) escaped = false
                else if (value == '\\'.code) escaped = true
                else if (value == '"'.code) inString = false
                continue
            }
            when (value) {
                '"'.code -> inString = true
                '{'.code, '['.code -> {
                    depth++
                    require(depth <= maximum) { "JSON nesting is too deep" }
                }
                '}'.code, ']'.code -> depth--
            }
        }
    }

    private val IANA_ZONE_IDS = ZoneId.getAvailableZoneIds() + "UTC"
    private val MESSAGE_TYPES = setOf("poll_request", "poll_response", "ack", "error")
    private val ERROR_CODES = setOf("stale_sequence", "replay_detected", "manifest_mismatch", "pairing_required", "invalid_message")
    private val TASK_STATES = setOf("locked", "unlocked", "completed", "exempt")
    private val MAX_REQUESTED_TASK_IDS = 128
    private val MAX_JSON_NESTING = 32
    private val INTEGER_PATTERN = Regex("(?:0|[1-9][0-9]*)")
    private val BASE64URL_PATTERN = Regex("[A-Za-z0-9_-]+")
}
