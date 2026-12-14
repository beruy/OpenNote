package com.opennote.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

private val RuleColor = Color(0xFFC9D6EA)
private val DotColor = Color(0xFFAFBDD2)
private val MarginColor = Color(0xFFF0B8BE)
// Page units: the page is 1000 wide, roughly an A4 sheet at 4.76 units per millimetre.
private const val RULE_SPACING = 34f   // about 7 mm, a common ruled-paper spacing
private const val GRID_SPACING = 24f   // about 5 mm squares
private const val RULE_TOP = 120f
private const val MARGIN_LEFT = 100f

fun DrawScope.drawPageTemplate(template: PageTemplate, view: PageViewport, paper: PaperStyle = PaperStyle()) {
    if (drawPlannerTemplate(template, view, paper)) return
    val ruling = Color(paper.rulingColor)
    val dotsColor = if (paper.rulingColor == 0xFFC9D6EA.toInt()) DotColor else Color(paper.rulingColor)
    val ruleSpacing = RULE_SPACING * paper.spacing
    val gridSpacing = GRID_SPACING * paper.spacing
    val grid = paperSnapGeometry(template, paper, view.pageSize)
    fun x(page: Float) = view.left + page * view.scale
    fun y(page: Float) = view.top + page * view.scale
    val line = maxOf(1f, 0.8f * view.scale) * paper.lineWidth
    fun steps(from: Float, until: Float, step: Float) = generateSequence(from) { it + step }.takeWhile { it < until }
    when (template) {
        PageTemplate.CORNELL -> {
            steps(120f, view.pageSize.height-240f, ruleSpacing).forEach {
                drawLine(ruling, Offset(x(0f),y(it)), Offset(x(view.pageSize.width),y(it)), line)
            }
            drawLine(MarginColor,Offset(x(250f),y(80f)),Offset(x(250f),y(view.pageSize.height-220f)),line)
            drawLine(MarginColor,Offset(x(0f),y(view.pageSize.height-220f)),Offset(x(view.pageSize.width),y(view.pageSize.height-220f)),line)
        }
        PageTemplate.MUSIC -> {
            steps(130f, view.pageSize.height-100f, 150f * paper.spacing).forEach { top ->
                repeat(5) { i -> drawLine(ruling,Offset(x(50f),y(top+i*16f)),Offset(x(view.pageSize.width-50f),y(top+i*16f)),line) }
            }
        }
        PageTemplate.BLANK -> Unit
        PageTemplate.MONTHLY_PLANNER, PageTemplate.WEEKLY_PLANNER, PageTemplate.DAILY_PLANNER,
        PageTemplate.HABIT_TRACKER, PageTemplate.MEAL_PLANNER, PageTemplate.LESSON_PLAN -> Unit
        PageTemplate.LEGAL -> {
            // Legal pad: a ruled page with a double red margin and a heading rule.
            steps(RULE_TOP + ruleSpacing, view.pageSize.height - 40f, ruleSpacing).forEach {
                drawLine(ruling, Offset(x(0f), y(it)), Offset(x(view.pageSize.width), y(it)), line)
            }
            drawLine(MarginColor, Offset(x(0f), y(RULE_TOP)), Offset(x(view.pageSize.width), y(RULE_TOP)), line)
            listOf(120f, 132f).forEach { drawLine(MarginColor, Offset(x(it), y(0f)), Offset(x(it), y(view.pageSize.height)), line) }
        }
        PageTemplate.ENGINEERING -> {
            // Fine grid with a stronger line every fifth square. The grid holds only whole large squares,
            // centred on the page, so it always ends on a strong line with no cut-off squares.
            val geometry = requireNotNull(grid)
            val xs = geometry.xs; val ys = geometry.ys
            xs.forEachIndexed { i, px -> drawLine(ruling.copy(alpha = if (i % 5 == 0) 1f else 0.45f),
                Offset(x(px), y(ys.first())), Offset(x(px), y(ys.last())), if (i % 5 == 0) line * 1.4f else line) }
            ys.forEachIndexed { i, py -> drawLine(ruling.copy(alpha = if (i % 5 == 0) 1f else 0.45f),
                Offset(x(xs.first()), y(py)), Offset(x(xs.last()), y(py)), if (i % 5 == 0) line * 1.4f else line) }
        }
        PageTemplate.CORNELL_B -> {
            // Title strip across the top, a narrow cue column, and ruled notes.
            steps(200f, view.pageSize.height - 40f, ruleSpacing).forEach {
                drawLine(ruling, Offset(x(0f), y(it)), Offset(x(view.pageSize.width), y(it)), line)
            }
            drawLine(MarginColor, Offset(x(0f), y(140f)), Offset(x(view.pageSize.width), y(140f)), line)
            drawLine(MarginColor, Offset(x(300f), y(140f)), Offset(x(300f), y(view.pageSize.height - 40f)), line)
        }
        PageTemplate.MUSIC_LARGE -> {
            steps(150f, view.pageSize.height - 140f, 230f * paper.spacing).forEach { top ->
                repeat(5) { i -> drawLine(ruling, Offset(x(50f), y(top + i * 26f)), Offset(x(view.pageSize.width - 50f), y(top + i * 26f)), line) }
            }
        }
        PageTemplate.TABLATURE -> {
            // Six-line guitar tablature staves.
            steps(140f, view.pageSize.height - 120f, 190f * paper.spacing).forEach { top ->
                repeat(6) { i -> drawLine(ruling, Offset(x(50f), y(top + i * 18f)), Offset(x(view.pageSize.width - 50f), y(top + i * 18f)), line) }
                drawLine(ruling, Offset(x(50f), y(top)), Offset(x(50f), y(top + 90f)), line * 1.5f)
            }
        }
        PageTemplate.HEXAGON -> {
            // Pointy-top honeycomb (chemistry rings, game boards); one path keeps it fast.
            val r = gridSpacing * 1.15f
            val w = kotlin.math.sqrt(3f) * r
            val path = Path()
            var row = 0
            var cy = 0f
            while (cy < view.pageSize.height + r) {
                var cx = if (row % 2 == 0) 0f else w / 2
                while (cx < view.pageSize.width + w) {
                    for (k in 0..6) {
                        val a = Math.toRadians(30.0 + 60.0 * k)
                        val px = x(cx + r * kotlin.math.cos(a).toFloat()); val py = y(cy + r * kotlin.math.sin(a).toFloat())
                        if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    cx += w
                }
                cy += 1.5f * r; row++
            }
            drawPath(path, ruling, style = Stroke(line))
        }
        PageTemplate.ISOMETRIC -> {
            // Lines at 30 and 150 degrees plus verticals, for 3D sketches.
            val geometry = requireNotNull(grid)
            val step = geometry.stepY
            val h = view.pageSize.height; val wPage = view.pageSize.width
            val t = kotlin.math.tan(Math.toRadians(30.0)).toFloat()
            geometry.xs.forEach {
                drawLine(ruling, Offset(x(it), y(0f)), Offset(x(it), y(h)), line)
            }
            val reach = wPage * t
            steps(kotlin.math.floor(-reach / step) * step, h + reach, step).forEach { c ->
                drawLine(ruling, Offset(x(0f), y(c)), Offset(x(wPage), y(c + wPage * t)), line)
                drawLine(ruling, Offset(x(0f), y(c)), Offset(x(wPage), y(c - wPage * t)), line)
            }
        }
        PageTemplate.LINED -> {
            steps(RULE_TOP, view.pageSize.height - 40f, ruleSpacing).forEach {
                drawLine(ruling, Offset(x(0f), y(it)), Offset(x(view.pageSize.width), y(it)), line)
            }
            drawLine(MarginColor, Offset(x(MARGIN_LEFT), y(0f)), Offset(x(MARGIN_LEFT), y(view.pageSize.height)), line)
        }
        PageTemplate.GRID -> {
            requireNotNull(grid).xs.forEach {
                drawLine(ruling, Offset(x(it), y(0f)), Offset(x(it), y(view.pageSize.height)), line)
            }
            requireNotNull(grid).ys.forEach {
                drawLine(ruling, Offset(x(0f), y(it)), Offset(x(view.pageSize.width), y(it)), line)
            }
        }
        PageTemplate.DOTTED -> {
            // One drawPoints call instead of thousands of circles keeps zooming smooth.
            val geometry = requireNotNull(grid)
            val xs = geometry.xs
            val dots = geometry.ys.flatMap { py -> xs.map { px -> Offset(x(px), y(py)) } }
            drawPoints(dots, PointMode.Points, dotsColor, strokeWidth = maxOf(2f, 2.8f * view.scale) * paper.lineWidth, cap = StrokeCap.Round)
        }
    }
}

fun DrawScope.drawPageInk(ink: Ink, view: PageViewport, minimumWidth: Float = 1f,
    straightSegments: Boolean = ink.hasSharpShapeOutline) {
    if (drawMedia(ink, view)) return
    if (ink.tool.isShape && ink.shape?.kind == ShapeKind.FREE_CURVE) {
        val spec = ink.shape
        val first = lineHeadPointCount(spec.effectiveStartHead)
        val last = lineHeadPointCount(spec.effectiveEndHead)
        if (first == 0 && last == 0) {
            // Preserve exactly the original pen's pressure, texture and alpha compositing.
            drawPageInk(ink.copy(tool = InkTool.PEN, shape = null), view, minimumWidth)
            return
        }
        val shaft = ink.points.size - first - last
        val curveAlpha = ink.color ushr 24
        if (curveAlpha == 0 || shaft < 2) return
        if (curveAlpha < 255) drawContext.canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = curveAlpha / 255f })
        try {
            val opaque = ink.copy(color = ink.color or 0xFF000000.toInt())
            drawPageInk(opaque.copy(points = ink.points.take(shaft), tool = InkTool.PEN, shape = null), view, minimumWidth)
            fun headTool(head: LineHead) = if (head in setOf(LineHead.TRIANGLE, LineHead.CIRCLE, LineHead.SQUARE)) InkTool.FILLED_SHAPE else InkTool.SHAPE
            if (first > 0) drawPageInk(opaque.copy(points = ink.points.subList(shaft, shaft + first), shape = null,
                tool = headTool(spec.effectiveStartHead), fillColor = opaque.color, lineStyle = ShapeLineStyle.SOLID), view, minimumWidth)
            if (last > 0) drawPageInk(opaque.copy(points = ink.points.takeLast(last), shape = null,
                tool = headTool(spec.effectiveEndHead), fillColor = opaque.color, lineStyle = ShapeLineStyle.SOLID), view, minimumWidth)
        } finally { if (curveAlpha < 255) drawContext.canvas.restore() }
        return
    }
    val penAlpha = ink.color ushr 24
    val firstPoint = ink.points.firstOrNull()
    if (ink.tool == InkTool.PEN && firstPoint != null && ink.points.size > 1 &&
        ink.points.all { it.x == firstPoint.x && it.y == firstPoint.y }) {
        // Down and up can both contribute samples. A stationary gesture still needs a nib mark.
        drawPageInk(ink.copy(points = listOf(firstPoint)), view, minimumWidth)
        return
    }
    if (ink.tool == InkTool.PEN && penAlpha < 255) {
        if (penAlpha == 0 || ink.points.isEmpty()) return
        // Composite the whole stroke once, including nib, caps and overlapping brush marks.
        val pad = (ink.visualStrokeWidth * view.scale).coerceAtLeast(minimumWidth) / 2 + 2f
        val pageWidth = view.pageSize.width * view.scale
        val pageHeight = view.pageSize.height * view.scale
        val bounds = Rect(
            view.left + ink.points.minOf { it.x } * pageWidth - pad,
            view.top + ink.points.minOf { it.y } * pageHeight - pad,
            view.left + ink.points.maxOf { it.x } * pageWidth + pad,
            view.top + ink.points.maxOf { it.y } * pageHeight + pad
        ).intersect(Rect(Offset.Zero, size))
        if (bounds.isEmpty) return
        drawContext.canvas.saveLayer(bounds, Paint().apply { alpha = penAlpha / 255f })
        try { drawPageInk(ink.copy(color = ink.color or 0xFF000000.toInt()), view, minimumWidth, straightSegments) }
        finally { drawContext.canvas.restore() }
        return
    }
    if (ink.tool.isShape && ink.shape?.kind?.isThreeDimensional == true) {
        if(ink.tool==InkTool.FILLED_SHAPE) {
            val outline=ink.shape.copy(show3dLines=false).outline(ink.width,view.pageSize)
            val fillPath=Path().apply { outline.forEachIndexed { i,p ->
                val screen=view.toScreen(InkPoint(p.x*view.pageSize.width,p.y*view.pageSize.height))
                if(i==0) moveTo(screen.x,screen.y) else lineTo(screen.x,screen.y)
            };close() }
            drawPath(fillPath,Color(ink.fillColor ?: ink.color))
        }
        val color=Color(ink.color)
        val layered=color.alpha<1f
        if(layered) drawContext.canvas.saveLayer(Rect(Offset.Zero,size),Paint().apply { alpha=color.alpha })
        try {
            ink.shape.threeDimensionalContours(view.pageSize).forEach { contour ->
                drawPageInk(ink.copy(points=contour.points,shape=null,tool=InkTool.SHAPE,
                    color=ink.color or 0xFF000000.toInt(),
                    lineStyle=if(contour.hidden && ink.lineStyle==ShapeLineStyle.SOLID) ShapeLineStyle.DASHED else ink.lineStyle),view,minimumWidth)
            }
        } finally { if(layered) drawContext.canvas.restore() }
        return
    }
    if (ink.tool == InkTool.PEN && ink.shape != null) {
        val contours = ink.penShapeContours()
        if (contours.size > 1) {
            contours.forEachIndexed { index, contour ->
                drawPageInk(ink.copy(points = contour, shape = null), view, minimumWidth, straightSegments || index > 0)
            }
            return
        }
        if (ink.fillColor != null && ink.shape.kind.canFill) {
            val fillPath = Path().apply {
                ink.points.forEachIndexed { index, point ->
                    val p = view.toScreen(InkPoint(point.x * view.pageSize.width, point.y * view.pageSize.height))
                    if (index == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
                }
                close()
            }
            drawPath(fillPath, Color(ink.fillColor))
        }
    }
    if (ink.tool == InkTool.PEN && ink.lineStyle != ShapeLineStyle.SOLID) {
        patternedPenStrokes(ink, view.pageSize).forEach {
            drawPageInk(it.copy(shape = null), view, minimumWidth, straightSegments)
        }
        return
    }
    val points = ink.points.map {
        val screen = view.toScreen(InkPoint(it.x * view.pageSize.width, it.y * view.pageSize.height))
        Offset(screen.x, screen.y)
    }
    if (points.isEmpty()) return
    val inkColor = Color(ink.color)
    val width = ink.width * view.scale
    if (drawStudyTape(ink, points, width)) return
    // Quadratic curves through segment midpoints turn the sampled points into a smooth line.
    fun path() = Path().apply {
        moveTo(points.first().x, points.first().y)
        if (straightSegments) {
            points.forEachIndexed { index, point ->
                if (ink.startsContour(index)) moveTo(point.x, point.y) else lineTo(point.x, point.y)
            }
            return@apply
        }
        for (i in 1 until points.lastIndex) {
            val mid = (points[i] + points[i + 1]) / 2f
            quadraticTo(points[i].x, points[i].y, mid.x, mid.y)
        }
        lineTo(points.last().x, points.last().y)
    }
    if (ink.tool.isShape) {
        // Shapes keep their corners, so their points are joined with straight lines, not curves.
        if (points.size == 1) {
            drawCircle(inkColor, width.coerceAtLeast(minimumWidth) / 2, points.first())
            return
        }
        val outline = Path().apply {
            moveTo(points.first().x, points.first().y)
            points.forEachIndexed { index, point ->
                if (ink.startsContour(index)) moveTo(point.x, point.y) else lineTo(point.x, point.y)
            }
        }
        if (ink.tool == InkTool.FILLED_SHAPE && points.size > 2)
            drawPath(outline, ink.fillColor?.let { Color(it) } ?: inkColor.copy(alpha = 0.22f))
        val w = width.coerceAtLeast(minimumWidth)
        val stroke = Stroke(w, cap = if (ink.shape?.squareCaps == true) StrokeCap.Square else StrokeCap.Round, join = StrokeJoin.Round)
        if (ink.lineStyle == ShapeLineStyle.SOLID) drawPath(outline, inkColor, style = stroke)
        else {
        // Composite translucent runs once, so overlapping round caps retain the chosen opacity.
        val layered = inkColor.alpha < 1f
        if (layered) drawContext.canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = inkColor.alpha })
        val dashColor = inkColor.copy(alpha = 1f)
        try { shapeDashRuns(ink, view.pageSize).forEach { run ->
            val part = run.points.map { point ->
                val screen = view.toScreen(InkPoint(point.x * view.pageSize.width, point.y * view.pageSize.height))
                Offset(screen.x, screen.y)
            }
            if (part.isNotEmpty()) {
                if (run.dot || part.size == 1) {
                    val center = (part.first() + part.last()) / 2f
                    if (ink.shape?.squareCaps == true) drawRect(dashColor, center - Offset(w / 2, w / 2), Size(w, w))
                    else drawCircle(dashColor, w / 2, center)
                } else drawPath(Path().apply {
                    moveTo(part.first().x, part.first().y)
                    part.drop(1).forEach { lineTo(it.x, it.y) }
                }, dashColor, style = stroke)
            }
        } } finally { if (layered) drawContext.canvas.restore() }
        }
        ink.shape?.takeIf { it.customHeads }?.let { spec ->
            val first = lineHeadPointCount(spec.effectiveStartHead)
            val last = lineHeadPointCount(spec.effectiveEndHead)
            fun fillHead(head: LineHead, start: Int, count: Int) {
                if (head !in setOf(LineHead.TRIANGLE, LineHead.CIRCLE, LineHead.SQUARE) || count < 3 || start < 0) return
                val headPath = Path().apply {
                    val part = points.subList(start, start + count)
                    moveTo(part.first().x, part.first().y)
                    part.drop(1).forEach { lineTo(it.x, it.y) }; close()
                }
                drawPath(headPath, inkColor)
            }
            fillHead(spec.effectiveStartHead, points.size - first - last, first)
            fillHead(spec.effectiveEndHead, points.size - last, last)
        }
        return
    }
    if (ink.tool == InkTool.HIGHLIGHTER) {
        // Multiply keeps underlying ink readable; one path avoids darker overlaps within a stroke.
        if (points.size == 1) {
            if (ink.highlighterSquareTip) drawRect(inkColor, points.first() - Offset(width / 2, width / 2),
                androidx.compose.ui.geometry.Size(width, width), blendMode = BlendMode.Multiply)
            else drawCircle(inkColor, width / 2, points.first(), blendMode = BlendMode.Multiply)
        }
        else drawPath(if (ink.shape != null) Path().apply {
            // A recognized highlighter shape keeps its sharp corners.
            moveTo(points.first().x, points.first().y)
            points.forEachIndexed { index, point ->
                if (ink.startsContour(index)) moveTo(point.x, point.y) else lineTo(point.x, point.y)
            }
        } else path(), inkColor, blendMode = BlendMode.Multiply,
            style = Stroke(width, cap = if (ink.highlighterSquareTip) StrokeCap.Square else StrokeCap.Round, join = StrokeJoin.Round))
        return
    }
    if (drawCreativeBrush(ink, view, points, path(), width)) return
    when (ink.penStyle) {
        PenStyle.CALLIGRAPHY -> { drawCalligraphy(ink, points, inkColor, width, minimumWidth); return }
        PenStyle.BALL -> {
            val ballWidth = (width * 0.85f).coerceAtLeast(minimumWidth)
            if (points.size == 1) drawCircle(inkColor, ballWidth / 2, points.first())
            else drawPath(path(), inkColor, style = Stroke(ballWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
            return
        }
        PenStyle.PENCIL -> {
            // Graphite: a lighter core with a dashed, darker grain on top.
            val w = width.coerceAtLeast(minimumWidth)
            if (points.size == 1) { drawCircle(inkColor.copy(alpha = inkColor.alpha * 0.7f), w / 2, points.first()); return }
            drawPath(path(), inkColor.copy(alpha = inkColor.alpha * 0.55f), style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path(), inkColor.copy(alpha = inkColor.alpha * 0.45f), style = Stroke(w * 0.55f, cap = StrokeCap.Round, join = StrokeJoin.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(w * 0.35f + 0.5f, w * 0.6f + 0.5f))))
            return
        }
        else -> Unit
    }
    // Fountain and brush: a filled ribbon whose width varies along the stroke.
    val page = ink.points.map { InkPoint(it.x * view.pageSize.width, it.y * view.pageSize.height, it.pressure) }
    val widths = penWidthProfile(ink.penStyle, page, ink.width).map { (it * view.scale).coerceAtLeast(minimumWidth) }
    drawRibbon(points, widths, inkColor, rounded = ink.penStyle != PenStyle.BRUSH)
}

