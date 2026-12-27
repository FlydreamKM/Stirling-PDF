package dev.flydreamkm.stirlingpdf.plugin

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.result.ActivityResult
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.ActivityCallback
import com.getcapacitor.annotation.CapacitorPlugin
import dev.flydreamkm.stirlingpdf.adapter.AndroidPdfAdapter
import dev.flydreamkm.stirlingpdf.adapter.CachedOutputFile
import dev.flydreamkm.stirlingpdf.engine.PageRange
import dev.flydreamkm.stirlingpdf.engine.PageRotation
import dev.flydreamkm.stirlingpdf.engine.PdfEngineException
import dev.flydreamkm.stirlingpdf.engine.PdfErrorCode
import org.json.JSONException
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Native Capacitor bridge exposing streaming offline PDF operations without transferring
 * PDF bytes or base64 payloads across the WebView boundary.
 */
@CapacitorPlugin(name = "PdfTools")
class PdfToolsPlugin : Plugin() {

    private lateinit var adapter: AndroidPdfAdapter
    private val workerExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    override fun load() {
        super.load()
        adapter = AndroidPdfAdapter(context)
    }

    override fun handleOnDestroy() {
        workerExecutor.shutdownNow()
        super.handleOnDestroy()
    }

    @PluginMethod
    fun pickPdfs(call: PluginCall) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/pdf"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
        }
        startActivityForResult(call, intent, "handlePickPdfsResult")
    }

    @ActivityCallback
    fun handlePickPdfsResult(call: PluginCall?, result: ActivityResult) {
        if (call == null) {
            return
        }
        val data = result.data
        if (result.resultCode != Activity.RESULT_OK || data == null) {
            rejectStructured(
                call,
                PdfEngineException(PdfErrorCode.CANCELLED, "已取消选择 PDF 文件"),
            )
            return
        }

        val selectedUris = extractSelectedUris(data)
        if (selectedUris.isEmpty()) {
            rejectStructured(
                call,
                PdfEngineException(PdfErrorCode.CANCELLED, "未选择任何 PDF 文件"),
            )
            return
        }

        workerExecutor.execute {
            try {
                val filesArray = JSArray()
                for (uri in selectedUris) {
                    val info = adapter.resolvePickedFile(uri)
                    filesArray.put(
                        JSObject().apply {
                            put("uri", info.uri)
                            put("name", info.name)
                            put("size", info.size)
                        },
                    )
                }
                call.resolve(JSObject().put("files", filesArray))
            } catch (ex: Throwable) {
                rejectStructured(call, ex)
            }
        }
    }

    @PluginMethod
    fun mergePdfs(call: PluginCall) {
        val uris = parseUriList(call) ?: return
        val outputName = call.getString("outputName")

        workerExecutor.execute {
            try {
                val outputs = adapter.mergeUris(uris, outputName)
                call.resolve(JSObject().put("files", outputs.toJsArray()))
            } catch (ex: Throwable) {
                rejectStructured(call, ex)
            }
        }
    }

    @PluginMethod
    fun splitPdf(call: PluginCall) {
        val uri = parseRequiredUri(call, "uri") ?: return
        val ranges = parseRanges(call) ?: return
        val outputPrefix = call.getString("outputPrefix")

        workerExecutor.execute {
            try {
                val outputs = adapter.splitUri(uri, ranges, outputPrefix)
                call.resolve(JSObject().put("files", outputs.toJsArray()))
            } catch (ex: Throwable) {
                rejectStructured(call, ex)
            }
        }
    }

    @PluginMethod
    fun rotatePdf(call: PluginCall) {
        val uri = parseRequiredUri(call, "uri") ?: return
        val rotations = parseRotations(call) ?: return
        val outputName = call.getString("outputName")

        workerExecutor.execute {
            try {
                val outputs = adapter.rotateUri(uri, rotations, outputName)
                call.resolve(JSObject().put("files", outputs.toJsArray()))
            } catch (ex: Throwable) {
                rejectStructured(call, ex)
            }
        }
    }

    @PluginMethod
    fun saveToDownloads(call: PluginCall) {
        val path = call.getString("path")
        if (path.isNullOrBlank()) {
            rejectStructured(
                call,
                PdfEngineException(PdfErrorCode.INVALID_ARGUMENT, "缺少要保存的缓存文件路径"),
            )
            return
        }
        val displayName = call.getString("displayName")
        val mimeType = call.getString("mimeType")

        workerExecutor.execute {
            try {
                val saved = adapter.saveToDownloads(path, displayName, mimeType)
                call.resolve(
                    JSObject().apply {
                        put("savedUri", saved.savedUri)
                        put("displayName", saved.displayName)
                    },
                )
            } catch (ex: Throwable) {
                rejectStructured(call, ex)
            }
        }
    }

    @PluginMethod
    fun shareResult(call: PluginCall) {
        val path = call.getString("path")
        if (path.isNullOrBlank()) {
            rejectStructured(
                call,
                PdfEngineException(PdfErrorCode.INVALID_ARGUMENT, "缺少要分享的缓存文件路径"),
            )
            return
        }
        val title = call.getString("title")
        val mimeType = call.getString("mimeType")

        try {
            val chooserIntent = adapter.createShareIntent(path, title, mimeType)
            val hostActivity = activity
            if (hostActivity != null) {
                hostActivity.startActivity(chooserIntent)
            } else {
                chooserIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(chooserIntent)
            }
            call.resolve()
        } catch (ex: Throwable) {
            rejectStructured(call, ex)
        }
    }

    private fun extractSelectedUris(data: Intent): List<Uri> {
        val uris = mutableListOf<Uri>()
        val clipData = data.clipData
        if (clipData != null && clipData.itemCount > 0) {
            for (i in 0 until clipData.itemCount) {
                clipData.getItemAt(i)?.uri?.let { uris.add(it) }
            }
        } else {
            data.data?.let { uris.add(it) }
        }
        return uris
    }

    private fun parseRequiredUri(call: PluginCall, key: String): Uri? {
        val raw = call.getString(key)?.trim()
        if (raw.isNullOrEmpty()) {
            rejectStructured(
                call,
                PdfEngineException(PdfErrorCode.INVALID_ARGUMENT, "缺少有效的 PDF URI 参数"),
            )
            return null
        }
        return Uri.parse(raw)
    }

    private fun parseUriList(call: PluginCall): List<Uri>? {
        val array = call.getArray("uris")
        if (array == null) {
            rejectStructured(
                call,
                PdfEngineException(PdfErrorCode.INSUFFICIENT_FILES, "缺少待合并的 PDF URI 列表"),
            )
            return null
        }
        val uris = mutableListOf<Uri>()
        for (i in 0 until array.length()) {
            val raw = array.optString(i, "").trim()
            if (raw.isNotEmpty()) {
                uris.add(Uri.parse(raw))
            }
        }
        return uris
    }

    private fun parseRanges(call: PluginCall): List<PageRange>? {
        val array = call.getArray("ranges")
        if (array == null) {
            rejectStructured(
                call,
                PdfEngineException(PdfErrorCode.EMPTY_PAGE_RANGES, "缺少页码范围参数"),
            )
            return null
        }
        return try {
            val ranges = mutableListOf<PageRange>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                if (!obj.has("start") || !obj.has("end")) {
                    throw PdfEngineException(
                        PdfErrorCode.INVALID_PAGE_RANGE,
                        "页码范围项必须同时包含 start 和 end",
                    )
                }
                val start = parseStrictInt(obj.get("start"), "start")
                val end = parseStrictInt(obj.get("end"), "end")
                ranges.add(PageRange(start = start, end = end))
            }
            ranges
        } catch (ex: PdfEngineException) {
            rejectStructured(call, ex)
            null
        } catch (ex: JSONException) {
            rejectStructured(
                call,
                PdfEngineException(PdfErrorCode.INVALID_PAGE_RANGE, "页码范围 JSON 格式无效", cause = ex),
            )
            null
        }
    }

    private fun parseRotations(call: PluginCall): List<PageRotation>? {
        val array = call.getArray("rotations")
        if (array == null) {
            rejectStructured(
                call,
                PdfEngineException(PdfErrorCode.EMPTY_ROTATIONS, "缺少页面旋转规则参数"),
            )
            return null
        }
        return try {
            val rotations = mutableListOf<PageRotation>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                if (!obj.has("page") || !obj.has("degrees")) {
                    throw PdfEngineException(
                        PdfErrorCode.INVALID_ARGUMENT,
                        "旋转规则必须同时包含 page 和 degrees",
                    )
                }
                val page = parseStrictInt(obj.get("page"), "page")
                val degrees = parseStrictInt(obj.get("degrees"), "degrees")
                rotations.add(PageRotation(page = page, degrees = degrees))
            }
            rotations
        } catch (ex: PdfEngineException) {
            rejectStructured(call, ex)
            null
        } catch (ex: JSONException) {
            rejectStructured(
                call,
                PdfEngineException(PdfErrorCode.INVALID_ARGUMENT, "旋转规则 JSON 格式无效", cause = ex),
            )
            null
        }
    }

    private fun parseStrictInt(value: Any?, fieldName: String): Int {
        return when (value) {
            is Int -> value
            is Long -> value.toInt()
            is Double -> {
                val intVal = value.toInt()
                if (intVal.toDouble() != value) {
                    throw PdfEngineException(
                        PdfErrorCode.INVALID_ARGUMENT,
                        "参数 $fieldName 必须为整数",
                    )
                }
                intVal
            }
            else -> throw PdfEngineException(
                PdfErrorCode.INVALID_ARGUMENT,
                "参数 $fieldName 必须为整数",
            )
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

    private fun rejectStructured(call: PluginCall, error: Throwable) {
        val structured = when (error) {
            is PdfEngineException -> error
            is SecurityException -> PdfEngineException(
                code = PdfErrorCode.SECURITY_ERROR,
                message = error.message ?: "缺少文件访问权限",
                cause = error,
            )
            is IOException -> PdfEngineException(
                code = PdfErrorCode.IO_ERROR,
                message = error.message ?: "文件读写失败",
                cause = error,
            )
            else -> PdfEngineException(
                code = PdfErrorCode.PDF_PROCESSING_ERROR,
                message = error.message ?: "PDF 处理失败",
                cause = error,
            )
        }

        val data = JSObject().apply {
            put("code", structured.code.name)
            put("message", structured.message)
            if (structured.details.isNotEmpty()) {
                val detailsObj = JSObject()
                structured.details.forEach { (k, v) -> detailsObj.put(k, v) }
                put("details", detailsObj)
            }
        }
        call.reject(structured.message, structured.code.name, data)
    }
}
