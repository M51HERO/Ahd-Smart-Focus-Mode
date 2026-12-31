package io.github.m51hero.covenant

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal enum class CameraGuardState {
    OFF, PREPARING, PAUSED, ANALYZING, FAILED;

    val enabled get() = this != OFF && this != FAILED
}

internal data class GuardWindow(
    val day: LocalDate,
    val zone: ZoneId,
    val hours: ProtectionHours,
    val timing: GuardianTiming,
    val unlockMs: Long?,
) {
    companion object {
        fun current(
            guard: BridgeGuardStatus, wallMs: Long, elapsedMs: Long, unlockMs: Long?,
            interactive: Boolean, locked: Boolean, healthy: Boolean,
        ): GuardWindow? {
            if (elapsedMs < 0 || (unlockMs != null && unlockMs !in 0L..elapsedMs)) return null
            if (guard.needsScheduleRefresh(wallMs)) return null
            val zone = try {
                guard.zoneId?.let(ZoneId::of) ?: return null
            } catch (_: java.time.DateTimeException) { return null }
            val hours = guard.schedule.hours ?: return null
            val timing = guard.schedule.timing
            if (timing.remainingCooldown(unlockMs, elapsedMs) != 0L) return null
            val instant = Instant.ofEpochMilli(wallMs)
            val eligibility = GuardianEligibility(interactive, locked, healthy, guard.schedule.protects(instant, zone), guard.expiry)
            if (!eligibility.allowsAnalysis(wallMs)) return null
            return GuardWindow(instant.atZone(zone).toLocalDate(), zone, hours, timing, unlockMs)
        }
    }
}

internal class ScheduledPresence(val window: GuardWindow) {
    private val session = GuardianSession(window.timing)
    private var lastSampleMs: Long? = null

    fun invalidate() {
        session.invalidate()
        lastSampleMs = null
    }

    fun begin(nowMs: Long, current: GuardWindow?): GuardianSession.Frame? {
        if (current != window) {
            session.invalidate()
            return null
        }
        val previous = lastSampleMs
        if (previous != null && nowMs < previous) {
            invalidate()
            session.onUnlocked(nowMs.coerceAtLeast(0L))
            return null
        }
        if (previous != null && nowMs - previous < 200L) return null
        lastSampleMs = nowMs
        return session.beginFrame(nowMs, eligible = true)
    }

    fun finish(frame: GuardianSession.Frame, current: GuardWindow?, decision: FaceDecision, nowMs: Long) =
        session.finishFrame(frame, current == window, decision, nowMs) == true
}
