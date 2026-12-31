package io.github.m51hero.covenant

import kotlin.math.abs
import kotlin.math.round

/** SFace 2021dec, following OpenCV FaceRecognizerSF::alignCrop and feature. */
internal object SFace {
    const val SIZE = 112
    private const val PLANE = SIZE * SIZE
    private const val POINTS = 5
    private const val TARGET_MEAN_X = 56.0262f
    private const val TARGET_MEAN_Y = 71.9008f

    // OpenCV modules/objdetect/src/face_recognize.cpp, in YuNet landmark order.
    private val target = floatArrayOf(
        38.2946f, 51.6963f, 73.5318f, 51.5014f, 56.0252f, 71.7366f,
        41.5493f, 92.3655f, 70.7299f, 92.2041f,
    )

    /** Single unmirrored RGB crop, NCHW, 0..255. The graph performs its own preprocessing. */
    fun input(frame: FaceFrameInput, landmarks: FloatArray): FloatArray {
        require(landmarks.size == target.size && landmarks.indices.all { i ->
            val bound = if (i % 2 == 0) frame.width else frame.height
            landmarks[i] >= 0f && landmarks[i] < bound
        }) { "face_landmarks_invalid" }

        checkPose(landmarks)
        val inverse = samplingTransform(landmarks)
        val tensor = FloatArray(3 * PLANE)
        val columnX = IntArray(SIZE) { column -> quantize(inverse.scale * column) }
        val columnY = IntArray(SIZE) { column -> quantize(inverse.skew * column) }
        for (row in 0 until SIZE) {
            val rowX = quantize(-inverse.skew * row + inverse.offsetX) + 16
            val rowY = quantize(inverse.scale * row + inverse.offsetY) + 16
            for (column in 0 until SIZE) {
                val gridX = (columnX[column] + rowX) shr 5
                val gridY = (columnY[column] + rowY) shr 5
                sample(frame, gridX, gridY, tensor, row * SIZE + column)
            }
        }
        checkQuality(tensor)
        return tensor
    }

    fun normalize(embedding: FloatArray): FloatArray {
        require(embedding.size == 128) { "sface_embedding_invalid" }
        return FaceEnrollment.normalize(embedding, "sface_embedding_invalid")
    }

    private fun quantize(value: Double): Int = round(value * 1024.0).toInt()

    private data class Similarity(
        val scale: Double,
        val skew: Double,
        val offsetX: Double,
        val offsetY: Double,
    )

    private fun checkPose(points: FloatArray) {
        fun mean(values: FloatArray, axis: Int) =
            (0 until POINTS).sumOf { values[2 * it + axis].toDouble() } / POINTS

        val meanX = mean(points, 0)
        val meanY = mean(points, 1)
        val centerX = mean(target, 0)
        val centerY = mean(target, 1)
        var dot = 0.0
        var cross = 0.0
        var energy = 0.0
        for (index in points.indices step 2) {
            val sourceX = points[index] - meanX
            val sourceY = points[index + 1] - meanY
            val targetX = target[index] - centerX
            val targetY = target[index + 1] - centerY
            dot += sourceX * targetX + sourceY * targetY
            cross += sourceX * targetY - sourceY * targetX
            energy += sourceX * sourceX + sourceY * sourceY
        }
        require(energy > 0.0) { "face_landmarks_invalid" }
        val scale = dot / energy
        val skew = cross / energy
        require(scale > 0.0 && abs(skew) <= 0.70 * scale) { "face_pose_invalid" }
        for (index in points.indices step 2) {
            val sourceX = points[index] - meanX
            val sourceY = points[index + 1] - meanY
            val errorX = scale * sourceX - skew * sourceY + centerX - target[index]
            val errorY = skew * sourceX + scale * sourceY + centerY - target[index + 1]
            require(errorX * errorX + errorY * errorY <= 7.0 * 7.0) { "face_pose_invalid" }
        }
    }

    private fun samplingTransform(points: FloatArray): Similarity {
        var meanX = 0f
        var meanY = 0f
        for (index in points.indices step 2) {
            meanX += points[index]
            meanY += points[index + 1]
        }
        meanX /= POINTS.toFloat()
        meanY /= POINTS.toFloat()

        var dot = 0.0
        var cross = 0.0
        var energy = 0.0
        for (index in points.indices step 2) {
            val sourceX = points[index] - meanX
            val sourceY = points[index + 1] - meanY
            val targetX = target[index] - TARGET_MEAN_X
            val targetY = target[index + 1] - TARGET_MEAN_Y
            dot += (sourceX * targetX).toDouble() + (sourceY * targetY).toDouble()
            cross += (sourceX * targetY).toDouble() - (sourceY * targetX).toDouble()
            energy += (sourceX * sourceX).toDouble() + (sourceY * sourceY).toDouble()
        }
        require(energy > 0.0) { "face_landmarks_invalid" }
        val scale = dot / energy
        val skew = cross / energy
        val determinant = scale * scale + skew * skew
        require(determinant.isFinite() && determinant > 0.0) { "face_landmarks_invalid" }
        val inverseScale = scale / determinant
        val inverseSkew = -skew / determinant
        return Similarity(
            inverseScale,
            inverseSkew,
            meanX.toDouble() - inverseScale * TARGET_MEAN_X + inverseSkew * TARGET_MEAN_Y,
            meanY.toDouble() - inverseSkew * TARGET_MEAN_X - inverseScale * TARGET_MEAN_Y,
        )
    }

    // Bilinear interpolation on the OpenCV INTER_LINEAR 1/32-pixel grid, zero outside the frame.
    private fun sample(frame: FaceFrameInput, gridX: Int, gridY: Int, tensor: FloatArray, index: Int) {
        val left = gridX shr 5
        val top = gridY shr 5
        val fx = gridX and 31
        val fy = gridY and 31
        fun pixel(u: Int, v: Int, channel: Int): Int {
            if (u !in 0 until frame.width || v !in 0 until frame.height) return 0
            return frame.rgb[(v * frame.width + u) * 3 + channel].toInt() and 255
        }
        for (c in 0..2) {
            val upper = pixel(left, top, c) * (32 - fx) + pixel(left + 1, top, c) * fx
            val lower = pixel(left, top + 1, c) * (32 - fx) + pixel(left + 1, top + 1, c) * fx
            tensor[c * PLANE + index] = ((upper * (32 - fy) + lower * fy + 512) / 1024).toFloat()
        }
    }

    // Measure the central face only, so padding at crop edges cannot count as sharp detail.
    // These cutoffs are provisional and require device calibration.
    private fun checkQuality(rgb: FloatArray) {
        fun luma(i: Int) = 0.299 * rgb[i] + 0.587 * rgb[PLANE + i] + 0.114 * rgb[2 * PLANE + i]
        var brightness = 0.0
        var detail = 0.0
        var count = 0
        for (y in 32 until 100) {
            for (x in 20 until 92) {
                val i = y * SIZE + x
                val center = luma(i)
                val laplacian = 4 * center - luma(i - 1) - luma(i + 1) - luma(i - SIZE) - luma(i + SIZE)
                brightness += center
                detail += laplacian * laplacian
                count++
            }
        }
        require(brightness / count in 25.0..230.0) { "face_lighting_invalid" }
        require(detail / count >= 20.0) { "face_blurry" }
    }
}
