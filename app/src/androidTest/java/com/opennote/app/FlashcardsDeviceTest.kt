package com.opennote.app

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class FlashcardsDeviceTest {
    @get:Rule val compose = createComposeRule()
    @Test fun revealGradeAndRetryMatchesStudyWorkflow() {
        var deck by mutableStateOf(StudyDeck("book", "Test", listOf(StudyCard("First question", "First answer", "one"), StudyCard("Second question", "Second answer", "two"))))
        compose.setContent { MaterialTheme { FlashcardStudy(deck, { deck = it }, {}, {}) } }
        compose.onNodeWithText("Got it").assertIsNotEnabled()
        compose.onNodeWithText("Show answer").performClick()
        compose.onNodeWithText("First answer").assertIsDisplayed()
        compose.onNodeWithText("Still learning").performClick()
        compose.onNodeWithText("Second question").assertIsDisplayed()
        compose.onNodeWithText("Got it").assertIsNotEnabled()
        compose.onNodeWithText("Show answer").performClick()
        compose.onNodeWithText("Got it").performClick()
        compose.onNodeWithText("Study complete").assertIsDisplayed()
        compose.onNodeWithText("Review still learning").performClick()
        compose.onNodeWithText("First question").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, deck.cards.size); assertEquals(listOf("one"), deck.order) }
    }

    @Test fun completedCardsCanBeFilteredAndOpenedWithoutChangingRatings() {
        val finished = StudyDeck("book", "Biology", listOf(StudyCard("Mastered question", "Mastered answer", "one"),
            StudyCard("Practice question", "Practice answer", "two"), StudyCard("Skipped question", "Skipped answer", "three")))
            .grade(true).grade(false).copy(position = 3)
        var changes = 0
        var generating = false
        compose.setContent { MaterialTheme { FlashcardStudy(finished, { changes++ }, {}, {}, { generating = true }) } }
        compose.onNodeWithText("Study complete").assertIsDisplayed()
        compose.onNodeWithText("Still learning (1)").performClick()
        compose.onNodeWithText("Mastered question").assertDoesNotExist()
        compose.onNodeWithText("Practice question").performClick()
        compose.onNodeWithText("Practice answer").assertIsDisplayed()
        compose.onNodeWithText("Skipped (1)").performClick()
        compose.onNodeWithText("Practice answer").assertDoesNotExist()
        compose.onNodeWithText("Skipped question").assertIsDisplayed()
        compose.onNodeWithText("Generate new flashcards").performClick()
        compose.runOnIdle { assertEquals(0, changes); assertTrue(generating) }
    }

    @Test fun flashcardDraftUsesOnlyTheCurrentNotebookAndItsIncludedSources() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "flashcard-draft-").toFile()
        val app = object : Application() {
            init { attachBaseContext(context) }
            override fun getFilesDir(): File = directory
            override fun getNoBackupFilesDir(): File = directory
            override fun getSharedPreferences(name: String, mode: Int) = context.getSharedPreferences("${directory.name}-$name", mode)
        }
        val store = ViewModelStore()
        lateinit var notes: NoteViewModel
        instrumentation.runOnMainSync { notes = NoteViewModel(app); store.put("notes", notes) }
        try {
            compose.waitUntil(15000) { notes.ready && notes.flashcardsReady && notes.studyAssistantReady }
            compose.runOnIdle {
                notes.createNotebook("Earlier notebook")
                notes.updateStudySource("Foreign draft from another notebook")
                notes.createNotebook("Biology notebook")
                notes.add(Ink(objectPoints(.1f, .1f, .8f, .3f), 0, 20f, InkTool.TEXT, text = "Current page material"))
                notes.appendStudyImports = false
                assertTrue(notes.saveStudyMaterial(StudyMaterial("Lecture", StudyMaterialKind.AUDIO_TRANSCRIPT, "Transcript material")))
                notes.appendStudyImports = true
                assertTrue(notes.saveStudyMaterial(StudyMaterial("Excluded handout", StudyMaterialKind.DOCUMENT, "Excluded material", included = false)))
                notes.updateStudySource("Foreign draft from another notebook")
            }
            compose.setContent { MaterialTheme { FlashcardsDialog(notes) {} } }
            compose.onNodeWithText("Create flashcards").performClick()
            compose.onNodeWithText("Current page material").assertExists()
            compose.onNodeWithText("Foreign draft from another notebook").assertDoesNotExist()
            compose.onNodeWithText("Append sources").performClick()
            compose.onNodeWithText("Use included sources (1)").performClick()
            compose.onNodeWithText("Transcript material", substring = true).assertExists()
            compose.onNodeWithText("Current page material", substring = true).assertExists()
            compose.onNodeWithText("Excluded material", substring = true).assertDoesNotExist()
            compose.runOnIdle { assertEquals("Foreign draft from another notebook", notes.studySource) }
        } finally {
            compose.waitUntil(15000) { !notes.status.startsWith("Saving") }
            instrumentation.runOnMainSync { store.clear() }
            directory.deleteRecursively()
        }
    }

    private val response = """{"stop_reason":"end_turn","content":[{"type":"text","text":"{\"cards\":[{\"question\":\"What is a neuron?\",\"answer\":\"A nerve cell\"}]}"}]}"""

    @Test fun claudeRequestIncludesChosenModelAndGenerationControls() {
        val request = flashcardClaudeRequest("Neuron: nerve cell", FlashcardOptions(5, "Hard", "English", "Focus on definitions"), DEFAULT_HAIKU_MODEL)
        assertEquals(DEFAULT_HAIKU_MODEL, request.getString("model"))
        val prompt = request.getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(prompt.contains("5 flashcards")); assertTrue(prompt.contains("Hard")); assertTrue(prompt.contains("English"))
        assertTrue(prompt.contains("Focus on definitions")); assertTrue(prompt.contains("Neuron: nerve cell"))
        assertFalse(request.toString().contains("x-api-key"))
    }

    @Test fun claudeTransportUsesAuthenticationAndRejectsErrorsWithoutLeakingSecrets() {
        class FakeConnection(private val status: Int) : HttpURLConnection(URL("https://api.anthropic.com/v1/messages")) {
            val body = ByteArrayOutputStream()
            var disconnected = false
            override fun connect() = Unit
            override fun disconnect() { disconnected = true }
            override fun usingProxy() = false
            override fun getOutputStream() = body
            override fun getResponseCode() = status
            override fun getInputStream() = response.byteInputStream()
        }
        val connection = FakeConnection(200)
        val cards = ClaudeFlashcardClient("test-key", DEFAULT_HAIKU_MODEL) { url ->
            assertEquals("https://api.anthropic.com/v1/messages", url.toString()); connection
        }.generate("Neuron: nerve cell", FlashcardOptions())
        assertEquals("test-key", connection.getRequestProperty("x-api-key"))
        assertFalse(connection.instanceFollowRedirects)
        assertEquals("POST", connection.requestMethod)
        assertEquals(DEFAULT_HAIKU_MODEL, JSONObject(connection.body.toString("UTF-8")).getString("model"))
        assertEquals("A nerve cell", cards.single().answer)
        assertTrue(connection.disconnected)
        val error = assertThrows(IllegalArgumentException::class.java) {
            ClaudeFlashcardClient("secret-test-value", DEFAULT_HAIKU_MODEL) { FakeConnection(401) }.generate("Source", FlashcardOptions())
        }
        assertFalse(error.message.orEmpty().contains("secret-test-value"))
    }

    @Test fun truncatedOrMalformedModelOutputCannotReplaceADeck() {
        assertEquals(1, parseClaudeFlashcards(response, 10).size)
        assertThrows(IllegalArgumentException::class.java) { parseClaudeFlashcards(response.replace("end_turn", "max_tokens"), 10) }
        assertThrows(Exception::class.java) { parseClaudeFlashcards("not json", 10) }
        assertThrows(Exception::class.java) { parseClaudeFlashcards(response.replace("A nerve cell", ""), 10) }
    }

    @Test fun credentialsAreEncryptedAndCanBeRemovedWithoutTouchingUserSettings() {
        val target = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val directory = java.io.File(target.cacheDir, "credential-test-${java.util.UUID.randomUUID()}").apply { mkdirs() }
        val isolated = object : android.content.ContextWrapper(target) {
            override fun getNoBackupFilesDir() = directory
        }
        val store = ClaudeCredentialStore(isolated)
        try {
            assertEquals("", store.read())
            store.write("isolated-test-credential")
            assertEquals("isolated-test-credential", store.read())
            val encrypted = java.io.File(directory, "claude-credential").readBytes()
            assertFalse(String(encrypted, Charsets.ISO_8859_1).contains("isolated-test-credential"))
            store.write("")
            assertEquals("", store.read())
        } finally {
            directory.listFiles()?.forEach { it.delete() }; directory.delete()
        }
    }
    @Test fun powerpointSlideTextCanBeReadOnAndroid() {
        val output = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(output).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("ppt/slides/slide1.xml"))
            zip.write("""<p:sld xmlns:p="urn:p" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><a:t>Neuron: nerve cell</a:t></p:sld>""".toByteArray())
            zip.closeEntry()
        }
        assertEquals("Neuron: nerve cell", studyTextFromPptx(output.toByteArray().inputStream()))
    }
}
