package dev.flydreamkm.stirlingpdf.engine

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.multipdf.Splitter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Offline PDF engine backed by PdfBox-Android.
 * Uses temp-file-backed memory settings to avoid exhausting mobile heap on large documents.
 */
class PdfBoxEngine : PdfEngine {

    override fun merge(
        sources: List<PdfInputSource>,
        outputFile: File,
    ): PdfOperationOutput {
        if (sources.size < 2) {
            throw PdfEngineException(
                code = PdfErrorCode.INSUFFICIENT_FILES,
                message = "合并操作至少需要 2 个 PDF 文件",
                details = mapOf("count" to sources.size),
            )
        }

        ensureParentDirectory(outputFile)
        val openedStreams = mutableListOf<InputStream>()

        return try {
            val merger = PDFMergerUtility()
            merger.destinationFileName = outputFile.absolutePath

            for (source in sources) {
                val stream = source.openStream()
                openedStreams.add(stream)
                merger.addSource(stream)
            }

            merger.mergeDocuments(MemoryUsageSetting.setupTempFileOnly())

            val pageCount = PDDocument.load(outputFile, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                doc.numberOfPages
            }

            PdfOperationOutput(
                file = outputFile,
                pageCount = pageCount,
                sizeBytes = outputFile.length(),
            )
        } catch (ex: PdfEngineException) {
            outputFile.delete()
            throw ex
        } catch (ex: InvalidPasswordException) {
            outputFile.delete()
            throw PdfEngineException(
                code = PdfErrorCode.PDF_PROCESSING_ERROR,
                message = "输入 PDF 已加密，离线引擎暂不支持加密文档",
                cause = ex,
            )
        } catch (ex: IOException) {
            outputFile.delete()
            throw PdfEngineException(
                code = PdfErrorCode.IO_ERROR,
                message = ex.message ?: "合并 PDF 时发生文件读写错误",
                cause = ex,
            )
        } catch (ex: Exception) {
            outputFile.delete()
            throw PdfEngineException(
                code = PdfErrorCode.PDF_PROCESSING_ERROR,
                message = ex.message ?: "合并 PDF 失败",
                cause = ex,
            )
        } finally {
            openedStreams.forEach { stream -> runCatching { stream.close() } }
        }
    }

    override fun split(
        source: PdfInputSource,
        ranges: List<PageRange>,
        outputFileFactory: (index: Int, range: PageRange) -> File,
    ): List<PdfOperationOutput> {
        validateSplitRangesSyntax(ranges)

        val createdFiles = mutableListOf<File>()
        return try {
            source.openStream().use { inputStream ->
                PDDocument.load(inputStream, MemoryUsageSetting.setupTempFileOnly()).use { sourceDoc ->
                    val totalPages = sourceDoc.numberOfPages
                    if (totalPages < 1) {
                        throw PdfEngineException(
                            code = PdfErrorCode.PDF_PROCESSING_ERROR,
                            message = "源 PDF 不包含任何页面",
                        )
                    }

                    for (range in ranges) {
                        if (range.end > totalPages) {
                            throw PdfEngineException(
                                code = PdfErrorCode.PAGE_OUT_OF_BOUNDS,
                                message = "拆分范围 ${range.start}-${range.end} 超出总页数 $totalPages",
                                details = mapOf(
                                    "start" to range.start,
                                    "end" to range.end,
                                    "totalPages" to totalPages,
                                ),
                            )
                        }
                    }

                    ranges.mapIndexed { index, range ->
                        val targetFile = outputFileFactory(index, range)
                        ensureParentDirectory(targetFile)

                        val splitter = Splitter().apply {
                            setStartPage(range.start)
                            setEndPage(range.end)
                            setSplitAtPage(range.end - range.start + 1)
                            setMemoryUsageSetting(MemoryUsageSetting.setupTempFileOnly())
                        }

                        val splitDocs = splitter.split(sourceDoc)
                        try {
                            val splitDoc = splitDocs.singleOrNull()
                                ?: throw PdfEngineException(
                                    code = PdfErrorCode.PDF_PROCESSING_ERROR,
                                    message = "拆分范围 ${range.start}-${range.end} 未生成有效输出文档",
                                )
                            splitDoc.save(targetFile)
                            createdFiles.add(targetFile)
                            PdfOperationOutput(
                                file = targetFile,
                                pageCount = splitDoc.numberOfPages,
                                sizeBytes = targetFile.length(),
                            )
                        } finally {
                            splitDocs.forEach { doc -> runCatching { doc.close() } }
                        }
                    }
                }
            }
        } catch (ex: PdfEngineException) {
            createdFiles.forEach { it.delete() }
            throw ex
        } catch (ex: InvalidPasswordException) {
            createdFiles.forEach { it.delete() }
            throw PdfEngineException(
                code = PdfErrorCode.PDF_PROCESSING_ERROR,
                message = "源 PDF 已加密，离线引擎暂不支持加密文档",
                cause = ex,
            )
        } catch (ex: IOException) {
            createdFiles.forEach { it.delete() }
            throw PdfEngineException(
                code = PdfErrorCode.IO_ERROR,
                message = ex.message ?: "拆分 PDF 时发生文件读写错误",
                cause = ex,
            )
        } catch (ex: Exception) {
            createdFiles.forEach { it.delete() }
            throw PdfEngineException(
                code = PdfErrorCode.PDF_PROCESSING_ERROR,
                message = ex.message ?: "拆分 PDF 失败",
                cause = ex,
            )
        }
    }

