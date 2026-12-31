package io.github.m51hero.covenant

import org.junit.Assert.*
import org.junit.Test

class ThresholdStudyTest {
    private val normal = StudyCondition.NORMAL
    private val owner = StudySubject.OWNER
    private val guest = StudySubject.GUEST_1
    private val baseline = ThresholdStudy.BASELINE
    private fun result(score: Float?) = FaceVerification(
        if (score != null && score >= baseline) FaceDecision.OWNER else FaceDecision.NOT_OWNER, score, "synthetic",
    )

    @Test fun usesUnroundedScoresAndInclusiveThresholds() {
        val study = ThresholdStudy().record(normal, owner, result(Math.nextDown(baseline)))
            .record(normal, owner, result(baseline)).record(normal, guest, result(baseline))
        assertEquals(ErrorCount(1, 2), study.counts(baseline, owner))
        assertEquals(ErrorCount(0, 2), study.counts(0.75f, owner))
        assertEquals(ErrorCount(1, 1), study.counts(baseline, guest))
        assertEquals(ErrorCount(0, 1), study.counts(0.85f, guest))
    }

    @Test fun invalidOrUnverifiableProbesNeverImproveErrorRates() {
        var study = ThresholdStudy()
        for (bad in listOf(null, Float.NaN, Float.POSITIVE_INFINITY, -1.01f, 1.01f)) {
            study = study.record(normal, owner, result(bad))
        }
        study = study.record(normal, owner, FaceVerification(FaceDecision.UNVERIFIABLE, 0.99f, "invalid"))
        for (threshold in study.thresholds) {
            assertEquals(ErrorCount(0, 0, 6), study.counts(threshold, owner))
            assertNull(study.counts(threshold, owner).wilson95())
        }
    }

    @Test fun separatesConditionsAndParticipants() {
        val study = ThresholdStudy().record(normal, guest, result(1f))
            .record(StudyCondition.DIM, guest, result(-1f))
            .record(StudyCondition.DIM, StudySubject.GUEST_2, result(null))
        assertEquals(ErrorCount(1, 2), study.counts(baseline, guest))
        assertEquals(ErrorCount(0, 1), study.counts(baseline, guest, StudyCondition.DIM))
        assertEquals(ErrorCount(0, 0, 1), study.counts(baseline, StudySubject.GUEST_2))
        assertEquals(ErrorCount(), study.counts(baseline, owner))
    }

    @Test fun validationUsesFreshCountsAndCannotRetuneOnValidationData() {
        val partial = ThresholdStudy().record(normal, owner, result(0.9f)).record(normal, guest, result(0.45f))
        assertFalse(partial.record(normal, StudySubject.GUEST_2, result(null)).canValidate)
        assertThrows(IllegalStateException::class.java) { partial.validateAt(baseline) }
        val dev = partial.record(normal, StudySubject.GUEST_2, result(0.61f))
        assertThrows(IllegalArgumentException::class.java) { dev.validateAt(0.01f) }
        assertEquals(listOf(baseline), dev.validateAt(baseline).thresholds)
        val validation = dev.validateAt(0.6f)
        assertEquals(listOf(0.6f, baseline), validation.thresholds)
        for (subject in StudySubject.entries) assertEquals(ErrorCount(), validation.counts(baseline, subject))
        val measured = StudySubject.entries.fold(validation) { study, s -> study.record(normal, s, result(0.71f)) }
        assertFalse(measured.canValidate)
        assertThrows(IllegalStateException::class.java) { measured.validateAt(baseline) }
        assertEquals(ErrorCount(0, 1), measured.counts(0.6f, owner))
        assertEquals(ErrorCount(1, 1), measured.counts(baseline, owner))
        assertEquals(0.80f, FaceIdentityStore.OWNER_THRESHOLD)
    }

    @Test fun zeroObservedErrorsStillHaveUncertainty() {
        val range = checkNotNull(ErrorCount(0, 40, 15).wilson95())
        assertEquals(0.0, range.start, 1e-12)
        assertEquals(0.087622, range.endInclusive, 1e-6)
        assertEquals(1.0, checkNotNull(ErrorCount(40, 40).wilson95()).endInclusive, 1e-12)
    }
}
