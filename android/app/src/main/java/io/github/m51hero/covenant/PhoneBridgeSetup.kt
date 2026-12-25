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
    onScanStarted: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by runtime.status.collectAsState()
    var scanning by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var zoneInput by remember { mutableStateOf(ZoneId.systemDefault().id) }
    var feedback by remember { mutableStateOf<String?>(null) }
    val cameraRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            onScanStarted()
            scanning = true
        } else feedback = "اسمح بالكاميرا لمسح رمز الاقتران."
    }
    LaunchedEffect(runtime) { runtime.refresh() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("الاقتران مع الحاسوب", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(status.endpoint ?: "لم يقترن هذا الهاتف بحاسوب بعد")
            Text(status.code.arabic())
            val zone = status.guard.zoneId?.let(ZoneId::of)
            if (zone != null) Text("المنطقة الزمنية المختارة: "+zone.id)
            status.guard.pendingZoneId?.let {
                Text("تغيير مجدول إلى $it. يطبّق بعد 12 ساعة مع الحفاظ على بيان اليوم.")
                OutlinedButton(onClick = { scope.launch { runtime.cancelZoneChange() } }, enabled = !busy) {
                    Text("إلغاء تغيير المنطقة")
                }
            }
            val expiry = status.guard.expiry
            if (zone != null && expiry != null) {
                val until = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)
                    .withZone(zone).format(Instant.ofEpochMilli(expiry))
                Text("إعفاء مسجّل حتى $until")
            }
            OutlinedTextField(
                value = zoneInput, onValueChange = { zoneInput = it.take(128) },
                label = { Text("منطقة IANA مثل Asia/Damascus") }, modifier = Modifier.fillMaxWidth(),
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                enabled = !busy,
            )
            OutlinedButton(onClick = {
                val zoneId = runCatching { ZoneId.of(zoneInput.trim()) }.getOrNull()
                if (zoneId == null || (zoneId.id !in ZoneId.getAvailableZoneIds() && zoneId.id != "UTC")) {
                    feedback = "أدخل معرّف منطقة IANA صالحًا."
                } else scope.launch {
                    feedback = null
                    runtime.selectZone(zoneId)
                }
            }, enabled = !busy) { Text("حفظ المنطقة الزمنية") }
            if (scanning) {
                BridgeQrScanner(
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                    onDecoded = { raw ->
                        scanning = false
                        busy = true
                        scope.launch {
                            try {
                                val result = runtime.pair(raw)
                                feedback = if (result == BridgeSyncCode.CONNECTED || result == BridgeSyncCode.SELECT_ZONE) {
                                    "تأكّد الاقتران. يمكنك طلب المزامنة الآن."
                                } else result.arabic()
                            } finally {
                                busy = false
                            }
                        }
                    },
                    onError = {
                        scanning = false
                        feedback = "تعذّر فتح الكاميرا لمسح رمز الاقتران."
                    },
                )
                OutlinedButton(onClick = { scanning = false }) { Text("إلغاء المسح") }
            } else {
                Button(onClick = {
                    feedback = null
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        onScanStarted()
                        scanning = true
                    } else cameraRequest.launch(Manifest.permission.CAMERA)
                }, enabled = !busy) { Text(if (status.paired) "مسح رمز لإعادة الاقتران" else "مسح رمز الاقتران") }
            }
            OutlinedButton(onClick = {
                feedback = null
                busy = true
                scope.launch {
                    try { runtime.poll() } finally { busy = false }
                }
            }, enabled = status.paired && zone != null && !busy && !scanning) { Text("مزامنة الآن") }
            feedback?.let { Text(it) }
            if (busy) Text("جارٍ الاتصال بالحاسوب…")
            status.events.take(3).mapNotNull(::bridgeEventText).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun BridgeSyncCode.arabic() = when (this) {
    BridgeSyncCode.UNPAIRED -> "امسح رمز الاقتران المعروض على Windows."
    BridgeSyncCode.SELECT_ZONE -> "اختر منطقة زمنية أولًا."
    BridgeSyncCode.CONNECTED -> "تم حفظ بيانات الاقتران."
    BridgeSyncCode.MANIFEST_RECEIVED -> "تم حفظ بيان اليوم والتحقق منه."
    BridgeSyncCode.MANIFEST_MISSING -> "لا يوجد بيان لليوم. تظل الحراسة دون إعفاء جديد."
    BridgeSyncCode.EXEMPT -> "تم التحقق من إنجاز جميع المهام المطلوبة."
    BridgeSyncCode.CLOCK_INCONSISTENT -> "الساعة غير متسقة. افحص توقيت الهاتف والحاسوب."
    BridgeSyncCode.MANIFEST_MISMATCH -> "رد الحاسوب لا يطابق بيان اليوم المجمّد."
    BridgeSyncCode.PEER_REJECTED -> "تعذّر التحقق من الرد أو رمز الاقتران."
    BridgeSyncCode.CONNECTION_FAILED -> "تعذّر الاتصال بالحاسوب. افحص الشبكة والرمز أو أعد الاقتران."
    BridgeSyncCode.STORAGE_FAILED -> "تعذّر حفظ حالة المزامنة. لم يُفعّل إعفاء جديد."
    BridgeSyncCode.ACK_PENDING -> "حُفظت حالة اليوم. ستُعاد محاولة إرسال الإقرار عند المزامنة التالية."
}

private fun bridgeEventText(kind: String) = when (kind) {
    "bridge_zone_selected" -> "حُفظت المنطقة الزمنية الأولى."
    "bridge_zone_change_scheduled" -> "جُدول تغيير المنطقة الزمنية."
    "bridge_zone_change_cancelled" -> "أُلغي تغيير المنطقة المجدول."
    "bridge_zone_change_applied" -> "طُبّق تغيير المنطقة المجدول."
    "bridge_system_timezone_changed" -> "تغيّرت منطقة النظام وأُلغي أي إعفاء نشط."
    "bridge_clock_jump", "bridge_clock_inconsistent" -> "سُجل اختلاف في الساعة."
    "bridge_reboot" -> "أُعيد تشغيل الهاتف وأُلغي أي إعفاء نشط."
    "bridge_exemption_granted" -> "سُجل منح إعفاء لهذا اليوم."
    "bridge_exemption_expired" -> "انتهى الإعفاء مع نهاية اليوم."
    "bridge_manifest_missing" -> "لا يوجد بيان حاسوب لهذا اليوم."
    "bridge_manifest_mismatch" -> "رد الحاسوب لا يطابق بيان اليوم المجمّد."
    else -> null
}

@Composable
private fun BridgeQrScanner(modifier: Modifier, onDecoded: (String) -> Unit, onError: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val decoded by rememberUpdatedState(onDecoded)
    val failed by rememberUpdatedState(onError)
    val view = remember { PreviewView(context).apply { contentDescription = "ماسح رمز الاقتران" } }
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
