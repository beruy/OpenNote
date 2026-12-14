package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.*
import org.junit.Test

class ObjectGroupsTest {
    private fun box(x: Float, y: Float) = Ink(objectPoints(x, y, x + 0.1f, y + 0.1f), 0, 4f)
    private val original = NoteDocument().addAll(listOf(box(0.1f, 0.1f), box(0.4f, 0.3f), box(0.8f, 0.7f)))

    @Test fun aGroupSelectsAndMovesTogetherAndUndoRestoresItsMembership() {
        val grouped = original.groupObjects(setOf(0, 1), "group")
        assertEquals(setOf(0, 1), withContents(grouped.strokes, setOf(1)))
        val moved = grouped.transform(withContents(grouped.strokes, setOf(0)), 0.03f, 0f, 1f)
        assertEquals(0.13f, moved.strokes[0].points[0].x, 0.00001f)
        assertEquals(0.43f, moved.strokes[1].points[0].x, 0.00001f)
        assertEquals(original.strokes, grouped.undoLast().strokes)
        val split = grouped.ungroupObjects(setOf(0))
        assertTrue(split.strokes.all { it.groupId == null })
        assertEquals(grouped.strokes, split.undoLast().strokes)
    }
    @Test fun groupsSurviveSavingAndCopiesReceiveIndependentIds() {
        val grouped = original.groupObjects(setOf(0, 1), "group")
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(grouped, it) }.toByteArray()
        assertEquals(grouped, NoteCodec.read(ByteArrayInputStream(bytes)))
        val copied = grouped.strokes.withFreshGroups()
        assertEquals(copied[0].groupId, copied[1].groupId)
        assertNotEquals("group", copied[0].groupId)
        assertNull(copied[2].groupId)
        assertEquals("group", grouped.strokes[0].groupId)
    }
    @Test fun alignmentAndDistributionUseOneUndoStep() {
        val left = original.alignObjects(setOf(0, 1, 2), ObjectAlignment.LEFT)
        left.strokes.forEach { assertEquals(0.1f, it.points[0].x, 0.00001f) }
        assertEquals(original.strokes, left.undoLast().strokes)
        val distributed = original.alignObjects(setOf(0, 1, 2), ObjectAlignment.SPACE_X)
        val boxes = distributed.strokes.map { selectionBounds(listOf(it), setOf(0))!! }
        assertEquals(boxes[1].minX - boxes[0].maxX, boxes[2].minX - boxes[1].maxX, 0.00001f)
        assertEquals(original.strokes, distributed.undoLast().strokes)
    }
    @Test fun groupsAreSingleAlignmentUnitsAndLockedGroupsStayTogether() {
        val grouped = original.groupObjects(setOf(0, 1), "group")
        val aligned = grouped.alignObjects(setOf(0, 1, 2), ObjectAlignment.TOP)
        assertEquals(0.2f, aligned.strokes[1].points[0].y - aligned.strokes[0].points[0].y, 0.00001f)
        val locked = grouped.copy(strokes = grouped.strokes.mapIndexed { i, ink -> if (i == 0) ink.copy(locked = true) else ink })
        assertSame(locked, locked.alignObjects(setOf(0, 1, 2), ObjectAlignment.LEFT))
    }
    @Test fun aGroupedContainerKeepsItsContentsWithoutHidingExternalMembersWhenFolded() {
        val sticky = stickyNote(InkPoint(0.3f, 0.3f), PageSize()).copy(groupId = "group")
        val inside = box(0.29f, 0.29f)
        val outside = box(0.8f, 0.8f).copy(groupId = "group")
        val inks = listOf(sticky, inside, outside)
        assertEquals(setOf(0, 1, 2), withContents(inks, setOf(2)))
        val folded = sticky.foldedSticky(PageSize())
        assertFalse(2 in hiddenByFoldedStickies(listOf(folded, inside, outside)))
    }
    @Test fun versionFourteenHasNoGroupField() {
        val stream = ByteArrayOutputStream()
        val out = DataOutputStream(stream)
        val note = NoteDocument(); val ink = box(0.2f, 0.2f)
        out.writeInt(0x4F4E4F54); out.writeInt(14)
        out.writeInt(note.color); out.writeFloat(note.width); out.writeInt(note.highlighterColor)
        out.writeByte(0); out.writeBoolean(false)
        out.writeInt(note.paperStyle.color); out.writeInt(note.paperStyle.rulingColor); out.writeFloat(1f)
        out.writeFloat(note.pageSize.width); out.writeFloat(note.pageSize.height); out.writeBoolean(false)
        out.writeInt(0); out.writeInt(1)
        out.writeInt(ink.color); out.writeFloat(ink.width); out.writeByte(0)
        out.writeBoolean(false); out.writeByte(0); out.writeBoolean(false); out.writeUTF(""); out.writeInt(-1)
        out.writeBoolean(false); out.writeByte(0); repeat(4) { out.writeBoolean(false) }
        out.writeByte(0); out.writeByte(0); out.writeBoolean(false); out.writeBoolean(false); out.writeFloat(1f)
        out.writeInt(ink.points.size)
        ink.points.forEach { out.writeFloat(it.x); out.writeFloat(it.y); out.writeFloat(it.pressure) }
        out.writeInt(0); out.writeInt(0)
        assertEquals(listOf(ink), NoteCodec.read(ByteArrayInputStream(stream.toByteArray())).strokes)
    }
}
