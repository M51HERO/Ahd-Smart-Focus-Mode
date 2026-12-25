package io.github.m51hero.covenant

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class BridgeClock(val wallMs: Long, val elapsedMs: Long, val bootCount: Int) {
    fun date(zone: ZoneId): LocalDate = Instant.ofEpochMilli(wallMs).atZone(zone).toLocalDate()

    fun invalidSince(previous: BridgeClock): Boolean =
        bootCount < 0 || previous.bootCount != bootCount || elapsedMs < previous.elapsedMs ||
            abs((wallMs - previous.wallMs) - (elapsedMs - previous.elapsedMs)) > 60_000L
}

internal data class PhoneCommitment(
    val day: LocalDate,
    val zone: ZoneId,
    val hash: String,
    val manifest: JsonObject,
) {
    val requiredIds: List<String> = (manifest["tasks"] as JsonArray).map { it as JsonObject }
        .filter { it["required"] == JsonPrimitive(true) }
        .sortedBy { (it["ordinal"] as JsonPrimitive).content.toULong() }
        .map { (it["id"] as JsonPrimitive).content }

    companion object {
        fun fromStored(day: LocalDate, zone: ZoneId, hash: String, manifest: String): PhoneCommitment {
            val json = Json.parseToJsonElement(manifest) as JsonObject
            require(json["dayId"] == JsonPrimitive(day.toString()) && json["zoneId"] == JsonPrimitive(zone.id))
            require(ProtocolV1Codec.manifestHash(json) == hash)
            return PhoneCommitment(day, zone, hash, json)
        }
    }
}

internal data class PhonePoll(val day: LocalDate, val zone: ZoneId, val frozen: PhoneCommitment?) {
    val requiredIds: List<String> get() = frozen?.requiredIds.orEmpty()
    val payload: JsonObject get() = buildJsonObject {
        put("dayId", day.toString())
        put("zoneId", zone.id)
        put("manifestHash", frozen?.hash?.let(::JsonPrimitive) ?: JsonNull)
        put("requestedTaskIds", JsonArray(requiredIds.map(::JsonPrimitive)))
    }
}

internal data class AppliedBridgePoll(
    val commitment: PhoneCommitment?,
    val acknowledgeHash: String?,
    val expiresAtEpochMs: Long?,
    val event: String?,
    val code: BridgeSyncCode,
)

internal enum class BridgeSyncCode {
    UNPAIRED, SELECT_ZONE, CONNECTED, MANIFEST_RECEIVED, MANIFEST_MISSING, EXEMPT,
    CLOCK_INCONSISTENT, MANIFEST_MISMATCH, PEER_REJECTED, CONNECTION_FAILED, STORAGE_FAILED, ACK_PENDING,
}

/** Pure evaluation after transport authentication. A caller must commit proposed changes before exposing them. */
internal object PhoneBridgePolicy {
    fun decide(
        request: PhonePoll,
        response: ProtocolV1Message,
        clock: BridgeClock,
        activeExpiry: Long?,
    ): AppliedBridgePoll {
        require(response.messageType == "poll_response" && response.direction == "pc_to_phone")
        val payload = response.payload
        val pcTime = Instant.parse((payload["pcTimeUtc"] as JsonPrimitive).content)
        // A bad signed time must revoke an active exemption even if it also crossed midnight.
        if (abs(pcTime.toEpochMilli() - clock.wallMs) > 120_000L) {
            return AppliedBridgePoll(null, null, null, "bridge_clock_inconsistent", BridgeSyncCode.CLOCK_INCONSISTENT)
        }
        require(payload["zoneId"] == JsonPrimitive(request.zone.id)) { "Response zone differs from request." }
        ProtocolV1Codec.validateRequestedTaskStatuses(request.requiredIds, response)
        if (payload["dayId"] != JsonPrimitive(request.day.toString()) || clock.date(request.zone) != request.day) {
            return AppliedBridgePoll(null, null, activeExpiry, null, BridgeSyncCode.MANIFEST_MISMATCH)
        }
        val existing = request.frozen
        val wireManifest = payload["manifest"] as? JsonObject
        val wireHash = (payload["manifestHash"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (wireHash == null) {
            val event = if (existing == null) "bridge_manifest_missing" else "bridge_manifest_mismatch"
            val code = if (existing == null) BridgeSyncCode.MANIFEST_MISSING else BridgeSyncCode.MANIFEST_MISMATCH
            return AppliedBridgePoll(null, null, activeExpiry, event, code)
        }
        if (existing != null && existing.hash != wireHash || existing == null && wireManifest == null) {
            return AppliedBridgePoll(null, null, activeExpiry, "bridge_manifest_mismatch", BridgeSyncCode.MANIFEST_MISMATCH)
        }
        val frozen = existing ?: PhoneCommitment(request.day, request.zone, wireHash, requireNotNull(wireManifest))
        val statuses = (payload["tasks"] as JsonArray).map { it as JsonObject }.associate {
            (it["id"] as JsonPrimitive).content to (it["state"] as JsonPrimitive).content
        }
        // A bootstrap response contains no requested statuses. Only an already frozen plan can qualify.
        val complete = existing != null && existing.requiredIds.all { statuses[it] == "completed" }
        val expiry = if (complete) request.day.plusDays(1).atStartOfDay(request.zone).toInstant().toEpochMilli()
            else activeExpiry
        return AppliedBridgePoll(
            if (existing == null) frozen else null,
            if (wireManifest != null) wireHash else null,
            expiry,
            if (complete && activeExpiry == null) "bridge_exemption_granted" else null,
            if (expiry != null) BridgeSyncCode.EXEMPT else BridgeSyncCode.MANIFEST_RECEIVED,
        )
    }
}
