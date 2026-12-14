package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class ObjectSnappingTest {
    private fun image(x: Float, y: Float) = Ink(objectPoints(x, y, x + .1f, y + .1f), 0, 1f, InkTool.IMAGE)
    @Test fun nearbyObjectEdgesSnapWithGuides() {
        val result = snapObjectMove(listOf(image(.1f, .1f), image(.3f, .4f)), setOf(0), .198f, .1f, .005f, .005f)
        assertEquals(.2f, result.dx, .00001f)
        assertNotNull(result.guideX)
        assertNull(result.guideY)
    }
    @Test fun pageCentreSnapsButDistantObjectsDoNotPullTheSelection() {
        val center = snapObjectMove(listOf(image(.1f, .1f)), setOf(0), .348f, .1f, .005f, .005f)
        assertEquals(.35f, center.dx, .00001f)
        assertEquals(.5f, center.guideX!!, .00001f)
        val far = snapObjectMove(listOf(image(.1f, .1f), image(.8f, .8f)), setOf(0), .123f, .153f, .001f, .001f)
        assertEquals(.123f, far.dx, .00001f); assertNull(far.guideX); assertNull(far.guideY)
    }
    @Test fun contentsMovingWithAStickyAreNotSnapTargets() {
        val sticky = stickyNote(InkPoint(.3f, .3f), PageSize())
        val child = image(.25f, .25f)
        val result = snapObjectMove(listOf(sticky, child), setOf(0), .031f, .043f, .002f, .002f)
        assertNull(result.guideX); assertNull(result.guideY)
        assertEquals(.031f, result.dx, .00001f)
    }
}
