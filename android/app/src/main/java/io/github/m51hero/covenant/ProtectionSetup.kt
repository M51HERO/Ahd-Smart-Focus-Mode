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
    val language = LocalCovenantLanguage.current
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
            Text(language.text("ساعات الحماية والاستثناءات", "Protection hours and exceptions"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(language.text("ينظّم الجدول اختبار الحضور. لا يبدأ اختبار الكاميرا المجدول إلا بطلبك، ولن يقفل الهاتف.", "The schedule controls presence tests. Scheduled camera testing requires your explicit start and never locks the phone."))
            if (status.code == BridgeSyncCode.STORAGE_FAILED) {
                Text(language.text("تعذّر الوصول إلى الإعدادات. أعد المحاولة.", "Could not read the settings. Try again."))
                return@Column
            }
            val zone = status.guard.zoneId?.let(ZoneId::of)
            if (zone == null) {
                Text(language.text("احفظ المنطقة الزمنية في قسم الاقتران أولًا. لا يلزم ربط الحاسوب لضبط الجدول.", "Save your time zone in Pairing first. You can set the schedule without pairing."))
                return@Column
            }
            val dateTime = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withLocale(language.locale).withZone(zone)
            val today = now.atZone(zone).toLocalDate()
            val tomorrow = today.plusDays(1)
            val proposed = schedule.pendingHours ?: schedule.hours
            var start by rememberSaveable(proposed) { mutableStateOf(proposed?.let { ProtectionHours.format(it.start) } ?: "") }
            var end by rememberSaveable(proposed) { mutableStateOf(proposed?.let { ProtectionHours.format(it.end) } ?: "") }
            Text(zone.id + " · " + dateTime.format(now))
            Text(language.text("الجدول الحالي: ", "Current schedule: ") + (schedule.hours?.label(language == CovenantLanguage.ARABIC) ?: language.text("غير مفعّل", "Off")))
            if (today in schedule.exceptions) Text(language.text("اليوم مستثنى حتى منتصف الليل.", "Today is exempt until midnight."))
            else if (schedule.protects(now, zone)) Text(language.text("أنت الآن ضمن ساعات الحماية.", "You are within protection hours."))
            schedule.hoursDue?.let { due ->
                val label = if (schedule.disabling) language.text("تعطيل الجدول", "Disable the schedule") else schedule.pendingHours?.label(language == CovenantLanguage.ARABIC).orEmpty()
                Text(language.text("تغيير معلّق: ", "Pending change: ") + label + language.text("، اعتبارًا من ", ", effective ") + dateTime.format(Instant.ofEpochMilli(due)))
                OutlinedButton({ submit { runtime.cancelSetting(hours = true) } }, enabled = !busy) { Text(language.text("إلغاء تغيير الساعات", "Cancel hours change")) }
            }
            Text(language.text("استخدم صيغة 24 ساعة مثل ٠٨:٣٠. تساوي الوقتين يعني طوال اليوم. تقصير الساعات أو التعطيل ينتظر 12 ساعة.", "Use 24-hour time, for example 08:30. Equal times cover the full day. Shortening or disabling the schedule takes 12 hours."))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(start, { start = it.take(5); invalidTime = false }, Modifier.weight(1f),
                    label = { Text(language.text("البداية", "Start")) }, enabled = !busy, singleLine = true, isError = invalidTime)
                OutlinedTextField(end, { end = it.take(5); invalidTime = false }, Modifier.weight(1f),
                    label = { Text(language.text("النهاية", "End")) }, enabled = !busy, singleLine = true, isError = invalidTime)
            }
            if (invalidTime) Text(language.text("أدخل وقتين صالحين بين 00:00 و23:59.", "Enter two valid times between 00:00 and 23:59."), color = MaterialTheme.colorScheme.error)
            Button({
                val hours = runCatching { ProtectionHours(ProtectionHours.parse(start), ProtectionHours.parse(end)) }.getOrNull()
                invalidTime = hours == null
                if (hours != null) submit { runtime.changeHours(hours) }
            }, enabled = !busy) { Text(language.text("حفظ ساعات الحماية", "Save protection hours")) }
            if (schedule.hours != null && !schedule.disabling) {
                OutlinedButton({ submit { runtime.changeHours(null) } }, enabled = !busy) { Text(language.text("طلب تعطيل الجدول بعد 12 ساعة", "Disable schedule after 12 hours")) }
            }
            Text(language.text("أيام الاستثناء", "Exception days"), style = MaterialTheme.typography.titleMedium)
            val month = YearMonth.from(tomorrow)
            val used = schedule.exceptions.count { YearMonth.from(it) == month }
            Text(language.text("الحصة الشهرية الحالية: ", "Current monthly allowance: ")+schedule.quota+language.text(" من 5. المحجوز لشهر ", " of 5. Booked for ")+month+": "+used)
            Text(language.text("تُطبّق زيادة الحصة بعد 12 ساعة، ويُطبّق خفضها فورًا. يُحجز الغد قبل بدايته بـ12 ساعة على الأقل.", "Increases take effect after 12 hours. Decreases take effect immediately. Book tomorrow at least 12 hours before it starts."))
            schedule.quotaDue?.let { due ->
                Text(language.text("الحصة المعلّقة: ", "Pending allowance: ")+schedule.pendingQuota+language.text("، اعتبارًا من ", ", effective ")+dateTime.format(Instant.ofEpochMilli(due)))
                OutlinedButton({ submit { runtime.cancelSetting(hours = false) } }, enabled = !busy) { Text(language.text("إلغاء زيادة الحصة", "Cancel allowance increase")) }
            }
            val proposedQuota = schedule.pendingQuota ?: schedule.quota
            var quota by rememberSaveable(proposedQuota) { mutableStateOf(proposedQuota) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ quota-- }, enabled = !busy && quota > 0) { Text(language.text("إنقاص", "Decrease")) }
                OutlinedButton({ quota++ }, enabled = !busy && quota < ProtectionSchedule.MAX_QUOTA) { Text(language.text("زيادة", "Increase")) }
            }
            Button({ submit { runtime.changeQuota(quota) } }, enabled = !busy && quota != proposedQuota) { Text(language.text("حفظ الحصة ($quota)", "Save allowance ($quota)")) }
            if (tomorrow in schedule.exceptions) Text(language.text("حُجز الغد يوم استثناء: $tomorrow", "Tomorrow was booked as an exception: $tomorrow"))
            else Button({ submit { runtime.bookTomorrow() } }, enabled = !busy && schedule.canBookTomorrow(now, zone)) {
                Text(language.text("استثناء الغد $tomorrow", "Book tomorrow as an exception ($tomorrow)"))
            }
            Text(language.text("توقيت اختبار الحضور", "Presence test timing"), style = MaterialTheme.typography.titleMedium)
            Text(language.text("التقصير فوري. يمكنك إلغاء الإطالة قبل مرور 12 ساعة. لا يؤدي الاختبار إلى قفل الهاتف.",
                "Shorter times apply immediately. You can cancel an increase during the 12-hour delay. The test never locks the phone."))
            for (timer in GuardianTimer.entries) {
                TimerEditor(timer, schedule.timer(timer), dateTime, !busy,
                    save = { seconds -> submit { runtime.changeTimer(timer, seconds) } },
                    cancel = { submit { runtime.cancelTimer(timer) } })
            }
            when (status.events.firstOrNull()) {
                "cooldown_rejected", "presence_rejected", "quota_rejected", "hours_rejected" -> Text(language.text("تعذّر التحقق من توقيت التغيير. بقيت الإعدادات كما هي.", "Could not verify the timing of the change. The settings are unchanged."))
                "exception_rejected" -> Text(language.text("لم يُحجز الغد. تحقّق من التوقيت والحصة المتاحة.", "Tomorrow was not booked. Check the timing and remaining allowance."))
            }
        }
    }
}

