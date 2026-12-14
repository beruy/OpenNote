package com.opennote.app

import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Turns pen strokes into typed text with ML Kit's on-device handwriting recognition (the
 * strokes themselves, not a picture of them, so joined-up writing works too). The language model
 * (a few MB) is downloaded once, the first time it is needed; after that it works offline.
 * Calls block: run them off the main thread.
 */
object HandwritingToText {
    /** Choices for the handwriting language: a BCP 47 tag and its name; "" follows the device language. */
    val LANGUAGES = listOf("" to "Device language", "tr-TR" to "Türkçe", "en-US" to "English")

    /** The chosen handwriting language (see [LANGUAGES]); set from the editor settings. */
    @Volatile var language: String = ""

    fun languageName(tag: String): String = LANGUAGES.firstOrNull { it.first == tag }?.second ?: tag

    /** The next choice in [LANGUAGES], for a menu item that cycles through them. */
    fun nextLanguage(tag: String): String {
        val index = LANGUAGES.indexOfFirst { it.first == tag }
        return LANGUAGES[(index + 1).mod(LANGUAGES.size)].first
    }

    /**
     * ML Kit names its handwriting models with a region ("tr-TR"); a bare language ("tr") or a device locale with
     * extensions does not match any model, and recognition then fell back to English, which cannot read ç, ğ, ı, ş.
     */
    private val MODEL_REGIONS = mapOf("tr" to "tr-TR", "en" to "en-US", "de" to "de-DE", "fr" to "fr-FR",
        "es" to "es-ES", "it" to "it-IT", "pt" to "pt-BR", "ru" to "ru-RU", "ar" to "ar", "ja" to "ja")

    /** Language tags to try: the chosen language, the device language (with and without its region), then English. */
    fun languages(locale: Locale = Locale.getDefault(), preferred: String = language): List<String> {
        val plain = if (locale.country.isEmpty()) locale.language else "${locale.language}-${locale.country}"
        return listOfNotNull(preferred, plain, MODEL_REGIONS[locale.language], locale.language, "en-US")
            .distinct().filter { it.isNotBlank() }
    }

    private fun model(): DigitalInkRecognitionModel {
        val id = languages().firstNotNullOfOrNull { tag -> runCatching { DigitalInkRecognitionModelIdentifier.fromLanguageTag(tag) }.getOrNull() }
            ?: error("Handwriting recognition is not available for this language")
        return DigitalInkRecognitionModel.builder(id).build()
    }

    /**
     * The text written with [strokes] (in drawing order). [before] is the text already written
     * just before, which helps the recognizer with word spacing and capitals.
     */
    fun recognize(strokes: List<Ink>, pageSize: PageSize, before: String = ""): String {
        val pen = strokes.filter { it.points.isNotEmpty() && (it.tool == InkTool.PEN || it.tool == InkTool.HIGHLIGHTER) }
        if (pen.isEmpty()) return ""
        val model = model()
        Tasks.await(RemoteModelManager.getInstance().download(model, DownloadConditions.Builder().build()), 3, TimeUnit.MINUTES)
        val ink = com.google.mlkit.vision.digitalink.recognition.Ink.builder()
        var time = 0L
        for (stroke in pen) {
            val builder = com.google.mlkit.vision.digitalink.recognition.Ink.Stroke.builder()
            // Stored strokes have no timing, so samples are spaced evenly, as when writing at a steady pace.
            stroke.points.forEach { p -> builder.addPoint(com.google.mlkit.vision.digitalink.recognition.Ink.Point.create(p.x * pageSize.width, p.y * pageSize.height, time)); time += 10 }
            ink.addStroke(builder.build())
            time += 150
        }
        val box = selectionBounds(pen, pen.indices.toSet())
        val context = RecognitionContext.builder().setPreContext(before.takeLast(20))
            .apply { box?.let { setWritingArea(WritingArea(((it.maxX - it.minX) * pageSize.width).coerceAtLeast(1f),
                ((it.maxY - it.minY) * pageSize.height).coerceAtLeast(1f))) } }
            .build()
        val recognizer = DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(model).build())
        try {
            val result = Tasks.await(recognizer.recognize(ink.build(), context), 30, TimeUnit.SECONDS)
            return result.getCandidates().firstOrNull()?.getText().orEmpty().trim()
        } finally { recognizer.close() }
    }
}

