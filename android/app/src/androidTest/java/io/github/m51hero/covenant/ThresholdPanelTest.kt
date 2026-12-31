package io.github.m51hero.covenant

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ThresholdPanelTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun manualStudyUsesOnlyLabelledProbesAndResetsForValidation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var captures = 0
            scenario.onActivity { activity ->
                activity.setContent {
                    CovenantTheme(CovenantLanguage.ENGLISH, CovenantAppearance.LIGHT) {
                        Column {
                            ThresholdPanel(false) { deliver ->
                                captures++
                                deliver(FaceVerification(FaceDecision.NOT_OWNER, 0.73f, "synthetic"))
                            }
                        }
                    }
                }
            }
            fun tap(label: String) = compose.onNodeWithText(label).performClick()
            tap("Calibrate recognition threshold")
            tap("Calibration capture • Owner")
            tap("View results")
            compose.onNodeWithText("Choose validation threshold").assertIsNotEnabled()
            tap("Back")
            tap("Owner")
            tap("Guest 1")
            tap("Calibration capture • Guest 1")
            tap("Guest 1")
            tap("Guest 2")
            tap("Calibration capture • Guest 2")
            tap("View results")
            compose.onNodeWithText("Choose validation threshold").performScrollTo().performClick()
            tap("Threshold 0.7")
            tap("Clear and validate")
            compose.onNodeWithText("Independent validation at 0.7").assertExists()
            compose.onNodeWithText("Selected group • measured 0 • unverified 0").assertExists()
            tap("Calibration capture • Guest 2")
            tap("View results")
            compose.onNodeWithText("False match  1/1", substring = true).assertExists()
            compose.onNodeWithText("False match  0/1", substring = true).assertExists()
            compose.onNodeWithText("Choose validation threshold").assertDoesNotExist()
            tap("Back")
            tap("Clear and end")
            tap("Clear")
            compose.onNodeWithText("Calibrate recognition threshold").assertExists()
            assertEquals(4, captures)
        }
    }
}
