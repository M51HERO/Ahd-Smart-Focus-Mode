package io.github.m51hero.covenant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhoneBridgeStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database = "test-covenant-bridge-${UUID.randomUUID()}.db"
    private var store = PhoneBridgeStore(context, database)
    private val now = BridgeClock(Instant.parse("2026-12-25T12:30:00Z").toEpochMilli(), 5_000L, 1)
    private val zone = ZoneId.of("Asia/Damascus")
    private val manifest = Json.parseToJsonElement("""{"dayId":"2026-12-25","zoneId":"Asia/Damascus","policy":{},"tasks":[{"id":"first","ordinal":0,"parentId":null,"required":true}]}""") as JsonObject
    private val hash = ProtocolV1Codec.manifestHash(manifest)

    @After fun cleanUp() { store.close(); context.deleteDatabase(database) }

    private fun BridgeClock.advance(ms: Long) = copy(wallMs = wallMs + ms, elapsedMs = elapsedMs + ms)

    @Test fun committedExemptionCancelsQueuedRecommendationUntilLocalMidnight() {
        val pair = ByteArray(16)
        store.requestZone(zone, now)
        store.changeHours(ProtectionHours(0, 0), now)
        store.apply(requireNotNull(store.request(now)), reply(pair, 1, 1), now)
        var status = store.status(now)
        var clock = now.advance(30_000)
        fun window() = GuardWindow.current(status, clock.wallMs, clock.elapsedMs, now.elapsedMs,
            interactive = true, locked = false, healthy = true)
        val engine = object : GuardFaceEngine {
            override fun available() = true
            override fun classify(frame: FaceFrameInput) = FaceDecision.OWNER
            override fun close() = Unit
        }
        fun session() = ScheduledGuard(checkNotNull(window()), engine, ::window) { clock.elapsedMs }
        fun recommend(guard: ScheduledGuard): ScheduledGuard.Recommendation {
            fun sample() = guard.analyze {
                FaceFrameInput.fromRgba8888(java.nio.ByteBuffer.allocate(4), 1, 1, 4, 0)
            }
            repeat(104) {
                assertNull(sample())
                clock = clock.advance(200)
            }
            return checkNotNull(sample())
        }
        val first = session()
        val queued = recommend(first)
        val pinned = requireNotNull(store.request(clock))
        assertEquals(BridgeSyncCode.EXEMPT, store.apply(pinned, reply(pair, 2, 2, true), clock).code)
        status = store.status(clock)
        assertTrue(!first.consume(queued))
        first.stop()
        val midnight = now.date(zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        assertEquals(midnight, status.expiry)
        reopen()
        clock = now.advance(midnight - now.wallMs - 1)
        status = store.status(clock)
        assertNull(window())
        clock = clock.advance(1)
        status = store.status(clock)
        assertNull(status.expiry)
        assertNull(status.planDay)
        val next = session()
        assertTrue(next.consume(recommend(next)))
        assertTrue(!first.consume(queued))
        assertTrue("bridge_exemption_expired" in store.recentEvents())
    }

    @Test fun timersUpgradeIndependentlyAndRespectBothDeadlines() {
        val delay = ProtectionSchedule.DELAY_MS
        val hours = ProtectionHours(300, 900)
        store.changeHours(hours, now)
        store.changeQuota(2, now)
        store.writableDatabase.apply {
            execSQL("DELETE FROM protection WHERE kind IN ('presence','cooldown')")
            version = 2
        }
        reopen()
        val migrated = store.status(now).schedule
        assertEquals(hours, migrated.hours)
        assertEquals(2, migrated.pendingQuota)
        assertEquals(GuardianTiming(), migrated.timing)
        store.changeTimer(GuardianTimer.PRESENCE, 10, now)
        store.changeTimer(GuardianTimer.PRESENCE, 15, now)
        store.changeTimer(GuardianTimer.COOLDOWN, 45, now)
        reopen()
        assertEquals(GuardianTiming(30, 10), store.status(now).schedule.timing)
        store.cancelTimer(GuardianTimer.PRESENCE, now)
        val early = now.advance(delay - 1).copy(wallMs = now.wallMs + delay)
        val pending = store.status(early).schedule
        assertNull(pending.presence.pending)
        assertEquals(TimerSetting(30, 45, early.wallMs + 1), pending.cooldown)
        val applied = store.status(early.advance(1)).schedule
        assertEquals(GuardianTiming(45, 10), applied.timing)
        assertEquals(2, applied.quota)
        assertNull(applied.cooldown.pending)
    }

    @Test fun timerRelaxationsRejectInvalidInputAndRestartOnClockChanges() {
        val delay = ProtectionSchedule.DELAY_MS
        store.changeTimer(GuardianTimer.PRESENCE, 0, now)
        assertEquals("presence_rejected", store.recentEvents().first())
        store.changeTimer(GuardianTimer.COOLDOWN, 40, now.copy(bootCount = -1))
        assertEquals("cooldown_rejected", store.recentEvents().first())
        assertEquals(ProtectionSchedule(), store.status(now).schedule)
        store.changeTimer(GuardianTimer.PRESENCE, 55, now)
        val jump = now.copy(wallMs = now.wallMs + delay)
        assertEquals(jump.wallMs + delay, store.status(jump).schedule.presence.due)
        val boot = jump.advance(delay - 1).copy(bootCount = 2, elapsedMs = 100L)
        assertEquals(boot.wallMs + delay, store.status(boot).schedule.presence.due)
        assertEquals(20, store.status(boot.advance(delay - 1)).schedule.presence.active)
        assertEquals(55, store.status(boot.advance(delay)).schedule.presence.active)
    }

    @Test fun hoursPersistAndOnlyLoseCoverageAfterFullDelay() {
        val day = ProtectionHours(480, 1200)
        val extended = ProtectionHours(420, 1300)
        val delay = ProtectionSchedule.DELAY_MS
        store.changeHours(day, now)
        assertTrue(!store.status(now).protects(now.wallMs))
        store.requestZone(zone, now)
        assertTrue(store.status(now).protects(now.wallMs))
        store.changeHours(extended, now)
        store.changeHours(day, now)
        reopen()
        val pending = store.status(now.advance(delay - 1)).schedule
        assertEquals(extended, pending.hours)
        assertEquals(day, pending.pendingHours)
        assertEquals(now.wallMs + delay, pending.hoursDue)
        val due = now.advance(delay)
        assertEquals(day, store.status(due).schedule.hours)
        assertNull(store.status(due).schedule.pendingHours)
        store.changeHours(null, due)
        assertTrue(store.status(due).schedule.disabling)
        store.cancelSetting(hours = true, clock = due)
        assertEquals(day, store.status(due.advance(delay)).schedule.hours)
        store.changeHours(null, due.advance(delay))
        assertNull(store.status(due.advance(2 * delay)).schedule.hours)
        assertTrue("hours_cancelled" in store.recentEvents())
    }

    @Test fun rebootAndWallJumpRestartPendingRelaxations() {
        val delay = ProtectionSchedule.DELAY_MS
        store.changeQuota(1, now)
        store.changeHours(ProtectionHours(0, 0), now)
        store.changeHours(null, now)
        val jumped = now.copy(wallMs = now.wallMs + delay)
        assertEquals(jumped.wallMs + delay, store.status(jumped).schedule.quotaDue)
        val boot = jumped.advance(delay).copy(bootCount = 2, elapsedMs = 100)
        assertEquals(boot.wallMs + delay, store.status(boot).schedule.hoursDue)
        reopen()
        val pending = store.status(boot.advance(delay - 1)).schedule
        assertTrue(pending.disabling)
        assertEquals(0, pending.quota)
        val done = store.status(boot.advance(delay)).schedule
        assertEquals(1, done.quota)
        assertNull(done.hours)
        assertNull(done.hoursDue)
        store.changeQuota(5, boot.advance(delay).copy(bootCount = -1))
        assertEquals("quota_rejected", store.recentEvents().first())
    }

    @Test fun exceptionBookingsRespectDelayQuotaAndLocalMidnight() {
        val delay = ProtectionSchedule.DELAY_MS
        store.requestZone(zone, now)
        store.changeHours(ProtectionHours(0, 0), now)
        store.changeQuota(6, now)
        assertEquals("quota_rejected", store.recentEvents().first())
        store.changeQuota(5, now)
        store.cancelSetting(hours = false, clock = now)
        assertNull(store.status(now).schedule.pendingQuota)
        store.changeQuota(1, now)
        store.bookTomorrow(now.advance(delay - 1))
        assertEquals("exception_rejected", store.recentEvents().first())
        val morning = now.advance(delay)
        store.bookTomorrow(morning)
        assertEquals("exception_booked", store.recentEvents().first())
        store.bookTomorrow(morning)
        assertEquals("exception_rejected", store.recentEvents().first())
        reopen()
        val guard = store.status(morning)
        assertEquals(setOf(morning.date(zone).plusDays(1)), guard.schedule.exceptions)
        val midnight = morning.date(zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        assertTrue(guard.protects(midnight - 1))
        assertTrue(!guard.protects(midnight))
        assertTrue(guard.protects(midnight + 2 * delay))
        val following = morning.advance(2 * delay)
        store.bookTomorrow(following)
        assertEquals("exception_rejected", store.recentEvents().first())
        store.changeQuota(0, following)
        assertEquals(0, store.status(following).schedule.quota)
    }

    @Test fun upgradeRetainsFrozenPlanZoneSequenceAndAcknowledgement() {
        val pair = ByteArray(16)
        store.requestZone(zone, now)
        store.reserveSequence(pair)
        store.apply(requireNotNull(store.request(now)), reply(pair, 10, 1), now)
        store.writableDatabase.apply {
            execSQL("DROP TABLE exception_day")
            execSQL("DROP TABLE protection")
            version = 1
        }
        reopen()
        assertEquals(ProtectionSchedule(), store.status(now).schedule)
        assertEquals(zone.id, store.status(now).zoneId)
        assertEquals(hash, store.request(now)?.frozen?.hash)
        assertEquals(2uL, store.reserveSequence(pair))
        assertEquals(PendingBridgeAck(hash, 10uL), store.pendingAck(pair))
    }

    @Test fun planStatusUsesOnlyTodaysStoredCommitment() {
        assertNull(store.status(now).planDay)
        store.requestZone(zone, now)
        assertNull(store.status(now).planDay)
        val pair = ByteArray(16)
        val initial = requireNotNull(store.request(now))
        assertEquals(hash, store.apply(initial, reply(pair, 10, 1), now).acknowledgeHash)
        reopen()
        assertEquals(now.date(zone), store.status(now).planDay)
        val midnight = now.date(zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        assertNotNull(store.status(now.advance(midnight - now.wallMs - 1)).planDay)
        assertNull(store.status(now.advance(midnight - now.wallMs)).planDay)
    }

    @Test fun persistsSequenceNonceAndFrozenCommitmentAcrossReopenAndRepair() {
        store.requestZone(zone, now)
        val pair = ByteArray(16)
        assertEquals(1uL, store.reserveSequence(pair))
        val original = reply(pair, 10, 1)
        val initial = requireNotNull(store.request(now))
        assertNull(initial.frozen)
        assertEquals(hash, store.apply(initial, original, now).acknowledgeHash)
        reopen()
        assertEquals(2uL, store.reserveSequence(pair))
        val pinned = requireNotNull(store.request(now))
        assertEquals(hash, pinned.frozen?.hash)
        assertEquals(PendingBridgeAck(hash, 10uL), store.pendingAck(pair))
        assertEquals(BridgeSyncCode.PEER_REJECTED, store.apply(pinned, reply(pair, 11, 1), now).code)
        assertEquals(BridgeSyncCode.PEER_REJECTED, store.apply(pinned, reply(pair, 10, 2), now).code)
        assertNull(store.apply(pinned, reply(pair, 11, 2, includeManifest = false), now).acknowledgeHash)
        val pending = requireNotNull(store.pendingAck(pair))
        assertEquals(10uL, pending.responseSequence)
        store.clearAck(pair, pending)
        assertNull(store.pendingAck(pair))
        val otherPair = ByteArray(16) { 2 }
        assertEquals(1uL, store.reserveSequence(otherPair))
        assertEquals(hash, store.apply(pinned, reply(otherPair, 1, 1), now).acknowledgeHash)
        assertEquals(hash, store.request(now)?.frozen?.hash)
    }

    @Test fun pendingReceiptSurvivesReopenAndLateConfirmationCannotClearNewerReply() {
        val pair = ByteArray(16)
        store.requestZone(zone, now)
        assertNull(requireNotNull(store.request(now)).frozen)
        assertEquals(1uL, store.reserveSequence(pair))
        reopen()
        val initial = requireNotNull(store.request(now))
        assertNull(initial.frozen)
        assertNull(store.pendingAck(pair))
        assertNull(store.status(now).expiry)
        assertEquals(2uL, store.reserveSequence(pair))
        assertEquals(BridgeSyncCode.MANIFEST_RECEIVED, store.apply(initial, reply(pair, 2, 2), now).code)
        val unsent = PendingBridgeAck(hash, 2uL)
        assertEquals(unsent, store.pendingAck(pair))
        assertEquals(3uL, store.reserveSequence(pair))
        assertEquals(4uL, store.reserveSequence(pair))
        reopen()
        val recovered = now.advance(5_000)
        val pinned = requireNotNull(store.request(recovered))
        assertEquals(hash, pinned.frozen?.hash)
        assertEquals(listOf("first"), pinned.requiredIds)
        assertEquals(unsent, store.pendingAck(pair))
        assertNull(store.status(recovered).expiry)
        assertEquals(5uL, store.reserveSequence(pair))
        assertEquals(BridgeSyncCode.MANIFEST_RECEIVED, store.apply(pinned, reply(pair, 3, 3), recovered).code)
        val unconfirmed = PendingBridgeAck(hash, 3uL)
        assertEquals(unconfirmed, store.pendingAck(pair))
        assertEquals(6uL, store.reserveSequence(pair))
        reopen()
        assertEquals(unconfirmed, store.pendingAck(pair))
        assertNull(store.status(recovered).expiry)
        assertEquals(7uL, store.reserveSequence(pair))
        val resumed = requireNotNull(store.request(recovered))
        assertEquals(BridgeSyncCode.MANIFEST_RECEIVED, store.apply(resumed, reply(pair, 4, 4), recovered).code)
        val latest = PendingBridgeAck(hash, 4uL)
        assertEquals(latest, store.pendingAck(pair))
        store.clearAck(pair, unconfirmed)
        assertEquals(latest, store.pendingAck(pair))
        assertEquals(8uL, store.reserveSequence(pair))
        store.clearAck(pair, latest)
        reopen()
        assertNull(store.pendingAck(pair))
        assertNull(store.status(recovered).expiry)
        assertEquals(hash, store.request(recovered)?.frozen?.hash)
        assertEquals(9uL, store.reserveSequence(pair))
    }

    @Test fun delayedReceiptConfirmationDoesNotRepeatOrExtendExemption() {
        val pair = ByteArray(16)
        store.requestZone(zone, now)
        store.apply(requireNotNull(store.request(now)), reply(pair, 1, 1), now)
        val pinned = requireNotNull(store.request(now))
        val midnight = now.date(zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        assertEquals(BridgeSyncCode.EXEMPT, store.apply(pinned, reply(pair, 2, 2, true), now).code)
        reopen()
        val later = now.advance(30_000)
        assertEquals(midnight, store.status(later).expiry)
        assertEquals(PendingBridgeAck(hash, 2uL), store.pendingAck(pair))
        val resumed = requireNotNull(store.request(later))
        assertEquals(BridgeSyncCode.EXEMPT, store.apply(resumed, reply(pair, 3, 3, true), later).code)
        val latest = PendingBridgeAck(hash, 3uL)
        assertEquals(latest, store.pendingAck(pair))
        store.clearAck(pair, latest)
        reopen()
        assertNull(store.pendingAck(pair))
        assertEquals(1, store.recentEvents().count { it == "bridge_exemption_granted" })
        assertEquals(midnight, store.status(now.advance(midnight - now.wallMs - 1)).expiry)
        assertNull(store.status(now.advance(midnight - now.wallMs)).expiry)
        assertEquals(1, store.recentEvents().count { it == "bridge_exemption_expired" })
    }

    @Test fun grantAndReplayLedgerRollbackWhenStoringTheGrantEventFails() {
        store.requestZone(zone, now)
        val pair = ByteArray(16)
        store.apply(requireNotNull(store.request(now)), reply(pair, 1, 1), now)
        val pinned = requireNotNull(store.request(now))
        val completed = reply(pair, 2, 2, true)
        store.writableDatabase.execSQL("CREATE TRIGGER fail_grant BEFORE INSERT ON bridge_event WHEN NEW.kind='bridge_exemption_granted' BEGIN SELECT RAISE(ABORT, 'test failure'); END")
        assertThrows(android.database.SQLException::class.java) { store.apply(pinned, completed, now) }
        assertNull(store.status(now).expiry)
        store.writableDatabase.execSQL("DROP TRIGGER fail_grant")
        assertEquals(BridgeSyncCode.EXEMPT, store.apply(pinned, completed, now).code)
        assertTrue("bridge_exemption_granted" in store.recentEvents())
        reopen()
        assertNotNull(store.status(now).expiry)
        val rebooted = now.copy(bootCount = now.bootCount + 1, elapsedMs = 100)
        assertNull(store.status(rebooted).expiry)
        assertTrue("bridge_reboot" in store.recentEvents())
        assertEquals(BridgeSyncCode.EXEMPT, store.apply(pinned, reply(pair, 3, 3, true), rebooted).code)
    }

    @Test fun cancellingZoneChangeAndSystemZoneBroadcastPreserveManifestAndRevokeExemption() {
        store.requestZone(zone, now)
        val pair = ByteArray(16)
        store.apply(requireNotNull(store.request(now)), reply(pair, 1, 1), now)
        store.apply(requireNotNull(store.request(now)), reply(pair, 2, 2, true), now)
        store.requestZone(ZoneId.of("Europe/Paris"), now)
        assertEquals("Europe/Paris", store.status(now).pendingZoneId)
        assertEquals(now.wallMs + ProtectionSchedule.DELAY_MS, store.status(now).pendingZoneDue)
        store.cancelZoneChange(now)
        assertNull(store.status(now).pendingZoneId)
        assertNull(store.status(now).pendingZoneDue)
        store.clockChanged(now, systemZoneChanged = true)
        assertNull(store.status(now).expiry)
        assertEquals(hash, store.request(now)?.frozen?.hash)
    }

    @Test fun delaysZoneChangeWhileDestinationDateHasEarlierCommitment() {
        store.requestZone(zone, now)
        store.apply(requireNotNull(store.request(now)), reply(ByteArray(16), 1, 1), now)
        val destination = ZoneId.of("America/New_York")
        store.requestZone(destination, now)
        val delay = 12 * 60 * 60 * 1000L
        val due = now.copy(wallMs = now.wallMs + delay, elapsedMs = now.elapsedMs + delay)
        assertEquals(zone.id, store.status(due).zoneId)
        assertEquals(destination.id, store.status(due).pendingZoneId)
        assertTrue(store.status(due).zoneWaitingForPlan)
        assertEquals(zone, store.request(due)?.zone)
        val extra = 5 * 60 * 60 * 1000L
        val safe = due.copy(wallMs = due.wallMs + extra, elapsedMs = due.elapsedMs + extra)
        assertEquals(destination, store.request(safe)?.zone)
        assertNull(store.status(safe).pendingZoneId)
        assertNull(store.status(safe).pendingZoneDue)
        assertTrue(!store.status(safe).zoneWaitingForPlan)
    }

    @Test fun timeZoneDeadlineReflectsBothClocksAndRestartsAfterReboot() {
        store.requestZone(zone, now)
        store.requestZone(ZoneId.of("Europe/Paris"), now)
        val drift = now.advance(1000).copy(wallMs = now.wallMs + 31_000L)
        val delay = ProtectionSchedule.DELAY_MS
        assertEquals(now.wallMs + delay + 30_000L, store.status(drift).pendingZoneDue)
        val reboot = drift.copy(elapsedMs = 100, bootCount = 2)
        assertEquals(reboot.wallMs + delay, store.status(reboot).pendingZoneDue)
        reopen()
        assertEquals(reboot.wallMs + delay, store.status(reboot.advance(delay - 1)).pendingZoneDue)
        assertTrue(!store.status(reboot.advance(delay - 1)).zoneWaitingForPlan)
        val applied = store.status(reboot.advance(delay))
        assertEquals("Europe/Paris", applied.zoneId)
        assertNull(applied.pendingZoneDue)
    }

    private fun reply(pair: ByteArray, sequence: Int, nonce: Byte, complete: Boolean = false, includeManifest: Boolean = true): ProtocolV1Message {
        val tasks = if (complete) """[{"id":"first","state":"completed"}]""" else "[]"
        val wireManifest = if (includeManifest) manifest.toString() else "null"
        val payload = Json.parseToJsonElement("""{"dayId":"2026-12-25","zoneId":"Asia/Damascus","manifestHash":"$hash","manifest":$wireManifest,"tasks":$tasks,"pcTimeUtc":"2026-12-25T12:30:00Z"}""") as JsonObject
        val secret = ByteArray(32)
        val signed = ProtocolV1Codec.buildMessage(secret, "poll_response", "pc_to_phone", pair, sequence.toULong(), ByteArray(16) { nonce }, payload)
        return ProtocolV1Codec.verifyAndParse(secret, signed.body, signed.signature, pair, "pc_to_phone")
    }

    private fun reopen() { store.close(); store = PhoneBridgeStore(context, database) }
}
