package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class DrawingGuideTest {
    @Test fun overlappingToolsSelectTheClosestEdgeRegardlessOfStackingOrder() {
        val page = PageSize(1000f, 1000f)
        val ruler = DrawingInstrument(InstrumentKind.RULER, .5f, .5f)
        val square = DrawingInstrument(InstrumentKind.SET_SQUARE, .5f, .30f, rulerKind = RulerKind.TRIANGLE)
        val protractor = DrawingInstrument(InstrumentKind.PROTRACTOR, .5f, .52f)
        val tools = listOf(ruler, square, protractor)
        val rulerEdge = nearestInstrumentEdge(tools, InkPoint(500f, 555f), page, 40f)!!
        assertEquals(InstrumentKind.RULER, rulerEdge.instrument.kind)
        val squareEdge = nearestInstrumentEdge(tools, InkPoint(260f, 450f), page, 40f)!!
        assertEquals(InstrumentKind.SET_SQUARE, squareEdge.instrument.kind)
        assertEquals(.26f, squareEdge.project(InkPoint(.30f, .48f), page).x, .0001f)
        assertEquals(InstrumentKind.PROTRACTOR, nearestInstrumentEdge(tools, InkPoint(500f, 190f), page, 20f)?.instrument?.kind)
        assertNull(nearestInstrumentEdge(tools, InkPoint(990f, 900f), page, 20f))
    }

    @Test fun measurementsUsePhysicalAxesOnNonSquarePaper() {
        val page = PageSize(1000f, 2000f)
        val first = InkPoint(.2f, .4f)
        val last = InkPoint(.4f, .3f)
        assertEquals(45f, directionOnPage(first, last, page), .001f)
        assertEquals(225f - 360f, directionOnPage(last, first, page), .001f)
        assertEquals(282.8427f, distanceOnPage(first, last, page), .001f)
    }
}
