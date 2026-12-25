package io.github.m51hero.covenant

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE) }
    private val admin by lazy { ComponentName(this, CovenantDeviceAdminReceiver::class.java) }
    private val facePipeline: FaceCapturePipeline = UnavailableFaceCapturePipeline()
    private val faceStore by lazy { FaceIdentityStore(this, facePipeline.modelContractId) }
    private val phoneBridge by lazy { PhoneBridgeRuntime.get(this) }
    private var state by mutableStateOf(GuardianState(false, false, false, false, "لم تصل نبضة بعد", emptyList()))
    private var cameraPreviewActive by mutableStateOf(false)
    private var faceStatus by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        faceStatus = if (faceStore.hasOwnerTemplate()) {
            "قالب المالك مشفّر ومحفوظ؛ نموذج الوجه غير مثبت للتحقق بالكاميرا"
        } else {
            "لم تُسجّل هوية المالك؛ نموذج الوجه غير مثبت"
        }
        refresh()
        scheduleMonitor()
        setContent { CovenantTheme { CovenantScreen(state, faceStatus, facePipeline.isReady, ::enableAdmin, ::lockNow, ::startGuardian, ::stopGuardian, ::startCameraPreview, ::stopCameraPreview, ::onCameraError, ::verifyOwnerFace, ::enrollOwnerFace, ::refresh, phoneBridge) } }
    }

    override fun onResume() {
        super.onResume()
        HeartbeatMonitorWorker.checkForStaleHeartbeat(this)
        refresh()
    }

    private fun enableAdmin() {
        startActivity(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
            putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.device_admin_description))
        })
    }

    private fun lockNow() {
        val manager = getSystemService(DevicePolicyManager::class.java)
        if (!manager.isAdminActive(admin)) { record("lock_denied_admin_inactive"); refresh(); return }
        try { manager.lockNow(); record("lock_now_requested") } catch (error: SecurityException) {
            Log.e(TAG, "lockNow failed", error)
            record("lock_failed:" + error.javaClass.simpleName)
        }
        refresh()
    }

    private fun startGuardian() {
        val missing = if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            arrayOf(Manifest.permission.POST_NOTIFICATIONS)
        } else emptyArray()
        if (missing.isNotEmpty()) { requestPermissions(missing, REQUEST_PERMISSIONS); return }
        try {
            ContextCompat.startForegroundService(this, Intent(this, HeartbeatService::class.java))
            prefs.edit().putBoolean(KEY_MONITOR_ENABLED, true).apply()
            record("service_start_requested")
        } catch (error: IllegalStateException) {
            Log.e(TAG, "Foreground service start was rejected", error)
            record("service_start_failed:" + error.javaClass.simpleName)
        } catch (error: SecurityException) {
            Log.e(TAG, "Foreground service permission was rejected", error)
            record("service_start_failed:" + error.javaClass.simpleName)
        }
        refresh()
    }

    private fun startCameraPreview() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA_PERMISSION)
            return
        }
        cameraPreviewActive = true
        record("camera_preview_requested")
        refresh()
    }

    private fun stopCameraPreview() {
        cameraPreviewActive = false
        record("camera_preview_stopped")
        refresh()
    }

    private fun onCameraError(error: String) {
        cameraPreviewActive = false
        record("camera_preview_failed:$error")
        refresh()
    }

    private fun verifyOwnerFace() {
        val verification = facePipeline.captureEmbedding().fold(
            onSuccess = faceStore::verifyOwner,
            onFailure = { FaceVerification(FaceDecision.UNVERIFIABLE, reason = it.message ?: "face_capture_failed") },
        )
        faceStatus = faceStatusText(verification)
        record("face_verification:${verification.decision}:${verification.reason}")
        refresh()
    }

    private fun enrollOwnerFace() {
        val result = facePipeline.captureEmbedding().fold(
            onSuccess = faceStore::enrollOwner,
            onFailure = { Result.failure(it) },
        )
        if (result.isSuccess) {
            faceStatus = "تم حفظ قالب المالك مشفّرًا"
            record("face_owner_enrolled")
        } else {
            val reason = result.exceptionOrNull()?.message ?: "face_capture_failed"
            faceStatus = "تعذّر تسجيل المالك: $reason"
            record("face_enrollment_unavailable:$reason")
        }
        refresh()
    }

    private fun faceStatusText(verification: FaceVerification): String = when (verification.decision) {
        FaceDecision.OWNER -> "النتيجة: المالك (درجة ${"%.3f".format(verification.score ?: 0f)})"
        FaceDecision.NOT_OWNER -> "النتيجة: ليس المالك (درجة ${"%.3f".format(verification.score ?: 0f)})"
        FaceDecision.UNVERIFIABLE -> "النتيجة: غير قابلة للتحقق (${verification.reason})"
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == REQUEST_CAMERA_PERMISSION) {
            if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                cameraPreviewActive = true
                record("camera_permission_granted")
            } else {
                record("camera_permission_denied_or_cancelled")
            }
            refresh()
            return
        }
        if (code != REQUEST_PERMISSIONS) return
        if (results.isEmpty() || permissions.size != results.size || results.any { it != PackageManager.PERMISSION_GRANTED }) {
            record("notification_permission_denied_or_cancelled")
            refresh()
            return
        }
        startGuardian()
    }

    private fun stopGuardian() {
        stopService(Intent(this, HeartbeatService::class.java))
        prefs.edit().putBoolean(KEY_MONITOR_ENABLED, false).apply()
        record("service_stop_requested")
        refresh()
    }

    private fun scheduleMonitor() {
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            MONITOR_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<HeartbeatMonitorWorker>(15, TimeUnit.MINUTES).build(),
        )
    }

    private fun readState(): GuardianState {
        val manager = getSystemService(DevicePolicyManager::class.java)
        val heartbeat = prefs.getLong(KEY_HEARTBEAT, 0L)
        val events = prefs.getString(KEY_EVENTS, "").orEmpty().lines().filter(String::isNotBlank).takeLast(MAX_EVENTS)
        return GuardianState(
            manager.isAdminActive(admin),
            prefs.getBoolean(KEY_SERVICE_RUNNING, false),
            checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
            cameraPreviewActive,
            if (heartbeat == 0L) "لم تصل نبضة بعد" else DateFormat.getDateTimeInstance().format(Date(heartbeat)),
            events,
        )
    }

    private fun refresh() { state = readState() }

    private fun record(event: String) {
        val line = DateFormat.getDateTimeInstance().format(Date()) + " " + event
        val old = prefs.getString(KEY_EVENTS, "").orEmpty().lines().filter(String::isNotBlank)
        prefs.edit().putString(KEY_EVENTS, (old + line).takeLast(MAX_EVENTS).joinToString("\n")).apply()
        Log.i(TAG, event)
    }

    companion object {
        const val STATE_PREFS = "covenant_state"
        const val KEY_HEARTBEAT = "heartbeat_at"
        const val KEY_SERVICE_RUNNING = "service_running"
        const val KEY_EVENTS = "events"
        const val KEY_STALE_NOTIFIED = "stale_notified_heartbeat"
        const val KEY_MONITOR_ENABLED = "heartbeat_monitor_enabled"
        const val STALE_AFTER_MS = 2 * 60 * 1000L
        const val MONITOR_WORK = "covenant_heartbeat_monitor"
        private const val REQUEST_PERMISSIONS = 1001
        private const val REQUEST_CAMERA_PERMISSION = 1002
        private const val MAX_EVENTS = 40
        private const val TAG = "CovenantGuardian"
    }
}

