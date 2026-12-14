package com.opennote.app

import java.io.*
import kotlin.math.PI
import org.junit.Assert.*
import org.junit.Test

class ExtendedShapesTest {
    private val controls = listOf(InkPoint(0.2f, 0.2f), InkPoint(0.8f, 0.7f))
    private fun ink(spec: ShapeSpec) = Ink(spec.outline(4f), 0xFF2456D9.toInt(), 4f, InkTool.SHAPE, spec)

    @Test fun oldShapeOrdinalsStayFixedAndEveryNewShapeIsInTheGalleryOnce() {
        val old = listOf("LINE", "ARROW", "RECTANGLE", "ELLIPSE", "TRIANGLE", "POLYGON", "DIAMOND", "PARALLELOGRAM",
            "TRAPEZOID", "BLOCK_ARROW", "STAR", "HEXAGON", "CYLINDER", "AXES", "CURVE", "SINE", "COSINE", "PARABOLA", "CUBIC", "AXES_3D",
            "RIGHT_TRIANGLE", "HEART", "PENTAGON", "OCTAGON", "SPEECH_BUBBLE", "CROSS", "MOON", "CLOUD", "CUBE", "CONE", "PYRAMID", "SPHERE", "RECIPROCAL", "LOGARITHM", "ARC")
        assertEquals(old, ShapeKind.entries.take(old.size).map { it.name })
        val gallery = shapeGroups.flatMap { it.second }
        assertEquals(gallery.size, gallery.distinct().size)
        assertEquals(ShapeKind.entries.filter { it.drawable }.toSet(), gallery.toSet())
    }

    @Test fun openArcIsNotASectorAndItsSweepCanBeEditedAfterRotation() {
        val arc = ShapeSpec(ShapeKind.OPEN_ARC, controls, rotation = (PI / 7).toFloat())
        assertFalse(arc.kind.canFill); assertFalse(arc.kind.roundable)
        assertNotEquals(arc.outline(4f).first(), arc.outline(4f).last())
        assertEquals(0.25f, arc.detail, 0f)
        val sector = ShapeSpec(ShapeKind.ARC, controls)
        assertEquals(sector.outline(4f).first(), sector.outline(4f).last())
        val changed = arc.copy(detail = 0.75f)
        val handle = changed.handles(4f).single { it.index == ARC_ANGLE_HANDLE }
        assertEquals(0.75f, arc.moveHandle(handle.index, handle.point, 4f).detail, 0.0001f)
        assertEquals(0.75f, startDetail(ShapeKind.OPEN_ARC, 0.75f), 0f)
        assertEquals(0.6f, startDetail(ShapeKind.ARC, 0.6f), 0f)
    }

    @Test fun regularPolygonsHaveThreeToSeventyTwoCornersAndCanRound() {
        for (n in listOf(3, 5, 24, 72)) {
            val polygon = ShapeSpec(ShapeKind.REGULAR_POLYGON, controls, corners = n)
            val points = polygon.outline(4f)
            assertEquals(n + 1, points.size)
            assertEquals(points.first(), points.last())
            assertTrue(polygon.copy(rounding = 0.4f).outline(4f).size > points.size)
        }
        assertThrows(IllegalArgumentException::class.java) { ShapeSpec(ShapeKind.REGULAR_POLYGON, controls, corners = 73) }
    }

    @Test fun allNewShapesSupportReversedFramesAndFiniteRotatedOutlines() {
        for (kind in ShapeKind.entries.drop(ShapeKind.ARC.ordinal + 1)) {
            val spec = shapeSpecFromFrame(kind, controls, rotation = 0.4f)
            assertTrue(spec.outline(4f).all { it.x.isFinite() && it.y.isFinite() && it.x in 0f..1f && it.y in 0f..1f })
            if (kind != ShapeKind.VECTOR && !kind.editsPoints) assertEquals(spec.outline(4f), spec.copy(controls = controls.reversed()).outline(4f))
        }
    }

    @Test fun headsAreIndependentContoursAndNoneRemovesTheLegacyArrowHead() {
        val line = ShapeSpec(ShapeKind.ARROW, controls, startHead = LineHead.CIRCLE, endHead = LineHead.SQUARE)
        val drawn = ink(line)
        assertEquals(2 + 25 + 5, drawn.points.size)
        assertEquals(setOf(0, 2, 27), drawn.points.indices.filter { drawn.startsContour(it) }.toSet())
        assertEquals(2, line.copy(startHead = LineHead.NONE, endHead = LineHead.NONE).outline(4f).size)
        assertEquals(5, ShapeSpec(ShapeKind.ARROW, controls).outline(4f).size)
        for (head in LineHead.entries) {
            assertEquals(lineHeadPointCount(head), lineHeadOutline(head, InkPoint(10f, 10f), InkPoint(100f, 50f), 4f).size)
        }
    }

