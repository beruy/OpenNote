package com.opennote.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType

/** Tracks short stationary touch clusters without claiming the underlying pinch or pan. */
internal class CanvasDoubleTap {
    data class Tap(val fingers: Int, val position: Offset, val endedAt: Long)

    private val starts = mutableMapOf<PointerId, Offset>()
    private var startedAt = 0L
    private var simultaneous = 0
    private var moved = false
    private var previous: Tap? = null

    fun reset() {
        clearCluster()
        previous = null
    }

    private fun clearCluster() {
        starts.clear()
        simultaneous = 0
        moved = false
    }

    fun update(changes: List<PointerInputChange>, slop: Float, minimumGap: Long, maximumGap: Long,
        contains: (Offset) -> Boolean): Tap? {
        val touches = changes.filter { it.type == PointerType.Touch && (it.pressed || it.previousPressed) }
        if (touches.isEmpty()) return null
        for (touch in touches) {
            if (touch.pressed && !touch.previousPressed) {
                if (starts.isEmpty()) startedAt = touch.uptimeMillis
                starts[touch.id] = touch.position
                if (!contains(touch.position)) moved = true
            }
            val start = starts[touch.id]
            if (start == null || (touch.position - start).getDistance() > slop) moved = true
        }
        val pressed = touches.count { it.pressed }
        simultaneous = maxOf(simultaneous, pressed)
        if (pressed != 0) return null
        val endedAt = touches.maxOf { it.uptimeMillis }
        val old = previous
        val current = if (!moved && starts.size in 1..3 && starts.size == simultaneous && endedAt - startedAt <= 250L)
            Tap(starts.size, starts.values.reduce { a, b -> a + b } / starts.size.toFloat(), endedAt) else null
        val doubleTap = current != null && old != null && current.fingers == old.fingers &&
            startedAt - old.endedAt in minimumGap..maximumGap && (old.position - current.position).getDistance() <= 4 * slop
        previous = if (doubleTap) null else current
        clearCluster()
        return current.takeIf { doubleTap }
    }
}
