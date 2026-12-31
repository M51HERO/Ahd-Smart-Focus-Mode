package io.github.m51hero.covenant

import org.junit.Assert.*
import org.junit.Test

class FaceCalibrationTest {
    private val owner = FaceVerification(FaceDecision.OWNER, 0.92f, "match")
    private val other = FaceVerification(FaceDecision.NOT_OWNER, 0.35f, "different")
    private val unknown = FaceVerification(FaceDecision.UNVERIFIABLE, reason = "invalid")

    private fun FaceCalibration.record(begin: Long, end: Long, result: FaceVerification) =
        checkNotNull(record(checkNotNull(beginSample(begin)), end, result, stillEligible = true))

    @Test fun trialUsesActivePresenceNotPendingOrDefaultDuration() {
        val schedule = ProtectionSchedule(presence = TimerSetting(10, 45, 43_200_000L))
        val trial = FaceCalibration(0, schedule.timing)
        for (time in 0L..10_600L step 200L) assertNull(trial.record(time, time + 5, owner).recommendedMs)
        assertEquals(10_805L, trial.record(10_800, 10_805, owner).recommendedMs)
    }

    @Test fun trialRejectsBurstsAndStopsAfterOneMinute() {
        val trial = FaceCalibration(5000)
        assertNull(trial.beginSample(4999))
        assertEquals(300, (5000L..70_000L).count { trial.beginSample(it) != null })
        assertNull(trial.beginSample(70_001))
    }

    @Test fun staleOrIneligibleInferenceCannotChangeTheReport() {
        val trial = FaceCalibration(0)
        val old = checkNotNull(trial.beginSample(0))
        val current = checkNotNull(trial.beginSample(200))
        assertNull(trial.record(old, 210, owner, true))
        assertNull(trial.record(current, 240, owner, false))
        assertNull(trial.record(current, 250, owner, true))
        val report = trial.record(400, 410, other)
        assertEquals(CalibrationReport(0, 1, 0, null, null, 10, 10, 0.35f), report)
    }

    @Test fun completionMustFallWithinTheSameMinuteAndClockEpoch() {
        val trial = FaceCalibration(5000)
        assertNull(trial.record(checkNotNull(trial.beginSample(5200)), 5199, owner, true))
        assertEquals(1, trial.record(64_700, 64_999, owner).owners)
        assertNull(trial.record(checkNotNull(trial.beginSample(64_999)), 65_000, owner, true))
    }

    @Test fun aSlowInferenceClearsProgressWithoutPublishingStaleMeasurements() {
        val trial = FaceCalibration(0)
        for (t in 0L..20_600L step 200L) assertNull(trial.record(t, t + 50, owner).recommendedMs)
        val delayed = checkNotNull(trial.beginSample(20_800))
        assertNull(trial.record(delayed, 22_800, owner, true))
        val firstFresh = trial.record(23_000, 23_050, owner)
        assertEquals(105, firstFresh.owners)
        assertNull(firstFresh.recommendedMs)
        for (t in 23_200L..43_600L step 200L) assertNull(trial.record(t, t + 50, owner).recommendedMs)
        assertEquals(43_850L, trial.record(43_800, 43_850, owner).recommendedMs)
    }

    @Test fun frameJustInsideTheWindowIsStillCounted() {
        val trial = FaceCalibration(5000)
        val report = trial.record(5000, 6999, other)
        assertEquals(1, report.others)
        assertEquals(1999L, report.maxMs)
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
