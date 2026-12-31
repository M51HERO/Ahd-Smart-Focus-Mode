package io.github.m51hero.covenant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardSimulationTest {
    private val initial = SimulationState(
        elapsedMs = 0L,
        cooldownRemainingMs = 30_000L,
        presenceMs = 0L,
        presenceTargetMs = 20_000L,
        phase = SimulationPhase.COOLDOWN,
        recommendations = 0,
    )

    @Test fun cooldownThenFiveSamplesAndTwentySecondsAreRequired() {
        val simulation = GuardSimulation()
        assertEquals(initial, simulation.state)
        simulation.advance(29_999)
        assertEquals(initial.copy(elapsedMs = 29_999L, cooldownRemainingMs = 1L), simulation.state)
        simulation.advance(1)
        assertEquals(0L, simulation.state.cooldownRemainingMs)
        assertEquals(SimulationPhase.SAMPLING, simulation.state.phase)
        repeat(3) {
            simulation.advance(200)
            assertEquals(SimulationPhase.SAMPLING, simulation.state.phase)
        }
        simulation.advance(199)
        assertEquals(SimulationPhase.SAMPLING, simulation.state.phase)
        simulation.advance(1)
        assertEquals(30_800L, simulation.state.elapsedMs)
        assertEquals(SimulationPhase.PRESENT, simulation.state.phase)
        assertEquals(0L, simulation.state.presenceMs)

        simulation.advance(19_999)
        assertEquals(19_999L, simulation.state.presenceMs)
        assertEquals(SimulationPhase.PRESENT, simulation.state.phase)
        assertFalse(simulation.deliver())
        simulation.advance(1)
        assertEquals(50_800L, simulation.state.elapsedMs)
        assertEquals(20_000L, simulation.state.presenceMs)
        assertEquals(SimulationPhase.PENDING, simulation.state.phase)
        assertEquals(0, simulation.state.recommendations)
    }

    @Test fun largeAdvancePausesAtFirstRecommendationUntilExplicitSingleDelivery() {
        val simulation = GuardSimulation()
        simulation.advance(60_000)
        val pending = simulation.state
        assertEquals(50_800L, pending.elapsedMs)
        assertEquals(SimulationPhase.PENDING, pending.phase)
        assertEquals(0, pending.recommendations)
        simulation.advance(10_000)
        assertEquals(pending, simulation.state)

        assertTrue(simulation.deliver())
        assertFalse(simulation.deliver())
        assertEquals(SimulationPhase.DELIVERED, simulation.state.phase)
        assertEquals(1, simulation.state.recommendations)
        simulation.advance(60_000)
        assertEquals(110_800L, simulation.state.elapsedMs)
        assertFalse(simulation.deliver())
        assertEquals(1, simulation.state.recommendations)
    }

    @Test fun exemptionInvalidatesPendingEvenWhenCancelledImmediately() {
        val simulation = GuardSimulation()
        simulation.advance(50_800)
        assertEquals(SimulationPhase.PENDING, simulation.state.phase)
        simulation.setExempt(true)
        assertEquals(SimulationPhase.EXEMPT, simulation.state.phase)
        assertFalse(simulation.deliver())
        simulation.setExempt(false)
        assertFalse(simulation.deliver())
        assertEquals(0, simulation.state.recommendations)
        simulation.advance(20_799)
        assertFalse(simulation.deliver())
        simulation.advance(1)
        assertTrue(simulation.deliver())
        assertEquals(1, simulation.state.recommendations)
    }

    @Test fun exemptionDiscardsPartialPresenceAndResumesSamplingAtCancellationTime() {
        val simulation = GuardSimulation()
        simulation.advance(40_000)
        assertEquals(9_200L, simulation.state.presenceMs)
        simulation.setExempt(true)
        assertEquals(0L, simulation.state.presenceMs)
        simulation.advance(30_017)
        assertEquals(70_017L, simulation.state.elapsedMs)
        assertEquals(SimulationPhase.EXEMPT, simulation.state.phase)
        assertEquals(0L, simulation.state.presenceMs)
        assertFalse(simulation.deliver())

        simulation.setExempt(false)
        assertEquals(0L, simulation.state.cooldownRemainingMs)
        simulation.advance(799)
        assertEquals(SimulationPhase.SAMPLING, simulation.state.phase)
        simulation.advance(1)
        assertEquals(SimulationPhase.PRESENT, simulation.state.phase)
        assertEquals(0L, simulation.state.presenceMs)
        simulation.advance(20_000)
        assertEquals(90_817L, simulation.state.elapsedMs)
        assertTrue(simulation.deliver())
    }

    @Test fun cancellingExemptionDuringCooldownPreservesOriginalDeadline() {
        val simulation = GuardSimulation()
        simulation.setExempt(true)
        simulation.advance(29_999)
        simulation.setExempt(false)
        assertEquals(initial.copy(elapsedMs = 29_999L, cooldownRemainingMs = 1L), simulation.state)
        simulation.advance(1)
        assertEquals(SimulationPhase.SAMPLING, simulation.state.phase)
        simulation.advance(20_800)
        assertTrue(simulation.deliver())
    }

    @Test fun resetClearsPendingRecommendationClockExemptionAndCount() {
        val simulation = GuardSimulation()
        simulation.advance(50_800)
        assertEquals(SimulationPhase.PENDING, simulation.state.phase)
        simulation.reset()
        assertEquals(initial, simulation.state)
        assertFalse(simulation.deliver())

        simulation.advance(50_800)
        assertTrue(simulation.deliver())
        simulation.setExempt(true)
        assertEquals(1, simulation.state.recommendations)
        simulation.reset()
        assertEquals(initial, simulation.state)
        simulation.advance(50_800)
        assertTrue(simulation.deliver())
        assertEquals(1, simulation.state.recommendations)
    }

    @Test fun closingOneSessionIsPermanentAndLeavesAnotherSessionIndependent() {
        val first = GuardSimulation()
        val second = GuardSimulation()
        first.advance(50_800)
        assertEquals(initial, second.state)
        second.advance(50_800)
        assertEquals(SimulationPhase.PENDING, first.state.phase)
        first.close()
        val closed = first.state
        assertEquals(SimulationPhase.CLOSED, closed.phase)
        assertFalse(first.deliver())
        first.reset()
        first.setExempt(true)
        first.setExempt(false)
        first.advance(60_000)
        assertEquals(closed, first.state)
        assertFalse(first.deliver())
        first.close()
        assertEquals(closed, first.state)
        assertTrue(second.deliver())
        assertEquals(1, second.state.recommendations)
    }
}
