package dev.flydreamkm.stirlingpdf.remote

import dev.flydreamkm.stirlingpdf.adapter.CachedOutputFile
import dev.flydreamkm.stirlingpdf.engine.PdfEngineException
import dev.flydreamkm.stirlingpdf.engine.PdfErrorCode
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.cert.CertificateException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Native OkHttp client for Stirling-PDF remote endpoints:
 * - `GET /api/v1/info/status`
 * - `POST /api/v1/misc/compress-pdf`
 * - `POST /api/v1/misc/ocr-pdf`
 *
 * Uses streaming multipart uploads, streams responses directly to temp files inside
 * `cacheDir/pdf_outputs/<jobId>/` before atomic rename, enforces [UrlSecurityPolicy] on every
 * request (including redirects), relies strictly on system-trusted TLS certificates, and never
 * logs or leaks `X-API-KEY`.
 */
class RemoteApiClient(
    private val outputsRootDir: File,
    private val baseClient: OkHttpClient = defaultOkHttpClient(),
) {

    fun checkStatus(config: StoredServerConfig): ServerStatusResponse {
        val validated = UrlSecurityPolicy.validate(config.baseUrl, config.allowCleartextLocalHttp)
        val client = buildScopedClient(
            allowCleartextLocalHttp = config.allowCleartextLocalHttp,
            probeTimeouts = true,
            expectedOrigin = originOf(validated.normalizedUrl),
        )
        val requestBuilder = Request.Builder()
            .url("${validated.normalizedUrl}$STATUS_PATH")
            .get()
            .header("Accept", "application/json")
        applyApiKeyHeader(requestBuilder, config.apiKey)

        val startedNs = System.nanoTime()
        return executeSafely(config.apiKey) {
            client.newCall(requestBuilder.build()).execute().use { response ->
                val latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs)
                    .coerceAtLeast(0L)
                if (!response.isSuccessful) {
                    throw mapHttpError(response, config.apiKey)
                }
                val bodyText = readLimitedUtf8(response, MAX_STATUS_BODY_BYTES)
                val parsed = runCatching { JSONObject(bodyText) }.getOrNull()
                    ?: throw RemoteApiException(
                        code = RemoteErrorCode.REMOTE_INVALID_RESPONSE,
                        message = "探活响应不是有效的 JSON，请确认地址指向 Stirling-PDF 服务器。",
                    )
                val status = parsed.optString("status", "").trim()
                if (status.isEmpty()) {
                    throw RemoteApiException(
                        code = RemoteErrorCode.REMOTE_INVALID_RESPONSE,
                        message = "探活响应缺少 status 字段，目标服务可能不是 Stirling-PDF。",
                    )
                }
                val version = parsed.optString("version", "").trim().ifEmpty { null }
                ServerStatusResponse(
                    status = status,
                    version = version,
                    latencyMs = latencyMs,
                )
            }
        }
    }

    fun compressPdf(
        config: StoredServerConfig,
        request: RemoteCompressRequest,
    ): CachedOutputFile {
        if (request.optimizeLevel !in 1..9) {
            throw RemoteApiException(
                code = RemoteErrorCode.INVALID_ARGUMENT,
                message = "压缩级别必须为 1 到 9 之间的整数。",
            )
        }
        val validated = UrlSecurityPolicy.validate(config.baseUrl, config.allowCleartextLocalHttp)
        val uploadName = ResponseFileResolver.sanitizeUploadFileName(request.fileName)
        val fallbackStem = "${uploadName.removeSuffix(".pdf")}_compressed"

        val multipartBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "fileInput",
                uploadName,
                StreamingInputRequestBody(
                    inputSource = request.inputSource,
                    mediaType = PDF_MEDIA_TYPE,
                    knownLength = request.contentLength,
                ),
            )
            .addFormDataPart("optimizeLevel", request.optimizeLevel.toString())
            .addFormDataPart("grayscale", request.grayscale.toString())
            .addFormDataPart("linearize", request.linearize.toString())
            .build()

        val httpRequest = Request.Builder()
            .url("${validated.normalizedUrl}$COMPRESS_PATH")
            .post(multipartBody)
        applyApiKeyHeader(httpRequest, config.apiKey)

        val client = buildScopedClient(
            allowCleartextLocalHttp = config.allowCleartextLocalHttp,
            probeTimeouts = false,
            expectedOrigin = originOf(validated.normalizedUrl),
        )

        return executeSafely(config.apiKey) {
            client.newCall(httpRequest.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    throw mapHttpError(response, config.apiKey)
                }
                streamResponseToOutputFile(
                    response = response,
                    fallbackStem = fallbackStem,
                    defaultMimeType = ResponseFileResolver.MIME_PDF,
                )
            }
        }
    }

    fun ocrPdf(
        config: StoredServerConfig,
        request: RemoteOcrRequest,
    ): CachedOutputFile {
        val cleanedLanguages = request.languages
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (cleanedLanguages.isEmpty()) {
            throw RemoteApiException(
                code = RemoteErrorCode.INVALID_ARGUMENT,
                message = "请至少选择一种 OCR 识别语言。",
            )
        }
        for (lang in cleanedLanguages) {
            if (!LANGUAGE_CODE_REGEX.matches(lang)) {
                throw RemoteApiException(
                    code = RemoteErrorCode.INVALID_ARGUMENT,
                    message = "OCR 语言代码格式无效：$lang",
                )
            }
        }
        if (request.ocrType !in ALLOWED_OCR_TYPES) {
            throw RemoteApiException(
                code = RemoteErrorCode.INVALID_ARGUMENT,
                message = "OCR 模式仅支持 skip-text、force-ocr 或 Normal。",
            )
        }
        if (request.ocrRenderType !in ALLOWED_OCR_RENDER_TYPES) {
            throw RemoteApiException(
                code = RemoteErrorCode.INVALID_ARGUMENT,
                message = "OCR 渲染模式仅支持 hocr 或 sandwich。",
            )
        }

        val validated = UrlSecurityPolicy.validate(config.baseUrl, config.allowCleartextLocalHttp)
        val uploadName = ResponseFileResolver.sanitizeUploadFileName(request.fileName)
        val fallbackStem = "${uploadName.removeSuffix(".pdf")}_ocr"

        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "fileInput",
                uploadName,
                StreamingInputRequestBody(
                    inputSource = request.inputSource,
                    mediaType = PDF_MEDIA_TYPE,
                    knownLength = request.contentLength,
                ),
            )

        // Matches upstream frontend objectToFormData and Spring @ModelAttribute List<String> binding:
        // each language is appended as a repeated multipart field named "languages".
        for (lang in cleanedLanguages) {
            bodyBuilder.addFormDataPart("languages", lang)
        }

        bodyBuilder
            .addFormDataPart("ocrType", request.ocrType)
            .addFormDataPart("ocrRenderType", request.ocrRenderType)
            .addFormDataPart("sidecar", request.sidecar.toString())
            .addFormDataPart("deskew", request.deskew.toString())
            .addFormDataPart("rotatePages", request.rotatePages.toString())
            .addFormDataPart("clean", request.clean.toString())
            .addFormDataPart("cleanFinal", request.cleanFinal.toString())
            .addFormDataPart("removeImagesAfter", request.removeImagesAfter.toString())

        val httpRequest = Request.Builder()
            .url("${validated.normalizedUrl}$OCR_PATH")
            .post(bodyBuilder.build())
        applyApiKeyHeader(httpRequest, config.apiKey)

        val client = buildScopedClient(
            allowCleartextLocalHttp = config.allowCleartextLocalHttp,
            probeTimeouts = false,
            expectedOrigin = originOf(validated.normalizedUrl),
        )

        val defaultMime = if (request.sidecar) {
            ResponseFileResolver.MIME_ZIP
        } else {
            ResponseFileResolver.MIME_PDF
        }

        return executeSafely(config.apiKey) {
            client.newCall(httpRequest.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    throw mapHttpError(response, config.apiKey)
                }
                streamResponseToOutputFile(
                    response = response,
                    fallbackStem = fallbackStem,
                    defaultMimeType = defaultMime,
                )
            }
        }
    }

    private fun buildScopedClient(
        allowCleartextLocalHttp: Boolean,
        probeTimeouts: Boolean,
        expectedOrigin: String,
    ): OkHttpClient {
        val policyInterceptor = UrlPolicyInterceptor(
            allowCleartextLocalHttp = allowCleartextLocalHttp,
            expectedOrigin = expectedOrigin,
        )
        val builder = baseClient.newBuilder()
            .followSslRedirects(false)
            .addInterceptor(policyInterceptor)
            .addNetworkInterceptor(policyInterceptor)

        if (probeTimeouts) {
            builder
                .connectTimeout(PROBE_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(PROBE_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(PROBE_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(PROBE_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        }
        return builder.build()
    }

    private fun applyApiKeyHeader(builder: Request.Builder, apiKey: String?) {
        val trimmed = apiKey?.trim().orEmpty()
        if (trimmed.isNotEmpty()) {
            builder.header(API_KEY_HEADER, trimmed)
        }
    }

    private fun streamResponseToOutputFile(
        response: Response,
        fallbackStem: String,
        defaultMimeType: String?,
    ): CachedOutputFile {
        val body = response.body ?: throw RemoteApiException(
            code = RemoteErrorCode.REMOTE_INVALID_RESPONSE,
            message = "服务器未返回响应正文。",
        )

        val jobDir = File(outputsRootDir, UUID.randomUUID().toString())
        if (!jobDir.exists() && !jobDir.mkdirs()) {
            throw RemoteApiException(
                code = RemoteErrorCode.IO_ERROR,
                message = "无法创建任务输出缓存目录。",
            )
        }

        val tempFile = File(jobDir, ".download_${UUID.randomUUID()}.tmp")
        var moved = false
        try {
            val headerSample = ByteArray(MAGIC_SAMPLE_BYTES)
            var headerSampleLen = 0
            var totalBytes = 0L

            body.byteStream().use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(STREAM_BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        if (headerSampleLen < headerSample.size) {
                            val toCopy = minOf(read, headerSample.size - headerSampleLen)
                            System.arraycopy(buffer, 0, headerSample, headerSampleLen, toCopy)
                            headerSampleLen += toCopy
                        }
                        output.write(buffer, 0, read)
                        totalBytes += read
                    }
                    output.flush()
                }
            }

            if (totalBytes <= 0L) {
                throw RemoteApiException(
                    code = RemoteErrorCode.REMOTE_INVALID_RESPONSE,
                    message = "服务器返回了空输出文件。",
                )
            }

            val dispositionName = ResponseFileResolver.parseContentDispositionFileName(
                response.header("Content-Disposition"),
            )
            val mimeType = ResponseFileResolver.resolveOutputMimeType(
                contentTypeHeader = response.header("Content-Type"),
                contentDispositionFileName = dispositionName,
                leadingBytes = headerSample,
                leadingLength = headerSampleLen,
                fallbackMimeType = defaultMimeType,
            )
            val requiredExt = ResponseFileResolver.extensionForMimeType(mimeType)
            val finalName = ResponseFileResolver.sanitizeFileName(
                rawFileName = dispositionName,
                fallbackStem = fallbackStem,
                requiredExtension = requiredExt,
            )
            val finalFile = File(jobDir, finalName)

            atomicMove(tempFile, finalFile)
            moved = true

            return CachedOutputFile(
                id = UUID.randomUUID().toString(),
                name = finalFile.name,
                path = finalFile.absolutePath,
                size = totalBytes,
                pageCount = null,
                mimeType = mimeType,
            )
        } finally {
            if (!moved) {
                runCatching { tempFile.delete() }
                runCatching { jobDir.deleteRecursively() }
            }
        }
    }

    private fun atomicMove(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    private fun <T> executeSafely(secretApiKey: String?, block: () -> T): T {
        return try {
            block()
        } catch (ex: RemoteApiException) {
            throw ex
        } catch (ex: PdfEngineException) {
            throw mapPdfEngineException(ex)
        } catch (ex: Throwable) {
            throw mapTransportException(ex, secretApiKey)
        }
    }

    private fun mapPdfEngineException(ex: PdfEngineException): RemoteApiException {
        val code = when (ex.code) {
            PdfErrorCode.FILE_NOT_FOUND -> RemoteErrorCode.FILE_NOT_FOUND
            PdfErrorCode.SECURITY_ERROR -> RemoteErrorCode.SECURITY_ERROR
            PdfErrorCode.INVALID_ARGUMENT -> RemoteErrorCode.INVALID_ARGUMENT
            else -> RemoteErrorCode.IO_ERROR
        }
        return RemoteApiException(
            code = code,
            message = ex.message,
            cause = ex,
        )
    }

    private fun mapHttpError(response: Response, secretApiKey: String?): RemoteApiException {
        val statusCode = response.code
        val snippet = extractSafeErrorSnippet(response, secretApiKey)
        val (errorCode, baseMessage) = when (statusCode) {
            400 -> RemoteErrorCode.REMOTE_BAD_REQUEST to "请求参数无效（400），请检查 PDF 文件或工具参数。"
            401 -> RemoteErrorCode.REMOTE_UNAUTHORIZED to "服务器认证失败（401），请检查 X-API-KEY 是否正确或已过期。"
            403 -> RemoteErrorCode.REMOTE_FORBIDDEN to "服务器拒绝访问（403），当前凭据无权访问或服务端未启用该功能。"
            413 -> RemoteErrorCode.REMOTE_PAYLOAD_TOO_LARGE to "PDF 文件过大（413），超出服务器允许的上传体积限制。"
            500 -> RemoteErrorCode.REMOTE_SERVER_ERROR to "服务器内部处理错误（500），请稍后重试或检查 Stirling-PDF 服务端日志。"
            503 -> RemoteErrorCode.REMOTE_SERVICE_UNAVAILABLE to "服务器暂不可用（503），可能正在维护、启动或资源过载。"
            else -> RemoteErrorCode.REMOTE_HTTP_ERROR to "服务器返回异常状态（HTTP $statusCode）。"
        }

        val fullMessage = if (snippet != null && statusCode in setOf(400, 403, 500, 503)) {
            "$baseMessage（$snippet）"
        } else {
            baseMessage
        }

        val details = buildMap<String, Any?> {
            put("httpStatus", statusCode)
            if (snippet != null) {
                put("serverDetail", snippet)
            }
        }
        return RemoteApiException(
            code = errorCode,
            message = fullMessage,
            httpStatus = statusCode,
            details = details,
        )
    }

    private fun mapTransportException(ex: Throwable, secretApiKey: String?): RemoteApiException {
        if (containsCause(ex, SSLException::class.java) || containsCause(ex, CertificateException::class.java)) {
            return RemoteApiException(
                code = RemoteErrorCode.TLS_ERROR,
                message = "TLS 证书校验失败，服务器证书不受系统信任或域名不匹配，已拒绝连接（不支持跳过证书校验）。",
                cause = ex,
            )
        }
        if (containsCause(ex, SocketTimeoutException::class.java) ||
            (ex is InterruptedIOException && ex.message?.contains("timeout", ignoreCase = true) == true)
        ) {
            return RemoteApiException(
                code = RemoteErrorCode.REMOTE_TIMEOUT,
                message = "连接或处理超时，大文件压缩/OCR 耗时较长或网络不稳定，请稍后重试。",
                cause = ex,
            )
        }
        if (containsCause(ex, UnknownHostException::class.java) ||
            containsCause(ex, ConnectException::class.java) ||
            containsCause(ex, NoRouteToHostException::class.java) ||
            containsCause(ex, SocketException::class.java)
        ) {
            return RemoteApiException(
                code = RemoteErrorCode.REMOTE_NETWORK_ERROR,
                message = "无法连接到 Stirling-PDF 服务器，请检查服务器地址与网络连接。",
                cause = ex,
            )
        }
        val safeDetail = redactSecret(ex.message, secretApiKey)
        val message = if (safeDetail.isNullOrBlank()) {
            "网络传输或文件读写失败，请稍后重试。"
        } else {
            "网络传输或文件读写失败：$safeDetail"
        }
        return RemoteApiException(
            code = RemoteErrorCode.IO_ERROR,
            message = message,
            cause = ex,
        )
    }

    private fun extractSafeErrorSnippet(response: Response, secretApiKey: String?): String? {
        val raw = runCatching { readLimitedUtf8(response, MAX_ERROR_BODY_BYTES) }.getOrNull()?.trim()
        if (raw.isNullOrEmpty()) {
            return null
        }
        val candidate = if (raw.startsWith("{")) {
            runCatching {
                val json = JSONObject(raw)
                json.optString("message", "").trim()
                    .ifEmpty { json.optString("error", "").trim() }
                    .ifEmpty { json.optString("detail", "").trim() }
            }.getOrDefault("")
        } else if (raw.startsWith("<")) {
            ""
        } else {
            raw
        }
        val redacted = redactSecret(candidate, secretApiKey)
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            .orEmpty()
        if (redacted.isEmpty()) {
            return null
        }
        return if (redacted.length > MAX_ERROR_SNIPPET_CHARS) {
            redacted.take(MAX_ERROR_SNIPPET_CHARS) + "…"
        } else {
            redacted
        }
    }

    private fun readLimitedUtf8(response: Response, maxBytes: Int): String {
        val body = response.body ?: return ""
        val out = ByteArrayOutputStream()
        body.byteStream().use { input ->
            val buf = ByteArray(1024)
            var remaining = maxBytes
            while (remaining > 0) {
                val read = input.read(buf, 0, minOf(buf.size, remaining))
                if (read <= 0) break
                out.write(buf, 0, read)
                remaining -= read
            }
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    private fun redactSecret(text: String?, secretApiKey: String?): String? {
        if (text == null) return null
        val secret = secretApiKey?.trim().orEmpty()
        if (secret.isEmpty()) return text
        return text.replace(secret, "[REDACTED]")
    }

    private fun containsCause(throwable: Throwable, target: Class<out Throwable>): Boolean {
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < 16) {
            if (target.isInstance(current)) {
                return true
            }
            current = current.cause
            depth += 1
        }
        return false
    }

    private fun originOf(normalizedUrl: String): String {
        val parsed = normalizedUrl.toHttpUrlOrNull() ?: return normalizedUrl
        return "${parsed.scheme}://${parsed.host}:${parsed.port}"
    }

    private class UrlPolicyInterceptor(
        private val allowCleartextLocalHttp: Boolean,
        private val expectedOrigin: String,
    ) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            UrlSecurityPolicy.validateRequestUrl(request.url.toString(), allowCleartextLocalHttp)
            val requestOrigin = "${request.url.scheme}://${request.url.host}:${request.url.port}"
            if (request.header(API_KEY_HEADER) != null && requestOrigin != expectedOrigin) {
                throw RemoteApiException(
                    code = RemoteErrorCode.SECURITY_ERROR,
                    message = "已阻止携带 X-API-KEY 的跨源重定向请求。",
                )
            }
            return chain.proceed(request)
        }
    }

    companion object {
        const val STATUS_PATH = "/api/v1/info/status"
        const val COMPRESS_PATH = "/api/v1/misc/compress-pdf"
        const val OCR_PATH = "/api/v1/misc/ocr-pdf"
        const val API_KEY_HEADER = "X-API-KEY"

        val ALLOWED_OCR_TYPES: Set<String> = setOf("skip-text", "force-ocr", "Normal")
        val ALLOWED_OCR_RENDER_TYPES: Set<String> = setOf("hocr", "sandwich")
        private val LANGUAGE_CODE_REGEX = Regex("^[a-zA-Z0-9_-]{2,20}$")
        private val PDF_MEDIA_TYPE = ResponseFileResolver.MIME_PDF.toMediaType()

        private const val STREAM_BUFFER_SIZE = 8192
        private const val MAGIC_SAMPLE_BYTES = 32
        private const val MAX_STATUS_BODY_BYTES = 8192
        private const val MAX_ERROR_BODY_BYTES = 2048
        private const val MAX_ERROR_SNIPPET_CHARS = 180

        private const val PROBE_CONNECT_TIMEOUT_SECONDS = 10L
        private const val PROBE_WRITE_TIMEOUT_SECONDS = 10L
        private const val PROBE_READ_TIMEOUT_SECONDS = 15L
        private const val PROBE_CALL_TIMEOUT_SECONDS = 20L

        fun defaultOkHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(120, TimeUnit.SECONDS)
                .readTimeout(300, TimeUnit.SECONDS)
                .callTimeout(360, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(false)
                .build()
        }
    }
}
