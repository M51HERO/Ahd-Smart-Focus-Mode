package io.github.m51hero.covenant

/** In-memory temporal policy. A true result is a recommendation, never a device action. */
internal class GuardianPresence {
    private data class Sample(val time: Long, val decision: FaceDecision)

    private val samples = ArrayDeque<Sample>()
    private var lastTime: Long? = null
    private var cooldownUntil: Long? = null
    private var presenceSince: Long? = null
    private var lastOwner: Long? = null
    private var recommended = false

    fun onManualUnlock(elapsedMs: Long) {
        resetObservations()
        lastTime = elapsedMs
        cooldownUntil = elapsedMs + COOLDOWN_MS
    }

    /** Supply elapsedRealtime and sample at approximately five frames per second. */
    fun observe(elapsedMs: Long, eligible: Boolean, frame: FaceDecision): Boolean {
        val previous = lastTime
        if (elapsedMs < 0 || (previous != null && elapsedMs < previous)) {
            resetObservations()
            // A new clock epoch cannot preserve a partial positive result or remaining cooldown.
            cooldownUntil = if (elapsedMs >= 0) elapsedMs + COOLDOWN_MS else null
            lastTime = elapsedMs.takeIf { it >= 0 }
            return false
        }
        if (!eligible || (cooldownUntil?.let { elapsedMs < it } == true)) {
            resetObservations()
            lastTime = elapsedMs
            return false
        }
        if (elapsedMs == previous) return false
        lastTime = elapsedMs
        if (previous != null && elapsedMs - previous > MAX_GAP_MS) resetObservations()
        if (lastOwner?.let { elapsedMs - it > MAX_GAP_MS } == true) {
            presenceSince = null
            lastOwner = null
        }

        while (samples.firstOrNull()?.let { elapsedMs - it.time >= WINDOW_MS } == true) {
            samples.removeFirst()
        }
        // Bound memory and avoid counting a burst of duplicate-time samples as camera coverage.
        if (samples.lastOrNull()?.let { elapsedMs - it.time < MIN_FRAME_SPACING_MS } != true) {
            samples.addLast(Sample(elapsedMs, frame))
        } else {
            return false
        }
        val verified = samples.count { it.decision != FaceDecision.UNVERIFIABLE }
        val matches = samples.count { it.decision == FaceDecision.OWNER }
        if (frame != FaceDecision.OWNER || verified < MIN_VERIFIED || matches * 5 < verified * 3) {
            return false
        }

        lastOwner = elapsedMs
        val began = presenceSince ?: elapsedMs.also { presenceSince = it }
        if (!recommended && elapsedMs - began >= PRESENCE_MS) {
            recommended = true
            return true
        }
        return false
    }

    private fun resetObservations() {
        samples.clear()
        presenceSince = null
        lastOwner = null
        recommended = false
    }

    companion object {
        const val COOLDOWN_MS = 30_000L
        const val PRESENCE_MS = 20_000L
        const val MAX_GAP_MS = 2_000L
        private const val WINDOW_MS = 2_000L
        private const val MIN_FRAME_SPACING_MS = 125L
        private const val MIN_VERIFIED = 5
    }
}
