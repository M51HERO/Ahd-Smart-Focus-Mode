package io.github.m51hero.covenant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale

private fun StudyCondition.label(l: CovenantLanguage) = when (this) {
    StudyCondition.NORMAL -> l.text("إضاءة عادية", "Normal light")
    StudyCondition.DIM -> l.text("إضاءة خافتة", "Dim light")
    StudyCondition.BACKLIT -> l.text("إضاءة خلفية", "Backlight")
    StudyCondition.ANGLE -> l.text("زاوية جانبية", "Side angle")
    StudyCondition.DISTANCE -> l.text("مسافة أبعد", "Farther away")
}

private fun StudySubject.label(l: CovenantLanguage) = when (this) {
    StudySubject.OWNER -> l.text("المالك", "Owner")
    StudySubject.GUEST_1 -> l.text("المشارك 1", "Guest 1")
    StudySubject.GUEST_2 -> l.text("المشارك 2", "Guest 2")
}

@Composable
private fun <T> Choice(label: String, options: List<T>, enabled: Boolean, title: (T) -> String, select: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ expanded = true }, enabled = enabled) { Text(label) }
        DropdownMenu(expanded && enabled, { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(title(option)) }, onClick = { expanded = false; select(option) })
            }
        }
    }
}

/** Deliberately not saveable. Leaving the preview discards the entire study. */
@Composable
internal fun ThresholdPanel(busy: Boolean, capture: ((FaceVerification) -> Unit) -> Unit) {
    val l = LocalCovenantLanguage.current
    var active by remember { mutableStateOf(false) }
    if (!active) {
        OutlinedButton({ active = true }, Modifier.fillMaxWidth(), enabled = !busy) {
            Text(l.text("معايرة عتبة التعرّف", "Calibrate recognition threshold"))
        }
        return
    }
    var study by remember { mutableStateOf(ThresholdStudy()) }
    var subject by remember { mutableStateOf(StudySubject.OWNER) }
    var condition by remember { mutableStateOf(StudyCondition.NORMAL) }
    var showResults by remember { mutableStateOf(false) }
    var close by remember { mutableStateOf(false) }
    Text(study.candidate?.let { l.text("تحقق مستقل عند $it", "Independent validation at $it") }
        ?: l.text("مقارنة العتبات", "Compare thresholds"), style = MaterialTheme.typography.titleMedium)
    Text(l.text("بعد اعتماد الحقوق وموافقة المشارك، حدّد من أمام الكاميرا قبل كل لقطة. تُمسح الأعداد عند إغلاق المعاينة. لن تتغيّر عتبة التطبيق.",
        "Only with model clearance and participant consent. Label each capture first. Closing preview clears counts. The app threshold stays unchanged."))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Choice(subject.label(l), StudySubject.entries, !busy, { it.label(l) }) { subject = it }
        Choice(condition.label(l), StudyCondition.entries, !busy, { it.label(l) }) { condition = it }
    }
    val count = study.counts(ThresholdStudy.BASELINE, subject, condition)
    Text(l.text("لهذا الشخص في هذا الظرف • مكتمل "+count.measured+" • تعذّر "+count.unknown,
        "Selected group • measured "+count.measured+" • unverified "+count.unknown))
    Button({
        val group = subject
        val setting = condition
        capture { study = study.record(setting, group, it) }
    }, Modifier.fillMaxWidth(), enabled = !busy) {
        Text(l.text("لقطة معايرة • ", "Calibration capture • ") + subject.label(l))
    }
    Row {
        TextButton({ showResults = true }, enabled = !busy) { Text(l.text("عرض النتائج", "View results")) }
        TextButton({ close = true }, enabled = !busy) { Text(l.text("مسح وإنهاء", "Clear and end")) }
    }
    if (showResults) StudyResults(study, { showResults = false }) {
        study = study.validateAt(it)
        showResults = false
    }
    if (close) AlertDialog(
        onDismissRequest = { close = false },
        title = { Text(l.text("مسح أعداد المعايرة؟", "Clear calibration counts?")) },
        text = { Text(l.text("سيبقى قالب المالك محفوظًا.", "The enrolled template will be kept.")) },
        confirmButton = { TextButton({ active = false }) { Text(l.text("مسح", "Clear")) } },
        dismissButton = { TextButton({ close = false }) { Text(l.text("إلغاء", "Cancel")) } },
    )
}

private fun ErrorCount.summary(): String {
    val range = wilson95() ?: return "—"
    return "%d/%d   %.1f%%   [%.1f–%.1f%%]".format(Locale.ROOT,
        errors, measured, 100.0 * errors / measured, 100 * range.start, 100 * range.endInclusive)
}

@Composable
private fun StudyResults(study: ThresholdStudy, dismiss: () -> Unit, validate: (Float) -> Unit) {
    val l = LocalCovenantLanguage.current
    var filter by remember { mutableStateOf<StudyCondition?>(null) }
    var selected by remember { mutableStateOf<Float?>(null) }
    fun label(c: StudyCondition?) = c?.label(l) ?: l.text("كل الظروف", "All conditions")
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(l.text("أخطاء المقارنة اليدوية", "Manual comparison errors")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice(label(filter), listOf(null) + StudyCondition.entries, true, ::label) { filter = it }
                Text(l.text("المكتمل / المتعذّر لكل شخص", "Measured / unverified per person"))
                for (subject in StudySubject.entries) {
                    val counts = study.counts(ThresholdStudy.BASELINE, subject, filter)
                    Text(subject.label(l) + "   " + counts.measured + " / " + counts.unknown)
                }
                Text(l.text("الأخطاء من المقارنات المكتملة. فاصل ويلسون 95٪ تقريبي وقد يتأثر بتكرار الشخص. قبول وجه آخر لا يعني وقوع قفل.",
                    "Errors per completed comparison. Approximate 95% Wilson intervals assume independent trials. Repeated subjects can skew them. A false match is not a lock."))
                for (threshold in study.thresholds) {
                    val owner = study.counts(threshold, StudySubject.OWNER, filter)
                    val guests = study.counts(threshold, StudySubject.GUEST_1, filter) + study.counts(threshold, StudySubject.GUEST_2, filter)
                    Text(threshold.toString() + if (threshold == ThresholdStudy.BASELINE) l.text(" • الحالية", " • current") else "",
                        style = MaterialTheme.typography.titleMedium)
                    Text(l.text("رفض المالك  ", "False rejection  ") + owner.summary())
                    Text(l.text("قبول غير المالك  ", "False match  ") + guests.summary())
                }
                if (study.candidate == null) {
                    Text(l.text("دوّن النتائج قبل التحقق. يلزم قياس مكتمل لكل شخص. سيبدأ التحقق بعدّادات فارغة ولن يمكنك تبديل العتبة خلاله.",
                        "Note the results first. Measure each person at least once. Validation clears counts and fixes one candidate for new captures."))
                    Choice(selected?.toString() ?: l.text("اختر عتبة للتحقق", "Choose validation threshold"),
                        study.thresholds, study.canValidate, { l.text("عتبة ", "Threshold ") + it }) { selected = it }
                }
            }
        },
        confirmButton = { selected?.let { TextButton({ validate(it) }) { Text(l.text("مسح وبدء التحقق", "Clear and validate")) } } },
        dismissButton = { TextButton(dismiss) { Text(l.text("رجوع", "Back")) } },
    )
}
