package dev.flydreamkm.stirlingpdf.adapter

import dev.flydreamkm.stirlingpdf.engine.PdfEngineException
import dev.flydreamkm.stirlingpdf.engine.PdfErrorCode
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidPdfAdapterTest {

    @Test
    fun resolveSafeOutputFileBlocksPathsOutsideCacheOutputs() {
        val context = RuntimeEnvironment.getApplication()
        val adapter = AndroidPdfAdapter(context)
        val outsideFile = File(context.cacheDir, "outside.pdf").apply { writeText("stub") }

        try {
            adapter.resolveSafeOutputFile(outsideFile.absolutePath)
            fail("Expected SECURITY_ERROR for path outside pdf_outputs")
        } catch (ex: PdfEngineException) {
            assertEquals(PdfErrorCode.SECURITY_ERROR, ex.code)
        } finally {
            outsideFile.delete()
        }
    }

    @Test
    fun resolveSafeOutputFileAcceptsExistingFileInsideCacheOutputs() {
        val context = RuntimeEnvironment.getApplication()
        val adapter = AndroidPdfAdapter(context)
        val insideDir = File(context.cacheDir, "${AndroidPdfAdapter.OUTPUTS_DIR_NAME}/job-1").apply { mkdirs() }
        val insideFile = File(insideDir, "result.pdf").apply { writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46)) }

        try {
            val resolved = adapter.resolveSafeOutputFile(insideFile.absolutePath)
            assertEquals(insideFile.canonicalPath, resolved.canonicalPath)
        } finally {
            insideFile.delete()
        }
    }

    @Test
    fun sanitizeFileNameRejectsPathTraversalAndAppendsPdfExtension() {
        assertEquals(
            "report.pdf",
            AndroidPdfAdapter.sanitizeFileName("report", "fallback.pdf", ensurePdf = true),
        )
        try {
            AndroidPdfAdapter.sanitizeFileName("../escape.pdf", "fallback.pdf", ensurePdf = true)
            fail("Expected INVALID_ARGUMENT for path traversal filename")
        } catch (ex: PdfEngineException) {
            assertEquals(PdfErrorCode.INVALID_ARGUMENT, ex.code)
        }
    }
}
