package io.github.m51hero.covenant

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/** One manual click or one bounded trial at a time. Cancellation invalidates in-flight work. */
internal class ManualFaceCapture {
    val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var pipeline: FaceCapturePipeline = UnavailableFaceCapturePipeline()
    private class Request(var skipBufferedFrame: Boolean = true)
    private val pending = AtomicReference<Request?>()
    private class Trial(
        val store: FaceIdentityStore,
        val allowed: () -> Boolean,
        val update: (CalibrationReport) -> Unit,
        val stopped: (String) -> Unit,
    ) {
        val calibration = FaceCalibration(SystemClock.elapsedRealtime())
        var skipBufferedFrame = true
    }
    @Volatile private var trial: Trial? = null
    private var active: Any? = null
    private var closed = false
    private var callback: ((Result<FloatArray>) -> Unit)? = null

    fun initialize(context: Context, ready: (Boolean) -> Unit) {
        worker.execute {
            pipeline = runCatching {
                OnnxFacePipeline.open(context.assets, FaceModelFiles(context.noBackupFilesDir))
            }.getOrDefault(UnavailableFaceCapturePipeline())
            main.post { if (!closed) ready(pipeline.isReady) }
        }
    }

    fun request(onResult: (Result<FloatArray>) -> Unit) {
        check(!closed && active == null)
        val token = Request()
        active = token
        callback = onResult
        pending.set(token)
        main.postDelayed({ finish(token, Result.failure(IllegalStateException("face_capture_timeout"))) }, token, 5000L)
    }

    fun calibrate(
        store: FaceIdentityStore, allowed: () -> Boolean,
        update: (CalibrationReport) -> Unit, stopped: (String) -> Unit,
    ) {
        check(BuildConfig.DEBUG && !closed && active == null && pipeline.isReady)
        val token = Trial(store, allowed, update, stopped)
        active = token
        trial = token
        main.postDelayed({ endTrial(token, "انتهت دقيقة الاختبار") }, token, FaceCalibration.DURATION_MS)
    }

    private fun endTrial(token: Trial, reason: String) {
        if (active !== token) return
        cancel()
        token.stopped(reason)
    }

    private fun analyzeTrial(image: ImageProxy, token: Trial) {
        val begin = SystemClock.elapsedRealtime()
        if (!token.allowed()) {
            image.close()
            main.post { endTrial(token, "توقف الاختبار بسبب الإعفاء أو تغيّر حالة الجهاز") }
            return
        }
        if (token.skipBufferedFrame || !token.calibration.sampleDue(begin)) {
            token.skipBufferedFrame = false
            image.close()
            return
        }
        val result = runCatching {
            val frame = copyFrame(image)
            try {
                if (trial !== token) return
                if (!token.allowed()) {
                    main.post { endTrial(token, "توقف الاختبار بسبب الإعفاء أو تغيّر حالة الجهاز") }
                    return
                }
                pipeline.verifyFrame(frame, token.store::verifyOwner)
            } finally { frame.rgb.fill(0) }
        }.getOrElse {
            main.post { endTrial(token, "توقف الاختبار لتعذّر تحليل الإطار") }
            return
        }
        val report = token.calibration.record(begin, SystemClock.elapsedRealtime(), result)
        main.post {
            if (active === token) {
                if (token.allowed()) token.update(report)
                else endTrial(token, "توقف الاختبار بسبب الإعفاء أو تغيّر حالة الجهاز")
            }
        }
    }

    fun analyze(image: ImageProxy) {
        trial?.let { return analyzeTrial(image, it) }
        val token = pending.get()
        // KEEP_ONLY_LATEST may already have a pre-click image queued. Wait for its successor.
        if (token == null || token.skipBufferedFrame || !pending.compareAndSet(token, null)) {
            token?.skipBufferedFrame = false
            image.close()
            return
        }
        val result = runCatching {
            val frame = copyFrame(image)
            try { pipeline.captureEmbedding(frame).getOrThrow() } finally { frame.rgb.fill(0) }
        }
        main.post { finish(token, result) }
    }

    private fun copyFrame(image: ImageProxy) = image.use {
        val plane = it.planes.single()
        require(plane.pixelStride == 4)
        val crop = it.cropRect
        FaceFrameInput.fromRgba8888(
            plane.buffer, it.width, it.height, plane.rowStride, it.imageInfo.rotationDegrees,
            crop.left, crop.top, crop.right, crop.bottom,
        )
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
        pending.set(null)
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