/** Fills the band around [points] whose full width at each point is [widths] (screen pixels). */
internal fun ribbonTangents(points: List<Offset>): List<Offset> {
    var previous = Offset(1f, 0f)
    return points.indices.map { i ->
        val delta = points[minOf(points.lastIndex, i + 2)] - points[maxOf(0, i - 2)]
        val length = kotlin.math.hypot(delta.x, delta.y)
        if (length >= 1e-3f) previous = delta / length
        previous
    }
}

/** Sharp turns measured over half the local stroke width on either side, in screen pixels. */
internal fun ribbonJoinIndices(points: List<Offset>, widths: List<Float>): List<Int> {
    if (points.size < 3) return emptyList()
    val arc = DoubleArray(points.size)
    for (i in 1 until points.size) arc[i] = arc[i - 1] + (points[i] - points[i - 1]).getDistance()
    fun at(distance: Double): Offset {
        if (distance <= 0.0) return points.first()
        if (distance >= arc.last()) return points.last()
        val found = arc.binarySearch(distance)
        if (found >= 0) return points[found]
        val end = -found - 1
        val fraction = ((distance - arc[end - 1]) / (arc[end] - arc[end - 1])).toFloat()
        return points[end - 1] + (points[end] - points[end - 1]) * fraction
    }
    return (1 until points.lastIndex).filter { i ->
        val half = widths[i] / 2.0
        val before = points[i] - at(arc[i] - half)
        val after = at(arc[i] + half) - points[i]
        val lengths = before.getDistance() * after.getDistance()
        lengths > 1e-6f && (before.x * after.x + before.y * after.y) / lengths < 0.5f
    }
}

