package dev.flydreamkm.stirlingpdf.remote

import android.content.Context
import android.content.SharedPreferences

/**
 * Persists remote Stirling-PDF connection settings in private SharedPreferences.
 * The server URL and HTTP opt-in flag are stored directly, while the optional API key
 * is always encrypted with [SecretCipher] (AndroidKeyStore AES-256-GCM by default).
 */
class ServerConfigStore(
    context: Context,
    private val cipher: SecretCipher = AndroidKeyStoreCipher(),
) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadMetadata(): ServerConfigMetadata? {
        val baseUrl = prefs.getString(KEY_BASE_URL, null)?.trim().orEmpty()
        if (baseUrl.isEmpty()) {
            return null
        }
        val allowCleartext = prefs.getBoolean(KEY_ALLOW_CLEARTEXT_LOCAL_HTTP, false)
        val hasApiKey = !prefs.getString(KEY_ENCRYPTED_API_KEY, null).isNullOrBlank()
        return ServerConfigMetadata(
            baseUrl = baseUrl,
            allowCleartextLocalHttp = allowCleartext,
            hasApiKey = hasApiKey,
        )
    }

    fun load(): StoredServerConfig? {
        val baseUrl = prefs.getString(KEY_BASE_URL, null)?.trim().orEmpty()
        if (baseUrl.isEmpty()) {
            return null
        }
        val allowCleartext = prefs.getBoolean(KEY_ALLOW_CLEARTEXT_LOCAL_HTTP, false)
        val encryptedKey = prefs.getString(KEY_ENCRYPTED_API_KEY, null)
        val decryptedKey = if (encryptedKey.isNullOrBlank()) {
            null
        } else {
            cipher.decrypt(encryptedKey)
        }
        return StoredServerConfig(
            baseUrl = baseUrl,
            allowCleartextLocalHttp = allowCleartext,
            apiKey = decryptedKey,
        )
    }

    fun save(
        rawUrl: String,
        allowCleartextLocalHttp: Boolean,
        apiKey: String? = null,
        clearApiKey: Boolean = false,
        noAuth: Boolean = false,
    ): ServerConfigMetadata {
        val validated = UrlSecurityPolicy.validate(rawUrl, allowCleartextLocalHttp)
        val trimmedKey = apiKey?.trim().orEmpty()
        val editor = prefs.edit()
        editor.putString(KEY_BASE_URL, validated.normalizedUrl)
        editor.putBoolean(KEY_ALLOW_CLEARTEXT_LOCAL_HTTP, allowCleartextLocalHttp)

        val hasApiKey = when {
            noAuth || clearApiKey -> {
                editor.remove(KEY_ENCRYPTED_API_KEY)
                false
            }
            trimmedKey.isNotEmpty() -> {
                val encrypted = cipher.encrypt(trimmedKey)
                editor.putString(KEY_ENCRYPTED_API_KEY, encrypted)
                true
            }
            else -> !prefs.getString(KEY_ENCRYPTED_API_KEY, null).isNullOrBlank()
        }

        if (!editor.commit()) {
            throw RemoteApiException(
                code = RemoteErrorCode.IO_ERROR,
                message = "保存服务器配置失败，请重试。",
            )
        }

        return ServerConfigMetadata(
            baseUrl = validated.normalizedUrl,
            allowCleartextLocalHttp = allowCleartextLocalHttp,
            hasApiKey = hasApiKey,
        )
    }

    fun clearApiKey(): ServerConfigMetadata? {
        prefs.edit().remove(KEY_ENCRYPTED_API_KEY).commit()
        return loadMetadata()
    }

    fun clear() {
        prefs.edit().clear().commit()
    }

    companion object {
        const val PREFS_NAME = "stirling_remote_server_config"
        internal const val KEY_BASE_URL = "base_url"
        internal const val KEY_ALLOW_CLEARTEXT_LOCAL_HTTP = "allow_cleartext_local_http"
        internal const val KEY_ENCRYPTED_API_KEY = "encrypted_api_key"
    }
}
