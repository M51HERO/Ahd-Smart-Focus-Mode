package io.github.m51hero.covenant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FaceIdentityStoreTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var store: FaceIdentityStore

    @Before
    fun resetTemplate() {
        store = FaceIdentityStore(InstrumentationRegistry.getInstrumentation().targetContext)
        store.clearOwnerTemplate()
    }

    @Test
    fun encryptedOwnerTemplateProducesOwnerAndNotOwnerDecisions() {
        assertFalse(store.hasOwnerTemplate())
        assertTrue(store.enrollOwner(floatArrayOf(1f, 0f, 0f, 0f)).isSuccess)
        assertTrue(store.hasOwnerTemplate())

        val owner = store.verifyOwner(floatArrayOf(0.99f, 0.01f, 0f, 0f))
        assertEquals(FaceDecision.OWNER, owner.decision)
        assertTrue((owner.score ?: 0f) >= FaceIdentityStore.OWNER_THRESHOLD)

        val other = store.verifyOwner(floatArrayOf(0f, 1f, 0f, 0f))
        assertEquals(FaceDecision.NOT_OWNER, other.decision)
        assertTrue((other.score ?: 1f) < FaceIdentityStore.OWNER_THRESHOLD)
    }

    @Test
    fun missingOrInvalidEmbeddingIsUnverifiable() {
        val missing = FaceIdentityStore(InstrumentationRegistry.getInstrumentation().targetContext).verifyOwner(floatArrayOf(1f, 0f))
        assertEquals(FaceDecision.UNVERIFIABLE, missing.decision)

        assertTrue(store.enrollOwner(floatArrayOf(0f, 0f)).isFailure)
        assertEquals(FaceDecision.UNVERIFIABLE, store.verifyOwner(floatArrayOf()).decision)
    }

    @Test
    fun faceUiReportsUnavailableModelsWithoutSavingOrLocking() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithText("تسجيل المالك").performScrollTo().performClick()
            compose.onNodeWithText("تعذّر تسجيل المالك: face_models_not_installed").assertIsDisplayed()
            compose.onNodeWithText("فحص الهوية").performScrollTo().performClick()
            compose.onNodeWithText("النتيجة: غير قابلة للتحقق (face_models_not_installed)").assertIsDisplayed()
        }
        assertFalse(store.hasOwnerTemplate())
    }
}
