package io.github.m51hero.covenant

import android.content.res.AssetManager
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Immutable upstream identity and declared directory license for a face-model artifact. */
data class FaceModelArtifact(
    val id: String,
    val assetPath: String,
    val upstreamCommit: String,
    val verifiedMirrorRevision: String,
    val upstreamPath: String,
    val sha256: String,
    val sizeBytes: Long,
    val declaredLicense: String,
    val licensePath: String,
) {
    init {
        require(id.isNotBlank())
        require(sha256.matches(Regex("[0-9a-f]{64}")))
        require(sizeBytes > 0)
    }
}

/**
 * Pinned model metadata. The binaries are intentionally not bundled while upstream
 * training-data provenance and redistribution questions remain unanswered.
 */
object FaceModelCatalog {
    const val UPSTREAM_REPOSITORY = "opencv/opencv_zoo"

    val YUNET = FaceModelArtifact(
        id = "yunet-2023mar",
        assetPath = "face/face_detection_yunet_2023mar.onnx",
        upstreamCommit = "f12e12798e8314f7c074a6656816c048dcc95b7a",
        verifiedMirrorRevision = "39a1451d0f9b23fc4ebaed06a277127efa0374d0",
        upstreamPath = "models/face_detection_yunet/face_detection_yunet_2023mar.onnx",
        sha256 = "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4",
        sizeBytes = 232_589L,
        declaredLicense = "MIT",
        licensePath = "models/face_detection_yunet/LICENSE",
    )

    val SFACE = FaceModelArtifact(
        id = "sface-2021dec",
        assetPath = "face/face_recognition_sface_2021dec.onnx",
        upstreamCommit = "ba91a3b91d00d76e86540d4013f944bd6b514e39",
        verifiedMirrorRevision = "39a1451d0f9b23fc4ebaed06a277127efa0374d0",
        upstreamPath = "models/face_recognition_sface/face_recognition_sface_2021dec.onnx",
        sha256 = "0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79",
        sizeBytes = 38_696_353L,
        declaredLicense = "Apache-2.0",
        licensePath = "models/face_recognition_sface/LICENSE",
    )

    val all: List<FaceModelArtifact> = listOf(YUNET, SFACE)
}

/** Streaming verifier shared by packaged-asset checks and deterministic tests. */
object FaceModelIntegrity {
    fun verify(input: InputStream, artifact: FaceModelArtifact): Result<Unit> = runCatching {
        identify(input, listOf(artifact))
    }

    /** Identify by exact bytes, never by provider-supplied name, MIME type or size. */
    internal fun identify(
        input: InputStream, candidates: List<FaceModelArtifact>, copy: OutputStream? = null,
    ): FaceModelArtifact {
        val limit = candidates.maxOf { it.sizeBytes }
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var size = 0L
        while (true) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - size + 1).toInt())
            if (read < 0) break
            check(read > 0 && size + read <= limit) { "face_model_size_mismatch" }
            size += read
            digest.update(buffer, 0, read)
            copy?.write(buffer, 0, read)
        }
        check(candidates.any { it.sizeBytes == size }) { "face_model_size_mismatch" }
        val actualHash = digest.digest().joinToString("") { byte ->
            "%02x".format(byte.toInt() and 0xff)
        }
        return candidates.singleOrNull { it.sizeBytes == size && it.sha256 == actualHash }
            ?: error("face_model_integrity_failed")
    }

    fun verifyPackaged(assets: AssetManager, artifact: FaceModelArtifact): Result<Unit> = runCatching {
        assets.open(artifact.assetPath).use { input ->
            verify(input, artifact).getOrThrow()
        }
    }
}
