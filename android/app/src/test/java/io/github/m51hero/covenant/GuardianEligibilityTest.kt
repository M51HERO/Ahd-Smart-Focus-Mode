package io.github.m51hero.covenant

import org.junit.Assert.*
import org.junit.Test

class GuardianEligibilityTest {
    @Test fun screenScheduleExemptionAndStorageIndependentlyPreventAnalysis() {
        val allowed = GuardianEligibility(true, false, true, true, null)
        assertTrue(allowed.allowsAnalysis(999L))
        assertFalse(allowed.copy(interactive = false).allowsAnalysis(999L))
        assertFalse(allowed.copy(deviceLocked = true).allowsAnalysis(999L))
        assertFalse(allowed.copy(storageHealthy = false).allowsAnalysis(999L))
        assertFalse(allowed.copy(scheduled = false).allowsAnalysis(999L))
        assertFalse(allowed.copy(exemptionExpiryMs = 1000L).allowsAnalysis(999L))
        assertTrue(allowed.copy(exemptionExpiryMs = 1000L).allowsAnalysis(1000L))
    }

    @Test fun unlockCooldownPreventsCaptureAndRequiresNewPresenceEvidence() {
        val session = GuardianSession().apply { onUnlocked(1000L) }
        assertNull(session.beginFrame(30_999L, true))
        val recommendations = (31_000L..54_000L step 200L).filter { t ->
            session.finishFrame(checkNotNull(session.beginFrame(t, true)), true, FaceDecision.OWNER, t + 10) == true
        }
        assertEquals(listOf(51_800L), recommendations)
    }

    @Test fun missedEligibilityAtCompletionDiscardsProgressAndRequiresNewEvidence() {
        val session = GuardianSession()
        for (t in 0L..20_600L step 200L) {
            assertEquals(false, session.finishFrame(checkNotNull(session.beginFrame(t, true)), true, FaceDecision.OWNER, t + 10))
        }
        val stale = checkNotNull(session.beginFrame(20_800L, true))
        assertNull(session.finishFrame(stale, false, FaceDecision.OWNER, 20_810L))
        assertNull(session.finishFrame(stale, true, FaceDecision.OWNER, 20_820L))
        val recommendations = (21_000L..42_000L step 200L).filter { t ->
            session.finishFrame(checkNotNull(session.beginFrame(t, true)), true, FaceDecision.OWNER, t + 10) == true
        }
        assertEquals(listOf(41_800L), recommendations)
    }

    @Test fun explicitInvalidationAndClockRollbackRejectInFlightFrames() {
        val session = GuardianSession()
        val frame = checkNotNull(session.beginFrame(50_000L, true))
        session.invalidate()
        assertNull(session.finishFrame(frame, true, FaceDecision.OWNER, 50_010L))
        assertNull(session.beginFrame(0L, true))
        assertNull(session.beginFrame(29_999L, true))
        assertNotNull(session.beginFrame(30_000L, true))
    }
}