    @Test fun threeDimensionalSilhouettesRemoveInteriorLinesAndKeepTheFrame() {
        for (kind in ShapeKind.entries.filter { it.isThreeDimensional }) {
            val spec = shapeSpecFromFrame(kind, controls)
            val full = spec.outline(4f); val outside = spec.copy(show3dLines = false).outline(4f)
            assertNotEquals(full, outside)
            assertTrue(outside.all { it.x in 0.19f..0.81f && it.y in 0.19f..0.71f })
            val resized = spec.copy(show3dLines = false, squareCaps = true).moveHandle(2, InkPoint(0.9f,0.8f),4f)
            assertFalse(resized.show3dLines); assertTrue(resized.squareCaps)
        }
    }

    @Test fun currentVersionRoundTripsSettingsAndOneUndoRestoresTheOldShape() {
        val original = NoteDocument().add(ink(ShapeSpec(ShapeKind.CURVE, controls)))
        val style = ShapeStyle(startHead = LineHead.TRIANGLE, endHead = LineHead.CIRCLE, squareCaps = true, show3dLines = false)
        val edited = original.replace(mapOf(0 to style.apply(original.strokes[0])))
        assertEquals(original.undo.size + 1, edited.undo.size)
        assertEquals(original.strokes, edited.undoLast().strokes)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(edited,it) }.toByteArray()
        assertEquals(19, DataInputStream(ByteArrayInputStream(bytes)).let { it.readInt();it.readInt() })
        val restored = NoteCodec.read(ByteArrayInputStream(bytes))
        assertEquals(edited,restored)
        assertEquals(style,ShapeStyle.from(restored.strokes.single()))
        assertEquals(restored.strokes.single().points,restored.strokes.single().shape!!.outline(style.width))
    }

    @Test fun movingAPolygonVertexKeepsLineCapsAndRegularPolygonCountsSurviveSaving() {
        val polygon = ShapeSpec(ShapeKind.POLYGON, listOf(InkPoint(0.2f,0.2f),InkPoint(0.7f,0.2f),InkPoint(0.5f,0.7f)), squareCaps=true)
        assertTrue(polygon.moveHandle(1,InkPoint(0.8f,0.3f),4f).squareCaps)
        val many = ink(ShapeSpec(ShapeKind.REGULAR_POLYGON,controls,corners=72,rounding=0.3f))
        val note = NoteDocument().add(many)
        val bytes=ByteArrayOutputStream().also { NoteCodec.write(note,it) }
        assertEquals(note,NoteCodec.read(ByteArrayInputStream(bytes.toByteArray())))
    }

    @Test fun legacyVersionFifteenKeepsItsOriginalArrowAppearance() {
        val note=NoteDocument(); val arrow=ink(ShapeSpec(ShapeKind.ARROW,controls))
        val bytes=ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeInt(0x4F4E4F54);writeInt(15);writeInt(note.color);writeFloat(note.width);writeInt(note.highlighterColor)
            writeByte(0);writeBoolean(false);writeInt(note.paperStyle.color);writeInt(note.paperStyle.rulingColor);writeFloat(1f)
            writeFloat(note.pageSize.width);writeFloat(note.pageSize.height);writeBoolean(false);writeInt(0);writeInt(1)
            writeInt(arrow.color);writeFloat(arrow.width);writeByte(InkTool.SHAPE.ordinal);writeBoolean(true)
            writeByte(ShapeKind.ARROW.ordinal);writeFloat(0f);writeInt(2)
            controls.forEach { writeFloat(it.x);writeFloat(it.y) }
            writeFloat(0.5f);writeInt(5);writeFloat(0f);writeInt(0)
            writeByte(0);writeBoolean(false);writeUTF("");writeInt(-1);writeBoolean(false);writeByte(0)
            repeat(4) { writeBoolean(false) };writeByte(0);writeByte(0);writeBoolean(false);writeBoolean(false)
            writeFloat(1f);writeBoolean(false);writeInt(arrow.points.size)
            arrow.points.forEach { writeFloat(it.x);writeFloat(it.y);writeFloat(it.pressure) }
            writeInt(0);writeInt(0)
        }
        val restored=NoteCodec.read(ByteArrayInputStream(bytes.toByteArray())).strokes.single()
        assertEquals(arrow,restored)
        assertEquals(LineHead.DEFAULT,restored.shape!!.endHead)
        assertTrue(restored.shape.show3dLines);assertFalse(restored.shape.squareCaps)
    }
}
