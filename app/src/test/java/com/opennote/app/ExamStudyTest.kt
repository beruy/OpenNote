package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class ExamStudyTest {
    private val page = NoteDocument(template = PageTemplate.LINED)
    private val link = AudioPageLink(0, studyPageSignature(page))

    @Test fun documentsAndNullableNarrationLinksSurviveSaving() {
        val audio = GuidedStudyAudio("Guide", "First\n\nRecap", "tr-TR", "audio", listOf(link, null))
        val work = StudyWorkspace("book", audio = listOf(audio), documents = StudyDocumentKind.entries.map {
            StudyDocument(it.label, "Türkçe çalışma içeriği 🧠", it, it.name)
        })
        val output = ByteArrayOutputStream().also { StudyWorkspaceCodec.write(listOf(work), it) }
        assertEquals(listOf(work), StudyWorkspaceCodec.read(output.toByteArray().inputStream()))
    }

    @Test fun versionOneWorkspaceStillLoadsWithoutPageLinksOrDocuments() {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            fun string(value: String) { val bytes = value.toByteArray(Charsets.UTF_8); data.writeInt(bytes.size); data.write(bytes) }
            data.writeInt(0x4f4e5341); data.writeInt(1); data.writeInt(1)
            string("book"); string("Old source"); data.writeInt(0); data.writeInt(0); data.writeInt(1)
            string("audio"); string("Old guide"); string("First\n\nSecond"); string("tr-TR")
        }
        val work = StudyWorkspaceCodec.read(output.toByteArray().inputStream()).single()
        assertEquals("Old source", work.chatSource)
        assertEquals("First\n\nSecond", work.audio.single().script)
        assertTrue(work.audio.single().pageLinks.isEmpty()); assertTrue(work.documents.isEmpty())
    }

    @Test fun followingRequiresEnabledMatchingBookAndUnchangedExistingPage() {
        val audio = GuidedStudyAudio("Guide", "First\n\nRecap", "tr-TR", pageLinks = listOf(link, null))
        val notebook = Notebook(listOf(page))
        fun follow(enabled: Boolean = true, book: String? = "book", target: Notebook = notebook, segment: Int = 0) =
            guidedFollowPage(audio, segment, "book", book, target, enabled)
        assertEquals(0, follow())
        assertNull(follow(enabled = false)); assertNull(follow(book = "other")); assertNull(follow(book = null))
        assertNull(follow(segment = 1)); assertNull(follow(segment = 3))
        assertNull(follow(target = Notebook(listOf(page.copy(template = PageTemplate.BLANK)))))
        val missing = audio.copy(pageLinks = listOf(link.copy(pageIndex = 2), null))
        assertNull(guidedFollowPage(missing, 0, "book", "book", notebook, true))
    }

    @Test fun penSettingsAndUndoHistoryDoNotInvalidatePageLinks() {
        assertEquals(link.signature, studyPageSignature(page.copy(color = 123, width = 12f, highlighterColor = 456)))
        assertNotEquals(link.signature, studyPageSignature(page.copy(pageSize = PageSize(1000f, 1500f))))
    }

    @Test fun invalidLinkCountsAndDuplicateDocumentsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { GuidedStudyAudio("Guide", "First\n\nSecond", "tr", pageLinks = listOf(link)) }
        val document = StudyDocument("Summary", "Content", StudyDocumentKind.SUMMARY)
        assertThrows(IllegalArgumentException::class.java) { StudyWorkspace("book", documents = listOf(document, document)) }
        assertThrows(IllegalArgumentException::class.java) { document.copy(text = " ") }
        assertThrows(IllegalArgumentException::class.java) { AudioPageLink(-1, link.signature) }
    }
}
