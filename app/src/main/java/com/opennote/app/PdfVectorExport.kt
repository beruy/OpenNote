package com.opennote.app

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.LayerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/** Original PDF operators and fonts are imported as vectors. Annotations use the existing renderer. */
internal fun exportOriginalPdf(book: Notebook, output: OutputStream, onPage: (Int) -> Unit, scale: Float,
    renderOverlay: (NoteDocument, OutputStream, Boolean) -> Unit) {
    val originals = mutableMapOf<String, PDDocument>()
    val memory = MemoryUsageSetting.setupTempFileOnly()
    try {
        PDDocument(memory).use { result ->
            val layers = LayerUtility(result)
            book.pages.forEachIndexed { index, note ->
                val source = note.pdfSource()
                val width = note.pageSize.widthMm * 72 / 25.4f * scale
                val height = note.pageSize.heightMm * 72 / 25.4f * scale
                val original = source?.let { originals.getOrPut(it.id) { PDDocument.load(PdfDocuments.file(it.id), memory) } }
                val originalPage = source?.let { requireNotNull(original).getPage(it.page) }
                val crop = originalPage?.cropBox
                val turned = originalPage?.rotation?.rem(180) != 0
                val originalWidth = if (turned) crop?.height else crop?.width
                val originalHeight = if (turned) crop?.width else crop?.height
                val standard = source != null && scale == 1f && originalWidth != null && originalHeight != null &&
                    kotlin.math.abs(width - originalWidth) < .5f && kotlin.math.abs(height - originalHeight) < .5f &&
                    note.strokes.first { it.isBackground }.points == objectPoints(0f,0f,1f,1f)
                val target = if (standard) result.importPage(requireNotNull(originalPage)).also { it.resources = originalPage.resources }
                    else PDPage(PDRectangle(width, height)).also(result::addPage)
                if (source != null && !standard) {
                    val page = requireNotNull(originalPage)
                    val form = layers.importPageAsForm(requireNotNull(original), page)
                    // Map original crop coordinates through /Rotate and the user's existing background frame.
                    form.cosObject.removeItem(COSName.MATRIX)
                    form.bBox = page.cropBox
                    val crop = page.cropBox
                    val frame = note.strokes.first { it.isBackground }.points
                    val from = listOf(InkPoint(0f, 0f), InkPoint(1f, 0f), InkPoint(0f, 1f)).map {
                        pdfOriginalPoint(it, crop.lowerLeftX, crop.lowerLeftY, crop.width, crop.height, page.rotation)
                    }
                    val to = listOf(frame[0], frame[1], frame[3]).map { InkPoint(it.x * width, (1 - it.y) * height) }
                    PDPageContentStream(result, target).use { content ->
                        content.transform(pdfAffine(from, to))
                        content.drawForm(form)
                    }
                }
                val bytes = ByteArrayOutputStream()
                renderOverlay(if (source == null) note else note.copy(strokes = note.strokes.filterNot { it.isBackground }, undo = emptyList(), redo = emptyList()), bytes, source == null)
                PDDocument.load(bytes.toByteArray()).use { annotation ->
                    val form = layers.importPageAsForm(annotation, 0)
                    val rectangle = annotation.getPage(0).mediaBox
                    PDPageContentStream(result, target, PDPageContentStream.AppendMode.APPEND, true, true).use { content ->
                        if (standard) {
                            val page = requireNotNull(originalPage)
                            val crop = page.cropBox
                            val from = listOf(InkPoint(0f,0f),InkPoint(rectangle.width,0f),InkPoint(0f,rectangle.height))
                            val to = listOf(InkPoint(0f,1f),InkPoint(1f,1f),InkPoint(0f,0f)).map {
                                pdfOriginalPoint(it,crop.lowerLeftX,crop.lowerLeftY,crop.width,crop.height,page.rotation)
                            }
                            content.transform(pdfAffine(from,to))
                        } else content.transform(Matrix.getScaleInstance(width / rectangle.width, height / rectangle.height))
                        content.drawForm(form)
                    }
                }
                onPage(index + 1)
            }
            result.save(output)
        }
    } finally { originals.values.forEach { it.close() } }
}

private fun pdfAffine(from: List<InkPoint>, to: List<InkPoint>): Matrix {
    val x = from[1].x - from[0].x; val y = from[1].y - from[0].y
    val u = from[2].x - from[0].x; val v = from[2].y - from[0].y
    val determinant = x * v - y * u
    require(determinant != 0f)
    val a = ((to[1].x - to[0].x) * v - (to[2].x - to[0].x) * y) / determinant
    val c = ((to[2].x - to[0].x) * x - (to[1].x - to[0].x) * u) / determinant
    val b = ((to[1].y - to[0].y) * v - (to[2].y - to[0].y) * y) / determinant
    val d = ((to[2].y - to[0].y) * x - (to[1].y - to[0].y) * u) / determinant
    return Matrix(a, b, c, d, to[0].x - a * from[0].x - c * from[0].y, to[0].y - b * from[0].x - d * from[0].y)
}
