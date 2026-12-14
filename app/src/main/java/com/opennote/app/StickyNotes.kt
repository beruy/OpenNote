package com.opennote.app

import java.util.UUID
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min

/** Paper colours for sticky notes (ARGB): yellow first, as on a real pad. */
val STICKY_COLORS = listOf(
    0xFFFFE38A.toInt(), 0xFFFFC98F.toInt(), 0xFFFFC2D1.toInt(),
    0xFFCDEFB4.toInt(), 0xFFC2E3FF.toInt(), 0xFFDCCDFF.toInt(),
)
/** A new sticky note is about 76 mm (3 inches) square, like a paper one. */
const val STICKY_SIZE_MM = 76f
/** Edge-dragged sticky notes and tables stay at least this big (normalized page units). */
const val MIN_CONTAINER_SIZE = 0.03f

/**
 * A sticky note (Notewise 3.6): a coloured square of paper to write on with the pen. Its four
 * points are its corners, so it moves, rotates and resizes like a picture; [Ink.fillColor] is the
 * paper colour. Ink, pictures and text placed on it travel with it (see [withContents]).
 */
fun stickyNote(center: InkPoint, pageSize: PageSize, paper: Int = STICKY_COLORS.first()): Ink {
    val w = (STICKY_SIZE_MM / pageSize.widthMm).coerceIn(0.1f, 0.9f)
    val h = (STICKY_SIZE_MM / pageSize.heightMm).coerceIn(0.1f, 0.9f)
    val left = (center.x - w / 2).coerceIn(0f, 1f - w)
    val top = (center.y - h / 2).coerceIn(0f, 1f - h)
    return Ink(objectPoints(left, top, left + w, top + h), 0xFF000000.toInt(), 1f, InkTool.STICKY, fillColor = paper)
}

/** Sticky notes and tables carry what lies on them when they are moved, copied or deleted. */
val Ink.isContainer: Boolean get() = tool == InkTool.STICKY || tool == InkTool.TABLE

/**
 * Objects lying on the container at [index]: drawn after it (so they are on top of it) with the
 * centre of their bounds inside its area. Other containers on top bring their own contents.
 */
fun containedObjects(strokes: List<Ink>, index: Int): Set<Int> {
    val container = strokes.getOrNull(index)?.takeIf { it.isContainer && it.points.size >= 4 } ?: return emptySet()
    container.stickyFoldId?.let { id ->
        return strokes.indices.filter { it != index && strokes[it].stickyFoldOwner == id }.toSet()
    }
    val foldedIds = strokes.mapNotNull { it.stickyFoldId }.toSet()
    if (!container.isFoldedSticky && container.stickyFoldOwner in foldedIds) return emptySet()
    val area = container.stickyArea()
    return (index + 1 until strokes.size).filter { i ->
        val ink = strokes[i]
        if (ink.isBackground || ink.points.isEmpty() || ink.stickyFoldOwner in foldedIds) return@filter false
        val box = selectionBounds(strokes, setOf(i)) ?: return@filter false
        insidePolygon(InkPoint((box.minX + box.maxX) / 2, (box.minY + box.maxY) / 2), area)
    }.toSet()
}

/** Writing on sticky paper always stays ink, including when a text-entry session is active. */
fun stickyHandwriting(strokes: List<Ink>): Set<Int> {
    val hidden = hiddenByFoldedStickies(strokes)
    val protected = hidden.filterTo(mutableSetOf()) { strokes[it].tool == InkTool.PEN }
    strokes.indices.filter { it !in hidden && strokes[it].tool == InkTool.STICKY && !strokes[it].isFoldedSticky &&
        strokes[it].points.size >= 4 }.forEach { index ->
        val area = strokes[index].stickyArea()
        val paper = strokes[index].copy(points = area + area.first(), width = 0f, locked = false)
        (index + 1 until strokes.size).filter { it !in hidden && strokes[it].tool == InkTool.PEN }.forEach { candidate ->
            val ink = strokes[candidate]
            if (ink.points.any { insidePolygon(it, area) } || ink.points.zipWithNext().any { (a, b) ->
                    paper.hitByEraser(a, b, 1f, 1f, 0f)
                }) protected += candidate
        }
    }
    return protected
}

