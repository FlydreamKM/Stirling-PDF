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

    @Suppress("DEPRECATION")
    @Test
    fun generalizesMimeTypesAndShareIntentsForPdfZipAndTxt() {
        val context = RuntimeEnvironment.getApplication()
        val adapter = AndroidPdfAdapter(context)
        val jobDir = File(context.cacheDir, "${AndroidPdfAdapter.OUTPUTS_DIR_NAME}/job-multi").apply { mkdirs() }
        val pdfFile = File(jobDir, "out.pdf").apply { writeBytes("%PDF-1.4\n".toByteArray()) }
        val zipFile = File(jobDir, "out.zip").apply { writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04)) }
        val txtFile = File(jobDir, "out.txt").apply { writeText("hello ocr") }

        try {
            assertEquals(AndroidPdfAdapter.PDF_MIME_TYPE, AndroidPdfAdapter.resolveOutputMimeType(pdfFile))
            assertEquals(AndroidPdfAdapter.ZIP_MIME_TYPE, AndroidPdfAdapter.resolveOutputMimeType(zipFile))
            assertEquals(AndroidPdfAdapter.TXT_MIME_TYPE, AndroidPdfAdapter.resolveOutputMimeType(txtFile))

            assertEquals("archive.zip", AndroidPdfAdapter.sanitizeOutputFileName("archive", "out.zip", ".zip"))
            assertEquals("notes.txt", AndroidPdfAdapter.sanitizeOutputFileName("notes", "out.txt", ".txt"))

            val zipChooser = adapter.createShareIntent(zipFile.absolutePath, "分享 ZIP")
            val zipInner = zipChooser.getParcelableExtra<android.content.Intent>(android.content.Intent.EXTRA_INTENT)
            assertEquals(AndroidPdfAdapter.ZIP_MIME_TYPE, zipInner?.type)

            val txtChooser = adapter.createShareIntent(txtFile.absolutePath, "分享 TXT")
            val txtInner = txtChooser.getParcelableExtra<android.content.Intent>(android.content.Intent.EXTRA_INTENT)
            assertEquals(AndroidPdfAdapter.TXT_MIME_TYPE, txtInner?.type)
        } finally {
            jobDir.deleteRecursively()
        }
    }
}