private data class GuardianState(
    val admin: Boolean,
    val running: Boolean,
    val cameraReady: Boolean,
    val cameraPreviewActive: Boolean,
    val heartbeat: String,
    val events: List<String>,
)

@Composable
private fun CovenantScreen(
    state: GuardianState,
    faceStatus: String,
    facePipelineReady: Boolean,
    enableAdmin: () -> Unit,
    lockNow: () -> Unit,
    start: () -> Unit,
    stop: () -> Unit,
    startCamera: () -> Unit,
    stopCamera: () -> Unit,
    cameraError: (String) -> Unit,
    verifyOwnerFace: () -> Unit,
    enrollOwnerFace: () -> Unit,
    refresh: () -> Unit,
    phoneBridge: PhoneBridgeRuntime,
) {
    LazyColumn(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Text("العهد", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Text("The Covenant", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text("Smart Focus Mode", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("حالة الحراسة", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Device Admin: " + if (state.admin) "مفعّل" else "يحتاج تفعيل")
                Text("الخدمة: " + if (state.running) "تعمل" else "متوقفة")
                Text("الكاميرا: " + if (state.cameraReady) "إذن متاح" else "تحتاج إذن")
                Text("آخر نبضة: " + state.heartbeat)
            } }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(enableAdmin, Modifier.fillMaxWidth()) { Text("تفعيل صلاحية قفل الجهاز") }
                Button(start, Modifier.fillMaxWidth()) { Text("بدء الحراسة") }
                OutlinedButton(stop, Modifier.fillMaxWidth()) { Text("إيقاف الحراسة") }
                if (state.cameraPreviewActive) {
                    OutlinedButton(stopCamera, Modifier.fillMaxWidth()) { Text("إيقاف الكاميرا المرئية") }
                } else {
                    Button(startCamera, Modifier.fillMaxWidth()) { Text("تشغيل الكاميرا المرئية") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(lockNow, Modifier.weight(1f)) { Text("قفل الآن") }
                    OutlinedButton(refresh, Modifier.weight(1f)) { Text("تحديث") }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("هوية المالك", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(faceStatus)
                    Text("التقاط الوجه غير متاح حتى اعتماد مصدر الأوزان وتنفيذ الاستدلال ومعايرته ميدانيًا. لن يُقفل الجهاز تلقائيًا.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(enrollOwnerFace, Modifier.weight(1f), enabled = facePipelineReady) { Text("تسجيل المالك") }
                        OutlinedButton(verifyOwnerFace, Modifier.weight(1f), enabled = facePipelineReady) { Text("فحص الهوية") }
                    }
                }
            }
        }
        if (state.cameraPreviewActive) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    CameraPreview(
                        modifier = Modifier.fillMaxWidth().height(220.dp),
                        onError = cameraError,
                    )
                }
            }
        }
        item { Text("السجل الأخير", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        items(state.events) { event -> Text(event, style = MaterialTheme.typography.bodySmall) }
        item { PhoneBridgeSetup(phoneBridge, onScanStarted = stopCamera) }
    }
}

@Composable
private fun CovenantTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = androidx.compose.material3.lightColorScheme(primary = Color(0xFF1D5A4A), primaryContainer = Color(0xFFB9EBD9)), content = content)
}
