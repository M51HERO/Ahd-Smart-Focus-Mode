package io.github.m51hero.covenant

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.LayoutDirection

@Composable
internal fun ModelLicenseNotices() {
    val l = LocalCovenantLanguage.current
    var selected by remember { mutableStateOf<String?>(null) }
    Text(l.text("مراجعة مصدر التدريب معلّقة. لا تستورد الأوزان قبل اعتماد التجربة. الحزمة لا تشمل النماذج افتراضيًا.",
        "Training provenance is under review. Wait for evaluation clearance before importing weights. Models are excluded by default."))
    Row {
        TextButton({ selected = "YuNet-MIT" }) { Text("YuNet · MIT") }
        TextButton({ selected = "SFace-Apache-2.0" }) { Text("SFace · Apache 2.0") }
    }
    selected?.let { name ->
        val assets = LocalContext.current.assets
        val notice = remember(name) { assets.open("model-licenses/$name.txt").bufferedReader().use { it.readText() } }
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(name) },
            text = {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(notice, Modifier.verticalScroll(rememberScrollState()))
                }
            },
            confirmButton = { TextButton({ selected = null }) { Text(l.text("إغلاق", "Close")) } },
        )
    }
}
