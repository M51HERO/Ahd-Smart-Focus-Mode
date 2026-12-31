package io.github.m51hero.covenant

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SFaceTest {
    private val canonical = floatArrayOf(
        38.2946f, 51.6963f, 73.5318f, 51.5014f, 56.0252f, 71.7366f,
        41.5493f, 92.3655f, 70.7299f, 92.2041f,
    )
    private val plane = 112 * 112

    private fun frame(size: Int = 112, gray: Int? = null): FaceFrameInput {
        val rgba = ByteBuffer.allocate(size * size * 4)
        for (y in 0 until size) {
            for (x in 0 until size) {
                rgba.put((gray ?: (x % 64 * 4)).toByte())
                rgba.put((gray ?: (y % 64 * 4)).toByte())
                rgba.put((gray ?: if (x / 4 % 2 == 0) 220 else 30).toByte())
                rgba.put(255.toByte())
            }
        }
        rgba.flip()
        return FaceFrameInput.fromRgba8888(rgba, size, size, size * 4, 0)
    }

    @Test
    fun matchesOpenCvFaceRecognizerSfInputForRotatedAndClippedCrops() {
        val frame = frame(240)
        val references = checkNotNull(javaClass.getResourceAsStream("/sface-opencv.txt"))
            .bufferedReader().use { it.readLines() }
        val cases = setOf("rotated", "left-edge", "bottom-right")
        val expected = cases + cases.map { "$it-jitter" }
        assertEquals(expected.size, references.size)
        assertEquals(expected, references.map { it.substringBefore(' ') }.toSet())
        for (reference in references) {
            val fields = reference.split(' ')
            assertEquals(12, fields.size)
            val points = FloatArray(10) { fields[it + 1].toFloat() }
            val tensor = SFace.input(frame, points)
            val bytes = ByteBuffer.allocate(tensor.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            bytes.asFloatBuffer().put(tensor)
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes.array()).toHexString()
            assertEquals(fields.first(), fields.last(), digest)
        }
    }

    @Test
    fun identityPreservesEveryPixelInUnsignedPlanarRgbOrder() {
        val frame = frame()
        val result = SFace.input(frame, canonical)
        assertEquals(3 * plane, result.size)
        for (i in 0 until plane) {
            for (channel in 0..2) {
                val expected = frame.rgb[i * 3 + channel].toInt() and 255
                assertEquals(expected.toFloat(), result[channel * plane + i], 0f)
            }
        }
    }

    @Test
    fun invertsScaleRotationAndTranslationAndBilinearlySamplesSubpixels() {
        val points = canonical.copyOf()
        for (i in points.indices step 2) {
            val x = canonical[i]
            val y = canonical[i + 1]
            points[i] = 1.5f * x - 0.5f * y + 60.25f
            points[i + 1] = 0.5f * x + 1.5f * y + 12.5f
        }
        val result = SFace.input(frame(240), points)
        // (60, 60) samples (120.25, 132.5), (54, 42) samples (120.25, 102.5).
        val index = 60 * 112 + 60
        assertEquals(225f, result[index], 0f)
        assertEquals(18f, result[plane + index], 0f)
        assertEquals(220f, result[2 * plane + index], 0f)
        assertEquals(154f, result[plane + 42 * 112 + 54], 0f)
    }

    @Test
    fun usesBlackPaddingForCropsExtendingBeyondFrame() {
        val shifted = canonical.copyOf()
        for (i in shifted.indices step 2) shifted[i] -= 2.5f
        val result = SFace.input(frame(), shifted)
        assertEquals(0f, result[2 * plane], 0f)
        assertEquals(110f, result[2 * plane + 2], 0f)
        assertEquals(220f, result[2 * plane + 3], 0f)
    }

    @Test
    fun rejectsMissingNonFiniteOffFrameDegenerateAndDistortedLandmarks() {
        val frame = frame()
        listOf(
            canonical.copyOf(8),
            canonical.copyOf().apply { this[0] = Float.NaN },
            canonical.copyOf().apply { this[9] = 112f },
            FloatArray(10) { 55f },
        ).forEach { points -> rejects("face_landmarks_invalid") { SFace.input(frame, points) } }
        rejects("face_pose_invalid") { SFace.input(frame, canonical.copyOf().apply { this[4] = 88f }) }
        val mirrored = canonical.copyOf()
        for (i in mirrored.indices step 2) mirrored[i] = 111f - mirrored[i]
        rejects("face_pose_invalid") { SFace.input(frame, mirrored) }
        val rotated = FloatArray(10) { if (it % 2 == 0) 111f - canonical[it + 1] else canonical[it - 1] }
        rejects("face_pose_invalid") { SFace.input(frame, rotated) }
    }

    @Test
    fun samplingPrecisionDoesNotRelaxPoseLimits() {
        val frame = frame(240)
        fun rotated(ratio: Double): FloatArray {
            val points = FloatArray(canonical.size)
            for (index in canonical.indices step 2) {
                val sourceX = canonical[index].toDouble()
                val sourceY = canonical[index + 1].toDouble()
                points[index] = (sourceX - ratio * sourceY + 60.01).toFloat()
                points[index + 1] = (sourceY + ratio * sourceX + 60.01).toFloat()
            }
            return points
        }
        SFace.input(frame, rotated(0.6999))
        rejects("face_pose_invalid") { SFace.input(frame, rotated(0.70)) }
        rejects("face_pose_invalid") { SFace.input(frame, rotated(-0.7001)) }
        SFace.input(frame, canonical.copyOf().apply { this[4] += 8.95f })
        rejects("face_pose_invalid") { SFace.input(frame, canonical.copyOf().apply { this[4] += 8.96f }) }
    }

    @Test
    fun rejectsUnderexposedOverexposedAndFeaturelessCrops() {
        rejects("face_lighting_invalid") { SFace.input(frame(gray = 0), canonical) }
        rejects("face_lighting_invalid") { SFace.input(frame(gray = 255), canonical) }
        rejects("face_blurry") { SFace.input(frame(gray = 127), canonical) }
    }

    @Test
    fun normalizesOnlyFiniteNonzero128DimensionalVectorsWithoutChangingSource() {
        val source = FloatArray(128).apply { this[0] = 3f; this[127] = -4f }
        val normalized = SFace.normalize(source)
        assertEquals(3f, source[0], 0f)
        assertEquals(0.6f, normalized[0], 0f)
        assertEquals(-0.8f, normalized[127], 0f)
        for (magnitude in listOf(Float.MAX_VALUE, Float.MIN_VALUE)) {
            assertEquals(1f, SFace.normalize(FloatArray(128).apply { this[2] = magnitude })[2], 0f)
        }
        listOf(
            FloatArray(127) { 1f }, FloatArray(129) { 1f }, FloatArray(128),
            source.copyOf().apply { this[1] = Float.NaN },
            source.copyOf().apply { this[1] = Float.POSITIVE_INFINITY },
        ).forEach { embedding -> rejects("sface_embedding_invalid") { SFace.normalize(embedding) } }
    }

    private fun rejects(reason: String, block: () -> Unit) {
        val failure = assertThrows(IllegalArgumentException::class.java) { block() }
        assertEquals(reason, failure.message)
    }
}
