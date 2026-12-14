package com.opennote.app

data class ShapePointSnap(val point: InkPoint, val guideX: Float? = null, val guideY: Float? = null,
    val alignmentX: AlignmentGuide? = null, val alignmentY: AlignmentGuide? = null)

/** Uses the shared vertex, paper, object, page priority; thresholds are zoom-aware normalized distances. */
fun snapShapePoint(point: InkPoint, strokes: List<Ink>, excluded: Set<Int>, thresholdX: Float, thresholdY: Float,
    pageSize: PageSize = PageSize(), enabled: Boolean = true, paper: PaperSnapGeometry? = null): ShapePointSnap {
    if (!enabled) return ShapePointSnap(point)
    val snap = alignToTargets(listOf(point), null, strokes, excluded, thresholdX, thresholdY, pageSize, paper)
    return ShapePointSnap(point.copy(x = point.x + snap.dx, y = point.y + snap.dy),
        snap.x?.coordinate, snap.y?.coordinate, snap.x, snap.y)
}
