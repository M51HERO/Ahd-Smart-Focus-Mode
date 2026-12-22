package io.github.m51hero.covenant

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/**
 * The four values needed after a successful pairing. The QR one-time token is
 * intentionally not represented here and is never persisted by this store.
 */
class PairingCredentials(
    endpoint: String,
    certificateSha256: ByteArray,
    pairId: ByteArray,
    pairSecret: ByteArray,
) {
    val endpoint: String
    private val certificateSha256Bytes: ByteArray
    private val pairIdBytes: ByteArray
    private val pairSecretBytes: ByteArray

    init {
        val parsed = validateEndpoint(endpoint)
        this.endpoint = parsed.toASCIIString()
        require(certificateSha256.size == CERTIFICATE_FINGERPRINT_BYTES) {
            "Certificate SHA-256 fingerprint must be $CERTIFICATE_FINGERPRINT_BYTES bytes."
        }
        require(pairId.size == PAIR_ID_BYTES) { "Pair ID must be $PAIR_ID_BYTES bytes." }
        require(pairSecret.size == PAIR_SECRET_BYTES) { "Pair secret must be $PAIR_SECRET_BYTES bytes." }
        this.certificateSha256Bytes = certificateSha256.copyOf()
        this.pairIdBytes = pairId.copyOf()
        this.pairSecretBytes = pairSecret.copyOf()
    }

    val certificateSha256: ByteArray get() = certificateSha256Bytes.copyOf()
    val pairId: ByteArray get() = pairIdBytes.copyOf()
    val pairSecret: ByteArray get() = pairSecretBytes.copyOf()

    override fun toString(): String =
        "PairingCredentials(endpoint=$endpoint, certificateSha256Length=${certificateSha256Bytes.size}, " +
            "pairIdLength=${pairIdBytes.size}, pairSecretLength=${pairSecretBytes.size})"

    companion object {
        internal const val CERTIFICATE_FINGERPRINT_BYTES = 32
        internal const val PAIR_ID_BYTES = 16
        internal const val PAIR_SECRET_BYTES = 32
        internal const val MAX_ENDPOINT_BYTES = 4096

        internal fun validateEndpoint(value: String): URI {
            require(value.isNotBlank()) { "Endpoint must not be blank." }
            require(value.toByteArray(StandardCharsets.UTF_8).size <= MAX_ENDPOINT_BYTES) {
                "Endpoint is too long."
            }
            val parsed = try { URI(value) } catch (error: IllegalArgumentException) {
                throw IllegalArgumentException("Endpoint must be a valid HTTPS URI.", error)
            }
            require(parsed.isAbsolute && !parsed.isOpaque) { "Endpoint must be an absolute URI." }
            require(parsed.scheme.equals("https", ignoreCase = true)) {
                "Endpoint must use HTTPS."
            }
            require(parsed.rawUserInfo == null) { "Endpoint user information is not allowed." }
            require(parsed.rawQuery == null) { "Endpoint query is not allowed." }
            require(parsed.rawFragment == null) { "Endpoint fragment is not allowed." }
            require(!parsed.host.isNullOrBlank()) { "Endpoint host is required." }
            require(parsed.port == -1 || parsed.port in 1..65_535) {
                "Endpoint port must be between 1 and 65535."
            }
            return parsed
        }
    }
}

/**
 * Fail-closed encrypted storage for the current Android pairing generation.
 * This class has no QR, network, UI, or task-state responsibilities.
 */
class PairingCredentialStore(context: Context) {
    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun save(credentials: PairingCredentials): Result<Unit> = runCatching {
        val plaintext = encodePayload(credentials)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val version = FORMAT_VERSION
        cipher.updateAAD(aadForVersion(version))
        val encrypted = cipher.doFinal(plaintext)
        val envelope = ByteArrayOutputStream().use { output ->
            DataOutputStream(output).use { data ->
                data.writeInt(version)
                data.writeInt(cipher.iv.size)
                data.write(cipher.iv)
                data.write(encrypted)
            }
            output.toByteArray()
        }
        check(envelope.size <= MAX_ENVELOPE_BYTES) { "Pairing credential envelope is too large." }
        check(
            preferences.edit()
                .putString(PREFERENCES_KEY, Base64.encodeToString(envelope, Base64.NO_WRAP))
                .commit(),
        ) { "Unable to durably save pairing credentials." }
    }

