package io.github.m51hero.covenant

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneBridgePolicyTest {
    private val day = LocalDate.parse("2026-12-25")
    private val zone = ZoneId.of("Asia/Damascus")
    private val manifest = json("""{"dayId":"2026-12-25","zoneId":"Asia/Damascus","policy":{},"tasks":[{"id":"one","ordinal":0,"parentId":null,"required":true},{"id":"two","ordinal":1,"parentId":null,"required":true},{"id":"optional","ordinal":2,"parentId":null,"required":false}]}""")
    private val hash = ProtocolV1Codec.manifestHash(manifest)
    private val frozen = PhoneCommitment(day, zone, hash, manifest)
    private val initial = PhonePoll(day, zone, null)
    private val pinned = PhonePoll(day, zone, frozen)
    private val clock = BridgeClock(Instant.parse("2026-12-25T12:30:00Z").toEpochMilli(), 50_000, 12)
    private val dayEnd = Instant.parse("2026-12-25T21:00:00Z").toEpochMilli()

    @Test fun bootstrapStoresTheManifestBeforeAckAndCannotGrantExemption() {
        val result = PhoneBridgePolicy.decide(initial, reply(), clock, null)
        assertEquals(frozen, result.commitment)
        assertEquals(hash, result.acknowledgeHash)
        assertNull(result.expiresAtEpochMs)
        assertEquals(listOf("one", "two"), pinned.requiredIds)
    }

    @Test fun matchingOmittedManifestCanGrantUntilMidnightWithoutAcknowledgement() {
        val result = PhoneBridgePolicy.decide(pinned, reply(includeManifest = false, statuses = complete), clock, null)
        assertNull(result.commitment)
        assertNull(result.acknowledgeHash)
        assertEquals(dayEnd, result.expiresAtEpochMs)
        assertEquals("bridge_exemption_granted", result.event)
    }

    @Test fun taskCompletionCancelsInFlightCameraEvidenceUntilLocalMidnight() {
        val schedule = ProtectionSchedule(ProtectionHours(0, 0))
        val guard = BridgeGuardStatus(zone.id, null, null, schedule)
        fun window(state: BridgeGuardStatus, wall: Long) = GuardWindow.current(
            state, wall, clock.elapsedMs, 0L, interactive = true, locked = false, healthy = true,
        )
        val before = checkNotNull(window(guard, clock.wallMs))
        val session = ScheduledPresence(before)
        for (time in 50_000L..70_600L step 200L) {
            val frame = checkNotNull(session.begin(time, before))
            assertFalse(session.finish(frame, before, FaceDecision.OWNER, time + 10))
        }
        val inFlight = checkNotNull(session.begin(70_800L, before))
        val result = PhoneBridgePolicy.decide(pinned, reply(includeManifest = false, statuses = complete), clock, null)
        val exempt = guard.copy(expiry = result.expiresAtEpochMs)
        assertFalse(session.finish(inFlight, window(exempt, clock.wallMs + 20_810L), FaceDecision.OWNER, 70_810L))
        assertNull(window(exempt, dayEnd - 1))
        assertEquals(day.plusDays(1), window(exempt, dayEnd)?.day)
    }

    @Test fun allRequiredTasksMustBeCompletedAndOptionalStatusesDoNotGrant() {
        for (statuses in listOf(
            """[{"id":"one","state":"completed"}]""",
            """[{"id":"one","state":"completed"},{"id":"two","state":"exempt"}]""",
        )) {
            assertNull(PhoneBridgePolicy.decide(pinned, reply(statuses = statuses), clock, null).expiresAtEpochMs)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PhoneBridgePolicy.decide(pinned, reply(statuses = """[{"id":"optional","state":"completed"}]"""), clock, null)
        }
    }

    @Test fun missingOrDifferentManifestCannotReplaceFrozenStateOrEndAnActiveExemption() {
        val missing = PhoneBridgePolicy.decide(pinned, reply(includeManifest = false, useHash = null), clock, dayEnd)
        val different = PhoneBridgePolicy.decide(pinned, reply(includeManifest = false, useHash = "A".repeat(43)), clock, dayEnd)
        for (result in listOf(missing, different)) {
            assertEquals(BridgeSyncCode.MANIFEST_MISMATCH, result.code)
            assertEquals(dayEnd, result.expiresAtEpochMs)
            assertNull(result.commitment)
            assertNull(result.acknowledgeHash)
        }
    }

    @Test fun signedClockDifferenceRevokesPriorExemption() {
        val result = PhoneBridgePolicy.decide(pinned, reply(time = "2026-12-25T12:27:59Z", statuses = complete), clock, dayEnd)
        assertEquals(BridgeSyncCode.CLOCK_INCONSISTENT, result.code)
        assertNull(result.expiresAtEpochMs)
        assertNull(result.acknowledgeHash)
        val threshold = PhoneBridgePolicy.decide(pinned, reply(time = "2026-12-25T12:28:00Z", statuses = complete), clock, null)
        assertEquals(dayEnd, threshold.expiresAtEpochMs)
    }

    @Test fun bootAndWallClockAnomaliesUseMonotonicComparison() {
        assertFalse(clock.copy(wallMs = clock.wallMs + 60_001, elapsedMs = clock.elapsedMs + 1).invalidSince(clock))
        assertTrue(clock.copy(wallMs = clock.wallMs + 60_002, elapsedMs = clock.elapsedMs + 1).invalidSince(clock))
        assertTrue(clock.copy(bootCount = 13).invalidSince(clock))
        assertTrue(clock.copy(bootCount = -1).invalidSince(clock))
        assertTrue(clock.copy(elapsedMs = 2_000).invalidSince(clock))
    }

    private fun reply(includeManifest: Boolean = true, useHash: String? = hash, statuses: String = "[]",
        time: String = "2026-12-25T12:30:00Z"): ProtocolV1Message {
        val payload = json("""{"dayId":"$day","zoneId":"$zone","manifestHash":${useHash?.let { "\"$it\"" } ?: "null"},"manifest":${if (includeManifest) manifest else "null"},"tasks":$statuses,"pcTimeUtc":"$time"}""")
        val signed = ProtocolV1Codec.buildMessage(secret, "poll_response", "pc_to_phone", pair, 1uL, ByteArray(16), payload)
        return ProtocolV1Codec.verifyAndParse(secret, signed.body, signed.signature, pair, "pc_to_phone")
    }

    private fun json(s: String) = Json.parseToJsonElement(s) as JsonObject

    private companion object {
        val pair = ByteArray(16)
        val secret = ByteArray(32)
        const val complete = """[{"id":"one","state":"completed"},{"id":"two","state":"completed"}]"""
    }
}
