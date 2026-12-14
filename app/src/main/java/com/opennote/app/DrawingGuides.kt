package com.opennote.app

import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import java.util.Locale
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

private val guideOrange = Color(0xFFF47B20)
private val guideText = Color(0xFFB54708)

/** Draw the actual matched axes and their spans; these overlays never become notebook ink. */
internal fun DrawScope.drawAlignmentGuides(view: PageViewport, x: AlignmentGuide?, y: AlignmentGuide?,
    equal: EqualGuides = EqualGuides()) {
    for (gap in equal.spacing) {
        val from = view.screenPoint(gap.from); val to = view.screenPoint(gap.to)
        val length = (to - from).getDistance()
        if (length < 1f) continue
        val axis = (to - from) / length
        val normal = Offset(-axis.y, axis.x) * (3f * density)
        val center = (from + to) / 2f
        val half = minOf(length / 2, 18f * density)
        val a = center - axis * half; val b = center + axis * half
        drawLine(guideOrange, a, b, 1.25f * density)
        drawLine(guideOrange, a - normal, a + normal, density)
        drawLine(guideOrange, b - normal, b + normal, density)
    }
    for (size in equal.sizes) for (point in listOf(size.moving, size.target)) {
        val at = view.screenPoint(point) + if (size.width) Offset(0f, -8f * density) else Offset(10f * density, 0f)
        // Draw the equals glyph as lines to keep its colour and size consistent on both tablets.
        for (dy in listOf(-2f, 2f)) drawLine(guideOrange,
            at + Offset(-4f, dy) * density, at + Offset(4f, dy) * density, 1.5f * density)
    }
    listOfNotNull(x?.targetBounds, y?.targetBounds).distinct().forEach { box ->
        val a = view.screenPoint(InkPoint(box.minX, box.minY))
        val b = view.screenPoint(InkPoint(box.maxX, box.maxY))
        drawRect(guideOrange.copy(alpha = .45f), a, Size(b.x - a.x, b.y - a.y), style = Stroke(density))
    }
    fun axis(guide: AlignmentGuide, vertical: Boolean) {
        val wholePage = guide.kind == AlignmentTargetKind.PAGE_CENTRE || guide.kind == AlignmentTargetKind.PAGE_EDGE
        val a = view.screenPoint(if (vertical) InkPoint(guide.coordinate, guide.start) else InkPoint(guide.start, guide.coordinate))
        val b = view.screenPoint(if (vertical) InkPoint(guide.coordinate, guide.end) else InkPoint(guide.end, guide.coordinate))
        val extend = if (wholePage) Offset.Zero else if (vertical) Offset(0f, 8f * density) else Offset(8f * density, 0f)
        drawLine(guideOrange.copy(alpha = if (guide.kind == AlignmentTargetKind.PAPER_GRID) .7f else 1f), a - extend, b + extend,
            if (guide.kind == AlignmentTargetKind.PAGE_CENTRE) 1.25f * density else density,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f * density, 4f * density)))
    }
    x?.let { axis(it, true) }; y?.let { axis(it, false) }
}

internal fun distanceOnPage(first: InkPoint, last: InkPoint, page: PageSize): Float =
    hypot((last.x - first.x) * page.width, (last.y - first.y) * page.height)

internal fun directionOnPage(first: InkPoint, last: InkPoint, page: PageSize): Float =
    Math.toDegrees(atan2((first.y - last.y).toDouble() * page.height, (last.x - first.x).toDouble() * page.width)).toFloat()

private fun lengthLabel(units: Float) = String.format(Locale.getDefault(), "%.1f cm", units / (UNITS_PER_MM * 10f))

internal fun arcMeasurementLabel(shape: ShapeSpec, page: PageSize): String {
    val degrees = (shape.detail * 360f).roundToInt()
    val (a, b) = shape.controls
    val rx = abs(b.x - a.x) * page.width / 2
    val ry = abs(b.y - a.y) * page.height / 2
    return if (abs(rx - ry) <= .01f * maxOf(rx, ry)) "$degrees° · r ${lengthLabel((rx + ry) / 2)}" else "$degrees°"
}

