package com.opennote.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sqrt

/** Fits de-duplicated physical page points, never the anisotropic normalized coordinates. */
internal fun recognizeCircularArc(points: List<InkPoint>, diagonal: Float, snap: SnapOptions,
    pageSize: PageSize, lenient: Boolean): ShapeSpec? {
    if (points.size < 5 || (!lenient && diagonal < AUTO_SHAPE_MIN_SIZE)) return null
    // Center and scale the Kasa least-squares system to avoid cancellation far from the origin.
    val mx = points.sumOf { it.x.toDouble() } / points.size
    val my = points.sumOf { it.y.toDouble() } / points.size
    val local = points.map { (it.x - mx) / diagonal to (it.y - my) / diagonal }
    var xx = 0.0; var xy = 0.0; var yy = 0.0; var xq = 0.0; var yq = 0.0
    for ((x, y) in local) {
        val q = x * x + y * y
        xx += x * x; xy += x * y; yy += y * y; xq += x * q; yq += y * q
    }
    val determinant = xx * yy - xy * xy
    if (determinant <= 1e-10 * (xx + yy) * (xx + yy)) return null
    var cx = (xq * yy - yq * xy) / (2 * determinant)
    var cy = (yq * xx - xq * xy) / (2 * determinant)
    var radius = local.sumOf { (x, y) -> hypot(x - cx, y - cy) } / local.size
    // Refine radial distance: algebraic fitting alone underestimates noisy short-arc radii.
    repeat(12) {
        val normal = Array(3) { DoubleArray(4) }
        for ((x, y) in local) {
            val distance = hypot(x - cx, y - cy)
            if (distance <= 1e-10) return null
            val row = doubleArrayOf((x - cx) / distance, (y - cy) / distance, 1.0)
            for (i in 0..2) {
                for (j in 0..2) normal[i][j] += row[i] * row[j]
                normal[i][3] += row[i] * (distance - radius)
            }
        }
        val delta = solveCircleSystem(normal) ?: return null
        cx += delta[0]; cy += delta[1]; radius += delta[2]
        if (!cx.isFinite() || !cy.isFinite() || !radius.isFinite() || radius <= 0) return null
    }
    val error = sqrt(local.sumOf { (x, y) ->
        val residual = hypot(x - cx, y - cy) - radius
        residual * residual
    } / local.size) / radius
    if (error > if (lenient) 0.06 else 0.03) return null

    val angles = local.map { (x, y) -> atan2(y - cy, x - cx) }
    var sweep = 0.0
    var travel = 0.0
    for (i in 1 until angles.size) {
        val delta = atan2(kotlin.math.sin(angles[i] - angles[i - 1]), kotlin.math.cos(angles[i] - angles[i - 1]))
        sweep += delta
        travel += abs(delta)
    }
    // Retracing and multiple turns are not a single editable circular arc.
    if (travel > abs(sweep) * 1.1) return null
    var degrees = Math.toDegrees(abs(sweep))
    if (degrees < (if (lenient) 25.0 else 45.0) - 0.01 || degrees > 330.01) return null
    var start = if (sweep >= 0) angles.first() else angles.last()
    if (snap.angle) {
        fun snapped(value: Double): Double {
            val target = round(value / 15.0) * 15.0
            return if (abs(value - target) <= 4.0001) target else value
        }
        start = Math.toRadians(snapped(Math.toDegrees(start)))
        degrees = snapped(degrees)
    }
    val x = mx + cx * diagonal
    val y = my + cy * diagonal
    val r = radius * diagonal
    return ShapeSpec(ShapeKind.OPEN_ARC, listOf(
        pageSize.control(InkPoint((x - r).toFloat(), (y - r).toFloat())),
        pageSize.control(InkPoint((x + r).toFloat(), (y + r).toFloat()))),
        rotation = ((start % (2 * PI) + 2 * PI) % (2 * PI)).toFloat(), detail = (degrees / 360).toFloat())
}

/** Pivoted elimination for the small radial least-squares refinement. */
private fun solveCircleSystem(matrix: Array<DoubleArray>): DoubleArray? {
    for (column in 0..2) {
        val pivot = (column..2).maxBy { abs(matrix[it][column]) }
        if (abs(matrix[pivot][column]) < 1e-10) return null
        val swap = matrix[column]; matrix[column] = matrix[pivot]; matrix[pivot] = swap
        val divisor = matrix[column][column]
        for (j in column..3) matrix[column][j] /= divisor
        for (i in 0..2) if (i != column) {
            val factor = matrix[i][column]
            for (j in column..3) matrix[i][j] -= factor * matrix[column][j]
        }
    }
    return DoubleArray(3) { matrix[it][3] }
}
