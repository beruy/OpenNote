package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class GeometryToolsTest {
    private fun line(a: InkPoint,b: InkPoint): Ink {
        val spec=ShapeSpec(ShapeKind.LINE,listOf(a,b))
        return Ink(spec.outline(4f),0xFF111111.toInt(),4f,InkTool.SHAPE,spec)
    }
    @Test fun endpointSnappingWinsOverPageAndFrameGuidesAndPreservesPressure() {
        val ink=line(InkPoint(.2f,.2f),InkPoint(.7f,.4f))
        val snapped=snapShapePoint(InkPoint(.695f,.405f,.37f),listOf(ink),emptySet(),.01f,.01f)
        assertEquals(.7f,snapped.point.x,.000001f);assertEquals(.4f,snapped.point.y,.000001f)
        assertEquals(.37f,snapped.point.pressure,0f)
        assertEquals(.7f,snapped.guideX!!,.000001f);assertEquals(.4f,snapped.guideY!!,.000001f)
    }
    @Test fun disablingAlignmentLeavesTheExactPointerPositionAndNoGuides() {
        val p=InkPoint(.495f,.503f)
        val snapped=snapShapePoint(p,emptyList(),emptySet(),.01f,.01f,enabled=false)
        assertEquals(ShapePointSnap(p),snapped)
    }
    @Test fun selfBackgroundAndDistantObjectsNeverAttractAnEndpoint() {
        val p=InkPoint(.307f,.267f)
        val self=line(InkPoint(.3f,.26f),InkPoint(.8f,.6f))
        assertEquals(p,snapShapePoint(p,listOf(self),setOf(0),.01f,.01f).point)
        val background=Ink(objectPoints(.3f,.26f,.8f,.6f),0,1f,InkTool.IMAGE,isBackground=true)
        assertEquals(p,snapShapePoint(p,listOf(background),emptySet(),.01f,.01f).point)
        assertEquals(p,snapShapePoint(p,listOf(line(InkPoint(.1f,.1f),InkPoint(.9f,.9f))),emptySet(),.002f,.002f).point)
    }
    @Test fun pageCenterAndOtherObjectEdgesProduceIndependentGuides() {
        val page=snapShapePoint(InkPoint(.496f,.31f),emptyList(),emptySet(),.01f,.01f)
        assertEquals(.5f,page.point.x,0f);assertNull(page.guideY)
        val ink=line(InkPoint(.2f,.2f),InkPoint(.7f,.4f))
        val objectSnap=snapShapePoint(InkPoint(.696f,.337f),listOf(ink),emptySet(),.01f,.01f)
        assertEquals(.7f,objectSnap.point.x,0f);assertEquals(.337f,objectSnap.point.y,0f)
    }
    @Test fun rotatedShapeAnchorsUseTheActualCustomPageDimensions() {
        val page=PageSize(900f,1600f)
        val spec=ShapeSpec(ShapeKind.RECTANGLE,listOf(InkPoint(.3f,.3f),InkPoint(.6f,.6f)),rotation=.7f)
        val ink=Ink(spec.outline(4f,page),0,4f,InkTool.SHAPE,spec)
        val target=spec.handles(4f,page).first {it.index==0}.point
        val actual=snapShapePoint(target.copy(x=target.x+.002f,y=target.y-.002f),listOf(ink),emptySet(),.006f,.006f,page)
        assertEquals(target,actual.point)
    }
    @Test fun asymmetricSetSquaresHaveCorrectAnglesAndAllThreeUsableEdges() {
        for(kind in listOf(RulerKind.TRIANGLE_30_60,RulerKind.TRIANGLE_60_30)) {
            val ruler=RulerState(.5f,.5f,0f,1f,kind)
            val points=triangleRulerVertices(ruler)
            val w=points[2].x-points[0].x;val h=points[0].y-points[1].y
            val angle=Math.toDegrees(kotlin.math.atan2(h,w).toDouble()).toFloat()
            assertEquals(if(kind==RulerKind.TRIANGLE_30_60) 30f else 60f,angle,.001f)
            for(edge in -4..-2) {
                val (a,b)=triangleEdge(ruler,edge);val p=(a+b)/2f
                assertEquals(edge,rulerEdgeNear(InkPoint(1000f+p.x,1000f+p.y),ruler,PageSize(2000f,2000f),1f))
            }
            assertTrue(insideRuler(InkPoint(1000f,1000f),ruler,PageSize(2000f,2000f)))
        }
    }
    @Test fun cartesianOriginAndPositiveOnlyOptionsPersistWithTheNotebook() {
        val spec=ShapeSpec(ShapeKind.AXES,listOf(InkPoint(.1f,.1f),InkPoint(.9f,.9f)),detail=.15f,corners=3)
        val ink=Ink(spec.outline(4f),0,4f,InkTool.SHAPE,spec)
        val bytes=java.io.ByteArrayOutputStream().also {NoteCodec.write(NoteDocument(listOf(ink)),it)}.toByteArray()
        assertEquals(spec,NoteCodec.read(bytes.inputStream()).strokes.single().shape)
        assertTrue(ink.points.minOf {it.x}>.1f);assertTrue(ink.points.maxOf {it.y}<.9f)
        val original=shapeOutlinePage(ShapeKind.AXES,InkPoint(0f,0f),InkPoint(100f,100f),4f)
        assertTrue(InkPoint(50f,50f) in original)
    }
    @Test fun filledSolidsKeepTheirFillAcrossSaveAndHitInsideTheirSilhouette() {
        for(kind in listOf(ShapeKind.CUBE,ShapeKind.CYLINDER,ShapeKind.SPHERE)) {
            val spec=ShapeSpec(kind,listOf(InkPoint(.2f,.2f),InkPoint(.8f,.8f)))
            val ink=ShapeStyle(fill=0x8844CC55.toInt()).apply(Ink(spec.outline(4f),0,4f,InkTool.SHAPE,spec))
            assertEquals(InkTool.FILLED_SHAPE,ink.tool)
            assertTrue(ink.hitByEraser(InkPoint(397f,561.5f),InkPoint(397f,561.5f),794f,1123f,0f))
            val bytes=java.io.ByteArrayOutputStream().also {NoteCodec.write(NoteDocument(listOf(ink)),it)}.toByteArray()
            assertEquals(ink.fillColor,NoteCodec.read(bytes.inputStream()).strokes.single().fillColor)
        }
    }
}
