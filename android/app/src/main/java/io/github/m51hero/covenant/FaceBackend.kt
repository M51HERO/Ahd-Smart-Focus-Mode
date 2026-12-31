package io.github.m51hero.covenant

import android.content.Context

/** One selection for import verification, owner enrollment, preview and scheduled analysis. */
internal class FaceBackend(
    val contractId: String,
    val dimensions: Int,
    private val factory: (Context) -> FaceCapturePipeline,
) {
    init {
        require(contractId.isNotBlank() && dimensions in 1..4096)
    }

    fun open(context: Context): FaceCapturePipeline {
        val pipeline = factory(context)
        if (pipeline.isReady && pipeline.modelContractId == contractId) return pipeline
        pipeline.close()
        return UnavailableFaceCapturePipeline()
    }

    /** Called on the analysis worker. A different contract requires a fresh enrollment. */
    fun openGuard(context: Context): GuardFaceEngine {
        val identity = FaceIdentityStore(context, contractId)
        check(identity.hasCompatibleGallery(dimensions)) { "owner_gallery_unavailable" }
        val pipeline = open(context)
        if (!pipeline.isReady) {
            pipeline.close()
            error("face_engine_unavailable")
        }
        return object : GuardFaceEngine {
            override fun available() = identity.hasOwnerTemplate() && pipeline.isReady
            override fun classify(frame: FaceFrameInput): FaceDecision {
                val result = pipeline.verifyFrame(frame, identity::verifyOwner)
                return result.decision
            }
            override fun close() = pipeline.close()
        }
    }

    companion object {
        // Development selection only. Opening still requires the exact verified model bytes.
        val current = FaceBackend(OnnxFacePipeline.CONTRACT, 128) { context ->
            OnnxFacePipeline.open(context.assets, FaceModelFiles(context.noBackupFilesDir))
        }
    }
}
