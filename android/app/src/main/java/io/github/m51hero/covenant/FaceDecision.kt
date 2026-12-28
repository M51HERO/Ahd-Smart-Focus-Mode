package io.github.m51hero.covenant

/** A decision made from a verified face embedding. */
enum class FaceDecision { OWNER, NOT_OWNER, UNVERIFIABLE }

data class FaceVerification(
    val decision: FaceDecision,
    val score: Float? = null,
    val reason: String,
)

internal fun bestFace(faces: List<FloatArray>, verify: (FloatArray) -> FaceVerification?): FaceVerification =
    faces.mapNotNull(verify).filter { it.decision != FaceDecision.UNVERIFIABLE && it.score?.isFinite() == true }
        .maxByOrNull { requireNotNull(it.score) }
        ?: FaceVerification(FaceDecision.UNVERIFIABLE, reason = "no_verifiable_faces")
