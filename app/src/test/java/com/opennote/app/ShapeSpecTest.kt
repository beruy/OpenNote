package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import org.junit.Assert.*
import org.junit.Test

class ShapeSpecTest {
    private fun page(p: InkPoint) = InkPoint(p.x * PAGE_WIDTH, p.y * PAGE_HEIGHT)
    private fun ctrl(x: Float, y: Float) = controlPoint(InkPoint(x, y))
    private fun assertSameOutline(expected: List<InkPoint>, actual: List<InkPoint>) {
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (e, a) ->
            assertEquals(e.x, a.x, 1e-4f)
            assertEquals(e.y, a.y, 1e-4f)
        }
    }

    @Test fun unrotatedSpecMatchesTheShapeTool() {
        for (kind in ShapeKind.entries.filter { it.drawable }) {
            val spec = shapeSpecFromFrame(kind, listOf(ctrl(100f, 200f), ctrl(400f, 500f)))
            assertSameOutline(shapeOutline(kind, InkPoint(100f, 200f), InkPoint(400f, 500f), 4f), spec.outline(4f))
        }
    }

    @Test fun rotationTurnsTheShapeAboutItsCentre() {
        val spec = ShapeSpec(ShapeKind.RECTANGLE, listOf(ctrl(400f, 600f), ctrl(600f, 700f)), (PI / 2).toFloat())
        val corners = spec.outline(4f).map(::page)
        assertEquals(450f, corners.minOf { it.x }, 0.05f)
        assertEquals(550f, corners.maxOf { it.x }, 0.05f)
        assertEquals(550f, corners.minOf { it.y }, 0.05f)
        assertEquals(750f, corners.maxOf { it.y }, 0.05f)
    }

    @Test fun polygonOutlineIsClosed() {
        val spec = ShapeSpec(ShapeKind.POLYGON, listOf(ctrl(100f, 100f), ctrl(300f, 120f), ctrl(200f, 300f)))
        val outline = spec.outline(4f)
        assertEquals(4, outline.size)
        assertEquals(outline.first(), outline.last())
    }

    @Test fun invalidDefinitionsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { ShapeSpec(ShapeKind.RECTANGLE, listOf(ctrl(1f, 1f))) }
        assertThrows(IllegalArgumentException::class.java) { ShapeSpec(ShapeKind.POLYGON, listOf(ctrl(1f, 1f), ctrl(2f, 2f))) }
        assertThrows(IllegalArgumentException::class.java) {
            ShapeSpec(ShapeKind.LINE, listOf(ctrl(1f, 1f), ctrl(2f, 2f)), Float.NaN)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ShapeSpec(ShapeKind.LINE, listOf(InkPoint(0f, 0f), InkPoint(5f, 0f)))
        }
    }

    @Test fun lassoMoveAndResizeKeepTheDefinitionInStepWithTheOutline() {
        val spec = ShapeSpec(ShapeKind.RECTANGLE, listOf(ctrl(200f, 300f), ctrl(400f, 450f)))
        val ink = Ink(spec.outline(4f), 0, 4f, InkTool.SHAPE, spec)
        val moved = NoteDocument().add(ink).transform(setOf(0), 0.1f, 0.05f, 1.5f).strokes.single()
        assertNotEquals(spec, moved.shape)
        assertSameOutline(moved.points, moved.shape!!.outline(moved.width))
    }

    @Test fun resizedArrowMatchesItsRegeneratedOutline() {
        val spec = ShapeSpec(ShapeKind.ARROW, listOf(ctrl(200f, 300f), ctrl(500f, 400f)))
        val ink = Ink(spec.outline(4f), 0, 4f, InkTool.SHAPE, spec)
        val resized = NoteDocument().add(ink).transform(setOf(0), 0f, 0f, 2f).strokes.single()
        assertSameOutline(resized.points, resized.shape!!.outline(resized.width))
    }

    @Test fun eraserHitsInsideFilledShapesButNotOutlines() {
        val spec = ShapeSpec(ShapeKind.RECTANGLE, listOf(ctrl(200f, 300f), ctrl(600f, 700f)))
        val middle = InkPoint(400f, 500f)
        val filled = Ink(spec.outline(4f), 0, 4f, InkTool.FILLED_SHAPE, spec)
        val outline = filled.copy(tool = InkTool.SHAPE)
        assertTrue(filled.hitByEraser(middle, middle, PAGE_WIDTH, PAGE_HEIGHT, 5f))
        assertFalse(outline.hitByEraser(middle, middle, PAGE_WIDTH, PAGE_HEIGHT, 5f))
        val outside = InkPoint(800f, 500f)
        assertFalse(filled.hitByEraser(outside, outside, PAGE_WIDTH, PAGE_HEIGHT, 5f))
    }

    @Test fun definitionsSurviveSaveAndReload() {
        val spec = ShapeSpec(ShapeKind.ELLIPSE, listOf(ctrl(-50f, 300f), ctrl(400f, 500f)), 0.3f)
        val polygon = ShapeSpec(ShapeKind.POLYGON, listOf(ctrl(100f, 100f), ctrl(300f, 120f), ctrl(200f, 300f)))
        val note = NoteDocument()
            .add(Ink(spec.outline(4f), 0, 4f, InkTool.FILLED_SHAPE, spec))
            .add(Ink(polygon.outline(4f), 0, 4f, InkTool.SHAPE, polygon))
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(note, it) }.toByteArray()
        assertEquals(note, NoteCodec.read(ByteArrayInputStream(bytes)))
    }

    @Test fun shapesFromVersionFourStayPlainOutlines() {
        val bytes = ByteArrayOutputStream()
        val out = java.io.DataOutputStream(bytes)
        out.writeInt(0x4F4E4F54); out.writeInt(4); out.writeInt(0); out.writeFloat(5f)
        out.writeInt(DEFAULT_HIGHLIGHTER_COLOR); out.writeByte(0)
        out.writeInt(1); out.writeInt(0); out.writeFloat(4f); out.writeByte(InkTool.SHAPE.ordinal)
        out.writeInt(2); out.writeFloat(0.1f); out.writeFloat(0.1f); out.writeFloat(1f)
        out.writeFloat(0.3f); out.writeFloat(0.1f); out.writeFloat(1f)
        out.writeInt(0); out.writeInt(0)
        val ink = NoteCodec.read(ByteArrayInputStream(bytes.toByteArray())).strokes.single()
        assertEquals(InkTool.SHAPE, ink.tool)
        assertNull(ink.shape)
    }
}
