package io.github.m51hero.covenant

import java.nio.ByteBuffer

internal enum class SimulationPhase { COOLDOWN, SAMPLING, PRESENT, PENDING, DELIVERED, EXEMPT, CLOSED }

internal data class SimulationState(
    val elapsedMs: Long,
    val cooldownRemainingMs: Long,
    val presenceMs: Long,
    val presenceTargetMs: Long,
    val phase: SimulationPhase,
    val recommendations: Int,
)

internal class GuardSimulation : AutoCloseable {
    private var status = BridgeGuardStatus("UTC", null, null, ProtectionSchedule(ProtectionHours(0, 0)))
    private val timing = status.schedule.timing
    private var elapsedMs = 0L
    private var nextSampleMs = timing.cooldownMs
    private var guard: ScheduledGuard? = null
    private var pending: ScheduledGuard.Recommendation? = null
    private var displayStartMs: Long? = null
    private var delivered = false
    private var recommendations = 0
    private var closed = false

    private val engine = object : GuardFaceEngine {
        override fun available() = !closed
        override fun classify(frame: FaceFrameInput) = FaceDecision.OWNER
        override fun close() { closed = true }
    }

    val state: SimulationState
        get() {
            val remaining = if (closed) 0L else timing.remainingCooldown(0L, elapsedMs)
            val start = displayStartMs
            val phase = when {
                closed -> SimulationPhase.CLOSED
                status.expiry != null -> SimulationPhase.EXEMPT
                pending != null -> SimulationPhase.PENDING
                delivered -> SimulationPhase.DELIVERED
                remaining > 0 -> SimulationPhase.COOLDOWN
                start == null || elapsedMs < start -> SimulationPhase.SAMPLING
                else -> SimulationPhase.PRESENT
            }
            val progress = start?.let { (elapsedMs - it).coerceIn(0L, timing.presenceMs) } ?: 0L
            return SimulationState(elapsedMs, remaining, progress, timing.presenceMs, phase, recommendations)
        }

    private fun current() = GuardWindow.current(
        status, wallMs = elapsedMs, elapsedMs = elapsedMs, unlockMs = 0L,
        interactive = true, locked = false, healthy = true,
    )

    fun advance(ms: Long) {
        if (closed || pending != null || ms <= 0L) return
        val end = elapsedMs + ms.coerceAtMost(60_000L)
        while (status.expiry == null && nextSampleMs <= end) {
            elapsedMs = nextSampleMs
            nextSampleMs += SAMPLE_MS
            sample()
            if (pending != null) return
        }
        elapsedMs = end
    }

    private fun sample() {
        val window = current()
        if (guard?.window != window) clearSession()
        if (window == null) return
        val session = guard ?: ScheduledGuard(window, engine, ::current) { elapsedMs }.also { guard = it }
        pending = session.analyze {
            if (displayStartMs == null) displayStartMs = elapsedMs + 4 * SAMPLE_MS
            FaceFrameInput.fromRgba8888(ByteBuffer.allocate(4), 1, 1, 4, 0)
        }
    }

    fun setExempt(enabled: Boolean) {
        if (closed || enabled == (status.expiry != null)) return
        status = status.copy(expiry = if (enabled) Long.MAX_VALUE else null)
        sample()
        nextSampleMs = if (guard == null) timing.cooldownMs else elapsedMs + SAMPLE_MS
    }

    fun deliver(): Boolean {
        val result = pending ?: return false
        pending = null
        if (guard?.consume(result) != true) return false
        delivered = true
        recommendations++
        return true
    }

    private fun clearSession() {
        guard?.stop()
        guard = null
        pending = null
        displayStartMs = null
        delivered = false
    }

    fun reset() {
        if (closed) return
        clearSession()
        status = status.copy(expiry = null)
        elapsedMs = 0L
        nextSampleMs = timing.cooldownMs
        recommendations = 0
    }

    override fun close() {
        reset()
        engine.close()
    }

    private companion object {
        const val SAMPLE_MS = 200L
    }
}