/** Text size (page units) that matches handwriting about [height] tall: letters are a little smaller than the line. */
fun textSizeForHandwriting(height: Float): Float = (height * 0.7f).coerceIn(12f, 96f)

/** Adds [words] to [text] with one space between, as further writing does. */
fun appendWords(text: String, words: String): String = insertWordsAt(text, words, text.length)

// ---- Scribble to erase ----

/**
 * True for a quick back-and-forth scribble (Notewise "scribble to erase"): the pen sweeps over the
 * same stretch at least four times, so it travels much further across than the scribble is wide.
 * Joined-up writing moves on along the line and does not count.
 */
fun isScribble(points: List<InkPoint>, pageSize: PageSize): Boolean {
    if (points.size < 12) return false
    if (isTravellingScribble(points, pageSize)) return true
    val xs = points.map { it.x * pageSize.width }; val ys = points.map { it.y * pageSize.height }
    val width = xs.max() - xs.min(); val height = ys.max() - ys.min()
    // Sweeps run along the longer side of the scribble.
    val along = if (width >= height) xs else ys
    val span = maxOf(width, height)
    if (span < 12f) return false
    val travelled = along.zipWithNext().sumOf { (a, b) -> kotlin.math.abs(b - a).toDouble() }.toFloat()
    if (travelled < span * 3.2f) return false
    // Count turns where the pen had swept at least a third of the scribble since the last one.
    var turns = 0; var direction = 0; var start = along.first()
    for (i in 1 until along.size) {
        val d = along[i] - along[i - 1]
        if (kotlin.math.abs(d) < 0.5f) continue
        val now = if (d > 0) 1 else -1
        if (direction != 0 && now != direction) {
            if (kotlin.math.abs(along[i - 1] - start) >= span * 0.33f) turns++
            start = along[i - 1]
        }
        direction = now
    }
    return turns >= 4
}

/**
 * A scribble drawn along a word: tight back-and-forth strokes across a band (in any direction,
 * found from the points' principal axis) while the pen moves on along it. The pen must swing
 * across most of the band many times and cover it densely: ink about five times as long as the
 * band's length and width together. Joined-up writing like "mmmm" swings too, but its ink is far
 * shorter for its size, so it is not taken for a scribble.
 */
internal fun isTravellingScribble(points: List<InkPoint>, pageSize: PageSize): Boolean {
    if (points.size < 24) return false
    val xs = points.map { it.x * pageSize.width }; val ys = points.map { it.y * pageSize.height }
    val mx = xs.average().toFloat(); val my = ys.average().toFloat()
    var sxx = 0f; var syy = 0f; var sxy = 0f
    for (i in xs.indices) { val dx = xs[i] - mx; val dy = ys[i] - my; sxx += dx * dx; syy += dy * dy; sxy += dx * dy }
    val angle = 0.5f * kotlin.math.atan2(2 * sxy, sxx - syy)
    val ux = kotlin.math.cos(angle); val uy = kotlin.math.sin(angle)
    val along = xs.indices.map { (xs[it] - mx) * ux + (ys[it] - my) * uy }
    val across = xs.indices.map { -(xs[it] - mx) * uy + (ys[it] - my) * ux }
    val length = along.max() - along.min(); val width = across.max() - across.min()
    if (width < 6f) return false
    val ink = xs.indices.drop(1).sumOf { kotlin.math.hypot(xs[it] - xs[it - 1], ys[it] - ys[it - 1]).toDouble() }.toFloat()
    if (ink < 5f * (length + width)) return false
    // Swings across the band that reach at least half of its width.
    var swings = 0; var direction = 0; var start = across.first()
    for (i in 1 until across.size) {
        val d = across[i] - across[i - 1]
        if (kotlin.math.abs(d) < 0.3f) continue
        val now = if (d > 0) 1 else -1
        if (direction != 0 && now != direction) {
            if (kotlin.math.abs(across[i - 1] - start) >= width * 0.5f) swings++
            start = across[i - 1]
        }
        direction = now
    }
    // Many swings, packed closer together than the band is wide.
    return swings >= 8 && swings * width >= 1.2f * length
}

