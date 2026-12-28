package io.github.m51hero.covenant

import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** YuNet 2023mar. Head layout and decoding follow OpenCV's FaceDetectorYN (face_detect.cpp). */
internal object YuNet {
    const val SIZE = 640
    private const val CONFIDENCE = 0.9f
    private const val NMS_IOU = 0.3f
    private const val INVALID = "yunet_output_invalid"
    private val strides = intArrayOf(8, 16, 32)

    private class Resize(frame: FaceFrameInput) {
        private val scale = SIZE.toDouble() / maxOf(frame.width, frame.height)
        val width = (frame.width * scale).roundToInt().coerceAtLeast(1)
        val height = (frame.height * scale).roundToInt().coerceAtLeast(1)
        val dx = frame.width.toFloat() / width
        val dy = frame.height.toFloat() / height
    }

    /** Bilinear resize, black padding on right/bottom, unscaled BGR planes. */
    fun input(frame: FaceFrameInput): FloatArray {
        val resize = Resize(frame)
        val input = FloatArray(3 * SIZE * SIZE)
        val rgb = frame.rgb
        for (y in 0 until resize.height) {
            val sy = ((y + 0.5f) * resize.dy - 0.5f).coerceIn(0f, frame.height - 1f)
            val y0 = sy.toInt()
            val y1 = minOf(y0 + 1, frame.height - 1)
            val fy = sy - y0
            for (x in 0 until resize.width) {
                val sx = ((x + 0.5f) * resize.dx - 0.5f).coerceIn(0f, frame.width - 1f)
                val x0 = sx.toInt()
                val x1 = minOf(x0 + 1, frame.width - 1)
                val fx = sx - x0
                for (c in 0..2) {
                    val top = (rgb[(y0 * frame.width + x0) * 3 + c].toInt() and 255) * (1 - fx) +
                        (rgb[(y0 * frame.width + x1) * 3 + c].toInt() and 255) * fx
                    val bottom = (rgb[(y1 * frame.width + x0) * 3 + c].toInt() and 255) * (1 - fx) +
                        (rgb[(y1 * frame.width + x1) * 3 + c].toInt() and 255) * fx
                    input[(2 - c) * SIZE * SIZE + y * SIZE + x] = top + (bottom - top) * fy
                }
            }
        }
        return input
    }

    /** Manual capture must have exactly one face after non-maximum suppression. */
    fun landmarks(frame: FaceFrameInput, outputs: Map<String, FloatArray>): FloatArray {
        val faces = detections(outputs, single = true)
        return (faces.singleOrNull() ?: error("face_not_found")).checkedPoints(Resize(frame))
    }

    /** Limit recognition work by face area after score-ordered cross-stride suppression. */
    fun largestFaces(frame: FaceFrameInput, outputs: Map<String, FloatArray>): List<FloatArray> {
        val resize = Resize(frame)
        return detections(outputs, single = false).sortedByDescending { it.w * it.h }.take(3)
            .mapNotNull { runCatching { it.checkedPoints(resize) }.getOrNull() }
    }

    private fun detections(outputs: Map<String, FloatArray>, single: Boolean): List<Detection> {
        val candidates = mutableListOf<Detection>()
        for (stride in strides) {
            val cols = SIZE / stride
            fun head(name: String, channels: Int): FloatArray {
                val values = requireNotNull(outputs["${name}_$stride"]) { INVALID }
                require(values.size == cols * cols * channels && values.all { it.isFinite() }) { INVALID }
                return values
            }
            val cls = head("cls", 1)
            val obj = head("obj", 1)
            val boxes = head("bbox", 4)
            val keypoints = head("kps", 10)
            for (i in cls.indices) {
                val score = sqrt(cls[i].coerceIn(0f, 1f) * obj[i].coerceIn(0f, 1f))
                if (score < CONFIDENCE) continue
                val col = i % cols
                val row = i / cols
                val cx = (col + boxes[i * 4]) * stride
                val cy = (row + boxes[i * 4 + 1]) * stride
                val w = exp(boxes[i * 4 + 2]) * stride
                val h = exp(boxes[i * 4 + 3]) * stride
                require(cx.isFinite() && cy.isFinite() && w.isFinite() && h.isFinite() && w > 0 && h > 0) { INVALID }
                val points = FloatArray(10) { j ->
                    val origin = if (j % 2 == 0) col else row
                    (keypoints[i * 10 + j] + origin) * stride
                }
                candidates += Detection(score, cx - w / 2, cy - h / 2, w, h, points)
            }
        }
        val kept = mutableListOf<Detection>()
        for (face in candidates.sortedByDescending { it.score }) {
            if (kept.any { it.iou(face) > NMS_IOU }) continue
            check(!single || kept.isEmpty()) { "multiple_faces" }
            kept += face
        }
        return kept
    }

    private class Detection(
        val score: Float,
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val points: FloatArray,
    ) {
        fun iou(other: Detection): Float {
            val width = minOf(x + w, other.x + other.w) - maxOf(x, other.x)
            val height = minOf(y + h, other.y + other.h) - maxOf(y, other.y)
            val overlap = width.coerceAtLeast(0f) * height.coerceAtLeast(0f)
            return overlap / (w * h + other.w * other.h - overlap)
        }

        fun checkedPoints(resize: Resize): FloatArray {
            check(x >= 0 && y >= 0 && x + w <= resize.width && y + h <= resize.height) { "face_out_of_frame" }
            check(w * resize.dx >= 80 && h * resize.dy >= 80) { "face_too_small" }
            for (i in points.indices step 2) {
                check(points[i] in x..(x + w) && points[i + 1] in y..(y + h) &&
                    points[i] < resize.width && points[i + 1] < resize.height) { "face_landmarks_invalid" }
                points[i] *= resize.dx
                points[i + 1] *= resize.dy
            }
            // Right/left eye, nose, right/left mouth corner, in the unmirrored source frame.
            check(points[0] < points[4] && points[4] < points[2] && points[6] < points[8] &&
                maxOf(points[1], points[3]) < points[5] && points[5] < minOf(points[7], points[9])) {
                "face_landmarks_invalid"
            }
            check(points[2] - points[0] >= 24) { "face_too_small" }
            return points
        }
    }
}
