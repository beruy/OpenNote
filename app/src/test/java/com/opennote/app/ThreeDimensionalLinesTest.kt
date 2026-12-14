package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class ThreeDimensionalLinesTest {
    private val page=PageSize(1000f,1000f)
    private fun spec(kind: ShapeKind)=ShapeSpec(kind,listOf(InkPoint(0f,0f),InkPoint(1f,1f)))
    @Test fun allSolidsHaveSeparateRearLinesAndToggleRetainsVisibleEdges() {
        for(kind in ShapeKind.entries.filter { it.isThreeDimensional }) {
            val shape=spec(kind)
            val on=shape.threeDimensionalContours(page)
            assertTrue("$kind",on.any { it.hidden })
            assertEquals(on.filterNot { it.hidden },shape.copy(show3dLines=false).threeDimensionalContours(page))
            assertTrue(on.all { it.points.size>=2 })
        }
    }
    @Test fun sphereAndBasesHaveBackArcsAboveTheirFrontArcs() {
        for(kind in listOf(ShapeKind.SPHERE,ShapeKind.CONE,ShapeKind.CYLINDER,ShapeKind.HEMISPHERE)) {
            val rear=spec(kind).threeDimensionalContours(page).single { it.hidden }
            assertTrue(rear.points[rear.points.size/2].y < rear.points.first().y)
            assertEquals(rear.points.first().y,rear.points.last().y,.00001f)
        }
        val sphere=spec(ShapeKind.SPHERE).threeDimensionalContours(page)
        assertEquals(.375f,sphere.single { it.hidden }.points.minOf { it.y },.00001f)
        assertEquals(.625f,sphere[1].points.maxOf { it.y },.00001f)
    }
    @Test fun rotatedContoursFollowPhysicalPageGeometry() {
        val shape=spec(ShapeKind.SPHERE)
        val normal=shape.threeDimensionalContours(page)
        val rotated=shape.copy(rotation=(Math.PI/2).toFloat()).threeDimensionalContours(page)
        normal.zip(rotated).forEach { (a,b) -> a.points.zip(b.points).forEach { (p,q) ->
            assertEquals(1f-p.y,q.x,.00001f);assertEquals(p.x,q.y,.00001f)
        } }
    }
    @Test fun hiddenArcCanBeSelectedAndDisappearsFromHitTestingWhenDisabled() {
        val shape=spec(ShapeKind.SPHERE)
        val ink=Ink(shape.outline(4f,page),0,4f,InkTool.SHAPE,shape)
        val at=InkPoint(500f,375f)
        assertTrue(ink.hitByEraser(at,at,1000f,1000f,2f))
        assertFalse(ink.copy(shape=shape.copy(show3dLines=false)).hitByEraser(at,at,1000f,1000f,2f))
    }
}
