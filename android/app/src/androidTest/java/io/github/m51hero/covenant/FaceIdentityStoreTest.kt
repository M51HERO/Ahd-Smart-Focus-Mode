package io.github.m51hero.covenant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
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
    fun faceUiKeepsEnrollmentAndVerificationDisabledUntilPipelineIsReady() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithText("هوية المالك").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("تسجيل المالك").assertIsNotEnabled()
            compose.onNodeWithText("فحص الهوية").assertIsNotEnabled()
            compose.onNodeWithText("التقاط الوجه غير متاح حتى اعتماد مصدر الأوزان وتنفيذ الاستدلال ومعايرته ميدانيًا. لن يُقفل الجهاز تلقائيًا.")
                .performScrollTo()
                .assertIsDisplayed()
        }
        assertFalse(store.hasOwnerTemplate())
    }

    companion object {
        private const val TEST_MODEL_CONTRACT = "synthetic-test-v1"
    }
}