fun handwritingForTextConversion(strokes: List<Ink>, indices: Set<Int>): List<Int> {
    val protected = stickyHandwriting(strokes)
    return indices.filter { it !in protected && strokes.getOrNull(it)?.let { ink -> ink.tool == InkTool.PEN && !ink.locked } == true }.sorted()
}

/** [indices] plus everything lying on the sticky notes and tables among them. */
fun withContents(strokes: List<Ink>, indices: Set<Int>, includeGroups: Boolean = true): Set<Int> {
    val result = indices.filter { it in strokes.indices }.toMutableSet()
    var pending = result.toList()
    val expandedGroups = mutableSetOf<String>()
    while (pending.isNotEmpty()) {
        val next = pending.flatMap { index ->
            val contained = if (strokes[index].isContainer) containedObjects(strokes, index) else emptySet()
            val group = strokes[index].groupId.takeIf { includeGroups }?.takeIf(expandedGroups::add)
            contained + if (group == null) emptySet() else strokes.indices.filter { strokes[it].groupId == group }.toSet()
        }.filter { result.add(it) }
        pending = next
    }
    return result
}

/** Hidden writing takes the same geometric edit as its folded paper. */
internal fun withFoldedContents(strokes: List<Ink>, indices: Set<Int>): Set<Int> =
    indices + withContents(strokes, indices.filter { strokes.getOrNull(it)?.isFoldedSticky == true }.toSet())

/** A folded marker still needs room for the paper that will reopen beneath it. */
internal fun selectionFootprintBounds(strokes: List<Ink>, indices: Set<Int>): SelectionBounds? {
    val chosen = indices.mapNotNull(strokes::getOrNull)
    val footprint = chosen + chosen.filter { it.isFoldedSticky }.map { it.copy(points = it.stickyArea()) }
    return selectionBounds(footprint, footprint.indices.toSet())
}

/**
 * Bounds after dragging [edge] (0 top, 1 right, 2 bottom, 3 left) of [box] to [to] (normalized):
 * only that side moves. It stays on the page and never gets thinner than [MIN_CONTAINER_SIZE].
 */
fun edgeResizedBounds(box: SelectionBounds, edge: Int, to: InkPoint): SelectionBounds = when (edge) {
    0 -> box.copy(minY = to.y.coerceIn(0f, box.maxY - MIN_CONTAINER_SIZE))
    1 -> box.copy(maxX = to.x.coerceIn(box.minX + MIN_CONTAINER_SIZE, 1f))
    2 -> box.copy(maxY = to.y.coerceIn(box.minY + MIN_CONTAINER_SIZE, 1f))
    else -> box.copy(minX = to.x.coerceIn(0f, box.maxX - MIN_CONTAINER_SIZE))
}

/**
 * Edge resizing (Notewise sticky notes): the sticky notes and tables in [indices] are stretched
 * from the selection's bounds to [target]; the writing on them keeps its size and place.
 */
fun NoteDocument.resizeContainers(indices: Set<Int>, target: SelectionBounds): NoteDocument {
    val chosen = indices.filter { it in strokes.indices && !strokes[it].locked }.toSet()
    val box = selectionBounds(strokes, chosen) ?: return this
    if (listOf(target.minX, target.minY, target.maxX, target.maxY).any { !it.isFinite() || it < -1e-4f || it > 1.0001f }) return this
    val containers = chosen.filter { strokes[it].isContainer && !strokes[it].isFoldedSticky }
    if (containers.isEmpty()) return this
    return replace(containers.associateWith { i ->
        val ink = strokes[i]
        ink.mapped(box, target).let { mapped ->
            // A table keeps its text size; mapping would otherwise scale it with the frame.
            if (ink.tool == InkTool.TABLE) mapped.copy(width = ink.width) else mapped
        }
    })
}

/**
 * The page turned a quarter turn (Notewise page menu "Rotate left/right"): the paper becomes
 * landscape or portrait and everything on it turns with it. The page's own undo list refers to
 * the old positions, so it starts fresh; the notebook-wide Undo brings the old page back.
 */
