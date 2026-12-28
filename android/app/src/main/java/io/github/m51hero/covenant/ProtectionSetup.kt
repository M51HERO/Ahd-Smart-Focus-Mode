package io.github.m51hero.covenant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun ProtectionSetup(runtime: PhoneBridgeRuntime) {
    val status by runtime.status.collectAsState()
    val schedule = status.guard.schedule
    val scope = rememberCoroutineScope()
    var now by remember { mutableStateOf(Instant.now()) }
    var busy by remember { mutableStateOf(false) }
    var invalidTime by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(runtime) {
        while (true) {
            runtime.refresh()
            now = Instant.now()
            delay(60_000L - now.toEpochMilli() % 60_000L)
        }
    }
    fun submit(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { action() } finally {
                busy = false
                now = Instant.now()
            }
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("ساعات الحماية والاستثناءات", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("ينظّم الجدول اختبار الحضور المرئي فقط. لن يشغّل الكاميرا أو يقفل الهاتف تلقائيًا.")
            if (status.code == BridgeSyncCode.STORAGE_FAILED) {
                Text("تعذّر الوصول إلى الإعدادات. أعد المحاولة.")
                return@Column
            }
            val zone = status.guard.zoneId?.let(ZoneId::of)
            if (zone == null) {
                Text("احفظ المنطقة الزمنية في قسم الاقتران أولًا. لا يلزم ربط الحاسوب لضبط الجدول.")
                return@Column
            }
            val dateTime = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withZone(zone)
            val today = now.atZone(zone).toLocalDate()
            val tomorrow = today.plusDays(1)
            val proposed = schedule.pendingHours ?: schedule.hours
            var start by rememberSaveable(proposed) { mutableStateOf(proposed?.let { ProtectionHours.format(it.start) } ?: "") }
            var end by rememberSaveable(proposed) { mutableStateOf(proposed?.let { ProtectionHours.format(it.end) } ?: "") }
            Text(zone.id + " · " + dateTime.format(now))
            Text("الجدول الحالي: " + (schedule.hours?.label() ?: "غير مفعّل"))
            if (today in schedule.exceptions) Text("اليوم مستثنى حتى منتصف الليل.")
            else if (schedule.protects(now, zone)) Text("أنت الآن ضمن ساعات الحماية.")
            schedule.hoursDue?.let { due ->
                val label = if (schedule.disabling) "تعطيل الجدول" else schedule.pendingHours?.label().orEmpty()
                Text("تغيير معلّق: " + label + "، اعتبارًا من " + dateTime.format(Instant.ofEpochMilli(due)))
                OutlinedButton({ submit { runtime.cancelSetting(hours = true) } }, enabled = !busy) { Text("إلغاء تغيير الساعات") }
            }
            Text("استخدم صيغة 24 ساعة مثل ٠٨:٣٠. تساوي الوقتين يعني طوال اليوم. تقصير الساعات أو التعطيل ينتظر 12 ساعة.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(start, { start = it.take(5); invalidTime = false }, Modifier.weight(1f),
                    label = { Text("البداية") }, enabled = !busy, singleLine = true, isError = invalidTime)
                OutlinedTextField(end, { end = it.take(5); invalidTime = false }, Modifier.weight(1f),
                    label = { Text("النهاية") }, enabled = !busy, singleLine = true, isError = invalidTime)
            }
            if (invalidTime) Text("أدخل وقتين صالحين بين 00:00 و23:59.", color = MaterialTheme.colorScheme.error)
            Button({
                val hours = runCatching { ProtectionHours(ProtectionHours.parse(start), ProtectionHours.parse(end)) }.getOrNull()
                invalidTime = hours == null
                if (hours != null) submit { runtime.changeHours(hours) }
            }, enabled = !busy) { Text("حفظ ساعات الحماية") }
            if (schedule.hours != null && !schedule.disabling) {
                OutlinedButton({ submit { runtime.changeHours(null) } }, enabled = !busy) { Text("طلب تعطيل الجدول بعد 12 ساعة") }
            }
            Text("أيام الاستثناء", style = MaterialTheme.typography.titleMedium)
            val month = YearMonth.from(tomorrow)
            val used = schedule.exceptions.count { YearMonth.from(it) == month }
            Text("الحصة الشهرية الحالية: "+schedule.quota+" من 5. المحجوز لشهر "+month+": "+used)
            Text("تُطبّق زيادة الحصة بعد 12 ساعة، ويُطبّق خفضها فورًا. يُحجز الغد قبل بدايته بـ12 ساعة على الأقل.")
            schedule.quotaDue?.let { due ->
                Text("الحصة المعلّقة: "+schedule.pendingQuota+"، اعتبارًا من "+dateTime.format(Instant.ofEpochMilli(due)))
                OutlinedButton({ submit { runtime.cancelSetting(hours = false) } }, enabled = !busy) { Text("إلغاء زيادة الحصة") }
            }
            val proposedQuota = schedule.pendingQuota ?: schedule.quota
            var quota by rememberSaveable(proposedQuota) { mutableStateOf(proposedQuota) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ quota-- }, enabled = !busy && quota > 0) { Text("إنقاص") }
                OutlinedButton({ quota++ }, enabled = !busy && quota < ProtectionSchedule.MAX_QUOTA) { Text("زيادة") }
            }
            Button({ submit { runtime.changeQuota(quota) } }, enabled = !busy && quota != proposedQuota) { Text("حفظ الحصة ($quota)") }
            if (tomorrow in schedule.exceptions) Text("حُجز الغد يوم استثناء: $tomorrow")
            else Button({ submit { runtime.bookTomorrow() } }, enabled = !busy && schedule.canBookTomorrow(now, zone)) {
                Text("استثناء الغد $tomorrow")
            }
            when (status.events.firstOrNull()) {
                "quota_rejected", "hours_rejected" -> Text("تعذّر التحقق من توقيت التغيير. بقيت الإعدادات كما هي.")
                "exception_rejected" -> Text("لم يُحجز الغد. تحقّق من التوقيت والحصة المتاحة.")
            }
        }
    }
}
