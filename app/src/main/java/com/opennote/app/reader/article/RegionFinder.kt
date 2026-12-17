package com.opennote.app.reader.article

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A rectangle; in points from the page's top-left corner, or in 0..1 page fractions. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2
    val area get() = max(0f, width) * max(0f, height)

    fun union(o: Box) = Box(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))
    fun inflate(d: Float) = Box(left - d, top - d, right + d, bottom + d)
    fun intersects(o: Box) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
    fun xOverlap(o: Box) = max(0f, min(right, o.right) - max(left, o.left))
    fun scaled(sx: Float, sy: Float) = Box(left * sx, top * sy, right * sx, bottom * sy)
    fun clamped01() = Box(left.coerceIn(0f, 1f), top.coerceIn(0f, 1f), right.coerceIn(0f, 1f), bottom.coerceIn(0f, 1f))
}

/** One character as the PDF draws it. [baseline] and [x] are in points from the top-left corner. */
data class Glyph(val text: String, val x: Float, val baseline: Float, val width: Float, val size: Float, val font: String) {
    val box get() = Box(x, baseline - size * 0.75f, x + max(width, 0.1f), baseline + size * 0.22f)
}

enum class RegionKind { EQUATION, FIGURE, TABLE, SELECTION }

/** A found equation, figure or table; [box] is in page fractions (0..1). [number] is e.g. "3", "2", "IV". */
data class PageRegion(val kind: RegionKind, val box: Box, val number: String?)

/**
 * What was found on one page, plus its text in reading order: [text] keeps everything (context
 * for Claude); [speech] is for reading aloud, with equations replaced by "Equation 3." and the
 * text inside figures and table bodies left out.
 */
/**
 * A run of [PageAnalysis.speech], speech[start, end), on one line of the page: its top and bottom,
 * and the left and right edge of each character, all as fractions of the page size.
 */
class TextSpan(val start: Int, val end: Int, val top: Float, val bottom: Float, val left: FloatArray, val right: FloatArray)

class PageAnalysis(
    val regions: List<PageRegion>,
    val text: String,
    val speech: String = text,
    val spans: List<TextSpan> = emptyList(),
) {
    /** Rectangles (fractions of the page) covering speech[start, end), one per line: for highlighting. */
    fun boxesFor(start: Int, end: Int): List<Box> = spans.mapNotNull { span ->
        val a = max(start, span.start)
        val b = min(end, span.end)
        if (b <= a) null else Box(span.left[a - span.start], span.top, span.right[b - 1 - span.start], span.bottom)
    }
}

/**
 * Finds display equations, figures and tables from the PDF's own drawing instructions. This works
 * well for papers typeset with LaTeX (or Word's equation editor): equations are written in special
 * math fonts and often carry a number like "(3)"; figures have captions ("FIG. 2", "Figure 2") and
 * are drawn as pictures or vector paths.
 */
object RegionFinder {

    private val MATH_FONT_HINTS = listOf(
        "cmmi", "cmsy", "cmex", "cmbsy", "cmmib", "msam", "msbm", "eufm", "eusm", "rsfs", "wasy", "stmary",
        "lmmath", "lmmi", "lmsy", "latinmodernmath", "ntxmi", "ntxsy", "ntxexx", "txmi", "txsy", "txex",
        "pxmi", "pxsy", "mtmi", "mtsy", "mtex", "mt2mi", "mt2sy", "mathtime", "cambriamath", "cambria-math",
        "stixmath", "stixgeneral-italic", "stixnonunicode", "stixsize", "stixintegrals", "xitsmath", "asanamath",
        "euler", "mathematicalpi", "universalgreek", "symbolmt", "symbol", "mathpi", "math",
    )

    private val EQ_NUMBER = Regex("""^\((?:[A-Z]?\d{1,3}(?:\.\d{1,3})*[a-z]?|[A-Z]\d*)\)$""")
    private val FIG_CAPTION = Regex("""^(?:FIG\.?|Fig\.?|FIGURE|Figure)\s*([A-Z]?\d+[a-z]?|[IVXL]+)(?![(\w])""")
    private val TABLE_CAPTION = Regex("""^(?:TABLE|Table)\s+([IVXL]+|[A-Z]?\d+)\b""")

