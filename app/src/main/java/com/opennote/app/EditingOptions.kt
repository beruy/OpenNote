package com.opennote.app

/** System families and bundled OFL fonts. New entries are appended because documents store ordinals. */
enum class TextFont(val label: String, val family: String, val resId: Int? = null) {
    SANS("Sans", "sans-serif"), SERIF("Serif", "serif"), MONO("Mono", "monospace"),
    CONDENSED("Condensed", "sans-serif-condensed"), LIGHT("Light", "sans-serif-light"),
    HANDWRITING("Handwriting", "cursive"), CASUAL("Casual", "casual"), SMALL_CAPS("Small caps", "sans-serif-smallcaps"),
    TYPEWRITER("Typewriter", "serif-monospace"), MEDIUM("Medium", "sans-serif-medium"),
    CAVEAT("Caveat", "cursive", R.font.caveat),
    DANCING_SCRIPT("Dancing Script", "cursive", R.font.dancing_script),
    PACIFICO("Pacifico", "cursive", R.font.pacifico),
    PATRICK_HAND("Patrick Hand", "cursive", R.font.patrick_hand),
    SHADOWS_INTO_LIGHT("Shadows Into Light", "cursive", R.font.shadows_into_light)
}
enum class TextAlignment(val label: String) { LEFT("Left"), CENTER("Center"), RIGHT("Right") }
data class TextStyleSpec(val bold: Boolean = false, val italic: Boolean = false,
    val underline: Boolean = false, val strike: Boolean = false, val font: TextFont = TextFont.SANS,
    val alignment: TextAlignment = TextAlignment.LEFT, val background: Int? = null,
    val backgroundRounding: Float = 0f, val padding: Float = 0f) {
    init {
        require(backgroundRounding.isFinite() && backgroundRounding in 0f..1f)
        require(padding.isFinite() && padding in 0f..40f)
    }
    fun inset(width: Float, height: Float = 0f): Float {
        // Keep the first/last glyph inside heavily rounded corners, even with a small user padding.
        val cornerInset = minOf(width, height).coerceAtLeast(0f) / 2 * backgroundRounding * 0.293f
        return maxOf(padding, cornerInset).coerceAtMost(((width - 1f) / 2).coerceAtLeast(0f))
    }
}

enum class InkCategory(val label: String) {
    HANDWRITING("Handwriting"), HIGHLIGHTER("Highlighter"), SHAPES("Shapes"), TEXT("Text"), IMAGES("Images"), AUDIO("Audio"), TABLES("Tables"), STICKY_NOTES("Sticky notes"), VIDEOS("Videos")
}
val Ink.category: InkCategory get() = when (tool) {
    InkTool.PEN -> InkCategory.HANDWRITING
    InkTool.HIGHLIGHTER -> InkCategory.HIGHLIGHTER
    InkTool.SHAPE, InkTool.FILLED_SHAPE -> InkCategory.SHAPES
    InkTool.TEXT -> InkCategory.TEXT
    InkTool.IMAGE -> InkCategory.IMAGES
    InkTool.AUDIO -> InkCategory.AUDIO
    InkTool.TABLE -> InkCategory.TABLES
    InkTool.STICKY -> InkCategory.STICKY_NOTES
    InkTool.VIDEO -> InkCategory.VIDEOS
}

data class SelectionOptions(val rectangle: Boolean = false, val fullyContained: Boolean = false,
    val categories: Set<InkCategory> = InkCategory.entries.toSet(), val includeLocked: Boolean = false) {
    fun accepts(ink: Ink): Boolean = !ink.isBackground && (!ink.locked || includeLocked) && ink.category in categories
}

fun selectionPolygon(path: List<InkPoint>, rectangle: Boolean): List<InkPoint> {
    if (!rectangle || path.size < 2) return path
    val a = path.first(); val b = path.last()
    return listOf(InkPoint(minOf(a.x,b.x), minOf(a.y,b.y)), InkPoint(maxOf(a.x,b.x), minOf(a.y,b.y)),
        InkPoint(maxOf(a.x,b.x), maxOf(a.y,b.y)), InkPoint(minOf(a.x,b.x), maxOf(a.y,b.y)))
}

