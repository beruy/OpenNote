package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.*
import org.junit.Test

class ShapeEditingTest {
    private fun spec(kind: ShapeKind) = shapeSpecFromFrame(kind, listOf(InkPoint(0.2f, 0.2f), InkPoint(0.6f, 0.5f)))
    private fun ink(shape: ShapeSpec) = Ink(shape.outline(4f), 0xFF2456D9.toInt(), 4f, InkTool.SHAPE, shape)
    private fun roundTrip(note: NoteDocument): NoteDocument {
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(note, it) }.toByteArray()
        return NoteCodec.read(ByteArrayInputStream(bytes))
    }

    @Test fun galleryShapesProduceFiniteOutlinesInBothDragDirections() {
        ShapeKind.entries.filter { it.drawable }.forEach { kind ->
            val shape = spec(kind)
            listOf(shape, shape.copy(controls = shape.controls.reversed()), shapeSpecFromFrame(kind,listOf(InkPoint(0.2f,0.2f),InkPoint(0.6f,0.5f)),rotation=0.7f)).forEach {
                assertTrue(kind.label, it.outline(5f).size >= 2)
                assertTrue(it.outline(5f).all { p -> p.x.isFinite() && p.y.isFinite() && p.x in 0f..1f && p.y in 0f..1f })
            }
        }
    }

    @Test fun stylingAndVertexEditingAreSeparateUndoStepsAfterReload() {
        val original = ink(spec(ShapeKind.TRIANGLE))
        val style = ShapeStyle(0xAA123456.toInt(), 9f, ShapeLineStyle.DASH_DOT, 0x80FF9900.toInt())
        val styled = style.apply(original)
        val changedSpec = styled.shape!!.moveHandle(0, InkPoint(0.3f, 0.1f), styled.width)
        val edited = styled.copy(shape = changedSpec, points = changedSpec.outline(styled.width))
        val note = roundTrip(NoteDocument().add(original).replace(mapOf(0 to styled)).replace(mapOf(0 to edited)))
        assertEquals(edited, note.strokes.single())
        assertEquals(styled, note.undoLast().strokes.single())
        assertEquals(original, note.undoLast().undoLast().strokes.single())
        assertEquals(note, note.undoLast().redoLast())
        // A frame corner resizes the triangle; it stays a triangle (Notewise style).
        assertEquals(ShapeKind.TRIANGLE, changedSpec.kind)
        assertEquals(0.3f, changedSpec.frameCorners().first().x, 1e-4f); assertEquals(0.1f, changedSpec.frameCorners().first().y, 1e-4f)
    }

    @Test fun blockArrowHeadAndShaftHaveTheirOwnHandles() {
        val arrow = spec(ShapeKind.BLOCK_ARROW)
        val handles = arrow.handles(4f)
        val head = handles.single { it.index == ARROW_HEAD_HANDLE }.point
        // Sliding the head handle back to the tail turns the arrow into a triangle, still a block arrow.
        val triangle = arrow.moveHandle(ARROW_HEAD_HANDLE, InkPoint(arrow.controls.minOf { it.x }, head.y), 4f)
        assertEquals(ShapeKind.BLOCK_ARROW, triangle.kind); assertEquals(0f, triangle.detail, 1e-4f)
        val shaft = handles.single { it.index == ARROW_SHAFT_HANDLE }.point
        val thicker = arrow.moveHandle(ARROW_SHAFT_HANDLE, InkPoint(shaft.x, shaft.y - 0.02f), 4f)
        assertTrue(thicker.corners > arrow.corners); assertEquals(arrow.detail, thicker.detail, 0f)
        assertEquals(4, handles.count { it.index in 0..3 })
    }

    @Test fun rotatedEllipseResizeKeepsOppositeHandleFixed() {
        val ellipse = spec(ShapeKind.ELLIPSE).copy(rotation = 0.6f)
        // Corners are clockwise from the top left, so corner 2 is opposite corner 0.
        val fixed = ellipse.handles(4f)[2].point
        val target = InkPoint(0.2f, 0.25f)
        val edited = ellipse.moveHandle(0, target, 4f)
        val handles = edited.handles(4f)
        assertEquals(fixed.x, handles[2].point.x, 0.00001f)
        assertEquals(fixed.y, handles[2].point.y, 0.00001f)
        assertEquals(target.x, handles[0].point.x, 0.00001f)
        assertEquals(target.y, handles[0].point.y, 0.00001f)
    }

    @Test fun parameterHandlesAreStableAndChangeGeometry() {
        listOf(ShapeKind.STAR, ShapeKind.SINE, ShapeKind.COSINE, ShapeKind.CURVE).forEach { kind ->
            val shape = spec(kind)
            val handle = shape.handles(4f).single { it.index == -1 }
            assertEquals(shape.detail, shape.moveHandle(-1, handle.point, 4f).detail, 0.00001f)
            val moved = shape.moveHandle(-1, InkPoint(0.4f, 0.2f), 4f)
            assertNotEquals(shape.outline(4f), moved.outline(4f))
            assertTrue(moved.detail in 0f..1f)
        }
    }

    @Test fun stylesAndParametersSurviveLassoAndPageDuplication() {
        val shape = spec(ShapeKind.STAR).copy(detail = 0.25f, corners = 8)
        val original = ShapeStyle(line = ShapeLineStyle.DOTTED, fill = 0x44FFAA00).apply(ink(shape))
        val note = NoteDocument().add(original).transform(setOf(0), 0.05f, 0.05f, 1.2f)
        val restored = roundTrip(note).strokes.single()
        assertEquals(original.fillColor, restored.fillColor)
        assertEquals(original.lineStyle, restored.lineStyle)
        assertEquals(8, restored.shape!!.corners)
        assertEquals(0.25f, restored.shape.detail)
        restored.points.zip(restored.shape.outline(restored.width)).forEach { (a, b) ->
            assertEquals(a.x, b.x, 0.00001f); assertEquals(a.y, b.y, 0.00001f)
        }
        val notebook = Notebook(listOf(note)).duplicatePage(0)
        assertEquals(note.strokes, notebook.pages[1].strokes)
        assertTrue(notebook.pages[1].undo.isEmpty())
    }

    @Test fun openShapesCannotAcquireFill() {
        ShapeKind.entries.filter { !it.canFill }.forEach { kind ->
            val styled = ShapeStyle(fill = 0xFFFF8800.toInt()).apply(ink(spec(kind)))
            assertEquals(InkTool.SHAPE, styled.tool)
            assertNull(styled.fillColor)
        }
    }

    @Test fun versionFiveDefinitionsOpenWithLegacyStyleDefaults() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeInt(0x4F4E4F54); writeInt(5); writeInt(0); writeFloat(3f)
            writeInt(DEFAULT_HIGHLIGHTER_COLOR); writeByte(0); writeInt(1)
            writeInt(0xFF2456D9.toInt()); writeFloat(4f); writeByte(InkTool.FILLED_SHAPE.ordinal)
            writeBoolean(true); writeByte(ShapeKind.RECTANGLE.ordinal); writeFloat(0f); writeInt(2)
            writeFloat(0.2f); writeFloat(0.2f); writeFloat(0.6f); writeFloat(0.5f)
            val points = spec(ShapeKind.RECTANGLE).outline(4f)
            writeInt(points.size)
            points.forEach { writeFloat(it.x); writeFloat(it.y); writeFloat(it.pressure) }
            writeInt(0); writeInt(0)
        }
        val note = NoteCodec.read(ByteArrayInputStream(bytes.toByteArray()))
        val restored = note.strokes.single()
        assertEquals(ShapeLineStyle.SOLID, restored.lineStyle)
        assertNull(restored.fillColor)
        assertEquals(0.5f, restored.shape!!.detail)
        assertEquals(note, roundTrip(note))
    }

    @Test fun invalidParametersAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { spec(ShapeKind.STAR).copy(corners = 100) }
        assertThrows(IllegalArgumentException::class.java) { spec(ShapeKind.SINE).copy(detail = Float.NaN) }
    }
}
