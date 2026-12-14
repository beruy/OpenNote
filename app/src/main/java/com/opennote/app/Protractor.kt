package com.opennote.app

import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/** Default, smallest and largest protractor radius in page units (1000 units = 210 mm). */
const val PROTRACTOR_RADIUS = 330f
const val PROTRACTOR_MIN_RADIUS = 110f
const val PROTRACTOR_MAX_RADIUS = 1100f
/** Height of the straight band under the half circle, as a share of the radius. */
const val PROTRACTOR_BAND = 0.1f

/** Edge codes returned by [protractorEdgeNear]. */
const val PROTRACTOR_ARC = 2
const val PROTRACTOR_BASE = 3

/**
 * A half-circle protractor: [x], [y] is the centre of its base line in normalized page
 * coordinates, [angle] its rotation in degrees and [radius] its size in page units.
 */
data class ProtractorState(val x: Float, val y: Float, val angle: Float, val radius: Float = PROTRACTOR_RADIUS) {
    val r: Float get() = radius.coerceIn(PROTRACTOR_MIN_RADIUS, PROTRACTOR_MAX_RADIUS)
}

/** A page-unit point in the protractor's frame: along its base line and across it (negative = over the arc side). */
fun protractorLocal(page: InkPoint, p: ProtractorState, pageSize: PageSize): Pair<Float, Float> =
    rulerLocal(page, RulerState(p.x, p.y, p.angle), pageSize)

/** True when the page-unit point lies on the protractor (the half disc or the band under it). */
fun insideProtractor(page: InkPoint, p: ProtractorState, pageSize: PageSize): Boolean {
    val (along, across) = protractorLocal(page, p, pageSize)
    val r = p.r
    return if (across <= 0f) along * along + across * across <= r * r
    else across <= r * PROTRACTOR_BAND && abs(along) <= r
}

/**
 * Which protractor edge a stroke starting at [page] should follow: [PROTRACTOR_ARC],
 * [PROTRACTOR_BASE] (the straight bottom edge), or 0 when neither is within [reach] page units.
 */
fun protractorEdgeNear(page: InkPoint, p: ProtractorState, pageSize: PageSize, reach: Float): Int {
    val (along, across) = protractorLocal(page, p, pageSize)
    val r = p.r
    val toArc = if (across <= reach) abs(sqrt(along * along + across * across) - r) else Float.MAX_VALUE
    val toBase = if (abs(along) <= r + reach) abs(across - r * PROTRACTOR_BAND) else Float.MAX_VALUE
    return when {
        toArc <= reach && toArc <= toBase -> PROTRACTOR_ARC
        toBase <= reach -> PROTRACTOR_BASE
        else -> 0
    }
}

/** Moves a normalized point onto the chosen protractor edge and keeps it on the page. */
fun projectToProtractorEdge(point: InkPoint, p: ProtractorState, edge: Int, pageSize: PageSize): InkPoint {
    val radians = Math.toRadians(p.angle.toDouble())
    val c = cos(radians).toFloat(); val s = sin(radians).toFloat()
    val (along, across) = protractorLocal(InkPoint(point.x * pageSize.width, point.y * pageSize.height), p, pageSize)
    val r = p.r
    val (u, v) = if (edge == PROTRACTOR_BASE) {
        along.coerceIn(-r, r) to r * PROTRACTOR_BAND
    } else {
        // The arc covers only the half above the base line; points below slide to its ends.
        val length = sqrt(along * along + across * across)
        if (across >= 0f || length < 1e-3f) (if (along < 0f) -r else r) to 0f
        else along / length * r to across / length * r
    }
    val px = p.x * pageSize.width + u * c - v * s
    val py = p.y * pageSize.height + u * s + v * c
    return InkPoint((px / pageSize.width).coerceIn(0f, 1f), (py / pageSize.height).coerceIn(0f, 1f), point.pressure)
}

/** A translucent half-circle protractor with degree ticks, two number scales and its rotation. */
fun DrawScope.drawProtractor(view: PageViewport, p: ProtractorState, density: Float) {
    val center = view.toScreen(InkPoint(p.x * view.pageSize.width, p.y * view.pageSize.height))
    val o = Offset(center.x, center.y)
    val r = p.r * view.scale
    val band = r * PROTRACTOR_BAND
    val edge = Color(0xFF3B6FD8)
    rotate(p.angle, o) {
        val outline = Path().apply {
            moveTo(o.x - r, o.y + band)
            lineTo(o.x - r, o.y)
            arcTo(Rect(o.x - r, o.y - r, o.x + r, o.y + r), 180f, 180f, false)
            lineTo(o.x + r, o.y + band)
            close()
        }
        drawPath(outline, Color(0x2E3B6FD8))
        drawPath(outline, edge, style = Stroke(1.5f * density))
        // Base line through the centre and the centre mark.
        drawLine(edge, Offset(o.x - r, o.y), Offset(o.x + r, o.y), 1f * density)
        drawLine(edge, Offset(o.x, o.y - 10f * density), Offset(o.x, o.y + band.coerceAtMost(10f * density)), 1f * density)
        drawCircle(edge, 2.5f * density, o)
        // Degree ticks; single degrees only when they are far enough apart to read.
        val degreeGap = r * PI.toFloat() / 180f
        for (d in 0..180) {
            val tick = when {
                d % 10 == 0 -> 0.09f
                d % 5 == 0 -> 0.06f
                degreeGap >= 3f * density -> 0.035f
                else -> continue
            } * r
            val a = Math.toRadians(d.toDouble())
            val cx = cos(a).toFloat(); val sy = -sin(a).toFloat()
            drawLine(edge, Offset(o.x + cx * r, o.y + sy * r), Offset(o.x + cx * (r - tick), o.y + sy * (r - tick)), 1f * density)
        }
        // Numbers every 10°: the outer scale counts from the right, the inner one from the left.
        if (r * 0.8f * PI.toFloat() / 18f >= 16f * density) {
            val outer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF2A4F9E.toInt(); textSize = (r * 0.055f).coerceIn(8f * density, 14f * density); textAlign = Paint.Align.CENTER
            }
            val inner = Paint(outer).apply { color = 0xFF6F8AC4.toInt(); textSize = outer.textSize * 0.8f }
            for (d in 0..180 step 10) {
                val a = Math.toRadians(d.toDouble())
                val cx = cos(a).toFloat(); val sy = -sin(a).toFloat()
                drawContext.canvas.nativeCanvas.drawText("$d", o.x + cx * r * 0.82f, o.y + sy * r * 0.82f + outer.textSize / 3, outer)
                drawContext.canvas.nativeCanvas.drawText("${180 - d}", o.x + cx * r * 0.7f, o.y + sy * r * 0.7f + inner.textSize / 3, inner)
            }
        }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1F3F86.toInt(); textSize = (r * 0.08f).coerceIn(9f * density, 15f * density); textAlign = Paint.Align.CENTER; isFakeBoldText = true
        }
        val shown = ((-p.angle % 360f) + 360f) % 360f
        drawContext.canvas.nativeCanvas.drawText("${round(shown).toInt() % 360}°", o.x, o.y - r * 0.3f, label)
    }
}