/** Short guides only, kept on screen while drawing and never added to the page ink. */
internal fun DrawScope.drawAlignmentGuide(view: PageViewport, at: InkPoint, x: Float?, y: Float?) {
    val half = 22f * density
    val origin = view.screenPoint(at)
    x?.let {
        val point = Offset(view.screenPoint(InkPoint(it, at.y)).x, origin.y)
        drawLine(guideOrange, point - Offset(0f, half), point + Offset(0f, half), 1.5f * density, StrokeCap.Round)
    }
    y?.let {
        val point = Offset(origin.x, view.screenPoint(InkPoint(at.x, it)).y)
        drawLine(guideOrange, point - Offset(half, 0f), point + Offset(half, 0f), 1.5f * density, StrokeCap.Round)
    }
    if (x != null && y != null) drawCircle(guideOrange, 2.5f * density, view.screenPoint(InkPoint(x, y)))
}

internal fun DrawScope.drawGuideLabel(text: String, at: Offset) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeJoin = Paint.Join.ROUND
    }
    val halfWidth = (paint.measureText(text) / 2f + 3f * density).coerceAtMost(size.width / 2)
    val x = at.x.coerceIn(halfWidth, size.width - halfWidth)
    val y = at.y.coerceIn(paint.textSize.coerceAtMost(size.height), size.height)
    val canvas = drawContext.canvas.nativeCanvas
    canvas.drawText(text, x, y, paint)
    paint.style = Paint.Style.FILL
    paint.color = guideText.toArgb()
    canvas.drawText(text, x, y, paint)
}

private fun PageViewport.screenPoint(point: InkPoint): Offset =
    toScreen(InkPoint(point.x * pageSize.width, point.y * pageSize.height)).let { Offset(it.x, it.y) }

private fun DrawScope.dimension(from: Offset, to: Offset, label: String, outward: Offset? = null) {
    val delta = to - from
    val length = delta.getDistance()
    if (length < 14f * density) return
    val axis = delta / length
    val normal = outward ?: Offset(axis.y, -axis.x).let { if (it.y > 0f) -it else it }
    val center = (from + to) / 2f + normal * (12f * density)
    val half = minOf(length / 2f, 18f * density)
    val a = center - axis * half
    val b = center + axis * half
    drawLine(guideOrange, a, b, 1.25f * density, StrokeCap.Round)
    for (end in listOf(a, b)) drawLine(guideOrange, end - normal * (3f * density), end + normal * (3f * density), density)
    drawGuideLabel(label, center + normal * (9f * density) - Offset(0f, 2f * density))
}

internal fun DrawScope.drawFrameDimensions(view: PageViewport, corners: List<InkPoint>) {
    if (corners.size != 4) return
    val (a, b, c, d) = corners.map(view::screenPoint)
    val widthOut = (a - d).let { if (it.getDistance() > 0f) it / it.getDistance() else Offset(0f, -1f) }
    val heightOut = (c - d).let { if (it.getDistance() > 0f) it / it.getDistance() else Offset(1f, 0f) }
    dimension(a, b, lengthLabel(distanceOnPage(corners[0], corners[1], view.pageSize)), widthOut)
    dimension(b, c, lengthLabel(distanceOnPage(corners[1], corners[2], view.pageSize)), heightOut)
}

private fun DrawScope.cornerAngle(previous: Offset, vertex: Offset, next: Offset) {
    val a = previous - vertex
    val b = next - vertex
    val aLength = a.getDistance()
    val bLength = b.getDistance()
    if (minOf(aLength, bLength) < 40f * density) return
    val u = a / aLength
    val v = b / bLength
    val degrees = Math.toDegrees(acos((u.x * v.x + u.y * v.y).coerceIn(-1f, 1f).toDouble())).roundToInt()
    val bisector = u + v
    val bisectorLength = bisector.getDistance()
    if (bisectorLength < .01f || degrees == 0) return
    val radius = 10f * density
    val start = Math.toDegrees(atan2(u.y.toDouble(), u.x.toDouble())).toFloat()
    val sweep = if (u.x * v.y - u.y * v.x >= 0f) degrees.toFloat() else -degrees.toFloat()
    drawArc(guideOrange, start, sweep, false, vertex - Offset(radius, radius), Size(radius * 2, radius * 2), style = Stroke(density))
    drawGuideLabel("$degrees°", vertex + bisector / bisectorLength * (24f * density) + Offset(0f, 4f * density))
}

