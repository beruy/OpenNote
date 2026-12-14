package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class ShapeHandlesRegressionTest {
    private val page = PageSize()
    private val frame = listOf(InkPoint(.2f,.2f), InkPoint(.7f,.7f))
    @Test fun legacyRoundedRectangleStillHasOnlyFourCorners() {
        assertEquals(4,ShapeSpec(ShapeKind.RECTANGLE,frame,corners=72).sharpCorners(3f,page).size)
    }
    @Test fun crossingFivePointStarIsRecognizedWithHoldAndAuto() {
        val tips=(0..4).map { i ->
            val angle=-Math.PI/2+i*2*Math.PI/5
            InkPoint(.5f+.25f*kotlin.math.cos(angle).toFloat(),.5f+.25f*kotlin.math.sin(angle).toFloat())
        }
        val vertices=listOf(0,2,4,1,3,0).map(tips::get)
        val points=vertices.zipWithNext().flatMap { (a,b) -> (0 until 30).map { i ->
            val t=i/30f;InkPoint(a.x+(b.x-a.x)*t,a.y+(b.y-a.y)*t)
        } } + vertices.last()
        for (held in listOf(false,true)) for (snap in listOf(SnapOptions(),SnapOptions(false,false))) {
            val spec=completePenShape(Ink(points,0,3f),page,snap,held)!!.shape!!
            assertEquals(ShapeKind.STAR,spec.kind)
            assertEquals(3,spec.handles(3f,page).count { it.index < 0 })
        }
    }
    @Test fun roundingModeBelongsOnlyToChosenShape() {
        for ((kind, count, extras) in listOf(Triple(ShapeKind.TRIANGLE,3,1), Triple(ShapeKind.RECTANGLE,4,0), Triple(ShapeKind.STAR,10,2))) {
            val shape = ShapeSpec(kind,frame)
            assertEquals(count,shape.sharpCorners(3f,page).size)
            assertEquals(extras+1,shape.handles(3f,page).count { it.index < 0 })
            val individual = shape.withIndividualRounding(true,3f,page)
            assertEquals(count,individual.handles(3f,page).count { it.index <= CORNER_ROUND_HANDLE })
            assertEquals(extras+1,shape.handles(3f,page).count { it.index < 0 })
            assertEquals(shape.handles(3f,page),individual.withIndividualRounding(false,3f,page).handles(3f,page))
        }
    }
    @Test fun polygonRoundingIgnoresClosingAndCollinearPoints() {
        val a=InkPoint(.2f,.2f);val b=InkPoint(.6f,.2f);val c=InkPoint(.4f,.6f)
        val shape=ShapeSpec(ShapeKind.POLYGON,listOf(a,InkPoint(.4f,.2f),b,c,a))
        val actual=shape.sharpCorners(3f,page)
        assertEquals(3,actual.size)
        listOf(a,b,c).zip(actual).forEach { (expected,point) ->
            assertEquals(expected.x,point.x,1e-6f); assertEquals(expected.y,point.y,1e-6f)
        }
        assertEquals(3,shape.withIndividualRounding(true,3f,page).handles(3f,page).count { it.index <= CORNER_ROUND_HANDLE })
        assertEquals(listOf(0,2,3),shape.handles(3f,page).filter { it.index >= 0 }.map { it.index })
        val moved=shape.moveHandle(2,InkPoint(.7f,.25f),3f,page)
        assertEquals(InkPoint(.7f,.25f),moved.controls[2])
    }
    @Test fun noisyTriangleHasThreeVerticesAndOneRoundingHandle() {
        val vertices=listOf(InkPoint(.3f,.2f),InkPoint(.7f,.7f),InkPoint(.2f,.7f),InkPoint(.3f,.2f))
        val points=vertices.zipWithNext().flatMap { (a,b) -> (0 until 30).map { i ->
            val t=i/30f;val noise=kotlin.math.sin(i*1.7f)*.001f
            InkPoint(a.x+(b.x-a.x)*t+noise,a.y+(b.y-a.y)*t-noise)
        } } + vertices.last()
        for (held in listOf(false,true)) {
            val shape=completePenShape(Ink(points,0,3f),page,SnapOptions(),held)!!.shape!!
            assertEquals(ShapeKind.POLYGON,shape.kind)
            assertEquals(3,shape.controls.size)
            assertEquals(3,shape.sharpCorners(3f,page).size)
            assertEquals(1,shape.handles(3f,page).count { it.index < 0 })
            println("triangle held=$held spec=$shape handles=${shape.handles(3f,page)}")
        }
    }
}
