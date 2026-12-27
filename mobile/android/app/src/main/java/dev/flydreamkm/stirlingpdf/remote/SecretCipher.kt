package dev.flydreamkm.stirlingpdf.remote

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SecretCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertext: String): String
}

/**
 * Encrypts API keys with a device-bound AES-256-GCM key stored in AndroidKeyStore.
 * Never falls back to plaintext storage when the Keystore is unavailable or corrupted.
 */
class AndroidKeyStoreCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : SecretCipher {

    override fun encrypt(plaintext: String): String {
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val encryptedBytes = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val dataB64 = Base64.encodeToString(encryptedBytes, Base64.NO_WRAP)
            return "$VERSION_PREFIX:$ivB64:$dataB64"
        } catch (ex: Exception) {
            throw RemoteApiException(
                code = RemoteErrorCode.KEYSTORE_ERROR,
                message = "Android Keystore 加密失败，无法安全保存 API Key。",
                cause = ex,
            )
        }
    }

    override fun decrypt(ciphertext: String): String {
        try {
            val parts = ciphertext.split(':')
            if (parts.size != 3 || parts[0] != VERSION_PREFIX) {
                throw IllegalArgumentException("Unsupported secret payload format")
            }
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val encryptedBytes = Base64.decode(parts[2], Base64.NO_WRAP)
            val secretKey = getExistingSecretKey()
                ?: throw IllegalStateException("AndroidKeyStore key missing")
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            return String(cipher.doFinal(encryptedBytes), Charsets.UTF_8)
        } catch (ex: Exception) {
            throw RemoteApiException(
                code = RemoteErrorCode.KEYSTORE_ERROR,
                message = "Android Keystore 解密 API Key 失败，请清除并重新配置 API Key。",
                cause = ex,
            )
        }
    }

    private fun getExistingSecretKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val entry = keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        return entry?.secretKey
    }

    private fun getOrCreateSecretKey(): SecretKey {
        getExistingSecretKey()?.let { return it }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val VERSION_PREFIX = "v1"
        const val DEFAULT_KEY_ALIAS = "dev.flydreamkm.stirlingpdf.remote_api_key_v1"
    }
}
