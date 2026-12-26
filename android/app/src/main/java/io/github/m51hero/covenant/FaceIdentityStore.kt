package io.github.m51hero.covenant

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class FaceVerification(
    val decision: FaceDecision,
    val score: Float? = null,
    val reason: String,
)

/**
 * Encrypted owner-template storage and embedding comparison.
 *
 * Templates are bound to
 * the exact model and preprocessing contract that produced them, so a backend
 * change cannot compare incompatible embeddings.
 */
class FaceIdentityStore(context: Context, private val modelContractId: String?) {
    private val preferences: SharedPreferences =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun hasOwnerTemplate(): Boolean = preferences.contains(TEMPLATE_KEY)

    fun clearOwnerTemplate() {
        preferences.edit().remove(TEMPLATE_KEY).apply()
    }

    internal fun enrollOwner(embedding: FloatArray): Result<Unit> = save(listOf(embedding))

    internal fun enrollOwner(enrollment: FaceEnrollment): Result<Unit> = save(enrollment.gallery())

    private fun save(embeddings: List<FloatArray>): Result<Unit> = runCatching {
        check(!hasOwnerTemplate()) { "owner_already_enrolled" }
        val contractId = requireNotNull(modelContractId?.takeIf(String::isNotBlank)) {
            "face_model_contract_unavailable"
        }
        val normalized = embeddings.map(::normalize)
        if (contractId == OnnxFacePipeline.CONTRACT) {
            require(normalized.size == FaceEnrollment.REQUIRED && normalized.all { it.size == 128 })
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val payload = ByteArrayOutputStream().use { output ->
            DataOutputStream(output).use { data ->
                data.writeInt(FORMAT_VERSION)
                data.writeUTF(contractId)
                data.writeInt(normalized.size)
                data.writeInt(normalized.first().size)
                normalized.forEach { it.forEach(data::writeFloat) }
            }
            output.toByteArray()
        }
        val encrypted = cipher.doFinal(payload)
        val stored = ByteBuffer.allocate(4 + cipher.iv.size + encrypted.size)
            .putInt(cipher.iv.size)
            .put(cipher.iv)
            .put(encrypted)
            .array()
        preferences.edit()
            .putString(TEMPLATE_KEY, Base64.encodeToString(stored, Base64.NO_WRAP))
            .apply()
    }

    fun verifyOwner(embedding: FloatArray): FaceVerification {
        val stored = runCatching { decryptTemplate() }.getOrNull()
            ?: return FaceVerification(FaceDecision.UNVERIFIABLE, reason = "owner_template_missing_or_unreadable")
        if (modelContractId.isNullOrBlank() || stored.contractId != modelContractId) {
            return FaceVerification(FaceDecision.UNVERIFIABLE, reason = "model_contract_mismatch")
        }
        val candidate = runCatching { normalize(embedding) }.getOrNull()
            ?: return FaceVerification(FaceDecision.UNVERIFIABLE, reason = "candidate_embedding_invalid")
        if (stored.gallery.first().size != candidate.size) {
            return FaceVerification(FaceDecision.UNVERIFIABLE, reason = "embedding_dimension_mismatch")
        }
        val score = stored.gallery.maxOf { FaceEnrollment.cosine(it, candidate) }
        return FaceVerification(
            decision = if (score >= OWNER_THRESHOLD) FaceDecision.OWNER else FaceDecision.NOT_OWNER,
            score = score,
            reason = if (score >= OWNER_THRESHOLD) "cosine_threshold_passed" else "cosine_threshold_failed",
        )
    }

    private data class StoredTemplate(val contractId: String, val gallery: List<FloatArray>)

    private fun decryptTemplate(): StoredTemplate {
        val encoded = preferences.getString(TEMPLATE_KEY, null)
            ?: error("owner template missing")
        val stored = Base64.decode(encoded, Base64.NO_WRAP)
        val header = ByteBuffer.wrap(stored)
        val ivSize = header.int
        require(ivSize in 12..32 && stored.size > 4 + ivSize) { "invalid encrypted template" }
        val iv = ByteArray(ivSize)
        header.get(iv)
        val encrypted = ByteArray(header.remaining())
        header.get(encrypted)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
        val payload = cipher.doFinal(encrypted)
        DataInputStream(ByteArrayInputStream(payload)).use { data ->
            val version = data.readInt()
            require(version == 2 || version == FORMAT_VERSION) { "unsupported template format" }
            val contractId = data.readUTF()
            require(contractId.isNotBlank()) { "invalid model contract id" }
            val count = if (version == 2) 1 else data.readInt()
            require(count in 1..20)
            val size = data.readInt()
            require(size in 1..MAX_EMBEDDING_SIZE) { "invalid template size" }
            require(data.available() == count * size * Float.SIZE_BYTES)
            return StoredTemplate(contractId, List(count) { normalize(FloatArray(size) { data.readFloat() }) })
        }
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun normalize(embedding: FloatArray): FloatArray {
        require(embedding.isNotEmpty() && embedding.size <= MAX_EMBEDDING_SIZE) { "embedding must have 1..$MAX_EMBEDDING_SIZE values" }
        require(embedding.all { it.isFinite() }) { "embedding contains a non-finite value" }
        val norm = kotlin.math.sqrt(embedding.sumOf { it.toDouble() * it })
        require(norm > 0.0) { "embedding norm must be positive" }
        return FloatArray(embedding.size) { index -> (embedding[index] / norm).toFloat() }
    }

    companion object {
        private const val PREFERENCES = "covenant_face_identity"
        private const val TEMPLATE_KEY = "encrypted_owner_embedding"
        private const val KEY_ALIAS = "covenant_owner_face_aes"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private const val FORMAT_VERSION = 3
        private const val MAX_EMBEDDING_SIZE = 4096
        const val OWNER_THRESHOLD = 0.80f
    }
}
