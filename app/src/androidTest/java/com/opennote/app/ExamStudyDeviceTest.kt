package com.opennote.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ExamStudyDeviceTest {
    @get:Rule val compose = createComposeRule()
    private fun response(text: String) = JSONObject().put("stop_reason", "end_turn")
        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text))).toString()

    @Test fun narrationLinksSplitParagraphsAndIgnoreUnprovidedPageNumbers() {
        val page = StudyPageSource(2, "Source fact", "a".repeat(64))
        val audio = parseLinkedAudio(response("""{"segments":[{"text":"One\n\nTwo","page":3},{"text":"Recap","page":99},{"text":"Closing","page":null}]}"""),
            "Guide", "tr-TR", listOf(page))
        assertEquals(listOf("One", "Two", "Recap", "Closing"), narrationSegments(audio.script))
        assertEquals(listOf(AudioPageLink(2, page.signature), AudioPageLink(2, page.signature), null, null), audio.pageLinks)
        val request = claudeLinkedAudioRequest(page.text, listOf(page), DEFAULT_HAIKU_MODEL, "tr-TR", 2, "Focus on definitions")
        assertTrue(request.getJSONArray("messages").getJSONObject(0).getString("content").contains("[SOURCE PAGE 3]"))
        assertTrue(request.getString("system").contains("Use null for page"))
    }

    @Test fun summaryAndGuideRequestsUseDifferentTasksAndPreserveSourceLanguage() {
        val summary = claudeStudyDocumentRequest("Source fact", DEFAULT_HAIKU_MODEL, StudyDocumentKind.SUMMARY, "tr-TR", "Short sentences")
        val guide = claudeStudyDocumentRequest("Source fact", DEFAULT_HAIKU_MODEL, StudyDocumentKind.STUDY_GUIDE, "tr-TR", "Short sentences")
        assertTrue(summary.getString("system").contains("Summarize"))
        assertTrue(guide.getString("system").contains("self-test questions with answers"))
        listOf(summary, guide).forEach {
            assertTrue(it.getString("system").contains("Write in tr-TR"))
            assertTrue(it.getString("system").contains("Short sentences"))
            assertTrue(it.getJSONArray("messages").getJSONObject(0).getString("content").contains("Source fact"))
        }
    }

    @Test fun miniPlayerSupportsPlaybackExpandAndStopWithoutClosingNotes() {
        var playing by mutableStateOf(false)
        var expands = 0; var stops = 0
        compose.setContent { MaterialTheme {
            GuidedMiniPlayerControls("Exam guide", "Paragraph 1 of 4", playing, true,
                { playing = !playing }, { expands++ }, { stops++ })
        } }
        compose.onNodeWithText("Exam guide").assertIsDisplayed()
        compose.onNodeWithText("Play").performClick()
        compose.onNodeWithText("Pause").assertIsDisplayed().performClick()
        compose.onNodeWithText("Expand").performClick()
        compose.onNodeWithText("Stop").performClick()
        compose.runOnIdle { assertFalse(playing); assertEquals(1, expands); assertEquals(1, stops) }
    }

    @Test fun unlinkedNarrationCannotEnableAutomaticPageFollowing() {
        compose.setContent { MaterialTheme { GuidedFollowControl(GuidedStudyAudio("Guide", "Imported text", "tr-TR"), false, {}) } }
        compose.onNode(isToggleable()).assertIsNotEnabled()
        compose.onNodeWithText("No linked source pages for this narration").assertIsDisplayed()
    }

    @Test fun savedStudyGuideDisplaysItsTypeAndReadableContent() {
        compose.setContent { MaterialTheme { StudyDocumentView(StudyDocument("Biology revision", "Key concepts and recall questions", StudyDocumentKind.STUDY_GUIDE)) {} } }
        compose.onNodeWithText("Study guide").assertIsDisplayed()
        compose.onNodeWithText("Biology revision").assertIsDisplayed()
        compose.onNodeWithText("Key concepts and recall questions").assertIsDisplayed()
        compose.onNodeWithText("Copy").assertIsDisplayed()
    }
}