data class PageSearchResult(val pageIndex: Int, val objectIndex: Int, val excerpt: String)
/**
 * Searches typed text, audio labels and outline headings, and with [read] the words read from a
 * page's handwriting, PDF or scanned picture (see [SearchIndex]); those results point at the page.
 */
fun Notebook.searchText(query: String, read: (NoteDocument) -> String? = { null }): List<PageSearchResult> {
    val needle = query.trim()
    if (needle.isEmpty()) return emptyList()
    return pages.flatMapIndexed { pageIndex, page ->
        val headings = page.outlineTitles().filter { it.contains(needle, true) }.map {
            PageSearchResult(pageIndex, -1, it)
        }
        val written = read(page)?.let { excerptAround(it, needle) }?.let { listOf(PageSearchResult(pageIndex, -1, "✍ $it")) }.orEmpty()
        val native = excerptAround(page.nativePdfText(), needle)?.let { listOf(PageSearchResult(pageIndex, -1, "PDF · $it")) }.orEmpty()
        headings + native + written + page.strokes.mapIndexedNotNull { index, ink ->
            if (ink.isBackground) return@mapIndexedNotNull null
            val found = ink.text.indexOf(needle, ignoreCase = true)
            if (found < 0) null else {
                val start = (found - 36).coerceAtLeast(0)
                val end = (found + needle.length + 76).coerceAtMost(ink.text.length)
                PageSearchResult(pageIndex, index, (if (start > 0) "…" else "") +
                    ink.text.substring(start,end).replace('\n',' ') + if (end < ink.text.length) "…" else "")
            }
        }
    }
}

/** Strict, bounded 1-based page range parser used by PDF export. */
fun parsePageRange(value: String, pageCount: Int): List<Int>? {
    if (pageCount <= 0 || value.isBlank() || value.length > 5000) return null
    val result = sortedSetOf<Int>()
    for (part in value.split(',')) {
        val match = Regex("""\s*(\d+)\s*(?:-\s*(\d+)\s*)?""").matchEntire(part) ?: return null
        val first = match.groupValues[1].toIntOrNull() ?: return null
        val last = match.groupValues[2].ifEmpty { match.groupValues[1] }.toIntOrNull() ?: return null
        if (first !in 1..pageCount || last !in first..pageCount) return null
        for (page in first..last) result += page - 1
    }
    return result.toList().takeIf { it.isNotEmpty() }
}

data class PenPreset(
    val color: Int,
    val width: Float,
    val style: PenStyle,
    val lineStyle: ShapeLineStyle = ShapeLineStyle.SOLID,
    val pressureSensitivity: Float? = null,
    val stabilization: Int? = null
)


data class PaperStyle(val color: Int = 0xFFFFFFFF.toInt(), val rulingColor: Int = 0xFFC9D6EA.toInt(), val spacing: Float = 1f, val lineWidth: Float = 1f) {
    init { require(spacing.isFinite() && spacing in 0.5f..3f); require(lineWidth.isFinite() && lineWidth in 0.25f..4f) }
}

enum class CropShape(val label: String) { RECTANGLE("Rectangle"), ELLIPSE("Ellipse"), FREEFORM("Freeform") }

/**
 * Part of an image to keep, in the image's own 0..1 coordinates. An ellipse fills the rectangle;
 * a freeform [outline] (also 0..1 of the whole image) keeps only what lies inside it, and the
 * rectangle is then its bounding box. Outside a non-rectangular shape the image becomes transparent.
 */
