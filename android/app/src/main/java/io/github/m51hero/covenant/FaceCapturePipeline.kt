package io.github.m51hero.covenant

/** Boundary between CameraX and a verified YuNet/SFace embedding pipeline. */
interface FaceCapturePipeline {
    fun captureEmbedding(): Result<FloatArray>
}

/** Used until signed model assets and a calibrated CameraX analyzer are shipped. */
class UnavailableFaceCapturePipeline : FaceCapturePipeline {
    override fun captureEmbedding(): Result<FloatArray> =
        Result.failure(IllegalStateException("face_models_not_installed"))
}
