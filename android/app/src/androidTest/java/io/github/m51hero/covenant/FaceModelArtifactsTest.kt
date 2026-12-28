package io.github.m51hero.covenant

import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class FaceModelArtifactsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun privateImportVerifiesBothFilesBeforeReplacingEither() {
        val a = "test input one".toByteArray()
        val b = "test second input".toByteArray()
        val catalog = listOf(testArtifact(a), testArtifact(b))
        val files = FaceModelFiles(folder.root, catalog)
        fun install(first: ByteArray, second: ByteArray) = files.install(listOf(
            { ByteArrayInputStream(first) }, { ByteArrayInputStream(second) },
        ))
        assertTrue(runCatching { install(a, a) }.isFailure)
        assertFalse(files.hasPair())
        install(b, a)
        assertTrue(runCatching { install(a, b.reversedArray()) }.isFailure)
        val reopened = FaceModelFiles(folder.root, catalog)
        assertTrue(reopened.hasPair())
        catalog.forEach { model -> reopened.open(model).use { FaceModelIntegrity.verify(it, model).getOrThrow() } }
        assertEquals(2, folder.root.walk().count(File::isFile))
    }

    @Test
    fun modifiedImportCannotReachOnnxRuntime() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = folder.newFolder("face-models")
        for (model in FaceModelCatalog.all) {
            java.io.RandomAccessFile(File(directory, model.sha256), "rw").use { it.setLength(model.sizeBytes) }
        }
        val files = FaceModelFiles(folder.root)
        assertTrue(files.hasPair())
        OnnxFacePipeline.open(context.assets, files).use { assertFalse(it.isReady) }
    }

    @Test
    fun pipelineRequiresBothPinnedAssets() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val verified = FaceModelCatalog.all.all { FaceModelIntegrity.verifyPackaged(assets, it).isSuccess }
        OnnxFacePipeline.open(assets).use { pipeline ->
            assertEquals(verified, pipeline.isReady)
            assertEquals(if (verified) OnnxFacePipeline.CONTRACT else null, pipeline.modelContractId)
            val blank = FaceFrameInput.fromRgba8888(ByteBuffer.allocate(4), 1, 1, 4, 0)
            val expected = if (verified) "face_not_found" else "face_models_not_installed"
            assertEquals(expected, pipeline.captureEmbedding(blank).exceptionOrNull()?.message)
        }
    }

    @Test
    fun catalogPinsImmutableSourcesLicensesAndFileDigests() {
        assertEquals("opencv/opencv_zoo", FaceModelCatalog.UPSTREAM_REPOSITORY)
        assertEquals("f12e12798e8314f7c074a6656816c048dcc95b7a", FaceModelCatalog.YUNET.upstreamCommit)
        assertEquals("ba91a3b91d00d76e86540d4013f944bd6b514e39", FaceModelCatalog.SFACE.upstreamCommit)
        assertEquals("39a1451d0f9b23fc4ebaed06a277127efa0374d0", FaceModelCatalog.YUNET.verifiedMirrorRevision)
        assertEquals(FaceModelCatalog.YUNET.verifiedMirrorRevision, FaceModelCatalog.SFACE.verifiedMirrorRevision)
        assertEquals("MIT", FaceModelCatalog.YUNET.declaredLicense)
        assertEquals("Apache-2.0", FaceModelCatalog.SFACE.declaredLicense)
        assertEquals("8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4", FaceModelCatalog.YUNET.sha256)
        assertEquals("0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79", FaceModelCatalog.SFACE.sha256)
        assertEquals(232_589L, FaceModelCatalog.YUNET.sizeBytes)
        assertEquals(38_696_353L, FaceModelCatalog.SFACE.sizeBytes)
    }

    @Test
    fun streamingIntegrityCheckAcceptsExactBytes() {
        val bytes = "verified model bytes".toByteArray()
        val artifact = testArtifact(bytes)

        assertTrue(FaceModelIntegrity.verify(ByteArrayInputStream(bytes), artifact).isSuccess)
    }

    @Test
    fun streamingIntegrityCheckRejectsModifiedAndTruncatedBytes() {
        val bytes = "verified model bytes".toByteArray()
        val artifact = testArtifact(bytes)
        val modified = bytes.copyOf().apply { this[0] = (this[0].toInt() xor 1).toByte() }

        val modifiedResult = FaceModelIntegrity.verify(ByteArrayInputStream(modified), artifact)
        assertTrue(modifiedResult.isFailure)
        assertEquals("face_model_integrity_failed", modifiedResult.exceptionOrNull()?.message)

        val truncatedResult = FaceModelIntegrity.verify(ByteArrayInputStream(bytes.copyOf(bytes.size - 1)), artifact)
        assertTrue(truncatedResult.isFailure)
        assertEquals("face_model_size_mismatch", truncatedResult.exceptionOrNull()?.message)
    }

    private fun testArtifact(bytes: ByteArray): FaceModelArtifact = FaceModelArtifact(
        id = "test",
        assetPath = "face/test.onnx",
        upstreamCommit = "0123456789012345678901234567890123456789",
        verifiedMirrorRevision = "0123456789012345678901234567890123456789",
        upstreamPath = "models/test.onnx",
        sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { byte ->
            "%02x".format(byte.toInt() and 0xff)
        },
        sizeBytes = bytes.size.toLong(),
        declaredLicense = "test-only",
        licensePath = "models/LICENSE",
    )
}
