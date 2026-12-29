package io.github.m51hero.covenant

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.LocalContentColor
import java.util.Locale

internal enum class CovenantLanguage(val locale: Locale) {
    ARABIC(Locale.forLanguageTag("ar")), ENGLISH(Locale.ENGLISH);

    fun text(arabic: String, english: String): String = if (this == ARABIC) arabic else english
}

internal enum class CovenantAppearance {
    SYSTEM, LIGHT, DARK;

    fun usesDarkColors(systemIsDark: Boolean) = when (this) {
        SYSTEM -> systemIsDark
        LIGHT -> false
        DARK -> true
    }

    fun label(language: CovenantLanguage) = when (this) {
        SYSTEM -> language.text("اتباع النظام", "Follow system")
        LIGHT -> language.text("فاتح", "Light")
        DARK -> language.text("داكن", "Dark")
    }
}

internal enum class CovenantTab {
    GUARD, PLAN, HISTORY, SETTINGS;

    fun label(language: CovenantLanguage) = when (this) {
        GUARD -> language.text("الحراسة", "Guard")
        PLAN -> language.text("الخطة", "Plan")
        HISTORY -> language.text("السجل", "History")
        SETTINGS -> language.text("الإعدادات", "Settings")
    }
}

internal val LocalCovenantLanguage = staticCompositionLocalOf { CovenantLanguage.ARABIC }

private val covenantLight = lightColorScheme(
    primary = Color(0xFF1D5A4A), onPrimary = Color.White,
    primaryContainer = Color(0xFFB9EBD9), onPrimaryContainer = Color(0xFF07382A),
    secondaryContainer = Color(0xFFD7ECE1), onSecondaryContainer = Color(0xFF16251D),
    background = Color(0xFFF7FAF8), onBackground = Color(0xFF16251D),
    surface = Color.White, onSurface = Color(0xFF16251D),
    surfaceVariant = Color(0xFFE1EBE5), onSurfaceVariant = Color(0xFF48594E),
    surfaceContainer = Color(0xFFEAF2ED), surfaceContainerHigh = Color(0xFFE5EDE8),
    error = Color(0xFFA7222A),
)

private val covenantDark = darkColorScheme(
    primary = Color(0xFFA0D3BD), onPrimary = Color(0xFF07382A),
    primaryContainer = Color(0xFF194D3E), onPrimaryContainer = Color(0xFFB9EBD9),
    secondaryContainer = Color(0xFF294A3C), onSecondaryContainer = Color(0xFFE2ECE5),
    background = Color(0xFF111713), onBackground = Color(0xFFE2ECE5),
    surface = Color(0xFF1B231E), onSurface = Color(0xFFE2ECE5),
    surfaceVariant = Color(0xFF39483F), onSurfaceVariant = Color(0xFFB5C6BB),
    surfaceContainer = Color(0xFF212C25), surfaceContainerHigh = Color(0xFF29362E),
    error = Color(0xFFFFB3B8),
)

@Composable
internal fun CovenantTheme(language: CovenantLanguage, appearance: CovenantAppearance, content: @Composable () -> Unit) {
    val scheme = if (appearance.usesDarkColors(isSystemInDarkTheme())) covenantDark else covenantLight
    CompositionLocalProvider(
        LocalCovenantLanguage provides language,
        LocalLayoutDirection provides if (language == CovenantLanguage.ARABIC) LayoutDirection.Rtl else LayoutDirection.Ltr,
    ) { MaterialTheme(colorScheme = scheme, content = content) }
}

@Composable
internal fun DisplaySettings(
    language: CovenantLanguage, appearance: CovenantAppearance,
    setLanguage: (CovenantLanguage) -> Unit, setAppearance: (CovenantAppearance) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(language.text("اللغة والمظهر", "Language and appearance"), style = MaterialTheme.typography.titleLarge)
            Text(language.text("اللغة", "Language"), style = MaterialTheme.typography.titleMedium)
            Column(Modifier.selectableGroup()) {
                PreferenceChoice("العربية", language == CovenantLanguage.ARABIC) { setLanguage(CovenantLanguage.ARABIC) }
                PreferenceChoice("English", language == CovenantLanguage.ENGLISH) { setLanguage(CovenantLanguage.ENGLISH) }
            }
            Text(language.text("المظهر", "Appearance"), style = MaterialTheme.typography.titleMedium)
            Column(Modifier.selectableGroup()) {
                for (choice in CovenantAppearance.entries) {
                    PreferenceChoice(choice.label(language), choice == appearance) { setAppearance(choice) }
                }
            }
        }
    }
}

@Composable
private fun PreferenceChoice(label: String, selected: Boolean, select: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = select).padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null)
        Text(label)
    }
}

@Composable
internal fun CovenantTabIcon(tab: CovenantTab) {
    val tint = LocalContentColor.current
    Canvas(Modifier.size(22.dp)) {
        val unit = size.width / 24f
        fun pt(x: Float, y: Float) = Offset(x * unit, y * unit)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(tint, pt(x1, y1), pt(x2, y2), 1.7f * unit, StrokeCap.Round)
        when (tab) {
            CovenantTab.GUARD -> {
                val shield = Path().apply {
                    moveTo(12f * unit, 2f * unit)
                    lineTo(21f * unit, 6f * unit)
                    lineTo(21f * unit, 12f * unit)
                    quadraticTo(21f * unit, 18f * unit, 12f * unit, 22f * unit)
                    quadraticTo(3f * unit, 18f * unit, 3f * unit, 12f * unit)
                    lineTo(3f * unit, 6f * unit)
                    close()
                }
                drawPath(shield, tint, style = Stroke(1.7f * unit))
                line(8f, 12f, 11f, 15f)
                line(11f, 15f, 16f, 9f)
            }
            CovenantTab.PLAN -> for (y in listOf(5f, 12f, 19f)) {
                drawCircle(tint, 1.4f * unit, pt(4f, y))
                line(9f, y, 21f, y)
            }
            CovenantTab.HISTORY -> {
                drawCircle(tint, 9f * unit, pt(12f, 12f), style = Stroke(1.7f * unit))
                line(12f, 6f, 12f, 12f)
                line(12f, 12f, 16f, 14f)
            }
            CovenantTab.SETTINGS -> for ((y, knob) in listOf(5f to 9f, 12f to 16f, 19f to 12f)) {
                line(3f, y, knob - 3f, y)
                line(knob + 3f, y, 21f, y)
                drawCircle(tint, 2.4f * unit, pt(knob, y), style = Stroke(1.7f * unit))
            }
        }
    }
}
