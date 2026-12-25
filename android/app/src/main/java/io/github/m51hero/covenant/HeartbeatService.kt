package io.github.m51hero.covenant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class HeartbeatService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var timezoneReceiverRegistered = false
    private var foregroundStarted = false
    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val phoneBridge by lazy { PhoneBridgeRuntime.get(this) }
    private val timezoneReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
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
        if (!foregroundStarted) {
            try {
                val notification = buildNotification("خدمة العهد تعمل؛ النبضة تتجدد كل 30 ثانية")
                val foregroundServiceType = when {
                    Build.VERSION.SDK_INT >= 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    Build.VERSION.SDK_INT >= 29 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE
                    else -> 0
                }
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, foregroundServiceType)
                foregroundStarted = true
            } catch (error: Exception) {
                getSharedPreferences(MainActivity.STATE_PREFS, MODE_PRIVATE)
                    .edit().putBoolean(MainActivity.KEY_SERVICE_RUNNING, false).apply()
                record(String.format("service_foreground_failed:%s", error.javaClass.simpleName))
                Log.e(TAG, "foreground promotion failed", error)
                stopSelf(startId)
                return START_NOT_STICKY
            }

            registerTimezoneReceiver()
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
        notifyLifecycle("أزيلت مهمة التطبيق؛ افحص حالة الخدمة وسجل العهد", ongoing = false)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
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
        notifyLifecycle("توقفت الخدمة؛ سيكشف WorkManager النبضة المفقودة بأفضل جهد", ongoing = false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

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
        return builder.setContentTitle("The Covenant")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setOngoing(ongoing)
            .build()
    }

    companion object {
        private const val TAG = "CovenantHeartbeat"
        private const val CHANNEL_ID = "covenant_service"
        private const val NOTIFICATION_ID = 10
        private const val LIFECYCLE_NOTIFICATION_ID = 11
        private const val HEARTBEAT_MS = 30_000L
        private const val POLL_INTERVAL_MS = 60_000L
        private const val MAX_POLL_INTERVAL_MS = 5 * POLL_INTERVAL_MS
        private const val MAX_EVENTS = 40
    }
}
