package io.github.m51hero.covenant

import android.Manifest
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE) }
    private val admin by lazy { ComponentName(this, CovenantDeviceAdminReceiver::class.java) }
    private val faceStore by lazy { FaceIdentityStore(this, OnnxFacePipeline.CONTRACT) }
    private val enrollment = FaceEnrollment()
    private var capture by mutableStateOf<ManualFaceCapture?>(null)
    private var capturing by mutableStateOf(false)
    private var calibrating by mutableStateOf(false)
    private var report by mutableStateOf<CalibrationReport?>(null)
    private var enrolled by mutableStateOf(false)
    private val phoneBridge by lazy { PhoneBridgeRuntime.get(this) }
    private var state by mutableStateOf(GuardianState(false, false, false, false, "لم تصل نبضة بعد", emptyList()))
    private var cameraPreviewActive by mutableStateOf(false)
    private var faceStatus by mutableStateOf("")
    private var modelFeedback by mutableStateOf("")
    private var importing by mutableStateOf(false)
    private val modelPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (!BuildConfig.DEBUG || importing || uris.isEmpty()) return@registerForActivityResult
        if (uris.size != 2 || uris.any { it.scheme != "content" }) {
            modelFeedback = "اختر ملفَي YuNet وSFace معًا."
            return@registerForActivityResult
        }
        importing = true
        modelFeedback = "جارٍ التحقق من الملفين واختبار التشغيل…"
        lifecycleScope.launch {
            try {
                modelFeedback = withContext(Dispatchers.IO) {
                    val files = FaceModelFiles(noBackupFilesDir)
                    val installed = runCatching {
                        files.install(uris.map { uri -> { checkNotNull(contentResolver.openInputStream(uri)) } })
                    }
                    when {
                        installed.isFailure -> "تعذّر الاستيراد. تأكد من اكتمال الملفين ومطابقة البصمتين وتوفر مساحة كافية."
                        runCatching { OnnxFacePipeline.open(assets, files).use { it.isReady } }.getOrDefault(false) ->
                            "نجح التحقق من YuNet وSFace وتشغيلهما. شغّل الكاميرا المرئية للمتابعة."
                        else -> "تطابقت البصمتان لكن تعذّر تشغيل النموذجين على الجهاز."
                    }
                }
            } finally { importing = false }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enrolled = faceStore.hasOwnerTemplate()
        faceStatus = initialFaceStatus()
        refresh()
        scheduleMonitor()
        setContent {
            CovenantTheme {
                CovenantScreen(
                    state, faceStatus, capture != null, capturing, enrolled, ::onCaptureChanged,
                    ::enableAdmin, ::lockNow, ::startGuardian, ::stopGuardian, ::startCameraPreview,
                    ::stopCameraPreview, ::onCameraError, ::verifyOwnerFace, ::enrollOwnerFace, ::refresh, phoneBridge,
                    modelFeedback, importing, { modelPicker.launch(arrayOf("*/*")) },
                    calibrating, report, ::toggleCalibration,
                )
            }
        }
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
        if (importing) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA_PERMISSION)
            return
        }
        cameraPreviewActive = true
        record("camera_preview_requested")
        refresh()
    }

    private fun stopCameraPreview() {
        onCaptureChanged(null)
        cameraPreviewActive = false
        record("camera_preview_stopped")
        refresh()
    }

    private fun onCameraError(error: String) {
        onCaptureChanged(null)
        cameraPreviewActive = false
        record("camera_preview_failed:$error")
        refresh()
    }

    override fun onPause() {
        if (cameraPreviewActive) stopCameraPreview()
        super.onPause()
    }

    private fun initialFaceStatus() = if (enrolled) "قالب المالك محفوظ ومشفّر" else "لم تُسجّل هوية المالك بعد"

    private fun onCaptureChanged(session: ManualFaceCapture?) {
        capture?.cancel()
        calibrating = false
        report = null
        capture = session
        capturing = false
        enrollment.clear()
        faceStatus = if (session != null && !enrolled) enrollmentPrompt() else initialFaceStatus()
    }

    private fun toggleCalibration() {
        val session = capture ?: return
        if (!BuildConfig.DEBUG || !enrolled || !cameraPreviewActive) return
        if (calibrating) {
            session.cancel()
            finishCalibration("أوقفت الاختبار")
            return
        }
        if (capturing) return
        capturing = true
        report = null
        faceStatus = "جارٍ التحقق من ساعات الحماية والإعفاء…"
        lifecycleScope.launch {
            phoneBridge.refresh()
            if (capture !== session) return@launch
            val power = getSystemService(PowerManager::class.java)
            val keyguard = getSystemService(KeyguardManager::class.java)
            val allowed = {
                val status = phoneBridge.status.value
                val now = System.currentTimeMillis()
                GuardianEligibility(power.isInteractive, keyguard.isDeviceLocked,
                    status.code != BridgeSyncCode.STORAGE_FAILED, status.guard.protects(now),
                    status.guard.expiry).allowsAnalysis(now)
            }
            if (!allowed()) {
                val status = phoneBridge.status.value
                finishCalibration(when {
                    status.code == BridgeSyncCode.STORAGE_FAILED -> "تعذّرت قراءة الإعدادات"
                    status.guard.zoneId == null -> "احفظ المنطقة الزمنية في قسم الاقتران أولًا"
                    status.guard.schedule.hours == null -> "حدّد ساعات الحماية واحفظها أولًا"
                    !status.guard.protects(System.currentTimeMillis()) -> "الوقت خارج ساعات الحماية أو اليوم مستثنى"
                    else -> "الاختبار غير متاح أثناء الإعفاء أو قفل الشاشة"
                })
                return@launch
            }
            calibrating = true
            faceStatus = "اختبار حضور مرئي لمدة دقيقة. لن يُقفل الجهاز."
            session.calibrate(faceStore, allowed, { report = it }, ::finishCalibration)
        }
    }

    private fun finishCalibration(reason: String) {
        calibrating = false
        capturing = false
        faceStatus = if (report == null) "$reason. لا توجد قياسات." else reason
    }

    private fun enrollmentPrompt(): String {
        val instruction = when (enrollment.count) {
            in 0..2 -> "انظر مباشرة إلى الكاميرا في إضاءة عادية"
            in 3..5 -> "أمِل رأسك قليلًا يمينًا ثم يسارًا"
            in 6..8 -> "جرّب إضاءة أخفت مع إبقاء الوجه واضحًا"
            else -> "ارتدِ نظارتك إن وجدت وغيّر زاوية وجهك قليلًا"
        }
        return "تم قبول ${enrollment.count} من ${FaceEnrollment.REQUIRED} عينة. $instruction واضغط تسجيل المالك لكل عينة."
    }

    private fun requestFace(onSuccess: (FloatArray) -> Unit) {
        val session = capture ?: return
        if (capturing || !cameraPreviewActive) return
        capturing = true
        faceStatus = "جارٍ فحص اللقطة…"
        session.request { result ->
            capturing = false
            result.fold(onSuccess) { failure ->
                val hint = when (failure.message) {
                    "face_not_found", "face_out_of_frame" -> "أظهر وجهك كاملًا داخل الإطار"
                    "face_too_small" -> "اقترب من الكاميرا"
                    "multiple_faces" -> "يجب أن يظهر وجه واحد فقط"
                    "face_blurry" -> "ثبّت الهاتف وحاول مجددًا"
                    "face_lighting_invalid" -> "اضبط الإضاءة"
                    "face_pose_invalid", "face_landmarks_invalid" -> "وجّه وجهك نحو الكاميرا"
                    "face_capture_timeout" -> "انتهت مهلة التقاط الصورة"
                    else -> "تعذّر تحليل اللقطة"
                }
                faceStatus = "غير قابلة للتحقق. $hint." + if (!enrolled) " " + enrollmentPrompt() else ""
                record("face_capture:UNVERIFIABLE")
            }
            refresh()
        }
    }

    private fun verifyOwnerFace() = requestFace { embedding ->
        val verification = faceStore.verifyOwner(embedding)
        faceStatus = faceStatusText(verification)
        record("face_verification:${verification.decision}:${verification.reason}")
    }

    private fun enrollOwnerFace() = requestFace { embedding ->
        if (!enrollment.add(embedding)) {
            faceStatus = "العينة لا تطابق العينات السابقة. " + enrollmentPrompt()
            record("face_sample_rejected")
        } else if (enrollment.count < FaceEnrollment.REQUIRED) {
            faceStatus = enrollmentPrompt()
        } else {
            enrolled = faceStore.enrollOwner(enrollment).isSuccess
            enrollment.clear()
            faceStatus = if (enrolled) initialFaceStatus() else "تعذّر حفظ القالب. أعد التسجيل."
            record(if (enrolled) "face_owner_enrolled" else "face_enrollment_unavailable")
        }
    }

    private fun faceStatusText(verification: FaceVerification): String = when (verification.decision) {
        FaceDecision.OWNER -> "النتيجة: المالك (درجة ${"%.3f".format(verification.score ?: 0f)})"
        FaceDecision.NOT_OWNER -> "النتيجة: ليس المالك (درجة ${"%.3f".format(verification.score ?: 0f)})"
        FaceDecision.UNVERIFIABLE -> when (verification.reason) {
            "model_contract_mismatch", "owner_template_missing_or_unreadable", "embedding_dimension_mismatch" ->
                "تعذّر استخدام القالب المحفوظ. يلزم إعادة التسجيل، وهي غير متاحة في هذه النسخة."
            else -> "النتيجة غير قابلة للتحقق. حاول مجددًا."
        }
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
    capturing: Boolean,
    enrolled: Boolean,
    onCaptureChanged: (ManualFaceCapture?) -> Unit,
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
    modelFeedback: String,
    importing: Boolean,
    importPair: () -> Unit,
    calibrating: Boolean,
    report: CalibrationReport?,
    toggleCalibration: () -> Unit,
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
                Text("خدمة النبضة والمزامنة لا تشغّل الكاميرا أو القفل التلقائي.", style = MaterialTheme.typography.bodySmall)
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
                    Button(startCamera, Modifier.fillMaxWidth(), enabled = !importing) { Text("تشغيل الكاميرا المرئية") }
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
                    Text(
                        when {
                            !state.cameraPreviewActive -> "شغّل الكاميرا المرئية لفحص توفر النموذجين. لن يُقفل الجهاز تلقائيًا."
                            !facePipelineReady -> "المعاينة فقط. يلزم تحميل نسختين موثّقتين من YuNet وSFace لتفعيل الالتقاط."
                            else -> "التحليل محلي بطلبك. لا تُحفظ الصور ولن يُقفل الجهاز تلقائيًا."
                        }, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(enrollOwnerFace, Modifier.weight(1f), enabled = facePipelineReady && !capturing && !enrolled) { Text("تسجيل المالك") }
                        OutlinedButton(verifyOwnerFace, Modifier.weight(1f), enabled = facePipelineReady && !capturing && enrolled) { Text("فحص الهوية") }
                    }
                    if (BuildConfig.DEBUG && enrolled && facePipelineReady) {
                        OutlinedButton(toggleCalibration, Modifier.fillMaxWidth(), enabled = !capturing || calibrating) {
                            Text(if (calibrating) "إيقاف اختبار الحضور" else "اختبار الحضور لدقيقة دون قفل")
                        }
                        if (report != null) CalibrationSummary(report)
                    }
                    if (state.cameraPreviewActive) CameraPreview(
                        modifier = Modifier.fillMaxWidth().height(220.dp),
                        onError = cameraError,
                        onCaptureChanged = onCaptureChanged,
                    )
                }
            }
        }
        if (BuildConfig.DEBUG && !state.cameraPreviewActive) item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("نماذج الوجه المحلية", style = MaterialTheme.typography.titleMedium)
                Text("للاختبار فقط. اختر معًا ملفَي ONNX المصرّح لك باستخدامهما، YuNet 2023mar وSFace 2021dec. يُحفظان على هذا الجهاز فقط.")
                OutlinedButton(importPair, Modifier.fillMaxWidth(), enabled = !importing) { Text("استيراد YuNet وSFace") }
                if (modelFeedback.isNotBlank()) Text(modelFeedback)
            }
        }
        item { PhoneBridgeSetup(phoneBridge, onScanStarted = stopCamera) }
        item { ProtectionSetup(phoneBridge) }
        item { Text("السجل الأخير", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        items(state.events) { event -> Text(event, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun CalibrationSummary(report: CalibrationReport) {
    fun elapsed(ms: Long?) = ms?.let { "$it مللي ثانية" } ?: "لم يحدث"
    Text("المالك "+report.owners+"  •  غير المالك "+report.others+"  •  غير محسوم "+report.unknown)
    Text("آخر تشابه "+(report.lastScore?.let { "%.3f".format(it) } ?: "—")+"  •  العتبة "+FaceIdentityStore.OWNER_THRESHOLD)
    Text("أول تطابق من بدء الاختبار "+elapsed(report.firstOwnerMs))
    Text("متوسط معالجة الإطار "+elapsed(report.meanMs)+"، والأطول "+elapsed(report.maxMs))
    Text("توصية القفل التجريبية "+elapsed(report.recommendedMs))
}

@Composable
private fun CovenantTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = androidx.compose.material3.lightColorScheme(primary = Color(0xFF1D5A4A), primaryContainer = Color(0xFFB9EBD9)), content = content)
}
