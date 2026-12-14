package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class AlignmentSnappingTest {
    private val page = PageSize(1000f, 1000f)
    private fun image(left: Float, top: Float, right: Float, bottom: Float) =
        Ink(objectPoints(left, top, right, bottom), 0, 1f, InkTool.IMAGE)
    private fun shape(a: InkPoint, b: InkPoint): Ink {
        val spec = ShapeSpec(ShapeKind.LINE, listOf(a, b))
        return Ink(spec.outline(2f, page), 0, 2f, InkTool.PEN, spec)
    }
    private fun grid(spacing: Float = 1f, template: PageTemplate = PageTemplate.GRID) =
        paperSnapGeometry(template, PaperStyle(spacing = spacing), page)!!

    @Test fun edgeGuidesSpanBothObjectsAndCentreGuidesUseTheMatchedAxis() {
        val edge = snapObjectMove(listOf(image(.1f,.1f,.2f,.2f), image(.3f,.45f,.4f,.55f)),
            setOf(0), .198f, .1f, .005f, .005f, page)
        val guide = edge.alignmentX!!
        assertEquals(.2f, edge.dx, 1e-6f)
        assertEquals(.3f, guide.coordinate, 1e-6f)
        assertEquals(.2f, guide.start, 1e-6f); assertEquals(.55f, guide.end, 1e-6f)
        assertEquals(SelectionBounds(.3f,.45f,.4f,.55f), guide.targetBounds)
        val centre = snapObjectMove(listOf(image(.1f,.1f,.18f,.2f), image(.4f,.6f,.6f,.7f)),
            setOf(0), .358f, .07f, .005f, .005f, page).alignmentX!!
        assertEquals(.5f, centre.coordinate, 1e-6f)
        assertEquals(.22f, centre.start, 1e-6f); assertEquals(.65f, centre.end, 1e-6f)
    }

    @Test fun pageCentreGuidesSpanTheWholePageAndPointGuidesReachTheTarget() {
        val centre = snapShapePoint(InkPoint(.498f,.31f), emptyList(), emptySet(), .01f,.01f, page).alignmentX!!
        assertEquals(AlignmentTargetKind.PAGE_CENTRE, centre.kind)
        assertEquals(0f, centre.start, 0f); assertEquals(1f, centre.end, 0f)
        val objectGuide = snapShapePoint(InkPoint(.298f,.7f), listOf(image(.3f,.2f,.4f,.3f)),
            emptySet(), .005f,.005f, page).alignmentX!!
        assertEquals(.2f, objectGuide.start, 1e-6f); assertEquals(.7f, objectGuide.end, 1e-6f)
    }

    @Test fun handwritingIsNeverATargetButAConvertedShapeEndpointIs() {
        val p = InkPoint(.321f,.367f,.4f)
        val writing = List(80) { index -> Ink(listOf(p.copy(x = p.x + index * .00001f), p.copy(y = p.y + .001f)),
            0, 2f, if (index % 2 == 0) InkTool.PEN else InkTool.HIGHLIGHTER) }
        assertEquals(ShapePointSnap(p), snapShapePoint(p, writing, emptySet(), .01f,.01f, page))
        val line = shape(InkPoint(.1f,.1f), p.copy(x = .325f, y = .37f))
        val result = snapShapePoint(p, writing + line, emptySet(), .01f,.01f, page)
        assertEquals(.325f, result.point.x, 1e-6f); assertEquals(.37f, result.point.y, 1e-6f)
        assertEquals(.4f, result.point.pressure, 0f)
    }

    @Test fun verticesBeatCloserGridAndGridBeatsCloserObjectsAndObjectsBeatPage() {
        val endpoint = InkPoint(.493f,.493f)
        val vertex = snapShapePoint(InkPoint(.499f,.499f), listOf(shape(endpoint, InkPoint(.7f,.8f))),
            emptySet(), .01f,.01f, page, paper = grid())
        assertEquals(endpoint, vertex.point)
        val paper = snapShapePoint(InkPoint(.4755f,.337f), listOf(image(.475f,.1f,.7f,.2f)),
            emptySet(), .01f,.01f, page, paper = grid())
        assertEquals(.48f, paper.point.x, 1e-6f)
        assertEquals(AlignmentTargetKind.PAPER_GRID, paper.alignmentX!!.kind)
        val obj = snapShapePoint(InkPoint(.499f,.337f), listOf(image(.494f,.1f,.7f,.2f)),
            emptySet(), .01f,.01f, page)
        assertEquals(.494f, obj.point.x, 1e-6f)
    }

    @Test fun moveAndResizeUseTheSameTierOrder() {
        val moving = image(.1f,.1f,.2f,.2f)
        val target = image(.475f,.7f,.7f,.8f)
        val move = snapObjectMove(listOf(moving, target), setOf(0), .3755f, .237f, .01f,.01f, page, grid())
        assertEquals(AlignmentTargetKind.PAPER_GRID, move.alignmentX!!.kind)
        val proposed = SelectionBounds(.1f,.1f,.4755f,.337f)
        val resize = snapObjectResize(listOf(moving,target), setOf(0), proposed, 2,-1,false,.01f,.01f,page,grid())
        assertEquals(.48f, resize.bounds.maxX, 1e-6f)
        assertEquals(AlignmentTargetKind.PAPER_GRID, resize.alignmentX!!.kind)
        val vertex = shape(InkPoint(.473f,.333f), InkPoint(.8f,.9f))
        val vertexMove = snapObjectMove(listOf(moving,vertex),setOf(0),.3735f,.233f,.01f,.01f,page,grid())
        assertEquals(.473f,vertexMove.alignmentX!!.coordinate,1e-6f)
        assertEquals(.333f,vertexMove.alignmentY!!.coordinate,1e-6f)
        val vertexResize = snapObjectResize(listOf(moving,vertex),setOf(0),proposed,2,-1,false,.01f,.01f,page,grid())
        assertEquals(.473f, vertexResize.bounds.maxX, 1e-6f)
        assertEquals(.333f, vertexResize.bounds.maxY, 1e-6f)
        val objectResize = snapObjectResize(listOf(moving,image(.494f,.7f,.7f,.8f)),setOf(0),
            proposed.copy(maxX = .499f),2,-1,false,.01f,.01f,page)
        assertEquals(.494f,objectResize.bounds.maxX,1e-6f)
        val objectMove = snapObjectMove(listOf(moving,image(.494f,.7f,.72f,.8f)),setOf(0),.399f,.237f,.01f,.01f,page)
        assertEquals(.494f,objectMove.alignmentX!!.coordinate,1e-6f)
    }

    @Test fun gridSpacingEngineeringOriginAndIsometricLatticeMatchTheRenderedGeometry() {
        for (template in listOf(PageTemplate.GRID, PageTemplate.DOTTED)) {
            val geometry = grid(2f, template)
            assertEquals(48f, geometry.stepX, 0f)
            assertEquals(48f, geometry.xs.first(), 0f)
            val snapped = snapShapePoint(InkPoint(.095f,.145f),emptyList(),emptySet(),.005f,.005f,page,paper=geometry)
            assertEquals(.096f,snapped.point.x,1e-6f);assertEquals(.144f,snapped.point.y,1e-6f)
        }
        val engineering = grid(1.5f,PageTemplate.ENGINEERING)
        val expected = wholeGrid(page.width,40f,24f*1.5f*.6f,5)
        assertEquals(expected.first,engineering.origin.x,0f)
        assertEquals(expected.second+1,engineering.columns)
        assertEquals(page.width-engineering.xs.last(),engineering.xs.first(),.001f)
        val iso = grid(1f,PageTemplate.ISOMETRIC)
        val node = InkPoint(iso.stepX*5/page.width,iso.stepY*3.5f/page.height)
        val snapped = snapShapePoint(node.copy(x=node.x+.001f,y=node.y+.001f),emptyList(),emptySet(),.003f,.003f,page,paper=iso)
        assertEquals(node.x,snapped.point.x,1e-6f);assertEquals(node.y,snapped.point.y,1e-6f)
        val between = snapShapePoint(node.copy(y=node.y+iso.stepY/page.height/3),emptyList(),emptySet(),.003f,.003f,page,paper=iso)
        assertNull(between.alignmentX);assertNull(between.alignmentY)
        for (template in listOf(PageTemplate.LINED,PageTemplate.LEGAL,PageTemplate.CORNELL,PageTemplate.MUSIC))
            assertNull(paperSnapGeometry(template,PaperStyle(),page))
    }

    @Test fun noPaperGeometryOrDisabledAlignmentLeavesGridPositionsAlone() {
        val p = InkPoint(.095f,.145f)
        assertEquals(p,snapShapePoint(p,emptyList(),emptySet(),.005f,.005f,page).point)
        assertEquals(p,snapShapePoint(p,emptyList(),emptySet(),.005f,.005f,page,false,grid(2f)).point)
    }

    @Test fun resizeKeepsLimitsAndOnlyShowsGuidesThatWereActuallyReached() {
        val moving = image(.1f,.1f,.3f,.3f)
        val result = snapObjectScale(listOf(moving),setOf(0),1000f,.01f,.01f,page)
        assertEquals(1f,result.bounds.maxX,1e-6f);assertEquals(1f,result.bounds.maxY,1e-6f)
        val shrunk = snapObjectScale(listOf(moving),setOf(0),-1f,.001f,.001f,page)
        assertEquals(.12f,shrunk.bounds.maxX,1e-6f)
        val edge = snapObjectResize(listOf(moving,image(.6f,.6f,.7f,.7f)),setOf(0),
            SelectionBounds(.1f,.1f,.598f,.3f),-1,1,false,.005f,.005f,page)
        assertEquals(.6f,edge.bounds.maxX,1e-6f);assertEquals(.3f,edge.bounds.maxY,0f)
        assertEquals(.1f,edge.alignmentX!!.start,1e-6f);assertEquals(.7f,edge.alignmentX!!.end,1e-6f)
    }

    @Test fun tiesAreIndependentOfObjectOrderAndSideButtonUsesOnlyTheStylusBit() {
        val p = InkPoint(.32f,.35f)
        val targets = listOf(image(.315f,.1f,.4f,.2f),image(.325f,.7f,.4f,.8f))
        assertEquals(snapShapePoint(p,targets,emptySet(),.01f,.01f,page),
            snapShapePoint(p,targets.reversed(),emptySet(),.01f,.01f,page))
        assertTrue(stylusSnappingSuppressed(android.view.MotionEvent.BUTTON_STYLUS_PRIMARY,true))
        assertFalse(stylusSnappingSuppressed(0,true))
        assertFalse(stylusSnappingSuppressed(android.view.MotionEvent.BUTTON_STYLUS_PRIMARY,false))
        assertFalse(stylusSnappingSuppressed(android.view.MotionEvent.BUTTON_STYLUS_SECONDARY,true))
    }
}
