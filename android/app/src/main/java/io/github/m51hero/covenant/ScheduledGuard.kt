package io.github.m51hero.covenant

/** A worker-owned classifier. The guard never sees identities, embeddings or scores. */
internal interface GuardFaceEngine : AutoCloseable {
    fun available(): Boolean
    fun classify(frame: FaceFrameInput): FaceDecision
}

/** A single uninterrupted schedule window. Only a recommendation can leave this class. */
internal class ScheduledGuard(
    val window: GuardWindow,
    private val engine: GuardFaceEngine,
    private val current: () -> GuardWindow?,
    private val elapsed: () -> Long,
) {
    class Recommendation internal constructor(internal val started: Long, internal val completed: Long)

    private val presence = ScheduledPresence(window)
    private var pending: Recommendation? = null
    private var stopped = false
    private var lastElapsed = 0L

    private fun now(): Long {
        val time = elapsed()
        if (time < lastElapsed) stop()
        lastElapsed = time
        return time
    }

    @Synchronized fun stop() {
        stopped = true
        reset()
    }

    private fun reset() {
        pending = null
        presence.invalidate()
    }

    private fun eligible() = !stopped && engine.available() && current() == window

    /** One analysis worker. Never hold the state lock during a frame copy or inference. */
    fun analyze(copy: () -> FaceFrameInput): Recommendation? {
        try {
            val sample = synchronized(this) {
                val start = now()
                if (!eligible()) {
                    reset()
                    return null
                }
                presence.begin(start, window) ?: return null
            }
            val frame = copy()
            val decision = try {
                synchronized(this) {
                    if (now() - sample.elapsedMs >= GuardianPresence.WINDOW_MS || !eligible()) {
                        reset()
                        return null
                    }
                }
                engine.classify(frame)
            } finally { frame.rgb.fill(0) }
            synchronized(this) {
                val allowed = eligible()
                val end = now()
                if (stopped || !allowed || end < sample.elapsedMs || end - sample.elapsedMs >= GuardianPresence.WINDOW_MS) {
                    reset()
                    return null
                }
                if (!presence.finish(sample, window, decision, end)) return null
                return Recommendation(sample.elapsedMs, end).also { pending = it }
            }
        } catch (error: Exception) {
            stop()
            throw error
        }
    }

    /** Called on the notification thread. A cancelled, stale or already delivered result cannot be reused. */
    @Synchronized fun consume(recommendation: Recommendation): Boolean {
        if (pending !== recommendation) return false
        pending = null
        val allowed = eligible()
        val now = now()
        if (stopped || !allowed || now < recommendation.completed || now - recommendation.started >= GuardianPresence.WINDOW_MS) {
            reset()
            return false
        }
        return true
    }
}
