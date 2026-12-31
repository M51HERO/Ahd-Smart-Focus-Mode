package io.github.m51hero.covenant

import java.nio.ByteBuffer
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ScheduledGuardTest {
    private val noon = Instant.parse("2026-12-25T12:00:00Z").toEpochMilli()
    private val allDay = ProtectionSchedule(ProtectionHours(0, 0))
    private val initial = BridgeGuardStatus("UTC", null, null, allDay)

    private inner class Simulation : GuardFaceEngine {
        var time = 30_000L
        var wall = noon
        var guard = initial
        var unlocked = 0L
        var interactive = true
        var locked = false
        var healthy = true
        var ready = true
        var decision = FaceDecision.OWNER
        var during: () -> Unit = {}
        var calls = 0
        var copies = 0
        var last: FaceFrameInput? = null
        fun current() = GuardWindow.current(guard, wall, time, unlocked, interactive, locked, healthy)
        val session = ScheduledGuard(checkNotNull(current()), this, ::current) { time }
        override fun available() = ready
        override fun close() { ready = false }
        override fun classify(frame: FaceFrameInput): FaceDecision {
            calls++
            assertArrayEquals(byteArrayOf(1, 2, 3), frame.rgb)
            during()
            return decision
        }
        fun frame(at: Long, onCopy: () -> Unit = {}): ScheduledGuard.Recommendation? {
            time = at
            return session.analyze {
                copies++
                onCopy()
                FaceFrameInput.fromRgba8888(ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4)), 1, 1, 4, 0)
                    .also { last = it }
            }.also { last?.let { assertArrayEquals(ByteArray(3), it.rgb) } }
        }
        fun prime() {
            for (t in 30_000L..50_600L step 200L) assertNull(frame(t))
        }
        fun recommend(): ScheduledGuard.Recommendation {
            prime()
            return checkNotNull(frame(50_800L))
        }
    }

    @Test fun cooldownSamplingAndPresenceProduceOnlyOneConsumableRecommendation() = with(Simulation()) {
        for (t in 0L until 30_000L step 100L) assertNull(frame(t))
        assertEquals(0, copies)
        for (t in 30_000L until 50_800L step 50L) assertNull(frame(t))
        assertEquals(104, calls)
        val result = checkNotNull(frame(50_800L))
        assertTrue(session.consume(result))
        assertFalse(session.consume(result))
        for (t in 51_000L..80_000L step 200L) assertNull(frame(t))
    }

    @Test fun staleCopySkipsInferenceAndRollbackInvalidatesQueuedEvidence() {
        with(Simulation()) {
            assertNull(frame(30_000L) { time += 2_000L })
            assertEquals(0, calls)
        }
        with(Simulation()) {
            val queued = recommend()
            assertNull(frame(40_000L))
            time = 51_000L
            assertFalse(session.consume(queued))
        }
    }

    @Test fun onlyQualifiedOwnerEvidenceCanRecommend() {
        for (type in listOf(FaceDecision.UNVERIFIABLE, FaceDecision.NOT_OWNER)) with(Simulation()) {
            decision = type
            for (t in 30_000L..65_000L step 200L) assertNull(frame(t))
            assertTrue(calls > 100)
        }
    }

    private val interruptions = listOf<Simulation.() -> Unit>(
        { guard = guard.copy(expiry = wall + 1) },
        { interactive = false }, { locked = true }, { healthy = false }, { ready = false },
        { guard = guard.copy(schedule = allDay.copy(hours = ProtectionHours(480, 720))) },
        { guard = guard.copy(schedule = allDay.copy(exceptions = setOf(LocalDate.parse("2026-12-25")))) },
        { guard = guard.copy(schedule = allDay.copy(presence = TimerSetting(25))) },
        { guard = guard.copy(zoneId = "Asia/Damascus") }, { wall += 43_200_000L },
        { unlocked = time }, { session.stop() },
    )

    @Test fun changesBeforeCopyBeforeInferenceDuringInferenceAndBeforeDeliveryCancelEvidence() {
        for (change in interruptions) {
            with(Simulation()) {
                prime()
                change()
                assertNull(frame(50_800))
                assertEquals(104, copies)
            }
            with(Simulation()) {
                prime()
                assertNull(frame(50_800) { change() })
                assertEquals(104, calls)
            }
            with(Simulation()) {
                prime()
                during = { change() }
                assertNull(frame(50_800))
                assertEquals(105, calls)
            }
            with(Simulation()) {
                val result = recommend()
                change()
                assertFalse(session.consume(result))
            }
        }
    }

    @Test fun interruptedEvidenceAndQueuedResultsCannotSurviveAnExemptionEvenIfItEnds() = with(Simulation()) {
        val queued = recommend()
        guard = guard.copy(expiry = wall + 1)
        assertNull(frame(51_000))
        wall++
        assertFalse(session.consume(queued))
        for (t in 51_200L until 72_000L step 200L) assertNull(frame(t))
        assertTrue(session.consume(checkNotNull(frame(72_000))))
    }

    @Test fun delayedDeliveryAndLateInferenceFailClosedAtTwoSeconds() {
        for (delay in listOf(-1L, 1999L, 2000L)) with(Simulation()) {
            val result = recommend()
            time += delay
            assertEquals(delay == 1999L, session.consume(result))
            assertFalse(session.consume(result))
        }
        with(Simulation()) {
            prime()
            during = { time += 2000L }
            assertNull(frame(50_800L))
            during = {}
            assertNull(frame(52_800L))
        }
    }

    @Test fun classifierExceptionWipesTheFrameAndInvalidatesAnyPendingResult() = with(Simulation()) {
        val queued = recommend()
        during = { error("simulated failure") }
        assertThrows(IllegalStateException::class.java) { frame(51_000L) }
        assertArrayEquals(ByteArray(3), last!!.rgb)
        assertFalse(session.consume(queued))
        assertNull(frame(51_200L))
    }

    @Test fun dueChangesRequireFreshStorageButABlockedZoneChangeKeepsCurrentProtection() = with(Simulation()) {
        for (state in listOf(
            initial.copy(schedule = allDay.copy(disabling = true, hoursDue = noon)),
            initial.copy(schedule = allDay.copy(cooldown = TimerSetting(30, 40, noon))),
            initial.copy(schedule = allDay.copy(presence = TimerSetting(20, 25, noon))),
            initial.copy(pendingZoneId = "Europe/Paris", pendingZoneDue = noon),
        )) {
            guard = state
            wall = noon - 1
            assertNotNull(current())
            wall++
            assertNull(current())
        }
        guard = guard.copy(zoneWaitingForPlan = true)
        assertNotNull(current())
        guard = initial.copy(zoneId = "invalid/zone")
        assertNull(current())
    }

    @Test fun overnightWindowUsesSelectedZoneAndExceptionForTheNewLocalDay() = with(Simulation()) {
        guard = initial.copy(zoneId = "Asia/Damascus", schedule = allDay.copy(hours = ProtectionHours(1320, 360)))
        wall = Instant.parse("2026-12-25T19:00:00Z").toEpochMilli() - 1
        assertNull(current())
        wall++
        val evening = checkNotNull(current())
        wall += 7_200_000L
        assertNotEquals(evening.day, current()?.day)
        guard = guard.copy(schedule = guard.schedule.copy(exceptions = setOf(evening.day.plusDays(1))))
        assertNull(current())
        guard = guard.copy(schedule = guard.schedule.copy(exceptions = emptySet()))
        wall += 21_600_000L - 1
        assertNotNull(current())
        wall++
        assertNull(current())
    }
}
