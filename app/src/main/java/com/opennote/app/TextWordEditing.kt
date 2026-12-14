package com.opennote.app

import kotlin.math.abs
import kotlin.math.hypot

/** Bounds in an object's local page units, or canvas pixels for editor input routing. */
data class TextBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun contains(point: InkPoint, padX: Float = 0f, padY: Float = padX): Boolean =
        point.x in left - padX..right + padX && point.y in top - padY..bottom + padY

    fun crosses(a: InkPoint, b: InkPoint, padding: Float): Boolean {
        val l = left - padding; val r = right + padding; val t = top - padding; val bt = bottom + padding
        var low = 0f; var high = 1f
        fun clip(p: Float, q: Float): Boolean {
            if (abs(p) < 1e-7f) return q >= 0f
            val fraction = q / p
            if (p < 0) low = maxOf(low, fraction) else high = minOf(high, fraction)
            return low <= high
        }
        val dx = b.x - a.x; val dy = b.y - a.y
        return clip(-dx, a.x - l) && clip(dx, r - a.x) && clip(-dy, a.y - t) && clip(dy, bt - a.y)
    }
}

data class WordSpan(val start: Int, val end: Int)
data class LaidOutWord(val span: WordSpan, val bounds: List<TextBounds>)
data class WordBoundary(val offset: Int, val x: Float, val top: Float, val bottom: Float)
data class TextWordLayout(val words: List<LaidOutWord>, val boundaries: List<WordBoundary>) {
    fun nearestBoundary(point: InkPoint): Int = boundaries.minWithOrNull(compareBy<WordBoundary> {
        when { point.y < it.top -> it.top - point.y; point.y > it.bottom -> point.y - it.bottom; else -> 0f }
    }.thenBy { abs(point.x - it.x) }.thenBy { it.offset })?.offset ?: 0
}

/** Whitespace-delimited words retain their punctuation and Unicode code points. */
fun textWordSpans(text: String): List<WordSpan> = Regex("\\S+").findAll(text).map { WordSpan(it.range.first, it.range.last + 1) }.toList()

fun tidyWordSpaces(text: String): String = text.lines().joinToString("\n") {
    it.trim().replace(Regex("[ \\t\u00a0]+"), " ")
}.trim()

/** Insert at a word edge, never into the middle of a word or UTF-16 surrogate pair. */
fun insertWordsAt(text: String, words: String, offset: Int): String {
    if (words.isBlank()) return text
    val boundaries = (listOf(0, text.length) + textWordSpans(text).flatMap { listOf(it.start, it.end) }).distinct()
    val at = boundaries.minBy { abs(it - offset.coerceIn(0, text.length)) }
    return tidyWordSpaces(listOf(text.take(at), words, text.drop(at)).filter { it.isNotBlank() }.joinToString(" "))
}

fun removeTextWords(text: String, spans: Set<WordSpan>): String {
    if (spans.isEmpty()) return text
    val result = StringBuilder(); var from = 0
    spans.sortedBy { it.start }.forEach { word ->
        if (word.start >= from && word.end <= text.length) { result.append(text, from, word.start); from = word.end }
    }
    result.append(text, from, text.length)
    return tidyWordSpaces(result.toString())
}

/** Affine frame shared by rotated, stretched, and upright text boxes. */
data class TextBoxFrame(val origin: InkPoint, val across: InkPoint, val down: InkPoint, val page: PageSize) {
    val width: Float = hypot(across.x, across.y)
    val height: Float = hypot(down.x, down.y)
    private val determinant = across.x * down.y - across.y * down.x
    fun local(point: InkPoint): InkPoint {
        val x = point.x * page.width - origin.x; val y = point.y * page.height - origin.y
        return InkPoint((x * down.y - y * down.x) / determinant * width,
            (across.x * y - across.y * x) / determinant * height)
    }
    fun normalized(point: InkPoint): InkPoint = InkPoint(
        (origin.x + across.x * point.x / width + down.x * point.y / height) / page.width,
        (origin.y + across.y * point.x / width + down.y * point.y / height) / page.height)
    fun contains(point: InkPoint): Boolean = TextBounds(0f, 0f, width, height).contains(point)
    companion object {
        fun of(ink: Ink, page: PageSize): TextBoxFrame? {
            if (ink.points.size < 4) return null
            val a = ink.points[0]; val b = ink.points[1]; val d = ink.points[3]
            val across = InkPoint((b.x - a.x) * page.width, (b.y - a.y) * page.height)
            val down = InkPoint((d.x - a.x) * page.width, (d.y - a.y) * page.height)
            if (abs(across.x * down.y - across.y * down.x) < 1e-5f) return null
            return TextBoxFrame(InkPoint(a.x * page.width, a.y * page.height), across, down, page)
        }
    }
}