    fun isMathFont(font: String): Boolean {
        val name = font.substringAfter('+').lowercase().replace(" ", "")
        return MATH_FONT_HINTS.any { name.contains(it) }
    }

    private class Segment(val glyphs: List<Glyph>) {
        val box: Box = glyphs.map { it.box }.reduce(Box::union)
        private val laid = layText(glyphs)
        val text: String = laid.text
        /** Left and right edge of each character of [text] (spaces span the gap). */
        val charLeft: FloatArray = laid.left
        val charRight: FloatArray = laid.right
        val size: Float = glyphs.map { it.size }.sorted()[glyphs.size / 2]
        private val visible = glyphs.filter { it.text.isNotBlank() }
        val mathRatio: Float = if (visible.isEmpty()) 0f else visible.count { isMathFont(it.font) }.toFloat() / visible.size
        val mathCount: Int = visible.count { isMathFont(it.font) }
        val isEquationNumber: Boolean = EQ_NUMBER.matches(text.trim()) && !Regex("""\(\d{4}\)""").matches(text.trim())
        var equation = false
    }

    private class Row(val segments: MutableList<Segment>) {
        val box get() = segments.map { it.box }.reduce(Box::union)
    }

    private class Laid(val text: String, val left: FloatArray, val right: FloatArray)

    private fun layText(glyphs: List<Glyph>): Laid {
        // Words, with the gap before each one.
        val words = ArrayList<MutableList<Glyph>>()
        val gaps = ArrayList<Float>()
        var last: Glyph? = null
        var spaceGlyph = false
        for (g in glyphs) {
            if (g.text.isBlank()) {
                if (last != null) spaceGlyph = true
                continue
            }
            val previous = last
            val gap = if (previous == null) 0f else g.x - (previous.x + previous.width)
            if (previous == null || spaceGlyph || gap > previous.size * 0.18f) {
                words += ArrayList<Glyph>()
                gaps += gap
            }
            words.last() += g
            last = g
            spaceGlyph = false
        }
        val sb = StringBuilder()
        val lefts = ArrayList<Float>()
        val rights = ArrayList<Float>()
        fun space(nextLeft: Float) {
            val from = rights.lastOrNull() ?: nextLeft
            sb.append(' ')
            lefts += from
            rights += max(from, nextLeft)
        }
        fun word(w: List<Glyph>) {
            if (sb.isNotEmpty()) space(w.first().x)
            for (g in w) for (c in g.text) {
                sb.append(c)
                lefts += g.x
                rights += g.x + g.width
            }
        }
        // Letter-spaced headings ("A R T I C L E   I N F O") are joined back into words; a gap clearly
        // wider than the letter spacing separates the words.
        fun spacedCapital(i: Int) = words[i].size == 1 && words[i][0].text.length == 1 && words[i][0].text[0].isUpperCase()
        var i = 0
        while (i < words.size) {
            var j = i
            while (j < words.size && spacedCapital(j)) j++
            if (j - i >= 4) {
                val letterGap = (i + 1 until j).minOf { gaps[it] }
                var current = ArrayList<Glyph>()
                for (k in i until j) {
                    if (k > i && gaps[k] > letterGap * 1.6f + 0.3f) {
                        word(current)
                        current = ArrayList()
                    }
                    current += words[k]
                }
                word(current)
                i = j
            } else {
                word(words[i])
                i++
            }
        }
        return Laid(sb.toString(), lefts.toFloatArray(), rights.toFloatArray())
    }

