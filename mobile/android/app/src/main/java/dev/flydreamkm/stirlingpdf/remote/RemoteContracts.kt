package dev.flydreamkm.stirlingpdf.remote

import dev.flydreamkm.stirlingpdf.engine.PdfInputSource

enum class RemoteErrorCode {
    SERVER_NOT_CONFIGURED,
    INVALID_SERVER_URL,
    CLEARTEXT_HTTP_PUBLIC_FORBIDDEN,
    CLEARTEXT_HTTP_DISABLED,
    INVALID_ARGUMENT,
    INVALID_URI_SCHEME,
    FILE_NOT_FOUND,
    SECURITY_ERROR,
    KEYSTORE_ERROR,
    REMOTE_BAD_REQUEST,
    REMOTE_UNAUTHORIZED,
    REMOTE_FORBIDDEN,
    REMOTE_PAYLOAD_TOO_LARGE,
    REMOTE_SERVER_ERROR,
    REMOTE_SERVICE_UNAVAILABLE,
    REMOTE_HTTP_ERROR,
    REMOTE_TIMEOUT,
    TLS_ERROR,
    REMOTE_NETWORK_ERROR,
    REMOTE_INVALID_RESPONSE,
    IO_ERROR,
}

/**
 * Structured domain error emitted by remote server configuration, URL security policy,
 * Keystore encryption, and Stirling-PDF HTTP execution.
 */
class RemoteApiException(
    val code: RemoteErrorCode,
    override val message: String,
    val httpStatus: Int? = null,
    val details: Map<String, Any?> = emptyMap(),
    cause: Throwable? = null,
) : RuntimeException(message, cause)

data class ServerConfigMetadata(
    val baseUrl: String,
    val allowCleartextLocalHttp: Boolean,
    val hasApiKey: Boolean,
)

/**
 * Full runtime server configuration including the optional decrypted API key.
 * [toString] redacts [apiKey] so secrets cannot leak into logs or crash reports.
 */
data class StoredServerConfig(
    val baseUrl: String,
    val allowCleartextLocalHttp: Boolean = false,
    val apiKey: String? = null,
) {
    val hasApiKey: Boolean
        get() = !apiKey.isNullOrBlank()

    fun toMetadata(): ServerConfigMetadata = ServerConfigMetadata(
        baseUrl = baseUrl,
        allowCleartextLocalHttp = allowCleartextLocalHttp,
        hasApiKey = hasApiKey,
    )

    override fun toString(): String {
        return "StoredServerConfig(baseUrl=$baseUrl, allowCleartextLocalHttp=$allowCleartextLocalHttp, hasApiKey=$hasApiKey)"
    }
}

data class ServerStatusResponse(
    val status: String,
    val version: String?,
    val latencyMs: Long,
)

data class RemoteCompressRequest(
    val inputSource: PdfInputSource,
    val fileName: String,
    val contentLength: Long = -1L,
    val optimizeLevel: Int = 5,
    val grayscale: Boolean = false,
    val linearize: Boolean = false,
)

data class RemoteOcrRequest(
    val inputSource: PdfInputSource,
    val fileName: String,
    val contentLength: Long = -1L,
    val languages: List<String>,
    val ocrType: String = "skip-text",
    val ocrRenderType: String = "hocr",
    val sidecar: Boolean = false,
    val deskew: Boolean = false,
    val rotatePages: Boolean = false,
    val clean: Boolean = false,
    val cleanFinal: Boolean = false,
    val removeImagesAfter: Boolean = false,
)
