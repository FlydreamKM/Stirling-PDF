package dev.flydreamkm.stirlingpdf.remote

import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Resolves supported output MIME types (`application/pdf`, `application/zip`, `text/plain`),
 * parses RFC 5987 / quoted `Content-Disposition` filenames, and sanitizes filenames with
 * guaranteed extension fallbacks.
 */
object ResponseFileResolver {

    const val MIME_PDF = "application/pdf"
    const val MIME_ZIP = "application/zip"
    const val MIME_TXT = "text/plain"

    private val FILENAME_STAR_REGEX = Regex(
        """(?i)(?:^|[;\s])filename\*\s*=\s*(?:"([^"]+)"|([^;\r\n]+))""",
    )
    private val FILENAME_REGEX = Regex(
        """(?i)(?:^|[;\s])filename\s*=\s*(?:"((?:[^"\\]|\\.)*)"|([^;\r\n]+))""",
    )
    private val UNSAFE_CHARS_REGEX = Regex("""[:*?"<>|]""")

    private const val MAX_FILE_NAME_LENGTH = 140

    fun extensionForMimeType(mimeType: String): String = when (normalizeMediaType(mimeType)) {
        MIME_PDF -> ".pdf"
        MIME_ZIP -> ".zip"
        MIME_TXT -> ".txt"
        else -> throw RemoteApiException(
            code = RemoteErrorCode.REMOTE_INVALID_RESPONSE,
            message = "不支持的输出文件类型：$mimeType",
        )
    }

