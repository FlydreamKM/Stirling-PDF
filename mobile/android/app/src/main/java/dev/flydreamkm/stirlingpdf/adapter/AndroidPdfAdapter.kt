package dev.flydreamkm.stirlingpdf.adapter

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import dev.flydreamkm.stirlingpdf.engine.PageRange
import dev.flydreamkm.stirlingpdf.engine.PageRotation
import dev.flydreamkm.stirlingpdf.engine.PdfBoxEngine
import dev.flydreamkm.stirlingpdf.engine.PdfEngine
import dev.flydreamkm.stirlingpdf.engine.PdfEngineException
import dev.flydreamkm.stirlingpdf.engine.PdfErrorCode
import dev.flydreamkm.stirlingpdf.engine.PdfInputSource
import dev.flydreamkm.stirlingpdf.engine.PdfOperationOutput
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class PickedFileInfo(
    val uri: String,
    val name: String,
    val size: Long,
)

data class CachedOutputFile(
    val id: String,
    val name: String,
    val path: String,
    val size: Long,
    val pageCount: Int? = null,
    val mimeType: String = AndroidPdfAdapter.PDF_MIME_TYPE,
)

data class SavedDownloadInfo(
    val savedUri: String,
    val displayName: String,
)

/**
 * Android platform adapter that bridges ContentResolver, app cache storage, MediaStore,
 * and FileProvider to both the offline [PdfEngine] and remote output files (PDF / ZIP / TXT).
 */