/**
 * The strokes a scribble crosses out entirely: writing and highlights it passes over that lie mostly
 * (60% or more) under the scribbled area. Pictures, tables, sticky notes and locked or imported pages
 * are never erased this way. Strokes only partly under it lose just that part (see [scribbleErasure]).
 */
fun scribbledOut(strokes: List<Ink>, scribble: List<InkPoint>, pageSize: PageSize, reach: Float): Set<Int> =
    scribbleErasure(strokes, scribble, pageSize, reach).first

/** Area a scribble covers: the convex hull of its points, in page units. */
internal fun scribbleHull(scribble: List<InkPoint>, pageSize: PageSize): List<InkPoint> {
    val points = scribble.map { InkPoint(it.x * pageSize.width, it.y * pageSize.height) }.distinct()
        .sortedWith(compareBy<InkPoint> { it.x }.thenBy { it.y })
    if (points.size < 3) return points
    fun cross(o: InkPoint, a: InkPoint, b: InkPoint) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
    val lower = mutableListOf<InkPoint>()
    for (p in points) { while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), p) <= 0f) lower.removeAt(lower.lastIndex); lower += p }
    val upper = mutableListOf<InkPoint>()
    for (p in points.asReversed()) { while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), p) <= 0f) upper.removeAt(upper.lastIndex); upper += p }
    return lower.dropLast(1) + upper.dropLast(1)
}

/**
 * What a scribble erases: strokes lying mostly under it go entirely (first), and strokes only partly
 * under it keep the parts outside it (second: index to remaining pieces). A long joined-up line that a
 * scribble crosses at one word therefore loses only that word, not the whole line.
 */
fun scribbleErasure(strokes: List<Ink>, scribble: List<InkPoint>, pageSize: PageSize, reach: Float): Pair<Set<Int>, Map<Int, List<Ink>>> {
    val hull = scribbleHull(scribble, pageSize)
    val path = scribble.map { InkPoint(it.x * pageSize.width, it.y * pageSize.height) }
    val margin = reach.coerceAtLeast(0f) + 1f
    fun distanceToSegment(p: InkPoint, a: InkPoint, b: InkPoint): Float {
        val dx = b.x - a.x; val dy = b.y - a.y
        val length = dx * dx + dy * dy
        val t = if (length < 1e-6f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / length).coerceIn(0f, 1f)
        return kotlin.math.hypot(p.x - (a.x + dx * t), p.y - (a.y + dy * t))
    }
    fun under(p: InkPoint): Boolean = if (hull.size >= 3) insidePolygon(p, hull) || hull.indices.any { i ->
        distanceToSegment(p, hull[i], hull[(i + 1) % hull.size]) <= margin
    } else path.zipWithNext().any { (a, b) -> distanceToSegment(p, a, b) <= margin }
    val removed = mutableSetOf<Int>()
    val split = mutableMapOf<Int, List<Ink>>()
    strokes.forEachIndexed { i, ink ->
        if (ink.locked || ink.isBackground || ink.shape != null || ink.tool !in setOf(InkTool.PEN, InkTool.HIGHLIGHTER)) return@forEachIndexed
        if (path.zipWithNext().none { (a, b) -> ink.hitByEraser(a, b, pageSize.width, pageSize.height, reach) }) return@forEachIndexed
        // Samples about 1.5 page units apart, so a long straight piece is cut where the scribble starts.
        val samples = mutableListOf(ink.points.first())
        ink.points.zipWithNext().forEach { (a, b) ->
            val length = kotlin.math.hypot((b.x - a.x) * pageSize.width, (b.y - a.y) * pageSize.height)
            val count = kotlin.math.ceil(length / 1.5f).toInt().coerceIn(1, 2048)
            for (k in 1..count) {
                val t = k.toFloat() / count
                samples += InkPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.pressure + (b.pressure - a.pressure) * t)
            }
        }
        val covered = samples.map { under(InkPoint(it.x * pageSize.width, it.y * pageSize.height)) }
        val inside = covered.count { it }
        if (inside == 0) return@forEachIndexed
        if (inside >= samples.size * 0.6f) { removed += i; return@forEachIndexed }
        val pieces = mutableListOf<Ink>()
        var run = mutableListOf<InkPoint>()
        fun finish() {
            // Crumbs shorter than a pen width are dropped rather than left as dots.
            val length = run.zipWithNext().sumOf { (a, b) -> kotlin.math.hypot((b.x - a.x) * pageSize.width, (b.y - a.y) * pageSize.height).toDouble() }
            if (run.size >= 2 && length >= ink.width.coerceAtLeast(2f)) pieces += ink.copy(points = run.toList())
            run = mutableListOf()
        }
        samples.forEachIndexed { k, point -> if (covered[k]) finish() else run += point }
        finish()
        if (pieces.isEmpty()) removed += i else split[i] = pieces
    }
    return removed to split
}

