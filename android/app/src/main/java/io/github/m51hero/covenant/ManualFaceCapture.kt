package io.github.m51hero.covenant

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import java.util.concurrent.Executors

internal enum class TrialStop { INELIGIBLE, ENDED, ANALYSIS_FAILED }

/** One manual click or one bounded trial at a time. Cancellation invalidates in-flight work. */
internal class ManualFaceCapture {
    val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var pipeline: FaceCapturePipeline = UnavailableFaceCapturePipeline()
    private val requests = ManualFrameRequests()
    private class Trial(
        val store: FaceIdentityStore,
        timing: GuardianTiming,
        val allowed: () -> Boolean,
        val update: (CalibrationReport) -> Unit,
        val stopped: (TrialStop) -> Unit,
    ) {
        val calibration = FaceCalibration(SystemClock.elapsedRealtime(), timing)
        var skipBufferedFrame = true
    }
    @Volatile private var trial: Trial? = null
    private var active: Any? = null
    private var closed = false
    private var callback: ((Result<FloatArray>) -> Unit)? = null

    fun initialize(context: Context, ready: (Boolean) -> Unit) {
        worker.execute {
            pipeline = runCatching {
                FaceBackend.current.open(context)
            }.getOrDefault(UnavailableFaceCapturePipeline())
            main.post { if (!closed) ready(pipeline.isReady) }
        }
    }

    fun request(onResult: (Result<FloatArray>) -> Unit) {
        check(!closed && active == null)
        val token = requests.start()
        active = token
        callback = onResult
        main.postDelayed({ finish(token, Result.failure(IllegalStateException("face_capture_timeout"))) }, token, 5000L)
    }

    fun calibrate(
        store: FaceIdentityStore, timing: GuardianTiming, allowed: () -> Boolean,
        update: (CalibrationReport) -> Unit, stopped: (TrialStop) -> Unit,
    ) {
        check(BuildConfig.DEBUG && !closed && active == null && pipeline.isReady)
        val token = Trial(store, timing, allowed, update, stopped)
        active = token
        trial = token
        main.postDelayed({ endTrial(token, TrialStop.ENDED) }, token, FaceCalibration.DURATION_MS)
    }

    private fun endTrial(token: Trial, reason: TrialStop) {
        if (active !== token) return
        cancel()
        token.stopped(reason)
    }

    private fun analyzeTrial(image: ImageProxy, token: Trial) {
        val begin = SystemClock.elapsedRealtime()
        if (!token.allowed()) {
            image.close()
            main.post { endTrial(token, TrialStop.INELIGIBLE) }
            return
        }
        if (token.skipBufferedFrame) {
            token.skipBufferedFrame = false
            image.close()
            return
        }
        val sample = token.calibration.beginSample(begin) ?: return image.close()
        val result = runCatching {
            val frame = copyFrame(image)
            try {
                if (trial !== token) return
                if (!token.allowed()) {
                    main.post { endTrial(token, TrialStop.INELIGIBLE) }
                    return
                }
                pipeline.verifyFrame(frame, token.store::verifyOwner)
            } finally { frame.rgb.fill(0) }
        }.getOrElse {
            main.post { endTrial(token, TrialStop.ANALYSIS_FAILED) }
            return
        }
        if (trial !== token) return
        val end = SystemClock.elapsedRealtime()
        val eligibleAtCompletion = token.allowed()
        val report = token.calibration.record(sample, end, result, eligibleAtCompletion)
        main.post {
            if (active === token) {
                // A slow frame is discarded. The trial timer still ends the session at one minute.
                if (!eligibleAtCompletion || !token.allowed()) endTrial(token, TrialStop.INELIGIBLE)
                else if (report != null) token.update(report)
            }
        }
    }

    fun analyze(image: ImageProxy) {
        trial?.let { return analyzeTrial(image, it) }
        val token = requests.claimNextFrame()
        if (token == null) {
            image.close()
            return
        }
        val result = runCatching {
            val frame = copyFrame(image)
            try {
                if (!requests.isCurrent(token)) return
                pipeline.captureEmbedding(frame).getOrThrow()
            } finally { frame.rgb.fill(0) }
        }
        main.post { finish(token, result) }
    }

    private fun finish(token: Any, result: Result<FloatArray>) {
        if (active !== token) {
            result.getOrNull()?.fill(0f)
            return
        }
        val deliver = callback
        cancel()
        try { deliver?.invoke(result) } finally { result.getOrNull()?.fill(0f) }
    }

    fun cancel() {
        trial = null
        requests.cancel()
        active?.let { main.removeCallbacksAndMessages(it) }
        active = null
        callback = null
    }

    fun close() {
        closed = true
        cancel()
        worker.execute { pipeline.close() }
        worker.shutdown()
    }
}

internal fun copyFrame(image: ImageProxy) = image.use(::readFrame)

/** The caller owns the ImageProxy and must close it even when sampling is skipped. */
internal fun readFrame(image: ImageProxy): FaceFrameInput {
    val plane = image.planes.single()
    require(plane.pixelStride == 4)
    val crop = image.cropRect
    return FaceFrameInput.fromRgba8888(
        plane.buffer, image.width, image.height, plane.rowStride, image.imageInfo.rotationDegrees,
        crop.left, crop.top, crop.right, crop.bottom,
    )
}
