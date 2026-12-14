package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class LibraryOrganizationTest {
    private fun book(id: String, tags: String, folder: String = "", trashed: Boolean = false) =
        NamedNotebook(id, id, Notebook(), folder = folder, tags = tags, trashed = trashed)

    @Test fun tagsTrimAndDeduplicateWithoutMatchingSubstrings() {
        assertEquals(listOf("Bio", "Class notes"), notebookTags(" Bio, bio, , Class notes, CLASS NOTES "))
        val note = book("A", "Biology, Class notes")
        assertTrue(note.hasTag(" CLASS NOTES "))
        assertFalse(note.hasTag("Bio")); assertFalse(note.hasTag(""))
        assertEquals(notebookTagColor("Class notes"), notebookTagColor(" CLASS NOTES "))
    }

    @Test fun catalogCountsEachNotebookOnceAndExcludesAllKindsOfTrash() {
        val books = listOf(book("A", "Bio, bio, Exams"), book("B", "BIO"), book("C", "Hidden", trashed = true),
            book("D", "Archived", folder = "trash"))
        val library = NotebookLibrary(books, "A", folders = listOf("trash"),
            folderDetails = listOf(FolderInfo("trash", "Trash folder", trashed = true)))
        assertEquals(listOf(LibraryTag("Bio", 2), LibraryTag("Exams", 1)), library.tagCatalog())
    }

    @Test fun customFolderRgbIsOpaqueAndRejectsMalformedValues() {
        assertEquals(0xffa20049.toInt(), parseFolderRgb(" #a20049 "))
        assertEquals(0xff000000.toInt(), parseFolderRgb("000000"))
        listOf("", "FFF", "AARRGGBB", "00FF0011", "GG0000", "#00000", "1234567").forEach {
            assertNull(it, parseFolderRgb(it))
        }
    }

    @Test fun customFolderColorAndTagsPersistInExistingLibraryFormat() {
        val library = NotebookLibrary().addFolder("Science").create("Biology")
            .metadata("book-unused") { it }
        val colored = library.colorFolder("Science", parseFolderRgb("A20049")!!)
            .metadata(library.selectedId!!) { it.copy(tags = "Biology, Class notes") }
        val output = ByteArrayOutputStream().also { NotebookLibraryCodec.write(colored, it) }
        val restored = NotebookLibraryCodec.read(output.toByteArray().inputStream())
        assertEquals(0xffa20049.toInt(), restored.folderInfo("Science")!!.displayColor())
        assertEquals(listOf(LibraryTag("Biology", 1), LibraryTag("Class notes", 1)), restored.tagCatalog())
    }
}
