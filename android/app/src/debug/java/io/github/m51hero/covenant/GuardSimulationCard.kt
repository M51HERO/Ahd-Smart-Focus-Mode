package io.github.m51hero.covenant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

@Composable
internal fun GuardSimulationCard() {
    val language = LocalCovenantLanguage.current
    val title = language.text("محاكاة الحراسة دون قفل", "Guard simulation without locking")
    var open by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(language.text("تجربة الحراسة", "Try the guard"), style = MaterialTheme.typography.titleLarge)
            OutlinedButton(onClick = { open = true }) {
                Text(title)
            }
        }
    }
    if (open) {
        Dialog(onDismissRequest = { open = false }) {
            SimulationSession(title, language, exit = { open = false })
        }
    }
}

@Composable
private fun SimulationSession(title: String, language: CovenantLanguage, exit: () -> Unit) {
    val simulation = remember { GuardSimulation() }
    DisposableEffect(simulation) { onDispose { simulation.close() } }
    var state by remember { mutableStateOf(simulation.state) }
    fun update(action: GuardSimulation.() -> Unit) {
        simulation.action()
        state = simulation.state
    }

    val pending = state.phase == SimulationPhase.PENDING
    val exempt = state.phase == SimulationPhase.EXEMPT
    Surface(shape = MaterialTheme.shapes.extraLarge) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(
                language.text(
                    "نفترض حضور المالك باستمرار بعد فتح الجهاز افتراضيًا. لا تستخدم المحاكاة الكاميرا أو بيانات حقيقية ولا تقفل الجهاز.",
                    "Assume the owner stays present after a simulated unlock. No camera, real data or device locking.",
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                state.phase.description(language),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(language.text("الوقت الافتراضي", "Virtual time") + "  " + language.duration(state.elapsedMs))
            Text(language.text("الوقت المتبقي للتهدئة", "Cooldown left") + "  " + language.duration(state.cooldownRemainingMs))
            Text(
                language.text("الحضور", "Presence") + "  " + language.duration(state.presenceMs) +
                    language.text(" من ", " of ") + language.duration(state.presenceTargetMs),
            )
            Text(language.text("التوصيات المُسلّمة", "Recommendations delivered") + "  " + state.recommendations)
            Text(language.text("تقديم الوقت الافتراضي", "Advance virtual time"), style = MaterialTheme.typography.labelLarge)
            for (steps in listOf(listOf(200L, 1_000L), listOf(10_000L, 30_000L))) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (ms in steps) {
                        OutlinedButton(
                            onClick = { update { advance(ms) } },
                            enabled = !pending,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(8.dp),
                        ) { Text("\u200E+" + language.duration(ms)) }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().toggleable(exempt, role = Role.Switch) { enabled ->
                    update { setExempt(enabled) }
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    if (pending) language.text("تفعيل الإعفاء الافتراضي لإلغاء التوصية", "Enable simulated exemption to cancel the recommendation")
                    else language.text("إعفاء افتراضي", "Simulated exemption"),
                    Modifier.weight(1f),
                )
                Switch(checked = exempt, onCheckedChange = null)
            }
            Button(onClick = { update { deliver() } }, enabled = pending, modifier = Modifier.fillMaxWidth()) {
                Text(language.text("تسليم التوصية دون قفل", "Deliver recommendation without locking"))
            }
            OutlinedButton(onClick = { update { reset() } }, modifier = Modifier.fillMaxWidth()) {
                Text(language.text("إعادة ضبط المحاكاة", "Reset simulation"))
            }
            TextButton(onClick = exit, modifier = Modifier.fillMaxWidth()) {
                Text(language.text("إنهاء المحاكاة", "Exit simulation"))
            }
        }
    }
}

private fun CovenantLanguage.duration(ms: Long): String {
    val seconds = (ms / 1_000.0).toString().removeSuffix(".0")
    return seconds + text(" ث", " s")
}

private fun SimulationPhase.description(language: CovenantLanguage) = when (this) {
    SimulationPhase.COOLDOWN -> language.text("يبدأ رصد الحضور بعد التهدئة", "Waiting for cooldown to end")
    SimulationPhase.SAMPLING -> language.text("جارٍ رصد الحضور الافتراضي", "Checking simulated presence")
    SimulationPhase.PRESENT -> language.text("جارٍ احتساب مدة الحضور", "Measuring continuous presence")
    SimulationPhase.PENDING -> language.text("توقف الوقت لتسليم التوصية أو إلغائها", "Time paused. Deliver or cancel the recommendation.")
    SimulationPhase.DELIVERED -> language.text("سُلّمت التوصية دون قفل", "Recommendation delivered without locking")
    SimulationPhase.EXEMPT -> language.text("توقف الرصد بسبب الإعفاء الافتراضي", "Checks paused by simulated exemption")
    SimulationPhase.CLOSED -> language.text("انتهت المحاكاة", "Simulation ended")
}
