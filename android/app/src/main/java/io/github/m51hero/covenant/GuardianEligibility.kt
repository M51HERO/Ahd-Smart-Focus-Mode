package io.github.m51hero.covenant

/** Inputs for one eligibility check. Call again after inference and immediately before acting. */
internal data class GuardianEligibility(
    val interactive: Boolean,
    val deviceLocked: Boolean,
    val storageHealthy: Boolean,
    val scheduled: Boolean,
    val exemptionExpiryMs: Long?,
) {
    fun allowsAnalysis(wallMs: Long): Boolean = interactive && !deviceLocked && storageHealthy &&
        scheduled && (exemptionExpiryMs == null || wallMs >= exemptionExpiryMs)
}

/** Analysis timing and recommendation state. No Android side effects. Confine to one worker. */
internal class GuardianSession(private val timing: GuardianTiming = GuardianTiming()) {
    private val presence = GuardianPresence(timing)
    private var inFlight: Frame? = null
    private var latestTime: Long? = null
    private var cooldownStarted: Long? = null

    fun onUnlocked(elapsedMs: Long) {
        require(elapsedMs >= 0)
        inFlight = null
        latestTime = elapsedMs
        cooldownStarted = elapsedMs
        presence.onManualUnlock(elapsedMs)
    }

    fun invalidate() {
        inFlight = null
        // An ineligible observation clears progress without shortening the unlock cooldown.
        latestTime?.let { presence.observe(it, false, FaceDecision.UNVERIFIABLE) }
    }

    fun beginFrame(elapsedMs: Long, eligible: Boolean): Frame? {
        if (elapsedMs < 0) {
            invalidate()
            return null
        }
        if (latestTime?.let { elapsedMs < it } == true) onUnlocked(elapsedMs)
        latestTime = elapsedMs
        if (!eligible) {
            invalidate()
            return null
        }
        if (cooldownStarted?.let { elapsedMs - it < timing.cooldownMs } == true) return null
        return Frame(elapsedMs).also { inFlight = it }
    }

    /** Null means discard the entire result, including any calibration metrics. */
    fun finishFrame(
        frame: Frame, stillEligible: Boolean, decision: FaceDecision, completedMs: Long,
    ): Boolean? {
        if (frame !== inFlight) return null
        // A capture outside the current observation window cannot establish present evidence.
        if (!stillEligible || completedMs < frame.elapsedMs ||
            completedMs - frame.elapsedMs >= GuardianPresence.WINDOW_MS) {
            invalidate()
            return null
        }
        inFlight = null
        return presence.observe(frame.elapsedMs, true, decision)
    }

    class Frame(val elapsedMs: Long)
}
