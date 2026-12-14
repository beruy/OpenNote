package com.opennote.app

import kotlin.math.hypot
import kotlin.math.pow

/**
 * How a pen stroke is drawn. New styles are appended so stored ordinals stay valid.
 * - [NATURAL]: a fountain pen; pressure and speed shape the line and the ends taper slightly.
 * - [BALL]: constant width, like a ballpoint.
 * - [CALLIGRAPHY]: a flat nib held at 45 degrees; width depends on stroke direction.
 * - [BRUSH]: a soft brush; strongly pressure-dependent with long tapered ends.
 * - [PENCIL]: thin, grainy graphite.
 * [widthScale] makes a style's ink wider or narrower than the chosen thickness.
 */
enum class PenStyle(val label: String, val widthScale: Float = 1f) {
    NATURAL("Fountain"), BALL("Ball"), CALLIGRAPHY("Calligraphy", 1.4f), BRUSH("Brush", 1.8f), PENCIL("Pencil", 0.7f),
    DOTS("Dots"), CROSS("Cross"), LEAVES("Leaves", 1.5f), GLOW("Glow"),
    WATERCOLOR("Watercolor", 2f), OIL("Oil", 1.8f), COMICS("Comics", 1.3f),
    SCRATCHES("Scratches", 1.5f), SPILL("Spill", 1.5f)
}

/** The Creative Brush gallery includes graphite Pencil as a texture, along with the other brushes. */
val PenStyle.isBrush: Boolean get() = this !in setOf(PenStyle.NATURAL, PenStyle.BALL, PenStyle.CALLIGRAPHY)
val PenStyle.maxDrawingWidth: Float get() = if (isBrush) 30f else 10f
val PenStyle.isDecorative: Boolean get() = when (this) {
    PenStyle.NATURAL, PenStyle.BALL, PenStyle.CALLIGRAPHY, PenStyle.BRUSH, PenStyle.PENCIL -> false
    PenStyle.DOTS, PenStyle.CROSS, PenStyle.LEAVES, PenStyle.GLOW, PenStyle.WATERCOLOR,
    PenStyle.OIL, PenStyle.COMICS, PenStyle.SCRATCHES, PenStyle.SPILL -> true
}
internal val PenStyle.usesPressure: Boolean get() = when (this) {
    PenStyle.BALL, PenStyle.PENCIL, PenStyle.GLOW, PenStyle.COMICS, PenStyle.SPILL -> false
    else -> true
}
fun drawingStyles(brush: Boolean): List<PenStyle> = PenStyle.entries.filter { it.isBrush == brush }

/** Ramp from [minimum] at a stroke end to 1 over [length] page units. */
private fun taper(distanceFromEnd: Float, length: Float, minimum: Float): Float =
    if (length <= 0f) 1f else (minimum + (1f - minimum) * (distanceFromEnd / length)).coerceIn(minimum, 1f)

/**
 * Full stroke width (page units) at each point of a fountain or brush stroke, from pressure,
 * drawing speed (spacing of samples) and distance to the stroke's ends. [base] is the ink width.
 * Never wider than [base], so the eraser's reach always covers the visible ink.
 */
fun penWidthProfile(style: PenStyle, points: List<InkPoint>, base: Float): FloatArray {
    val n = points.size
    if (n == 0) return FloatArray(0)
    val along = FloatArray(n)
    for (i in 1 until n) along[i] = along[i - 1] + hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
    val total = along[n - 1]
    val raw = FloatArray(n) { i ->
        val p = points[i].pressure.coerceIn(0f, 1f)
        val fromEnd = minOf(along[i], total - along[i])
        when (style) {
            PenStyle.BRUSH -> base * (0.12f + 0.88f * p.toDouble().pow(1.3).toFloat()) *
                taper(fromEnd, minOf(total * 0.2f, base * 6f), 0.05f)
            else -> {
                // Faster pen movement leaves wider gaps between samples and a thinner line.
                val gap = if (i == 0) along.getOrElse(1) { 0f } else along[i] - along[i - 1]
                val speed = (1.1f - 0.18f * gap / base.coerceAtLeast(0.1f)).coerceIn(0.6f, 1f)
                base * (0.25f + 0.75f * p.toDouble().pow(0.9).toFloat()) * speed *
                    taper(fromEnd, minOf(total * 0.12f, base * 3.5f), 0.3f)
            }
        }
    }
    // A short moving average removes width jitter from noisy pressure samples.
    return FloatArray(n) { i ->
        val from = maxOf(0, i - 2); val to = minOf(n - 1, i + 2)
        var sum = 0f
        for (j in from..to) sum += raw[j]
        (sum / (to - from + 1)).coerceAtMost(base)
    }
}

/** Pressure sensitivity is stored as 0..1; at 0 every sample is drawn at full pressure. */
const val DEFAULT_PRESSURE_SENSITIVITY = 1f
/** Stabilization levels; 0 turns smoothing off. */
const val MAX_STABILIZATION = 10


/**
 * Scales how strongly stylus [pressure] (0..1) affects stroke width. [sensitivity] 1 keeps the
 * raw value, 0 always returns 1 so the stroke has a constant width.
 */
fun adjustPressure(pressure: Float, sensitivity: Float): Float {
    val s = sensitivity.coerceIn(0f, 1f)
    return (1f - s * (1f - pressure.coerceIn(0f, 1f))).coerceIn(0f, 1f)
}


/**
 * Smooths a finished stroke with a centered moving average whose window grows with [level]
 * (0..[MAX_STABILIZATION]). The first and last points stay where the pen touched down and lifted,
 * and the window shrinks near the ends so the stroke is not shortened.
 */
fun stabilizeStroke(points: List<InkPoint>, level: Int): List<InkPoint> {
    val radius = level.coerceIn(0, MAX_STABILIZATION)
    if (radius == 0 || points.size < 3) return points
    // The centered window moves only forwards, including where it shrinks at either end.
    // Reuse its sums instead of scanning up to 21 neighbours again for every live point.
    var from = 0
    var to = 0
    var x = points[0].x.toDouble()
    var y = points[0].y.toDouble()
    return List(points.size) { i ->
        val r = minOf(radius, i, points.lastIndex - i)
        while (to < i + r) {
            to++
            x += points[to].x
            y += points[to].y
        }
        while (from < i - r) {
            x -= points[from].x
            y -= points[from].y
            from++
        }
        if (r == 0) points[i] else {
            val n = 2 * r + 1
            // Smoothing can only move points inside the page, since it averages page points.
            InkPoint((x / n).toFloat().coerceIn(0f, 1f), (y / n).toFloat().coerceIn(0f, 1f), points[i].pressure)
        }
    }
}