fun NoteDocument.rotatedQuarter(clockwise: Boolean): NoteDocument {
    val turnedSize = PageSize(pageSize.height, pageSize.width)
    // Normalized coordinates: clockwise (x, y) -> (1 - y, x), counter-clockwise (x, y) -> (y, 1 - x).
    fun turn(p: InkPoint) = if (clockwise) InkPoint(1f - p.y, p.x, p.pressure) else InkPoint(p.y, 1f - p.x, p.pressure)
    val angle = (if (clockwise) PI / 2 else -PI / 2).toFloat()
    val turned = strokes.map { ink ->
        val spec = ink.shape?.let { old ->
            if (old.kind.editsPoints) old.copy(controls = old.controls.map(::turn))
            else runCatching {
                // The frame keeps its physical size; its centre turns and the shape's own angle grows.
                val a = old.controls[0]; val b = old.controls[1]
                val center = turn(InkPoint((a.x + b.x) / 2, (a.y + b.y) / 2))
                val halfW = (b.x - a.x) / 2 * pageSize.width / turnedSize.width
                val halfH = (b.y - a.y) / 2 * pageSize.height / turnedSize.height
                old.copy(controls = listOf(InkPoint(center.x - halfW, center.y - halfH), InkPoint(center.x + halfW, center.y + halfH)),
                    rotation = old.rotation + angle)
            }.getOrNull()
        }
        val points = ink.points.map { turn(it).let { p -> p.copy(x = p.x.coerceIn(0f, 1f), y = p.y.coerceIn(0f, 1f)) } }
        val mapped = if (spec != null) ink.copy(shape = spec,
            points = if (spec.kind.editsPoints) points else runCatching { spec.outline(ink.width, turnedSize) }.getOrDefault(points))
        // A shape whose frame cannot be turned keeps its look as plain lines.
        else ink.copy(points = points, shape = null)
        ink.withMappedStickyFrame(if (mapped.isBrushShape) mapped.withShapeOutline(requireNotNull(mapped.shape), turnedSize) else mapped, ::turn)
    }
    return copy(strokes = turned, undo = emptyList(), redo = emptyList(), pageSize = turnedSize)
}

/** Size of a sticky note's folded corner, from its drawn width and height. */
internal fun stickyFold(width: Float, height: Float) = max(4f, min(width, height) * 0.09f)

// ---- Folding a sticky note into a small circle ----
// A folded note keeps its paper size in its text ("sticky-folded:" and its four corners, as they
// were when it was folded); its own points become the small circle at the old top-left corner.
// What lies on it stays where it was, hidden, and moves along with the circle.

private const val FOLDED_PREFIX = "sticky-folded:"
/**
 * Newer folded notes keep the paper's own place ("sticky-folded2:" and its four corners), apart from
 * the circle: the circle can go anywhere on the page while the paper and its hidden writing follow
 * only as far as they stay on the page. Opening still puts the paper where the circle is.
 */
private const val FOLDED_FRAME_PREFIX = "sticky-folded2:"
private const val AUTHOR_PREFIX = "sticky-author:"
/**
 * An open note that was shifted to fit on the page when it opened remembers where its circle was
 * ("sticky-circle:" and the circle's offset from the paper's top-left corner, then ";" and the author),
 * so folding it again puts the circle back there.
 */
private const val CIRCLE_PREFIX = "sticky-circle:"

/** Kept in the sticky's existing text payload so older notebook files remain readable. */
val Ink.stickyAuthor: String get() {
    if (tool != InkTool.STICKY) return ""
    val encoded = when {
        text.startsWith(FOLDED_PREFIX) || text.startsWith(FOLDED_FRAME_PREFIX) || text.startsWith(CIRCLE_PREFIX) -> text.substringAfter(';', "")
        text.startsWith(AUTHOR_PREFIX) -> text.removePrefix(AUTHOR_PREFIX)
        else -> ""
    }
    return runCatching { String(java.util.Base64.getDecoder().decode(encoded), Charsets.UTF_8).take(60) }.getOrDefault("")
}

fun Ink.withStickyAuthor(author: String): Ink {
    if (tool != InkTool.STICKY) return this
    val clean = author.trim().replace(Regex("[\\r\\n\\t]+"), " ").take(60)
    val encoded = java.util.Base64.getEncoder().encodeToString(clean.toByteArray(Charsets.UTF_8))
    return copy(text = if (isFoldedSticky || text.startsWith(CIRCLE_PREFIX)) text.substringBefore(';') + if (clean.isEmpty()) "" else ";$encoded"
        else if (clean.isEmpty()) "" else AUTHOR_PREFIX + encoded)
}