    fun analyze(glyphs: List<Glyph>, graphics: List<Box>, pageWidth: Float, pageHeight: Float): PageAnalysis {
        if (pageWidth <= 0f || pageHeight <= 0f) return PageAnalysis(emptyList(), "", "")
        val rows = buildRows(glyphs.filter { it.size > 0.5f && it.text.isNotEmpty() }, pageWidth)
        // The size of the body text: most characters on the page.
        val bodySize = glyphs.filter { it.text.isNotBlank() }.map { it.size }.sorted().let { it.getOrElse(it.size / 2) { 0f } }
        val segments = rows.flatMap { it.segments }
        val regions = ArrayList<PageRegion>()

        // Equations
        for (row in rows) {
            for ((i, segment) in row.segments.withIndex()) {
                if (segment.isEquationNumber) continue
                val numbered = row.segments.getOrNull(i + 1)?.isEquationNumber == true
                segment.equation = (segment.mathCount >= 3 && segment.mathRatio >= 0.4f) ||
                    (numbered && (segment.mathRatio >= 0.12f || looksLikeFormula(segment.text)))
            }
        }
        val equations = mergeEquations(rows, pageWidth)
        val skipped = ArrayList<Box>() // drawings and table bodies: not read aloud
        for ((box, number) in equations) regions += PageRegion(RegionKind.EQUATION, box.inflate(3f).scaled(1 / pageWidth, 1 / pageHeight).clamped01(), number)

        // Figures and tables
        val clusters = clusterGraphics(graphics, pageWidth, pageHeight)
        val usedClusters = HashSet<Int>()
        for ((rowIndex, row) in rows.withIndex()) {
            val first = row.segments.first()
            for (segment in row.segments) {
                // A caption starts a column or stands apart; "Table 1" inside a sentence does not.
                if (segment !== first && segment.box.left - row.segments[row.segments.indexOf(segment) - 1].box.right < segment.size * 1.2f) continue
                // A line of a paragraph that happens to begin with "Fig. 3." is not a caption either.
                if (textJustAbove(segment, rows, rowIndex)) continue
                FIG_CAPTION.find(segment.text.trim())?.let { match ->
                    figureFor(segment, rows, rowIndex, clusters, usedClusters, pageHeight, skipped)?.let { box ->
                        regions += PageRegion(RegionKind.FIGURE, box.inflate(4f).scaled(1 / pageWidth, 1 / pageHeight).clamped01(), match.groupValues[1])
                        // The caption is not read aloud either, unless the line may be a paragraph that
                        // only starts with "Figure 2 shows ...".
                        if (surelyCaption(segment, match, bodySize)) skipped += paragraphBelow(segment, rows, rowIndex)
                    }
                }
                TABLE_CAPTION.find(segment.text.trim())?.let { match ->
                    tableFor(segment, rows, rowIndex, graphics, pageHeight, skipped)?.let { box ->
                        regions += PageRegion(RegionKind.TABLE, box.inflate(4f).scaled(1 / pageWidth, 1 / pageHeight).clamped01(), match.groupValues[1])
                        // A table was found below it, so the line is its caption: not read aloud.
                        skipped += Box(box.left, segment.box.top, box.right, segment.box.bottom).union(paragraphBelow(segment, rows, rowIndex))
                    }
                }
            }
        }
        // Large drawings without a caption on this page (e.g. the caption is on the next page).
        clusters.forEachIndexed { index, cluster ->
            if (index in usedClusters) return@forEachIndexed
            if (cluster.area < pageWidth * pageHeight * 0.06f) return@forEachIndexed
            val normalized = cluster.scaled(1 / pageWidth, 1 / pageHeight)
            if (regions.none { it.box.intersects(normalized) }) {
                regions += PageRegion(RegionKind.FIGURE, cluster.inflate(4f).scaled(1 / pageWidth, 1 / pageHeight).clamped01(), null)
                skipped += cluster
            }
        }
        val ordered = orderSegments(segments, pageWidth)
        val text = joinText(ordered.map { it to it.text.trim() })
        val spokenEquations = HashSet<Int>()
        val speechParts = ordered.mapNotNull { segment ->
            val cx = segment.box.centerX
            val cy = (segment.box.top + segment.box.bottom) / 2
            val equation = equations.indexOfFirst { (box, _) -> cx in box.left..box.right && cy in box.top..box.bottom }
            when {
                equation >= 0 -> if (spokenEquations.add(equation)) {
                    segment to (equations[equation].second?.let { "(Equation $it.)" } ?: "(equation)")
                } else null
                skipped.any { cx in it.left..it.right && cy in it.top..it.bottom } -> null
                // Page numbers and running heads at the very top or bottom of the page.
                (cy < pageHeight * 0.06f || cy > pageHeight * 0.94f) && segment.text.length < 100 -> null
                // A running head a little lower, still above the text: short and no larger than the body
                // text (a title there is set larger and is read). Below 7.5 % of the page the first lines
                // of the text begin, such as a "References" heading.
                cy < pageHeight * 0.075f && segment.size <= bodySize * 1.15f && segment.text.length < 100 -> null
                (cy < pageHeight * 0.12f || cy > pageHeight * 0.85f) && segment.text.trim().matches(Regex("""\d{1,4}""")) -> null
                else -> segment to segment.text.replace(Regex("""\(cid:\d+\)"""), "").trim()
            }
        }
        val ranges = ArrayList<IntRange>()
        val speech = joinText(speechParts, ranges)
        val spans = speechParts.indices.mapNotNull { k ->
            val (segment, part) = speechParts[k]
            val range = ranges[k]
            if (range.isEmpty()) return@mapNotNull null
            val n = range.last - range.first + 1
            val left = FloatArray(n)
            val right = FloatArray(n)
            val equation = equations.firstOrNull { (box, _) -> segment.box.centerX in box.left..box.right && (segment.box.top + segment.box.bottom) / 2 in box.top..box.bottom }?.first
            var line = segment.box
            val lead = segment.text.indexOf(part).takeIf { equation == null && it >= 0 && it + n <= segment.text.length }
            when {
                // "(Equation 3.)" lights up the whole equation.
                equation != null -> {
                    line = equation
                    left.fill(equation.left)
                    right.fill(equation.right)
                }
                lead != null -> for (c in 0 until n) {
                    left[c] = segment.charLeft[lead + c]
                    right[c] = segment.charRight[lead + c]
                }
                else -> for (c in 0 until n) {
                    left[c] = segment.box.left + segment.box.width * c / n
                    right[c] = segment.box.left + segment.box.width * (c + 1) / n
                }
            }
            for (c in 0 until n) {
                left[c] /= pageWidth
                right[c] /= pageWidth
            }
            TextSpan(range.first, range.last + 1, line.top / pageHeight, line.bottom / pageHeight, left, right)
        }
        return PageAnalysis(regions.sortedBy { it.box.top }, text, speech, spans)
    }

