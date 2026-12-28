package io.github.m51hero.covenant

import org.junit.Assert.*
import org.junit.Test

class FaceCalibrationTest {
    private val owner = FaceVerification(FaceDecision.OWNER, 0.92f, "match")
    private val other = FaceVerification(FaceDecision.NOT_OWNER, 0.35f, "different")
    private val unknown = FaceVerification(FaceDecision.UNVERIFIABLE, reason = "invalid")

    @Test fun trialRequiresUnlockedScreenAndNoActiveExemptionOrStorageFailure() {
        assertTrue(canCalibrate(true, false, true, null, 999))
        assertTrue(canCalibrate(true, false, true, 1000, 1000))
        assertFalse(canCalibrate(true, false, true, 1000, 999))
        assertFalse(canCalibrate(false, false, true, null, 999))
        assertFalse(canCalibrate(true, true, true, null, 999))
        assertFalse(canCalibrate(true, false, false, null, 999))
    }

    @Test fun trialRejectsBurstsAndStopsAfterOneMinute() {
        val trial = FaceCalibration(5000)
        assertFalse(trial.sampleDue(4999))
        assertEquals(300, (5000L..70_000L).count(trial::sampleDue))
        assertFalse(trial.sampleDue(70_001))
    }

    @Test fun countsOnlyProcessedFramesAndMeasuresFirstMatchAtCompletion() {
        val trial = FaceCalibration(5000)
        assertNull(trial.record(5200, 5210, unknown).firstOwnerMs)
        trial.record(5400, 5440, other)
        trial.record(5600, 5630, owner)
        val report = trial.record(5800, 5820, owner)
        assertEquals(CalibrationReport(2, 1, 1, 630L, null, 25, 40, 0.92f), report)
    }

    @Test fun reportsTheFirstRecommendationWithoutTakingAction() {
        val trial = FaceCalibration(0)
        val reports = (0L..25_000L step 200L).map { trial.record(it, it + 50, owner) }
        assertTrue(reports.take(104).all { it.recommendedMs == null })
        assertEquals(20_850L, reports.last().recommendedMs)
        assertNull(FaceCalibration(30_000).record(30_000, 30_001, owner).recommendedMs)
    }

    @Test fun bestValidScoreWinsAndUnknownFacesDoNotVoteAgainstOwner() {
        val points = listOf(floatArrayOf(0f), floatArrayOf(1f), floatArrayOf(2f))
        assertEquals(owner, bestFace(points) { listOf(other, owner, unknown)[it.first().toInt()] })
        assertEquals(other, bestFace(points) { if (it.first() == 1f) other else null })
        assertEquals(FaceDecision.UNVERIFIABLE, bestFace(points) { unknown }.decision)
        assertEquals(FaceDecision.UNVERIFIABLE, bestFace(emptyList()) { owner }.decision)
    }
}
