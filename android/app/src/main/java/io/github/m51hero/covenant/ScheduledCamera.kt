package io.github.m51hero.covenant

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import java.util.concurrent.Executors

internal class ScheduledCamera(
    private val context: Context,
    private val bridge: PhoneBridgeRuntime,
    private val stateChanged: (CameraGuardState) -> Unit,
    private val recommended: () -> Unit,
) : LifecycleOwner, AutoCloseable {
    override val lifecycle = LifecycleRegistry(this)
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val identity = FaceIdentityStore(context, OnnxFacePipeline.CONTRACT)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var pipeline: FaceCapturePipeline = UnavailableFaceCapturePipeline()
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var closed = false
    @Volatile private var active: ScheduledPresence? = null
    @Volatile private var lastFrameMs = 0L
    @Volatile private var resumeMs = SystemClock.elapsedRealtime()

    fun start() {
        if (closed) return
        check(BuildConfig.DEBUG)
        lifecycle.currentState = Lifecycle.State.CREATED
        stateChanged(CameraGuardState.PREPARING)
        worker.execute {
            val ready = runCatching {
                pipeline = OnnxFacePipeline.open(context.assets, FaceModelFiles(context.noBackupFilesDir))
                pipeline.isReady && identity.hasOwnerTemplate()
            }.getOrDefault(false)
            main.post {
                if (closed) return@post
                if (!ready) return@post fail()
                try {
                    val future = ProcessCameraProvider.getInstance(context)
                    future.addListener({
                        if (closed) return@addListener
                        try {
                            provider = future.get()
                            check(requireNotNull(provider).hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA))
                            stateChanged(CameraGuardState.PAUSED)
                            update()
                        } catch (_: Exception) { fail() }
                    }, ContextCompat.getMainExecutor(context))
                } catch (_: Exception) { fail() }
            }
        }
        main.postDelayed({ if (!closed && provider == null) fail() }, 30_000L)
    }

    fun reset() {
        if (closed) return
        resumeMs = SystemClock.elapsedRealtime()
        if (active != null) {
            unbind()
            stateChanged(CameraGuardState.PAUSED)
        }
    }

    private fun currentWindow(): GuardWindow? {
        val status = bridge.status.value
        return GuardWindow.current(status.guard, System.currentTimeMillis(), SystemClock.elapsedRealtime(),
            maxOf(resumeMs, bridge.lastUnlockMs ?: 0L), power.isInteractive, keyguard.isDeviceLocked,
            status.code != BridgeSyncCode.STORAGE_FAILED && identity.hasOwnerTemplate() &&
                context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }

    fun update() {
        if (closed) return
        val camera = provider ?: return
        try {
            if (!notifications.areNotificationsEnabled() || !identity.hasOwnerTemplate() ||
                notifications.getNotificationChannel(HeartbeatService.CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE ||
                context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return fail()
            val window = currentWindow()
            if (window == active?.window) {
                if (window != null && SystemClock.elapsedRealtime() - lastFrameMs > 10_000L) fail()
                return
            }
            unbind()
            if (window == null) return stateChanged(CameraGuardState.PAUSED)
            val session = ScheduledPresence(window)
            val useCase = ImageAnalysis.Builder()
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis = useCase
            active = session
            lastFrameMs = SystemClock.elapsedRealtime()
            useCase.setAnalyzer(worker) { image -> analyze(image, session) }
            camera.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, useCase)
            lifecycle.currentState = Lifecycle.State.STARTED
            stateChanged(CameraGuardState.ANALYZING)
        } catch (_: Exception) { fail() }
    }

    private fun analyze(image: ImageProxy, session: ScheduledPresence) {
        if (active !== session) return image.close()
        val now = SystemClock.elapsedRealtime()
        lastFrameMs = now
        val sample = try { session.begin(now, currentWindow()) } catch (_: Exception) {
            image.close()
            main.post { if (active === session) fail() }
            return
        } ?: return image.close()
        try {
            val frame = copyFrame(image)
            val result = try {
                if (active !== session || currentWindow() != session.window) {
                    session.finish(sample, null, FaceDecision.UNVERIFIABLE, SystemClock.elapsedRealtime())
                    return
                }
                pipeline.verifyFrame(frame, identity::verifyOwner)
            } finally { frame.rgb.fill(0) }
            if (active !== session) return
            if (session.finish(sample, currentWindow(), result.decision, SystemClock.elapsedRealtime())) {
                main.post {
                    if (active === session && currentWindow() == session.window &&
                        SystemClock.elapsedRealtime() - sample.elapsedMs < GuardianPresence.WINDOW_MS) recommended()
                }
            }
        } catch (_: Exception) { main.post { if (active === session) fail() } }
    }

    private fun unbind() {
        active = null
        analysis?.let { useCase ->
            analysis = null
            useCase.clearAnalyzer()
            lifecycle.currentState = Lifecycle.State.CREATED
            provider?.unbind(useCase)
        }
    }

    private fun fail() {
        if (closed) return
        close()
        stateChanged(CameraGuardState.FAILED)
    }

    override fun close() {
        if (closed) return
        closed = true
        main.removeCallbacksAndMessages(null)
        unbind()
        if (lifecycle.currentState != Lifecycle.State.INITIALIZED) lifecycle.currentState = Lifecycle.State.DESTROYED
        worker.execute { pipeline.close() }
        worker.shutdown()
    }
}