    private fun looksLikeFormula(text: String): Boolean =
        text.count { it in "=+−-×·/^_∑∫∂√<>≤≥≈∝" } >= 1 && text.count { it.isLetter() } < text.length * 0.8f && text.split(' ').count { it.length > 6 } <= 1

    /** Groups glyphs into rows (by height) and splits each row into segments at wide gaps. */
    private fun buildRows(glyphs: List<Glyph>, pageWidth: Float): List<Row> {
        val lines = ArrayList<MutableList<Glyph>>()
        val bands = ArrayList<FloatArray>() // top, bottom, size
        fun add(g: Glyph, target: Int) {
            val b = g.box
            if (target < 0) {
                lines += mutableListOf(g)
                bands += floatArrayOf(b.top, b.bottom, g.size)
                return
            }
            lines[target] += g
            val band = bands[target]
            // Keep the band of the main text size so that sub/superscripts do not stretch it.
            if (g.size >= band[2] * 0.9f) {
                band[0] = min(band[0], b.top)
                band[1] = max(band[1], b.bottom)
            }
        }
        fun overlap(band: FloatArray, b: Box) = min(band[1], b.bottom) - max(band[0], b.top)
        /**
         * The band that overlaps the glyph by at least 45 % of the smaller height, overlapping most.
         * Glyphs of very different sizes never share a line: a chapter number or drop cap two lines
         * tall would otherwise join both lines next to it and interleave their letters.
         */
        fun sameLine(g: Glyph): Int {
            val b = g.box
            var best = -1
            var bestOverlap = 0f
            for (i in lines.indices) {
                if (max(g.size, bands[i][2]) > min(g.size, bands[i][2]) * 1.6f) continue
                val o = overlap(bands[i], b)
                if (o > min(bands[i][1] - bands[i][0], b.height) * 0.45f && o > bestOverlap) {
                    bestOverlap = o
                    best = i
                }
            }
            return best
        }
        // Normal text first; superscripts and subscripts afterwards, so that they join the line they
        // touch (Hg²⁺, E_b) rather than a line of the other column at the same height.
        val median = glyphs.map { it.size }.sorted().getOrElse(glyphs.size / 2) { 0f }
        val (normal, small) = glyphs.partition { it.size >= median * 0.8f }
        for (g in normal.sortedWith(compareBy({ it.baseline }, { it.x }))) add(g, sameLine(g))
        for (g in small.sortedWith(compareBy({ it.baseline }, { it.x }))) {
            val b = g.box
            var target = -1
            var bestOverlap = 0f
            for (i in lines.indices) {
                val band = bands[i]
                val o = overlap(band, b)
                if (o <= bestOverlap || band[2] < g.size * 1.1f) continue
                val near = lines[i].any { h ->
                    max(h.x - (g.x + g.width), g.x - (h.x + h.width)) < band[2] * 1.5f
                }
                if (near) {
                    bestOverlap = o
                    target = i
                }
            }
            add(g, if (target >= 0) target else sameLine(g))
        }
        // Two-column pages: the gutter can be as narrow as a wide word space, so look for a gap at
        // the page's middle that repeats on many rows.
        val mid = pageWidth / 2
        /** The middle of the widest gap near the page's middle, or null. */
        fun centerGap(byX: List<Glyph>, rowSize: Float): Float? {
            var rightEdge = Float.NEGATIVE_INFINITY
            var widest = rowSize * 0.6f
            var center: Float? = null
            for (g in byX) {
                val gap = g.x - rightEdge
                if (rightEdge > Float.NEGATIVE_INFINITY && gap > widest &&
                    rightEdge < mid + pageWidth * 0.04f && g.x > mid - pageWidth * 0.04f) {
                    widest = gap
                    center = (rightEdge + g.x) / 2
                }
                rightEdge = max(rightEdge, g.x + g.width)
            }
            return center
        }
        val straddling = lines.map { it.sortedBy { g -> g.x } }.filter { line ->
            line.first().x < mid - pageWidth * 0.1f && line.last().x > mid + pageWidth * 0.1f
        }
        val gaps = straddling.mapNotNull { line -> centerGap(line, line.map { it.size }.sorted()[line.size / 2]) }.sorted()
        val twoColumns = straddling.size >= 4 && gaps.size >= straddling.size * 0.5f
        // Rows are split only at a gap that contains the gutter, not at a wide space next to it.
        val gutterAt = if (twoColumns) gaps[gaps.size / 2] else mid
        return lines.map { line ->
            val byX = line.sortedBy { it.x }
            val rowSize = byX.map { it.size }.sorted()[byX.size / 2]
            val segments = ArrayList<Segment>()
            var current = ArrayList<Glyph>()
            var rightEdge = Float.NEGATIVE_INFINITY
            for (g in byX) {
                val gap = g.x - rightEdge
                val gutter = twoColumns && gap > rowSize * 0.6f && rightEdge <= gutterAt + 1f && g.x >= gutterAt - 1f
                if (current.isNotEmpty() && (gap > max(10f, rowSize * 1.2f) || gutter)) {
                    segments += Segment(current)
                    current = ArrayList()
                }
                current += g
                rightEdge = max(rightEdge, g.x + g.width)
            }
            if (current.isNotEmpty()) segments += Segment(current)
            Row(segments)
        }.sortedBy { it.box.top }
    }

