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

class StudyQuizTypeDeviceTest {
    @get:Rule val compose = createComposeRule()
    @Test fun everyTypeCanBeSelectedWithoutGeneratingAnything() {
        var selected by mutableStateOf(StudyQuizType.MIXED)
        compose.setContent { MaterialTheme { StudyQuizTypePicker(selected) { selected = it } } }
        StudyQuizType.entries.forEach { type ->
            compose.onNodeWithText(type.label).performScrollTo().performClick().assertIsSelected()
            compose.runOnIdle { assertEquals(type,selected) }
        }
    }
    @Test fun requestAndParserEnforceSelectedFormat() {
        val text = """{"questions":[{"prompt":"True?","choices":["True","False"],"correct":[0],"explanation":"Source fact"}]}"""
        val response = JSONObject().put("stop_reason","end_turn").put("content",JSONArray().put(
            JSONObject().put("type","text").put("text",text))).toString()
        assertTrue(parseClaudeQuiz(response,"Test",5,StudyQuizType.TRUE_FALSE).matchesType(StudyQuizType.TRUE_FALSE))
        assertThrows(IllegalArgumentException::class.java) { parseClaudeQuiz(response,"Test",5,StudyQuizType.MULTIPLE) }
        for (type in StudyQuizType.entries) {
            val request = claudeQuizRequest("Source fact",DEFAULT_HAIKU_MODEL,FlashcardOptions(5,"Medium","tr-TR",""),type)
            assertTrue(request.getString("system").contains(type.instruction))
        }
    }
}
