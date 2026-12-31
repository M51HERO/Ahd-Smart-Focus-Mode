package io.github.m51hero.covenant

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE) }
    private val displayPrefs by lazy { getSharedPreferences(DISPLAY_PREFS, Context.MODE_PRIVATE) }
    private var language by mutableStateOf(CovenantLanguage.ARABIC)
    private var appearance by mutableStateOf(CovenantAppearance.SYSTEM)
    private val guardianListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == KEY_HEARTBEAT || key == KEY_SERVICE_RUNNING || key == KEY_EVENTS) refresh()
    }
    private val admin by lazy { ComponentName(this, CovenantDeviceAdminReceiver::class.java) }
    private val faceStore by lazy { FaceIdentityStore(this, FaceBackend.current.contractId) }
    private val enrollment = FaceEnrollment(FaceBackend.current.dimensions)
    private var capture by mutableStateOf<ManualFaceCapture?>(null)
    private var capturing by mutableStateOf(false)
    private var calibrating by mutableStateOf(false)
    private var report by mutableStateOf<CalibrationReport?>(null)
    private var enrolled by mutableStateOf(false)
    private var removalStatus by mutableStateOf<RemovalStatus?>(null)
    private var changingRemoval by mutableStateOf(false)
    private val phoneBridge by lazy { PhoneBridgeRuntime.get(this) }
    private var state by mutableStateOf(GuardianState(false, false, false, false, null, emptyList()))
    private var cameraPreviewActive by mutableStateOf(false)
    private var faceStatus by mutableStateOf("")
    private var modelFeedback by mutableStateOf("")
    private var importing by mutableStateOf(false)
    private val modelPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (!BuildConfig.DEBUG || importing || uris.isEmpty() || HeartbeatService.cameraState.value.enabled) return@registerForActivityResult
        if (uris.size != 2 || uris.any { it.scheme != "content" }) {
            modelFeedback = language.text("اختر ملفَي YuNet وSFace معًا.", "Select both the YuNet and SFace files.")
            return@registerForActivityResult
        }
        importing = true
        modelFeedback = language.text("جارٍ التحقق من الملفين واختبار التشغيل…", "Verifying both files and testing inference…")
        lifecycleScope.launch {
            try {
                modelFeedback = withContext(Dispatchers.IO) {
                    val files = FaceModelFiles(noBackupFilesDir)
                    val installed = runCatching {
                        files.install(uris.map { uri -> { checkNotNull(contentResolver.openInputStream(uri)) } })
                    }
                    when {
                        installed.isFailure -> language.text("تعذّر الاستيراد. تأكد من اكتمال الملفين ومطابقة البصمتين وتوفر مساحة كافية.", "Import failed. Check both files, their fingerprints and available storage.")
                        runCatching { FaceBackend.current.open(this@MainActivity).use { it.isReady } }.getOrDefault(false) ->
                            language.text("نجح التحقق من YuNet وSFace وتشغيلهما. شغّل الكاميرا المرئية للمتابعة.", "YuNet and SFace were verified and loaded. Start the visible camera to continue.")
                        else -> language.text("تطابقت البصمتان لكن تعذّر تشغيل النموذجين على الجهاز.", "The fingerprints match, but the models could not run on this device.")
                    }
                }
            } finally { importing = false }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        language = CovenantLanguage.entries.firstOrNull { it.name == displayPrefs.getString("language", null) }
            ?: CovenantLanguage.ARABIC
        appearance = CovenantAppearance.entries.firstOrNull { it.name == displayPrefs.getString("appearance", null) }
            ?: CovenantAppearance.SYSTEM
        enrolled = faceStore.hasOwnerTemplate()
        faceStatus = initialFaceStatus()
        refresh()
        scheduleMonitor()
        setContent {
            CovenantTheme(language, appearance) {
                CovenantScreen(
                    state, faceStatus, capture != null, capturing, enrolled, ::onCaptureChanged,
                    ::enableAdmin, ::lockNow, { startGuardian() }, { startGuardian(withCamera = true) }, ::stopGuardian, ::startCameraPreview,
                    ::stopCameraPreview, ::onCameraError, ::verifyOwnerFace, ::studyProbe, ::enrollOwnerFace, ::refresh, phoneBridge,
                    modelFeedback, importing, { modelPicker.launch(arrayOf("*/*")) },
                    calibrating, report, ::toggleCalibration, appearance, ::setDisplayLanguage, ::setDisplayAppearance,
                    removalStatus, changingRemoval, ::changeRemoval,
                )
            }
        }
    }

    private fun changeRemoval(action: RemovalAction) {
        if (!enrolled || changingRemoval) return
        changingRemoval = true
        lifecycleScope.launch {
            try { updateRemoval(action) } finally { changingRemoval = false }
        }
    }

    private suspend fun updateRemoval(action: RemovalAction) {
        val result = withContext(Dispatchers.IO) {
            faceStore.removal(BridgeClock(System.currentTimeMillis(), SystemClock.elapsedRealtime(),
                Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)), action)
        }
        removalStatus = result
        if (result == RemovalStatus.DELETED || !faceStore.hasOwnerTemplate()) {
            enrolled = false
            onCaptureChanged(null)
        }
        if (action != RemovalAction.CHECK || result is RemovalStatus.Waiting && result.restarted) {
            val outcome = when (result) {
                is RemovalStatus.Waiting -> if (result.restarted) "restarted" else "waiting"
                else -> result.toString().lowercase()
            }
            record("face_removal_${action.name.lowercase()}_$outcome")
        }
    }

    private fun setDisplayLanguage(value: CovenantLanguage) {
        language = value
        displayPrefs.edit().putString("language", value.name).apply()
        faceStatus = initialFaceStatus()
        if (!importing) modelFeedback = ""
    }

    private fun setDisplayAppearance(value: CovenantAppearance) {
        appearance = value
        displayPrefs.edit().putString("appearance", value.name).apply()
    }

    override fun onStart() {
        super.onStart()
        prefs.registerOnSharedPreferenceChangeListener(guardianListener)
        lifecycleScope.launch { phoneBridge.refresh() }
    }

    override fun onStop() {
        prefs.unregisterOnSharedPreferenceChangeListener(guardianListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        changeRemoval(RemovalAction.CHECK)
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

    private fun startGuardian(withCamera: Boolean = false) {
        if (withCamera && (!BuildConfig.DEBUG || cameraPreviewActive || importing || !enrolled ||
                HeartbeatService.cameraState.value.enabled || state.running)) return
        val missing = if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            arrayOf(Manifest.permission.POST_NOTIFICATIONS)
        } else emptyArray()
        if (missing.isNotEmpty()) {
            requestPermissions(missing, if (withCamera) REQUEST_SCHEDULED_NOTIFICATIONS else REQUEST_PERMISSIONS)
            return
        }
        try {
            val service = Intent(this, HeartbeatService::class.java)
            if (withCamera) {
                val notifications = getSystemService(NotificationManager::class.java)
                if (!notifications.areNotificationsEnabled() ||
                    notifications.getNotificationChannel(HeartbeatService.CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE ||
                    checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    faceStatus = language.text("اسمح بالكاميرا وإشعارات الخدمة ثم أعد المحاولة.", "Allow camera and service notifications, then retry.")
                    return
                }
                service.action = HeartbeatService.ACTION_CAMERA
            }
            ContextCompat.startForegroundService(this, service)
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
        if (importing || HeartbeatService.cameraState.value.enabled) return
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

    private fun initialFaceStatus() = if (enrolled) language.text("قالب المالك محفوظ ومشفّر", "The owner template is saved and encrypted.") else language.text("لم تُسجّل هوية المالك بعد", "The owner has not enrolled yet.")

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
            finishCalibration(language.text("أوقفت الاختبار", "Test stopped"))
            return
        }
        if (capturing) return
        capturing = true
        report = null
        faceStatus = language.text("جارٍ التحقق من ساعات الحماية والإعفاء…", "Checking protection hours and exemption…")
        lifecycleScope.launch {
            phoneBridge.refresh()
            if (capture !== session) return@launch
            val timing = phoneBridge.status.value.guard.schedule.timing
            val lastUnlock = phoneBridge.lastUnlockMs
            val remaining = timing.remainingCooldown(lastUnlock, SystemClock.elapsedRealtime())
            if (remaining > 0) {
                val seconds = (remaining + 999) / 1000
                finishCalibration(language.text("انتظر $seconds ثانية بعد فتح الهاتف ثم أعد المحاولة.",
                    "Wait $seconds seconds after unlocking, then try again."))
                return@launch
            }
            val power = getSystemService(PowerManager::class.java)
            val keyguard = getSystemService(KeyguardManager::class.java)
            fun currentWindow(): GuardWindow? {
                val status = phoneBridge.status.value
                return GuardWindow.current(status.guard, System.currentTimeMillis(), SystemClock.elapsedRealtime(),
                    phoneBridge.lastUnlockMs, power.isInteractive, keyguard.isDeviceLocked,
                    status.code != BridgeSyncCode.STORAGE_FAILED)
            }
            val initial = currentWindow()
            val allowed = { initial != null && initial.timing == timing && initial.unlockMs == lastUnlock &&
                currentWindow() == initial }
            if (!allowed()) {
                val status = phoneBridge.status.value
                finishCalibration(when {
                    status.code == BridgeSyncCode.STORAGE_FAILED -> language.text("تعذّرت قراءة الإعدادات", "Could not read settings")
                    status.guard.zoneId == null -> language.text("احفظ المنطقة الزمنية في قسم الاقتران أولًا", "Save your time zone under Pairing first")
                    status.guard.schedule.hours == null -> language.text("حدّد ساعات الحماية واحفظها أولًا", "Set and save protection hours first")
                    !status.guard.protects(System.currentTimeMillis()) -> language.text("الوقت خارج ساعات الحماية أو اليوم مستثنى", "Outside protection hours or today is an exception")
                    else -> language.text("الاختبار غير متاح أثناء الإعفاء أو قفل الشاشة", "The test is unavailable during an exemption or while the device is locked")
                })
                return@launch
            }
            calibrating = true
            faceStatus = language.text("اختبار حضور مرئي لمدة دقيقة. لن يُقفل الجهاز.", "One-minute visible presence test. The device will remain unlocked.")
            session.calibrate(faceStore, timing, allowed, { report = it }) { reason ->
                finishCalibration(when (reason) {
                    TrialStop.INELIGIBLE -> language.text("توقف الاختبار بسبب الجدول أو الإعفاء أو تغيّر حالة الجهاز",
                        "The test stopped because protection hours, an exemption, or device state changed")
                    TrialStop.ENDED -> language.text("انتهت دقيقة الاختبار", "The one-minute test ended")
                    TrialStop.ANALYSIS_FAILED -> language.text("توقف الاختبار لتعذّر تحليل الإطار", "The test stopped because the frame could not be analyzed")
                })
            }
        }
    }

    private fun finishCalibration(reason: String) {
        calibrating = false
        capturing = false
        faceStatus = if (report == null) language.text("$reason. لا توجد قياسات.", "$reason. No measurements.") else reason
    }

    private fun enrollmentPrompt(): String {
        val instruction = when (enrollment.count) {
            in 0..2 -> language.text("انظر مباشرة إلى الكاميرا في إضاءة عادية", "Look straight at the camera in normal lighting")
            in 3..5 -> language.text("أمِل رأسك قليلًا يمينًا ثم يسارًا", "Tilt your head slightly right, then left")
            in 6..8 -> language.text("جرّب إضاءة أخفت مع إبقاء الوجه واضحًا", "Try dimmer lighting while keeping your face visible")
            else -> language.text("ارتدِ نظارتك إن وجدت وغيّر زاوية وجهك قليلًا", "Wear your glasses if applicable and vary your face angle slightly")
        }
        return language.text("تم قبول ${enrollment.count} من ${FaceEnrollment.REQUIRED} عينة. $instruction واضغط تسجيل المالك لكل عينة.", "Accepted ${enrollment.count} of ${FaceEnrollment.REQUIRED} samples. $instruction and tap Enroll owner for each sample.")
    }

    private fun requestFace(onFailure: (() -> Unit)? = null, onSuccess: (FloatArray) -> Unit) {
        val session = capture ?: return
        if (capturing || !cameraPreviewActive) return
        capturing = true
        faceStatus = language.text("جارٍ فحص اللقطة…", "Checking the capture…")
        session.request { result ->
            capturing = false
            result.fold(onSuccess) { failure ->
                val hint = when (failure.message) {
                    "face_not_found", "face_out_of_frame" -> language.text("أظهر وجهك كاملًا داخل الإطار", "Keep your whole face inside the frame")
                    "face_too_small" -> language.text("اقترب من الكاميرا", "Move closer to the camera")
                    "multiple_faces" -> language.text("يجب أن يظهر وجه واحد فقط", "Keep exactly one face in view")
                    "face_blurry" -> language.text("ثبّت الهاتف وحاول مجددًا", "Hold the phone steady and try again")
                    "face_lighting_invalid" -> language.text("اضبط الإضاءة", "Adjust the lighting")
                    "face_pose_invalid", "face_landmarks_invalid" -> language.text("وجّه وجهك نحو الكاميرا", "Face the camera")
                    "face_capture_timeout" -> language.text("انتهت مهلة التقاط الصورة", "The capture timed out")
                    else -> language.text("تعذّر تحليل اللقطة", "Could not analyze the capture")
                }
                faceStatus = language.text("غير قابلة للتحقق. $hint.", "Could not verify. $hint.") + if (!enrolled) " " + enrollmentPrompt() else ""
                if (onFailure == null) record("face_capture:UNVERIFIABLE") else onFailure()
            }
            refresh()
        }
    }

    private fun studyProbe(accept: (FaceVerification) -> Unit) {
        if (!BuildConfig.DEBUG || !enrolled || calibrating) return
        requestFace(onFailure = { accept(FaceVerification(FaceDecision.UNVERIFIABLE, reason = "capture_failed")) }) { embedding ->
            val result = faceStore.verifyOwner(embedding)
            faceStatus = if (result.decision == FaceDecision.UNVERIFIABLE) faceStatusText(result)
                else language.text("احتُسبت المقارنة للمعايرة فقط.", "Comparison counted for calibration only.")
            accept(result)
        }
    }

    private fun verifyOwnerFace() = requestFace { embedding ->
        val verification = faceStore.verifyOwner(embedding)
        faceStatus = faceStatusText(verification)
        record("face_verification:${verification.decision}:${verification.reason}")
    }

    private fun enrollOwnerFace() = requestFace { embedding ->
        if (!enrollment.add(embedding)) {
            faceStatus = language.text("العينة لا تطابق العينات السابقة. ", "This sample differs from the previous samples. ") + enrollmentPrompt()
            record("face_sample_rejected")
        } else if (enrollment.count < FaceEnrollment.REQUIRED) {
            faceStatus = enrollmentPrompt()
        } else {
            enrolled = faceStore.enrollOwner(enrollment).isSuccess
            removalStatus = RemovalStatus.NONE
            enrollment.clear()
            faceStatus = if (enrolled) initialFaceStatus() else language.text("تعذّر حفظ القالب. أعد التسجيل.", "Could not save the template. Enroll again.")
            record(if (enrolled) "face_owner_enrolled" else "face_enrollment_unavailable")
        }
    }

    private fun faceStatusText(verification: FaceVerification): String = when (verification.decision) {
        FaceDecision.OWNER -> language.text("النتيجة: المالك (درجة ${"%.3f".format(verification.score ?: 0f)})", "Result: owner (score ${"%.3f".format(language.locale, verification.score ?: 0f)})")
        FaceDecision.NOT_OWNER -> language.text("النتيجة: ليس المالك (درجة ${"%.3f".format(verification.score ?: 0f)})", "Result: not the owner (score ${"%.3f".format(language.locale, verification.score ?: 0f)})")
        FaceDecision.UNVERIFIABLE -> when (verification.reason) {
            "model_contract_mismatch", "owner_template_missing_or_unreadable", "embedding_dimension_mismatch" ->
                language.text("تعذّر استخدام القالب المحفوظ. يمكنك طلب حذف القالب من الإعدادات ثم التسجيل من جديد.", "Unable to use the saved template. Request template deletion in Settings to enroll again.")
            else -> language.text("النتيجة غير قابلة للتحقق. حاول مجددًا.", "Could not verify the result. Try again.")
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == REQUEST_CAMERA_PERMISSION) {
            if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED && !HeartbeatService.cameraState.value.enabled) {
                cameraPreviewActive = true
                record("camera_permission_granted")
            } else {
                record("camera_permission_denied_or_cancelled")
            }
            refresh()
            return
        }
        if (code == REQUEST_SCHEDULED_NOTIFICATIONS) {
            faceStatus = if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED)
                language.text("تم السماح بالإشعارات. ابدأ الاختبار المجدول عندما تكون جاهزًا.", "Notifications allowed. Start the scheduled test when ready.")
            else language.text("لا يمكن بدء الاختبار المجدول دون إشعار ظاهر.", "The scheduled test requires a visible notification.")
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
            HeartbeatService.running && prefs.getBoolean(KEY_SERVICE_RUNNING, false),
            checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
            cameraPreviewActive,
            if (heartbeat == 0L) null else DateFormat.getDateTimeInstance().format(Date(heartbeat)),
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
        internal const val DISPLAY_PREFS = "covenant_display"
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
        private const val REQUEST_SCHEDULED_NOTIFICATIONS = 1003
        private const val MAX_EVENTS = 40
        private const val TAG = "CovenantGuardian"
    }
}