    /** Joins equation pieces (fraction parts, multi-line equations, \quad gaps) and attaches "(n)". */
    private fun mergeEquations(rows: List<Row>, pageWidth: Float): List<Pair<Box, String?>> {
        val pieces = rows.flatMap { row -> row.segments.filter { it.equation } }
        if (pieces.isEmpty()) return emptyList()
        val lineHeight = pieces.map { it.size }.sorted()[pieces.size / 2] * 1.3f
        val boxes = pieces.map { it.box }.toMutableList()
        // Two stacked equations that each have their own number, like (2) and (3), stay apart.
        val numberCenters = rows.flatMap { row -> row.segments.filter { it.isEquationNumber } }
            .map { (it.box.top + it.box.bottom) / 2 }
        fun numbered(box: Box) = numberCenters.count { it in (box.top - 3f)..(box.bottom + 3f) }
        var changed = true
        while (changed) {
            changed = false
            loop@ for (a in boxes.indices) {
                for (b in a + 1 until boxes.size) {
                    val x = boxes[a]
                    val y = boxes[b]
                    val verticalOverlap = min(x.bottom, y.bottom) - max(x.top, y.top)
                    val horizontalGap = max(x.left, y.left) - min(x.right, y.right)
                    val sameRow = verticalOverlap > 0f && horizontalGap < pageWidth * 0.2f
                    val stacked = x.xOverlap(y) > 0f && -verticalOverlap < lineHeight &&
                        !(numbered(x) >= 1 && numbered(y) >= 1)
                    if (sameRow || stacked) {
                        boxes[a] = x.union(y)
                        boxes.removeAt(b)
                        changed = true
                        break@loop
                    }
                }
            }
        }
        // Small math pieces that are not equations by themselves ("H =", a big Σ, limits under it).
        val attachable = rows.flatMap { row ->
            row.segments.filter { seg ->
                !seg.equation && !seg.isEquationNumber && seg.box.width < pageWidth * 0.3f &&
                    ((seg.mathCount >= 1 && seg.mathRatio >= 0.3f) || seg.text.trim().length <= 3)
            }
        }.map { it.box }.toMutableList()
        var attached = true
        while (attached) {
            attached = false
            val iterator = attachable.iterator()
            while (iterator.hasNext()) {
                val piece = iterator.next()
                val index = boxes.indexOfFirst { box ->
                    val verticalOverlap = min(box.bottom, piece.bottom) - max(box.top, piece.top)
                    val horizontalGap = max(box.left, piece.left) - min(box.right, piece.right)
                    (verticalOverlap > 0f && horizontalGap < pageWidth * 0.12f) ||
                        (box.xOverlap(piece) > 0f && -verticalOverlap < lineHeight * 0.8f)
                }
                if (index >= 0) {
                    boxes[index] = boxes[index].union(piece)
                    iterator.remove()
                    attached = true
                }
            }
        }
        val numbers = arrayOfNulls<String>(boxes.size)
        for (number in rows.flatMap { row -> row.segments.filter { it.isEquationNumber } }) {
            val center = (number.box.top + number.box.bottom) / 2
            val index = boxes.indices.filter { i ->
                val box = boxes[i]
                center in (box.top - 3f)..(box.bottom + 3f) && number.box.left >= box.right - 2f &&
                    number.box.left - box.right < pageWidth * 0.5f
            }.minByOrNull { number.box.left - boxes[it].right } ?: continue
            boxes[index] = boxes[index].union(number.box)
            numbers[index] = number.text.trim().removePrefix("(").removeSuffix(")")
        }
        return boxes.indices.map { boxes[it] to numbers[it] }
    }

