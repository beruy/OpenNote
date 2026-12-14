package com.opennote.app

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderHomeTest {
    private fun book(id: String, folder: String = "") = NamedNotebook(id, id, Notebook(listOf(NoteDocument())), folder = folder)

    @Test fun folderColourSurvivesSaveAndLoad() {
        val library = NotebookLibrary(listOf(book("b")), "b").addFolder("Chemistry").let { it.colorFolder(it.folders.single(), FOLDER_COLORS[2]) }
        val bytes = ByteArrayOutputStream().also { NotebookLibraryCodec.write(library, it) }.toByteArray()
        val read = NotebookLibraryCodec.read(bytes.inputStream())
        assertEquals(FOLDER_COLORS[2], read.folderInfo(read.folders.single())!!.color)
    }

    @Test fun versionThreeLibrariesStillOpen() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeInt(0x4F4E4C42); writeInt(3); writeInt(0); writeUTF("")
            writeInt(1); writeUTF("f1")
            writeInt(1); writeUTF("f1"); writeUTF("Biology"); writeUTF("")
            flush()
        }
        val read = NotebookLibraryCodec.read(bytes.toByteArray().inputStream())
        val folder = read.folderInfo("f1")!!
        assertEquals("Biology", folder.name); assertEquals(0, folder.color)
        assertTrue(folder.displayColor() in FOLDER_COLORS)
    }

    @Test fun badgeIsEmojiOrFirstLetter() {
        assertEquals("B", folderBadge("biology"))
        assertEquals("🎹", folderBadge("🎹 Scores")); assertEquals("Scores", folderLabel("🎹 Scores"))
        assertEquals("Chemistry", folderLabel("Chemistry"))
        assertEquals("📚", folderBadge("📚Readings"))
    }
}
