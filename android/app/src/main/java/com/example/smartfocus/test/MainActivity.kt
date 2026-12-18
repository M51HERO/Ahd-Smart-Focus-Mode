package com.example.smartfocus.test

import android.Manifest
import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {
    private lateinit var status: TextView
    private val prefs by lazy { getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE) }
    private val adminComponent by lazy { ComponentName(this, M0DeviceAdminReceiver::class.java) }
    private val handler = Handler(Looper.getMainLooper())
    private var cooldownUntil = 0L
    private var timezoneReceiverRegistered = false
    private val timezoneReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_TIMEZONE_CHANGED) {
                record("timezone_changed")
                refresh()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        record("app_open")
        scheduleMonitor()
        refresh()
    }

    override fun onResume() {
        super.onResume()
        registerTimezoneReceiver()
        detectStaleHeartbeat()
        refresh()
    }

    override fun onPause() {
        if (timezoneReceiverRegistered) {
            unregisterReceiver(timezoneReceiver)
            timezoneReceiverRegistered = false
        }
        super.onPause()
    }

    private fun registerTimezoneReceiver() {
        if (timezoneReceiverRegistered) return
        val filter = IntentFilter(Intent.ACTION_TIMEZONE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(timezoneReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(timezoneReceiver, filter)
        timezoneReceiverRegistered = true
    }

    private fun buildUi() {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(28, 28, 28, 28) }
        column.addView(TextView(this).apply { text = "Smart Focus — فحص M0"; textSize = 22f }, params())
        column.addView(TextView(this).apply {
            text = "تطبيق اختبار فقط. لا يلتقط الكاميرا ولا يحفظ صوراً. الإيقاف القسري لا يُكتشف حتى فتح التطبيق مجدداً."
            setPadding(0, 12, 0, 12)
        }, params())
        column.addView(button("تفعيل Device Admin") {
            startActivity(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent)
                putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "صلاحية اختبار لقفل الجهاز عبر lockNow فقط.")
            })
        }, params())
        column.addView(button("قفل الجهاز الآن") { lockNow() }, params())
        column.addView(button("بدء خدمة النبضة (يطلب الأذونات)") { requestPermissionsThenStart() }, params())
        column.addView(button("إيقاف خدمة النبضة") { stopHeartbeat() }, params())
        column.addView(button("محاكاة فتح الجهاز: بدء تهدئة 30 ثانية") { startCooldown() }, params())
        column.addView(button("تحديث الحالة") { refresh() }, params())
        status = TextView(this).apply { setPadding(0, 18, 0, 0); typeface = android.graphics.Typeface.MONOSPACE }
        column.addView(status, params())
        setContentView(ScrollView(this).apply { addView(column) })
    }

    private fun button(label: String, click: () -> Unit) = Button(this).apply { text = label; setOnClickListener { click() } }

    private fun lockNow() {
        val dpm = getSystemService(DevicePolicyManager::class.java)
        if (!dpm.isAdminActive(adminComponent)) {
            record("lock_denied_admin_inactive")
            refresh()
            return
        }
        try {
            dpm.lockNow()
            record("lock_now_requested")
        } catch (error: SecurityException) {
            Log.e(TAG, "lockNow failed", error)
            record(String.format("lock_failed:%s", error.javaClass.simpleName))
        }
        refresh()
    }

    private fun requestPermissionsThenStart() {
        val missing = buildList {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isEmpty()) startHeartbeat() else requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code != REQUEST_PERMISSIONS) return
        if (results.size == permissions.size && results.all { it == PackageManager.PERMISSION_GRANTED }) startHeartbeat()
        else record("permissions_denied")
        refresh()
    }

    private fun startHeartbeat() {
        try {
            prefs.edit().putBoolean(KEY_MONITOR_ENABLED, true).apply()
            val intent = Intent(this, HeartbeatService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ContextCompat.startForegroundService(this, intent) else startService(intent)
            record("service_start_requested")
        } catch (error: Exception) {
            Log.e(TAG, "Starting heartbeat service failed", error)
            record(String.format("service_start_failed:%s", error.javaClass.simpleName))
        }
        scheduleMonitor()
        refresh()
    }

    private fun stopHeartbeat() {
        stopService(Intent(this, HeartbeatService::class.java))
        record("service_stop_requested")
        refresh()
    }

    private fun startCooldown() {
        cooldownUntil = System.currentTimeMillis() + COOLDOWN_MS
        record("cooldown_started_30s")
        refresh()
        handler.postDelayed({
            if (cooldownUntil != 0L && System.currentTimeMillis() >= cooldownUntil) {
                cooldownUntil = 0L
                record("cooldown_finished")
                refresh()
            }
        }, COOLDOWN_MS)
    }

    private fun scheduleMonitor() {
        val request = PeriodicWorkRequestBuilder<HeartbeatMonitorWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(MONITOR_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    private fun detectStaleHeartbeat() {
        try {
            HeartbeatMonitorWorker.checkForStaleHeartbeat(this)
        } catch (error: Exception) {
            Log.e(TAG, "Checking heartbeat on app resume failed", error)
        }
    }

    private fun refresh() {
        if (!::status.isInitialized) return
        val dpm = getSystemService(DevicePolicyManager::class.java)
        val last = prefs.getLong(KEY_HEARTBEAT, 0L)
        val heartbeatText = if (last == 0L) "لا توجد نبضة" else DateFormat.getDateTimeInstance().format(Date(last))
        val cooldown = ((cooldownUntil - System.currentTimeMillis()).coerceAtLeast(0L) / 1000).toInt()
        val cooldownText = if (cooldown > 0) String.format("%ds", cooldown) else "منتهية"
        status.text = buildString {
            appendLine(String.format("Device Admin: %s", dpm.isAdminActive(adminComponent)))
            appendLine(String.format("الخدمة مسجلة كعاملة: %s", prefs.getBoolean(KEY_SERVICE_RUNNING, false)))
            appendLine(String.format("آخر نبضة: %s", heartbeatText))
            appendLine(String.format("التهدئة التجريبية: %s", cooldownText))
            appendLine("WorkManager: دوري 15 دقيقة على الأقل؛ قد يؤخره النظام")
            appendLine("force-stop: لا يُكتشف إلا عند فتح التطبيق")
            appendLine("\nالأحداث الأخيرة:")
            append(prefs.getString(KEY_EVENTS, "")?.ifBlank { "(لا أحداث)" } ?: "(لا أحداث)")
        }
    }

    private fun record(event: String) {
        val line = String.format("%s %s", DateFormat.getDateTimeInstance().format(Date()), event)
        val old = prefs.getString(KEY_EVENTS, "") ?: ""
        val recent = (old.lines().filter(String::isNotBlank) + line).takeLast(MAX_EVENTS)
        prefs.edit().putString(KEY_EVENTS, recent.joinToString("\n")).apply()
        Log.i(TAG, event)
    }

    private fun params() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    companion object {
        const val STATE_PREFS = "m0_state"
        const val KEY_HEARTBEAT = "heartbeat_at"
        const val KEY_SERVICE_RUNNING = "service_running"
        const val KEY_EVENTS = "events"
        const val KEY_STALE_NOTIFIED = "stale_notified_heartbeat"
        const val KEY_MONITOR_ENABLED = "heartbeat_monitor_enabled"
        const val STALE_AFTER_MS = 2 * 60 * 1000L
        const val MONITOR_WORK = "m0_heartbeat_monitor"
        private const val REQUEST_PERMISSIONS = 1001
        private const val COOLDOWN_MS = 30_000L
        private const val MAX_EVENTS = 40
        private const val TAG = "M0Probe"
    }
}