/** Writing over the box uses its local center; writing elsewhere deliberately keeps append behavior. */
fun handwritingAnchor(box: Ink, strokes: List<Ink>, page: PageSize): InkPoint? {
    val frame = TextBoxFrame.of(box, page) ?: return null
    val bounds = selectionBounds(strokes, strokes.indices.toSet()) ?: return null
    val point = frame.local(InkPoint((bounds.minX + bounds.maxX) / 2, (bounds.minY + bounds.maxY) / 2))
    return point.takeIf(frame::contains)
}

/** Keep an editor-owned stream out of canvas drawing, palm rejection, and navigation. */
fun startsInTextEditor(at: InkPoint, bounds: TextBounds?, padX: Float = 0f, padY: Float = 0f): Boolean =
    bounds?.contains(at, padX, padY) == true

/** [split]: strokes only partly crossed out, each replaced by the pieces left outside the scribble. */
data class ScribbleChanges(val remove: Set<Int>, val replace: Map<Int, Ink>, val split: Map<Int, List<Ink>> = emptyMap()) {
    val isEmpty: Boolean get() = remove.isEmpty() && replace.isEmpty() && split.isEmpty()
    fun applyTo(page: NoteDocument): NoteDocument = if (split.isEmpty()) page.exchange(remove, replace)
        else page.replaceFragments(remove.associateWith { emptyList<Ink>() } + replace.mapValues { listOf(it.value) } + split)
    /** Where each stroke that stays whole ends up after [applyTo]; null for removed or split ones. */
    fun newIndex(old: Int): Int? {
        if (old in remove || old in split) return null
        var shift = 0
        remove.forEach { if (it < old) shift-- }
        split.forEach { (i, pieces) -> if (i < old) shift += pieces.size - 1 }
        return old + shift
    }
}

/** All crossed words and ordinary ink form one exchange, preserving styles and layer order. */
fun scribbleChanges(page: NoteDocument, scribble: List<InkPoint>, reach: Float,
    layout: (Ink) -> TextWordLayout): ScribbleChanges {
    if (isDrawingFill(page, scribble)) return ScribbleChanges(emptySet(), emptyMap())
    val hidden = hiddenByFoldedStickies(page.strokes)
    val (erased, pieces) = scribbleErasure(page.strokes, scribble, page.pageSize, reach)
    val remove = (erased - hidden).toMutableSet()
    val split = pieces.filterKeys { it !in hidden }
    val replace = mutableMapOf<Int, Ink>()
    page.strokes.forEachIndexed { index, box ->
        if (index in hidden || box.tool != InkTool.TEXT || box.locked || box.isBackground) return@forEachIndexed
        val frame = TextBoxFrame.of(box, page.pageSize) ?: return@forEachIndexed
        val points = scribble.map(frame::local)
        val crossed = layout(box).words.filter { word -> word.bounds.any { bounds ->
            points.zipWithNext().any { (a, b) -> bounds.crosses(a, b, reach.coerceAtLeast(0f)) }
        } }.map { it.span }.toSet()
        if (crossed.isEmpty()) return@forEachIndexed
        val text = removeTextWords(box.text, crossed)
        if (text.isBlank()) remove += index else replace[index] = box.copy(text = text)
    }
    return ScribbleChanges(remove, replace, split)
}
