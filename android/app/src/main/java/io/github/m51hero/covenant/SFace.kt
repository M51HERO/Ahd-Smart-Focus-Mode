package io.github.m51hero.covenant

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** SFace 2021dec, following OpenCV FaceRecognizerSF::alignCrop and feature. */
internal object SFace {
    const val SIZE = 112
    private const val PLANE = SIZE * SIZE
    private const val POINTS = 5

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

        val transform = fit(landmarks)
        val tensor = FloatArray(3 * PLANE)
        for (y in 0 until SIZE) {
            for (x in 0 until SIZE) {
                val sourceX = transform.a * x - transform.b * y + transform.tx
                val sourceY = transform.b * x + transform.a * y + transform.ty
                sample(frame, sourceX, sourceY, tensor, y * SIZE + x)
            }
        }
        checkQuality(tensor)
        return tensor
    }

    fun normalize(embedding: FloatArray): FloatArray {
        require(embedding.size == 128) { "sface_embedding_invalid" }
        val norm = sqrt(embedding.sumOf { it.toDouble() * it })
        require(norm.isFinite() && norm > 0.0) { "sface_embedding_invalid" }
        return FloatArray(embedding.size) { (embedding[it] / norm).toFloat() }
    }

    private data class Similarity(val a: Double, val b: Double, val tx: Double, val ty: Double)

    // Fit target = [a -b; b a] * source + translation by least squares, then invert for sampling.
    private fun fit(points: FloatArray): Similarity {
        fun mean(values: FloatArray, axis: Int) =
            (0 until POINTS).sumOf { values[2 * it + axis].toDouble() } / POINTS

        val sx = mean(points, 0)
        val sy = mean(points, 1)
        val dx = mean(target, 0)
        val dy = mean(target, 1)
        var dot = 0.0
        var cross = 0.0
        var energy = 0.0
        for (i in points.indices step 2) {
            val x = points[i] - sx
            val y = points[i + 1] - sy
            val u = target[i] - dx
            val v = target[i + 1] - dy
            dot += x * u + y * v
            cross += x * v - y * u
            energy += x * x + y * y
        }
        require(energy > 0.0) { "face_landmarks_invalid" }
        val a = dot / energy
        val b = cross / energy
        // Provisional quality gates: reject extreme roll (>~35 degrees) or a poor landmark fit.
        require(a > 0.0 && abs(b) <= 0.70 * a) { "face_pose_invalid" }
        for (i in points.indices step 2) {
            val x = points[i] - sx
            val y = points[i + 1] - sy
            val ex = a * x - b * y + dx - target[i]
            val ey = b * x + a * y + dy - target[i + 1]
            require(ex * ex + ey * ey <= 7.0 * 7.0) { "face_pose_invalid" }
        }
        val determinant = a * a + b * b
        val ia = a / determinant
        val ib = -b / determinant
        return Similarity(ia, ib, sx - ia * dx + ib * dy, sy - ib * dx - ia * dy)
    }

    // Bilinear interpolation on the OpenCV INTER_LINEAR 1/32-pixel grid, zero outside the frame.
    private fun sample(frame: FaceFrameInput, x: Double, y: Double, tensor: FloatArray, index: Int) {
        val left = floor(x).toInt()
        val top = floor(y).toInt()
        val fx = ((x - left) * 32).roundToInt()
        val fy = ((y - top) * 32).roundToInt()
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
