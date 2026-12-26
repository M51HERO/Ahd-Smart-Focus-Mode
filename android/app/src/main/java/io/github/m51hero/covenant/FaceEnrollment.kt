package io.github.m51hero.covenant

/** Partial samples exist only while the user keeps the same preview open. */
internal class FaceEnrollment {
    private val accepted = mutableListOf<FloatArray>()
    val count get() = accepted.size

    fun add(embedding: FloatArray): Boolean {
        check(count < REQUIRED)
        val sample = SFace.normalize(embedding)
        if (accepted.any { cosine(it, sample) < FaceIdentityStore.OWNER_THRESHOLD }) return false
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

        fun cosine(left: FloatArray, right: FloatArray): Float {
            require(left.size == right.size)
            return left.indices.sumOf { left[it].toDouble() * right[it] }.toFloat().coerceIn(-1f, 1f)
        }
    }
}
