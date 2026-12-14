package com.opennote.app

import kotlin.math.hypot

fun lineStyleIntervals(style: ShapeLineStyle, width: Float): FloatArray? {
    val w = width.coerceAtLeast(0.1f)
    return when (style) {
        ShapeLineStyle.SOLID -> null
        ShapeLineStyle.DOTTED -> floatArrayOf(0.1f * w, 2.5f * w)
        ShapeLineStyle.DASHED -> floatArrayOf(5f * w, 3f * w)
        ShapeLineStyle.DASH_DOT -> floatArrayOf(5f * w, 3f * w, 0.1f * w, 3f * w)
        ShapeLineStyle.SHORT_DASH -> floatArrayOf(2f * w, 2f * w)
        ShapeLineStyle.MIXED_DASH -> floatArrayOf(6f * w, 2f * w, 2f * w, 2f * w)
    }
}

/** Split in physical page units, preserving pressure and phase across sample boundaries. */
fun patternedPenStrokes(ink: Ink, page: PageSize): List<Ink> {
    val intervals = lineStyleIntervals(ink.lineStyle, ink.width) ?: return listOf(ink)
    if (ink.points.size <= 1) return listOf(ink.copy(lineStyle = ShapeLineStyle.SOLID))
    val result = mutableListOf<Ink>()
    var run = mutableListOf<InkPoint>()
    var phase = 0; var remaining = intervals[0]
    fun flush() {
        if (run.isNotEmpty()) result += ink.copy(points = run.toList(), lineStyle = ShapeLineStyle.SOLID)
        run = mutableListOf()
    }
    ink.points.zipWithNext().forEach { (a, b) ->
        val length = hypot((b.x - a.x) * page.width, (b.y - a.y) * page.height)
        if (length < 0.00001f) return@forEach
        fun at(distance: Float): InkPoint {
            val t = (distance / length).coerceIn(0f, 1f)
            return InkPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.pressure + (b.pressure - a.pressure) * t)
        }
        var traversed = 0f
        while (traversed < length - 0.00001f && result.size < 10000) {
            val step = minOf(remaining, length - traversed)
            if (phase % 2 == 0) {
                if (run.isEmpty()) run += at(traversed)
                run += at(traversed + step)
            }
            traversed += step; remaining -= step
            if (remaining < 0.00001f) {
                if (phase % 2 == 0) flush()
                phase = (phase + 1) % intervals.size
                remaining = intervals[phase]
            }
        }
    }
    flush()
    return result.ifEmpty { listOf(ink.copy(points = ink.points.take(1), lineStyle = ShapeLineStyle.SOLID)) }
}

fun decodePenPreset(encoded: String): PenPreset? = runCatching {
    val parts = encoded.split(',')
    require(parts.size in 3..4 || parts.size == 6)
    val style = PenStyle.entries[parts[2].toInt()]
    val width = parts[1].toFloat()
    require(width in 1f..style.maxDrawingWidth)
    val lineStyle = parts.getOrNull(3)?.let { ShapeLineStyle.entries[it.toInt()] } ?: ShapeLineStyle.SOLID
    val pressure = parts.getOrNull(4)?.takeIf { it.isNotEmpty() }?.toFloat()
    val stabilization = parts.getOrNull(5)?.takeIf { it.isNotEmpty() }?.toInt()
    require(pressure == null || pressure in 0f..1f)
    require(stabilization == null || stabilization in 0..MAX_STABILIZATION)
    PenPreset(parts[0].toInt(), width, style, lineStyle, pressure, stabilization)
}.getOrNull()

fun encodePenPreset(preset: PenPreset): String {
    val appearance = "${preset.color},${preset.width},${preset.style.ordinal},${preset.lineStyle.ordinal}"
    if (preset.pressureSensitivity == null && preset.stabilization == null) return appearance
    return "$appearance,${preset.pressureSensitivity ?: ""},${preset.stabilization ?: ""}"
}

internal fun boundedPenPresets(presets: List<PenPreset>): List<PenPreset> {
    var pens = 0
    var brushes = 0
    return presets.filter { if (it.style.isBrush) ++brushes <= 8 else ++pens <= 8 }
}