    /** Joins overlapping or touching drawing boxes into figure-sized clusters. */
    private fun clusterGraphics(graphics: List<Box>, pageWidth: Float, pageHeight: Float): List<Box> {
        var boxes = graphics.filter {
            it.width >= 0f && it.height >= 0f && (it.width > 3f || it.height > 3f) &&
                !(it.width > pageWidth * 0.85f && it.height > pageHeight * 0.85f)
        }.sortedByDescending { it.area }.take(4000).map { it.inflate(4f) }.toMutableList()
        var changed = true
        while (changed) {
            changed = false
            val merged = ArrayList<Box>()
            for (b in boxes) {
                val index = merged.indexOfFirst { it.intersects(b) }
                if (index >= 0) {
                    merged[index] = merged[index].union(b)
                    changed = true
                } else merged += b
            }
            boxes = merged
        }
        return boxes.map { it.inflate(-4f) }.filter { it.width >= 50f && it.height >= 35f }
    }

    private fun figureFor(
        caption: Segment, rows: List<Row>, rowIndex: Int, clusters: List<Box>, used: MutableSet<Int>, pageHeight: Float,
        skipped: MutableList<Box>,
    ): Box? {
        val captionBlock = paragraphBelow(caption, rows, rowIndex)
        // The nearest drawing above the caption in the same column.
        var best = -1
        var bestDistance = Float.MAX_VALUE
        clusters.forEachIndexed { index, cluster ->
            if (cluster.bottom > caption.box.top + 12f) return@forEachIndexed
            if (cluster.xOverlap(captionBlock) < min(cluster.width, captionBlock.width) * 0.3f) return@forEachIndexed
            val distance = caption.box.top - cluster.bottom
            if (distance < bestDistance && distance < pageHeight * 0.25f) {
                bestDistance = distance
                best = index
            }
        }
        if (best >= 0) {
            used += best
            skipped += clusters[best]
            return clusters[best].union(captionBlock)
        }
        // No drawing found: use the empty space between the text above and the caption.
        val above = rows.subList(0, rowIndex).lastOrNull { row ->
            row.segments.any { it.box.xOverlap(captionBlock) > 0f && it.box.bottom < caption.box.top }
        }
        val top = above?.segments?.filter { it.box.xOverlap(captionBlock) > 0f }?.maxOfOrNull { it.box.bottom } ?: 0f
        if (caption.box.top - top <= 60f) return captionBlock
        skipped += Box(captionBlock.left, top, captionBlock.right, caption.box.top - 1f)
        return Box(captionBlock.left, top, captionBlock.right, captionBlock.bottom)
    }

