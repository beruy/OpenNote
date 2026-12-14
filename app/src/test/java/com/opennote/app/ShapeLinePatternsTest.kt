package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class ShapeLinePatternsTest {
    private val page = PageSize(1000f, 1000f)
    @Test fun notewiseDotsStayShortWhileSpacingScalesWithThickness() {
        assertArrayEquals(floatArrayOf(.1f,79.9f),shapeLineIntervals(ShapeLineStyle.DOTTED,40f),.0001f)
        assertArrayEquals(floatArrayOf(.1f,80f,159.9f,80f),shapeLineIntervals(ShapeLineStyle.DASH_DOT,40f),.0001f)
        assertNull(shapeLineIntervals(ShapeLineStyle.SOLID,40f))
    }
    @Test fun thickRoundedShapesHaveVisibleRunsInEveryPattern() {
        for (kind in listOf(ShapeKind.STAR,ShapeKind.RECTANGLE,ShapeKind.ELLIPSE)) {
            val spec = ShapeSpec(kind,listOf(InkPoint(.3f,.3f),InkPoint(.6f,.6f)),rounding=.5f)
            for (style in ShapeLineStyle.entries.filter { it != ShapeLineStyle.SOLID }) for (width in listOf(1f,20f,40f)) {
                val ink = Ink(spec.outline(width,page),0,width,InkTool.SHAPE,spec,lineStyle=style)
                val runs = shapeDashRuns(ink,page)
                assertTrue("$kind $style $width",runs.isNotEmpty())
                assertTrue(runs.all { it.points.isNotEmpty() && it.points.all { p -> p.x.isFinite() && p.y.isFinite() } })
            }
        }
    }
    @Test fun phaseSurvivesVerticesAndDoesNotBridgeDisconnectedContours() {
        val spec = ShapeSpec(ShapeKind.RECIPROCAL,listOf(InkPoint(.1f,.1f),InkPoint(.9f,.9f)))
        val ink = Ink(listOf(InkPoint(.1f,.2f),InkPoint(.11f,.2f),InkPoint(.2f,.2f),
            InkPoint(.7f,.8f),InkPoint(.71f,.8f),InkPoint(.8f,.8f)),0,10f,InkTool.SHAPE,spec,lineStyle=ShapeLineStyle.DASHED)
        val runs = shapeDashRuns(ink,page)
        assertTrue(runs.all { run -> run.points.all { it.y == .2f } || run.points.all { it.y == .8f } })
        assertEquals(.14f,runs.first().points.last().x,.00001f)
        assertEquals(.1f,runs.first().points.first().x,.00001f)
    }
}