/** Repeated shading inside a closed drawing must stay ink, even with scratch-out enabled. */
fun isDrawingFill(page: NoteDocument, scribble: List<InkPoint>): Boolean {
    if (scribble.isEmpty()) return false
    val hidden = hiddenByFoldedStickies(page.strokes)
    return page.strokes.withIndex().any { (index, ink) ->
        if (index in hidden || ink.isBackground || ink.points.size < 4) return@any false
        val shape = ink.shape
        if (shape != null && !shape.kind.canFill) return@any false
        if (shape == null && ink.tool !in setOf(InkTool.PEN, InkTool.SHAPE, InkTool.FILLED_SHAPE)) return@any false
        if (ink.points.indices.drop(1).any(ink::startsContour)) return@any false
        val bounds = selectionBounds(listOf(ink), setOf(0)) ?: return@any false
        val width = (bounds.maxX - bounds.minX) * page.pageSize.width
        val height = (bounds.maxY - bounds.minY) * page.pageSize.height
        if (minOf(width, height) < 12f) return@any false
        if (shape == null) {
            val first = ink.points.first(); val last = ink.points.last()
            val gap = kotlin.math.hypot((last.x-first.x)*page.pageSize.width, (last.y-first.y)*page.pageSize.height)
            if (ink.tool != InkTool.FILLED_SHAPE && gap > maxOf(3f, minOf(width, height) * .05f)) return@any false
            val polygonArea = kotlin.math.abs(ink.points.indices.sumOf { i ->
                val a = ink.points[i]; val b = ink.points[(i + 1) % ink.points.size]
                (a.x.toDouble()*b.y - b.x.toDouble()*a.y) * page.pageSize.width * page.pageSize.height
            }) / 2
            if (polygonArea < width * height * .15) return@any false
        }
        // A few samples on the border may fall outside because of pen width or pointer jitter.
        scribble.count { insidePolygon(it, ink.points) } >= scribble.size * .85f
    }
}

/** [box] showing [text]; an upright box keeps its width and grows or shrinks to fit its lines. */
fun textBoxWithText(box: Ink, text: String, page: PageSize): Ink {
    val updated = box.copy(text = text)
    val a = box.points.getOrNull(0); val b = box.points.getOrNull(1)
    if (a == null || b == null || kotlin.math.abs(a.y - b.y) > 1e-4f || b.x <= a.x) return updated
    val h = textBoxHeight(text.ifBlank { "A" }, box.width, b.x - a.x, page, box.textStyle)
    val top = a.y.coerceIn(0f, 1f - h)
    return updated.copy(points = objectPoints(a.x, top, b.x, top + h))
}
