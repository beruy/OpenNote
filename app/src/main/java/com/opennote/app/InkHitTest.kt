package com.opennote.app

import kotlin.math.min

/** Tests the entire swept eraser segment, including between sparse pointer events. */
fun Ink.hitByEraser(from: InkPoint, to: InkPoint, canvasWidth: Float, canvasHeight: Float, radius: Float): Boolean {
    if (points.isEmpty() || locked) return false
    if (tool.isShape && shape?.kind?.isThreeDimensional == true) {
        if(tool==InkTool.FILLED_SHAPE && copy(points=shape.copy(show3dLines=false).outline(width,PageSize(canvasWidth,canvasHeight)),
                shape=null).hitByEraser(from,to,canvasWidth,canvasHeight,radius)) return true
        return shape.threeDimensionalContours(PageSize(canvasWidth,canvasHeight)).any {
            copy(points=it.points,shape=null,tool=InkTool.SHAPE).hitByEraser(from,to,canvasWidth,canvasHeight,radius)
        }
    }
    if (tool == InkTool.TEXT || tool == InkTool.IMAGE || tool == InkTool.AUDIO || tool == InkTool.TABLE || tool == InkTool.STICKY || tool == InkTool.VIDEO) {
        val area = points.map { InkPoint(it.x * canvasWidth, it.y * canvasHeight) }
        if (insidePolygon(from, area) || insidePolygon(to, area)) return true
    }
    if (tool == InkTool.HIGHLIGHTER && highlighterSquareTip && !isStudyTape) {
        val r2 = radius * radius
        if (squareHighlighterTips(canvasWidth,canvasHeight).any { polygon ->
            insidePolygon(from,polygon) || insidePolygon(to,polygon) ||
                polygon.indices.any { i -> segmentDistanceSquared(from,to,polygon[i],polygon[(i+1)%polygon.size]) <= r2 }
        }) return true
    }
    val threshold = (radius + visualStrokeWidth / 2).let { it * it }
    fun pixel(p: InkPoint) = InkPoint(p.x * canvasWidth, p.y * canvasHeight)
    var previous = pixel(points.first())
    if (segmentDistanceSquared(from, to, previous, previous) <= threshold) return true
    for (index in 1 until points.size) {
        val next = pixel(points[index])
        if (!startsContour(index) && segmentDistanceSquared(from, to, previous, next) <= threshold) return true
        previous = next
    }
    // A filled shape is also hit anywhere inside its area, not only on its border.
    if ((tool == InkTool.FILLED_SHAPE || isAreaTape) && points.size > 2) {
        val area = points.map(::pixel)
        if (insidePolygon(from, area) || insidePolygon(to, area)) return true
    }
    return false
}

/** Cap corners extend beyond a round endpoint's hit radius. Include them in whole-stroke erasing. */
internal fun Ink.squareHighlighterTips(pageWidth: Float, pageHeight: Float): List<List<InkPoint>> {
    val half = width / 2
    fun pixel(p: InkPoint) = InkPoint(p.x*pageWidth,p.y*pageHeight)
    val contours = mutableListOf<MutableList<InkPoint>>()
    points.forEachIndexed { index,p ->
        if (index == 0 || startsContour(index)) contours += mutableListOf<InkPoint>()
        contours.last().add(pixel(p))
    }
    return contours.flatMap { contour ->
        if (contour.size == 1) {
            val p = contour.first()
            listOf(listOf(InkPoint(p.x-half,p.y-half),InkPoint(p.x+half,p.y-half),
                InkPoint(p.x+half,p.y+half),InkPoint(p.x-half,p.y+half)))
        } else listOf(true,false).map { start ->
            val p = if (start) contour.first() else contour.last()
            val neighbour = (if (start) contour.drop(1) else contour.dropLast(1).asReversed())
                .firstOrNull { it.x != p.x || it.y != p.y } ?: p.copy(x=p.x+1)
            val length = kotlin.math.hypot(p.x-neighbour.x,p.y-neighbour.y)
            val dx = (p.x-neighbour.x)/length*half;val dy = (p.y-neighbour.y)/length*half
            listOf(InkPoint(p.x-dy,p.y+dx),InkPoint(p.x+dy,p.y-dx),
                InkPoint(p.x+dx+dy,p.y+dy-dx),InkPoint(p.x+dx-dy,p.y+dy+dx))
        }
    }
}

private fun segmentDistanceSquared(a: InkPoint, b: InkPoint, c: InkPoint, d: InkPoint): Float {
    val rx = b.x - a.x
    val ry = b.y - a.y
    val sx = d.x - c.x
    val sy = d.y - c.y
    val cross = rx * sy - ry * sx
    if (cross != 0f) {
        val t = ((c.x - a.x) * sy - (c.y - a.y) * sx) / cross
        val u = ((c.x - a.x) * ry - (c.y - a.y) * rx) / cross
        if (t in 0f..1f && u in 0f..1f) return 0f
    }
    return min(min(pointDistanceSquared(a, c, d), pointDistanceSquared(b, c, d)),
        min(pointDistanceSquared(c, a, b), pointDistanceSquared(d, a, b)))
}

private fun pointDistanceSquared(p: InkPoint, a: InkPoint, b: InkPoint): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val length = dx * dx + dy * dy
    val t = if (length == 0f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / length).coerceIn(0f, 1f)
    val x = p.x - a.x - t * dx
    val y = p.y - a.y - t * dy
    return x * x + y * y
}
