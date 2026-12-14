package com.opennote.app

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class OrganizationTest {
    private fun backup(library: NotebookLibrary): NotebookLibrary {
        val bytes = ByteArrayOutputStream().also { NotebookLibraryCodec.write(library,it) }.toByteArray()
        return NotebookLibraryCodec.read(bytes.inputStream())
    }
    @Test fun sameChildNamesUnderDifferentParentsHaveStableIndependentIdentities() {
        var library = NotebookLibrary().addFolder("School").addFolder("Personal")
        library = library.addFolder("Math","School").addFolder("Math","Personal")
        val first = library.folderChildren("School").single()
        val second = library.folderChildren("Personal").single()
        assertNotEquals(first.id,second.id)
        assertEquals("School / Math",library.folderPath(first.id))
        library = library.create("Algebra","book").metadata("book") { it.copy(folder = first.id) }
        val renamed = library.renameFolder("School","Courses").renameFolder(first.id,"Algebra")
        assertEquals(first.id,renamed.selected!!.folder)
        assertEquals("Courses / Algebra",renamed.folderPath(first.id))
        assertEquals(renamed,backup(renamed))
    }
    @Test fun movingFoldersPreservesBooksAndRejectsCyclesAndSiblingCollisions() {
        var library = NotebookLibrary().addFolder("A").addFolder("B").addFolder("Child","A")
        val child = library.folderChildren("A").single().id
        library = library.create("Notes","n").metadata("n") { it.copy(folder = child) }
        val moved = library.moveFolder(child,"B")
        assertEquals("B / Child",moved.folderPath(child))
        assertEquals(library.selected!!.notebook,moved.selected!!.notebook)
        assertThrows(IllegalArgumentException::class.java) { library.moveFolder("A",child) }
        val duplicate = library.addFolder("Child","B")
        assertThrows(IllegalArgumentException::class.java) { duplicate.moveFolder(child,"B") }
    }
    @Test fun removingFolderTreeKeepsEvenTrashedNotebooksAtItsParent() {
        var library = NotebookLibrary().addFolder("Root").addFolder("Child","Root")
        val child = library.folderChildren("Root").single().id
        library = library.addFolder("Deep",child)
        val deep = library.folderChildren(child).single().id
        library = library.create("Keep","keep").metadata("keep") { it.copy(folder = deep,trashed = true) }
        val removed = library.removeFolder(child)
        assertEquals(listOf("Root"),removed.folders)
        assertEquals("Root",removed.selected!!.folder)
        assertTrue(removed.selected!!.trashed)
        assertEquals(library.selected!!.notebook,removed.selected!!.notebook)
    }
    @Test fun restoreRemapsFolderIdsByTreeInsteadOfAttachingBooksToAnUnrelatedFolder() {
        var current = NotebookLibrary().addFolder("A").addFolder("Math","A").create("Existing","current")
        val existingChild = current.folderChildren("A").single().id
        var incoming = NotebookLibrary().addFolder("A").addFolder("Math","A").create("Restored","other")
        val sourceChild = incoming.folderChildren("A").single().id
        incoming = incoming.metadata("other") { it.copy(folder = sourceChild) }
        current = current.merge(backup(incoming))
        assertEquals(2,current.folders.size)
        assertEquals(existingChild,current.books.last().folder)
        assertEquals("current",current.selectedId)
        val orphan = NotebookLibrary().create("Old metadata","old").metadata("old") { it.copy(folder = "Old folder") }
        val recovered = current.merge(orphan)
        assertEquals("Old folder",recovered.folderPath(recovered.books.last().folder))
    }
    @Test fun nestedFoldersAndHeadingsSurviveIncrementalStorage() {
        val directory = Files.createTempDirectory("organized-library").toFile()
        try {
            var library = NotebookLibrary().addFolder("Root").addFolder("Child","Root").create("Notes","n")
            library = library.metadata("n") { it.copy(folder = library.folderChildren("Root").single().id) }
                .update(Notebook().withHeading(0,PageHeading("Chapter",0)))
            LibraryStore(directory).write(library)
            assertEquals(library,LibraryStore(directory).read())
        } finally { directory.deleteRecursively() }
    }
    @Test fun legacyVersionTwoFolderNamesIncludingSlashesRemainRootLabels() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeInt(0x4F4E4C42);writeInt(2);writeInt(0);writeUTF("")
            writeInt(2);writeUTF("School");writeUTF("School/Math")
        }
        val library = NotebookLibraryCodec.read(bytes.toByteArray().inputStream())
        assertEquals(2,library.folderChildren().size)
        assertEquals("School/Math",library.folderName("School/Math"))
        assertEquals("",library.folderInfo("School/Math")!!.parentId)
        assertEquals(library,backup(library))
    }
    @Test fun folderDepthIsBoundedAndCorruptGraphsAreRejected() {
        var library = NotebookLibrary()
        var parent = ""
        repeat(16) { index ->
            val previous = library.folders.toSet()
            library = library.addFolder("Level $index",parent)
            parent = library.folders.first { it !in previous }
        }
        assertThrows(IllegalArgumentException::class.java) { library.addFolder("Too deep",parent) }
        assertThrows(IllegalArgumentException::class.java) {
            NotebookLibrary(folders = listOf("a","b"),folderDetails = listOf(FolderInfo("a","A","b"),FolderInfo("b","B","a")))
        }
    }
    @Test fun headingTravelsWithMovedCopiedAndResizedPagesAndRoundTrips() {
        val chapter = NoteDocument(heading = PageHeading("Chapter",0))
        val section = NoteDocument(heading = PageHeading("Section",1))
        val original = Notebook(listOf(chapter,section,NoteDocument()))
        val moved = original.movePage(0,2)
        assertEquals(listOf("Section","Chapter"),moved.outline().map { it.heading.title })
        assertEquals(2,moved.outline().last().pageIndex)
        val copy = moved.duplicatePage(2)
        assertEquals(PageHeading("Chapter"),copy.pages[3].heading)
        val sized = chapter.withPageSize(PageSize().landscape())
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(sized,it) }.toByteArray()
        assertEquals(sized,NoteCodec.read(bytes.inputStream()))
        assertTrue(original.deletePages(setOf(0,1)).outline().isEmpty())
    }
    @Test fun collapsedOutlineKeepsSiblingsAndSearchFindsHiddenChildren() {
        val entries = listOf(OutlineEntry(0,PageHeading("One",0)),OutlineEntry(1,PageHeading("Nested",1)),
            OutlineEntry(2,PageHeading("Deep",2)),OutlineEntry(3,PageHeading("Two",0)))
        assertEquals(listOf(0,3),visibleOutline(entries,setOf("0"),"").map { it.pageIndex })
        assertEquals(listOf(0,1,3),visibleOutline(entries,setOf("1"),"").map { it.pageIndex })
        assertEquals(listOf(2),visibleOutline(entries,setOf("0"),"deep").map { it.pageIndex })
        assertThrows(IllegalArgumentException::class.java) { PageHeading(" ") }
        assertThrows(IllegalArgumentException::class.java) { PageHeading("Bad\ntitle") }
        assertThrows(IllegalArgumentException::class.java) { PageHeading("Title",6) }
    }

    @Test fun deletingAnImportedParentDoesNotMoveOtherBookmarksUnderItsOrphan() {
        val source = "0d944063-9712-4db6-8cb1-c906de4dbf62"
        fun page(order: Int, parent: Int?, title: String) = NoteDocument(strokes = listOf(
            Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f, InkTool.IMAGE, locked = true, isBackground = true,
                text = encodePdfBookmarks(listOf(PdfBookmark(source, order, parent, title))))
        ))
        val book = Notebook(listOf(page(1, null, "Chapter"), page(2, 1, "Deleted section"),
            page(3, 2, "Orphan"), page(4, 1, "Surviving section")))

        val entries = book.deletePages(setOf(1)).outline()
        assertEquals(listOf("Chapter", "Surviving section", "Orphan"), entries.map { it.heading.title })
        assertEquals(listOf(0, 1, 0), entries.map { it.depth })
        assertEquals(listOf("Chapter", "Orphan"),
            visibleOutline(entries, setOf(entries.first().key), "").map { it.heading.title })
    }

    @Test fun outlineFiltersKeepOnlyTheRequestedSourceAndPreserveTargets() {
        val manual = OutlineEntry(3, PageHeading("My section"))
        val pdf = OutlineEntry(7, PageHeading("PDF chapter"), "pdf:1", "pdf")
        val child = OutlineEntry(8, PageHeading("PDF child", 1), "pdf:2", "pdf")
        val entries = listOf(manual, pdf, child)
        assertEquals(entries, OutlineFilter.ALL.apply(entries))
        assertEquals(listOf(manual), OutlineFilter.CUSTOM.apply(entries))
        assertEquals(listOf(pdf, child), OutlineFilter.PDF.apply(entries))
        assertEquals(listOf(pdf), visibleOutline(OutlineFilter.PDF.apply(entries), setOf(pdf.key), ""))
        assertEquals(listOf(child), visibleOutline(OutlineFilter.PDF.apply(entries), setOf(pdf.key), "child"))
    }

    @Test fun emptyOutlineFilterNeverFallsBackToUnrelatedHeadings() {
        val manual = listOf(OutlineEntry(0, PageHeading("Manual")))
        val pdf = listOf(OutlineEntry(0, PageHeading("PDF"), "pdf:1", "pdf"))
        assertTrue(OutlineFilter.PDF.apply(manual).isEmpty())
        assertTrue(OutlineFilter.CUSTOM.apply(pdf).isEmpty())
        OutlineFilter.entries.forEach { assertTrue(it.apply(emptyList()).isEmpty()) }
    }

    @Test fun insertingImportedPagesDoesNotOverwriteExistingHeadingsOrInk() {
        val book = Notebook(listOf(NoteDocument(heading = PageHeading("Before")),NoteDocument(heading = PageHeading("After"))))
        val imported = listOf(NoteDocument(pageSize = PageSize().landscape()),NoteDocument(template = PageTemplate.GRID))
        val inserted = book.insertPages(1,imported)
        assertEquals(4,inserted.pages.size);assertEquals(1,inserted.current)
        assertEquals(book.pages[0],inserted.pages[0]);assertEquals(book.pages[1],inserted.pages[3])
        assertEquals(imported[0],inserted.pages[1])
        assertEquals(book,book.insertPages(-1,imported));assertEquals(book,book.insertPages(1,emptyList()))
    }
    @Test fun legacyVersionElevenNotesLoadWithoutAnOutlineHeading() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeInt(0x4F4E4F54);writeInt(11);writeInt(123);writeFloat(3f)
            writeInt(DEFAULT_HIGHLIGHTER_COLOR);writeByte(0);writeBoolean(false)
            writeInt(-1);writeInt(0xFFC9D6EA.toInt());writeFloat(1f)
            writeFloat(1414f);writeFloat(1000f)
            repeat(4) { writeInt(0) }
        }
        val note = NoteCodec.read(bytes.toByteArray().inputStream())
        assertNull(note.heading)
        assertEquals(PageSize().landscape(),note.pageSize)
    }
    @Test fun legacyVersionTwoDiskIndexRetainsRootFolders() {
        val directory = Files.createTempDirectory("legacy-folder-index").toFile()
        try {
            DataOutputStream(java.io.File(directory,LibraryStore.INDEX_NAME).outputStream()).use {
                it.writeInt(0x4F4E4C49);it.writeInt(2);it.writeUTF("");it.writeInt(0)
                it.writeInt(1);it.writeUTF("Old root")
            }
            val loaded = LibraryStore(directory).read()!!
            assertEquals(listOf(FolderInfo("Old root","Old root")),loaded.folderTree())
            LibraryStore(directory).write(loaded)
            assertEquals(loaded,LibraryStore(directory).read())
        } finally { directory.deleteRecursively() }
    }
    @Test fun notebookTextSearchIncludesHeadingsWithoutAnInvalidObjectReference() {
        val book = Notebook(listOf(NoteDocument(heading = PageHeading("Physics"))))
        val result = book.searchText("physics").single()
        assertEquals(0,result.pageIndex);assertEquals(-1,result.objectIndex);assertEquals("Physics",result.excerpt)
    }
}
