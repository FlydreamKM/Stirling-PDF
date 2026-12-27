package dev.flydreamkm.stirlingpdf.remote

import dev.flydreamkm.stirlingpdf.engine.PdfInputSource
import okhttp3.MediaType
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source

/**
 * Streams a PDF directly from a [PdfInputSource] (typically ContentResolver.openInputStream)
 * into OkHttp's request sink without buffering the file in memory or crossing the JS bridge.
 */
internal class StreamingInputRequestBody(
    private val inputSource: PdfInputSource,
    private val mediaType: MediaType,
    private val knownLength: Long = -1L,
) : RequestBody() {

    override fun contentType(): MediaType = mediaType

    override fun contentLength(): Long = if (knownLength >= 0L) knownLength else -1L

    override fun writeTo(sink: BufferedSink) {
        inputSource.openStream().use { inputStream ->
            inputStream.source().use { source ->
                sink.writeAll(source)
            }
        }
    }
}
