package com.opennote.app

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.*
import org.junit.Test

class ObjectLockTest {
    private val line = Ink(listOf(InkPoint(0.2f,0.3f),InkPoint(0.7f,0.3f)),123,3f)
    private val lasso = listOf(InkPoint(0f,0f),InkPoint(1f,0f),InkPoint(1f,1f),InkPoint(0f,1f))
    private fun reload(note: NoteDocument): NoteDocument {
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(note,it) }.toByteArray()
        return NoteCodec.read(bytes.inputStream())
    }
    @Test fun locksPersistAreUndoableAndProtectAgainstEditing() {
        val note = NoteDocument().add(line)
        val locked = note.lockObjects(setOf(0),true)
        assertTrue(locked.strokes.single().locked)
        assertEquals(locked,reload(locked))
        assertEquals(note.strokes,locked.undoLast().strokes)
        assertEquals(locked.strokes,locked.undoLast().redoLast().strokes)
        assertEquals(locked,locked.erase(setOf(0)))
        assertEquals(locked,locked.transform(setOf(0),0.1f,0.1f,1.2f))
        assertEquals(locked,locked.rotateObjects(setOf(0),90f))
        assertEquals(note.strokes,locked.lockObjects(setOf(0),false).strokes)
    }
    @Test fun lockedSelectionCanBeEnabledWithoutSelectingPdfBackgrounds() {
        val userLocked = line.copy(locked = true)
        val background = line.copy(tool = InkTool.IMAGE,locked = true,isBackground = true)
        assertTrue(selectByLasso(listOf(userLocked,background),lasso).isEmpty())
        assertEquals(setOf(0),selectByLasso(listOf(userLocked,background),lasso,SelectionOptions(includeLocked = true)))
        val note = NoteDocument().addAll(listOf(userLocked,background))
        val unlocked = note.lockObjects(setOf(0,1),false)
        assertFalse(unlocked.strokes[0].locked)
        assertTrue(unlocked.strokes[1].locked)
        assertTrue(reload(unlocked).strokes[1].isBackground)
    }
    @Test fun legacyVersionNineLockedImagesMigrateAsProtectedBackgrounds() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeInt(0x4F4E4F54);writeInt(9);writeInt(123);writeFloat(3f)
            writeInt(DEFAULT_HIGHLIGHTER_COLOR);writeByte(0);writeBoolean(false)
            writeInt(0xFFFFFFFF.toInt());writeInt(0xFFC9D6EA.toInt());writeFloat(1f)
            writeInt(0);writeInt(1)
            writeInt(123);writeFloat(1f);writeByte(InkTool.IMAGE.ordinal)
            writeBoolean(false);writeByte(0);writeBoolean(false);writeUTF("")
            writeInt(-1);writeBoolean(true);writeByte(0)
            repeat(4) { writeBoolean(false) };writeByte(0);writeByte(0);writeBoolean(false)
            writeInt(1);writeFloat(0.5f);writeFloat(0.5f);writeFloat(1f)
            writeInt(0);writeInt(0)
        }
        val note = NoteCodec.read(bytes.toByteArray().inputStream())
        assertTrue(note.strokes.single().isBackground)
        assertEquals(note,note.lockObjects(setOf(0),false))
    }
    @Test fun croppedFrameUsesImageLocalAxesAfterRotationAndReflection() {
        val rotated = listOf(InkPoint(0.6f,0.2f),InkPoint(0.6f,0.7f),InkPoint(0.2f,0.7f),InkPoint(0.2f,0.2f))
        val cropped = cropFrame(rotated,ImageCrop(left = 0.5f))
        assertEquals(0.6f,cropped[0].x,0.00001f);assertEquals(0.45f,cropped[0].y,0.00001f)
        val image = line.copy(points = rotated,tool = InkTool.IMAGE)
        assertEquals(image,image.flippedImage(true).flippedImage(true))
        assertEquals(image,image.flippedImage(false).flippedImage(false))
        assertEquals(image.copy(locked = true),image.copy(locked = true).flippedImage(true))
        assertThrows(IllegalArgumentException::class.java) { ImageCrop(left = 1f) }
        assertThrows(IllegalArgumentException::class.java) { ImageCrop(right = Float.NaN) }
    }
}