/** Where an open note's circle goes when it is folded, as an offset from the paper's top-left corner. */
internal val Ink.circleOffset: InkPoint? get() {
    if (tool != InkTool.STICKY || !text.startsWith(CIRCLE_PREFIX)) return null
    val values = text.removePrefix(CIRCLE_PREFIX).substringBefore(';').split(',').mapNotNull { it.toFloatOrNull() }
    return if (values.size == 2 && values.all { it.isFinite() && it in -1f..1f }) InkPoint(values[0], values[1]) else null
}
/** Diameter of a folded sticky note. */
const val FOLDED_STICKY_MM = 11f
/** Height of the bar along the top of a sticky note, which holds the fold button. */
const val STICKY_BAR_MM = 7f

val Ink.isFoldedSticky: Boolean get() = tool == InkTool.STICKY && (text.startsWith(FOLDED_PREFIX) || text.startsWith(FOLDED_FRAME_PREFIX))
private val Ink.keepsPaperFrame: Boolean get() = tool == InkTool.STICKY && text.startsWith(FOLDED_FRAME_PREFIX)

private fun Ink.foldedCorners(): List<InkPoint>? {
    if (!isFoldedSticky) return null
    val values = text.removePrefix(FOLDED_FRAME_PREFIX).removePrefix(FOLDED_PREFIX).substringBefore(';').split(',').mapNotNull { it.toFloatOrNull() }
    if (values.size != 8 || values.any { !it.isFinite() }) return null
    return values.chunked(2).map { InkPoint(it[0], it[1]) }
}

/** Reframe the hidden paper as well as its visible marker when copying between page frames. */
internal fun Ink.withMappedStickyFrame(mapped: Ink, transform: (InkPoint) -> InkPoint): Ink {
    if (!isFoldedSticky) return mapped
    return mapped.withStickyFrame(stickyArea().map(transform), stickyAuthor)
}

/** A folded note with its hidden paper at [corners] (absolute), wherever its circle is. */
internal fun Ink.withStickyFrame(corners: List<InkPoint>, author: String = stickyAuthor): Ink =
    copy(text = FOLDED_FRAME_PREFIX + corners.joinToString(",") { "${it.x},${it.y}" }).withStickyAuthor(author)

/**
 * The area a sticky note covers when open. For a folded note it is the paper it was folded from,
 * moved along with the circle, so the hidden writing still belongs to it.
 */
fun Ink.stickyArea(): List<InkPoint> {
    val corners = foldedCorners() ?: return points.take(4)
    if (keepsPaperFrame) return corners
    val dx = points[0].x - corners[0].x; val dy = points[0].y - corners[0].y
    return corners.map { InkPoint(it.x + dx, it.y + dy) }
}

/** Folds an open sticky note into a small circle at its top-left corner. */
fun Ink.foldedSticky(pageSize: PageSize): Ink {
    if (tool != InkTool.STICKY || isFoldedSticky || points.size < 4) return this
    val a = points[0]; val b = points[1]; val d = points[3]
    val width = kotlin.math.hypot((b.x - a.x) * pageSize.widthMm, (b.y - a.y) * pageSize.heightMm)
    val height = kotlin.math.hypot((d.x - a.x) * pageSize.widthMm, (d.y - a.y) * pageSize.heightMm)
    if (width < 1e-5f || height < 1e-5f) return this
    val u = minOf(1f, FOLDED_STICKY_MM / width); val v = minOf(1f, FOLDED_STICKY_MM / height)
    fun corner(x: Float, y: Float) = InkPoint(a.x + (b.x - a.x) * x + (d.x - a.x) * y,
        a.y + (b.y - a.y) * x + (d.y - a.y) * y)
    val corners = points.take(4).joinToString(",") { "${it.x},${it.y}" }
    // Back where the circle was before the note opened, if it opened shifted; always on the page.
    val circle = listOf(a, corner(u, 0f), corner(u, v), corner(0f, v)).let { base ->
        val offset = circleOffset ?: return@let base
        val moved = base.map { InkPoint(it.x + offset.x, it.y + offset.y) }
        val sx = -minOf(0f, moved.minOf { it.x }) - maxOf(0f, moved.maxOf { it.x } - 1f)
        val sy = -minOf(0f, moved.minOf { it.y }) - maxOf(0f, moved.maxOf { it.y } - 1f)
        moved.map { InkPoint((it.x + sx).coerceIn(0f, 1f), (it.y + sy).coerceIn(0f, 1f)) }
    }
    return copy(points = circle,
        text = FOLDED_FRAME_PREFIX + corners).withStickyAuthor(stickyAuthor)
}

