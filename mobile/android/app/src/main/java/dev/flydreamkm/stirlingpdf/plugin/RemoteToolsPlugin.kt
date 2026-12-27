package dev.flydreamkm.stirlingpdf.plugin

import android.net.Uri
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import dev.flydreamkm.stirlingpdf.adapter.AndroidPdfAdapter
import dev.flydreamkm.stirlingpdf.adapter.CachedOutputFile
import dev.flydreamkm.stirlingpdf.engine.PdfEngineException
import dev.flydreamkm.stirlingpdf.engine.PdfErrorCode
import dev.flydreamkm.stirlingpdf.remote.RemoteApiClient
import dev.flydreamkm.stirlingpdf.remote.RemoteApiException
import dev.flydreamkm.stirlingpdf.remote.RemoteCompressRequest
import dev.flydreamkm.stirlingpdf.remote.RemoteErrorCode
import dev.flydreamkm.stirlingpdf.remote.RemoteOcrRequest
import dev.flydreamkm.stirlingpdf.remote.ServerConfigMetadata
import dev.flydreamkm.stirlingpdf.remote.ServerConfigStore
import dev.flydreamkm.stirlingpdf.remote.StoredServerConfig
import dev.flydreamkm.stirlingpdf.remote.UrlSecurityPolicy
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Native Capacitor bridge for remote Stirling-PDF configuration, health probing,
 * streaming multipart compression, and OCR.
 *
 * Accepts only `content://` URIs and scalar metadata from WebView; PDF bytes never cross JS,
 * API keys are encrypted with AndroidKeyStore and never returned to WebView or logged.
 */
@CapacitorPlugin(name = "RemoteTools")
class RemoteToolsPlugin : Plugin() {

    private lateinit var adapter: AndroidPdfAdapter
    private lateinit var configStore: ServerConfigStore
    private lateinit var apiClient: RemoteApiClient
    private val workerExecutor: ExecutorService = Executors.newFixedThreadPool(2)

    override fun load() {
        super.load()
        adapter = AndroidPdfAdapter(context)
        configStore = ServerConfigStore(context)
        apiClient = RemoteApiClient(adapter.outputsDirectory)
    }

    override fun handleOnDestroy() {
        workerExecutor.shutdownNow()
        super.handleOnDestroy()
    }

    @PluginMethod
    fun getServerConfig(call: PluginCall) {
        workerExecutor.execute {
            try {
                val metadata = configStore.loadMetadata()
                call.resolve(metadata.toJsObject())
            } catch (ex: Throwable) {
                rejectStructured(call, ex)
            }
        }
    }

    @PluginMethod
    fun saveServerConfig(call: PluginCall) {
        val baseUrl = call.getString("baseUrl")
        val allowCleartextLocalHttp = call.getBoolean("allowCleartextLocalHttp", false) ?: false
        val apiKey = call.getString("apiKey")
        val clearApiKey = call.getBoolean("clearApiKey", false) ?: false
        val noAuth = call.getBoolean("noAuth", false) ?: false

        if (baseUrl.isNullOrBlank()) {
            rejectStructured(
                call,
                RemoteApiException(
                    code = RemoteErrorCode.INVALID_SERVER_URL,
                    message = "请输入有效的 Stirling-PDF 服务器地址。",
                ),
            )
            return
        }

        workerExecutor.execute {
            try {
                val saved = configStore.save(
                    rawUrl = baseUrl,
                    allowCleartextLocalHttp = allowCleartextLocalHttp,
                    apiKey = apiKey,
                    clearApiKey = clearApiKey,
                    noAuth = noAuth,
                )
                call.resolve(saved.toJsObject())
            } catch (ex: Throwable) {
                rejectStructured(call, ex)
            }
        }
    }

    @PluginMethod
    fun clearServerConfig(call: PluginCall) {
        workerExecutor.execute {
            try {
                configStore.clear()
                call.resolve(JSObject().put("configured", false))
            } catch (ex: Throwable) {
                rejectStructured(call, ex)
            }
        }
    }

    @PluginMethod
    fun clearApiKey(call: PluginCall) {
        workerExecutor.execute {
            try {
                val metadata = configStore.clearApiKey()
                call.resolve(metadata.toJsObject())
            } catch (ex: Throwable) {
                rejectStructured(call, ex)
            }
        }
    }

