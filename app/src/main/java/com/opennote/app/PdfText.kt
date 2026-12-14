package com.opennote.app

import java.util.Base64
import java.util.Locale

internal const val PDF_TEXT_PREFIX = "pdftext:v1\n"
data class PdfTextBlock(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val valid: Boolean get() = text.isNotBlank() && listOf(left, top, right, bottom).all { it.isFinite() && it in 0f..1f } && right > left && bottom > top
}
data class PdfTextCapture(val text: String, val blocks: List<PdfTextBlock>, val source: NoteDocument, val bookId: String?, val pageIndex: Int)

fun pdfTextHighlights(blocks: List<PdfTextBlock>, page: PageSize, color: Int): List<Ink> {
    val group = java.util.UUID.randomUUID().toString()
    return blocks.filter { it.valid }.map { block ->
        val spec = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(block.left, block.top), InkPoint(block.right, block.bottom)))
        Ink(spec.outline(1f, page), 0, 1f, InkTool.FILLED_SHAPE, shape = spec,
            fillColor = (color and 0xFFFFFF) or 0x60000000, groupId = group)
    }
}

/** Keep links and bounded native text in the existing background metadata field. */
internal fun encodePdfPage(links: List<PageLink>, blocks: List<PdfTextBlock>, bookmarks: List<PdfBookmark> = emptyList()): String {
    val outline = encodePdfBookmarks(bookmarks)
    val budget = MAX_PDF_METADATA - outline.length
    val result = StringBuilder(encodePageLinks(links, budget))
    val native = StringBuilder(PDF_TEXT_PREFIX)
    for (block in blocks) {
        if (!block.valid || block.text.length > 10000) continue
        val bounds = listOf(block.left, block.top, block.right, block.bottom).joinToString(",") { "%.5f".format(Locale.US, it) }
        val line = bounds + "\t" + Base64.getEncoder().encodeToString(block.text.toByteArray(Charsets.UTF_8)) + "\n"
        if (result.length + native.length + line.length > budget) continue
        native.append(line)
    }
    if (native.length > PDF_TEXT_PREFIX.length) result.append(native)
    result.append(outline)
    return result.toString()
}

fun Ink.pdfTextBlocks(): List<PdfTextBlock> {
    if (!isBackground) return emptyList()
    PdfSource.parse(image)?.let { source ->
        return copy(image = "", text = PdfMetadata.read(source)).pdfTextBlocks()
    }
    val native = if (text.startsWith(PDF_TEXT_PREFIX)) text.removePrefix(PDF_TEXT_PREFIX)
        else text.substringAfter("\n$PDF_TEXT_PREFIX", "")
    return native.substringBefore("\n$PDF_BOOKMARK_PREFIX").lineSequence().mapNotNull { line -> runCatching {
        val parts = line.split('\t', limit = 2)
        val box = parts[0].split(',').map(String::toFloat)
        require(box.size == 4)
        PdfTextBlock(String(Base64.getDecoder().decode(parts[1]), Charsets.UTF_8), box[0], box[1], box[2], box[3]).takeIf { it.valid }
    }.getOrNull() }.toList()
}

/** Native text follows the background's affine frame after page rotation/resizing. */
fun NoteDocument.pdfTextBlocks(): List<PdfTextBlock> = strokes.filter { it.isBackground && it.points.size >= 4 }.flatMap { ink ->
    val a = ink.points[0]; val b = ink.points[1]; val d = ink.points[3]
    ink.pdfTextBlocks().map { block ->
        val corners = listOf(block.left to block.top, block.right to block.top, block.right to block.bottom, block.left to block.bottom).map { (u, v) ->
            InkPoint(a.x + (b.x - a.x) * u + (d.x - a.x) * v, a.y + (b.y - a.y) * u + (d.y - a.y) * v)
        }
        block.copy(left = corners.minOf { it.x }, top = corners.minOf { it.y }, right = corners.maxOf { it.x }, bottom = corners.maxOf { it.y })
    }
}.filterNot { pdfMasked(InkPoint((it.left+it.right)/2,(it.top+it.bottom)/2)) }

fun NoteDocument.nativePdfText(): String = pdfTextBlocks().joinToString("\n") { it.text }
fun NoteDocument.pdfTextIn(outline: List<InkPoint>): List<PdfTextBlock> = if (outline.size < 3) emptyList() else pdfTextBlocks().filter {
    insidePolygon(InkPoint((it.left + it.right) / 2, (it.top + it.bottom) / 2), outline)
}
