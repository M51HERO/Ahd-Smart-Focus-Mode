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

    internal fun hasCompatibleGallery(dimensions: Int): Boolean = runCatching {
        val stored = decryptTemplate()
        try {
            stored.contractId == modelContractId && stored.gallery.size == FaceEnrollment.REQUIRED &&
                stored.gallery.all { it.size == dimensions }
        } finally { stored.gallery.forEach { it.fill(0f) } }
    }.getOrDefault(false)

    // The request and encrypted gallery share a preferences file so deletion consumes
    // both together. A deadline only enables confirmation, never unattended erasure.
    internal fun removal(clock: BridgeClock, action: RemovalAction = RemovalAction.CHECK): RemovalStatus =
        synchronized(preferences) {
            if (!hasOwnerTemplate()) return@synchronized RemovalStatus.NONE
            val request = preferences.getString(REMOVAL_KEY, null)
            if (action == RemovalAction.CANCEL) {
                return@synchronized if (request == null || changeRemoval(null)) RemovalStatus.NONE else RemovalStatus.ERROR
            }
            if (request == null && action != RemovalAction.REQUEST) return@synchronized RemovalStatus.NONE
            if (clock.bootCount < 0) return@synchronized RemovalStatus.UNAVAILABLE
            val start = request?.let { value -> runCatching {
                val parts = value.split(',')
                require(parts.size == 3)
                BridgeClock(parts[0].toLong(), parts[1].toLong(), parts[2].toInt())
            }.getOrNull() }
            if (start == null || clock.invalidSince(start)) {
                if (!changeRemoval("${clock.wallMs},${clock.elapsedMs},${clock.bootCount}")) return@synchronized RemovalStatus.ERROR
                return@synchronized RemovalStatus.Waiting(clock.wallMs + ProtectionSchedule.DELAY_MS, request != null)
            }
            val remaining = ProtectionSchedule.DELAY_MS - minOf(clock.wallMs - start.wallMs, clock.elapsedMs - start.elapsedMs)
            if (remaining > 0) return@synchronized RemovalStatus.Waiting(clock.wallMs + remaining)
            if (action != RemovalAction.CONFIRM) return@synchronized RemovalStatus.READY
            if (changeRemoval(null, delete = true)) RemovalStatus.DELETED else RemovalStatus.ERROR
        }

    private fun changeRemoval(value: String?, delete: Boolean = false): Boolean {
        val previous = preferences.getString(REMOVAL_KEY, null)
        val template = preferences.getString(TEMPLATE_KEY, null)
        val edit = preferences.edit().putString(REMOVAL_KEY, value)
        if (delete) edit.remove(TEMPLATE_KEY)
        if (edit.commit()) return true
        // A failed SharedPreferences commit can still have changed the in-memory view.
        preferences.edit().putString(REMOVAL_KEY, previous).putString(TEMPLATE_KEY, template).commit()
        return false
    }

    internal fun enrollOwner(embedding: FloatArray): Result<Unit> = save(listOf(embedding))

    internal fun enrollOwner(enrollment: FaceEnrollment): Result<Unit> = save(enrollment.gallery())

    private fun save(embeddings: List<FloatArray>): Result<Unit> = runCatching {
        synchronized(preferences) { saveIfEmpty(embeddings) }
    }

    private fun saveIfEmpty(embeddings: List<FloatArray>) {
        check(!hasOwnerTemplate()) { "owner_already_enrolled" }
        val contractId = requireNotNull(modelContractId?.takeIf(String::isNotBlank)) {
            "face_model_contract_unavailable"
        }
        val normalized = embeddings.map(::normalize)
        if (contractId == FaceBackend.current.contractId) {
            require(normalized.size == FaceEnrollment.REQUIRED && normalized.all { it.size == FaceBackend.current.dimensions })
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
            .remove(REMOVAL_KEY)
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
        return FaceEnrollment.normalize(embedding)
    }

    companion object {
        private const val PREFERENCES = "covenant_face_identity"
        private const val REMOVAL_KEY = "owner_removal_request"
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

internal enum class RemovalAction { CHECK, REQUEST, CANCEL, CONFIRM }

internal sealed interface RemovalStatus {
    data object NONE : RemovalStatus
    data class Waiting(val dueMs: Long, val restarted: Boolean = false) : RemovalStatus
    data object READY : RemovalStatus
    data object UNAVAILABLE : RemovalStatus
    data object DELETED : RemovalStatus
    data object ERROR : RemovalStatus
}