    /**
     * Whether a line starting with "Figure N" is a caption and not a paragraph about the figure:
     * "FIGURE"/"FIG." in capitals, a number followed by ".", ":", "|" or a dash, or type smaller
     * than the body text.
     */
    private fun surelyCaption(segment: Segment, match: MatchResult, bodySize: Float): Boolean {
        val text = segment.text.trim()
        if (text.startsWith("FIG")) return true
        val after = text.substring(match.range.last + 1).trimStart()
        if (after.isEmpty() || after[0] in ".:|\u2013\u2014") return true
        return bodySize > 0f && segment.size < bodySize * 0.95f
    }

    private fun textJustAbove(segment: Segment, rows: List<Row>, rowIndex: Int): Boolean {
        for (k in rowIndex - 1 downTo max(0, rowIndex - 3)) {
            for (other in rows[k].segments) {
                if (other.box.xOverlap(segment.box) <= 0f || other.box.bottom > segment.box.top) continue
                if (segment.box.top - other.box.bottom < segment.size * 0.6f && other.size >= segment.size * 0.8f) return true
            }
        }
        return false
    }

    /** The caption line plus the lines that follow it closely in the same column, up to a rule line (a table's top rule). */
    private fun paragraphBelow(first: Segment, rows: List<Row>, rowIndex: Int, rules: List<Box> = emptyList()): Box {
        var box = first.box
        var lastBottom = first.box.bottom
        for (k in rowIndex + 1 until min(rows.size, rowIndex + 14)) {
            val next = rows[k].segments.firstOrNull {
                it.box.xOverlap(first.box) > min(it.box.width, first.box.width) * 0.5f && abs(it.box.left - first.box.left) < 24f
            } ?: break
            if (next.box.top - lastBottom > first.size * 0.9f) break
            // Body text in a different size right below is not part of the caption.
            if (abs(next.size - first.size) > first.size * 0.15f) break
            val top = lastBottom
            if (rules.any { it.top >= top - 1f && it.bottom <= next.box.top + 1f && it.xOverlap(next.box) > 0f }) break
            box = box.union(next.box)
            lastBottom = next.box.bottom
        }
        return box
    }