    @PluginMethod
    fun testConnection(call: PluginCall) {
        val overrideUrl = call.getString("baseUrl")?.trim()
        val hasOverrideUrl = !overrideUrl.isNullOrEmpty()
        val allowCleartextOverride = call.getBoolean("allowCleartextLocalHttp", false) ?: false
        val overrideApiKey = call.getString("apiKey")
        val noAuth = call.getBoolean("noAuth", false) ?: false
        val useSavedApiKey = call.getBoolean("useSavedApiKey", true) ?: true

        workerExecutor.execute {
            try {
                val config = if (hasOverrideUrl) {
                    val validated = UrlSecurityPolicy.validate(overrideUrl, allowCleartextOverride)
                    val effectiveKey = when {
                        noAuth -> null
                        !overrideApiKey.isNullOrBlank() -> overrideApiKey.trim()
                        useSavedApiKey -> configStore.load()?.apiKey
                        else -> null
                    }
                    StoredServerConfig(
                        baseUrl = validated.normalizedUrl,
                        allowCleartextLocalHttp = allowCleartextOverride,
                        apiKey = effectiveKey,
                    )
                } else {
                    requireSavedConfig()
                }

                val status = apiClient.checkStatus(config)
                call.resolve(
                    JSObject().apply {
                        put("status", status.status)
                        if (status.version != null) {
                            put("version", status.version)
                        } else {
                            put("version", JSONObjectNull())
                        }
                        put("latencyMs", status.latencyMs)
                    },
                )
            } catch (ex: Throwable) {
                rejectStructured(call, ex)
            }
        }
    }

    @PluginMethod
    fun compressPdf(call: PluginCall) {
        val uri = parseContentUri(call, "uri") ?: return
        val requestedFileName = call.getString("fileName")
        val optimizeLevel = parseStrictInt(call, "optimizeLevel", defaultValue = 5) ?: return
        val grayscale = call.getBoolean("grayscale", false) ?: false
        val linearize = call.getBoolean("linearize", false) ?: false

        workerExecutor.execute {
            try {
                val config = requireSavedConfig()
                val pickedMeta = adapter.resolvePickedFile(uri)
                val effectiveName = requestedFileName?.trim()?.ifEmpty { null } ?: pickedMeta.name

                val output = apiClient.compressPdf(
                    config = config,
                    request = RemoteCompressRequest(
                        inputSource = adapter.openUriInputSource(uri),
                        fileName = effectiveName,
                        contentLength = pickedMeta.size,
                        optimizeLevel = optimizeLevel,
                        grayscale = grayscale,
                        linearize = linearize,
                    ),
                )
                call.resolve(JSObject().put("files", listOf(output).toJsArray()))
            } catch (ex: Throwable) {
                rejectStructured(call, ex)
            }
        }
    }

    @PluginMethod
    fun ocrPdf(call: PluginCall) {
        val uri = parseContentUri(call, "uri") ?: return
        val requestedFileName = call.getString("fileName")
        val languages = parseLanguages(call) ?: return
        val ocrType = call.getString("ocrType")?.trim().orEmpty().ifEmpty { "skip-text" }
        val ocrRenderType = call.getString("ocrRenderType")?.trim().orEmpty().ifEmpty { "hocr" }
        val sidecar = call.getBoolean("sidecar", false) ?: false
        val deskew = call.getBoolean("deskew", false) ?: false
        val rotatePages = call.getBoolean("rotatePages", false) ?: false
        val clean = call.getBoolean("clean", false) ?: false
        val cleanFinal = call.getBoolean("cleanFinal", false) ?: false
        val removeImagesAfter = call.getBoolean("removeImagesAfter", false) ?: false

        workerExecutor.execute {
            try {
                val config = requireSavedConfig()
                val pickedMeta = adapter.resolvePickedFile(uri)
                val effectiveName = requestedFileName?.trim()?.ifEmpty { null } ?: pickedMeta.name

                val output = apiClient.ocrPdf(
                    config = config,
                    request = RemoteOcrRequest(
                        inputSource = adapter.openUriInputSource(uri),
                        fileName = effectiveName,
                        contentLength = pickedMeta.size,
                        languages = languages,
                        ocrType = ocrType,
                        ocrRenderType = ocrRenderType,
                        sidecar = sidecar,
                        deskew = deskew,
                        rotatePages = rotatePages,
                        clean = clean,
                        cleanFinal = cleanFinal,
                        removeImagesAfter = removeImagesAfter,
                    ),
                )
                call.resolve(JSObject().put("files", listOf(output).toJsArray()))
            } catch (ex: Throwable) {
                rejectStructured(call, ex)
            }
        }
    }

    private fun requireSavedConfig(): StoredServerConfig {
        return configStore.load() ?: throw RemoteApiException(
            code = RemoteErrorCode.SERVER_NOT_CONFIGURED,
            message = "尚未配置 Stirling-PDF 服务器地址，请先在服务器设置中完成配置。",
        )
    }

