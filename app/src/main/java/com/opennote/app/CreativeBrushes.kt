package com.opennote.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.atan2
import kotlin.math.hypot

data class BrushMark(val point: InkPoint, val angle: Float)

/** Arc-length sampling makes decorative marks independent of input event rate and stable over time. */
fun brushMarks(points: List<InkPoint>, page: PageSize, spacing: Float): List<BrushMark> {
    if (points.isEmpty()) return emptyList()
    val arc = DoubleArray(points.size)
    for (i in 1 until points.size) arc[i] = arc[i - 1] + hypot(
        ((points[i].x - points[i - 1].x) * page.width).toDouble(),
        ((points[i].y - points[i - 1].y) * page.height).toDouble())
    val total = arc.last()
    if (total < 0.00001) return listOf(BrushMark(points.first(), 0f))
    val naturalStep = spacing.coerceAtLeast(0.5f).toDouble()
    val capped = total / naturalStep >= 9999
    val step = if (capped) total / 9999 else naturalStep
    val count = if (capped) 10000 else ((total + 0.0001) / step).toInt() + 1
    fun at(distance: Double): InkPoint {
        if (distance <= 0) return points.first()
        if (distance >= total) return points.last()
        val found = arc.binarySearch(distance)
        if (found >= 0) return points[found]
        val end = -found - 1
        val a = points[end - 1]; val b = points[end]
        val t = ((distance - arc[end - 1]) / (arc[end] - arc[end - 1])).toFloat()
        return InkPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.pressure + (b.pressure - a.pressure) * t)
    }
    var angle = 0f
    return List(count) { index ->
        val distance = if (capped && index == count - 1) total else index * step
        val before = at((distance - step).coerceAtLeast(0.0)); val after = at((distance + step).coerceAtMost(total))
        val dx = (after.x - before.x) * page.width; val dy = (after.y - before.y) * page.height
        if (hypot(dx, dy) > 0.00001f) angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        BrushMark(at(distance), angle)
    }
}

/**
 * A steady pseudo-random number in 0..1 for mark [index] and purpose [salt]. The bits are fully mixed
 * (a MurmurHash3-style finalizer): a plain linear formula made the x and y offsets move together,
 * so Spill's droplets lined up in a second line beside the stroke instead of scattering around it.
 */
internal fun brushNoise(index: Int, salt: Int): Float {
    var h = index * -0x61c88647 xor salt * 0x27d4eb2d
    h = h xor (h ushr 16); h *= -0x7a143595
    h = h xor (h ushr 13); h *= -0x3d4d51cb
    h = h xor (h ushr 16)
    return (h ushr 8) / 16_777_215f
}

fun DrawScope.drawCreativeBrush(ink: Ink, view: PageViewport, points: List<Offset>, path: Path, width: Float): Boolean {
    if (!ink.penStyle.isDecorative) return false
    val color = Color(ink.color)
    val w = width.coerceAtLeast(1f)
    if (ink.penStyle == PenStyle.GLOW || ink.penStyle == PenStyle.COMICS) {
        fun stroke(tint: Color, thickness: Float) {
            if (points.size == 1) drawCircle(tint, thickness / 2, points.first())
            // Round joins: the default miter join turns the small hooks where the pen lands and lifts into spikes.
            else drawPath(path, tint, style = Stroke(thickness, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        if (ink.penStyle == PenStyle.GLOW) {
            stroke(color.copy(alpha = color.alpha * 0.1f), w * 4)
            stroke(color.copy(alpha = color.alpha * 0.25f), w * 2)
            stroke(color, w * 0.7f)
            stroke(Color.White.copy(alpha = color.alpha * 0.8f), w * 0.18f)
        } else {
            stroke(Color.Black.copy(alpha = color.alpha), w * 1.2f)
            stroke(color, w * 0.85f)
            stroke(Color.White.copy(alpha = color.alpha * 0.25f), w * 0.18f)
        }
        return true
    }
    val spacing = when (ink.penStyle) {
        PenStyle.DOTS -> 1.8f
        PenStyle.CROSS, PenStyle.LEAVES -> 2.1f
        PenStyle.WATERCOLOR, PenStyle.OIL -> 0.25f
        else -> 0.8f
    } * ink.width
    brushMarks(ink.points, view.pageSize, spacing).forEachIndexed { index, mark ->
        val p = view.toScreen(InkPoint(mark.point.x * view.pageSize.width, mark.point.y * view.pageSize.height))
        val at = Offset(p.x, p.y)
        val radius = w * (0.2f + 0.3f * mark.point.pressure)
        when (ink.penStyle) {
            PenStyle.DOTS -> drawCircle(color, radius, at)
            PenStyle.CROSS -> rotate(mark.angle + 45f, at) {
                drawLine(color, at - Offset(radius, 0f), at + Offset(radius, 0f), (w * 0.15f).coerceAtLeast(1f), StrokeCap.Round)
                drawLine(color, at - Offset(0f, radius), at + Offset(0f, radius), (w * 0.15f).coerceAtLeast(1f), StrokeCap.Round)
            }
            PenStyle.LEAVES -> rotate(mark.angle + if (index % 2 == 0) 35f else -35f, at) {
                drawOval(color, at - Offset(radius, radius * 0.4f), Size(radius * 2, radius * 0.8f))
                drawLine(Color.White.copy(alpha = color.alpha * 0.35f), at - Offset(radius * 0.6f, 0f), at + Offset(radius * 0.6f, 0f), 1f)
            }
            PenStyle.WATERCOLOR -> {
                drawCircle(color.copy(alpha = color.alpha * 0.06f), radius * 1.2f, at)
                drawCircle(color.copy(alpha = color.alpha * 0.09f), radius, at + Offset(radius * 0.08f, 0f))
            }
            PenStyle.OIL -> rotate(mark.angle, at) {
                drawOval(color, at - Offset(radius * 0.7f, radius), Size(radius * 1.4f, radius * 2))
                drawLine(Color.White.copy(alpha = color.alpha * 0.2f), at - Offset(radius * 0.5f, radius * 0.3f), at + Offset(radius * 0.5f, -radius * 0.3f), 1f)
            }
            PenStyle.SCRATCHES -> rotate(mark.angle + 55f, at) {
                repeat(3) { line ->
                    val x = (line - 1) * radius * 0.45f
                    drawLine(color.copy(alpha = color.alpha * 0.7f), at + Offset(x, -radius), at + Offset(x, radius), 1f)
                }
            }
            PenStyle.SPILL -> repeat(5) { dot ->
                val dx = (brushNoise(index, dot + 1) * 2 - 1) * w
                val dy = (brushNoise(index, dot + 17) * 2 - 1) * w
                drawCircle(color, (w * (0.04f + brushNoise(index, dot + 37) * 0.14f)).coerceAtLeast(0.5f), at + Offset(dx, dy))
            }
            else -> Unit
        }
    }
    return true
}

/** Conservative visible width for erasing textured marks and halos, in physical page units. */
val Ink.visualStrokeWidth: Float get() = width * if (isAreaTape) 0f else if (tool != InkTool.PEN && shape?.kind != ShapeKind.FREE_CURVE) 1f else when (penStyle) {
    PenStyle.GLOW -> 4f
    PenStyle.SPILL -> 3f
    PenStyle.SCRATCHES -> 1.5f
    PenStyle.CROSS, PenStyle.WATERCOLOR, PenStyle.COMICS -> 1.2f
    else -> 1f
}
