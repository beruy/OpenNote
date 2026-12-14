package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class FolderStyleSyncTest {
    private fun library(vararg folders: FolderInfo, display: LibraryDisplay = LibraryDisplay()) = NotebookLibrary(
        books = folders.map { NamedNotebook("book-${it.id}", it.name, Notebook(), folder = it.id) },
        selectedId = folders.firstOrNull()?.let { "book-${it.id}" },
        folders = folders.map { it.id }, folderDetails = folders.toList(), display = display)

    private fun roundTrip(library: NotebookLibrary): Pair<Int, NotebookLibrary> {
        val bytes = ByteArrayOutputStream().also { NotebookLibraryCodec.write(library, it) }.toByteArray()
        val version = ByteArrayInputStream(bytes, 4, 4).let { java.io.DataInputStream(it).readInt() }
        return version to NotebookLibraryCodec.read(ByteArrayInputStream(bytes))
    }

    @Test fun stylesAndDisplayTravelThroughTheLibraryFormat() {
        val styled = library(FolderInfo("a", "Physics", style = "BINDER"), FolderInfo("b", "Maths"),
            display = LibraryDisplay("SOFT", tallFolders = true, modified = 5))
        val (version, decoded) = roundTrip(styled)
        assertEquals(7, version)
        assertEquals(styled, decoded)
        assertEquals("BINDER", decoded.folderInfo("a")!!.style)
        assertEquals(LibraryDisplay("SOFT", true, 5), decoded.display)
    }

    @Test fun librariesWithoutStylesKeepTheOlderFormat() {
        val (version, decoded) = roundTrip(library(FolderInfo("a", "Physics")))
        assertEquals("Devices that are not yet updated must still read unstyled libraries", 5, version)
        assertEquals("", decoded.folderInfo("a")!!.style)
    }

    @Test fun cloudCopyCarriesStyles() {
        val styled = library(FolderInfo("a", "Physics", style = "GLASS"), display = LibraryDisplay("CARD", false, 3))
        val bytes = ByteArrayOutputStream().also { writeCloudLibrary(styled, it) }.toByteArray()
        val decoded = NotebookLibraryCodec.read(ByteArrayInputStream(bytes))
        assertEquals("GLASS", decoded.folderInfo("a")!!.style)
        assertEquals("CARD", decoded.display.folderStyle)
    }

    @Test fun storeKeepsStylesOnDisk() {
        val dir = Files.createTempDirectory("folder-styles").toFile()
        try {
            val styled = library(FolderInfo("a", "Physics", style = "REALISTIC"), display = LibraryDisplay("SOFT", true, 9))
            LibraryStore(dir).write(styled)
            val disk = LibraryStore(dir).read()!!
            assertEquals("REALISTIC", disk.folderInfo("a")!!.style)
            assertEquals(styled.display, disk.display)
            assertEquals(styled.display, LibraryStore(dir).readIndex()!!.display)
        } finally { dir.deleteRecursively() }
    }

    @Test fun aStyleChangeOnOneTabletAndARenameOnTheOtherAreBothKept() {
        val base = library(FolderInfo("a", "Course", modified = 1))
        val styled = base.styleFolder("a", "BINDER")
        val renamed = base.renameFolder("a", "Physics")
        for ((mine, theirs) in listOf(styled to renamed, renamed to styled)) {
            val merged = reconcileCloudLibrary(mine, theirs, base)
            assertEquals("BINDER", merged.folderInfo("a")!!.style)
            assertEquals("Physics", merged.folderInfo("a")!!.name)
        }
        assertEquals("BINDER", LocalSyncPatch.between(base, styled).applyTo(base).folderInfo("a")!!.style)
    }

    @Test fun anUnstyledTabletReceivesStylesWithoutABaseline() {
        val plain = library(FolderInfo("a", "Course", modified = 1))
        val styled = plain.styleFolder("a", "SOFT")
        assertEquals("SOFT", reconcileCloudLibrary(plain, styled, null).folderInfo("a")!!.style)
        assertEquals("SOFT", reconcileCloudLibrary(styled, plain, null).folderInfo("a")!!.style)
    }

    @Test fun theLatestDefaultLookWinsAndEqualClocksConverge() {
        val older = library(FolderInfo("a", "Course"), display = LibraryDisplay("SOFT", false, 2))
        val newer = older.copy(display = LibraryDisplay("BINDER", true, 4))
        assertEquals(newer.display, reconcileCloudLibrary(older, newer, null).display)
        assertEquals(newer.display, reconcileCloudLibrary(newer, older, null).display)
        val tie = older.copy(display = LibraryDisplay("CARD", false, 2))
        assertEquals(reconcileCloudLibrary(older, tie, null).display, reconcileCloudLibrary(tie, older, null).display)
        assertFalse("A different look must be pushed", older.sameCloudContent(newer))
    }

    @Test fun clearingAStyleFollowsTheDefaultAgain() {
        val styled = library(FolderInfo("a", "Course")).styleFolder("a", "GLASS")
        val cleared = styled.styleFolder("a", "")
        assertEquals("", cleared.folderInfo("a")!!.style)
        assertEquals(5, roundTrip(cleared).first)
    }
}
