package com.opennote.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject

class StudyAssistantDeviceTest {
    @get:Rule val compose = createComposeRule()
    @Test fun quizRequiresCheckingShowsExplanationAndReviewsResults() {
        var quiz by mutableStateOf(StudyQuiz("Test quiz", listOf(StudyQuestion("Pick the correct option", listOf("Alpha", "Beta"), setOf(0), "Alpha is in the source", "Read the source", "q"))))
        compose.setContent { MaterialTheme { QuizStudy(quiz, { quiz = it }, {}) } }
        compose.onNodeWithText("Check answer").assertIsNotEnabled()
        compose.onNodeWithText("Hint").performClick()
        compose.onNodeWithText("Read the source").assertIsDisplayed()
        compose.onNodeWithText("Alpha").performClick()
        compose.onNodeWithText("Check answer").performClick()
        compose.onNodeWithText("Correct", substring = false).assertIsDisplayed()
        compose.onNodeWithText("Alpha is in the source").assertIsDisplayed()
        compose.onNodeWithText("Next question").performClick()
        compose.onNodeWithText("Quiz results").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, quiz.correctCount) }
        compose.onNodeWithText("Retry quiz").performClick()
        compose.onNodeWithText("Check answer").assertIsNotEnabled()
    }
    private fun response(text: String, stop: String = "end_turn") = JSONObject().put("stop_reason", stop)
        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text))).toString()
    @Test fun quizParserRejectsInvalidAnswersAndTruncatedOutput() {
        val data = """{"questions":[{"prompt":"What is A?","choices":["One","Two"],"correct":[0],"explanation":"The source says One","hint":"First line"}]}"""
        assertEquals(setOf(0), parseClaudeQuiz(response(data), "Quiz", 5).questions.single().correct)
        assertThrows(IllegalArgumentException::class.java) { parseClaudeQuiz(response(data.replace("[0]", "[9]")), "Quiz", 5) }
        assertThrows(IllegalArgumentException::class.java) { parseClaudeQuiz(response(data, "max_tokens"), "Quiz", 5) }
    }
    @Test fun chatRequestRetainsTheSourceAndAlternatesHistory() {
        val request = claudeChatRequest("Source fact", DEFAULT_HAIKU_MODEL, listOf(StudyTurn("First question", "First answer")), "Follow up", "tr-TR")
        val messages = request.getJSONArray("messages")
        assertEquals(3, messages.length())
        assertTrue(messages.getJSONObject(0).getString("content").contains("Source fact"))
        assertTrue(messages.getJSONObject(0).getString("content").contains("First question"))
        assertEquals("assistant", messages.getJSONObject(1).getString("role"))
        assertEquals("Follow up", messages.getJSONObject(2).getString("content"))
        assertEquals("Readable answer", claudeStudyText(response("Readable answer")))
    }
    @Test fun patternedTapeRendersAndPersistsWithoutExposingCoveredInk() {
        val size = PageSize(1000f, 1000f)
        StudyTapePattern.entries.filter { it != StudyTapePattern.SOLID }.forEach { pattern ->
            val tape = studyTape(listOf(InkPoint(.2f, .5f), InkPoint(.8f, .5f)), android.graphics.Color.YELLOW, 60f, pattern)
            val page = NoteDocument(strokes = listOf(tape), pageSize = size)
            val bytes = java.io.ByteArrayOutputStream().also { NoteCodec.write(page, it) }.toByteArray()
            val restored = NoteCodec.read(bytes.inputStream())
            assertEquals(pattern, restored.strokes.single().studyTapePattern)
            val png = java.io.ByteArrayOutputStream(); NoteFiles.exportPng(restored, png)
            val image = png.toByteArray(); val bitmap = android.graphics.BitmapFactory.decodeByteArray(image, 0, image.size)
            try {
                val center = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
                assertTrue(android.graphics.Color.red(center) > 200 && android.graphics.Color.green(center) > 200)
            } finally { bitmap.recycle() }
        }
    }
}
