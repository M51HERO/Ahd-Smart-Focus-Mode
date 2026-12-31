package io.github.m51hero.covenant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onAllNodesWithText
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
        assertTrue(InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("covenant_face_identity", android.content.Context.MODE_PRIVATE).edit().clear().commit())
    }

    @Test
    fun interchangeableGuardBackendRequiresMatchingGalleryAndClosesRejectedPipeline() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val enrollment = FaceEnrollment(2)
        repeat(FaceEnrollment.REQUIRED) { assertTrue(enrollment.add(floatArrayOf(1f, 0f))) }
        store.enrollOwner(enrollment).getOrThrow()
        enrollment.clear()
        val pipeline = object : FaceCapturePipeline {
            override val isReady = true
            override var modelContractId = TEST_MODEL_CONTRACT
            var closed = false
            override fun captureEmbedding(frame: FaceFrameInput) = error("No enrollment capture expected")
            override fun verifyFrame(frame: FaceFrameInput, verify: (FloatArray) -> FaceVerification) =
                verify(floatArrayOf(frame.rgb[0].toFloat(), frame.rgb[1].toFloat()))
            override fun close() { closed = true }
        }
        assertFalse(store.hasCompatibleGallery(128))
        assertFalse(FaceIdentityStore(context, "other").hasCompatibleGallery(2))
        val backend = FaceBackend(TEST_MODEL_CONTRACT, 2) { pipeline }
        fun sample(x: Byte, y: Byte) = FaceFrameInput.fromRgba8888(
            java.nio.ByteBuffer.wrap(byteArrayOf(x, y, 0, 0)), 1, 1, 4, 0)
        backend.openGuard(context).use {
            assertTrue(it.available())
            assertEquals(FaceDecision.OWNER, it.classify(sample(4, 3)))
            assertEquals(FaceDecision.NOT_OWNER, it.classify(sample(3, 4)))
            assertEquals(FaceDecision.UNVERIFIABLE, it.classify(sample(0, 0)))
        }
        assertTrue(pipeline.closed)
        pipeline.closed = false
        pipeline.modelContractId = "other"
        assertFalse(backend.open(context).isReady)
        assertTrue(pipeline.closed)
        assertTrue(store.hasCompatibleGallery(2))
        assertEquals(0.80f, FaceIdentityStore.OWNER_THRESHOLD, 0f)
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
    fun alignmentV2RejectsV1GalleryButPreservesItUntilDelayedConfirmation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val hashes = FaceModelCatalog.YUNET.sha256 + "/" + FaceModelCatalog.SFACE.sha256
        val legacyContract = "yunet-bgr640-top-left-sface-rgb112-similarity-l2-v1/$hashes"
        assertEquals("yunet-bgr640-top-left-sface-rgb112-similarity-l2-v2/$hashes", OnnxFacePipeline.CONTRACT)
        val owner = FloatArray(128).apply { this[0] = 1f }
        val enrollment = FaceEnrollment()
        repeat(FaceEnrollment.REQUIRED) { assertTrue(enrollment.add(owner)) }
        FaceIdentityStore(context, legacyContract).enrollOwner(enrollment).getOrThrow()

        val upgraded = FaceIdentityStore(context, OnnxFacePipeline.CONTRACT)
        assertTrue(upgraded.hasOwnerTemplate())
        assertFalse(upgraded.hasCompatibleGallery(owner.size))
        assertEquals(
            FaceVerification(FaceDecision.UNVERIFIABLE, reason = "model_contract_mismatch"),
            upgraded.verifyOwner(owner),
        )
        assertEquals("owner_already_enrolled", upgraded.enrollOwner(enrollment).exceptionOrNull()?.message)
        enrollment.clear()

        val start = BridgeClock(1_800_000_000_000L, 50_000, 7)
        val delay = ProtectionSchedule.DELAY_MS
        val due = start.copy(wallMs = start.wallMs + delay, elapsedMs = start.elapsedMs + delay)
        assertEquals(RemovalStatus.NONE, upgraded.removal(start, RemovalAction.CONFIRM))
        assertEquals(RemovalStatus.Waiting(due.wallMs), upgraded.removal(start, RemovalAction.REQUEST))
        val reopened = FaceIdentityStore(context, OnnxFacePipeline.CONTRACT)
        val early = due.copy(elapsedMs = due.elapsedMs - 1)
        assertEquals(RemovalStatus.Waiting(due.wallMs + 1), reopened.removal(early, RemovalAction.CONFIRM))
        assertEquals(RemovalStatus.READY, reopened.removal(due))
        val legacy = FaceIdentityStore(context, legacyContract)
        assertTrue(legacy.hasCompatibleGallery(owner.size))
        assertEquals(FaceDecision.OWNER, legacy.verifyOwner(owner).decision)
        assertEquals(RemovalStatus.DELETED, reopened.removal(due, RemovalAction.CONFIRM))
        assertFalse(legacy.hasOwnerTemplate())
    }

    @Test
    fun deletionRequiresBothDeadlinesAndExplicitConfirmationForEachGallery() {
        val now = BridgeClock(1_800_000_000_000L, 50_000, 7)
        val delay = ProtectionSchedule.DELAY_MS
        val owner = floatArrayOf(1f, 0f)
        assertEquals(RemovalStatus.NONE, store.removal(now, RemovalAction.REQUEST))
        assertTrue(store.enrollOwner(owner).isSuccess)
        assertEquals(RemovalStatus.NONE, store.removal(now, RemovalAction.CONFIRM))
        assertEquals(RemovalStatus.Waiting(now.wallMs + delay), store.removal(now, RemovalAction.REQUEST))
        val reopened = FaceIdentityStore(InstrumentationRegistry.getInstrumentation().targetContext, TEST_MODEL_CONTRACT)
        val early = now.copy(wallMs = now.wallMs + delay, elapsedMs = now.elapsedMs + delay - 1)
        assertEquals(RemovalStatus.Waiting(early.wallMs + 1), reopened.removal(early, RemovalAction.CONFIRM))
        val behind = early.copy(wallMs = early.wallMs - 1, elapsedMs = early.elapsedMs + 1)
        assertEquals(RemovalStatus.Waiting(early.wallMs), reopened.removal(behind, RemovalAction.CONFIRM))
        val due = early.copy(elapsedMs = early.elapsedMs + 1)
        assertEquals(RemovalStatus.READY, reopened.removal(due))
        assertEquals(FaceDecision.OWNER, reopened.verifyOwner(owner).decision)
        assertTrue(reopened.enrollOwner(owner).isFailure)
        assertEquals(RemovalStatus.DELETED, reopened.removal(due, RemovalAction.CONFIRM))
        assertFalse(store.hasOwnerTemplate())
        assertEquals(FaceDecision.UNVERIFIABLE, store.verifyOwner(owner).decision)
        assertTrue(store.enrollOwner(floatArrayOf(0f, 1f)).isSuccess)
        assertEquals(RemovalStatus.NONE, reopened.removal(due, RemovalAction.CONFIRM))
        assertEquals(FaceDecision.NOT_OWNER, store.verifyOwner(owner).decision)
    }

    @Test
    fun deletionRestartsAfterClockChangesAndCanBeCancelledWithoutBootTime() {
        val start = BridgeClock(1_800_000_000_000L, 50_000, 7)
        val delay = ProtectionSchedule.DELAY_MS
        val owner = floatArrayOf(1f, 0f)
        assertTrue(store.enrollOwner(owner).isSuccess)
        store.removal(start, RemovalAction.REQUEST)
        val jump = start.copy(wallMs = start.wallMs + 2 * delay, elapsedMs = start.elapsedMs + delay)
        assertEquals(RemovalStatus.Waiting(jump.wallMs + delay, true), store.removal(jump, RemovalAction.CONFIRM))
        val reboot = jump.copy(wallMs = jump.wallMs + delay, elapsedMs = 100, bootCount = 8)
        assertEquals(RemovalStatus.Waiting(reboot.wallMs + delay, true), store.removal(reboot, RemovalAction.CONFIRM))
        val unknown = reboot.copy(bootCount = -1)
        assertEquals(RemovalStatus.UNAVAILABLE, store.removal(unknown, RemovalAction.CONFIRM))
        assertEquals(RemovalStatus.NONE, store.removal(unknown, RemovalAction.CANCEL))
        val later = reboot.copy(wallMs = reboot.wallMs + delay, elapsedMs = reboot.elapsedMs + delay)
        assertEquals(RemovalStatus.NONE, store.removal(later, RemovalAction.CONFIRM))
        assertEquals(FaceDecision.OWNER, store.verifyOwner(owner).decision)
    }

    @Test
    fun removalSettingsRequestAndCancelKeepTheOwnerEnrolled() {
        val owner = floatArrayOf(1f, 0f)
        assertTrue(store.enrollOwner(owner).isSuccess)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithTag("tab_settings").performClick()
            fun press(label: String) {
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
                compose.onNodeWithText(label).performScrollTo().performClick()
            }
            fun awaitButton(label: String) = compose.waitUntil(timeoutMillis = 5000) {
                compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            }
            press("طلب حذف القالب")
            awaitButton("إلغاء طلب الحذف")
            press("إلغاء طلب الحذف")
            awaitButton("طلب حذف القالب")
            compose.onNodeWithText("طلب حذف القالب").performScrollTo().assertIsDisplayed()
        }
        assertEquals(FaceDecision.OWNER, store.verifyOwner(owner).decision)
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
