package io.github.m51hero.covenant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class HeartbeatMonitorWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        return try {
            inspectHeartbeat()
        } catch (error: Exception) {
            Log.e(TAG, "Heartbeat monitor failed; WorkManager will retry", error)
            Result.retry()
        }
    }

    private fun inspectHeartbeat(): Result {
        checkForStaleHeartbeat(applicationContext)
        return Result.success()
    }

    companion object {
        private const val CHANNEL_ID = "covenant_monitor"
        private const val NOTIFICATION_ID = 12
        private const val MAX_EVENTS = 40
        private const val TAG = "CovenantHeartbeatMonitor"

        @Synchronized
        fun recordHeartbeat(context: Context) {
            context.getSharedPreferences(MainActivity.STATE_PREFS, Context.MODE_PRIVATE).edit()
                .putLong(MainActivity.KEY_HEARTBEAT, System.currentTimeMillis())
                .putLong(MainActivity.KEY_STALE_NOTIFIED, -1L)
                .putBoolean(MainActivity.KEY_SERVICE_RUNNING, true)
                .apply()
        }

        @Synchronized
        fun checkForStaleHeartbeat(context: Context): Boolean {
            val prefs = context.getSharedPreferences(MainActivity.STATE_PREFS, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(MainActivity.KEY_MONITOR_ENABLED, false)) return false
            val last = prefs.getLong(MainActivity.KEY_HEARTBEAT, 0L)
            val stale = last == 0L || System.currentTimeMillis() - last > MainActivity.STALE_AFTER_MS
            if (!stale) return false

            val editor = prefs.edit().putBoolean(MainActivity.KEY_SERVICE_RUNNING, false)
            val previouslyNotifiedFor = prefs.getLong(MainActivity.KEY_STALE_NOTIFIED, -1L)
            if (previouslyNotifiedFor != last) {
                val old = prefs.getString(MainActivity.KEY_EVENTS, "") ?: ""
                val recent = (old.lines().filter(String::isNotBlank) + "stale_heartbeat_detected").takeLast(MAX_EVENTS)
                editor.putString(MainActivity.KEY_EVENTS, recent.joinToString("\n"))
                    .putLong(MainActivity.KEY_STALE_NOTIFIED, last)
            }
            editor.apply()
            if (previouslyNotifiedFor != last) {
                Log.w(TAG, "Heartbeat stale; notifying once for heartbeat timestamp $last")
                notifyStale(context)
            }
            return true
        }

        fun notifyStale(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Covenant heartbeat monitor", NotificationManager.IMPORTANCE_HIGH)
            )
            val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL_ID) else Notification.Builder(context)
            manager.notify(NOTIFICATION_ID, builder.setContentTitle("The Covenant")
                .setContentText("غياب نبضة الخدمة؛ افتح التطبيق وافحص السجل")
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setAutoCancel(true)
                .build())
        }
    }
}