private data class GuardianState(
    val admin: Boolean,
    val running: Boolean,
    val cameraReady: Boolean,
    val cameraPreviewActive: Boolean,
    val heartbeat: String?,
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
    startScheduledTest: () -> Unit,
    stop: () -> Unit,
    startCamera: () -> Unit,
    stopCamera: () -> Unit,
    cameraError: (String) -> Unit,
    verifyOwnerFace: () -> Unit,
    studyProbe: ((FaceVerification) -> Unit) -> Unit,
    enrollOwnerFace: () -> Unit,
    refresh: () -> Unit,
    phoneBridge: PhoneBridgeRuntime,
    modelFeedback: String,
    importing: Boolean,
    importPair: () -> Unit,
    calibrating: Boolean,
    report: CalibrationReport?,
    toggleCalibration: () -> Unit,
    appearance: CovenantAppearance,
    setLanguage: (CovenantLanguage) -> Unit,
    setAppearance: (CovenantAppearance) -> Unit,
    removalStatus: RemovalStatus?,
    changingRemoval: Boolean,
    changeRemoval: (RemovalAction) -> Unit,
) {
    val language = LocalCovenantLanguage.current
    val bridgeStatus by phoneBridge.status.collectAsState()
    val cameraGuard by HeartbeatService.cameraState.collectAsState()
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(CovenantTab.GUARD) }
    var syncing by remember { mutableStateOf(false) }
    fun navigate(destination: CovenantTab) {
        if (tab == CovenantTab.GUARD && destination != tab && state.cameraPreviewActive) stopCamera()
        tab = destination
    }
    BackHandler(tab != CovenantTab.GUARD) { navigate(CovenantTab.GUARD) }
    LaunchedEffect(phoneBridge, tab) { phoneBridge.refresh() }
    Scaffold(
        bottomBar = {
            NavigationBar {
                CovenantTab.entries.forEach { destination ->
                    NavigationBarItem(
                        selected = tab == destination, onClick = { navigate(destination) },
                        modifier = Modifier.testTag("tab_${destination.name.lowercase()}"),
                        icon = { CovenantTabIcon(destination) }, label = { Text(destination.label(language)) },
                    )
                }
            }
        },
    ) { innerPadding ->
        key(tab) {
            LazyColumn(
                Modifier.fillMaxSize().padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    PageTitle(if (tab == CovenantTab.GUARD) language.text("العهد", "The Covenant") else tab.label(language))
                }
                when (tab) {
                    CovenantTab.GUARD -> {
                        item {
                            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(language.text("حالة الحراسة", "Guard status"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                Text(language.text("صلاحية قفل الجهاز: ", "Device admin: ") + if (state.admin) language.text("مفعّل", "Enabled") else language.text("يحتاج تفعيل", "Setup required"))
                                Text(language.text("الخدمة: ", "Service: ") + if (state.running) language.text("تعمل", "Running") else language.text("متوقفة", "Stopped"))
                                Text(if (cameraGuard == CameraGuardState.OFF && !state.running)
                                    language.text("بدء الحراسة يشغّل النبضة والمزامنة فقط.", "Start guard runs heartbeat and sync only.")
                                    else cameraGuard.message(language), style = MaterialTheme.typography.bodySmall)
                                Text(language.text("الكاميرا: ", "Camera: ") + if (state.cameraReady) language.text("إذن متاح", "Permission granted") else language.text("تحتاج إذن", "Permission required"))
                                Text(language.text("آخر نبضة: ", "Last heartbeat: ") + (state.heartbeat ?: language.text("لم تصل نبضة بعد", "No heartbeat yet")))
                            } }
                        }
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(start, Modifier.fillMaxWidth(), enabled = !state.running && !cameraGuard.enabled) { Text(language.text("بدء الحراسة", "Start guard")) }
                                if (state.cameraPreviewActive) {
                                    OutlinedButton(stopCamera, Modifier.fillMaxWidth()) { Text(language.text("إيقاف الكاميرا المرئية", "Stop visible camera")) }
                                } else {
                                    Button(startCamera, Modifier.fillMaxWidth(), enabled = !importing && !cameraGuard.enabled) { Text(language.text("تشغيل الكاميرا المرئية", "Start visible camera")) }
                                }
                                OutlinedButton(stop, Modifier.fillMaxWidth()) { Text(language.text("إيقاف الحراسة", "Stop guard")) }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OutlinedButton(lockNow, Modifier.weight(1f)) { Text(language.text("قفل الآن", "Lock now")) }
                                    OutlinedButton(refresh, Modifier.weight(1f)) { Text(language.text("تحديث", "Refresh")) }
                                }
                            }
                        }
                        item {
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(language.text("هوية المالك", "Owner identity"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                    Text(faceStatus)
                                    if (BuildConfig.DEBUG && enrolled && !cameraGuard.enabled && !state.cameraPreviewActive) {
                                        ScheduledGuardConsent(state.running, state.cameraReady, bridgeStatus.guard.schedule.hours != null,
                                            !importing && !changingRemoval, startScheduledTest)
                                    }
                                    if (!cameraGuard.enabled) Text(
                                        when {
                                            !state.cameraPreviewActive -> language.text("شغّل الكاميرا المرئية لفحص توفر النموذجين. لن يُقفل الجهاز تلقائيًا.", "Start the visible camera to check the models. The device will not lock automatically.")
                                            !facePipelineReady -> language.text("المعاينة فقط. يلزم تحميل نسختين موثّقتين من YuNet وSFace لتفعيل الالتقاط.", "Preview only. Import verified copies of YuNet and SFace to enable capture.")
                                            else -> language.text("التحليل محلي بطلبك. لا تُحفظ الصور ولن يُقفل الجهاز تلقائيًا.", "Analysis runs locally when you request it. No images are saved and the device will not lock automatically.")
                                        }, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Button(enrollOwnerFace, Modifier.weight(1f), enabled = facePipelineReady && !capturing && !enrolled) { Text(language.text("تسجيل المالك", "Enroll owner")) }
                                        OutlinedButton(verifyOwnerFace, Modifier.weight(1f), enabled = facePipelineReady && !capturing && enrolled) { Text(language.text("فحص الهوية", "Verify identity")) }
                                    }
                                    if (BuildConfig.DEBUG && enrolled && facePipelineReady) {
                                        OutlinedButton(toggleCalibration, Modifier.fillMaxWidth(), enabled = !capturing || calibrating) {
                                            Text(if (calibrating) language.text("إيقاف اختبار الحضور", "Stop presence test") else language.text("اختبار الحضور لدقيقة دون قفل", "Run a one-minute presence test without locking"))
                                        }
                                        if (report != null) CalibrationSummary(report)
                                        ThresholdPanel(capturing, studyProbe)
                                    }
                                    if (state.cameraPreviewActive) CameraPreview(
                                        modifier = Modifier.fillMaxWidth().height(220.dp),
                                        onError = cameraError,
                                        onCaptureChanged = onCaptureChanged,
                                    )
                                }
                            }
                        }
                        if (BuildConfig.DEBUG) item { GuardSimulationCard() }
                    }
                    CovenantTab.PLAN -> item {
                        PlanCard(bridgeStatus, syncing, pair = { navigate(CovenantTab.SETTINGS) }, sync = {
                            syncing = true
                            scope.launch {
                                try { phoneBridge.poll() } finally { syncing = false }
                            }
                        })
                    }
                    CovenantTab.HISTORY -> {
                        item { Text(language.text("أحداث الحراسة", "Guard events"), style = MaterialTheme.typography.titleMedium) }
                        if (state.events.isEmpty()) item { Text(language.text("لا توجد أحداث حراسة بعد.", "No guard events yet.")) }
                        items(state.events.asReversed()) { Text(it, style = MaterialTheme.typography.bodySmall) }
                        val syncEvents = bridgeStatus.events.mapNotNull { bridgeEventText(it, language) }
                        item { Text(language.text("المزامنة والحماية", "Sync and protection events"), style = MaterialTheme.typography.titleMedium) }
                        if (syncEvents.isEmpty()) item { Text(language.text("لا توجد أحداث مزامنة بعد.", "No sync events yet.")) }
                        items(syncEvents) { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                    CovenantTab.SETTINGS -> {
                        item { DisplaySettings(language, appearance, setLanguage, setAppearance) }
                        item {
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(language.text("الصلاحيات", "Permissions"), style = MaterialTheme.typography.titleLarge)
                                    Text(language.text("قفل الجهاز: ", "Device locking: ") + if (state.admin)
                                        language.text("مفعّل", "Enabled") else language.text("يحتاج تفعيل", "Setup required"))
                                    if (!state.admin) OutlinedButton(enableAdmin) {
                                        Text(language.text("تفعيل صلاحية قفل الجهاز", "Enable device locking"))
                                    }
                                }
                            }
                        }
                        item { PhoneBridgeSetup(phoneBridge, cameraAvailable = !cameraGuard.enabled, onScanStarted = { if (state.cameraPreviewActive) stopCamera() }) }
                        if (enrolled || removalStatus == RemovalStatus.DELETED) item {
                            OwnerRemovalSettings(removalStatus, changingRemoval, changeRemoval)
                        }
                        item { ProtectionSetup(phoneBridge) }
                        if (BuildConfig.DEBUG) item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(language.text("نماذج الوجه المحلية", "Local face models"), style = MaterialTheme.typography.titleMedium)
                                ModelLicenseNotices()
                                Text(language.text("للاختبار فقط. اختر معًا ملفَي ONNX المصرّح لك باستخدامهما، YuNet 2023mar وSFace 2021dec. يُحفظان على هذا الجهاز فقط.", "Testing only. Select the YuNet 2023mar and SFace 2021dec ONNX files you are authorized to use. They are stored only on this device."))
                                OutlinedButton(importPair, Modifier.fillMaxWidth(), enabled = !importing && !cameraGuard.enabled) { Text(language.text("استيراد YuNet وSFace", "Import YuNet and SFace")) }
                                if (modelFeedback.isNotBlank()) Text(modelFeedback)
                            }
                        }
                        item {
                            Text(language.text("حول", "About"), style = MaterialTheme.typography.titleMedium)
                            Text("Smart Focus Mode")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalibrationSummary(report: CalibrationReport) {
    val language = LocalCovenantLanguage.current
    fun elapsed(ms: Long?) = ms?.let { language.text("$it مللي ثانية", "$it ms") } ?: language.text("لم يحدث", "None")
    Text(language.text("المالك ", "Owner ")+report.owners+language.text("  •  غير المالك ", "  •  Other ")+report.others+language.text("  •  غير محسوم ", "  •  Unverified ")+report.unknown)
    Text(language.text("آخر تشابه ", "Last similarity ")+(report.lastScore?.let { "%.3f".format(it) } ?: "—")+language.text("  •  العتبة ", "  •  Threshold ")+FaceIdentityStore.OWNER_THRESHOLD)
    Text(language.text("أول تطابق من بدء الاختبار ", "First match after ")+elapsed(report.firstOwnerMs))
    Text(language.text("متوسط معالجة الإطار ", "Average frame analysis ")+elapsed(report.meanMs)+language.text("، والأطول ", ", longest ")+elapsed(report.maxMs))
    Text(language.text("توصية القفل التجريبية ", "Suggested lock delay (test)")+elapsed(report.recommendedMs))
}

@Composable
private fun PageTitle(title: String) {
    Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
}

@Composable
private fun PlanCard(status: PhoneBridgeStatus, syncing: Boolean, pair: () -> Unit, sync: () -> Unit) {
    val language = LocalCovenantLanguage.current
    val guard = status.guard
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(language.text("خطة اليوم", "Today's plan"), style = MaterialTheme.typography.titleLarge)
            Text(when {
                status.code == BridgeSyncCode.STORAGE_FAILED ->
                    language.text("تعذّر قراءة حالة الخطة.", "Couldn't read today's plan status.")
                guard.planDay != null -> language.text("حُفظ بيان الخطة لتاريخ ${guard.planDay}.", "Plan manifest saved for ${guard.planDay}.")
                !status.paired -> language.text("اربط الهاتف بالحاسوب لتسلّم خطة اليوم.", "Pair this phone with your computer to receive today's plan.")
                guard.zoneId == null -> language.text("احفظ المنطقة الزمنية لتسلّم خطة اليوم.", "Save a time zone to receive today's plan.")
                else -> language.text("لم يتسلّم الهاتف بيان خطة اليوم بعد.", "This phone has not received today's plan yet.")
            })
            guard.expiry?.let { expiry ->
                val until = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(language.locale)
                    .withZone(ZoneId.of(checkNotNull(guard.zoneId))).format(Instant.ofEpochMilli(expiry))
                Text(language.text("إعفاء مسجّل حتى $until", "Exemption recorded until $until"))
            }
            // The stored date is authoritative. A past poll result may describe an earlier day.
            if (status.code in planSyncFeedback && (status.code != BridgeSyncCode.ACK_PENDING || guard.planDay != null)) {
                Text(status.code.message(language))
            }
            if (status.paired && guard.zoneId != null) {
                Button(sync, enabled = !syncing) {
                    Text(if (syncing) language.text("جارٍ الاتصال بالحاسوب…", "Contacting your computer…")
                        else language.text("مزامنة الآن", "Sync now"))
                }
            } else {
                OutlinedButton(pair) { Text(language.text("إعداد الاقتران", "Set up pairing")) }
            }
        }
    }
}

private val planSyncFeedback = setOf(
    BridgeSyncCode.CONNECTION_FAILED, BridgeSyncCode.PEER_REJECTED, BridgeSyncCode.CLOCK_INCONSISTENT,
    BridgeSyncCode.MANIFEST_MISMATCH, BridgeSyncCode.ACK_PENDING,
)
