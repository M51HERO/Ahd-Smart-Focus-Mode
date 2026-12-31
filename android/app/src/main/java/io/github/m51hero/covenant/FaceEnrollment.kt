package io.github.m51hero.covenant

/** Partial samples exist only while the user keeps the same preview open. */
internal class FaceEnrollment(private val dimensions: Int = FaceBackend.current.dimensions) {
    private val accepted = mutableListOf<FloatArray>()
    val count get() = accepted.size

    fun add(embedding: FloatArray): Boolean {
        check(count < REQUIRED)
        require(embedding.size == dimensions)
        val sample = normalize(embedding)
        if (accepted.any { cosine(it, sample) < FaceIdentityStore.OWNER_THRESHOLD }) {
            sample.fill(0f)
            return false
        }
        accepted += sample
        return true
    }

    fun gallery(): List<FloatArray> {
        check(count == REQUIRED)
        return accepted.toList()
    }

    fun clear() {
        accepted.forEach { it.fill(0f) }
        accepted.clear()
    }

    companion object {
        const val REQUIRED = 12

        fun normalize(embedding: FloatArray, reason: String = "embedding_invalid"): FloatArray {
            val norm = kotlin.math.sqrt(embedding.sumOf { it.toDouble() * it })
            require(norm.isFinite() && norm > 0.0) { reason }
            return FloatArray(embedding.size) { (embedding[it] / norm).toFloat() }
        }

        fun cosine(left: FloatArray, right: FloatArray): Float {
            require(left.size == right.size)
            return left.indices.sumOf { left[it].toDouble() * right[it] }.toFloat().coerceIn(-1f, 1f)
        }
    }
}
