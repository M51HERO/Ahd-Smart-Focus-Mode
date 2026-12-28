package io.github.m51hero.covenant

internal fun canCalibrate(
    interactive: Boolean, locked: Boolean, storageHealthy: Boolean, exemptionExpiry: Long?, wallMs: Long,
): Boolean = interactive && !locked && storageHealthy && (exemptionExpiry == null || wallMs >= exemptionExpiry)

/** One visible debug trial. No images, templates or per-frame history leave the analyzer. */
internal class FaceCalibration(private val startedMs: Long) {
    private val presence = GuardianPresence()
    private var nextMs = startedMs
    private var owners = 0
    private var others = 0
    private var unknown = 0
    private var firstOwnerMs: Long? = null
    private var recommendedMs: Long? = null
    private var totalMs = 0L
    private var maxMs = 0L

    fun sampleDue(nowMs: Long): Boolean {
        if (nowMs < nextMs || nowMs - startedMs >= DURATION_MS) return false
        nextMs = nowMs + INTERVAL_MS
        return true
    }

    fun record(beginMs: Long, endMs: Long, verification: FaceVerification): CalibrationReport {
        require(beginMs >= startedMs && endMs >= beginMs)
        when (verification.decision) {
            FaceDecision.OWNER -> {
                owners++
                if (firstOwnerMs == null) firstOwnerMs = endMs - startedMs
            }
            FaceDecision.NOT_OWNER -> others++
            FaceDecision.UNVERIFIABLE -> unknown++
        }
        val duration = endMs - beginMs
        totalMs += duration
        maxMs = maxOf(maxMs, duration)
        if (presence.observe(beginMs, true, verification.decision) && recommendedMs == null) {
            recommendedMs = endMs - startedMs
        }
        return CalibrationReport(owners, others, unknown, firstOwnerMs, recommendedMs,
            totalMs / (owners + others + unknown), maxMs, verification.score)
    }

    companion object {
        const val DURATION_MS = 60_000L
        private const val INTERVAL_MS = 200L
    }
}

internal data class CalibrationReport(
    val owners: Int, val others: Int, val unknown: Int,
    val firstOwnerMs: Long?, val recommendedMs: Long?,
    val meanMs: Long, val maxMs: Long, val lastScore: Float?,
)
