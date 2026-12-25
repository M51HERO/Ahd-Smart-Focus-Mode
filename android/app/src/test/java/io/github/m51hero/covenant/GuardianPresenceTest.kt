package io.github.m51hero.covenant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardianPresenceTest {
    @Test fun firstRecommendationRequiresFiveFramesAndTwentySecondsOfPresence() {
        val presence = GuardianPresence()
        val recommendations = (0L..25_000L step 200L).filter {
            presence.observe(it, true, FaceDecision.OWNER)
        }
        assertEquals(listOf(20_800L), recommendations)
    }

    @Test fun noClassificationDuringCooldownCountsTowardPresence() {
        val presence = GuardianPresence().apply { onManualUnlock(0) }
        val recommendations = (0L..52_000L step 200L).filter {
            presence.observe(it, true, FaceDecision.OWNER)
        }
        assertEquals(listOf(50_800L), recommendations)
    }

    @Test fun insufficientEvidenceCannotAccumulateFromUnverifiableFrames() {
        val presence = GuardianPresence()
        for (t in 0L..90_000L step 200L) {
            val frame = if ((t / 200) % 3 == 0L) FaceDecision.OWNER else FaceDecision.UNVERIFIABLE
            assertFalse(presence.observe(t, true, frame))
        }
    }

    @Test fun sixtyPercentWindowIsEnoughButFortyPercentIsNot() {
        fun firstRecommendation(owners: Int): Long? {
            val presence = GuardianPresence()
            return (0L..25_000L step 200L).firstOrNull { t ->
                val decision = if ((t / 200) % 5 < owners) FaceDecision.OWNER else FaceDecision.NOT_OWNER
                presence.observe(t, true, decision)
            }
        }
        assertTrue(firstRecommendation(3)?.let { it in 20_000L..22_000L } == true)
        assertEquals(null, firstRecommendation(2))
    }

    @Test fun aBriefGapPreservesPresenceAndLossOfQualifiedEvidenceResetsIt() {
        fun firstRecommendation(gap: Long): Long? {
            val presence = GuardianPresence()
            for (t in 0L..10_000L step 200L) assertFalse(presence.observe(t, true, FaceDecision.OWNER))
            return (10_000L + gap..35_000L step 200L).firstOrNull {
                presence.observe(it, true, FaceDecision.OWNER)
            }
        }
        assertEquals(20_800L, firstRecommendation(800))
        assertEquals(32_801L, firstRecommendation(2_001))
    }

    @Test fun leavingProtectionOrClockRollbackDiscardsProgress() {
        val presence = GuardianPresence()
        for (t in 0L..20_000L step 200L) assertFalse(presence.observe(t, true, FaceDecision.OWNER))
        assertFalse(presence.observe(20_200, false, FaceDecision.OWNER))
        assertFalse(presence.observe(20_400, true, FaceDecision.OWNER))
        assertFalse(presence.observe(0, true, FaceDecision.OWNER))
        for (t in 200L..50_600L step 200L) assertFalse(presence.observe(t, true, FaceDecision.OWNER))
        assertTrue(presence.observe(50_800, true, FaceDecision.OWNER))
    }

    @Test fun cameraBurstCannotProvideEvidenceAtTheSameOrNearlySameTimestamp() {
        val presence = GuardianPresence()
        for (t in 0L..30_000L step 1000L) {
            repeat(10) { i -> assertFalse(presence.observe(t + i, true, FaceDecision.OWNER)) }
        }
    }
}
