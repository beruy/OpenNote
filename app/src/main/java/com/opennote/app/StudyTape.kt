package com.opennote.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.core.graphics.withTranslation
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot

private const val COVERED_TAPE = "opennote-study-tape:covered"
private const val REVEALED_TAPE = "opennote-study-tape:revealed"
internal const val DEFAULT_TAPE_COLOR = 0xFFFFA658.toInt()
internal const val STUDY_TAPE_HINT = "Tap a tape to reveal or hide it"
enum class StudyTapePattern(val label: String) { SOLID("Solid"), GRID("Grid"), DOTS("Dots"), DIAGONAL("Diagonal") }
enum class TapeLineMode(val label: String) { ALWAYS("Always"), HOLD("Hold to draw"), FREEHAND("Never") }
enum class StudyTapeShape(val label: String, internal val token: String, internal val frameKind: ShapeKind? = null) {
    LINE("Line", ""), RECTANGLE("Rectangle", "RECT", ShapeKind.RECTANGLE),
    ELLIPSE("Ellipse", "ELLIPSE", ShapeKind.ELLIPSE), FREEFORM("Freeform area", "FREEFORM")
}
val Ink.isStudyTape: Boolean get() = tool == InkTool.HIGHLIGHTER &&
    (text.substringBefore('|') == COVERED_TAPE || text.substringBefore('|') == REVEALED_TAPE)
val Ink.studyTapeRevealed: Boolean get() = isStudyTape && text.substringBefore('|') == REVEALED_TAPE
val Ink.studyTapePattern: StudyTapePattern get() {
    val token = text.substringAfter('|', "").substringBefore('|')
    return StudyTapePattern.entries.firstOrNull { it.name == token } ?: StudyTapePattern.SOLID
}
val Ink.studyTapeShape: StudyTapeShape get() {
    if (!isStudyTape) return StudyTapeShape.LINE
    val token = text.substringAfter('|', "").substringAfter('|', "").substringBefore('|')
    return StudyTapeShape.entries.firstOrNull { it.token == token } ?: StudyTapeShape.LINE
}
internal val Ink.isAreaTape: Boolean get() = studyTapeShape != StudyTapeShape.LINE
internal val Ink.isFramedTape: Boolean get() = studyTapeShape.frameKind != null

fun studyTape(points: List<InkPoint>, color: Int, width: Float, pattern: StudyTapePattern = StudyTapePattern.SOLID,
    shape: StudyTapeShape = StudyTapeShape.LINE): Ink {
    val marker = when {
        shape != StudyTapeShape.LINE -> "$COVERED_TAPE|${pattern.name}|${shape.token}"
        pattern != StudyTapePattern.SOLID -> "$COVERED_TAPE|${pattern.name}"
        else -> COVERED_TAPE
    }
    return Ink(points, color or 0xff000000.toInt(), width, InkTool.HIGHLIGHTER, text = marker)
}
fun Ink.withStudyTapeRevealed(revealed: Boolean): Ink =
    if (!isStudyTape || locked || studyTapeRevealed == revealed) this
    else copy(text = text.replaceBefore('|', if (revealed) REVEALED_TAPE else COVERED_TAPE,
        if (revealed) REVEALED_TAPE else COVERED_TAPE))
fun Ink.toggledStudyTape() = withStudyTapeRevealed(!studyTapeRevealed)

internal fun framedTapeOutline(kind: ShapeKind, start: InkPoint, end: InkPoint, page: PageSize): List<InkPoint> {
    if (abs(end.x - start.x) * page.width < 1f || abs(end.y - start.y) * page.height < 1f) return emptyList()
    return ShapeSpec(kind, listOf(start, end)).outline(0f, page).let { it.dropLast(1) + it.first() }
}

internal fun closeFreeformTape(points: List<InkPoint>, page: PageSize): List<InkPoint> {
    if (points.size < 3) return emptyList()
    val start = points.first()
    val end = points.maxBy { distanceOnPage(start, it, page) }
    val dx = (end.x - start.x) * page.width
    val dy = (end.y - start.y) * page.height
    val length = hypot(dx, dy)
    if (length < 2f || points.none {
        abs((it.x - start.x) * page.width * dy - (it.y - start.y) * page.height * dx) >= length
    }) return emptyList()
    return if (points.last() == start) points else points + start
}

