package com.opennote.app

import kotlin.math.abs

/** A very narrow initial span must not amplify a small finger movement into a large zoom step. */
internal fun pinchFactor(previousSpan: Float, span: Float, minimumSpan: Float): Float {
    if (!previousSpan.isFinite() || !span.isFinite()) return 1f
    val floor = minimumSpan.coerceAtLeast(1f)
    return span.coerceAtLeast(floor) / previousSpan.coerceAtLeast(floor)
}

/** Swipe up to the next page, down to the previous page; zoomed gestures only pan. */
fun verticalPageSwipeStep(dx: Float, dy: Float, height: Float, startedAtFit: Boolean, zoom: Float, pinch: Float,
    density: Float = 1f): Int {
    if (height <= 0f || !startedAtFit || zoom > 1.05f || abs(pinch - 1f) > 0.08f) return 0
    if (abs(dy) <= minOf(height * 0.18f, 96f * density) || abs(dy) <= 1.5f * abs(dx)) return 0
    return if (dy < 0f) 1 else -1
}

/** Ignore small finger-spacing jitter at fit zoom, but preserve deliberate pinch zoom. */
class PageSwipeGesture(private val startZoom: Float) {
    private var dx = 0f
    private var dy = 0f
    private var pinch = 1f
    private var pinching = startZoom > 1.05f

    fun move(x: Float, y: Float, factor: Float): Float {
        dx += x
        dy += y
        pinch *= factor
        if (pinching) return factor
        // Remove the dead zone from the first visible step instead of applying the accumulated scale at once.
        if (pinch > 1.04f || pinch < .96f) {
            pinching = true
            return pinch / if (pinch > 1f) 1.04f else .96f
        }
        return 1f
    }

    fun step(height: Float, density: Float, zoom: Float): Int =
        if (pinching) 0 else verticalPageSwipeStep(dx, dy, height, startZoom <= 1.05f, zoom, pinch, density)
}
