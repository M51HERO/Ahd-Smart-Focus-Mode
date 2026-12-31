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
    val unlockMs: Long,
) {
    companion object {
        fun current(
            guard: BridgeGuardStatus, wallMs: Long, elapsedMs: Long, unlockMs: Long,
            interactive: Boolean, locked: Boolean, healthy: Boolean,
        ): GuardWindow? {
            val zone = guard.zoneId?.let(ZoneId::of) ?: return null
            val hours = guard.schedule.hours ?: return null
            val timing = guard.schedule.timing
            if (timing.remainingCooldown(unlockMs, elapsedMs) != 0L) return null
            val eligibility = GuardianEligibility(interactive, locked, healthy, guard.protects(wallMs), guard.expiry)
            if (!eligibility.allowsAnalysis(wallMs)) return null
            return GuardWindow(Instant.ofEpochMilli(wallMs).atZone(zone).toLocalDate(), zone, hours, timing, unlockMs)
        }
    }
}

internal class ScheduledPresence(val window: GuardWindow) {
    private val session = GuardianSession(window.timing)
    private var nextSampleMs = 0L

    fun begin(nowMs: Long, current: GuardWindow?): GuardianSession.Frame? {
        if (current != window) {
            session.invalidate()
            return null
        }
        if (nowMs < nextSampleMs) return null
        nextSampleMs = nowMs + 200L
        return session.beginFrame(nowMs, eligible = true)
    }

    fun finish(frame: GuardianSession.Frame, current: GuardWindow?, decision: FaceDecision, nowMs: Long) =
        session.finishFrame(frame, current == window, decision, nowMs) == true
}
