package io.github.m51hero.covenant

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.res.AssetManager
import java.io.DataInputStream
import java.nio.FloatBuffer

/** Owned by the preview's single analysis thread. Never shared with the lock service. */
internal class OnnxFacePipeline private constructor(
    private val detector: OrtSession,
    private val recognizer: OrtSession,
    private val options: OrtSession.SessionOptions,
) : FaceCapturePipeline {
    override val modelContractId = CONTRACT
    override val isReady = true

    override fun captureEmbedding(frame: FaceFrameInput): Result<FloatArray> = runCatching {
        val heads = detector.infer(YuNet.input(frame), YuNet.SIZE, detectorShapes)
        val points = YuNet.landmarks(frame, heads)
        val features = recognizer.infer(
            SFace.input(frame, points), SFace.SIZE,
            mapOf(recognizer.outputNames.single() to longArrayOf(1, 128)),
        )
        SFace.normalize(features.values.single())
    }

    private fun OrtSession.infer(
        input: FloatArray, size: Int, expected: Map<String, LongArray>,
    ): Map<String, FloatArray> {
        val shape = longArrayOf(1, 3, size.toLong(), size.toLong())
        OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(input), shape).use { tensor ->
            run(mapOf(inputNames.single() to tensor)).use { results ->
                return results.associate { (name, value) ->
                    check(value is OnnxTensor && value.info.type == OnnxJavaType.FLOAT &&
                        value.info.shape.contentEquals(expected.getValue(name))) { "face_output_invalid" }
                    val floats = value.floatBuffer
                    name to FloatArray(floats.remaining()).also { floats.get(it) }
                }
            }
        }
    }

    override fun close() {
        try {
            try { recognizer.close() } finally { detector.close() }
        } finally {
            options.close()
        }
    }

    companion object {
        val CONTRACT = "yunet-bgr640-top-left-sface-rgb112-similarity-l2-v1/" +
            FaceModelCatalog.YUNET.sha256 + "/" + FaceModelCatalog.SFACE.sha256

        private val detectorShapes = buildMap {
            for (stride in listOf(8, 16, 32)) {
                val side = YuNet.SIZE.toLong() / stride
                for ((name, channels) in mapOf("cls" to 1L, "obj" to 1L, "bbox" to 4L, "kps" to 10L)) {
                    put("${name}_$stride", longArrayOf(1, side * side, channels))
                }
            }
        }

        fun open(assets: AssetManager): FaceCapturePipeline {
            // Verify both immutable APK assets before loading either graph or the native library.
            if (FaceModelCatalog.all.any { FaceModelIntegrity.verifyPackaged(assets, it).isFailure }) {
                return UnavailableFaceCapturePipeline()
            }
            val env = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions()
            fun session(artifact: FaceModelArtifact, size: Int, outputs: Set<String>?): OrtSession {
                val bytes = ByteArray(artifact.sizeBytes.toInt())
                DataInputStream(assets.open(artifact.assetPath)).use { it.readFully(bytes) }
                val model = env.createSession(bytes, options)
                try {
                    val info = model.inputInfo.values.single().info as TensorInfo
                    check(info.type == OnnxJavaType.FLOAT && info.shape.contentEquals(
                        longArrayOf(1, 3, size.toLong(), size.toLong()),
                    )) { "face_input_invalid" }
                    check(if (outputs == null) model.outputNames.size == 1 else model.outputNames == outputs)
                    return model
                } catch (failure: Throwable) {
                    model.close()
                    throw failure
                }
            }
            try {
                options.setIntraOpNumThreads(2)
                val detector = session(FaceModelCatalog.YUNET, YuNet.SIZE, detectorShapes.keys)
                try {
                    return OnnxFacePipeline(detector, session(FaceModelCatalog.SFACE, SFace.SIZE, null), options)
                } catch (failure: Throwable) {
                    detector.close()
                    throw failure
                }
            } catch (failure: Throwable) {
                options.close()
                throw failure
            }
        }
    }
}
