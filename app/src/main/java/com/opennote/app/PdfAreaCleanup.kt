package com.opennote.app

import android.graphics.Bitmap
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import androidx.core.graphics.createBitmap

enum class PdfCleanupMode { REMOVE_MARKS, CLEAR_AREA }

/** Local restoration for light paper with horizontal/vertical ruling, not a generative image editor. */
internal fun cleanPaperPixels(pixels: IntArray, width: Int, height: Int, polygon: List<InkPoint>,
    mode: PdfCleanupMode, paperColor: Int): IntArray {
    require(width > 0 && height > 0 && pixels.size.toLong() == width.toLong() * height)
    require(polygon.size >= 3 && polygon.all { it.x.isFinite() && it.y.isFinite() })
    val left = floor(polygon.minOf { it.x } * width).toInt().coerceIn(0, width)
    val right = ceil(polygon.maxOf { it.x } * width).toInt().coerceIn(0, width)
    val top = floor(polygon.minOf { it.y } * height).toInt().coerceIn(0, height)
    val bottom = ceil(polygon.maxOf { it.y } * height).toInt().coerceIn(0, height)
    if (left >= right || top >= bottom) return pixels
    fun brightness(color: Int): Int = ((color shr 16 and 255) * 77 + (color shr 8 and 255) * 150 + (color and 255) * 29) shr 8
    val rows = IntArray(bottom - top); val columns = IntArray(right - left)
    if (mode == PdfCleanupMode.REMOVE_MARKS) {
        val pad = maxOf(24, minOf(128, maxOf(right - left, bottom - top) / 2))
        val contextLeft = (left - pad).coerceAtLeast(0); val contextRight = (right + pad).coerceAtMost(width)
        val contextTop = (top - pad).coerceAtLeast(0); val contextBottom = (bottom + pad).coerceAtMost(height)
        var lightPixels = 0
        for (y in contextTop until contextBottom) for (x in contextLeft until contextRight) {
            if (brightness(pixels[y * width + x]) >= 170) lightPixels++
        }
        require(lightPixels.toLong() * 2 >= (contextRight - contextLeft).toLong() * (contextBottom - contextTop)) {
            "This background is too dark or complex for local restoration. Try Clear PDF area and check the preview."
        }
        // A robust bright percentile ignores black writing while retaining continuous pale ruling.
        fun background(start: Int, count: Int, stride: Int): Int {
            val histogram = IntArray(256)
            var eligible = 0
            repeat(count) { i -> val level = brightness(pixels[start + i * stride]); if (level >= 100) { histogram[level]++; eligible++ } }
            if (eligible == 0) return paperColor
            var remaining = (eligible * .7f).toInt()
            var level = 100
            while (level < 255 && remaining >= histogram[level]) { remaining -= histogram[level]; level++ }
            var red = 0L; var green = 0L; var blue = 0L; var matches = 0
            repeat(count) { i -> val color = pixels[start + i * stride]
                if (brightness(color) == level) { red += color shr 16 and 255; green += color shr 8 and 255; blue += color and 255; matches++ }
            }
            return if (matches == 0) paperColor else 0xFF000000.toInt() or
                ((red / matches).toInt() shl 16) or ((green / matches).toInt() shl 8) or (blue / matches).toInt()
        }
        for (y in top until bottom) rows[y - top] = background(y * width + contextLeft, contextRight - contextLeft, 1)
        for (x in left until right) columns[x - left] = background(contextTop * width + x, contextBottom - contextTop, width)
        require(rows.count { brightness(it) >= 170 } * 2 >= rows.size && columns.count { brightness(it) >= 170 } * 2 >= columns.size) {
            "This background is too dark or complex for local restoration. Try Clear PDF area and check the preview."
        }
    }
    fun replacementAt(x: Int, y: Int): Int {
        if (mode == PdfCleanupMode.CLEAR_AREA) return paperColor or 0xFF000000.toInt()
        val row = rows[y - top]; val column = columns[x - left]
        return if (brightness(row) < brightness(column)) row else column
    }
    var result: IntArray? = null
    for (y in top until bottom) for (x in left until right) {
        if (!insidePolygon(InkPoint((x + .5f) / width, (y + .5f) / height), polygon)) continue
        val index = y * width + x
        val replacement = replacementAt(x, y)
        val old = pixels[index]
        if (old != replacement && (mode == PdfCleanupMode.CLEAR_AREA || brightness(old) < brightness(replacement) - 8)) {
            if (result == null) result = pixels.copyOf()
            result[index] = replacement
        }
    }
    return result ?: pixels
}

