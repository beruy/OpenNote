package com.opennote.app

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class StudyMaterialsTest {
    private val lecture = StudyMaterial("Physiology lecture", StudyMaterialKind.AUDIO_TRANSCRIPT, "Cells maintain homeostasis. 🧠")
    private val pdf = StudyMaterial("Membrane handout.pdf", StudyMaterialKind.DOCUMENT, "Membranes regulate transport.", included = false)

    @Test fun sourceLibraryRoundTripsNamesKindsTextAndInclusionWithoutMixingNotebooks() {
        val work = StudyWorkspace("biology", materials = listOf(lecture, pdf), tabSource = studyMaterialsText(listOf(lecture, pdf)))
        val bytes = ByteArrayOutputStream().also { StudyWorkspaceCodec.write(listOf(work, StudyWorkspace("other")), it) }.toByteArray()
        assertEquals(listOf(work, StudyWorkspace("other")), StudyWorkspaceCodec.read(bytes.inputStream()))
    }

    @Test fun versionThreeWorkspacesKeepTheirCustomTabsAndGetAnEmptySourceLibrary() {
        val original = StudyWorkspace("book", customTabs = listOf(customStudyTabPresets().first()), tabSource = "Existing source")
        val current = ByteArrayOutputStream().also { StudyWorkspaceCodec.write(listOf(original), it) }.toByteArray()
        val legacy = current.copyOf(current.size - 4)
        ByteBuffer.wrap(legacy).putInt(4, 3)
        assertEquals(listOf(original), StudyWorkspaceCodec.read(legacy.inputStream()))
    }

    @Test fun onlyIncludedSourcesFeedAiAndSourceChangesMarkSavedSummariesStale() {
        val old = studyMaterialsText(listOf(lecture, pdf))
        assertTrue(old.contains(lecture.title) && old.contains(lecture.text))
        assertFalse(old.contains(pdf.text))
        val tab = customStudyTabPresets().first { it.title == "Study notes" }.completed(old, "tr-TR", "Summary", 1)
        val next = studyMaterialsText(listOf(lecture, pdf.copy(included = true)))
        assertTrue(tab.needsUpdate(next, "tr-TR")); assertEquals("Summary", tab.result)
        assertEquals("", studyMaterialsText(listOf(lecture.copy(included = false), pdf)))
    }

    @Test fun sourceBudgetsRejectOversizeOrDuplicateEntriesWithoutTruncatingText() {
        assertThrows(IllegalArgumentException::class.java) { studyMaterialsText(listOf(lecture.copy(text = "x".repeat(40000)))) }
        assertThrows(IllegalArgumentException::class.java) { StudyWorkspace("book", materials = listOf(lecture, lecture)) }
        assertThrows(IllegalArgumentException::class.java) { StudyWorkspace("book", materials = List(21) { lecture.copy(id = "$it", included = false) }) }
        assertThrows(IllegalArgumentException::class.java) { StudyMaterial("Empty", StudyMaterialKind.TEXT, "") }
        assertEquals(40000, lecture.copy(text = "x".repeat(40000), included = false).text.length)
    }

    @Test fun studentTemplatesSupportTheVideoStudyFlows() {
        val presets = customStudyTabPresets().associateBy { it.title }
        for (title in listOf("Study notes", "Key Terms", "Lecture Notes")) assertNotNull(presets[title])
        assertTrue(presets.getValue("Study notes").instructions.contains("all current included sources"))
        assertTrue(presets.getValue("Key Terms").instructions.contains("formula"))
    }
}