private fun DrawScope.drawRibbon(points: List<Offset>, widths: List<Float>, color: Color, rounded: Boolean) {
    val n = points.size
    if (n == 1) { drawCircle(color, widths[0] / 2, points[0]); return }
    val left = ArrayList<Offset>(n); val right = ArrayList<Offset>(n)
    val tangents = ribbonTangents(points)
    for (i in 0 until n) {
        // A tangent over a few neighbours keeps the edges smooth on jittery input.
        val tx = tangents[i].x; val ty = tangents[i].y
        val half = widths[i] / 2
        left += Offset(points[i].x - ty * half, points[i].y + tx * half)
        right += Offset(points[i].x + ty * half, points[i].y - tx * half)
    }
    val band = Path().apply {
        moveTo(left[0].x, left[0].y)
        for (i in 1 until n) lineTo(left[i].x, left[i].y)
        for (i in n - 1 downTo 0) lineTo(right[i].x, right[i].y)
        close()
    }
    drawPath(band, color)
    if (rounded) {
        drawCircle(color, widths.first() / 2, points.first())
        drawCircle(color, widths.last() / 2, points.last())
        for (i in ribbonJoinIndices(points, widths)) drawCircle(color, widths[i] / 2, points[i])
    }
}

/**
 * A flat nib swept along the stroke: every segment fills the quadrilateral between the nib's
 * two positions, so strokes along the nib are hairlines and strokes across it are broad, with
 * sharp chisel ends. The nib's length follows pressure.
 */