    fun mimeTypeForExtension(fileName: String): String? {
        val lower = fileName.trim().lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".pdf") -> MIME_PDF
            lower.endsWith(".zip") -> MIME_ZIP
            lower.endsWith(".txt") -> MIME_TXT
            else -> null
        }
    }

    fun parseContentDispositionFileName(headerValue: String?): String? {
        val header = headerValue?.trim().orEmpty()
        if (header.isEmpty()) {
            return null
        }

        val starMatch = FILENAME_STAR_REGEX.find(header)
        if (starMatch != null) {
            val rawValue = (starMatch.groupValues[1].ifEmpty { starMatch.groupValues[2] }).trim()
            val encodedPart = rawValue.substringAfter("''", missingDelimiterValue = rawValue)
            val decoded = decodePercentUtf8(encodedPart)
            if (decoded.isNotBlank()) {
                return decoded
            }
        }

        val plainMatch = FILENAME_REGEX.find(header) ?: return null
        val quoted = plainMatch.groupValues[1]
        val rawValue = if (quoted.isNotEmpty()) {
            quoted.replace("\\\"", "\"").replace("\\\\", "\\")
        } else {
            plainMatch.groupValues[2].trim()
        }
        if (rawValue.isBlank()) {
            return null
        }
        return decodePercentUtf8(rawValue)
    }

    fun resolveOutputMimeType(
        contentTypeHeader: String?,
        contentDispositionFileName: String?,
        leadingBytes: ByteArray,
        leadingLength: Int,
        fallbackMimeType: String? = null,
    ): String {
        val mediaType = normalizeMediaType(contentTypeHeader)
        val detectedMagic = detectMagicMimeType(leadingBytes, leadingLength)

        return when (mediaType) {
            MIME_PDF -> {
                if (looksLikeHtmlOrJson(leadingBytes, leadingLength)) {
                    throw RemoteApiException(
                        code = RemoteErrorCode.REMOTE_INVALID_RESPONSE,
                        message = "服务器声明返回 PDF，但实际内容不是有效 PDF 文档。",
                    )
                }
                MIME_PDF
            }
            MIME_ZIP, "application/x-zip-compressed" -> MIME_ZIP
            MIME_TXT -> {
                if (looksLikeHtml(leadingBytes, leadingLength)) {
                    throw RemoteApiException(
                        code = RemoteErrorCode.REMOTE_INVALID_RESPONSE,
                        message = "服务器返回了 HTML 页面而非纯文本结果，请检查服务器地址与鉴权配置。",
                    )
                }
                MIME_TXT
            }
            "", "application/octet-stream" -> {
                // Stirling-PDF's WebResponseUtils.zipFileToWebResponse returns application/octet-stream
                // with a .zip Content-Disposition filename and PK magic bytes.
                if (detectedMagic != null) {
                    return detectedMagic
                }
                val fromName = contentDispositionFileName?.let { mimeTypeForExtension(it) }
                if (fromName != null && !looksLikeHtml(leadingBytes, leadingLength)) {
                    return fromName
                }
                if (fallbackMimeType != null && !looksLikeHtml(leadingBytes, leadingLength)) {
                    return normalizeSupportedMime(fallbackMimeType)
                }
                throw RemoteApiException(
                    code = RemoteErrorCode.REMOTE_INVALID_RESPONSE,
                    message = "无法识别服务器返回的文件类型，仅支持 PDF、ZIP 和 TXT 输出。",
                )
            }
            else -> throw RemoteApiException(
                code = RemoteErrorCode.REMOTE_INVALID_RESPONSE,
                message = "服务器返回了非预期的响应类型（$mediaType），请确认地址指向有效的 Stirling-PDF 服务。",
            )
        }
    }

    fun sanitizeFileName(
        rawFileName: String?,
        fallbackStem: String,
        requiredExtension: String,
    ): String {
        val normalizedExt = if (requiredExtension.startsWith('.')) {
            requiredExtension.lowercase(Locale.ROOT)
        } else {
            ".${requiredExtension.lowercase(Locale.ROOT)}"
        }
        val cleanFallbackStem = cleanSegment(fallbackStem).ifEmpty { "output" }
        val rawLeaf = rawFileName
            ?.replace('\\', '/')
            ?.substringAfterLast('/')
            .orEmpty()

        var cleaned = cleanSegment(rawLeaf)
        if (cleaned.isEmpty()) {
            cleaned = cleanFallbackStem
        }

        val withExt = if (cleaned.lowercase(Locale.ROOT).endsWith(normalizedExt)) {
            cleaned
        } else {
            val stem = cleaned.substringBeforeLast('.', missingDelimiterValue = cleaned)
                .trimEnd('.', ' ')
                .ifEmpty { cleanFallbackStem }
            "$stem$normalizedExt"
        }

        if (withExt.length <= MAX_FILE_NAME_LENGTH) {
            return withExt
        }
        val maxStemLen = (MAX_FILE_NAME_LENGTH - normalizedExt.length).coerceAtLeast(1)
        val stem = withExt.removeSuffix(normalizedExt).take(maxStemLen).trimEnd('.', ' ').ifEmpty { "output" }
        return "$stem$normalizedExt"
    }

    fun sanitizeUploadFileName(rawFileName: String?): String {
        return sanitizeFileName(rawFileName, fallbackStem = "document", requiredExtension = ".pdf")
    }

    private fun cleanSegment(raw: String): String {
        val withoutControls = buildString(raw.length) {
            for (ch in raw) {
                if (ch.code >= 0x20 && ch.code != 0x7F) {
                    append(ch)
                }
            }
        }
        var sanitized = withoutControls
            .replace("..", "_")
            .replace(UNSAFE_CHARS_REGEX, "_")
            .trim()
        while (sanitized.startsWith('.')) {
            sanitized = sanitized.removePrefix(".").trimStart()
        }
        return sanitized.trimEnd('.', ' ')
    }

    private fun decodePercentUtf8(value: String): String {
        if (!value.contains('%')) {
            return value
        }
        return runCatching {
            // Preserve literal '+' characters while decoding %XX UTF-8 sequences.
            URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        }.getOrDefault(value)
    }

    private fun normalizeMediaType(raw: String?): String {
        return raw?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
    }

    private fun normalizeSupportedMime(mime: String): String = when (normalizeMediaType(mime)) {
        MIME_PDF -> MIME_PDF
        MIME_ZIP, "application/x-zip-compressed" -> MIME_ZIP
        MIME_TXT -> MIME_TXT
        else -> throw RemoteApiException(
            code = RemoteErrorCode.REMOTE_INVALID_RESPONSE,
            message = "不支持的输出 MIME 类型：$mime",
        )
    }

    private fun detectMagicMimeType(bytes: ByteArray, length: Int): String? {
        if (length >= 4 &&
            bytes[0] == 0x25.toByte() && // '%'
            bytes[1] == 0x50.toByte() && // 'P'
            bytes[2] == 0x44.toByte() && // 'D'
            bytes[3] == 0x46.toByte()    // 'F'
        ) {
            return MIME_PDF
        }
        if (length >= 4 &&
            bytes[0] == 0x50.toByte() && // 'P'
            bytes[1] == 0x4B.toByte() && // 'K'
            (
                (bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()) ||
                    (bytes[2] == 0x05.toByte() && bytes[3] == 0x06.toByte()) ||
                    (bytes[2] == 0x07.toByte() && bytes[3] == 0x08.toByte())
                )
        ) {
            return MIME_ZIP
        }
        return null
    }

    private fun looksLikeHtml(bytes: ByteArray, length: Int): Boolean {
        if (length <= 0) return false
        val preview = String(bytes, 0, length, StandardCharsets.UTF_8).trimStart().lowercase(Locale.ROOT)
        return preview.startsWith("<!doctype html") || preview.startsWith("<html")
    }

    private fun looksLikeHtmlOrJson(bytes: ByteArray, length: Int): Boolean {
        if (length <= 0) return false
        val preview = String(bytes, 0, length, StandardCharsets.UTF_8).trimStart().lowercase(Locale.ROOT)
        return preview.startsWith("<!doctype html") ||
            preview.startsWith("<html") ||
            preview.startsWith("{")
    }
}
