package io.github.m51hero.covenant

/** Model-neutral boundary between camera capture and an explicitly identified face backend. */
internal interface FaceCapturePipeline : AutoCloseable {
    /** True only when capture and inference are implemented and safe to expose to the user. */
    val isReady: Boolean get() = false

    /** Exact preprocessing/model contract used to produce embeddings; null means unavailable. */
    val modelContractId: String? get() = null

    fun captureEmbedding(frame: FaceFrameInput): Result<FloatArray>

    fun verifyFrame(frame: FaceFrameInput, verify: (FloatArray) -> FaceVerification): FaceVerification =
        FaceVerification(FaceDecision.UNVERIFIABLE, reason = "face_models_not_installed")

    override fun close() = Unit
}

/** Preview-only fallback for a build without both verified models. */
internal class UnavailableFaceCapturePipeline : FaceCapturePipeline {
    override val isReady: Boolean = false

    override fun captureEmbedding(frame: FaceFrameInput): Result<FloatArray> =
        Result.failure(IllegalStateException("face_models_not_installed"))
}