    /** Returns a failed Result for tampering, a wrong AAD, or malformed storage. */
    fun load(): Result<PairingCredentials?> = runCatching {
        val encoded = preferences.getString(PREFERENCES_KEY, null) ?: return@runCatching null
        val envelope = Base64.decode(encoded, Base64.NO_WRAP)
        require(envelope.size in MIN_ENVELOPE_BYTES..MAX_ENVELOPE_BYTES) {
            "Invalid pairing credential envelope size."
        }
        decodeEnvelope(envelope)
    }

    fun clear(): Result<Unit> = runCatching {
        check(preferences.edit().remove(PREFERENCES_KEY).commit()) {
            "Unable to durably clear pairing credentials."
        }
    }

    private fun encodePayload(credentials: PairingCredentials): ByteArray =
        ByteArrayOutputStream().use { output ->
            DataOutputStream(output).use { data ->
                data.writeInt(FORMAT_VERSION)
                val endpointBytes = credentials.endpoint.toByteArray(StandardCharsets.UTF_8)
                require(endpointBytes.size <= PairingCredentials.MAX_ENDPOINT_BYTES)
                data.writeInt(endpointBytes.size)
                data.write(endpointBytes)
                data.write(credentials.certificateSha256)
                data.write(credentials.pairId)
                data.write(credentials.pairSecret)
            }
            output.toByteArray()
        }

    private fun decodeEnvelope(envelope: ByteArray): PairingCredentials {
        DataInputStream(ByteArrayInputStream(envelope)).use { data ->
            val version = data.readInt()
            require(version == FORMAT_VERSION) { "Unsupported pairing credential version." }
            val ivSize = data.readInt()
            require(ivSize in MIN_IV_BYTES..MAX_IV_BYTES) { "Invalid pairing credential IV." }
            val iv = ByteArray(ivSize)
            data.readFully(iv)
            val encrypted = data.readBytes()
            require(encrypted.size > GCM_TAG_BYTES) { "Invalid pairing credential ciphertext." }

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aadForVersion(version))
            val plaintext = cipher.doFinal(encrypted)
            DataInputStream(ByteArrayInputStream(plaintext)).use { payload ->
                require(payload.readInt() == FORMAT_VERSION) { "Unsupported pairing payload version." }
                val endpointSize = payload.readInt()
                require(endpointSize in 1..PairingCredentials.MAX_ENDPOINT_BYTES) {
                    "Invalid pairing endpoint size."
                }
                val endpointBytes = ByteArray(endpointSize)
                payload.readFully(endpointBytes)
                val fingerprint = ByteArray(PairingCredentials.CERTIFICATE_FINGERPRINT_BYTES)
                val pairId = ByteArray(PairingCredentials.PAIR_ID_BYTES)
                val pairSecret = ByteArray(PairingCredentials.PAIR_SECRET_BYTES)
                payload.readFully(fingerprint)
                payload.readFully(pairId)
                payload.readFully(pairSecret)
                require(payload.available() == 0) { "Trailing pairing payload bytes." }
                return PairingCredentials(
                    endpoint = endpointBytes.toString(StandardCharsets.UTF_8),
                    certificateSha256 = fingerprint,
                    pairId = pairId,
                    pairSecret = pairSecret,
                )
            }
        }
    }

    private fun secretKey(): SecretKey = synchronized(KEY_LOCK) {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return@synchronized it }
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
        generator.generateKey()
    }

    companion object {
        internal const val PREFERENCES_NAME = "covenant_pairing_credentials"
        internal const val PREFERENCES_KEY = "encrypted_pairing_credentials"
        internal const val KEY_ALIAS = "covenant_pairing_aes"
        internal const val FORMAT_VERSION = 1
        internal const val MIN_IV_BYTES = 12
        internal const val MAX_IV_BYTES = 32
        internal const val GCM_TAG_BYTES = 16
        internal const val TAG_BITS = GCM_TAG_BYTES * 8
        internal const val MIN_ENVELOPE_BYTES = 4 + 4 + MIN_IV_BYTES + GCM_TAG_BYTES
        internal const val MAX_ENVELOPE_BYTES = 8 * 1024
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val AAD_PREFIX = "covenant-pairing:v"
        private val KEY_LOCK = Any()

        internal fun aadForVersion(version: Int): ByteArray =
            (AAD_PREFIX + version).toByteArray(StandardCharsets.US_ASCII)
    }
}