/** Opens a folded sticky note at its old size, where the circle is now (kept on the page). */
fun Ink.unfoldedSticky(): Ink {
    if (!isFoldedSticky) return this
    // The paper opens with its top-left corner at the circle.
    val area = stickyArea().let { corners ->
        // The offset first, so an unmoved circle gives back exactly the corners it was folded from.
        val ox = points[0].x - corners[0].x; val oy = points[0].y - corners[0].y
        if (ox == 0f && oy == 0f) corners else corners.map { InkPoint(it.x + ox, it.y + oy) }
    }
    val dx = -minOf(0f, area.minOf { it.x }) - maxOf(0f, area.maxOf { it.x } - 1f)
    val dy = -minOf(0f, area.minOf { it.y }) - maxOf(0f, area.maxOf { it.y } - 1f)
    val opened = area.map { InkPoint((it.x + dx).coerceIn(0f, 1f), (it.y + dy).coerceIn(0f, 1f)) }
    // Shifted to fit: remember where the circle was, relative to the paper, for the next fold.
    val offset = InkPoint(points[0].x - opened[0].x, points[0].y - opened[0].y)
    val remembered = if (kotlin.math.abs(offset.x) < 1e-6f && kotlin.math.abs(offset.y) < 1e-6f) "" else "$CIRCLE_PREFIX${offset.x},${offset.y}"
    return copy(points = opened, text = remembered, stickyFoldId = null).withStickyAuthor(stickyAuthor)
}

/** Capture membership at collapse time so drawing in the vacated area stays on the page. */
internal fun NoteDocument.toggleSticky(index: Int): NoteDocument {
    val paper = strokes.getOrNull(index)?.takeIf { it.tool == InkTool.STICKY && !it.locked } ?: return this
    val hidden = hiddenByFoldedStickies(strokes)
    if (index in hidden) return this
    val contents = withContents(strokes, setOf(index), includeGroups = false) - index
    if (!paper.isFoldedSticky) {
        val folded = paper.foldedSticky(pageSize)
        if (folded == paper) return this
        val id = UUID.randomUUID().toString()
        val members = (contents - hidden).associateWith { strokes[it].copy(stickyFoldOwner = id) }
        return replace(members + (index to folded.copy(stickyFoldId = id)))
    }
    val open = paper.unfoldedSticky()
    val from = paper.stickyArea().first()
    val dx = open.points.first().x - from.x
    val dy = open.points.first().y - from.y
    val box = selectionBounds(strokes, setOf(index)) ?: return this
    val members = contents.associateWith { member ->
        val ink = strokes[member]
        val moved = if (dx == 0f && dy == 0f) ink else ink.transformed(box, 1f, dx, dy)
        if (moved.stickyFoldOwner == paper.stickyFoldId) moved.copy(stickyFoldOwner = null) else moved
    }
    return replace(members + (index to open))
}

/** Objects hidden on folded sticky notes; they are not drawn, erased or picked. */
fun hiddenByFoldedStickies(strokes: List<Ink>): Set<Int> {
    if (strokes.none { it.isFoldedSticky }) return emptySet()
    return strokes.indices.filter { strokes[it].isFoldedSticky }.flatMap { withContents(strokes, setOf(it), includeGroups = false) - it }.toSet()
}

/** What is visible on the page: everything except writing hidden on folded sticky notes. */
fun NoteDocument.shownStrokes(): List<Ink> {
    val hidden = hiddenByFoldedStickies(strokes)
    return if (hidden.isEmpty()) strokes else strokes.filterIndexed { i, _ -> i !in hidden }
}

/** Where a page point lies on a sticky note, as (across, down) from 0 to 1, or null when off it. */
fun Ink.stickyLocal(point: InkPoint, pageSize: PageSize): Pair<Float, Float>? {
    if (tool != InkTool.STICKY || points.size < 4) return null
    val a = points[0]; val b = points[1]; val d = points[3]
    val ux = (b.x - a.x) * pageSize.width; val uy = (b.y - a.y) * pageSize.height
    val vx = (d.x - a.x) * pageSize.width; val vy = (d.y - a.y) * pageSize.height
    val px = (point.x - a.x) * pageSize.width; val py = (point.y - a.y) * pageSize.height
    val determinant = ux * vy - uy * vx
    if (kotlin.math.abs(determinant) < 1e-6f) return null
    val u = (px * vy - py * vx) / determinant
    val v = (ux * py - uy * px) / determinant
    return if (u in 0f..1f && v in 0f..1f) u to v else null
}

