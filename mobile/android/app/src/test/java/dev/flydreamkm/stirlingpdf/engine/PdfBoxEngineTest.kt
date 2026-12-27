package dev.flydreamkm.stirlingpdf.engine

import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PdfBoxEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var engine: PdfBoxEngine

    @Before
    fun setUp() {
        PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())
        engine = PdfBoxEngine()
    }

    @Test
    fun mergeCombinesTwoPageAndThreePagePdfsIntoFivePages() {
        val pdfA = createRealPdf(tempFolder.newFile("a_2p.pdf"), pageCount = 2, baseWidth = 200f)
        val pdfB = createRealPdf(tempFolder.newFile("b_3p.pdf"), pageCount = 3, baseWidth = 400f)
        val output = File(tempFolder.root, "merged_5p.pdf")

        val result = engine.merge(
            sources = listOf(
                PdfInputSource { FileInputStream(pdfA) },
                PdfInputSource { FileInputStream(pdfB) },
            ),
            outputFile = output,
        )

        assertTrue(result.file.exists())
        assertTrue(result.sizeBytes > 0L)
        assertEquals(5, result.pageCount)

        PDDocument.load(result.file).use { doc ->
            assertEquals(5, doc.numberOfPages)
            val widths = (0 until doc.numberOfPages).map { doc.getPage(it).mediaBox.width }
            assertEquals(listOf(200f, 220f, 400f, 420f, 440f), widths)
        }
    }

    @Test
    fun splitFivePagePdfByRangesOneToTwoAndFourToFiveProducesTwoTwoPagePdfs() {
        val sourcePdf = createRealPdf(tempFolder.newFile("five_pages.pdf"), pageCount = 5, baseWidth = 200f)

        val outputs = engine.split(
            source = PdfInputSource { FileInputStream(sourcePdf) },
            ranges = listOf(PageRange(1, 2), PageRange(4, 5)),
            outputFileFactory = { idx, range ->
                File(tempFolder.root, "split_${idx + 1}_${range.start}-${range.end}.pdf")
            },
        )

        assertEquals(2, outputs.size)

        assertEquals(2, outputs[0].pageCount)
        assertTrue(outputs[0].file.exists())
        PDDocument.load(outputs[0].file).use { firstDoc ->
            assertEquals(2, firstDoc.numberOfPages)
            assertEquals(200f, firstDoc.getPage(0).mediaBox.width, 0.01f)
            assertEquals(220f, firstDoc.getPage(1).mediaBox.width, 0.01f)
        }

        assertEquals(2, outputs[1].pageCount)
        assertTrue(outputs[1].file.exists())
        PDDocument.load(outputs[1].file).use { secondDoc ->
            assertEquals(2, secondDoc.numberOfPages)
            assertEquals(260f, secondDoc.getPage(0).mediaBox.width, 0.01f)
            assertEquals(280f, secondDoc.getPage(1).mediaBox.width, 0.01f)
        }
    }

    @Test
    fun rotateTwoPagePdfAppliesNinetyAndOneEightyDegrees() {
        val sourcePdf = createRealPdf(tempFolder.newFile("two_pages.pdf"), pageCount = 2, baseWidth = 300f)
        val output = File(tempFolder.root, "rotated.pdf")

        val result = engine.rotate(
            source = PdfInputSource { FileInputStream(sourcePdf) },
            rotations = listOf(
                PageRotation(page = 1, degrees = 90),
                PageRotation(page = 2, degrees = 180),
            ),
            outputFile = output,
        )

        assertEquals(2, result.pageCount)
        assertTrue(result.file.exists())

        PDDocument.load(result.file).use { rotatedDoc ->
            assertEquals(2, rotatedDoc.numberOfPages)
            assertEquals(90, rotatedDoc.getPage(0).rotation)
            assertEquals(180, rotatedDoc.getPage(1).rotation)
        }
    }

    @Test
    fun splitRejectsInvalidAndOutOfBoundsPageNumbers() {
        val sourcePdf = createRealPdf(tempFolder.newFile("five_for_err.pdf"), pageCount = 5, baseWidth = 200f)

        assertEngineError(PdfErrorCode.INVALID_PAGE_NUMBER) {
            engine.split(
                source = PdfInputSource { FileInputStream(sourcePdf) },
                ranges = listOf(PageRange(0, 2)),
                outputFileFactory = { idx, _ -> File(tempFolder.root, "bad_zero_$idx.pdf") },
            )
        }

        assertEngineError(PdfErrorCode.INVALID_PAGE_RANGE) {
            engine.split(
                source = PdfInputSource { FileInputStream(sourcePdf) },
                ranges = listOf(PageRange(4, 2)),
                outputFileFactory = { idx, _ -> File(tempFolder.root, "bad_order_$idx.pdf") },
            )
        }

        val partialCandidate = File(tempFolder.root, "oob_1.pdf")
        assertEngineError(PdfErrorCode.PAGE_OUT_OF_BOUNDS) {
            engine.split(
                source = PdfInputSource { FileInputStream(sourcePdf) },
                ranges = listOf(PageRange(1, 2), PageRange(4, 6)),
                outputFileFactory = { idx, _ ->
                    if (idx == 0) partialCandidate else File(tempFolder.root, "oob_2.pdf")
                },
            )
        }
        assertFalse(partialCandidate.exists())
    }

    @Test
    fun rotateRejectsInvalidPagesAndDisallowedAngles() {
        val sourcePdf = createRealPdf(tempFolder.newFile("two_for_err.pdf"), pageCount = 2, baseWidth = 200f)

        assertEngineError(PdfErrorCode.INVALID_PAGE_NUMBER) {
            engine.rotate(
                source = PdfInputSource { FileInputStream(sourcePdf) },
                rotations = listOf(PageRotation(page = 0, degrees = 90)),
                outputFile = File(tempFolder.root, "bad_page_zero.pdf"),
            )
        }

        assertEngineError(PdfErrorCode.PAGE_OUT_OF_BOUNDS) {
            engine.rotate(
                source = PdfInputSource { FileInputStream(sourcePdf) },
                rotations = listOf(PageRotation(page = 3, degrees = 90)),
                outputFile = File(tempFolder.root, "bad_page_oob.pdf"),
            )
        }

        for (badAngle in listOf(0, 45, -90, 360)) {
            assertEngineError(PdfErrorCode.INVALID_ROTATION_ANGLE) {
                engine.rotate(
                    source = PdfInputSource { FileInputStream(sourcePdf) },
                    rotations = listOf(PageRotation(page = 1, degrees = badAngle)),
                    outputFile = File(tempFolder.root, "bad_angle_$badAngle.pdf"),
                )
            }
        }

        assertEngineError(PdfErrorCode.DUPLICATE_ROTATION_PAGE) {
            engine.rotate(
                source = PdfInputSource { FileInputStream(sourcePdf) },
                rotations = listOf(
                    PageRotation(page = 1, degrees = 90),
                    PageRotation(page = 1, degrees = 180),
                ),
                outputFile = File(tempFolder.root, "dup_page.pdf"),
            )
        }
    }

    @Test
    fun mergeRejectsFewerThanTwoSources() {
        val singlePdf = createRealPdf(tempFolder.newFile("single.pdf"), pageCount = 1, baseWidth = 200f)
        assertEngineError(PdfErrorCode.INSUFFICIENT_FILES) {
            engine.merge(
                sources = listOf(PdfInputSource { FileInputStream(singlePdf) }),
                outputFile = File(tempFolder.root, "single_out.pdf"),
            )
        }
    }

    private fun createRealPdf(file: File, pageCount: Int, baseWidth: Float): File {
        PDDocument().use { document ->
            for (index in 0 until pageCount) {
                val width = baseWidth + index * 20f
                val page = PDPage(PDRectangle(width, 300f))
                document.addPage(page)
                PDPageContentStream(document, page).use { stream ->
                    stream.moveTo(10f, 10f)
                    stream.lineTo(width - 10f, 290f)
                    stream.stroke()
                }
            }
            document.save(file)
        }
        return file
    }

    private fun assertEngineError(expected: PdfErrorCode, block: () -> Unit) {
        try {
            block()
            fail("Expected PdfEngineException with code $expected")
        } catch (ex: PdfEngineException) {
            assertEquals(expected, ex.code)
        }
    }
}
