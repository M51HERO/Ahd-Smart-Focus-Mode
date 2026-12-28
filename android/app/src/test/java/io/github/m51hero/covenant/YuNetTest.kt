package io.github.m51hero.covenant

import java.nio.ByteBuffer
import kotlin.math.ln
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class YuNetTest {
    private fun frame(w: Int = 640, h: Int = 480, bytes: ByteBuffer = ByteBuffer.allocate(w * h * 4)) =
        FaceFrameInput.fromRgba8888(bytes, w, h, w * 4, 0)

    private fun outputs() = buildMap {
        for (s in listOf(8, 16, 32)) {
            val cells = (640 / s) * (640 / s)
            put("cls_$s", FloatArray(cells))
            put("obj_$s", FloatArray(cells))
            put("bbox_$s", FloatArray(cells * 4))
            put("kps_$s", FloatArray(cells * 10))
        }
    }

    private val points = floatArrayOf(136f, 164f, 200f, 164f, 168f, 196f, 144f, 228f, 192f, 228f)

    private fun Map<String, FloatArray>.addFace(
        stride: Int = 16,
        x: Int = 160,
        y: Int = 192,
        confidence: Float = 0.98f,
        width: Float = 128f,
        keypoints: FloatArray = points,
    ) {
        val i = (y / stride) * (640 / stride) + x / stride
        getValue("cls_$stride")[i] = 1f
        getValue("obj_$stride")[i] = confidence
        floatArrayOf(8f / stride, 4f / stride, ln(width / stride), ln(160f / stride))
            .copyInto(getValue("bbox_$stride"), i * 4)
        for (j in keypoints.indices) {
            val offset = if (j % 2 == 0) 160 else 192
            getValue("kps_$stride")[i * 10 + j] = (keypoints[j] - offset) / stride
        }
    }

    private fun reject(reason: String, heads: Map<String, FloatArray>) {
        val error = assertThrows(RuntimeException::class.java) { YuNet.landmarks(frame(), heads) }
        assertEquals(reason, error.message)
    }

    @Test
    fun packsUnsignedBgrPlanesWithBilinearResizeAndZeroPadding() {
        val rgb = ByteBuffer.wrap(byteArrayOf(10, 20, -56, 0, 110, 40, -16, 0))
        val input = YuNet.input(frame(2, 1, rgb))
        val plane = 640 * 640
        assertEquals(3 * plane, input.size)
        assertEquals(200f, input[0], 0f)
        assertEquals(20f, input[plane], 0f)
        assertEquals(10f, input[plane * 2], 0f)
        assertEquals(220.0625f, input[320], 0.001f)
        assertEquals(240f, input[320 * 640 - 1], 0f)
        assertEquals(0f, input[320 * 640], 0f)
        val portrait = YuNet.input(frame(1, 2, rgb))
        assertEquals(200f, portrait[319], 0f)
        assertEquals(0f, portrait[320], 0f)
    }

    @Test
    fun decodesAllStridesInSourceCoordinatesAndUsesGeometricMean() {
        for (stride in listOf(8, 16, 32)) {
            val heads = outputs().apply { addFace(stride, confidence = 0.84f) }
            val scaled = FloatArray(10) { points[it] * 1.5f }
            assertArrayEquals(scaled, YuNet.landmarks(frame(720, 960), heads), 0.001f)
        }
        reject("face_not_found", outputs().apply { addFace(confidence = 0.805f) })
    }

    @Test
    fun suppressesOverlappingDuplicatesAcrossScalesButRejectsOtherFaces() {
        val heads = outputs().apply {
            addFace(8, x = 168, confidence = 0.9f)
            addFace(32)
        }
        assertArrayEquals(points, YuNet.landmarks(frame(), heads), 0.001f)
        heads.addFace(x = 448)
        reject("multiple_faces", heads)
    }

    @Test
    fun rejectsMissingSmallPartialOrMalformedFaces() {
        reject("face_not_found", outputs())
        reject("face_too_small", outputs().apply { addFace(width = 64f) })
        reject("face_out_of_frame", outputs().apply { addFace(y = 448) })
        reject("face_out_of_frame", outputs().apply { addFace(x = 16) })
        reject("face_landmarks_invalid", outputs().apply { addFace(keypoints = points.copyOf().apply { this[2] = 132f }) })
        reject("face_landmarks_invalid", outputs().apply { addFace(keypoints = points.copyOf().apply { this[4] = 0f }) })
    }

    @Test
    fun ranksByAreaAfterSuppressionAndLimitsRecognitionToThreeFaces() {
        val heads = outputs().apply {
            addFace(x = 80, width = 96f, confidence = 1f)
            addFace(x = 224, width = 112f)
            addFace(x = 368, width = 144f)
            addFace(x = 528, width = 160f, confidence = 0.85f)
            addFace(stride = 8, x = 536, width = 160f, confidence = 0.82f)
        }
        val faces = YuNet.largestFaces(frame(), heads)
        assertEquals(listOf(504f, 344f, 200f), faces.map { it[0] })
        reject("multiple_faces", heads)
    }

    @Test
    fun badLandmarksDoNotHideAnotherVerifiedFaceOrPromoteAFourthFace() {
        val heads = outputs().apply {
            addFace(x = 80, width = 96f)
            addFace(x = 224, width = 112f)
            addFace(x = 368, width = 144f)
            addFace(x = 528, width = 160f, keypoints = FloatArray(10))
        }
        assertEquals(listOf(344f, 200f), YuNet.largestFaces(frame(), heads).map { it[0] })
        assertEquals(emptyList<FloatArray>(), YuNet.largestFaces(frame(), outputs()))
    }

    @Test
    fun invalidHeadMustNotProduceAResultEvenWhenAnotherStrideDetectsAFace() {
        val heads = outputs().apply { addFace() }
        reject("yunet_output_invalid", heads - "obj_8")
        reject("yunet_output_invalid", heads + ("bbox_32" to FloatArray(5)))
        heads.getValue("kps_32")[0] = Float.NaN
        reject("yunet_output_invalid", heads)
        reject("yunet_output_invalid", outputs().apply { addFace(width = Float.POSITIVE_INFINITY) })
    }
}