internal fun straightTapePoints(start: InkPoint, end: InkPoint, page: PageSize, snap: SnapOptions): List<InkPoint> {
    val from = InkPoint(start.x * page.width, start.y * page.height)
    val to = InkPoint(end.x * page.width, end.y * page.height)
    val snapped = snapShapeEnd(ShapeKind.LINE, from, to, snap)
    return listOf(start, InkPoint((snapped.x / page.width).coerceIn(0f, 1f), (snapped.y / page.height).coerceIn(0f, 1f)))
}

internal fun DrawScope.drawStudyTape(ink: Ink, points: List<Offset>, width: Float): Boolean {
    if (!ink.isStudyTape) return false
    if (points.isEmpty() || (ink.isAreaTape && points.size < 3)) return true
    val native = drawContext.canvas.nativeCanvas
    val path = Path().apply {
        fillType = Path.FillType.EVEN_ODD
        moveTo(points.first().x, points.first().y)
        points.drop(1).forEach { lineTo(it.x, it.y) }
    }
    val mask = if (ink.isAreaTape) path.apply { close() } else Path().apply {
        if (points.all { it == points.first() }) {
            addCircle(points.first().x, points.first().y, width / 2, Path.Direction.CW)
        } else {
            val band = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                strokeWidth = width
            }
            band.getFillPath(path, this)
        }
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val color = ink.color or 0xff000000.toInt()
    if (ink.studyTapeRevealed) {
        paint.color = color
        paint.alpha = 26
        native.drawPath(mask, paint)
        paint.alpha = 235
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.pathEffect = DashPathEffect(floatArrayOf(5 * density, 3 * density), 0f)
        native.drawPath(mask, paint)
        return true
    }
    val edgeWidth = density
    native.withTranslation(y = edgeWidth) {
        paint.color = 0x20000000
        paint.style = Paint.Style.FILL_AND_STROKE
        paint.strokeWidth = 2 * edgeWidth
        drawPath(mask, paint)
    }
    paint.style = Paint.Style.FILL
    paint.color = color
    native.drawPath(mask, paint)
    if (ink.studyTapePattern != StudyTapePattern.SOLID && width > 1f) {
        val bounds = RectF()
        mask.computeBounds(bounds, true)
        val visible = RectF(native.clipBounds)
        if (!visible.intersect(bounds)) return true
        paint.color = 0xB4FFFFFF.toInt()
        paint.strokeWidth = (width / 28).coerceAtLeast(density)
        val spacing = (width / 4).coerceAtLeast(4 * density)
        fun first(origin: Float, low: Float) = origin + floor((low - origin) / spacing) * spacing
        val clip = native.save()
        try {
            native.clipPath(mask)
            when (ink.studyTapePattern) {
                StudyTapePattern.GRID -> {
                    var x = first(bounds.left, visible.left)
                    while (x <= visible.right) { native.drawLine(x, visible.top, x, visible.bottom, paint); x += spacing }
                    var y = first(bounds.top, visible.top)
                    while (y <= visible.bottom) { native.drawLine(visible.left, y, visible.right, y, paint); y += spacing }
                }
                StudyTapePattern.DOTS -> {
                    var y = first(bounds.top + spacing / 2, visible.top)
                    while (y < visible.bottom + spacing) {
                        var x = first(bounds.left + spacing / 2, visible.left)
                        while (x < visible.right + spacing) { native.drawCircle(x, y, spacing / 7, paint); x += spacing }
                        y += spacing
                    }
                }
                StudyTapePattern.DIAGONAL -> {
                    var x = first(bounds.left + bounds.top - visible.bottom, visible.left - visible.height())
                    while (x <= visible.right) { native.drawLine(x, visible.bottom, x + visible.height(), visible.top, paint); x += spacing }
                }
                else -> Unit
            }
        } finally { native.restoreToCount(clip) }
    }
    paint.color = 0x30000000
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = density
    native.drawPath(mask, paint)
    return true
}
