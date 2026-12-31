package io.github.m51hero.covenant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class HeartbeatService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var timezoneReceiverRegistered = false
    private var foregroundStarted = false
    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val phoneBridge by lazy { PhoneBridgeRuntime.get(this) }
    private var camera: ScheduledCamera? = null
    private var intentionalStop = false
    private val language: CovenantLanguage get() = if (
        getSharedPreferences(MainActivity.DISPLAY_PREFS, MODE_PRIVATE).getString("language", null) == CovenantLanguage.ENGLISH.name
    ) CovenantLanguage.ENGLISH else CovenantLanguage.ARABIC
    private val timezoneReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            camera?.reset()
            if (intent?.action == Intent.ACTION_TIMEZONE_CHANGED) {
                record("timezone_changed")
                bridgeScope.launch { phoneBridge.clockChanged(systemZoneChanged = true) }
            } else if (intent?.action == Intent.ACTION_TIME_CHANGED) {
                record("wall_clock_changed")
                bridgeScope.launch { phoneBridge.clockChanged(systemZoneChanged = false) }
            }
        }
    }
    private val tick = object : Runnable {
        override fun run() { writeHeartbeat(); handler.postDelayed(this, HEARTBEAT_MS) }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            intentionalStop = true
            bridgeScope.cancel()
            handler.removeCallbacksAndMessages(null)
            camera?.close()
            getSharedPreferences(MainActivity.STATE_PREFS, MODE_PRIVATE).edit()
                .putBoolean(MainActivity.KEY_MONITOR_ENABLED, false).apply()
            record("service_stop_requested")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (!foregroundStarted) {
            val withCamera = BuildConfig.DEBUG && intent?.action == ACTION_CAMERA
            mutableCameraState.value = if (withCamera) CameraGuardState.PREPARING else CameraGuardState.OFF
            try {
                val notification = buildNotification(mutableCameraState.value.message(language))
                val foregroundServiceType = when {
                    withCamera && Build.VERSION.SDK_INT >= 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                    withCamera && Build.VERSION.SDK_INT >= 30 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                    Build.VERSION.SDK_INT >= 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    Build.VERSION.SDK_INT >= 29 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE
                    else -> 0
                }
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, foregroundServiceType)
                foregroundStarted = true
                running = true
            } catch (error: Exception) {
                if (withCamera) mutableCameraState.value = CameraGuardState.FAILED
                getSharedPreferences(MainActivity.STATE_PREFS, MODE_PRIVATE)
                    .edit().putBoolean(MainActivity.KEY_SERVICE_RUNNING, false)
                    .putBoolean(MainActivity.KEY_MONITOR_ENABLED, false).apply()
                record(String.format("service_foreground_failed:%s", error.javaClass.simpleName))
                Log.e(TAG, "foreground promotion failed", error)
                stopSelf(startId)
                return START_NOT_STICKY
            }

            registerTimezoneReceiver()
            if (withCamera) startCameraGuard()
            startBridgePolling()
            record("service_created")
            handler.post(tick)
        }
        getSharedPreferences(MainActivity.STATE_PREFS, MODE_PRIVATE).edit().putBoolean(MainActivity.KEY_SERVICE_RUNNING, true).apply()
        record("service_started")
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        record("service_onTaskRemoved")
        notifyLifecycle(language.text("أزيلت مهمة التطبيق؛ افحص حالة الخدمة وسجل العهد", "Task removed. Check service status and the event log."), ongoing = false)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        running = false
        camera?.close()
        camera = null
        if (mutableCameraState.value.enabled) mutableCameraState.value = CameraGuardState.OFF
        bridgeScope.cancel()
        handler.removeCallbacksAndMessages(null)
        if (timezoneReceiverRegistered) {
            unregisterReceiver(timezoneReceiver)
            timezoneReceiverRegistered = false
        }
        getSharedPreferences(MainActivity.STATE_PREFS, MODE_PRIVATE).edit().putBoolean(MainActivity.KEY_SERVICE_RUNNING, false).apply()
        record("service_onDestroy")
        stopForeground(STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        if (mutableCameraState.value == CameraGuardState.FAILED) {
            notifyLifecycle(CameraGuardState.FAILED.message(language), ongoing = false)
        } else if (!intentionalStop && getSharedPreferences(MainActivity.STATE_PREFS, MODE_PRIVATE)
                .getBoolean(MainActivity.KEY_MONITOR_ENABLED, false)) {
            notifyLifecycle(language.text("توقفت الخدمة؛ افتح العهد لمراجعة السجل", "Service stopped. Open The Covenant to check the log."), ongoing = false)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startCameraGuard() {
        val guard = ScheduledCamera(applicationContext, phoneBridge,
            openEngine = { FaceBackend.current.openGuard(applicationContext) }, stateChanged = ::cameraChanged) {
            notifyLifecycle(language.text("اكتملت مدة الحضور التجريبية. لم يُقفل الهاتف.",
                "Test presence interval reached. The phone was not locked."), ongoing = false)
        }
        camera = guard
        bridgeScope.launch {
            phoneBridge.refresh()
            guard.start()
            launch { phoneBridge.status.collect { guard.update() } }
            while (isActive) {
                delay(1000L)
                guard.update()
                if (phoneBridge.status.value.guard.needsScheduleRefresh(System.currentTimeMillis())) {
                    phoneBridge.refresh()
                }
            }
        }
    }

    private fun cameraChanged(state: CameraGuardState) {
        mutableCameraState.value = state
        if (state == CameraGuardState.FAILED) {
            getSharedPreferences(MainActivity.STATE_PREFS, MODE_PRIVATE).edit()
                .putBoolean(MainActivity.KEY_MONITOR_ENABLED, false).apply()
            record("scheduled_camera_failed")
            stopSelf()
        } else {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(state.message(language)))
        }
    }

    private fun writeHeartbeat() {
        HeartbeatMonitorWorker.recordHeartbeat(this)
        Log.i(TAG, "heartbeat")
    }

    private fun startBridgePolling() {
        // Keep clock maintenance responsive even if a network request is in backoff.
        bridgeScope.launch {
            while (isActive) {
                phoneBridge.refresh()
                delay(POLL_INTERVAL_MS)
            }
        }
        bridgeScope.launch {
            var waitMs = POLL_INTERVAL_MS
            while (isActive) {
                when (phoneBridge.poll()) {
                    BridgeSyncCode.CONNECTION_FAILED, BridgeSyncCode.PEER_REJECTED, BridgeSyncCode.ACK_PENDING ->
                        waitMs = (waitMs * 2).coerceAtMost(MAX_POLL_INTERVAL_MS)
                    else -> waitMs = POLL_INTERVAL_MS
                }
                delay(waitMs)
            }
        }
    }

    private fun registerTimezoneReceiver() {
        if (timezoneReceiverRegistered) return
        val filter = IntentFilter(Intent.ACTION_TIMEZONE_CHANGED).apply { addAction(Intent.ACTION_TIME_CHANGED) }
        if (mutableCameraState.value.enabled) {
            filter.addAction(Intent.ACTION_SCREEN_OFF)
            filter.addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(timezoneReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(timezoneReceiver, filter)
        timezoneReceiverRegistered = true
    }

    private fun record(event: String) {
        val prefs = getSharedPreferences(MainActivity.STATE_PREFS, MODE_PRIVATE)
        val old = prefs.getString(MainActivity.KEY_EVENTS, "") ?: ""
        val recent = (old.lines().filter(String::isNotBlank) + event).takeLast(MAX_EVENTS)
        prefs.edit().putString(MainActivity.KEY_EVENTS, recent.joinToString("\n")).apply()
        Log.i(TAG, event)
    }

    private fun notifyLifecycle(message: String, ongoing: Boolean) {
        getSystemService(NotificationManager::class.java).notify(LIFECYCLE_NOTIFICATION_ID, buildNotification(message, ongoing))
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Covenant guardian service", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildNotification(text: String, ongoing: Boolean = true): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        if (Build.VERSION.SDK_INT >= 31 && ongoing) {
            // Foreground-service notifications should not wait for Android's default visibility deferral.
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        if (ongoing) {
            val stop = PendingIntent.getService(this, 0, Intent(this, HeartbeatService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            if (mutableCameraState.value.enabled) builder.setDeleteIntent(stop)
            builder.addAction(Notification.Action.Builder(null, language.text("إيقاف الحراسة", "Stop guard"), stop).build())
                .setOnlyAlertOnce(true)
        }
        return builder.setContentTitle(language.text("العهد", "The Covenant"))
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setOngoing(ongoing)
            .build()
    }

    companion object {
        private const val TAG = "CovenantHeartbeat"
        internal var running = false
            private set
        internal const val CHANNEL_ID = "covenant_service"
        internal const val ACTION_CAMERA = "io.github.m51hero.covenant.START_SCHEDULED_TEST"
        private const val ACTION_STOP = "io.github.m51hero.covenant.STOP_GUARD"
        private val mutableCameraState = MutableStateFlow(CameraGuardState.OFF)
        internal val cameraState = mutableCameraState.asStateFlow()
        private const val NOTIFICATION_ID = 10
        private const val LIFECYCLE_NOTIFICATION_ID = 11
        private const val HEARTBEAT_MS = 30_000L
        private const val POLL_INTERVAL_MS = 60_000L
        private const val MAX_POLL_INTERVAL_MS = 5 * POLL_INTERVAL_MS
        private const val MAX_EVENTS = 40
    }
}