/** PDF backgrounds are deliberately editable only through this explicit, previewed operation. */
internal fun NoteDocument.cleanPdfArea(outline: List<InkPoint>, mode: PdfCleanupMode): NoteDocument {
    if (pdfSource() != null) return cleanOriginalPdfArea(outline, mode)
    val backgrounds = strokes.mapIndexedNotNull { index, ink ->
        if (!ink.isBackground || ink.tool != InkTool.IMAGE || ink.points.size < 4) return@mapIndexedNotNull null
        val a = ink.points[0]; val b = ink.points[1]; val d = ink.points[3]
        val ux = b.x - a.x; val uy = b.y - a.y; val vx = d.x - a.x; val vy = d.y - a.y
        val determinant = ux * vy - uy * vx
        if (!determinant.isFinite() || abs(determinant) < 1e-8f) return@mapIndexedNotNull null
        val local = outline.map { p -> val dx = p.x - a.x; val dy = p.y - a.y
            InkPoint((dx * vy - dy * vx) / determinant, (ux * dy - uy * dx) / determinant) }
        val bitmap = requireNotNull(imageBitmap(ink.image)) { "Cannot read the imported page image." }
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val cleaned = cleanPaperPixels(pixels, bitmap.width, bitmap.height, local, mode, paperStyle.color)
        if (cleaned === pixels) return@mapIndexedNotNull null
        val output = Bitmap.createBitmap(cleaned, bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val encoded = try { ByteArrayOutputStream().use { bytes ->
            check(output.compress(Bitmap.CompressFormat.PNG, 100, bytes))
            Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
        } } finally { output.recycle() }
        require(canEmbedMedia(encoded)) { "This edit exceeds the page image/history limit. Try a smaller page image." }
        // Text/link regions intersecting the cleanup cannot remain as invisible searchable/clickable content.
        fun touches(left: Float, top: Float, right: Float, bottom: Float): Boolean {
            val x1 = floor(left * bitmap.width).toInt().coerceIn(0, bitmap.width)
            val x2 = ceil(right * bitmap.width).toInt().coerceIn(0, bitmap.width)
            val y1 = floor(top * bitmap.height).toInt().coerceIn(0, bitmap.height)
            val y2 = ceil(bottom * bitmap.height).toInt().coerceIn(0, bitmap.height)
            for (y in y1 until y2) for (x in x1 until x2) {
                val pixel = y * bitmap.width + x
                if (pixels[pixel] != cleaned[pixel]) return true
            }
            return false
        }
        val metadata = encodePdfPage(ink.pageLinks().filterNot { touches(it.left,it.top,it.right,it.bottom) },
            ink.pdfTextBlocks().filterNot { touches(it.left,it.top,it.right,it.bottom) }, ink.pdfBookmarks())
        index to ink.copy(image = encoded, text = metadata)
    }.toMap()
    val inkCleaned = cleanMagicArea(outline)
    if (backgrounds.isEmpty()) return inkCleaned
    val replacements = java.util.IdentityHashMap<Ink, Ink>()
    backgrounds.forEach { (index, replacement) -> replacements[strokes[index]] = replacement }
    val next = inkCleaned.strokes.map { replacements[it] ?: it }
    require(canEmbedMedia(*backgrounds.values.map { it.image }.toTypedArray())) { "This edit exceeds the page image/history limit." }
    return exchange(strokes.indices.toSet(), append = next)
}

/** Explicit cleanup adds a reversible overlay while retaining the immutable source document. */
private fun NoteDocument.cleanOriginalPdfArea(outline: List<InkPoint>, mode: PdfCleanupMode): NoteDocument {
    val cleaned = cleanMagicArea(outline)
    val mask = PDF_MASK + "\n" + outline.joinToString("\n") { "${it.x},${it.y}" }
    if (mode == PdfCleanupMode.CLEAR_AREA) return exchange(strokes.indices.toSet(),append = cleaned.strokes + Ink(outline, 0, 1f, InkTool.FILLED_SHAPE,
        fillColor = paperStyle.color, text = mask))
    val background = strokes.first { it.isBackground }
    val source = requireNotNull(PdfSource.parse(background.image))
    val width = 1600
    val height = (width * pageSize.height / pageSize.width).toInt().coerceIn(1,2800)
    val bitmap = createBitmap(width, height)
    try {
        androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(androidx.compose.ui.unit.Density(1f),
            androidx.compose.ui.unit.LayoutDirection.Ltr,androidx.compose.ui.graphics.Canvas(android.graphics.Canvas(bitmap)),
            androidx.compose.ui.geometry.Size(width.toFloat(),height.toFloat())) {
            drawPageInk(background,PageViewport(width.toFloat(),height.toFloat(),pageSize=pageSize,edgeToEdge=true))
        }
        val pixels = IntArray(width*height)
        bitmap.getPixels(pixels,0,width,0,0,width,height)
        val next = cleanPaperPixels(pixels,width,height,outline,mode,paperStyle.color)
        if (next === pixels) return cleaned
        for (index in pixels.indices) pixels[index] = if (next[index] != pixels[index]) next[index] else 0
        bitmap.setPixels(pixels,0,width,0,0,width,height)
        val bytes = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.PNG,100,bytes))
        val encoded = Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP)
        require(canEmbedMedia(encoded)) { "This edit exceeds the page image/history limit." }
        return exchange(strokes.indices.toSet(),append = cleaned.strokes + Ink(objectPoints(0f,0f,1f,1f),0,1f,InkTool.IMAGE,image=encoded,text=mask))
    } finally { bitmap.recycle() }
}

internal const val PDF_MASK = "pdf-mask:v1"

internal fun NoteDocument.pdfMasked(point: InkPoint): Boolean = strokes.any { ink ->
    if (!ink.text.startsWith("$PDF_MASK\n")) false else {
        val polygon = ink.text.lineSequence().drop(1).mapNotNull { line ->
            val values = line.split(',')
            val x = values.getOrNull(0)?.toFloatOrNull(); val y = values.getOrNull(1)?.toFloatOrNull()
            if (x == null || y == null) null else InkPoint(x,y)
        }.toList()
        polygon.size >= 3 && insidePolygon(point,polygon)
    }
}
