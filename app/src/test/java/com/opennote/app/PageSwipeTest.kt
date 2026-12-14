package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Test

class PageSwipeTest {
    @Test fun twoFingerSpacingJitterStillTurnsPageWithoutZooming() {
        val gesture = PageSwipeGesture(1f)
        assertEquals(1f, gesture.move(4f, -60f, 1.02f), 0f)
        assertEquals(1f, gesture.move(4f, -60f, 1.01f), 0f)
        assertEquals(1f, gesture.move(4f, -100f, 0.99f), 0f)
        assertEquals(1, gesture.step(2000f, 2f, 1f))
    }

    @Test fun realPinchNeverTurnsPageEvenWhenFingersReturnToOriginalSpacing() {
        val gesture = PageSwipeGesture(1f)
        assertEquals(1f, gesture.move(0f, -100f, 1.04f), 0f)
        assertEquals(1.1f, gesture.move(0f, -100f, 1.1f), 0.0001f)
        gesture.move(0f, -100f, 1f / (1.04f * 1.1f))
        assertEquals(0, gesture.step(1000f, 1f, 1f))
    }

    @Test fun crossingThePinchThresholdDoesNotApplyTheIgnoredMotionInABurst() {
        val inwards = PageSwipeGesture(1f)
        assertEquals(1f, inwards.move(0f, 0f, .961f), 0f)
        assertEquals(.961f * .998f / .96f, inwards.move(0f, 0f, .998f), .00001f)
        assertEquals(1.01f, inwards.move(0f, 0f, 1.01f), 0f)
    }

    @Test fun closeOrCrossedFingersDoNotCreateAnExtremeScaleFactor() {
        assertEquals(1f, pinchFactor(2f, 13f, 24f), 0f)
        assertEquals(1.25f, pinchFactor(2f, 30f, 24f), 0f)
        assertEquals(.8f, pinchFactor(30f, 2f, 24f), 0f)
        assertEquals(1f, pinchFactor(Float.NaN, 30f, 24f), 0f)
    }

    @Test fun tallTabletDoesNotRequireAnExcessivelyLongSwipe() {
        val gesture = PageSwipeGesture(1f)
        gesture.move(0f, -200f, 1f)
        assertEquals(1, gesture.step(2400f, 2f, 1f))
    }

    @Test fun upwardSwipeGoesForwardAndDownwardSwipeGoesBack() {
        assertEquals(1, verticalPageSwipeStep(20f, -250f, 1000f, true, 1f, 1f))
        assertEquals(-1, verticalPageSwipeStep(20f, 250f, 1000f, true, 1f, 1f))
    }

    @Test fun horizontalDiagonalAndShortGesturesDoNotChangePages() {
        assertEquals(0, verticalPageSwipeStep(-500f, 20f, 1000f, true, 1f, 1f))
        assertEquals(0, verticalPageSwipeStep(250f, -250f, 1000f, true, 1f, 1f))
        assertEquals(0, verticalPageSwipeStep(0f, -60f, 1000f, true, 1f, 1f))
    }

    @Test fun thresholdUsesCanvasHeightInEitherOrientation() {
        assertEquals(1, verticalPageSwipeStep(0f, -120f, 600f, true, 1f, 1f, 2f))
        assertEquals(0, verticalPageSwipeStep(0f, -120f, 1400f, true, 1f, 1f, 2f))
    }

    @Test fun zoomAndPinchGesturesDoNotChangePages() {
        assertEquals(0, verticalPageSwipeStep(0f, -500f, 1000f, false, 1f, 1f))
        assertEquals(0, verticalPageSwipeStep(0f, -500f, 1000f, true, 2f, 1f))
        assertEquals(0, verticalPageSwipeStep(0f, -500f, 1000f, true, 1f, 0.7f))
    }
}
