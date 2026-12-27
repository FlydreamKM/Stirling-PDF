package dev.flydreamkm.stirlingpdf.engine

import java.io.File
import java.io.InputStream

enum class PdfErrorCode {
    INSUFFICIENT_FILES,
    EMPTY_PAGE_RANGES,
    EMPTY_ROTATIONS,
    INVALID_PAGE_NUMBER,
    INVALID_PAGE_RANGE,
    PAGE_OUT_OF_BOUNDS,
    INVALID_ROTATION_ANGLE,
    DUPLICATE_ROTATION_PAGE,
    INVALID_ARGUMENT,
    FILE_NOT_FOUND,
    SECURITY_ERROR,
    IO_ERROR,
    PDF_PROCESSING_ERROR,
    CANCELLED,
}

/**
 * Structured domain error returned across engine, Android adapter, and Capacitor plugin boundaries.
 */
class PdfEngineException(
    val code: PdfErrorCode,
    override val message: String,
    val details: Map<String, Any?> = emptyMap(),
    cause: Throwable? = null,
) : RuntimeException(message, cause)

fun interface PdfInputSource {
    fun openStream(): InputStream
}

data class PageRange(
    val start: Int,
    val end: Int,
)

data class PageRotation(
    val page: Int,
    val degrees: Int,
)

data class PdfOperationOutput(
    val file: File,
    val pageCount: Int,
    val sizeBytes: Long,
)

/**
 * Platform-independent offline PDF engine contract.
 * Callers supply streaming input sources and output target files without coupling to Android URIs.
 */
interface PdfEngine {
    fun merge(
        sources: List<PdfInputSource>,
        outputFile: File,
    ): PdfOperationOutput

    fun split(
        source: PdfInputSource,
        ranges: List<PageRange>,
        outputFileFactory: (index: Int, range: PageRange) -> File,
    ): List<PdfOperationOutput>

    fun rotate(
        source: PdfInputSource,
        rotations: List<PageRotation>,
        outputFile: File,
    ): PdfOperationOutput
}
