package io.github.m51hero.covenant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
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
        store = FaceIdentityStore(InstrumentationRegistry.getInstrumentation().targetContext, TEST_MODEL_CONTRACT)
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
        val missing = FaceIdentityStore(InstrumentationRegistry.getInstrumentation().targetContext, TEST_MODEL_CONTRACT).verifyOwner(floatArrayOf(1f, 0f))
        assertEquals(FaceDecision.UNVERIFIABLE, missing.decision)

        assertTrue(store.enrollOwner(floatArrayOf(0f, 0f)).isFailure)
        assertEquals(FaceDecision.UNVERIFIABLE, store.verifyOwner(floatArrayOf()).decision)
    }

    @Test
    fun templatesFromDifferentModelContractsAreUnverifiable() {
        assertTrue(store.enrollOwner(floatArrayOf(1f, 0f, 0f, 0f)).isSuccess)
        val replacementBackend = FaceIdentityStore(InstrumentationRegistry.getInstrumentation().targetContext, "different-model-preprocessing-v1")

        assertEquals(FaceDecision.UNVERIFIABLE, replacementBackend.verifyOwner(floatArrayOf(1f, 0f, 0f, 0f)).decision)
        assertEquals("model_contract_mismatch", replacementBackend.verifyOwner(floatArrayOf(1f, 0f, 0f, 0f)).reason)
    }

    @Test
    fun enrolledGalleryUsesBestMatchAndCannotBeReplaced() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val realStore = FaceIdentityStore(context, OnnxFacePipeline.CONTRACT)
        val first = FloatArray(128).apply { this[0] = 1f }
        val last = first.copyOf().apply { this[1] = 0.6f }
        val candidate = first.copyOf().apply { this[1] = 1f }
        val enrollment = FaceEnrollment()
        assertTrue(realStore.enrollOwner(first).isFailure)
        repeat(11) { assertTrue(enrollment.add(first)) }
        assertTrue(enrollment.add(last))
        assertTrue(realStore.enrollOwner(enrollment).isSuccess)
        assertTrue(realStore.enrollOwner(enrollment).isFailure)
        enrollment.clear()
        val reopened = FaceIdentityStore(context, OnnxFacePipeline.CONTRACT)
        assertEquals(FaceDecision.OWNER, reopened.verifyOwner(candidate).decision)
        assertEquals(FaceDecision.NOT_OWNER, reopened.verifyOwner(FloatArray(128).apply { this[2] = 1f }).decision)
        assertEquals(FaceDecision.UNVERIFIABLE, store.verifyOwner(candidate).decision)
    }

    @Test
    fun faceUiKeepsEnrollmentAndVerificationDisabledUntilPipelineIsReady() {
        ActivityScenario.launch(MainActivity::class.java).use {
            val screen = compose.onNode(hasScrollToIndexAction())
            screen.performScrollToNode(hasText("هوية المالك"))
            compose.onNodeWithText("هوية المالك").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("تسجيل المالك").assertIsNotEnabled()
            compose.onNodeWithText("فحص الهوية").assertIsNotEnabled()
            compose.onNodeWithText("شغّل الكاميرا المرئية لفحص توفر النموذجين. لن يُقفل الجهاز تلقائيًا.")
                .performScrollTo()
                .assertIsDisplayed()
            compose.onNodeWithTag("tab_settings").performClick()
            screen.performScrollToNode(hasText("استيراد YuNet وSFace"))
            compose.onNodeWithText("استيراد YuNet وSFace").performScrollTo().assertIsDisplayed()
        }
        assertFalse(store.hasOwnerTemplate())
    }

    companion object {
        private const val TEST_MODEL_CONTRACT = "synthetic-test-v1"
    }
}
