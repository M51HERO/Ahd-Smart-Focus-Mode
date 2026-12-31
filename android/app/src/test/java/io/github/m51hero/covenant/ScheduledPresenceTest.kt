package io.github.m51hero.covenant

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ScheduledPresenceTest {
    private val noon = Instant.parse("2026-12-30T12:00:00Z").toEpochMilli()
    private val schedule = ProtectionSchedule(ProtectionHours(0, 0))
    private val guard = BridgeGuardStatus("UTC", null, null, schedule)
    private val window = checkNotNull(current())

    private fun current(
        state: BridgeGuardStatus = guard, wall: Long = noon, elapsed: Long = 35_000L,
        unlock: Long = 5000L, interactive: Boolean = true, locked: Boolean = false, healthy: Boolean = true,
    ) = GuardWindow.current(state, wall, elapsed, unlock, interactive, locked, healthy)

    @Test fun cooldownExemptionAndScheduleAreCheckedAtTheirExactBoundaries() {
        assertNull(current(elapsed = 34_999))
        assertNull(current(unlock = 5001))
        assertNull(current(guard.copy(expiry = noon + 1)))
        assertEquals(window, current(guard.copy(expiry = noon)))
        assertNull(current(guard.copy(zoneId = null)))
        assertNull(current(guard.copy(schedule = ProtectionSchedule())))
        val morning = guard.copy(schedule = schedule.copy(hours = ProtectionHours(480, 720)))
        assertNotNull(current(morning, wall = noon - 1))
        assertNull(current(morning))
        assertNull(current(guard.copy(schedule = schedule.copy(exceptions = setOf(LocalDate.parse("2026-12-30"))))))
    }

    @Test fun screenLockAndUnavailableStorageSuspendAnalysis() {
        assertNull(current(interactive = false))
        assertNull(current(locked = true))
        assertNull(current(healthy = false))
    }

    @Test fun aSupersededWindowCannotCompleteThePresenceTimer() {
        val changes = listOf(null, current(wall = noon + 43_200_000L), current(unlock = 4000),
            current(guard.copy(zoneId = "Asia/Damascus")),
            current(guard.copy(schedule = schedule.copy(presence = TimerSetting(10)))))
        for (changed in changes) {
            val session = ScheduledPresence(window)
            fun observe(time: Long, endWindow: GuardWindow?): Boolean {
                val sample = checkNotNull(session.begin(time, window))
                return session.finish(sample, endWindow, FaceDecision.OWNER, time + 10)
            }
            for (time in 35_000L..55_600L step 200L) assertFalse(observe(time, window))
            assertFalse(observe(55_800, changed))
            assertFalse(observe(56_000, window))
            assertNull(session.begin(56_200, changed))
        }
    }

    @Test fun freshContinuousOwnerEvidenceRecommendsOnlyOnceAndRejectsBursts() {
        val session = ScheduledPresence(window)
        val recommendations = (35_000L..60_000L step 200L).filter { time ->
            val frame = checkNotNull(session.begin(time, window))
            assertNull(session.begin(time + 10, window))
            session.finish(frame, window, FaceDecision.OWNER, time + 20)
        }
        assertEquals(listOf(55_800L), recommendations)
    }
}