data class ImageCrop(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f,
    val shape: CropShape = CropShape.RECTANGLE, val outline: List<InkPoint> = emptyList()) {
    init {
        require(listOf(left,top,right,bottom).all { it.isFinite() && it in 0f..1f })
        require(left < right && top < bottom)
        require(shape != CropShape.FREEFORM || outline.size >= 3)
        require(outline.all { it.x.isFinite() && it.y.isFinite() && it.x in 0f..1f && it.y in 0f..1f })
    }
    companion object {
        /** A freeform crop from a drawn outline; null when it encloses (almost) nothing. */
        fun freeform(outline: List<InkPoint>): ImageCrop? {
            if (outline.size < 3) return null
            val clamped = outline.map { InkPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }
            val l = clamped.minOf { it.x }; val r = clamped.maxOf { it.x }
            val t = clamped.minOf { it.y }; val b = clamped.maxOf { it.y }
            if (r - l < 0.02f || b - t < 0.02f) return null
            val first = clamped.first()
            val end = clamped.maxBy { (it.x - first.x) * (it.x - first.x) + (it.y - first.y) * (it.y - first.y) }
            if (clamped.none { kotlin.math.abs((end.x - first.x) * (it.y - first.y) -
                    (end.y - first.y) * (it.x - first.x)) >= 0.0001f }) return null
            return ImageCrop(l, t, r, b, CropShape.FREEFORM, clamped)
        }
    }
}

/** Crop in the image's own coordinate system, including rotated or mirrored frames. */
fun cropFrame(points: List<InkPoint>, crop: ImageCrop): List<InkPoint> {
    require(points.size >= 4)
    return objectPoints(crop.left, crop.top, crop.right, crop.bottom).map { imageFramePoint(points, it.x, it.y) }
}

internal fun imageFramePoint(points: List<InkPoint>, u: Float, v: Float): InkPoint {
    val a = points[0]; val b = points[1]; val c = points[2]; val d = points[3]
    return InkPoint(a.x * (1-u) * (1-v) + b.x * u * (1-v) + c.x * u * v + d.x * (1-u) * v,
        a.y * (1-u) * (1-v) + b.y * u * (1-v) + c.y * u * v + d.y * (1-u) * v)
}

/** The first image and the area its current pixels occupy in that original. */
data class ImageEditSource(val image: String, val bounds: ImageCrop) {
    init {
        require(image.isNotEmpty() && bounds.shape == CropShape.RECTANGLE && bounds.outline.isEmpty())
        require(bounds.right - bounds.left >= 0.000001f && bounds.bottom - bounds.top >= 0.000001f)
    }
}

internal fun Ink.withImageEdit(encoded: String, kept: ImageCrop): Ink {
    if (encoded == image && kept == ImageCrop() || attachedFile != null) return this
    val old = imageEditSource
    val bounds = old?.bounds ?: ImageCrop()
    val width = bounds.right - bounds.left
    val height = bounds.bottom - bounds.top
    val source = ImageEditSource(old?.image ?: image, ImageCrop(
        bounds.left + kept.left * width, bounds.top + kept.top * height,
        bounds.left + kept.right * width, bounds.top + kept.bottom * height))
    return copy(image = encoded, points = cropFrame(points, kept), imageEditSource = source)
}

/** Recover the full frame in the picture's current orientation and fit it onto the paper if needed. */
internal fun Ink.originalImage(): Ink {
    // A file card's "source" is the attached file, not a picture.
    if (attachedFile != null) return this
    val source = imageEditSource ?: return this
    val crop = source.bounds
    val width = crop.right - crop.left
    val height = crop.bottom - crop.top
    val a = points[0]; val b = points[1]; val d = points[3]
    val full = if (crop == ImageCrop()) points else objectPoints(0f, 0f, 1f, 1f).map {
        val u = (it.x - crop.left) / width
        val v = (it.y - crop.top) / height
        InkPoint(a.x + (b.x - a.x) * u + (d.x - a.x) * v, a.y + (b.y - a.y) * u + (d.y - a.y) * v)
    }
    val left = full.minOf { it.x }; val top = full.minOf { it.y }
    val right = full.maxOf { it.x }; val bottom = full.maxOf { it.y }
    val scale = 1f / maxOf(1f, right - left, bottom - top)
    val dx = 0f.coerceIn(-left * scale, (1f - right * scale).coerceAtLeast(-left * scale))
    val dy = 0f.coerceIn(-top * scale, (1f - bottom * scale).coerceAtLeast(-top * scale))
    val fitted = if (scale == 1f && dx == 0f && dy == 0f) full else full.map {
        InkPoint((it.x * scale + dx).coerceIn(0f, 1f), (it.y * scale + dy).coerceIn(0f, 1f))
    }
    return copy(image = source.image, points = fitted, imageEditSource = null)
}