    private fun tableFor(
        caption: Segment, rows: List<Row>, rowIndex: Int, graphics: List<Box>, pageHeight: Float, skipped: MutableList<Box>,
    ): Box? {
        val rules = graphics.filter { it.height < 2f && it.width > caption.size * 4f }
        val captionBlock = paragraphBelow(caption, rows, rowIndex, rules)
        var box = captionBlock
        var lastBottom = captionBlock.bottom
        for (k in rowIndex + 1 until rows.size) {
            val inColumn = rows[k].segments.filter { it.box.xOverlap(captionBlock) > 0f && it.box.top >= captionBlock.bottom - 1f }
            if (inColumn.isEmpty()) continue
            val rowBox = inColumn.map { it.box }.reduce(Box::union)
            val gap = rowBox.top - lastBottom
            val tableLike = inColumn.size >= 2 || inColumn.all { it.box.width < captionBlock.width * 0.6f }
            if (!tableLike || gap > caption.size * 3f || rowBox.bottom - captionBlock.top > pageHeight * 0.6f) break
            box = box.union(rowBox)
            lastBottom = rowBox.bottom
        }
        // Horizontal rules of the table (\hline, booktabs).
        graphics.filter { it.height < 2f && it.width > captionBlock.width * 0.5f && it.xOverlap(captionBlock) > 0f &&
            it.top >= captionBlock.top && it.top <= lastBottom + 8f }.forEach { box = box.union(it) }
        if (box == captionBlock) return null
        skipped += Box(box.left, captionBlock.bottom + 0.5f, box.right, box.bottom)
        return box
    }

    /**
     * Segments in reading order, by recursive XY-cut: a vertical gap that runs through all lines (a
     * column gutter, or the gap between "Article info" and the abstract) puts the left part before
     * the right part; otherwise the widest horizontal gap puts the upper part before the lower part.
     */
    private fun orderSegments(segments: List<Segment>, pageWidth: Float): List<Segment> {
        val out = ArrayList<Segment>(segments.size)
        xyCut(segments, out)
        return out
    }

    private fun xyCut(segments: List<Segment>, out: MutableList<Segment>) {
        if (segments.size <= 1) {
            out += segments
            return
        }
        val size = segments.map { it.size }.sorted()[segments.size / 2]
        val byLeft = segments.sortedBy { it.box.left }
        var reach = byLeft[0].box.right
        var cut = -1
        var widest = size * 0.5f
        for (i in 1 until byLeft.size) {
            val gap = byLeft[i].box.left - reach
            if (gap > widest) {
                widest = gap
                cut = i
            }
            reach = max(reach, byLeft[i].box.right)
        }
        if (cut > 0) {
            xyCut(byLeft.subList(0, cut), out)
            xyCut(byLeft.subList(cut, byLeft.size), out)
            return
        }
        val byTop = segments.sortedBy { it.box.top }
        var bottom = byTop[0].box.bottom
        widest = 0f
        for (i in 1 until byTop.size) {
            val gap = byTop[i].box.top - bottom
            if (gap > widest) {
                widest = gap
                cut = i
            }
            bottom = max(bottom, byTop[i].box.bottom)
        }
        if (cut > 0) {
            xyCut(byTop.subList(0, cut), out)
            xyCut(byTop.subList(cut, byTop.size), out)
            return
        }
        out += segments.sortedWith(compareBy({ it.box.top }, { it.box.left }))
    }

    /** Joins segment texts: a new paragraph after a vertical gap, words split by a line-end hyphen are rejoined. */
    /** Joins the parts into running text; [ranges], if given, receives where each part ended up. */
    private fun joinText(parts: List<Pair<Segment, String>>, ranges: MutableList<IntRange>? = null): String {
        val sb = StringBuilder()
        var lastBottom = -1f
        for ((s, text) in parts) {
            if (text.isEmpty()) {
                ranges?.add(IntRange.EMPTY)
                continue
            }
            // Going up to the top of the next column continues the sentence unless the last one ended.
            val nextColumn = s.box.top < lastBottom - 50
            val newParagraph = if (nextColumn) sb.isNotEmpty() && sb.last() in ".:!?" else s.box.top - lastBottom > s.size * 0.8f
            val hyphenated = sb.length > 1 && sb.last() == '-' && sb[sb.length - 2].isLetter() && text.first().isLowerCase()
            when {
                sb.isEmpty() -> {}
                hyphenated && !newParagraph -> {
                    sb.setLength(sb.length - 1)
                    // The hyphen left the previous part.
                    if (ranges != null) {
                        val last = ranges.indexOfLast { !it.isEmpty() }
                        if (last >= 0) ranges[last] = ranges[last].first until ranges[last].last
                    }
                }
                newParagraph -> sb.append('\n')
                else -> sb.append(' ')
            }
            ranges?.add(sb.length until sb.length + text.length)
            sb.append(text)
            lastBottom = s.box.bottom
        }
        return sb.toString()
    }
}
