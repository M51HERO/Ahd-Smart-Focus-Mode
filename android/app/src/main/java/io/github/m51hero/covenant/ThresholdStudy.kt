package io.github.m51hero.covenant

import kotlin.math.sqrt

internal enum class StudySubject { OWNER, GUEST_1, GUEST_2 }
internal enum class StudyCondition { NORMAL, DIM, BACKLIT, ANGLE, DISTANCE }

internal data class ErrorCount(val errors: Int = 0, val measured: Int = 0, val unknown: Int = 0) {
    operator fun plus(other: ErrorCount) = ErrorCount(
        errors + other.errors, measured + other.measured, unknown + other.unknown,
    )

    /** Wilson interval assuming independent trials. Repeated captures may be correlated. */
    fun wilson95(): ClosedFloatingPointRange<Double>? {
        if (measured == 0) return null
        val z = 1.959963984540054
        val p = errors.toDouble() / measured
        val center = errors + z * z / 2
        val radius = z * sqrt(errors * (1 - p) + z * z / 4)
        val denominator = measured + z * z
        return ((center - radius) / denominator).coerceAtLeast(0.0)..
            ((center + radius) / denominator).coerceAtMost(1.0)
    }
}

/** Count labelled manual probes without retaining similarity scores. */
internal class ThresholdStudy private constructor(
    val candidate: Float?,
    private val bins: Map<Pair<StudyCondition, StudySubject>, Map<Float, ErrorCount>>,
) {
    constructor() : this(null, emptyMap())

    val thresholds = if (candidate == null) options else listOf(candidate, BASELINE).distinct()

    fun counts(threshold: Float, subject: StudySubject, condition: StudyCondition? = null): ErrorCount {
        require(threshold in thresholds)
        return StudyCondition.entries.filter { condition == null || it == condition }.fold(ErrorCount()) { sum, c ->
            sum + (bins[c to subject]?.get(threshold) ?: ErrorCount())
        }
    }

    fun record(condition: StudyCondition, subject: StudySubject, result: FaceVerification): ThresholdStudy {
        val key = condition to subject
        val score = result.score?.takeIf { result.decision != FaceDecision.UNVERIFIABLE && it in -1f..1f }
        val updated = thresholds.associateWith { threshold ->
            val previous = bins[key]?.get(threshold) ?: ErrorCount()
            if (score == null) previous.copy(unknown = previous.unknown + 1)
            else {
                val error = (score >= threshold) != (subject == StudySubject.OWNER)
                previous.copy(errors = previous.errors + (if (error) 1 else 0), measured = previous.measured + 1)
            }
        }
        return ThresholdStudy(candidate, bins + (key to updated))
    }

    val canValidate get() = candidate == null && StudySubject.entries.all { counts(BASELINE, it).measured > 0 }

    /** Freeze one candidate before new probes. No development counts enter validation. */
    fun validateAt(threshold: Float): ThresholdStudy {
        check(canValidate)
        require(threshold in options)
        return ThresholdStudy(threshold, emptyMap())
    }

    companion object {
        const val BASELINE = FaceIdentityStore.OWNER_THRESHOLD
        val options = listOf(0.60f, 0.65f, 0.70f, 0.75f, BASELINE, 0.85f, 0.90f).distinct().sorted()
    }
}
