package com.opennote.app

import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.cos
import kotlin.math.sin

/** Negative edge IDs cannot collide with the protractor's positive IDs. */
internal fun triangleRulerVertices(ruler: RulerState): List<Offset> {
    val half = 240f * ruler.size.coerceIn(RULER_MIN_SIZE, RULER_MAX_SIZE)
    val width=if(ruler.kind==RulerKind.TRIANGLE_60_30) half/kotlin.math.sqrt(3f) else half
    val height=if(ruler.kind==RulerKind.TRIANGLE_30_60) half/kotlin.math.sqrt(3f) else half
    return listOf(Offset(-width, height), Offset(-width, -height), Offset(width, height))
}

internal fun triangleEdge(ruler: RulerState, edge: Int): Pair<Offset, Offset> {
    val vertices = triangleRulerVertices(ruler)
    val i = (-edge - 2).coerceIn(0, 2)
    return vertices[i] to vertices[(i + 1) % 3]
}

private fun onSegment(point: Offset, a: Offset, b: Offset): Offset {
    val ab = b - a
    val t = (((point - a).x * ab.x + (point - a).y * ab.y) /
        (ab.x * ab.x + ab.y * ab.y)).coerceIn(0f, 1f)
    return a + ab * t
}

fun insideTriangleRuler(page: InkPoint, ruler: RulerState, pageSize: PageSize): Boolean {
    val (u, v) = rulerLocal(page, ruler, pageSize)
    val vertices=triangleRulerVertices(ruler)
    val width=-vertices[0].x;val height=vertices[0].y
    return u >= -width && v <= height && v/height >= u/width
}

fun triangleRulerEdgeNear(page: InkPoint, ruler: RulerState, pageSize: PageSize, reach: Float): Int {
    val (u, v) = rulerLocal(page, ruler, pageSize)
    val p = Offset(u, v)
    var best = reach.coerceAtLeast(0f)
    var result = 0
    for (edge in -4..-2) {
        val (a, b) = triangleEdge(ruler, edge)
        val d = (p - onSegment(p, a, b)).getDistance()
        if (d <= best) { best = d; result = edge }
    }
    return result
}

fun projectToTriangleRulerEdge(point: InkPoint, ruler: RulerState, edge: Int, pageSize: PageSize): InkPoint {
    val (u, v) = rulerLocal(InkPoint(point.x * pageSize.width, point.y * pageSize.height), ruler, pageSize)
    val (a, b) = triangleEdge(ruler, edge)
    val p = onSegment(Offset(u, v), a, b)
    val rad = Math.toRadians(ruler.angle.toDouble())
    val c = cos(rad).toFloat(); val s = sin(rad).toFloat()
    return InkPoint(((ruler.x * pageSize.width + p.x * c - p.y * s) / pageSize.width).coerceIn(0f, 1f),
        ((ruler.y * pageSize.height + p.x * s + p.y * c) / pageSize.height).coerceIn(0f, 1f), point.pressure)
}

fun DrawScope.drawTriangleRuler(view: PageViewport, ruler: RulerState, density: Float) {
    val p = view.toScreen(InkPoint(ruler.x * view.pageSize.width, ruler.y * view.pageSize.height))
    val center = Offset(p.x, p.y)
    val vertices = triangleRulerVertices(ruler).map { center + it * view.scale }
    val edgeColor = Color(0xFF3B6FD8)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2A4F9E.toInt(); textSize = 10f * density; textAlign = Paint.Align.CENTER
    }
    rotate(ruler.angle, center) {
        val outline = Path().apply {
            moveTo(vertices[0].x, vertices[0].y)
            vertices.drop(1).forEach { lineTo(it.x, it.y) }; close()
        }
        drawPath(outline, Color(0x2E3B6FD8))
        drawPath(outline, edgeColor, style = Stroke(1.5f * density))
        clipPath(outline) { vertices.indices.forEach { i ->
            val a = vertices[i]; val b = vertices[(i + 1) % 3]
            val length = (b - a).getDistance()
            val along = (b - a) / length
            val normal = Offset(-along.y, along.x)
            val inward = normal
            val mm = UNITS_PER_MM * view.scale
            val step = if (mm >= 4f) 1 else 5
            val count = (length / mm).toInt()
            for (n in 0..count step step) {
                val from = a + along * (n * mm)
                val tick = minOf((if (n % 10 == 0) 13f else if (n % 5 == 0) 9f else 5f) * density, length / 12)
                drawLine(edgeColor, from, from + inward * tick, density)
                val fromEnd = minOf(n * mm, length - n * mm)
                if (n % 10 == 0 && fromEnd > minOf(length / 4, 64 * density) && mm * 10 >= 24 * density) {
                    val label = from + inward * (tick + 10 * density)
                    drawContext.canvas.nativeCanvas.drawText("${n / 10}", label.x, label.y, paint)
                }
            }
        } }
        val corner = vertices[0] + Offset(14 * density, -14 * density)
        drawLine(edgeColor, corner, corner + Offset(0f, -12 * density), density)
        drawLine(edgeColor, corner + Offset(0f, -12 * density), corner + Offset(-12 * density, -12 * density), density)
        drawContext.canvas.nativeCanvas.drawText(if(ruler.kind==RulerKind.TRIANGLE) "45° · 90° · 45°" else "30° · 60° · 90°",
            center.x - 25 * density, center.y + 50 * density, paint)
    }
}