class AndroidPdfAdapter(
    private val context: Context,
    private val engine: PdfEngine = PdfBoxEngine(),
) {
    private val appContext: Context = context.applicationContext
    private val outputsRootDir: File = File(appContext.cacheDir, OUTPUTS_DIR_NAME)

    val outputsDirectory: File
        get() = outputsRootDir

    fun ensureInitialized() {
        if (pdfBoxInitialized.compareAndSet(false, true)) {
            PDFBoxResourceLoader.init(appContext)
        }
    }

    fun resolvePickedFile(uri: Uri): PickedFileInfo {
        takePersistableReadPermissionBestEffort(uri)

        var displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "document.pdf"
        var size = -1L

        try {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                        displayName = cursor.getString(nameIndex)
                    }
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        size = cursor.getLong(sizeIndex)
                    }
                }
            }
        } catch (ex: SecurityException) {
            throw PdfEngineException(
                code = PdfErrorCode.SECURITY_ERROR,
                message = "没有权限读取所选 PDF 文件元数据",
                cause = ex,
            )
        }

        return PickedFileInfo(
            uri = uri.toString(),
            name = displayName,
            size = size,
        )
    }

    fun openUriInputSource(uri: Uri): PdfInputSource = uriInputSource(uri)

    fun mergeUris(
        uris: List<Uri>,
        outputName: String?,
    ): List<CachedOutputFile> {
        ensureInitialized()
        val jobDir = createJobDirectory()
        val safeName = sanitizeFileName(outputName, defaultName = "merged.pdf", ensurePdf = true)
        val outputFile = File(jobDir, safeName)

        val sources = uris.map { uri -> uriInputSource(uri) }
        val result = engine.merge(sources, outputFile)
        return listOf(toCachedOutputFile(result))
    }

    fun splitUri(
        uri: Uri,
        ranges: List<PageRange>,
        outputPrefix: String?,
    ): List<CachedOutputFile> {
        ensureInitialized()
        val jobDir = createJobDirectory()
        val safePrefix = sanitizeFileName(outputPrefix, defaultName = "split", ensurePdf = false)
            .removeSuffix(".pdf")
            .ifBlank { "split" }

        val results = engine.split(
            source = uriInputSource(uri),
            ranges = ranges,
            outputFileFactory = { index, range ->
                val suffix = if (range.start == range.end) {
                    "p${range.start}"
                } else {
                    "p${range.start}-${range.end}"
                }
                File(jobDir, "${safePrefix}_${index + 1}_${suffix}.pdf")
            },
        )

        return results.map { toCachedOutputFile(it) }
    }

    fun rotateUri(
        uri: Uri,
        rotations: List<PageRotation>,
        outputName: String?,
    ): List<CachedOutputFile> {
        ensureInitialized()
        val jobDir = createJobDirectory()
        val safeName = sanitizeFileName(outputName, defaultName = "rotated.pdf", ensurePdf = true)
        val outputFile = File(jobDir, safeName)

        val result = engine.rotate(uriInputSource(uri), rotations, outputFile)
        return listOf(toCachedOutputFile(result))
    }

    fun saveToDownloads(
        cachePath: String,
        requestedName: String?,
        requestedMimeType: String? = null,
    ): SavedDownloadInfo {
        val sourceFile = resolveSafeOutputFile(cachePath)
        val mimeType = resolveOutputMimeType(sourceFile, requestedMimeType)
        val expectedExtension = extensionForMimeType(mimeType)
        val displayName = sanitizeOutputFileName(
            raw = requestedName,
            defaultName = sourceFile.name,
            expectedExtension = expectedExtension,
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return saveWithMediaStoreDownloads(sourceFile, displayName, mimeType)
        }
        return saveToLegacyDownloadsDir(sourceFile, displayName)
    }

    fun createShareIntent(
        cachePath: String,
        title: String?,
        requestedMimeType: String? = null,
    ): Intent {
        val sourceFile = resolveSafeOutputFile(cachePath)
        val mimeType = resolveOutputMimeType(sourceFile, requestedMimeType)
        val authority = "${appContext.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(appContext, authority, sourceFile)

        val defaultChooserTitle = when (mimeType) {
            ZIP_MIME_TYPE -> "分享 ZIP 压缩包"
            TXT_MIME_TYPE -> "分享文本文件"
            else -> "分享 PDF"
        }

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_TITLE, title ?: sourceFile.name)
            clipData = ClipData.newRawUri(sourceFile.name, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        return Intent.createChooser(sendIntent, title ?: defaultChooserTitle)
    }

    internal fun resolveSafeOutputFile(path: String): File {
        if (path.isBlank()) {
            throw PdfEngineException(
                code = PdfErrorCode.INVALID_ARGUMENT,
                message = "输出文件路径不能为空",
            )
        }
        val canonicalRoot = outputsRootDir.canonicalFile
        val candidate = File(path).canonicalFile
        val rootPrefix = canonicalRoot.path + File.separator
        if (!candidate.path.startsWith(rootPrefix)) {
            throw PdfEngineException(
                code = PdfErrorCode.SECURITY_ERROR,
                message = "拒绝访问缓存输出目录之外的文件路径",
            )
        }
        if (!candidate.exists() || !candidate.isFile) {
            throw PdfEngineException(
                code = PdfErrorCode.FILE_NOT_FOUND,
                message = "目标缓存输出文件不存在或已被清理",
            )
        }
        return candidate
    }

    private fun saveWithMediaStoreDownloads(
        sourceFile: File,
        displayName: String,
        mimeType: String,
    ): SavedDownloadInfo {
        val resolver = appContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw PdfEngineException(
                code = PdfErrorCode.IO_ERROR,
                message = "无法在系统下载目录创建目标文件",
            )

        try {
            val outputStream = resolver.openOutputStream(itemUri)
                ?: throw PdfEngineException(
                    code = PdfErrorCode.IO_ERROR,
                    message = "无法打开系统下载目录输出流",
                )
            outputStream.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out)
                }
            }
            val publishValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(itemUri, publishValues, null, null)
            return SavedDownloadInfo(savedUri = itemUri.toString(), displayName = displayName)
        } catch (ex: Exception) {
            runCatching { resolver.delete(itemUri, null, null) }
            if (ex is PdfEngineException) {
                throw ex
            }
            throw PdfEngineException(
                code = PdfErrorCode.IO_ERROR,
                message = ex.message ?: "保存到下载目录失败",
                cause = ex,
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun saveToLegacyDownloadsDir(
        sourceFile: File,
        displayName: String,
    ): SavedDownloadInfo {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!downloadsDir.exists() && !downloadsDir.mkdirs()) {
            throw PdfEngineException(
                code = PdfErrorCode.IO_ERROR,
                message = "无法访问系统下载目录",
            )
        }

        val targetFile = resolveUniqueFile(downloadsDir, displayName)
        return try {
            sourceFile.inputStream().use { input ->
                FileOutputStream(targetFile).use { out ->
                    input.copyTo(out)
                }
            }
            SavedDownloadInfo(
                savedUri = Uri.fromFile(targetFile).toString(),
                displayName = targetFile.name,
            )
        } catch (ex: SecurityException) {
            throw PdfEngineException(
                code = PdfErrorCode.SECURITY_ERROR,
                message = "缺少写入下载目录的存储权限",
                cause = ex,
            )
        } catch (ex: IOException) {
            throw PdfEngineException(
                code = PdfErrorCode.IO_ERROR,
                message = ex.message ?: "写入下载目录失败",
                cause = ex,
            )
        }
    }

    private fun uriInputSource(uri: Uri): PdfInputSource = PdfInputSource {
        try {
            appContext.contentResolver.openInputStream(uri)
                ?: throw PdfEngineException(
                    code = PdfErrorCode.FILE_NOT_FOUND,
                    message = "无法打开所选 PDF 输入流",
                    details = mapOf("uri" to uri.toString()),
                )
        } catch (ex: SecurityException) {
            throw PdfEngineException(
                code = PdfErrorCode.SECURITY_ERROR,
                message = "缺少读取所选 PDF 的权限，请重新选择文件",
                cause = ex,
            )
        } catch (ex: IOException) {
            throw PdfEngineException(
                code = PdfErrorCode.IO_ERROR,
                message = ex.message ?: "读取所选 PDF 失败",
                cause = ex,
            )
        }
    }

    private fun takePersistableReadPermissionBestEffort(uri: Uri) {
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }

    private fun createJobDirectory(): File {
        val jobDir = File(outputsRootDir, UUID.randomUUID().toString())
        if (!jobDir.exists() && !jobDir.mkdirs()) {
            throw PdfEngineException(
                code = PdfErrorCode.IO_ERROR,
                message = "无法创建任务缓存目录",
            )
        }
        return jobDir
    }

    private fun toCachedOutputFile(output: PdfOperationOutput): CachedOutputFile {
        return CachedOutputFile(
            id = UUID.randomUUID().toString(),
            name = output.file.name,
            path = output.file.absolutePath,
            size = output.sizeBytes,
            pageCount = output.pageCount,
            mimeType = PDF_MIME_TYPE,
        )
    }

    private fun resolveUniqueFile(directory: File, displayName: String): File {
        val dotIndex = displayName.lastIndexOf('.')
        val hasExt = dotIndex > 0 && dotIndex < displayName.length - 1
        val base = if (hasExt) displayName.substring(0, dotIndex) else displayName
        val ext = if (hasExt) displayName.substring(dotIndex) else ""

        var candidate = File(directory, displayName)
        var counter = 1
        while (candidate.exists()) {
            candidate = File(directory, "${base}_${counter}$ext")
            counter += 1
        }
        return candidate
    }

    companion object {
        const val OUTPUTS_DIR_NAME = "pdf_outputs"
        const val PDF_MIME_TYPE = "application/pdf"
        const val ZIP_MIME_TYPE = "application/zip"
        const val TXT_MIME_TYPE = "text/plain"
        private val pdfBoxInitialized = AtomicBoolean(false)

        fun resolveOutputMimeType(
            sourceFile: File,
            requestedMimeType: String? = null,
        ): String {
            val fromFile = mimeTypeFromFileName(sourceFile.name)
            if (fromFile != null) {
                return fromFile
            }
            val normalizedRequested = normalizeSupportedMimeType(requestedMimeType)
            if (normalizedRequested != null) {
                return normalizedRequested
            }
            throw PdfEngineException(
                code = PdfErrorCode.INVALID_ARGUMENT,
                message = "不支持的输出文件类型，仅支持 PDF、ZIP 和 TXT 文件",
            )
        }

        fun mimeTypeFromFileName(fileName: String): String? {
            val lower = fileName.trim().lowercase(Locale.ROOT)
            return when {
                lower.endsWith(".pdf") -> PDF_MIME_TYPE
                lower.endsWith(".zip") -> ZIP_MIME_TYPE
                lower.endsWith(".txt") -> TXT_MIME_TYPE
                else -> null
            }
        }

        fun normalizeSupportedMimeType(raw: String?): String? {
            return when (raw?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)) {
                PDF_MIME_TYPE -> PDF_MIME_TYPE
                ZIP_MIME_TYPE, "application/x-zip-compressed" -> ZIP_MIME_TYPE
                TXT_MIME_TYPE -> TXT_MIME_TYPE
                else -> null
            }
        }

        fun extensionForMimeType(mimeType: String): String = when (mimeType) {
            PDF_MIME_TYPE -> ".pdf"
            ZIP_MIME_TYPE -> ".zip"
            TXT_MIME_TYPE -> ".txt"
            else -> throw PdfEngineException(
                code = PdfErrorCode.INVALID_ARGUMENT,
                message = "不支持的输出 MIME 类型：$mimeType",
            )
        }

        fun sanitizeOutputFileName(
            raw: String?,
            defaultName: String,
            expectedExtension: String,
        ): String {
            val normalizedExt = if (expectedExtension.startsWith('.')) {
                expectedExtension.lowercase(Locale.ROOT)
            } else {
                ".${expectedExtension.lowercase(Locale.ROOT)}"
            }
            val trimmed = raw?.trim().orEmpty()
            val candidate = if (trimmed.isEmpty()) defaultName.trim() else trimmed
            if (candidate.isEmpty()) {
                return "output$normalizedExt"
            }
            if (candidate.contains('/') || candidate.contains('\\') || candidate.contains("..") || candidate.contains('\u0000')) {
                throw PdfEngineException(
                    code = PdfErrorCode.INVALID_ARGUMENT,
                    message = "输出文件名包含非法路径字符",
                )
            }
            return if (candidate.lowercase(Locale.ROOT).endsWith(normalizedExt)) {
                candidate
            } else {
                "$candidate$normalizedExt"
            }
        }

        fun sanitizeFileName(
            raw: String?,
            defaultName: String,
            ensurePdf: Boolean,
        ): String {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) {
                return defaultName
            }
            if (trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains("..") || trimmed.contains('\u0000')) {
                throw PdfEngineException(
                    code = PdfErrorCode.INVALID_ARGUMENT,
                    message = "输出文件名包含非法路径字符",
                )
            }
            return if (ensurePdf && !trimmed.lowercase(Locale.ROOT).endsWith(".pdf")) {
                "$trimmed.pdf"
            } else {
                trimmed
            }
        }
    }
}