/** What a touch on a sticky note's top bar does. */
enum class StickyBarPart { FOLD, MOVE }

/** The part of an open sticky note's top bar under [point]: the fold button at its right end, or the rest. */
fun Ink.stickyBarPart(point: InkPoint, pageSize: PageSize): StickyBarPart? {
    if (isFoldedSticky) return null
    val (u, v) = stickyLocal(point, pageSize) ?: return null
    val heightMm = kotlin.math.hypot((points[3].x - points[0].x) * pageSize.widthMm, (points[3].y - points[0].y) * pageSize.heightMm)
    val widthMm = kotlin.math.hypot((points[1].x - points[0].x) * pageSize.widthMm, (points[1].y - points[0].y) * pageSize.heightMm)
    val bar = stickyBarHeight(heightMm)
    if (v * heightMm > bar) return null
    return if ((1f - u) * widthMm <= bar * 1.6f) StickyBarPart.FOLD else StickyBarPart.MOVE
}

/** The bar is a fixed height, but never more than a quarter of a small note. */
fun stickyBarHeight(noteHeight: Float): Float = min(STICKY_BAR_MM, noteHeight * 0.25f)

/**
 * [content] moved onto the open sticky note or table [area] (its bounds): centred on it and shrunk
 * to fit 90% of it when larger, so that it lies on the container and travels with it.
 */
internal fun pastedOnto(content: List<Ink>, area: SelectionBounds): List<Ink> {
    val box = selectionBounds(content, content.indices.toSet()) ?: return content
    val width = box.maxX - box.minX; val height = box.maxY - box.minY
    val scale = minOf(1f, if (width > 0f) 0.9f * (area.maxX - area.minX) / width else 1f,
        if (height > 0f) 0.9f * (area.maxY - area.minY) / height else 1f)
    val dx = (area.minX + area.maxX) / 2 - width * scale / 2 - box.minX
    val dy = (area.minY + area.maxY) / 2 - height * scale / 2 - box.minY
    return content.map { it.transformed(box, scale, dx, dy) }
}

/** The open, unlocked sticky note or table the selection is (with what lies on it), or null. */
internal fun selectedContainer(strokes: List<Ink>, selection: Set<Int>): Int? {
    val containers = selection.filter { strokes.getOrNull(it)?.let { ink -> ink.isContainer && !ink.isFoldedSticky && !ink.locked } == true }
    return containers.sorted().firstOrNull { selection.all { i -> i in withContents(strokes, setOf(it)) } }
}

/**
 * Moves [visible] (some of them folded notes) by ([dx], [dy]) as far as [box] stays on the page. The
 * hidden paper and writing of each folded note move with it only as far as they stay on the page;
 * the note opens where its circle is, and its writing then moves onto the opened paper.
 */
internal fun NoteDocument.movedWithFoldedNotes(visible: Set<Int>, box: SelectionBounds, dx: Float, dy: Float): NoteDocument {
    val (tx, ty) = box.clampTranslation(dx, dy)
    val changes = mutableMapOf<Int, Ink>()
    val hiddenMoved = mutableSetOf<Int>()
    for (i in visible) {
        val ink = strokes[i]
        if (!ink.isFoldedSticky) continue
        val hidden = withContents(strokes, setOf(i), includeGroups = false) - i
        val paper = ink.stickyArea()
        val reach = selectionBounds(listOf(ink.copy(points = paper)) + hidden.map { strokes[it] }, (0..hidden.size).toSet())
        val (px, py) = reach?.clampTranslation(tx, ty) ?: (0f to 0f)
        hidden.filter { !strokes[it].locked && hiddenMoved.add(it) }.forEach { h ->
            changes[h] = strokes[h].transformed(box, 1f, px, py)
        }
        changes[i] = ink.transformed(box, 1f, tx, ty).withStickyFrame(paper.map { InkPoint(it.x + px, it.y + py) }, ink.stickyAuthor)
    }
    for (i in visible) if (i !in changes && i !in hiddenMoved) changes[i] = strokes[i].transformed(box, 1f, tx, ty)
    val real = changes.filter { (i, ink) -> ink != strokes[i] }
    if (real.isEmpty()) return this
    return replace(real)
}
