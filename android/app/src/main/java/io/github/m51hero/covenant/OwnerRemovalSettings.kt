package io.github.m51hero.covenant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.delay

@Composable
internal fun OwnerRemovalSettings(status: RemovalStatus?, busy: Boolean, change: (RemovalAction) -> Unit) {
    val language = LocalCovenantLanguage.current
    var confirming by remember(status) { mutableStateOf(false) }
    LaunchedEffect(status, busy) {
        while (status is RemovalStatus.Waiting && !busy) {
            delay((status.dueMs - System.currentTimeMillis()).coerceIn(1000L, 60_000L))
            change(RemovalAction.CHECK)
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(language.text("قالب المالك", "Owner template"), style = MaterialTheme.typography.titleMedium)
            when (status) {
                null -> Text(language.text("جارٍ التحقق…", "Checking…"))
                RemovalStatus.NONE -> {
                    Text(language.text("يظل القالب صالحًا حتى تؤكد حذفه بعد 12 ساعة. يمكنك إلغاء الطلب قبل التأكيد.",
                        "The template stays active until you confirm deletion after 12 hours. You can cancel before confirming."))
                    OutlinedButton({ change(RemovalAction.REQUEST) }, enabled = !busy) {
                        Text(language.text("طلب حذف القالب", "Request template deletion"))
                    }
                }
                is RemovalStatus.Waiting -> {
                    val zone = ZoneId.systemDefault()
                    val due = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)
                        .withLocale(language.locale).withZone(zone).format(Instant.ofEpochMilli(status.dueMs))
                    Text(language.text("يمكنك تأكيد الحذف بدءًا من $due بتوقيت ${zone.id}. لن يُحذف القالب تلقائيًا.",
                        "Confirm deletion from $due in ${zone.id}. The template will stay active until then and will require your confirmation."))
                    Text(language.text("تبدأ مهلة 12 ساعة من جديد عند إعادة التشغيل أو حدوث قفزة في الساعة.",
                        "A reboot or a clock jump restarts the 12-hour delay."))
                }
                RemovalStatus.READY -> OutlinedButton({ confirming = true }, enabled = !busy) {
                    Text(language.text("حذف القالب الآن", "Delete template now"))
                }
                RemovalStatus.DELETED -> Text(language.text("حُذف القالب. يمكنك تسجيل المالك من تبويب الحراسة.",
                    "Template deleted. You can enroll again from Guard."))
                RemovalStatus.ERROR, RemovalStatus.UNAVAILABLE -> {
                    Text(if (status == RemovalStatus.ERROR) language.text("تعذّر حفظ التغيير.", "Could not save the change.")
                        else language.text("تعذّر التحقق من وقت التشغيل. الحذف متوقف.", "Cannot verify device uptime. Deletion is paused."))
                    OutlinedButton({ change(RemovalAction.CHECK) }, enabled = !busy) { Text(language.text("إعادة التحقق", "Check again")) }
                }
            }
            if (status is RemovalStatus.Waiting || status == RemovalStatus.READY || status == RemovalStatus.UNAVAILABLE || status == RemovalStatus.ERROR) {
                OutlinedButton({ change(RemovalAction.CANCEL) }, enabled = !busy) {
                    Text(language.text("إلغاء طلب الحذف", "Cancel deletion request"))
                }
            }
        }
    }
    if (confirming && status == RemovalStatus.READY) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(language.text("حذف قالب المالك نهائيًا؟", "Permanently delete the owner template?")) },
        text = { Text(language.text("ستحتاج إلى تسجيل 12 عينة جديدة للتحقق من الهوية.", "You will need 12 new samples to verify your identity again.")) },
        confirmButton = { TextButton({ confirming = false; change(RemovalAction.CONFIRM) }, enabled = !busy) {
            Text(language.text("تأكيد الحذف", "Confirm deletion"))
        } },
        dismissButton = { TextButton({ confirming = false }) { Text(language.text("رجوع", "Back")) } },
    )
}
