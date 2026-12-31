package io.github.m51hero.covenant

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch

@Composable
internal fun PhoneBridgeSetup(
    runtime: PhoneBridgeRuntime,
    cameraAvailable: Boolean,
    onScanStarted: () -> Unit,
) {
    val language = LocalCovenantLanguage.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by runtime.status.collectAsState()
    var scanning by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var zoneInput by remember { mutableStateOf(ZoneId.systemDefault().id) }
    var feedback by remember { mutableStateOf<String?>(null) }
    val cameraRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && cameraAvailable) {
            onScanStarted()
            scanning = true
        } else feedback = language.text("اسمح بالكاميرا لمسح رمز الاقتران.", "Allow camera access to scan the pairing code.")
    }
    LaunchedEffect(runtime) { runtime.refresh() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(language.text("الاقتران مع الحاسوب", "Computer pairing"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(status.endpoint ?: language.text("لم يقترن هذا الهاتف بحاسوب بعد", "This phone has not paired with a computer yet."))
            Text(status.code.message(language))
            val zone = status.guard.zoneId?.let(ZoneId::of)
            if (zone != null) Text(language.text("المنطقة الزمنية المختارة: ", "Selected time zone: ")+zone.id)
            status.guard.pendingZoneId?.let { destination ->
                val due = status.guard.pendingZoneDue
                Text(when {
                    status.guard.zoneWaitingForPlan -> language.text(
                        "انتهت مهلة تغيير المنطقة إلى $destination. ينتظر التطبيق زوال التعارض مع خطة مجمّدة.",
                        "The delay for $destination has ended. A frozen plan is holding the change.")
                    due != null && zone != null -> {
                        val earliest = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)
                            .withLocale(language.locale).withZone(zone).format(Instant.ofEpochMilli(due))
                        language.text("أقرب موعد للتغيير إلى $destination هو $earliest بتوقيت ${zone.id}. قد تؤجّله خطة مجمّدة.",
                            "Earliest change to $destination is $earliest in ${zone.id}. A frozen plan may delay it.")
                    }
                    else -> language.text("تغيير المنطقة إلى $destination معلّق لتعذّر التحقق من الوقت.",
                        "The change to $destination is pending time verification.")
                })
                OutlinedButton(onClick = { scope.launch { runtime.cancelZoneChange() } }, enabled = !busy) {
                    Text(language.text("إلغاء تغيير المنطقة", "Cancel time zone change"))
                }
            }
            val expiry = status.guard.expiry
            if (zone != null && expiry != null) {
                val until = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)
                    .withLocale(language.locale).withZone(zone).format(Instant.ofEpochMilli(expiry))
                Text(language.text("إعفاء مسجّل حتى $until", "Exemption recorded until $until"))
            }
            OutlinedTextField(
                value = zoneInput, onValueChange = { zoneInput = it.take(128) },
                label = { Text(language.text("منطقة IANA مثل Asia/Damascus", "IANA time zone, such as Asia/Damascus")) }, modifier = Modifier.fillMaxWidth(),
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                enabled = !busy,
            )
            OutlinedButton(onClick = {
                val zoneId = runCatching { ZoneId.of(zoneInput.trim()) }.getOrNull()
                if (zoneId == null || (zoneId.id !in ZoneId.getAvailableZoneIds() && zoneId.id != "UTC")) {
                    feedback = language.text("أدخل معرّف منطقة IANA صالحًا.", "Enter a valid IANA time zone.")
                } else scope.launch {
                    feedback = null
                    runtime.selectZone(zoneId)
                }
            }, enabled = !busy) { Text(language.text("حفظ المنطقة الزمنية", "Save time zone")) }
            if (!cameraAvailable) {
                Text(language.text("أوقف الحراسة المجدولة قبل المسح أو استيراد النماذج.", "Stop the scheduled guard before scanning or importing models."))
            } else if (scanning) {
                BridgeQrScanner(
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                    onDecoded = { raw ->
                        scanning = false
                        busy = true
                        scope.launch {
                            try {
                                val result = runtime.pair(raw)
                                feedback = if (result == BridgeSyncCode.CONNECTED || result == BridgeSyncCode.SELECT_ZONE) {
                                    language.text("تأكّد الاقتران. يمكنك طلب المزامنة الآن.", "Pairing confirmed. You can sync now.")
                                } else result.message(language)
                            } finally {
                                busy = false
                            }
                        }
                    },
                    onError = {
                        scanning = false
                        feedback = language.text("تعذّر فتح الكاميرا لمسح رمز الاقتران.", "Could not open the camera to scan the pairing code.")
                    },
                )
                OutlinedButton(onClick = { scanning = false }) { Text(language.text("إلغاء المسح", "Cancel scan")) }
            } else {
                Button(onClick = {
                    feedback = null
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        onScanStarted()
                        scanning = true
                    } else cameraRequest.launch(Manifest.permission.CAMERA)
                }, enabled = !busy) { Text(if (status.paired) language.text("مسح رمز لإعادة الاقتران", "Scan a code to pair again") else language.text("مسح رمز الاقتران", "Scan pairing code")) }
            }
            OutlinedButton(onClick = {
                feedback = null
                busy = true
                scope.launch {
                    try { runtime.poll() } finally { busy = false }
                }
            }, enabled = status.paired && zone != null && !busy && !scanning) { Text(language.text("مزامنة الآن", "Sync now")) }
            feedback?.let { Text(it) }
            if (busy) Text(language.text("جارٍ الاتصال بالحاسوب…", "Contacting your computer…"))
            status.events.take(3).mapNotNull { bridgeEventText(it, language) }.forEach {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

internal fun BridgeSyncCode.message(language: CovenantLanguage) = when (this) {
    BridgeSyncCode.UNPAIRED -> language.text("امسح رمز الاقتران المعروض على Windows.", "Scan the pairing code shown on Windows.")
    BridgeSyncCode.SELECT_ZONE -> language.text("اختر منطقة زمنية أولًا.", "Select a time zone first.")
    BridgeSyncCode.CONNECTED -> language.text("تم حفظ بيانات الاقتران.", "Pairing details saved.")
    BridgeSyncCode.MANIFEST_RECEIVED -> language.text("تم حفظ بيان اليوم والتحقق منه.", "Today's plan manifest was saved and verified.")
    BridgeSyncCode.MANIFEST_MISSING -> language.text("لا يوجد بيان لليوم. تظل الحراسة دون إعفاء جديد.", "There is no manifest for today. No new exemption was granted.")
    BridgeSyncCode.EXEMPT -> language.text("تم التحقق من إنجاز جميع المهام المطلوبة.", "All required tasks were verified as complete.")
    BridgeSyncCode.CLOCK_INCONSISTENT -> language.text("الساعة غير متسقة. افحص توقيت الهاتف والحاسوب.", "The clocks disagree. Check the time on the phone and computer.")
    BridgeSyncCode.MANIFEST_MISMATCH -> language.text("رد الحاسوب لا يطابق بيان اليوم المجمّد.", "The response does not match today's frozen manifest.")
    BridgeSyncCode.PEER_REJECTED -> language.text("تعذّر التحقق من الرد أو رمز الاقتران.", "Could not verify the response or pairing code.")
    BridgeSyncCode.CONNECTION_FAILED -> language.text("تعذّر الاتصال بالحاسوب. افحص الشبكة والرمز أو أعد الاقتران.", "Could not connect. Check the network and pairing code, or pair again.")
    BridgeSyncCode.STORAGE_FAILED -> language.text("تعذّر حفظ حالة المزامنة. لم يُفعّل إعفاء جديد.", "Could not save sync state. No new exemption was granted.")
    BridgeSyncCode.ACK_PENDING -> language.text("حُفظت حالة اليوم. ستُعاد محاولة إرسال الإقرار عند المزامنة التالية.", "Today's state was saved. The acknowledgement will be retried on the next sync.")
}

internal fun bridgeEventText(kind: String, language: CovenantLanguage) = when (kind) {
    "cooldown_scheduled" -> language.text("جُدولت إطالة التهدئة.", "Cooldown increase scheduled.")
    "cooldown_cancelled" -> language.text("أُلغيت إطالة التهدئة.", "Cooldown increase canceled.")
    "cooldown_applied" -> language.text("طُبّقت مدة التهدئة.", "Cooldown applied.")
    "cooldown_rejected" -> language.text("رُفض تغيير التهدئة.", "Cooldown change rejected.")
    "presence_scheduled" -> language.text("جُدولت إطالة مهلة الحضور.", "Presence time increase scheduled.")
    "presence_cancelled" -> language.text("أُلغيت إطالة مهلة الحضور.", "Presence time increase canceled.")
    "presence_applied" -> language.text("طُبّقت مهلة الحضور.", "Presence time applied.")
    "presence_rejected" -> language.text("رُفض تغيير مهلة الحضور.", "Presence time change rejected.")
    "bridge_zone_selected" -> language.text("حُفظت المنطقة الزمنية الأولى.", "The initial time zone was saved.")
    "bridge_zone_change_scheduled" -> language.text("جُدول تغيير المنطقة الزمنية.", "A time zone change was scheduled.")
    "bridge_zone_change_cancelled" -> language.text("أُلغي تغيير المنطقة المجدول.", "The scheduled time zone change was canceled.")
    "bridge_zone_change_applied" -> language.text("طُبّق تغيير المنطقة المجدول.", "The scheduled time zone change took effect.")
    "bridge_system_timezone_changed" -> language.text("تغيّرت منطقة النظام وأُلغي أي إعفاء نشط.", "The system time zone changed and any active exemption ended.")
    "bridge_clock_jump", "bridge_clock_inconsistent" -> language.text("سُجل اختلاف في الساعة.", "A clock discrepancy was recorded.")
    "bridge_reboot" -> language.text("أُعيد تشغيل الهاتف وأُلغي أي إعفاء نشط.", "The phone restarted and any active exemption ended.")
    "bridge_exemption_granted" -> language.text("سُجل منح إعفاء لهذا اليوم.", "An exemption was granted for today.")
    "bridge_exemption_expired" -> language.text("انتهى الإعفاء مع نهاية اليوم.", "The exemption expired at the end of the day.")
    "bridge_manifest_missing" -> language.text("لا يوجد بيان حاسوب لهذا اليوم.", "No computer plan manifest for today.")
    "bridge_manifest_mismatch" -> language.text("رد الحاسوب لا يطابق بيان اليوم المجمّد.", "The response does not match today's frozen manifest.")
    else -> null
}

@Composable
private fun BridgeQrScanner(modifier: Modifier, onDecoded: (String) -> Unit, onError: () -> Unit) {
    val language = LocalCovenantLanguage.current
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val decoded by rememberUpdatedState(onDecoded)
    val failed by rememberUpdatedState(onError)
    val view = remember(language) { PreviewView(context).apply { contentDescription = language.text("ماسح رمز الاقتران", "Pairing code scanner") } }
    DisposableEffect(owner, view) {
        val closed = AtomicBoolean(false)
        val main = ContextCompat.getMainExecutor(context)
        val executor = Executors.newSingleThreadExecutor()
        val future = ProcessCameraProvider.getInstance(context)
        val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        val reader = QRCodeReader()
        analysis.setAnalyzer(executor) { frame ->
            try {
                if (!closed.get()) {
                    val raw = readQr(reader, frame)
                    if (raw != null) main.execute {
                        if (closed.compareAndSet(false, true)) decoded(raw)
                    }
                }
            } finally {
                frame.close()
            }
        }
        future.addListener({
            if (!closed.get()) {
                try {
                    val provider = future.get()
                    val camera = if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA
                        else CameraSelector.DEFAULT_FRONT_CAMERA
                    provider.bindToLifecycle(owner, camera, preview, analysis)
                } catch (_: Exception) {
                    if (closed.compareAndSet(false, true)) failed()
                }
            }
        }, main)
        onDispose {
            closed.set(true)
            analysis.clearAnalyzer()
            if (future.isDone) runCatching { future.get().unbind(preview, analysis) }
            executor.shutdown()
        }
    }
    AndroidView(factory = { view }, modifier = modifier)
}

private fun readQr(reader: QRCodeReader, frame: ImageProxy): String? {
    val y = frame.planes.firstOrNull() ?: return null
    if (y.pixelStride != 1) return null
    val crop = frame.cropRect
    val width = crop.width()
    val height = crop.height()
    if (width <= 0 || height <= 0) return null
    val plane = y.buffer.duplicate()
    val origin = plane.position()
    val end = origin + (crop.bottom - 1).toLong() * y.rowStride + crop.right
    if (end > plane.limit()) return null
    val luma = ByteArray(width * height)
    for (row in 0 until height) {
        plane.position(origin + (row + crop.top) * y.rowStride + crop.left)
        plane.get(luma, row * width, width)
    }
    val source = PlanarYUVLuminanceSource(luma, width, height, 0, 0, width, height, false)
    return try { reader.decode(BinaryBitmap(HybridBinarizer(source))).text }
    catch (_: ReaderException) { null }
    finally { reader.reset(); luma.fill(0) }
}
