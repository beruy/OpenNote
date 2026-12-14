package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import androidx.compose.ui.unit.*
import org.junit.Assert.*
import org.junit.Test

class ShapeInteractionTest {
    private val frame=listOf(InkPoint(0.2f,0.2f),InkPoint(0.8f,0.7f))
    private fun ink(spec: ShapeSpec)=Ink(spec.outline(4f),0xFF2456D9.toInt(),4f,InkTool.SHAPE,spec)

    @Test fun compactPanelFollowsToolbarRatherThanWindowCenterAndStaysOnScreen() {
        val anchor=IntRect(500,110,1300,180)
        val provider=ShapePanelPosition(anchor,12)
        val position=provider.calculatePosition(IntRect.Zero,IntSize(1800,2400),LayoutDirection.Ltr,IntSize(600,1000))
        assertEquals(IntOffset(700,110),position)
        for(window in listOf(IntSize(340,640),IntSize(900,500))) {
            val popup=IntSize(300,400)
            val at=provider.calculatePosition(IntRect.Zero,window,LayoutDirection.Rtl,popup)
            assertTrue(at.x>=12 && at.y>=12)
            assertTrue(at.x+popup.width<=window.width-12 && at.y+popup.height<=window.height-12)
        }
    }
    @Test fun pagedGalleryIncludesEveryDrawableKindAndGroupsMathShapesOnTheFirstPage() {
        val all=shapeGalleryPages.flatten()
        assertEquals(all.size,all.distinct().size)
        assertEquals(ShapeKind.entries.filter {it.drawable}.toSet(),all.toSet())
        assertTrue(shapeGalleryPages.all {it.size<=18})
        assertEquals(listOf(ShapeKind.AXES, ShapeKind.BEZIER, ShapeKind.SINE, ShapeKind.COSINE,
            ShapeKind.PARABOLA, ShapeKind.CUBIC), shapeGalleryPages.first().takeLast(6))
    }
    @Test fun quickHeadChangesAreIndependentAndUndoRestoresTheOriginalArrow() {
        val original=NoteDocument().add(ink(ShapeSpec(ShapeKind.ARROW,frame)))
        val style=ShapeStyle.from(original.strokes.single())
        assertEquals(LineHead.NONE,style.effectiveHead(ShapeKind.ARROW,true))
        assertEquals(LineHead.ARROW,style.effectiveHead(ShapeKind.ARROW,false))
        val next=style.withHead(true,LineHead.CIRCLE)
        val changed=original.replace(mapOf(0 to next.apply(original.strokes.single())))
        assertEquals(original.undo.size+1,changed.undo.size)
        assertEquals(original.strokes,changed.undoLast().strokes)
        assertEquals(LineHead.ARROW,next.effectiveHead(ShapeKind.ARROW,false))
        assertEquals(LineHead.CIRCLE,next.effectiveHead(ShapeKind.ARROW,true))
        val swapped=next.swappedHeads(ShapeKind.ARROW)
        assertEquals(LineHead.ARROW,swapped.startHead);assertEquals(LineHead.CIRCLE,swapped.endHead)
    }
    @Test fun editableCurveHasFourIndependentControlsAndPersistsWithoutNewStoredFields() {
        val curve=shapeSpecFromFrame(ShapeKind.BEZIER,frame)
        assertEquals(4,curve.controls.size);assertEquals(4,curve.handles(4f).size)
        val moved=curve.moveHandle(1,InkPoint(0.35f,0.8f),4f)
        assertNotEquals(curve.outline(4f),moved.outline(4f))
        assertEquals(curve.controls[0],moved.controls[0]);assertEquals(curve.controls[3],moved.controls[3])
        val note=NoteDocument().add(ink(moved))
        val bytes=ByteArrayOutputStream().also {NoteCodec.write(note,it)}.toByteArray()
        assertEquals(note,NoteCodec.read(ByteArrayInputStream(bytes)))
        assertEquals(19,java.io.DataInputStream(ByteArrayInputStream(bytes)).let {it.readInt();it.readInt()})
    }
    @Test fun pointEditedShapesDiscardTapsAndSupportPhysicalRotation() {
        for(kind in listOf(ShapeKind.POLYGON,ShapeKind.BEZIER)) {
            val tap=shapeSpecFromFrame(kind,listOf(frame.first(),frame.first()))
            assertEquals(1,tap.outline(4f).size)
            val spec=shapeSpecFromFrame(kind,frame)
            val note=NoteDocument().add(ink(spec))
            val turned=note.rotateObjects(setOf(0),90f)
            assertEquals(0f,turned.strokes.single().shape!!.rotation,0f)
            assertEquals(note.strokes,turned.undoLast().strokes)
            assertEquals(spec.controls.size,turned.strokes.single().shape!!.controls.size)
        }
    }
    @Test fun curveHeadSizeUsesTheWholeCurveInsteadOfOneTinySample() {
        val curve=shapeSpecFromFrame(ShapeKind.BEZIER,frame).copy(endHead=LineHead.ARROW)
        val points=curve.outline(4f)
        val tip=points[96];val wing=points[97]
        assertTrue(kotlin.math.hypot((tip.x-wing.x)*PAGE_WIDTH,(tip.y-wing.y)*PAGE_HEIGHT)>10f)
        assertTrue(ink(curve).startsContour(97))
    }
}
