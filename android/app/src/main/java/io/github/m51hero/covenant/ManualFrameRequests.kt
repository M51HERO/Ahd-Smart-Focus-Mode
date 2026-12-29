package io.github.m51hero.covenant

/** A single manual capture across the UI and analyzer threads. */
internal class ManualFrameRequests {
    class Request

    private enum class Phase { BUFFERED, READY, CLAIMED }

    private var current: Request? = null
    private var phase = Phase.BUFFERED

    @Synchronized
    fun start(): Request {
        check(current == null)
        phase = Phase.BUFFERED
        return Request().also { current = it }
    }

    @Synchronized
    fun claimNextFrame(): Request? {
        val request = current ?: return null
        return when (phase) {
            // CameraX may already have a frame waiting when the user taps capture.
            Phase.BUFFERED -> {
                phase = Phase.READY
                null
            }
            Phase.READY -> {
                phase = Phase.CLAIMED
                request
            }
            Phase.CLAIMED -> null
        }
    }

    @Synchronized
    fun isCurrent(request: Request): Boolean = current === request && phase == Phase.CLAIMED

    @Synchronized
    fun cancel() {
        current = null
    }
}
