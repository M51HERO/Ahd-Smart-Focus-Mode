package io.github.m51hero.covenant

import java.nio.ByteBuffer

/** A detached, unmirrored frame with tightly packed, row-major RGB bytes. */
internal class FaceFrameInput private constructor(
    val width: Int,
    val height: Int,
    val rgb: ByteArray,
) {
    companion object {
        /**
         * Copies the single plane from CameraX OUTPUT_IMAGE_FORMAT_RGBA_8888 (pixel stride 4).
         * The buffer position marks the first pixel; crop bounds are in source coordinates and
         * right/bottom are exclusive. The crop is rotated clockwise by rotationDegrees.
         * The caller still owns the plane and may release it as soon as this returns.
         */
        fun fromRgba8888(
            plane: ByteBuffer,
            sourceWidth: Int,
            sourceHeight: Int,
            rowStride: Int,
            rotationDegrees: Int,
            cropLeft: Int = 0,
            cropTop: Int = 0,
            cropRight: Int = sourceWidth,
            cropBottom: Int = sourceHeight,
        ): FaceFrameInput {
            require(sourceWidth > 0 && sourceHeight > 0) { "Invalid frame dimensions" }
            require(rowStride >= sourceWidth.toLong() * 4) { "Invalid RGBA row stride" }
            require(
                cropLeft >= 0 && cropTop >= 0 && cropRight <= sourceWidth && cropBottom <= sourceHeight &&
                    cropLeft < cropRight && cropTop < cropBottom,
            ) { "Invalid frame crop" }
            require(rotationDegrees == 0 || rotationDegrees == 90 || rotationDegrees == 180 || rotationDegrees == 270) {
                "Invalid frame rotation"
            }

            val base = plane.position()
            val end = base.toLong() + (sourceHeight - 1L) * rowStride + sourceWidth.toLong() * 4
            require(end <= plane.limit()) { "Truncated RGBA plane" }

            val cropWidth = cropRight - cropLeft
            val cropHeight = cropBottom - cropTop
            val swapDimensions = rotationDegrees == 90 || rotationDegrees == 270
            val width = if (swapDimensions) cropHeight else cropWidth
            val height = if (swapDimensions) cropWidth else cropHeight
            val rgb = ByteArray(width * height * 3)

            for (y in 0 until cropHeight) {
                val rowStart = base + (cropTop + y) * rowStride + cropLeft * 4
                for (x in 0 until cropWidth) {
                    val source = rowStart + x * 4
                    val outputPixel = when (rotationDegrees) {
                        90 -> x * width + (width - 1 - y)
                        180 -> (height - 1 - y) * width + (width - 1 - x)
                        270 -> (height - 1 - x) * width + y
                        else -> y * width + x
                    }
                    val target = outputPixel * 3
                    rgb[target] = plane.get(source)
                    rgb[target + 1] = plane.get(source + 1)
                    rgb[target + 2] = plane.get(source + 2)
                }
            }
            return FaceFrameInput(width, height, rgb)
        }
    }
}
