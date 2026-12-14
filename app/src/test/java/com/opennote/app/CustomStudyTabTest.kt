package com.opennote.app

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.*
import org.junit.Test

class CustomStudyTabTest {
    @Test fun savedTabRetainsInstructionsPreviousSourceResultAndNotebookScope() {
        val tab = CustomStudyTab("Latest Numbers", "Compare figures", "Use a table").completed("Revenue $8.2M", "tr-TR", "Previous baseline", 123)
            .copy(autoUpdate = true)
        val work = StudyWorkspace("one", customTabs = listOf(tab), tabSource = "Revenue $8.4M", tabsFollowNotebook = true)
        val bytes = ByteArrayOutputStream().also { StudyWorkspaceCodec.write(listOf(work, StudyWorkspace("two")), it) }.toByteArray()
        val loaded = StudyWorkspaceCodec.read(bytes.inputStream())
        assertEquals(listOf(work, StudyWorkspace("two")), loaded)
        assertTrue(loaded[1].customTabs.isEmpty())
    }

    @Test fun sourceInstructionsAndLanguageChangesMarkResultsStaleWithoutDestroyingThem() {
        val tab = customStudyTabPresets().last().completed("Revenue 8.2M", "tr-TR", "Baseline", 1)
        assertFalse(tab.needsUpdate("Revenue 8.2M", "tr-TR"))
        assertTrue(tab.needsUpdate("Revenue 8.4M", "tr-TR"))
        assertTrue(tab.needsUpdate("Revenue 8.2M", "en-US"))
        assertTrue(tab.copy(instructions = "Different output").needsUpdate("Revenue 8.2M", "tr-TR"))
        assertEquals("Baseline", tab.result)
        assertEquals("Revenue 8.2M", tab.previousSource)
    }

    @Test fun legacyWorkspacesLoadWithoutCustomTabs() {
        for (version in 1..2) {
            val output = ByteArrayOutputStream()
            DataOutputStream(output).apply {
                fun string(value: String) { val bytes = value.toByteArray(); writeInt(bytes.size); write(bytes) }
                writeInt(0x4f4e5341); writeInt(version); writeInt(1)
                string("book"); string("old source"); repeat(3) { writeInt(0) }
                if (version == 2) writeInt(0)
            }
            val work = StudyWorkspaceCodec.read(output.toByteArray().inputStream()).single()
            assertEquals("old source", work.chatSource)
            assertTrue(work.customTabs.isEmpty()); assertFalse(work.tabsFollowNotebook)
        }
    }

    @Test fun appendingSourcesKeepsBothVersionsAndRejectsOversizeWithoutTruncation() {
        val result = combineStudySources("Meeting: Friday", "Report: Thursday", true)
        assertTrue(result.contains("Friday") && result.contains("Thursday"))
        assertEquals("Report", combineStudySources("Meeting", "Report", false))
        assertThrows(IllegalArgumentException::class.java) { combineStudySources("x".repeat(39990), "new report", true) }
        assertThrows(IllegalArgumentException::class.java) { combineStudySources("Current", "", true) }
    }

    @Test fun notebookSourceIncludesPageLabelsAndAvailableOcr() {
        val ink = Ink(objectPoints(.1f, .1f, .8f, .3f), 0, 20f, InkTool.TEXT, text = "Typed report")
        val text = Notebook(listOf(NoteDocument(strokes = listOf(ink)))).customTabSource { "Handwritten revision" }
        assertTrue(text.contains("[Page 1]") && text.contains("Typed report") && text.contains("Handwritten revision"))
    }

    @Test fun invalidTabLimitsAndDuplicateIdsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { CustomStudyTab("", "", "instructions") }
        assertThrows(IllegalArgumentException::class.java) { CustomStudyTab("Tab", "", "") }
        val tab = customStudyTabPresets().first()
        assertThrows(IllegalArgumentException::class.java) { StudyWorkspace("book", customTabs = listOf(tab, tab)) }
        assertThrows(IllegalArgumentException::class.java) { StudyWorkspace("book", customTabs = List(13) { tab.copy(id = "$it") }) }
    }
}
