package com.opennote.app

import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

/** Ruler band thickness and length in page units (1000 units = 210 mm). */
const val RULER_THICKNESS = 110f
const val RULER_LENGTH = 3200f
/** Page units per millimetre. */
const val UNITS_PER_MM = 1000f / 210f
/** While rotating, angles within this many degrees of a multiple of 15 snap to it. */
private const val RULER_SNAP_DEGREES = 2.5f

/** Smallest and largest ruler size (a factor of the default length and thickness). */
const val RULER_MIN_SIZE = 0.4f
const val RULER_MAX_SIZE = 3f

/**
 * Ruler placement: centre in normalized page coordinates, angle in degrees, and [size] as a factor
 * of the default dimensions. The millimetre scale stays true at every size; only the band grows.
 */
enum class RulerKind(val label: String) {
    STRAIGHT("Ruler"), TRIANGLE("Set square · 45° / 45°"),
    TRIANGLE_30_60("Set square · 30° / 60°"), TRIANGLE_60_30("Set square · 60° / 30°");
    val isTriangle: Boolean get() = this != STRAIGHT
}

data class RulerState(val x: Float, val y: Float, val angle: Float, val size: Float = 1f,
    val kind: RulerKind = RulerKind.STRAIGHT) {
    val thickness: Float get() = RULER_THICKNESS * size.coerceIn(RULER_MIN_SIZE, RULER_MAX_SIZE).let { kotlin.math.sqrt(it) }
    val length: Float get() = RULER_LENGTH * size.coerceIn(RULER_MIN_SIZE, RULER_MAX_SIZE)
}

/** Position of a page-unit point in the ruler's frame: distance along it and across it from its centre line. */
fun rulerLocal(page: InkPoint, ruler: RulerState, pageSize: PageSize): Pair<Float, Float> {
    val radians = Math.toRadians(ruler.angle.toDouble())
    val c = cos(radians).toFloat(); val s = sin(radians).toFloat()
    val dx = page.x - ruler.x * pageSize.width
    val dy = page.y - ruler.y * pageSize.height
    return (dx * c + dy * s) to (-dx * s + dy * c)
}

/** True when the page-unit point lies on the ruler band. */
fun insideRuler(page: InkPoint, ruler: RulerState, pageSize: PageSize): Boolean {
    if (ruler.kind.isTriangle) return insideTriangleRuler(page, ruler, pageSize)
    val (along, across) = rulerLocal(page, ruler, pageSize)
    return abs(across) <= ruler.thickness / 2 && abs(along) <= ruler.length / 2
}

/**
 * Which edge a stroke starting at [page] should follow: -1 for the upper edge, +1 for the lower
 * one, or 0 when the point is not within [reach] page units of either edge.
 */
fun rulerEdgeNear(page: InkPoint, ruler: RulerState, pageSize: PageSize, reach: Float): Int {
    if (ruler.kind.isTriangle) return triangleRulerEdgeNear(page, ruler, pageSize, reach)
    val (along, across) = rulerLocal(page, ruler, pageSize)
    if (abs(along) > ruler.length / 2) return 0
    val toUpper = abs(across + ruler.thickness / 2)
    val toLower = abs(across - ruler.thickness / 2)
    return when {
        toUpper <= reach && toUpper <= toLower -> -1
        toLower <= reach -> 1
        else -> 0
    }
}

/** Projects a normalized point onto the chosen ruler edge and keeps it on the page. */
fun projectToRulerEdge(point: InkPoint, ruler: RulerState, edge: Int, pageSize: PageSize): InkPoint {
    if (ruler.kind.isTriangle) return projectToTriangleRulerEdge(point, ruler, edge, pageSize)
    val radians = Math.toRadians(ruler.angle.toDouble())
    val c = cos(radians).toFloat(); val s = sin(radians).toFloat()
    val offset = edge * ruler.thickness / 2
    // The edge line passes through the centre shifted across the ruler (normal = (-s, c)).
    val ox = ruler.x * pageSize.width - s * offset
    val oy = ruler.y * pageSize.height + c * offset
    val along = (point.x * pageSize.width - ox) * c + (point.y * pageSize.height - oy) * s
    return InkPoint(((ox + along * c) / pageSize.width).coerceIn(0f, 1f),
        ((oy + along * s) / pageSize.height).coerceIn(0f, 1f), point.pressure)
}

/** Angle (degrees, -180..180) snapped to multiples of 15 when close. */
fun snapRulerAngle(degrees: Float): Float {
    var a = ((degrees + 180f) % 360f + 360f) % 360f - 180f
    val nearest = round(a / 15f) * 15f
    if (abs(a - nearest) <= RULER_SNAP_DEGREES) a = nearest
    return a
}

/**
 * A translucent ruler with millimetre ticks on both edges, centimetre numbers, and its angle in
 * the middle. Drawn in screen space from page-unit geometry.
 */
fun DrawScope.drawRuler(view: PageViewport, ruler: RulerState, density: Float) {
    if (ruler.kind.isTriangle) { drawTriangleRuler(view, ruler, density); return }
    val center = view.toScreen(InkPoint(ruler.x * view.pageSize.width, ruler.y * view.pageSize.height))
    val origin = Offset(center.x, center.y)
    val scale = view.scale
    val length = ruler.length * scale
    val thickness = ruler.thickness * scale
    val edgeColor = Color(0xFF3B6FD8)
    rotate(ruler.angle, origin) {
        val left = origin.x - length / 2
        val top = origin.y - thickness / 2
        drawRect(Color(0x2E3B6FD8), Offset(left, top), Size(length, thickness))
        drawLine(edgeColor, Offset(left, top), Offset(left + length, top), 1.5f * density)
        drawLine(edgeColor, Offset(left, top + thickness), Offset(left + length, top + thickness), 1.5f * density)
        // Ticks every millimetre when zoomed in enough, otherwise every 5 mm.
        val mm = UNITS_PER_MM * scale
        val step = if (mm >= 4f) 1 else 5
        val count = (ruler.length / UNITS_PER_MM / 2).toInt()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF2A4F9E.toInt(); textSize = 10f * density; textAlign = Paint.Align.CENTER
        }
        for (i in -count..count step step) {
            val x = origin.x + i * mm
            val tick = when { i % 10 == 0 -> 18f; i % 5 == 0 -> 12f; else -> 7f } * density
            drawLine(edgeColor, Offset(x, top), Offset(x, top + tick), 1f * density)
            drawLine(edgeColor, Offset(x, top + thickness), Offset(x, top + thickness - tick), 1f * density)
            if (i % 10 == 0 && 22f * density < thickness / 2) {
                drawContext.canvas.nativeCanvas.drawText("${abs(i / 10)}", x, top + tick + 11f * density, paint)
            }
        }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1F3F86.toInt(); textSize = 15f * density; textAlign = Paint.Align.CENTER; isFakeBoldText = true
        }
        val shown = ((-ruler.angle % 360f) + 360f) % 180f
        drawContext.canvas.nativeCanvas.drawText("${round(shown).toInt()}°", origin.x, origin.y + 5f * density, label)
    }
}
