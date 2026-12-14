package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class ShapeRotationFrameTest {
    private val page=PageSize()
    private val spec=ShapeSpec(ShapeKind.TRIANGLE,listOf(InkPoint(.3f,.3f),InkPoint(.65f,.6f)),rotation=.6f,detail=.2f)
    private fun note()=NoteDocument(pageSize=page,strokes=listOf(Ink(spec.outline(4f,page),0,4f,InkTool.SHAPE,spec)))
    @Test fun repeatedRotationKeepsTheAsymmetricShapesFrameCenter() {
        val before=note()
        val center=selectionRotationCenter(before.strokes,setOf(0))!!
        var after=before
        repeat(6) {after=after.rotateObjects(setOf(0),15f)}
        val once=before.rotateObjects(setOf(0),90f)
        val resultCenter=selectionRotationCenter(after.strokes,setOf(0))!!
        assertEquals(center.x,resultCenter.x,.00001f);assertEquals(center.y,resultCenter.y,.00001f)
        once.strokes[0].points.zip(after.strokes[0].points).forEach {(a,b)->
            assertEquals(a.x,b.x,.00001f);assertEquals(a.y,b.y,.00001f)
        }
    }
    @Test fun storedPointsAndEditableFrameReceiveTheSameRotation() {
        val ink=note().rotateObjects(setOf(0),43f).strokes[0]
        val regenerated=ink.shape!!.outline(ink.width,page)
        ink.points.zip(regenerated).forEach {(a,b)->assertEquals(a.x,b.x,.00001f);assertEquals(a.y,b.y,.00001f)}
    }
    @Test fun rotationKnobRemainsNormalToTheRotatingTopEdge() {
        for(angle in listOf(0f,.4f,1.2f,2.6f)) {
            val shape=spec.copy(rotation=angle)
            val (top,knob)=shape.rotationKnob(page,34f)
            val dx=(knob.x-top.x)*page.width;val dy=(knob.y-top.y)*page.height
            assertEquals(34f,hypot(dx,dy),.0001f)
            val frame=shape.frameCorners(page)
            val ex=(frame[1].x-frame[0].x)*page.width;val ey=(frame[1].y-frame[0].y)*page.height
            assertEquals(0f,(dx*ex+dy*ey)/(hypot(ex,ey)*34f),.00001f)
        }
    }
}
