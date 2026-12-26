package io.github.m51hero.covenant

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class FaceFrameInputTest {
    @Test
    fun cropsAndRotatesAsymmetricFrameClockwiseWithoutMirroring() {
        val plane = ByteBuffer.allocate(5 * 4 * 4)
        for (pixel in 1..20) {
            plane.put(pixel.toByte()).put(100.toByte()).put(200.toByte()).put(255.toByte())
        }
        plane.flip()

        fun check(rotation: Int, width: Int, height: Int, vararg red: Int) {
            val frame = FaceFrameInput.fromRgba8888(
                plane, 5, 4, 20, rotation, cropLeft = 1, cropTop = 1, cropRight = 4, cropBottom = 3,
            )
            assertEquals(width, frame.width)
            assertEquals(height, frame.height)
            assertArrayEquals(red.flatMap { listOf(it.toByte(), 100.toByte(), 200.toByte()) }.toByteArray(), frame.rgb)
        }

        check(0, 3, 2, 7, 8, 9, 12, 13, 14)
        check(90, 2, 3, 12, 7, 13, 8, 14, 9)
        check(180, 3, 2, 14, 13, 12, 9, 8, 7)
        check(270, 2, 3, 9, 14, 8, 13, 7, 12)
    }

    @Test
    fun copiesFromReadOnlyDirectPlaneWithoutConsumingPaddingOrRetainingBuffer() {
        val source = ByteBuffer.allocateDirect(24)
        source.position(2)
        source.put(byteArrayOf(1, 2, 3, 90, 4, 5, 6, 91, 99, 99, 99, 99))
        source.put(byteArrayOf(7, 8, 9, 92, 10, 11, 12, 93))
        source.limit(source.position()).position(2)
        val plane = source.asReadOnlyBuffer()

        val frame = FaceFrameInput.fromRgba8888(plane, 2, 2, 12, 0)
        source.put(2, 42)

        assertEquals(2, plane.position())
        assertEquals(22, plane.limit())
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12), frame.rgb)
    }

    @Test
    fun rejectsTruncatedPlaneEvenWhenCapacityAndCropWouldFit() {
        val plane = ByteBuffer.allocate(24).apply { limit(19) }
        assertThrows(IllegalArgumentException::class.java) {
            FaceFrameInput.fromRgba8888(plane, 2, 2, 12, 0, cropBottom = 1)
        }
    }

    @Test
    fun rejectsInvalidGeometryAndRotation() {
        val plane = ByteBuffer.allocate(16)
        val invalidInputs = listOf<() -> FaceFrameInput>(
            { FaceFrameInput.fromRgba8888(plane, 0, 2, 8, 0) },
            { FaceFrameInput.fromRgba8888(plane, Int.MAX_VALUE, 2, 8, 0) },
            { FaceFrameInput.fromRgba8888(plane, 2, 2, 7, 0) },
            { FaceFrameInput.fromRgba8888(plane, 2, 2, 8, 45) },
            { FaceFrameInput.fromRgba8888(plane, 2, 2, 8, 0, cropLeft = -1) },
            { FaceFrameInput.fromRgba8888(plane, 2, 2, 8, 0, cropRight = 3) },
            { FaceFrameInput.fromRgba8888(plane, 2, 2, 8, 0, cropTop = 1, cropBottom = 1) },
        )
        invalidInputs.forEach { input -> assertThrows(IllegalArgumentException::class.java) { input() } }
    }

    @Test
    fun defaultCapturePipelineRemainsUnavailable() {
        val pipeline: FaceCapturePipeline = UnavailableFaceCapturePipeline()
        assertFalse(pipeline.isReady)
        assertNull(pipeline.modelContractId)
        val frame = FaceFrameInput.fromRgba8888(ByteBuffer.allocate(4), 1, 1, 4, 0)
        assertEquals("face_models_not_installed", pipeline.captureEmbedding(frame).exceptionOrNull()?.message)
    }
}