@Composable
private fun TimerEditor(
    timer: GuardianTimer, setting: TimerSetting, dateTime: DateTimeFormatter, enabled: Boolean,
    save: (Int) -> Unit, cancel: () -> Unit,
) {
    val language = LocalCovenantLanguage.current
    val label = when (timer) {
        GuardianTimer.COOLDOWN -> language.text("التهدئة بعد فتح الهاتف", "Cooldown after unlock")
        GuardianTimer.PRESENCE -> language.text("الحضور قبل توصية القفل", "Presence before a lock recommendation")
    }
    val proposed = setting.pending ?: setting.active
    var seconds by rememberSaveable(timer, proposed) { mutableStateOf(proposed) }
    Text(language.text("$label: ${setting.active} ثانية", "$label: ${setting.active} seconds"), fontWeight = FontWeight.Bold)
    setting.due?.let {
        val due = dateTime.format(Instant.ofEpochMilli(it))
        Text(language.text("المعلّق: $proposed ثانية، بدءًا من $due على أقرب تقدير.",
            "Pending: $proposed seconds, no earlier than $due."))
        OutlinedButton(cancel, enabled = enabled) { Text(language.text("إلغاء تغيير المدة", "Cancel timing change")) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ seconds -= 5 }, enabled = enabled && timer.accepts(seconds - 5)) {
            Text(language.text("أقل بـ5 ثوانٍ", "5 s shorter"))
        }
        OutlinedButton({ seconds += 5 }, enabled = enabled && timer.accepts(seconds + 5)) {
            Text(language.text("أطول بـ5 ثوانٍ", "5 s longer"))
        }
    }
    Button({ save(seconds) }, enabled = enabled && seconds != proposed) {
        Text(if (seconds > setting.active) language.text("طلب $seconds ثانية بعد 12 ساعة", "Request $seconds s after 12 hours")
            else language.text("حفظ $seconds ثانية الآن", "Save $seconds s now"))
    }
}
