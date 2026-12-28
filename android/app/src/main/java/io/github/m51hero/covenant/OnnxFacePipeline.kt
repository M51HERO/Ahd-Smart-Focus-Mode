package io.github.m51hero.covenant

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.res.AssetManager
import java.io.ByteArrayInputStream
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
        embedding(SFace.input(frame, points))
    }

    override fun verifyFrame(frame: FaceFrameInput, verify: (FloatArray) -> FaceVerification): FaceVerification {
        val heads = detector.infer(YuNet.input(frame), YuNet.SIZE, detectorShapes)
        val faces = YuNet.largestFaces(frame, heads)
        return bestFace(faces) { points ->
            val input = try { SFace.input(frame, points) } catch (_: IllegalArgumentException) { return@bestFace null }
            val candidate = embedding(input)
            try { verify(candidate) } finally { candidate.fill(0f) }
        }
    }

    private fun embedding(input: FloatArray): FloatArray {
        val features = recognizer.infer(input, SFace.SIZE,
            mapOf(recognizer.outputNames.single() to longArrayOf(1, 128)))
        return SFace.normalize(features.values.single())
    }

    /** Exercise both output contracts without a camera image or an enrolled identity. */
    private fun checkGraphs() {
        val heads = detector.infer(FloatArray(3 * YuNet.SIZE * YuNet.SIZE), YuNet.SIZE, detectorShapes)
        check(heads.keys == detectorShapes.keys && heads.values.all { values -> values.all { it.isFinite() } })
        embedding(FloatArray(3 * SFace.SIZE * SFace.SIZE) { (it % 256).toFloat() }).fill(0f)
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

        fun open(assets: AssetManager, files: FaceModelFiles? = null): FaceCapturePipeline {
            // Verify the exact bytes passed to ORT, including private debug imports.
            val imported = files?.takeIf { BuildConfig.DEBUG && it.hasPair() }
            val inputs = runCatching {
                FaceModelCatalog.all.associateWith { artifact ->
                    val stream = imported?.open(artifact) ?: assets.open(artifact.assetPath)
                    DataInputStream(stream).use { input ->
                        val bytes = ByteArray(artifact.sizeBytes.toInt())
                        input.readFully(bytes)
                        check(input.read() == -1)
                        FaceModelIntegrity.verify(ByteArrayInputStream(bytes), artifact).getOrThrow()
                        bytes
                    }
                }
            }.getOrNull() ?: return UnavailableFaceCapturePipeline()
            val env = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions()
            fun session(artifact: FaceModelArtifact, size: Int, outputs: Set<String>?): OrtSession {
                val model = env.createSession(inputs.getValue(artifact), options)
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
                    val recognizer = session(FaceModelCatalog.SFACE, SFace.SIZE, null)
                    try {
                        return OnnxFacePipeline(detector, recognizer, options).also { it.checkGraphs() }
                    } catch (failure: Throwable) {
                        recognizer.close()
                        throw failure
                    }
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