private fun DrawScope.drawCalligraphy(ink: Ink, points: List<Offset>, color: Color, width: Float, minimumWidth: Float) {
    // The nib runs from bottom-left to top-right (45 degrees) on screen, as on the page.
    val nx = 0.7071f; val ny = -0.7071f
    fun nib(i: Int): Offset {
        val half = (width * (0.55f + 0.45f * ink.points[i].pressure.coerceIn(0f, 1f))).coerceAtLeast(minimumWidth) / 2
        return Offset(nx * half, ny * half)
    }
    val hairline = (width * 0.08f).coerceAtLeast(minimumWidth)
    if (points.size == 1) {
        val h = nib(0)
        val across = Offset(-ny, nx) * (width * 0.25f).coerceAtLeast(minimumWidth) / 2f
        drawPath(Path().apply {
            val corners = listOf(points[0] - h - across, points[0] + h - across, points[0] + h + across, points[0] - h + across)
            moveTo(corners[0].x, corners[0].y)
            corners.drop(1).forEach { lineTo(it.x, it.y) }
            close()
        }, color)
        return
    }
    val path = Path()
    for (i in 1 until points.size) {
        val a = points[i - 1]; val b = points[i]
        val ha = nib(i - 1); val hb = nib(i)
        val quad = listOf(a + ha, b + hb, b - hb, a - ha)
        // Same winding for every quad, so overlapping quads never cancel into holes.
        val area = quad.indices.sumOf { k -> val p = quad[k]; val q = quad[(k + 1) % 4]; (p.x * q.y - q.x * p.y).toDouble() }
        val ordered = if (area < 0) quad.reversed() else quad
        path.moveTo(ordered[0].x, ordered[0].y)
        for (k in 1..3) path.lineTo(ordered[k].x, ordered[k].y)
        path.close()
    }
    drawPath(path, color)
    // A thin line keeps hairline strokes (exactly along the nib) visible.
    drawPath(Path().apply {
        moveTo(points.first().x, points.first().y)
        points.drop(1).forEach { lineTo(it.x, it.y) }
    }, color, style = Stroke(hairline))
}

/**
 * Where a grid of whole [group]-square blocks starts along a page side of [length], and how many small
 * squares it spans: as many blocks as fit inside [margin] on both ends, centred in the space left over.
 */
internal fun wholeGrid(length: Float, margin: Float, step: Float, group: Int): Pair<Float, Int> {
    val blocks = ((length - 2 * margin) / (step * group) + 1e-3f).toInt().coerceAtLeast(1)
    val squares = blocks * group
    return (length - squares * step) / 2 to squares
}
