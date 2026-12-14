package com.opennote.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class StudyMaterialsDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun replacingActiveSourcesKeepsSavedItemsAndConfirmsBeforeResettingChat() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = java.nio.file.Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "study-menu-").toFile()
        val context = instrumentation.targetContext
        val app = object : android.app.Application() {
            init { attachBaseContext(context) }
            override fun getFilesDir() = directory
            override fun getNoBackupFilesDir() = directory
            override fun getSharedPreferences(name: String, mode: Int) =
                context.getSharedPreferences("${directory.name}-$name", mode)
        }
        val book = NamedNotebook("study-menu-test", "Study menu test", Notebook())
        LibraryStore(java.io.File(directory, "library")).write(NotebookLibrary(listOf(book), book.id))
        java.io.File(directory, "study-assistant.onsa").outputStream().use {
            StudyWorkspaceCodec.write(listOf(StudyWorkspace(book.id, chatSource = "Earlier text",
                turns = listOf(StudyTurn("Old question", "Old answer")))), it)
        }
        val store = androidx.lifecycle.ViewModelStore()
        lateinit var notes: NoteViewModel
        instrumentation.runOnMainSync { notes = NoteViewModel(app); store.put("study", notes) }
        try {
            compose.waitUntil(15000) { notes.ready && notes.studyAssistantReady }
            compose.runOnIdle {
                val earlier = StudyMaterial("Earlier", StudyMaterialKind.TEXT, "Earlier text")
                assertTrue(notes.saveStudyMaterial(earlier))
                notes.appendStudyImports = false
                val latest = StudyMaterial("Latest", StudyMaterialKind.DOCUMENT, "New text")
                assertTrue(notes.saveStudyMaterial(latest))
                val saved = notes.currentStudyWorkspace!!.materials
                assertEquals(listOf(earlier.copy(included = false), latest), saved)
                assertTrue(notes.studySource.contains("New text"))
                assertFalse(notes.studySource.contains("Earlier text"))

                notes.openAIStudy()
            }
            compose.setContent { MaterialTheme { AIStudyDialog(notes, notes::closeAIStudy) } }
            compose.onNodeWithText("Ask about this source").performScrollTo().performClick()
            compose.onNodeWithText("Start a new conversation?").assertIsDisplayed()
            compose.onNodeWithText("Cancel").performClick()
            compose.runOnIdle { assertEquals(1, notes.currentStudyWorkspace!!.turns.size) }
            compose.onNodeWithText("Ask about this source").performScrollTo().performClick()
            compose.onNodeWithText("Start new").performClick()
            compose.onNodeWithText("Question about your notes").assertExists()
            compose.runOnIdle {
                assertTrue(notes.currentStudyWorkspace!!.turns.isEmpty())
                assertTrue(notes.studySource.contains("New text"))
                notes.showMessage("Claude request failed")
            }
            compose.onNodeWithText("Claude request failed").assertIsDisplayed()
        } finally {
            compose.waitUntil(15000) { !notes.status.startsWith("Saving") }
            instrumentation.runOnMainSync { store.clear() }
            directory.deleteRecursively()
        }
    }

    @Test fun websiteTextIsReviewedAndEditedBeforeItBecomesAnIncludedSource() {
        var saved: StudyMaterial? = null
        compose.setContent { MaterialTheme {
            StudyWebsiteEditor({}, { saved = it; true }, { url ->
                studyWebsiteText("<title>Biology source</title><main><h1>Cells</h1><p>Membranes regulate transport.</p></main>",url)
            })
        } }
        compose.onNodeWithText("Save source").assertIsNotEnabled()
        compose.onNodeWithText("Website URL").performTextInput("https://example.org/biology")
        compose.onNodeWithText("Read website").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("Extracted page text").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertNull(saved) }
        compose.onNodeWithText("Source title").performTextReplacement("My biology reference")
        compose.onNodeWithText("Extracted page text").performTextReplacement("Reviewed text: membranes regulate transport.")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        val preview = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        java.io.File(context.filesDir,"study-website-preview.png").outputStream().use {
            preview.compress(Bitmap.CompressFormat.PNG,100,it)
        }
        compose.onNodeWithText("Save source").performClick()
        compose.runOnIdle {
            assertEquals(StudyMaterialKind.WEBSITE,saved!!.kind)
            assertEquals("https://example.org/biology",saved.sourceUrl)
            assertEquals("My biology reference",saved.title)
            assertTrue(saved.included)
            assertTrue(studyMaterialsText(listOf(saved)).contains("Reviewed text:"))
        }
    }

    @Test fun websiteFailuresKeepOtherSourcesAndDoNotEnableSaving() {
        var saved = false
        compose.setContent { MaterialTheme {
            StudyWebsiteEditor({}, { saved = true; true }, { throw IllegalArgumentException("Website returned HTTP 503") })
        } }
        compose.onNodeWithText("Website URL").performTextInput("https://example.org/unavailable")
        compose.onNodeWithText("Read website").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("Website returned HTTP 503").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Save source").assertIsNotEnabled()
        compose.runOnIdle { assertFalse(saved) }
    }

    @Test fun sourceLibraryCanExcludeEditAndDeleteIndividualSources() {
        val materials = mutableStateOf(listOf(
            StudyMaterial("Lecture", StudyMaterialKind.AUDIO_TRANSCRIPT, "Cells maintain homeostasis."),
            StudyMaterial("Handout.pdf", StudyMaterialKind.DOCUMENT, "Membrane transport.")))
        compose.setContent { MaterialTheme { Column(Modifier.width(720.dp).height(650.dp).verticalScroll(rememberScrollState())) {
            StudyMaterialsPanel(materials.value, false, studyMaterialsText(materials.value),
                { changed -> materials.value = materials.value.map { if (it.id == changed.id) changed else it }; true },
                { id -> materials.value = materials.value.filterNot { it.id == id } }, {})
        } } }
        compose.onNodeWithContentDescription("Include source Handout.pdf").performClick()
        compose.runOnIdle { assertFalse(materials.value[1].included); assertFalse(studyMaterialsText(materials.value).contains("Membrane")) }
        compose.onNodeWithContentDescription("Edit source Lecture").performClick()
        compose.onNodeWithText("Source text / transcript").performTextReplacement("Updated lecture on homeostasis.")
        compose.onNodeWithText("Save source").performClick()
        compose.runOnIdle { assertTrue(materials.value[0].text.startsWith("Updated")) }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        java.io.File(context.filesDir, "study-materials-preview.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.onNodeWithContentDescription("Delete source Handout.pdf").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(2, materials.value.size) }
        compose.onNodeWithContentDescription("Delete source Handout.pdf").performClick()
        compose.onNodeWithText("Delete source").performClick()
        compose.runOnIdle { assertEquals(1, materials.value.size) }
    }

    @Test fun failedSourceSaveKeepsEditorTextInsteadOfLosingIt() {
        compose.setContent { MaterialTheme { StudyMaterialEditor(null, {}, { false }) } }
        compose.onNodeWithText("Source title").performTextInput("Lecture")
        compose.onNodeWithText("Source text / transcript").performTextInput("Keep this draft")
        compose.onNodeWithText("Save source").performClick()
        compose.onNodeWithText("Keep this draft").assertExists()
        compose.onNodeWithText("Not saved.", substring = true).assertExists()
    }

    @Test fun imageSourceOcrExtractsTextFromTheSameImageImportPipeline() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = Bitmap.createBitmap(1100, 300, Bitmap.Config.ARGB_8888)
        val file = java.io.File(context.cacheDir, "study-ocr-fixture.png")
        try {
            Canvas(bitmap).apply {
                drawColor(Color.WHITE)
                drawText("Cell membrane transport", 40f, 160f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 64f; color = Color.BLACK })
            }
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val image = NoteFiles.image(context, Uri.fromFile(file))
            val text = NoteFiles.recognizeText(NoteDocument(strokes = listOf(image)))
            assertTrue(text, text.contains("membrane", true))
        } finally { bitmap.recycle(); file.delete() }
    }
}