    private fun parseContentUri(call: PluginCall, key: String): Uri? {
        val raw = call.getString(key)?.trim().orEmpty()
        if (raw.isEmpty()) {
            rejectStructured(
                call,
                RemoteApiException(
                    code = RemoteErrorCode.INVALID_ARGUMENT,
                    message = "缺少源 PDF 文件的 content:// URI 参数。",
                ),
            )
            return null
        }
        val uri = Uri.parse(raw)
        if (!uri.scheme.equals("content", ignoreCase = true)) {
            rejectStructured(
                call,
                RemoteApiException(
                    code = RemoteErrorCode.INVALID_URI_SCHEME,
                    message = "远程任务仅接受 Android content:// URI，不支持文件路径或二进制数据。",
                ),
            )
            return null
        }
        return uri
    }

    private fun parseStrictInt(call: PluginCall, key: String, defaultValue: Int): Int? {
        if (!call.data.has(key) || call.data.isNull(key)) {
            return defaultValue
        }
        return when (val raw = call.data.opt(key)) {
            is Int -> raw
            is Long -> raw.toInt()
            is Double -> {
                val asInt = raw.toInt()
                if (asInt.toDouble() != raw) {
                    rejectStructured(
                        call,
                        RemoteApiException(
                            code = RemoteErrorCode.INVALID_ARGUMENT,
                            message = "参数 $key 必须为整数。",
                        ),
                    )
                    null
                } else {
                    asInt
                }
            }
            else -> {
                rejectStructured(
                    call,
                    RemoteApiException(
                        code = RemoteErrorCode.INVALID_ARGUMENT,
                        message = "参数 $key 必须为整数。",
                    ),
                )
                null
            }
        }
    }

    private fun parseLanguages(call: PluginCall): List<String>? {
        val array = call.getArray("languages")
        if (array == null) {
            rejectStructured(
                call,
                RemoteApiException(
                    code = RemoteErrorCode.INVALID_ARGUMENT,
                    message = "缺少 OCR 识别语言列表参数。",
                ),
            )
            return null
        }
        val languages = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val lang = array.optString(i, "").trim()
            if (lang.isNotEmpty()) {
                languages.add(lang)
            }
        }
        if (languages.isEmpty()) {
            rejectStructured(
                call,
                RemoteApiException(
                    code = RemoteErrorCode.INVALID_ARGUMENT,
                    message = "请至少选择一种 OCR 识别语言。",
                ),
            )
            return null
        }
        return languages
    }

    private fun ServerConfigMetadata?.toJsObject(): JSObject {
        if (this == null) {
            return JSObject().put("configured", false)
        }
        return JSObject().apply {
            put("configured", true)
            put("baseUrl", baseUrl)
            put("allowCleartextLocalHttp", allowCleartextLocalHttp)
            put("hasApiKey", hasApiKey)
        }
    }

    private fun List<CachedOutputFile>.toJsArray(): JSArray {
        val array = JSArray()
        for (file in this) {
            array.put(
                JSObject().apply {
                    put("id", file.id)
                    put("name", file.name)
                    put("path", file.path)
                    put("size", file.size)
                    put("mimeType", file.mimeType)
                    if (file.pageCount != null) {
                        put("pageCount", file.pageCount)
                    }
                },
            )
        }
        return array
    }

    private fun JSONObjectNull(): Any = org.json.JSONObject.NULL

    private fun rejectStructured(call: PluginCall, error: Throwable) {
        val structured = when (error) {
            is RemoteApiException -> error
            is PdfEngineException -> RemoteApiException(
                code = when (error.code) {
                    PdfErrorCode.FILE_NOT_FOUND -> RemoteErrorCode.FILE_NOT_FOUND
                    PdfErrorCode.SECURITY_ERROR -> RemoteErrorCode.SECURITY_ERROR
                    PdfErrorCode.INVALID_ARGUMENT -> RemoteErrorCode.INVALID_ARGUMENT
                    else -> RemoteErrorCode.IO_ERROR
                },
                message = error.message,
                cause = error,
            )
            is SecurityException -> RemoteApiException(
                code = RemoteErrorCode.SECURITY_ERROR,
                message = error.message ?: "缺少文件读取权限，请重新选择 PDF 文件。",
                cause = error,
            )
            is IOException -> RemoteApiException(
                code = RemoteErrorCode.IO_ERROR,
                message = "网络或文件读写失败，请稍后重试。",
                cause = error,
            )
            else -> RemoteApiException(
                code = RemoteErrorCode.IO_ERROR,
                message = error.message ?: "远程任务执行失败，请稍后重试。",
                cause = error,
            )
        }

        val data = JSObject().apply {
            put("code", structured.code.name)
            put("message", structured.message)
            if (structured.httpStatus != null) {
                put("httpStatus", structured.httpStatus)
            }
            if (structured.details.isNotEmpty()) {
                val detailsObj = JSObject()
                structured.details.forEach { (k, v) -> detailsObj.put(k, v) }
                put("details", detailsObj)
            }
        }
        call.reject(structured.message, structured.code.name, data)
    }
}
