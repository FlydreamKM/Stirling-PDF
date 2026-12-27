package dev.flydreamkm.stirlingpdf.remote

import android.content.Context
import android.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerConfigStoreTest {

    private class SoftwareAesGcmCipher : SecretCipher {
        private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        private val random = SecureRandom()

        override fun encrypt(plaintext: String): String {
            val iv = ByteArray(12).also { random.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            return "test:${Base64.encodeToString(iv, Base64.NO_WRAP)}:${Base64.encodeToString(encrypted, Base64.NO_WRAP)}"
        }

        override fun decrypt(ciphertext: String): String {
            val parts = ciphertext.split(':')
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val data = Base64.decode(parts[2], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return String(cipher.doFinal(data), Charsets.UTF_8)
        }
    }

    @Test
    fun savesEncryptedApiKeyWithoutStoringPlaintextAndSupportsNoAuthAndClear() {
        val context = RuntimeEnvironment.getApplication()
        val store = ServerConfigStore(context, SoftwareAesGcmCipher())
        val rawSecret = "stirling-secret-api-key-987654"

        val meta = store.save(
            rawUrl = "https://pdf.example.com/",
            allowCleartextLocalHttp = false,
            apiKey = rawSecret,
        )

        assertEquals("https://pdf.example.com", meta.baseUrl)
        assertTrue(meta.hasApiKey)

        val prefs = context.getSharedPreferences(ServerConfigStore.PREFS_NAME, Context.MODE_PRIVATE)
        val storedCiphertext = prefs.getString(ServerConfigStore.KEY_ENCRYPTED_API_KEY, null)
        assertFalse(storedCiphertext.isNullOrBlank())
        assertNotEquals(rawSecret, storedCiphertext)
        assertFalse(storedCiphertext!!.contains(rawSecret))

        val loaded = store.load()!!
        assertEquals(rawSecret, loaded.apiKey)
        assertFalse(loaded.toString().contains(rawSecret))

        // Saving URL update with blank apiKey preserves existing encrypted key.
        val updatedMeta = store.save(
            rawUrl = "http://192.168.1.25:8080/",
            allowCleartextLocalHttp = true,
            apiKey = null,
            noAuth = false,
        )
        assertEquals("http://192.168.1.25:8080", updatedMeta.baseUrl)
        assertTrue(updatedMeta.hasApiKey)
        assertEquals(rawSecret, store.load()!!.apiKey)

        // Switching to no-auth mode clears stored encrypted API key.
        val noAuthMeta = store.save(
            rawUrl = "http://192.168.1.25:8080",
            allowCleartextLocalHttp = true,
            noAuth = true,
        )
        assertFalse(noAuthMeta.hasApiKey)
        assertNull(store.load()!!.apiKey)

        // Clearing server config removes everything.
        store.clear()
        assertNull(store.loadMetadata())
        assertNull(store.load())
    }

    @Test
    fun saveRejectsPublicCleartextHttpBeforeWritingPrefs() {
        val context = RuntimeEnvironment.getApplication()
        val store = ServerConfigStore(context, SoftwareAesGcmCipher())

        try {
            store.save(
                rawUrl = "http://public.example.com",
                allowCleartextLocalHttp = true,
                apiKey = "secret",
            )
            fail("Expected CLEARTEXT_HTTP_PUBLIC_FORBIDDEN")
        } catch (ex: RemoteApiException) {
            assertEquals(RemoteErrorCode.CLEARTEXT_HTTP_PUBLIC_FORBIDDEN, ex.code)
        }
        assertNull(store.loadMetadata())
    }
}
