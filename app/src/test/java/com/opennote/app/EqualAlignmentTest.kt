package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class EqualAlignmentTest {
    private val page = PageSize(1000f, 1000f)
    private fun image(l: Float, t: Float, r: Float, b: Float) =
        Ink(objectPoints(l, t, r, b), 0, 1f, InkTool.IMAGE)
    private fun move(strokes: List<Ink>, dx: Float = 0f, dy: Float = 0f, visible: SelectionBounds? = null) =
        snapObjectMove(strokes, setOf(0), dx, dy, .006f, .006f, page, visible = visible)

    @Test fun movingRepeatsTheExistingGapAndShowsEveryMatchingGap() {
        val strokes = listOf(image(.604f,.22f,.704f,.32f), image(.1f,.2f,.2f,.3f),
            image(.35f,.2f,.45f,.3f), image(.85f,.2f,.95f,.3f))
        val result = move(strokes)
        assertEquals(-.004f, result.dx, 1e-6f)
        assertEquals(3, result.equalGuides.spacing.size)
        assertTrue(result.equalGuides.spacing.all { abs(it.to.x - it.from.x - .15f) < 1e-6f })
        assertNull(result.alignmentX)
        assertEquals(result, move(strokes.take(1) + strokes.drop(1).reversed()))
    }

    @Test fun movingCanCentreBetweenTwoObjectsOrRepeatAVerticalGap() {
        val centred = move(listOf(image(.404f,.2f,.504f,.3f), image(.1f,.2f,.2f,.3f), image(.7f,.2f,.8f,.3f)))
        assertEquals(-.004f, centred.dx, 1e-6f)
        assertEquals(2, centred.equalGuides.spacing.size)
        val column = move(listOf(image(.2f,.604f,.3f,.704f), image(.2f,.1f,.3f,.2f), image(.2f,.35f,.3f,.45f)))
        assertEquals(-.004f, column.dy, 1e-6f)
        assertEquals(2, column.equalGuides.spacing.size)
    }

    @Test fun targetsMustOverlapHalfTheSmallerBoxAndBeVisible() {
        val targets = listOf(image(.604f,.26f,.704f,.36f), image(.1f,.2f,.2f,.3f), image(.35f,.2f,.45f,.3f))
        assertTrue(move(targets).equalGuides.spacing.isEmpty())
        val onRow = targets.toMutableList().also { it[0] = image(.604f,.25f,.704f,.35f) }
        assertEquals(2, move(onRow).equalGuides.spacing.size)
        assertTrue(move(onRow, visible = SelectionBounds(.3f,0f,1f,1f)).equalGuides.spacing.isEmpty())
        assertTrue(move(onRow.mapIndexed { i, ink -> if (i == 1) ink.copy(isBackground = true) else ink }).equalGuides.spacing.isEmpty())
        assertTrue(move(onRow.map { it.copy(tool = InkTool.PEN) }).equalGuides.spacing.isEmpty())
    }

    @Test fun aHandwrittenSelectionDoesNotAcquireEqualGuides() {
        val strokes = listOf(image(.604f,.2f,.704f,.3f).copy(tool = InkTool.PEN),
            image(.1f,.2f,.2f,.3f), image(.35f,.2f,.45f,.3f))
        assertTrue(move(strokes).equalGuides.spacing.isEmpty())
    }

    @Test fun everyCornerCanMatchWidthAndHeightAndHoldTheOppositeCorner() {
        val box = SelectionBounds(.3f,.3f,.4f,.4f)
        val strokes = listOf(image(.3f,.3f,.4f,.4f), image(.7f,.7f,.9f,.85f))
        for (corner in 0..3) {
            val right = corner == 1 || corner == 2
            val bottom = corner >= 2
            val point = InkPoint(if (right) .498f else .202f, if (bottom) .448f else .252f)
            val proposed = resizedBounds(box, corner, point, false)
            val result = snapObjectResize(strokes, setOf(0), proposed, corner, -1, false, .006f,.006f,page)
            assertEquals(.2f, result.bounds.extent(true), 1e-6f)
            assertEquals(.15f, result.bounds.extent(false), 1e-6f)
            assertEquals(if (right) box.minX else box.maxX, if (right) result.bounds.minX else result.bounds.maxX, 1e-6f)
            assertEquals(if (bottom) box.minY else box.maxY, if (bottom) result.bounds.minY else result.bounds.maxY, 1e-6f)
            assertEquals(2, result.equalGuides.sizes.size)
        }
    }

    @Test fun everyEdgeMatchesItsDimensionWithoutChangingTheOtherAxis() {
        val box = SelectionBounds(.3f,.3f,.4f,.4f)
        val strokes = listOf(image(.3f,.3f,.4f,.4f), image(.7f,.7f,.9f,.85f))
        for (edge in 0..3) {
            val proposed = when (edge) {
                0 -> box.copy(minY = .252f)
                1 -> box.copy(maxX = .498f)
                2 -> box.copy(maxY = .448f)
                else -> box.copy(minX = .202f)
            }
            val result = snapObjectResize(strokes, setOf(0), proposed, -1, edge, false,.006f,.006f,page)
            val width = edge == 1 || edge == 3
            assertEquals(if (width) .2f else .15f, result.bounds.extent(width), 1e-6f)
            assertEquals(.1f, result.bounds.extent(!width), 1e-6f)
            assertEquals(listOf(width), result.equalGuides.sizes.map { it.width })
        }
    }

    @Test fun aspectLockedCornersUseOnlyTheDraggedDimensionAndScaleUsesOneMatch() {
        val box = SelectionBounds(.3f,.3f,.4f,.35f)
        val strokes = listOf(image(.3f,.3f,.4f,.35f), image(.7f,.7f,.9f,.802f))
        for (corner in 0..3) for (width in listOf(true,false)) {
            val right = corner == 1 || corner == 2
            val bottom = corner >= 2
            val point = InkPoint(if (right) .498f else .202f, if (bottom) .399f else .251f)
            val proposed = resizedBounds(box,corner,point,true)
            val result = snapObjectResize(strokes,setOf(0),proposed,corner,-1,true,.006f,.006f,page,draggedWidth = width)
            assertEquals(if (width) .2f else .102f, result.bounds.extent(width), 1e-6f)
            assertEquals(2f, result.bounds.extent(true) / result.bounds.extent(false), 1e-5f)
            assertEquals(listOf(width), result.equalGuides.sizes.map { it.width })
        }
        val scale = snapObjectScale(strokes,setOf(0),1.98f,.006f,.006f,page)
        assertEquals(.2f, scale.bounds.extent(true), 1e-6f)
        assertEquals(1, scale.equalGuides.sizes.size)
    }

    @Test fun aspectLockedEdgesUseTheirDraggedAxisAndHoldTheOppositeSide() {
        val box = SelectionBounds(.3f,.3f,.4f,.4f)
        val strokes = listOf(image(.3f,.3f,.4f,.4f),image(.7f,.7f,.9f,.85f))
        for (edge in 0..3) {
            val proposed = when (edge) {
                0 -> box.copy(minY = .252f)
                1 -> box.copy(maxX = .498f)
                2 -> box.copy(maxY = .448f)
                else -> box.copy(minX = .202f)
            }
            val result = snapObjectResize(strokes,setOf(0),proposed,-1,edge,true,.006f,.006f,page)
            val width = edge == 1 || edge == 3
            assertEquals(if (width) .2f else .15f,result.bounds.extent(width),1e-6f)
            assertEquals(result.bounds.extent(true),result.bounds.extent(false),1e-6f)
            assertEquals(listOf(width),result.equalGuides.sizes.map { it.width })
            val far = edge == 1 || edge == 2
            assertEquals(if (far) box.start(width) else box.end(width),
                if (far) result.bounds.start(width) else result.bounds.end(width),1e-6f)
        }
    }

    @Test fun foldedContentsAndSelectedObjectsAreExcludedFromDimensionTargets() {
        val sticky = stickyNote(InkPoint(.7f,.7f),page)
        val content = image(.65f,.65f,.75f,.75f)
        val document = NoteDocument(strokes = listOf(sticky,content)).toggleSticky(0)
        assertEquals(setOf(1),hiddenByFoldedStickies(document.strokes))
        assertEquals(1,alignmentObjects(document.strokes,emptySet()).size)
        assertTrue(alignmentObjects(document.strokes,setOf(0)).isEmpty())
        val shapes = listOf(image(.2f,.2f,.3f,.3f),image(.5f,.5f,.7f,.7f))
        assertEquals(1,alignmentObjects(shapes,setOf(0),SelectionBounds(0f,0f,1f,1f)).size)
        val offscreen = snapObjectResize(shapes,setOf(0),SelectionBounds(.2f,.2f,.398f,.398f),
            2,-1,false,.006f,.006f,page,visible = SelectionBounds(0f,0f,.4f,.4f))
        assertTrue(offscreen.equalGuides.sizes.isEmpty())
    }

    @Test fun gridAndVerticesWinBeforeEqualGuidesAndEqualSizeBeatsPlainAxes() {
        val objects = listOf(image(.3f,.3f,.4f,.4f), image(.7f,.7f,.9f,.85f), image(.498f,.1f,.6f,.2f))
        val proposed = SelectionBounds(.3f,.3f,.498f,.448f)
        val size = snapObjectResize(objects,setOf(0),proposed,2,-1,false,.006f,.006f,page)
        assertEquals(.5f,size.bounds.maxX,1e-6f)
        assertEquals(2,size.equalGuides.sizes.size)
        val grid = paperSnapGeometry(PageTemplate.GRID,PaperStyle(),page)!!
        val paper = snapObjectResize(objects,setOf(0),proposed,2,-1,false,.012f,.012f,page,grid)
        assertEquals(AlignmentTargetKind.PAPER_GRID, paper.alignmentX!!.kind)
        assertTrue(paper.equalGuides.sizes.isEmpty())
        val shape = ShapeSpec(ShapeKind.LINE,listOf(InkPoint(.497f,.447f),InkPoint(.8f,.9f)))
        val vertex = snapObjectResize(objects + Ink(shape.outline(1f,page),0,1f,InkTool.SHAPE,shape),
            setOf(0),proposed,2,-1,false,.006f,.006f,page)
        assertEquals(.497f, vertex.bounds.maxX,1e-6f)
        assertTrue(vertex.equalGuides.sizes.isEmpty())
        val row = listOf(image(.604f,.2f,.704f,.3f),image(.1f,.2f,.2f,.3f),image(.35f,.2f,.45f,.3f))
        val gridMove = snapObjectMove(row,setOf(0),0f,0f,.006f,.006f,page,grid)
        assertEquals(AlignmentTargetKind.PAPER_GRID,gridMove.alignmentX!!.kind)
        assertTrue(gridMove.equalGuides.spacing.isEmpty())
    }

    @Test fun rotatedFrameMatchesSizeAndKeepsItsOppositeCorner() {
        for (angle in listOf(0f,.2f,.7853982f)) {
            val spec = ShapeSpec(ShapeKind.RECTANGLE,listOf(InkPoint(.2f,.2f),InkPoint(.3f,.3f)),rotation = angle)
            val ink = Ink(spec.outline(1f,page),0,1f,InkTool.SHAPE,spec)
            val corners = spec.frameCorners(page)
            val raw = corners[2].copy(x = corners[2].x + .03f, y = corners[2].y + .02f)
            val proposed = spec.moveHandle(2,raw,1f,page,true).menuBounds(page)
            val target = image(.7f,.7f,.7f+proposed.extent(true)+.002f,.95f)
            val result = snapFrameResize(listOf(ink,target),0,2,raw,true,.006f,.006f,page,null,null)
            assertEquals(proposed.extent(true)+.002f,result.shape.menuBounds(page).extent(true),1e-5f)
            val fixed = result.shape.frameCorners(page)[0]
            assertEquals(corners[0].x,fixed.x,1e-5f)
            assertEquals(corners[0].y,fixed.y,1e-5f)
            assertEquals(1,result.equalGuides.sizes.size)
        }
    }

    @Test fun clampedResizeDoesNotShowAnUnachievableSizeMatch() {
        val strokes = listOf(image(.85f,.3f,.95f,.4f),image(.1f,.6f,.252f,.7f))
        val result = snapObjectResize(strokes,setOf(0),SelectionBounds(.85f,.3f,1f,.4f),2,-1,
            false,.006f,.006f,page)
        assertTrue(result.equalGuides.sizes.none { it.width })
        assertTrue(result.bounds.maxX <= 1f)
    }
}
