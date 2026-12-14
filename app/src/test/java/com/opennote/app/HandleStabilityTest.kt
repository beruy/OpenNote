package com.opennote.app

import org.junit.Assert.assertTrue
import org.junit.Test

/** Dragging any handle back onto itself must leave the shape as it is. */
class HandleStabilityTest {
    private val size = PageSize()

    private fun close(a: ShapeSpec, b: ShapeSpec): Boolean {
        if (b.kind != ShapeKind.POLYGON && (a.kind != b.kind || a.corners != b.corners)) return false
        val pa = a.outline(4f, size); val pb = b.outline(4f, size)
        return pa.size == pb.size && pa.zip(pb).all { (p, q) -> kotlin.math.abs(p.x - q.x) < 2e-3f && kotlin.math.abs(p.y - q.y) < 2e-3f }
    }

    @Test fun everyHandleIsStableInPlace() {
        val failures = mutableListOf<String>()
        ShapeKind.entries.filter { it != ShapeKind.POLYGON }.forEach { kind ->
            listOf(0f, 0.4f).forEach { rotation ->
                val spec = runCatching { ShapeSpec(kind, listOf(InkPoint(0.3f, 0.3f), InkPoint(0.6f, 0.5f)), rotation, 0.5f, 5) }.getOrNull() ?: return@forEach
                spec.handles(4f, size).forEach { h ->
                    val moved = spec.moveHandle(h.index, h.point, 4f, size)
                    if (!close(spec, moved)) failures += "$kind rot=$rotation handle=${h.index} -> ${moved.kind} corners=${moved.corners} detail=${moved.detail}"
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun roundingHandleRoundsOnlyWhenMovedInward() {
        val spec = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(0.3f, 0.3f), InkPoint(0.6f, 0.5f)), 0f, 0.5f, 5)
        val h = spec.handles(4f, size).single { it.index == ROUNDING_HANDLE }.point
        assertTrue(spec.moveHandle(ROUNDING_HANDLE, h, 4f, size).rounding < 0.01f)
        assertTrue(spec.moveHandle(ROUNDING_HANDLE, InkPoint(h.x + 0.05f, h.y + 0.05f), 4f, size).rounding > 0.05f)
    }

    @Test fun starKeepsItsPointsUntilTheHandleTurns() {
        val spec = ShapeSpec(ShapeKind.STAR, listOf(InkPoint(0.4f, 0.4f), InkPoint(0.5f, 0.47f)), 0f, 0.5f, 5)
        val h = spec.handles(4f, size).single { it.index == -1 }.point
        val deeper = spec.moveHandle(-1, InkPoint(0.45f + (h.x - 0.45f) * 0.8f, 0.435f + (h.y - 0.435f) * 0.8f), 4f, size)
        assertTrue(deeper.corners == 5 && deeper.detail < spec.detail)
    }
}