internal fun DrawScope.drawInkMeasurements(ink: Ink, view: PageViewport, protractorArc: ProtractorState? = null,
    instrumentGuided: Boolean = false) {
    // Ordinary handwriting has no dimensions. Only geometry and strokes on an instrument do.
    if (ink.shape == null && !instrumentGuided && protractorArc == null) return
    val shape = ink.shape
    if (shape?.usesFrame() == true) {
        val corners = shape.frameCorners(view.pageSize)
        drawFrameDimensions(view, corners)
        if (shape.kind == ShapeKind.TRIANGLE || shape.kind == ShapeKind.RIGHT_TRIANGLE) {
            val vertices = shape.sharp().outline(ink.width, view.pageSize).distinct().map(view::screenPoint)
            if (vertices.size == 3) vertices.indices.forEach { i ->
                cornerAngle(vertices[(i + 2) % 3], vertices[i], vertices[(i + 1) % 3])
            }
        }
        val degrees = when (shape.kind) {
            ShapeKind.ARC, ShapeKind.OPEN_ARC -> (shape.detail * 360f).roundToInt()
            else -> Math.toDegrees(-shape.rotation.toDouble()).roundToInt()
        }
        if (degrees != 0) {
            val at = view.screenPoint(corners[2])
            val label = if (shape.kind == ShapeKind.OPEN_ARC) arcMeasurementLabel(shape, view.pageSize) else "$degrees°"
            drawGuideLabel(label, at + Offset(0f, 17f * density))
        }
        return
    }
    if (shape?.kind == ShapeKind.POLYGON) {
        val vertices = shape.controls.map(view::screenPoint)
        val last = vertices.lastIndex
        cornerAngle(vertices[last - 1], vertices[last], vertices.first())
    }
    val points = when {
        shape?.connector != null || shape?.kind?.editsPoints == true -> ink.points
        shape != null -> shape.controls.map { shape.turn(it, pageSize = view.pageSize) }
        else -> ink.points
    }
    if (points.size < 2) return
    val first = points.first()
    val last = points.last()
    val page = view.pageSize
    var length = 0f
    for (i in 1 until points.size) length += distanceOnPage(points[i - 1], points[i], page)
    if (length * view.scale < 18f * density) return
    val start = view.screenPoint(first)
    val end = view.screenPoint(last)
    if (protractorArc != null) {
        val pivot = view.screenPoint(InkPoint(protractorArc.x, protractorArc.y))
        val ray = end - pivot
        val distance = ray.getDistance()
        if (distance > 0f) drawLine(guideOrange, end - ray / distance * (18f * density), end, 1.25f * density)
        val degrees = Math.toDegrees((length / protractorArc.r).toDouble()).roundToInt()
        drawGuideLabel("$degrees° · ${lengthLabel(length)}", end - Offset(0f, 14f * density))
        return
    }
    if ((end - start).getDistance() < 18f * density) {
        drawGuideLabel(lengthLabel(length), end - Offset(0f, 16f * density))
        return
    }
    dimension(start, end, lengthLabel(length))
    val angle = directionOnPage(first, last, page)
    if (abs(end.y - start.y) <= 2f * density) drawAlignmentGuide(view, last, null, last.y)
    else if (abs(end.x - start.x) <= 2f * density) drawAlignmentGuide(view, last, last.x, null)
    val radius = 12f * density
    drawLine(guideOrange, start, start + Offset(radius * 1.5f, 0f), density)
    if (abs(angle) > 1f) drawArc(guideOrange, 0f, -angle, false,
        start - Offset(radius, radius), Size(radius * 2, radius * 2), style = Stroke(density))
    drawGuideLabel("${angle.roundToInt()}°", start + Offset(24f * density, (if (angle >= 0f) -9f else 21f) * density))
}
