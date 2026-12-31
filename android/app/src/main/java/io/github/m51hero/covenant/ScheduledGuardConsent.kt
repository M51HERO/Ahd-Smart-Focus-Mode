package io.github.m51hero.covenant

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

internal fun CameraGuardState.message(language: CovenantLanguage) = when (this) {
    CameraGuardState.OFF -> language.text("النبضة والمزامنة فقط، دون كاميرا أو قفل تلقائي.", "Heartbeat and sync only. No camera or automatic locking.")
    CameraGuardState.PREPARING -> language.text("جارٍ تجهيز اختبار الكاميرا المجدول دون قفل.", "Preparing scheduled camera test. No locking.")
    CameraGuardState.PAUSED -> language.text("الاختبار المجدول ينتظر شروط الحماية. الكاميرا متوقفة.", "Scheduled test waiting for guard conditions. Camera off.")
    CameraGuardState.ANALYZING -> language.text("اختبار الحضور بالكاميرا الأمامية نشط، دون قفل.", "Front camera presence test active. No locking.")
    CameraGuardState.FAILED -> language.text("توقف الاختبار. تحقّق من الكاميرا والإشعارات والنموذجين وقالب المالك.", "Test stopped. Check camera, notifications, models and owner template.")
}

@Composable
internal fun ScheduledGuardConsent(
    running: Boolean, cameraReady: Boolean, scheduled: Boolean, enabled: Boolean, start: () -> Unit,
) {
    val language = LocalCovenantLanguage.current
    var confirming by remember { mutableStateOf(false) }
    when {
        running -> Text(language.text("أوقف خدمة النبضة أولًا لبدء اختبار الكاميرا المجدول.", "Stop the heartbeat service first to start the scheduled camera test."))
        !scheduled -> Text(language.text("حدّد ساعات الحماية أولًا لتجربة الكاميرا المجدولة.", "Set protection hours before testing the scheduled camera."))
        !cameraReady -> Text(language.text("اسمح بالكاميرا من المعاينة ثم أوقفها قبل الاختبار المجدول.", "Grant camera access in preview, then stop preview before the scheduled test."))
        else -> {
            OutlinedButton({ confirming = true }, Modifier.fillMaxWidth(), enabled = enabled) {
                Text(language.text("اختبار الكاميرا المجدول دون قفل", "Scheduled camera test without locking"))
            }
            if (confirming && enabled) AlertDialog(
                onDismissRequest = { confirming = false },
                title = { Text(language.text("بدء اختبار الحضور المجدول؟", "Start scheduled presence testing?")) },
                text = { Text(language.text(
                    "ستعمل الكاميرا الأمامية حتى خارج التطبيق خلال ساعات الحماية ما دام الهاتف مفتوحًا، بعد التهدئة ودون إعفاء. لا تُحفظ الصور ولا يُقفل الهاتف. شغّل الاختبار فقط بعد اعتماد حقوق النموذجين. أوقفه من الإشعار أو من الحراسة.",
                    "The front camera can run outside the app during protection hours while unlocked, after cooldown and without an exemption. No photos are saved and the phone will not lock. Start only with approved models. Stop from the notification or Guard.")) },
                confirmButton = { TextButton({ confirming = false; start() }) { Text(language.text("بدء الاختبار", "Start test")) } },
                dismissButton = { TextButton({ confirming = false }) { Text(language.text("إلغاء", "Cancel")) } },
            )
        }
    }
}
