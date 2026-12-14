package com.opennote.app

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class NotebookBackupsTest {
    private fun video(name: String = "clip.mp4") = Ink(objectPoints(.1f, .1f, .7f, .5f), 0, 1f, InkTool.VIDEO, text = name)
    private fun library(page: NoteDocument = NoteDocument().add(video())) = NotebookLibrary(
        listOf(NamedNotebook("book", "Videos", Notebook(listOf(page)))), "book")
    private fun bytes(library: NotebookLibrary) = ByteArrayOutputStream().also { NotebookLibraryCodec.write(library, it) }.toByteArray()
    private fun archive(library: NotebookLibrary, entries: List<Pair<String, ByteArray>>): ByteArray =
        ByteArrayOutputStream().also { output -> ZipOutputStream(output).use { zip ->
            (listOf("library.onlb" to bytes(library)) + entries).forEach { (name, value) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(value); zip.closeEntry()
            }
        } }.toByteArray()
    private fun withFolders(test: (File, File) -> Unit) {
        val root = Files.createTempDirectory("portable-backup-").toFile()
        try { test(File(root, "source").apply { mkdir() }, File(root, "target").apply { mkdir() }) }
        finally { root.deleteRecursively() }
    }

    @Test fun portableRoundTripIncludesErasedVideosAndDeduplicatesSharedFiles() = withFolders { source, target ->
        val first = video()
        val second = video("deleted.webm")
        val page = NoteDocument().add(first).add(second).erase(setOf(1))
        val original = library(page).copy(books = library(page).books + NamedNotebook("other", "Shared", Notebook(listOf(page))))
        File(source, first.text).writeText("FIRST VIDEO")
        File(source, second.text).writeText("DELETED VIDEO")
        File(source, "unrelated.mp4").writeText("PRIVATE UNRELATED FILE")
        val output = ByteArrayOutputStream()
        NotebookBackups.write(original, source, output)
        val entries = mutableListOf<String>()
        ZipInputStream(output.toByteArray().inputStream()).use { zip ->
            while (true) { entries += (zip.nextEntry ?: break).name; zip.closeEntry() }
        }
        assertEquals(listOf("library.onlb", "videos/clip.mp4", "videos/deleted.webm"), entries)
        NotebookBackups.prepare(output.toByteArray().inputStream(), target).use { prepared ->
            assertEquals(original.books.map { it.name }, prepared.library.books.map { it.name })
            assertEquals(2, prepared.library.videoNames().size)
            assertTrue(prepared.library.videoNames().none { it in original.videoNames() })
            prepared.install()
            val restored = prepared.library.selected!!.notebook.page
            assertEquals("FIRST VIDEO", File(target, restored.strokes.single().text).readText())
            val undone = restored.undoLast()
            assertEquals("DELETED VIDEO", File(target, undone.strokes[1].text).readText())
            assertEquals(restored, undone.redoLast())
            assertEquals(restored, prepared.library.books.last().notebook.page)
            prepared.accept()
        }
        assertEquals(2, target.listFiles()!!.size)
    }

    @Test fun redoOnlyVideoIsIncludedAndRemapped() = withFolders { source, target ->
        File(source, "clip.mp4").writeText("VIDEO")
        val original = library(NoteDocument().add(video()).undoLast())
        val output = ByteArrayOutputStream().also { NotebookBackups.write(original, source, it) }
        NotebookBackups.prepare(output.toByteArray().inputStream(), target).use { prepared ->
            prepared.install()
            val page = prepared.library.selected!!.notebook.page
            assertTrue(page.strokes.isEmpty())
            val name = page.redoLast().strokes.single().text
            assertNotEquals("clip.mp4", name)
            assertEquals("VIDEO", File(target, name).readText())
            prepared.accept()
        }
    }

    @Test fun existingFilesSurviveRestoreAndUnacceptedImportsRollBack() = withFolders { _, target ->
        File(target, "clip.mp4").writeText("ORIGINAL")
        val backup = archive(library(), listOf("videos/clip.mp4" to "NEW".toByteArray()))
        NotebookBackups.prepare(backup.inputStream(), target).use { prepared ->
            prepared.install()
            assertEquals("NEW", File(target, prepared.library.videoNames().single()).readText())
            assertEquals("ORIGINAL", File(target, "clip.mp4").readText())
        }
        assertEquals(listOf("clip.mp4"), target.list()!!.toList())
    }

    @Test fun legacyBackupStaysReadableWithoutCreatingAVideoDirectory() = withFolders { _, target ->
        val absent = File(target, "not-created")
        val original = library()
        NotebookBackups.prepare(bytes(original).inputStream(), absent).use { prepared ->
            assertEquals(original, prepared.library.copy(books = prepared.library.books.map { it.copy(notebook = it.notebook.loaded()) }))
            prepared.install(); prepared.accept()
        }
        assertFalse(absent.exists())
    }

    @Test fun failedInstallRollsBackEarlierFilesWithoutOverwritingTheConflictingFile() = withFolders { _, target ->
        val original = library(NoteDocument().add(video()).add(video("two.mp4")))
        val backup = archive(original, listOf("videos/clip.mp4" to byteArrayOf(1), "videos/two.mp4" to byteArrayOf(2)))
        NotebookBackups.prepare(backup.inputStream(), target).use { prepared ->
            val conflict = File(target, prepared.library.videoNames().last()).apply { writeText("KEEP ME") }
            assertThrows(Exception::class.java) { prepared.install() }
            assertEquals("KEEP ME", conflict.readText())
            assertEquals(listOf(conflict.name), target.list()!!.toList())
        }
    }

    @Test fun missingEmptyAndUnreferencedFilesRejectTheWholePackage() = withFolders { _, target ->
        val packages = listOf(
            archive(library(), emptyList()),
            archive(library(), listOf("videos/clip.mp4" to byteArrayOf())),
            archive(library(), listOf("videos/clip.mp4" to byteArrayOf(1), "videos/unrelated.mp4" to byteArrayOf(2))))
        packages.forEach { backup ->
            assertThrows(Exception::class.java) { NotebookBackups.prepare(backup.inputStream(), target) }
            assertTrue(target.list()!!.isEmpty())
        }
    }

    @Test fun pathsAndInvalidReferenceNamesCannotEscapeVideoStorage() = withFolders { _, target ->
        for (name in listOf("../outside.mp4", "..\\outside.mp4", "/outside.mp4", "C:\\outside.mp4", "a".repeat(201) + ".mp4")) {
            val backup = archive(library(NoteDocument().add(video(name))), listOf("videos/$name" to byteArrayOf(1)))
            assertThrows(Exception::class.java) { NotebookBackups.prepare(backup.inputStream(), target) }
            assertTrue(target.list()!!.isEmpty())
        }
        for (name in listOf("../outside.mp4", "videos/../outside.mp4", "/videos/clip.mp4", "videos/clip.mp4/")) {
            assertThrows(Exception::class.java) {
                NotebookBackups.prepare(archive(library(), listOf(name to byteArrayOf(1))).inputStream(), target)
            }
            assertTrue(target.list()!!.isEmpty())
        }
    }

    @Test fun streamedSizeLimitsRejectCompressedPayloadsAndCleanStaging() = withFolders { _, target ->
        val original = library(NoteDocument().add(video()).add(video("two.mp4")))
        val backup = archive(original, listOf("videos/clip.mp4" to ByteArray(20), "videos/two.mp4" to ByteArray(20)))
        val limits = listOf(NotebookBackups.Limits(video = 10), NotebookBackups.Limits(media = 30),
            NotebookBackups.Limits(library = 10), NotebookBackups.Limits(files = 1))
        limits.forEach { limit ->
            assertThrows(Exception::class.java) { NotebookBackups.prepare(backup.inputStream(), target, limit) }
            assertTrue(target.list()!!.isEmpty())
        }
    }

    @Test fun truncatedVideoRollsBackEarlierStagedFiles() = withFolders { _, target ->
        val original = library(NoteDocument().add(video()).add(video("two.mp4")))
        val backup = archive(original, listOf("videos/clip.mp4" to ByteArray(20), "videos/two.mp4" to ByteArray(20)))
        val entryOffset = backup.toList().windowed(4).mapIndexedNotNull { index, value ->
            if (value == listOf<Byte>(0x50, 0x4b, 0x03, 0x04)) index else null
        }.last()
        assertThrows(Exception::class.java) {
            NotebookBackups.prepare(backup.copyOf(entryOffset + 35).inputStream(), target)
        }
        assertTrue(target.list()!!.isEmpty())
    }

    @Test fun duplicateVideoEntryIsRejected() = withFolders { _, target ->
        val original = library(NoteDocument().add(video("one.mp4")).add(video("two.mp4")))
        val backup = archive(original, listOf("videos/one.mp4" to byteArrayOf(1), "videos/two.mp4" to byteArrayOf(2)))
        val needle = "videos/two.mp4".toByteArray()
        val replacement = "videos/one.mp4".toByteArray()
        for (index in 0..backup.size - needle.size) {
            if (needle.indices.all { backup[index + it] == needle[it] }) replacement.copyInto(backup, index)
        }
        assertThrows(Exception::class.java) { NotebookBackups.prepare(backup.inputStream(), target) }
        assertTrue(target.list()!!.isEmpty())
    }

    @Test fun exportFailsBeforeWritingWhenSourceIsMissingOrAlreadyOverLimit() = withFolders { source, _ ->
        val output = ByteArrayOutputStream()
        assertThrows(Exception::class.java) { NotebookBackups.write(library(), source, output) }
        assertEquals(0, output.size())
        File(source, "clip.mp4").writeBytes(ByteArray(20))
        assertThrows(Exception::class.java) { NotebookBackups.write(library(), source, output, NotebookBackups.Limits(video = 10)) }
        assertEquals(0, output.size())
        assertThrows(Exception::class.java) { NotebookBackups.write(library(), source, output, NotebookBackups.Limits(media = 10)) }
        assertEquals(0, output.size())
    }

    @Test fun copiedDataIsBoundedWithoutTrustingAvailableOrSizeMetadata() {
        val output = ByteArrayOutputStream()
        assertThrows(Exception::class.java) { copyBackupBytes(ByteArray(100).inputStream(), output, 20) }
        assertTrue(output.size() <= 20)
        assertEquals(20L, copyBackupBytes(ByteArray(20).inputStream(), ByteArrayOutputStream(), 20))
    }
}
