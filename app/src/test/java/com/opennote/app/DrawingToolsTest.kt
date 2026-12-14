package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class DrawingToolsTest {
    private val size = PageSize()
    private fun gesture(vertices: List<InkPoint>): List<InkPoint> = vertices.zipWithNext { a,b ->
        List(20) { i -> val t=i/20f; InkPoint(a.x+(b.x-a.x)*t,a.y+(b.y-a.y)*t) }
    }.flatten()+vertices.last()
    private fun tips() = List(5) { i ->
        val a = -PI/2+i*2*PI/5
        size.control(InkPoint(500f+170f*cos(a).toFloat(),600f+170f*sin(a).toFloat()))
    }
    @Test fun crossingStarIsRecognizedInBothDirections() {
        val v=tips();val path=listOf(v[0],v[2],v[4],v[1],v[3],v[0])
        for (vertices in listOf(path,path.reversed())) {
            assertEquals(ShapeKind.STAR,recognizeShapeSpec(gesture(vertices))?.kind)
        }
    }
    @Test fun outlinedStarAndLongStationaryHoldAreRecognized() {
        val star=ShapeSpec(ShapeKind.STAR,listOf(size.control(InkPoint(300f,400f)),size.control(InkPoint(700f,800f))))
        val path=gesture(star.outline(2f,size))
        assertEquals(ShapeKind.STAR,recognizeShapeSpec(path)?.kind)
        assertEquals(ShapeKind.STAR,recognizeShapeSpec(path+List(3000){path.last()})?.kind)
    }
    @Test fun pentagonDoesNotTurnIntoStar() {
        val v=tips();assertNotEquals(ShapeKind.STAR,recognizeShapeSpec(gesture(v+v.first()))?.kind)
    }
    @Test fun triangleRemainsRecognizableWithAnUnclosedGapAndHold() {
        val v=listOf(InkPoint(.3f,.5f),InkPoint(.5f,.2f),InkPoint(.7f,.5f),InkPoint(.32f,.5f))
        val path=gesture(v)
        assertEquals(ShapeKind.POLYGON,recognizeShapeSpec(path+List(500){path.last()})?.kind)
        assertEquals(3,recognizeShapeSpec(path)?.controls?.size)
    }
    @Test fun rulerProjectionStaysOnLineAtPageBoundary() {
        val p=projectToRuler(InkPoint(1f,0f),70f,.2f,size,.9f)
        val dx=(p.x-.9f)*size.width;val dy=(p.y-.2f)*size.height
        assertEquals(0f,dx*sin(Math.toRadians(70.0)).toFloat()-dy*cos(Math.toRadians(70.0)).toFloat(),.001f)
        assertTrue(p.x in 0f..1.00001f && p.y in 0f..1.00001f)
    }
    @Test fun verticalRulerCanMoveHorizontallyAndKeepsPressure() {
        val p=projectToRuler(InkPoint(.8f,.3f,.4f),90f,.5f,size,.2f)
        assertEquals(.2f,p.x,.0001f);assertEquals(.3f,p.y,.0001f);assertEquals(.4f,p.pressure,0f)
    }
    @Test fun tableIsOneObjectThatSurvivesSaving() {
        val table=tableInk(4,3,size)
        assertEquals(InkTool.TABLE,table.tool)
        val data=table.table!!.withCell(1,2,"EDTA\nCa²⁺\tbinds\\")
        val edited=table.copy(text=data.encode())
        val document=NoteDocument().add(edited)
        assertTrue(document.undoLast().strokes.isEmpty())
        val bytes=ByteArrayOutputStream().also { NoteCodec.write(document,it) }.toByteArray()
        val restored=NoteCodec.read(ByteArrayInputStream(bytes)).strokes.single()
        assertEquals(edited,restored)
        assertEquals("EDTA\nCa²⁺\tbinds\\",restored.table!!.cell(1,2))
    }
    @Test fun tableRowsAndColumnsCanBeAddedAndRemoved() {
        val data=TableData(2,2).withCell(0,0,"a").withCell(1,1,"d")
        val wider=data.insertColumn(1)
        assertEquals(3,wider.columns);assertEquals("a",wider.cell(0,0));assertEquals("d",wider.cell(1,2))
        val taller=wider.insertRow(0)
        assertEquals(3,taller.rows);assertEquals("a",taller.cell(1,0))
        assertEquals(data,taller.removeRow(0).removeColumn(1))
        assertEquals(1 to 2,taller.cellAt(0.9f,0.5f))
    }
    @Test fun tappedTableCellFollowsTheTableCorners() {
        val table=tableInk(2,4,size,InkPoint(0.5f,0.5f))
        val a=table.points[0];val c=table.points[2]
        val point=InkPoint(a.x+(c.x-a.x)*0.8f,a.y+(c.y-a.y)*0.75f)
        assertEquals(1 to 3,table.tableCellAt(point,size))
    }
    @Test fun rulerEdgeProjectionStaysOnTheChosenEdge() {
        val ruler=RulerState(0.5f,0.4f,30f)
        val up=projectToRulerEdge(InkPoint(0.3f,0.2f),ruler,-1,size)
        val (_,across)=rulerLocal(InkPoint(up.x*size.width,up.y*size.height),ruler,size)
        assertEquals(-RULER_THICKNESS/2,across,0.01f)
        val near=InkPoint(0.5f*size.width,0.4f*size.height+RULER_THICKNESS/2+5f)
        assertEquals(1,rulerEdgeNear(near,ruler,size,20f))
        assertEquals(45f,snapRulerAngle(46.5f),0f)
        assertEquals(50f,snapRulerAngle(50f),0f)
    }
}
