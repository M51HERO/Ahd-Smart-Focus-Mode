package io.github.m51hero.covenant

import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import org.junit.Rule
import org.junit.Test

class GuardSimulationCardTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun exemptionCancelsPendingRecommendationAndResetAndReopenStartFresh() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    CovenantTheme(CovenantLanguage.ARABIC, CovenantAppearance.LIGHT) {
                        GuardSimulationCard()
                    }
                }
            }
            val title = "محاكاة الحراسة دون قفل"
            val advance = "\u200E+30 ث"
            val deliver = "تسليم التوصية دون قفل"
            val pending = "توقف الوقت لتسليم التوصية أو إلغائها"
            val noneDelivered = "التوصيات المُسلّمة  0"
            fun tap(label: String) = compose.onNodeWithText(label).performScrollTo().performClick()
            fun assertFreshSession() {
                compose.onNode(isDialog()).assertExists()
                compose.onNodeWithText("يبدأ رصد الحضور بعد التهدئة").assertExists()
                compose.onNodeWithText("الوقت الافتراضي  0 ث").assertExists()
                compose.onNodeWithText("الوقت المتبقي للتهدئة  30 ث").assertExists()
                compose.onNodeWithText("الحضور  0 ث من 20 ث").assertExists()
                compose.onNodeWithText(noneDelivered).assertExists()
                compose.onNodeWithText("إعفاء افتراضي").assertIsOff()
                compose.onNodeWithText(deliver).assertIsNotEnabled()
            }

            compose.onNodeWithText(title).performClick()
            assertFreshSession()
            tap(advance)
            compose.onNodeWithText("الوقت الافتراضي  30 ث").assertExists()
            compose.onNodeWithText(deliver).assertIsNotEnabled()
            tap(advance)
            compose.onNodeWithText(pending).assertExists()
            compose.onNodeWithText("الوقت الافتراضي  50.8 ث").assertExists()
            compose.onNodeWithText(advance).assertIsNotEnabled()
            compose.onNodeWithText(deliver).assertIsEnabled()

            tap("تفعيل الإعفاء الافتراضي لإلغاء التوصية")
            compose.onNodeWithText(pending).assertDoesNotExist()
            compose.onNodeWithText("توقف الرصد بسبب الإعفاء الافتراضي").assertExists()
            compose.onNodeWithText("إعفاء افتراضي").assertIsOn()
            compose.onNodeWithText(deliver).assertIsNotEnabled()
            compose.onNodeWithText(noneDelivered).assertExists()

            tap("إعادة ضبط المحاكاة")
            assertFreshSession()
            tap(advance)
            compose.onNodeWithText("الوقت الافتراضي  30 ث").assertExists()
            tap("إنهاء المحاكاة")
            compose.onNode(isDialog()).assertDoesNotExist()
            compose.onNodeWithText(title).performClick()
            assertFreshSession()
        }
    }
}