    override fun rotate(
        source: PdfInputSource,
        rotations: List<PageRotation>,
        outputFile: File,
    ): PdfOperationOutput {
        validateRotationsSyntax(rotations)
        ensureParentDirectory(outputFile)

        return try {
            source.openStream().use { inputStream ->
                PDDocument.load(inputStream, MemoryUsageSetting.setupTempFileOnly()).use { sourceDoc ->
                    val totalPages = sourceDoc.numberOfPages
                    if (totalPages < 1) {
                        throw PdfEngineException(
                            code = PdfErrorCode.PDF_PROCESSING_ERROR,
                            message = "源 PDF 不包含任何页面",
                        )
                    }

                    for (rotation in rotations) {
                        if (rotation.page > totalPages) {
                            throw PdfEngineException(
                                code = PdfErrorCode.PAGE_OUT_OF_BOUNDS,
                                message = "旋转页码 ${rotation.page} 超出总页数 $totalPages",
                                details = mapOf(
                                    "page" to rotation.page,
                                    "totalPages" to totalPages,
                                ),
                            )
                        }
                    }

                    for (rotation in rotations) {
                        val page = sourceDoc.getPage(rotation.page - 1)
                        val normalized = ((page.rotation + rotation.degrees) % 360 + 360) % 360
                        page.rotation = normalized
                    }

                    sourceDoc.save(outputFile)
                    PdfOperationOutput(
                        file = outputFile,
                        pageCount = totalPages,
                        sizeBytes = outputFile.length(),
                    )
                }
            }
        } catch (ex: PdfEngineException) {
            outputFile.delete()
            throw ex
        } catch (ex: InvalidPasswordException) {
            outputFile.delete()
            throw PdfEngineException(
                code = PdfErrorCode.PDF_PROCESSING_ERROR,
                message = "源 PDF 已加密，离线引擎暂不支持加密文档",
                cause = ex,
            )
        } catch (ex: IOException) {
            outputFile.delete()
            throw PdfEngineException(
                code = PdfErrorCode.IO_ERROR,
                message = ex.message ?: "旋转 PDF 时发生文件读写错误",
                cause = ex,
            )
        } catch (ex: Exception) {
            outputFile.delete()
            throw PdfEngineException(
                code = PdfErrorCode.PDF_PROCESSING_ERROR,
                message = ex.message ?: "旋转 PDF 失败",
                cause = ex,
            )
        }
    }

    private fun validateSplitRangesSyntax(ranges: List<PageRange>) {
        if (ranges.isEmpty()) {
            throw PdfEngineException(
                code = PdfErrorCode.EMPTY_PAGE_RANGES,
                message = "至少需要提供一个页码范围",
            )
        }
        for (range in ranges) {
            if (range.start < 1 || range.end < 1) {
                throw PdfEngineException(
                    code = PdfErrorCode.INVALID_PAGE_NUMBER,
                    message = "页码必须大于等于 1，收到 ${range.start}-${range.end}",
                    details = mapOf("start" to range.start, "end" to range.end),
                )
            }
            if (range.start > range.end) {
                throw PdfEngineException(
                    code = PdfErrorCode.INVALID_PAGE_RANGE,
                    message = "起始页 ${range.start} 不能大于结束页 ${range.end}",
                    details = mapOf("start" to range.start, "end" to range.end),
                )
            }
        }
    }

    private fun validateRotationsSyntax(rotations: List<PageRotation>) {
        if (rotations.isEmpty()) {
            throw PdfEngineException(
                code = PdfErrorCode.EMPTY_ROTATIONS,
                message = "至少需要提供一条旋转规则",
            )
        }

        val seenPages = HashSet<Int>(rotations.size)
        for (rotation in rotations) {
            if (rotation.page < 1) {
                throw PdfEngineException(
                    code = PdfErrorCode.INVALID_PAGE_NUMBER,
                    message = "旋转页码必须大于等于 1，收到 ${rotation.page}",
                    details = mapOf("page" to rotation.page),
                )
            }
            if (rotation.degrees !in ALLOWED_ROTATION_ANGLES) {
                throw PdfEngineException(
                    code = PdfErrorCode.INVALID_ROTATION_ANGLE,
                    message = "旋转角度仅支持 90、180 或 270 度，收到 ${rotation.degrees}",
                    details = mapOf("degrees" to rotation.degrees),
                )
            }
            if (!seenPages.add(rotation.page)) {
                throw PdfEngineException(
                    code = PdfErrorCode.DUPLICATE_ROTATION_PAGE,
                    message = "第 ${rotation.page} 页存在重复的旋转规则",
                    details = mapOf("page" to rotation.page),
                )
            }
        }
    }

    private fun ensureParentDirectory(file: File) {
        val parent = file.parentFile ?: return
        if (!parent.exists() && !parent.mkdirs()) {
            throw PdfEngineException(
                code = PdfErrorCode.IO_ERROR,
                message = "无法创建输出目录: ${parent.absolutePath}",
            )
        }
    }

    companion object {
        val ALLOWED_ROTATION_ANGLES: Set<Int> = setOf(90, 180, 270)
    }
}
