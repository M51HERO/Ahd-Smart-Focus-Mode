package io.github.m51hero.covenant

import android.content.res.AssetManager
import android.os.Handler
import android.os.Looper
import androidx.camera.core.ImageProxy
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/** One request consumes one new frame. Main-thread cancellation also invalidates in-flight work. */
internal class ManualFaceCapture {
    val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var pipeline: FaceCapturePipeline = UnavailableFaceCapturePipeline()
    private class Request(var skipBufferedFrame: Boolean = true)
    private val pending = AtomicReference<Request?>()
    private var active: Any? = null
    private var closed = false
    private var callback: ((Result<FloatArray>) -> Unit)? = null

    fun initialize(assets: AssetManager, ready: (Boolean) -> Unit) {
        worker.execute {
            pipeline = runCatching { OnnxFacePipeline.open(assets) }.getOrDefault(UnavailableFaceCapturePipeline())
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

    fun analyze(image: ImageProxy) {
        val token = pending.get()
        // KEEP_ONLY_LATEST may already have a pre-click image queued. Wait for its successor.
        if (token == null || token.skipBufferedFrame || !pending.compareAndSet(token, null)) {
            token?.skipBufferedFrame = false
            image.close()
            return
        }
        val result = runCatching {
            val frame = image.use {
                val plane = it.planes.single()
                require(plane.pixelStride == 4)
                val crop = it.cropRect
                FaceFrameInput.fromRgba8888(
                    plane.buffer, it.width, it.height, plane.rowStride, it.imageInfo.rotationDegrees,
                    crop.left, crop.top, crop.right, crop.bottom,
                )
            }
            try { pipeline.captureEmbedding(frame).getOrThrow() } finally { frame.rgb.fill(0) }
        }
        main.post { finish(token, result) }
    }

    private fun finish(token: Any, result: Result<FloatArray>) {
        if (active !== token) return
        val deliver = callback
        cancel()
        deliver?.invoke(result)
    }

    fun cancel() {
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
