package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.*
import org.junit.Assert.*

/** Isolated app files and preferences keep the user's notebooks and reusable objects intact. */
class SelectionLibraryUiTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val store = ViewModelStore()
    private lateinit var notes: NoteViewModel
    private lateinit var directory: File
    private lateinit var app: IsolatedApplication

    @Before fun setup() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "selection-library-").toFile()
        app = IsolatedApplication(instrumentation.targetContext, directory)
        instrumentation.runOnMainSync { notes = NoteViewModel(app); store.put("notes", notes) }
        compose.waitUntil(15000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Selection test")
            notes.add(Ink(listOf(InkPoint(.3f,.4f), InkPoint(.6f,.5f)), 0x44123456, 4f))
            notes.add(Ink(listOf(InkPoint(.35f,.45f), InkPoint(.65f,.55f)), 0x99123456.toInt(), 4f))
            notes.select(setOf(0, 1))
        }
    }

    @After fun close() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { store.clear() }
        app.cleanPreferences()
        directory.deleteRecursively()
    }

    @Test fun paletteRecolorsSelectionKeepsIndividualAlphaAndChangesOpacity() {
        compose.setContent { MaterialTheme { BoxWithConstraints(Modifier.fillMaxSize()) {
            SelectionQuickMenu(notes, notes.document.strokes,
                PageViewport(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()), {})
        } } }
        compose.onNodeWithContentDescription("Selection color").performClick()
        compose.onNodeWithContentDescription("Selection color 2").performClick()
        compose.runOnIdle {
            assertEquals(0x44, notes.document.strokes[0].color ushr 24)
            assertEquals(0x99, notes.document.strokes[1].color ushr 24)
            assertEquals(shapePalette[1] and 0xFFFFFF, notes.document.strokes[0].color and 0xFFFFFF)
        }
        val beforeOpacity = notes.document
        compose.onNodeWithContentDescription("Selection opacity").performSemanticsAction(SemanticsActions.SetProgress) { it(sliderPercent(.5f, 0.01f..1f)) }
        compose.runOnIdle {
            assertTrue(notes.document.strokes.all { it.color ushr 24 == 128 })
            assertEquals(beforeOpacity.undo.size + 1, notes.document.undo.size)
        }
        val bitmap = compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
        try { File(instrumentation.targetContext.cacheDir, "selection-library-palette.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        } } finally { bitmap.recycle() }
        compose.runOnIdle {
            notes.undo()
            assertEquals(beforeOpacity.strokes, notes.document.strokes)
        }
    }

    @Test fun moreActionsAreAccessibleWithoutScrollingOnANarrowCanvas() {
        compose.setContent { MaterialTheme { BoxWithConstraints(Modifier.width(220.dp).fillMaxHeight()) {
            SelectionQuickMenu(notes, notes.document.strokes,
                PageViewport(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()), {})
        } } }
        compose.onNodeWithContentDescription("More").assertIsDisplayed().performClick()
        compose.onNodeWithText("Copy").performScrollTo().assertIsDisplayed()
    }

    @Test fun shapeOpacityPreviewsFillAndCommitsItWithoutChangingBorder() {
        val spec = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(.3f, .4f), InkPoint(.6f, .55f)))
        val style = ShapeStyle(border = 0xCC2456D9.toInt(), fill = 0xFFBA2535.toInt())
        var lastPreview: Ink? = null
        var previewCleared = false
        var undoCount = 0
        compose.runOnIdle {
            notes.add(style.apply(Ink(spec.outline(style.width), style.border, style.width, InkTool.SHAPE, shape = spec)))
            notes.select(setOf(2))
            undoCount = notes.document.undo.size
        }
        compose.setContent { MaterialTheme { BoxWithConstraints(Modifier.fillMaxSize()) {
            ShapeQuickMenu(notes, 2, PageViewport(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()), {}, {},
                onOpacityPreview = { ink ->
                    if (ink == null) previewCleared = true else lastPreview = ink
                })
        } } }
        compose.onNodeWithContentDescription("Fill").performClick()
        compose.onNodeWithContentDescription("Fill opacity").performSemanticsAction(SemanticsActions.SetProgress) { it(sliderPercent(.5f, 0.01f..1f)) }
        compose.runOnIdle {
            val result = notes.document.strokes[2]
            assertEquals(withInkOpacity(style.fill!!, .5f), result.fillColor)
            assertEquals(result.fillColor, lastPreview?.fillColor)
            assertEquals(style.border, result.color)
            assertTrue(previewCleared)
            assertEquals(undoCount + 1, notes.document.undo.size)
        }
    }

    @Test fun selectedTextFillUsesTheCompactMenuAndKeepsOpacityWhenRecolored() {
        val fill = 0x6677AADD
        compose.runOnIdle {
            notes.add(Ink(objectPoints(.3f, .5f, .65f, .6f), 0xFF18243B.toInt(), 24f, InkTool.TEXT,
                text = "Creative notes", textStyle = TextStyleSpec(background = fill)))
            notes.select(setOf(2))
        }
        compose.setContent { MaterialTheme { BoxWithConstraints(Modifier.fillMaxSize()) {
            SelectionQuickMenu(notes, notes.document.strokes,
                PageViewport(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()), {})
        } } }
        compose.onNodeWithContentDescription("Text background").performClick()
        compose.onNodeWithContentDescription("Text fill color 5").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Increase padding").performClick()
        compose.runOnIdle {
            val style = notes.document.strokes[2].textStyle
            assertEquals(0x6661D4E6, style.background)
            assertEquals(1f, style.padding)
            assertEquals(setOf(2), notes.selection)
        }
    }

    @Test fun filteredLibraryMenuEditsTheVisibleItemAndInsertsItsOriginalIndex() {
        compose.runOnIdle {
            notes.saveSelectionToLibrary("Cat")
            notes.saveSelectionToLibrary("Brain")
            notes.tagLibraryElement(1, "Anatomy")
        }
        compose.setContent { MaterialTheme {
            LibraryPanel(notes, Modifier.fillMaxHeight(), {}, {}, {}, null)
        } }
        compose.onNodeWithContentDescription("Filter tag Anatomy").performClick()
        compose.onNodeWithContentDescription("Options for Cat").assertDoesNotExist()
        compose.onNodeWithContentDescription("Options for Brain").performClick()
        compose.onNodeWithText("Add to tag…").performClick()
        compose.onNodeWithText("Tags separated by commas").performTextReplacement("Anatomy, Biology")
        compose.onNodeWithText("Save").performClick()
        compose.runOnIdle {
            assertEquals("", notes.libraryElements[0].tags)
            assertEquals("Anatomy, Biology", notes.libraryElements[1].tags)
        }
        compose.onNodeWithContentDescription("Options for Brain").performClick()
        compose.onNodeWithText("Rename").performClick()
        compose.onNodeWithText("Name").performTextReplacement("Brain diagram")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithContentDescription("Brain diagram").performClick()
        compose.runOnIdle {
            assertEquals("Cat", notes.libraryElements[0].name)
            assertEquals("Brain diagram", notes.libraryElements[1].name)
            assertEquals(4, notes.document.strokes.size)
        }
    }

    private class IsolatedApplication(private val context: Context, private val directory: File) : Application() {
        private val prefix = "selection-library-${UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir(): File = directory
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            names += prefix + name
            return context.getSharedPreferences(prefix + name, mode)
        }
        fun cleanPreferences() { names.forEach(context::deleteSharedPreferences) }
    }
}
