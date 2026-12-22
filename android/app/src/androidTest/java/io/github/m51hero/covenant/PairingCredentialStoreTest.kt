package io.github.m51hero.covenant

import android.content.Context
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.ByteArrayInputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PairingCredentialStoreTest {
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var store: PairingCredentialStore

    @Before
    fun clearStore() {
        store = PairingCredentialStore(context)
        assertTrue(store.clear().isSuccess)
    }

    @Test
    fun savesAndReopensEncryptedCredentials() {
        val expected = credentials(1)

        assertTrue(store.save(expected).isSuccess)
        val loaded = store.load().getOrThrow()
        assertCredentialsEqual(expected, loaded)

        val reopened = PairingCredentialStore(context).load().getOrThrow()
        assertCredentialsEqual(expected, reopened)
    }

    @Test
    fun replacementIsAtomicAndClearRemovesTheCurrentGeneration() {
        val first = credentials(2)
        val second = credentials(3)

        assertTrue(store.save(first).isSuccess)
        assertTrue(store.save(second).isSuccess)
        assertCredentialsEqual(second, store.load().getOrThrow())

        assertTrue(store.clear().isSuccess)
        assertNull(store.load().getOrThrow())
    }

    @Test
    fun tamperedCiphertextFailsClosed() {
        val expected = credentials(4)
        assertTrue(store.save(expected).isSuccess)

        val preferences = context.getSharedPreferences(PairingCredentialStore.PREFERENCES_NAME, Context.MODE_PRIVATE)
        val original = Base64.decode(
            preferences.getString(PairingCredentialStore.PREFERENCES_KEY, null),
            Base64.NO_WRAP,
        )
        original[original.lastIndex] = (original[original.lastIndex].toInt() xor 1).toByte()
        assertTrue(preferences.edit().putString(
            PairingCredentialStore.PREFERENCES_KEY,
            Base64.encodeToString(original, Base64.NO_WRAP),
        ).commit())

        assertTrue(store.load().isFailure)
    }

    @Test
    fun wrongAssociatedDataFailsClosed() {
        val expected = credentials(5)
        assertTrue(store.save(expected).isSuccess)

        val preferences = context.getSharedPreferences(PairingCredentialStore.PREFERENCES_NAME, Context.MODE_PRIVATE)
        val original = Base64.decode(
            preferences.getString(PairingCredentialStore.PREFERENCES_KEY, null),
            Base64.NO_WRAP,
        )
        val parsed = DataInputStream(ByteArrayInputStream(original))
        val version = parsed.readInt()
        val ivSize = parsed.readInt()
        val iv = ByteArray(ivSize)
        parsed.readFully(iv)
        val ciphertext = parsed.readBytes()
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = keyStore.getKey(PairingCredentialStore.KEY_ALIAS, null)

        val decrypt = Cipher.getInstance("AES/GCM/NoPadding")
        decrypt.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(PairingCredentialStore.TAG_BITS, iv))
        decrypt.updateAAD(PairingCredentialStore.aadForVersion(version))
        val plaintext = decrypt.doFinal(ciphertext)

        val encrypt = Cipher.getInstance("AES/GCM/NoPadding")
        encrypt.init(Cipher.ENCRYPT_MODE, key)
        encrypt.updateAAD("covenant-pairing:wrong".toByteArray(Charsets.US_ASCII))
        val replacement = encrypt.doFinal(plaintext)
        val altered = ByteArrayOutputStream().use { output ->
            DataOutputStream(output).use { data ->
                data.writeInt(version)
                data.writeInt(encrypt.iv.size)
                data.write(encrypt.iv)
                data.write(replacement)
            }
            output.toByteArray()
        }
        assertTrue(preferences.edit().putString(
            PairingCredentialStore.PREFERENCES_KEY,
            Base64.encodeToString(altered, Base64.NO_WRAP),
        ).commit())

        assertTrue(store.load().isFailure)
    }

    @Test
    fun rejectsInvalidUriAndLengthsBeforeAnyWrite() {
        val baseline = credentials(6)
        assertTrue(store.save(baseline).isSuccess)
        assertThrows(IllegalArgumentException::class.java) {
            PairingCredentials("http://192.168.1.5:8443/v1/bridge", HASH, PAIR_ID, SECRET)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PairingCredentials("https://user:password@192.168.1.5:8443/v1/bridge", HASH, PAIR_ID, SECRET)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PairingCredentials("https://192.168.1.5:0/v1/bridge", HASH, PAIR_ID, SECRET)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PairingCredentials("https://192.168.1.5:8443/v1/bridge?x=1", HASH, PAIR_ID, SECRET)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PairingCredentials("https://192.168.1.5:8443/v1/bridge#fragment", HASH, PAIR_ID, SECRET)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PairingCredentials("https://192.168.1.5:8443/v1/bridge", ByteArray(31), PAIR_ID, SECRET)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PairingCredentials("https://192.168.1.5:8443/v1/bridge", HASH, ByteArray(15), SECRET)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PairingCredentials("https://192.168.1.5:8443/v1/bridge", HASH, PAIR_ID, ByteArray(31))
        }
        assertCredentialsEqual(baseline, store.load().getOrThrow())
    }

    private fun credentials(seed: Int): PairingCredentials = PairingCredentials(
        endpoint = "https://192.168.1.${seed + 10}:8443/v1/bridge",
        certificateSha256 = HASH.copyOf(),
        pairId = ByteArray(16) { (seed + it).toByte() },
        pairSecret = ByteArray(32) { (seed * 2 + it).toByte() },
    )

    private fun assertCredentialsEqual(expected: PairingCredentials, actual: PairingCredentials?) {
        assertTrue(actual != null)
        assertEquals(expected.endpoint, actual!!.endpoint)
        assertArrayEquals(expected.certificateSha256, actual.certificateSha256)
        assertArrayEquals(expected.pairId, actual.pairId)
        assertArrayEquals(expected.pairSecret, actual.pairSecret)
    }

    companion object {
        private val HASH = ByteArray(32) { it.toByte() }
        private val PAIR_ID = ByteArray(16) { (it + 1).toByte() }
        private val SECRET = ByteArray(32) { (it + 2).toByte() }
    }
}
