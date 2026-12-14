package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.view.WindowManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Uses a separate library and preferences; the installed user's notebooks are never opened. */
class NotebookLinksDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private lateinit var directory: File
    private lateinit var application: TestApplication
    private lateinit var notes: NoteViewModel
    private val store = ViewModelStore()
    private var showContents by mutableStateOf(false)
    private var pdfFixture: File? = null

    @Before fun initialize() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "notebook-links-").toFile()
        application = TestApplication(instrumentation.targetContext, directory)
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).forEach {
                it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            notes = NoteViewModel(application)
            store.put("notes", notes)
        }
        compose.setContent { MaterialTheme {
            notes.canvasLinkEdit?.let { CanvasLinkEditor(notes, it) }
            if (showContents) OutlineDialog(notes) { showContents = false }
            if (notes.showingPages) WithFileActions(notes) { PageOverviewScreen(notes) }
        } }
        compose.waitUntil(15000) { notes.ready }
    }

    @After fun close() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { store.clear() }
        application.cleanPreferences()
        directory.deleteRecursively()
        pdfFixture?.delete()
    }

    private fun text() = Ink(objectPoints(.1f, .1f, .4f, .2f), 0, 24f, InkTool.TEXT, text = "Open target")

    @Test fun importedPdfLinksAndBookmarksFollowTheirPagesWhenInsertedReorderedAndSaved() {
        val shared = File(application.cacheDir, "shared").also { it.mkdirs() }
        val file = File.createTempFile("linked-", ".pdf", shared).also { pdfFixture = it }
        val objects = listOf(
            "<< /Type /Catalog /Pages 2 0 R /Outlines 6 0 R >>",
            "<< /Type /Pages /Count 2 /Kids [3 0 R 4 0 R] >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 600 800] /Resources << >> /Annots [5 0 R 10 0 R] >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 600 800] /Resources << >> >>",
            "<< /Type /Annot /Subtype /Link /Rect [60 560 240 640] /A << /S /GoTo /D [4 0 R /XYZ 0 800 1] >> >>",
            "<< /Type /Outlines /First 7 0 R /Last 9 0 R /Count 3 >>",
            "<< /Title (Chapter on destination) /Parent 6 0 R /First 8 0 R /Last 8 0 R /Count 1 /Next 9 0 R /Dest [4 0 R /Fit] >>",
            "<< /Title (Subsection on destination) /Parent 7 0 R /A << /S /GoTo /D [4 0 R /Fit] >> >>",
            "<< /Title (Appendix on source) /Parent 6 0 R /Prev 7 0 R /Dest [3 0 R /Fit] >>",
            "<< /Type /Annot /Subtype /Link /Rect [60 320 240 400] /A << /S /URI /URI (https://example.org/pdf) >> >>"
        )
        file.writeText(buildString {
            append("%PDF-1.4\n")
            val offsets = objects.mapIndexed { index, body ->
                length.also { append("${index + 1} 0 obj\n$body\nendobj\n") }
            }
            val xref = length
            append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
            offsets.forEach { append(it.toString().padStart(10, '0')).append(" 00000 n \n") }
            append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        }, Charsets.US_ASCII)
        val uri = FileProvider.getUriForFile(application, "${application.packageName}.files", file)
        val tap = InkPoint(.25f, .25f)
        val address = pdfPageLink(UUID.randomUUID().toString())
        val fallback = readPdfNavigation(application, uri, null, setOf(1, 0), true, readLinks = true) { target ->
            address.takeIf { target == 1 }
        }
        val fallbackLinks = fallback.links.getValue(0)
        assertEquals(address, fallbackLinks.single { tap in it }.url)
        assertEquals("https://example.org/pdf", fallbackLinks.single { InkPoint(.25f, .55f) in it }.url)
        val onlySource = NoteFiles.pdf(application, Uri.fromFile(file), listOf(0))
        assertNull(onlySource.page.readingLinkAt(tap))
        assertEquals(listOf("Appendix on source"), onlySource.outline().map { it.heading.title })
        compose.runOnIdle {
            notes.createNotebook("PDF link destination")
            notes.inspectPdf(uri, notes.library.selectedId, 1)
        }
        compose.waitUntil(15000) { !notes.operationBusy && notes.pdfImportRequest != null }
        compose.runOnIdle { notes.confirmPdfImport(listOf(1, 0)) }
        compose.waitUntil(15000) { !notes.operationBusy && notes.notebook.pages.size == 3 }
        compose.runOnIdle {
            notes.movePage(1, 0)
            notes.openPage(2)
            val serialized = java.io.ByteArrayOutputStream().also { NotebookCodec.write(notes.notebook, it) }
            val restored = NotebookCodec.read(serialized.toByteArray().inputStream())
            val link = requireNotNull(restored.page.readingLinkAt(tap)) { "PDF links: ${restored.page.strokes.single().text}" }
            assertEquals(restored.pages[0].linkAnchor, pdfPageLinkAnchor(link))
            assertEquals(listOf(0, 0, 2), restored.outline().map { it.pageIndex })
            assertEquals(listOf(0, 1, 0), restored.outline().map { it.depth })
            assertEquals(0, restored.searchText("Subsection on destination").single().pageIndex)
            assertEquals(2, notebookSearchHit(NamedNotebook("search", "PDF", restored), "Appendix on source")?.pageIndex)
            assertTrue(notes.openNotebookLink(link))
            assertEquals(0, notes.notebook.current)
            notes.setPageHeading(1, PageHeading("Manual heading"))
            showContents = true
        }
        compose.onNodeWithText("Manual heading").assertExists()
        compose.onNodeWithText("Custom outline only").performScrollTo().performClick()
        compose.onNodeWithText("Manual heading").assertExists()
        compose.onNodeWithText("Chapter on destination").assertDoesNotExist()
        compose.onNodeWithText("All headings").performScrollTo().performClick()
        compose.onNodeWithText("Chapter on destination").assertExists()
        compose.onNodeWithText("PDF outline only").performScrollTo().performClick()
        compose.onNodeWithText("Manual heading").assertDoesNotExist()
        compose.onNodeWithText("Find headings").performTextInput("Manual heading")
        compose.onNodeWithText("No matching headings").assertExists()
        compose.onNodeWithText("Find headings").performTextClearance()
        compose.onNodeWithContentDescription("Collapse Chapter on destination").performClick()
        compose.onNodeWithText("Subsection on destination").assertDoesNotExist()
        compose.onNodeWithContentDescription("Expand Chapter on destination").performClick()
        compose.onNodeWithText("Subsection on destination").assertExists()
        compose.onNodeWithText("Appendix on source").performClick()
        compose.runOnIdle { assertEquals(2, notes.notebook.current) }
        compose.runOnIdle { notes.showPages() }
        compose.onNodeWithText("All pages").performClick()
        compose.onNodeWithText("Outline").performClick()
        compose.onNodeWithText("Manual heading").assertExists()
        compose.onNodeWithText("Custom outline only").performScrollTo().performClick()
        compose.onNodeWithText("Manual heading").assertExists()
        compose.onNodeWithText("Chapter on destination").assertDoesNotExist()
        compose.onNodeWithText("All headings").performScrollTo().performClick()
        compose.onNodeWithText("Chapter on destination").assertExists()
        compose.onNodeWithText("PDF outline only").performScrollTo().performClick()
        compose.onNodeWithText("Manual heading").assertDoesNotExist()
        compose.onNodeWithContentDescription("Collapse Chapter on destination").performClick()
        compose.onNodeWithText("Subsection on destination").assertDoesNotExist()
        compose.onNodeWithText("Chapter on destination").performClick()
        compose.runOnIdle {
            assertEquals(0, notes.notebook.current)
            assertFalse(notes.showingPages)
        }
    }

    @Test fun pdfLinkFallbackMapsCroppedAndRotatedPages() {
        val file = File.createTempFile("rotated-links-", ".pdf", application.cacheDir).also { pdfFixture = it }
        val address = "https://example.org/crop"
        PDDocument().use { pdf ->
            for (turn in 0..3) {
                val page = PDPage(PDRectangle(600f, 800f)).apply {
                    cropBox = PDRectangle(100f, 200f, 400f, 500f)
                    rotation = turn * 90
                    annotations = listOf(PDAnnotationLink().apply {
                        rectangle = PDRectangle(80f, 300f, 100f, 150f)
                        action = PDActionURI().apply { uri = address }
                    })
                }
                pdf.addPage(page)
            }
            pdf.save(file)
        }
        val navigation = readPdfNavigation(application, Uri.fromFile(file), null, setOf(0, 1, 2, 3),
            includeBookmarks = false, readLinks = true) { null }
        var tap = InkPoint(.1f, .6f)
        for (turn in 0..3) {
            val link = navigation.links.getValue(turn).single()
            assertEquals(address, link.url)
            assertTrue("Wrong tap target for rotation ${turn * 90}: $link", tap in link)
            assertFalse(InkPoint(.5f, .5f) in link)
            tap = InkPoint(1f - tap.y, tap.x)
        }
    }

    @Test fun pagePickerAndReadingNavigationStayInsideADuplicatedNotebook() {
        var sourceId = ""
        compose.runOnIdle {
            notes.createNotebook("Linked original")
            sourceId = notes.library.selectedId!!
            notes.add(text())
            notes.addPage()
            notes.openPage(0)
            notes.editCanvasLink(0)
        }
        compose.onNodeWithText("Notebook", substring = false).performClick()
        compose.onNodeWithText("Linked original", substring = false).performClick()
        compose.onNodeWithText("2", substring = false).performClick()
        compose.onNodeWithText("Save link").performClick()
        compose.runOnIdle {
            assertNull(notes.canvasLinkEdit)
            val originalAddress = notes.document.strokes.single().linkUrl!!
            notes.duplicateNotebook(sourceId)
            val duplicate = notes.library.books.last()
            notes.openNotebook(duplicate.id)
            notes.openPage(0)
            val copiedAddress = notes.document.readingLinkAt(InkPoint(.2f, .15f))!!
            assertEquals(duplicate.id, notebookLinkId(copiedAddress))
            assertEquals(notebookLinkAnchor(originalAddress), notebookLinkAnchor(copiedAddress))
            assertTrue(notes.openNotebookLink(copiedAddress))
            assertEquals(duplicate.id, notes.library.selectedId)
            assertEquals(1, notes.notebook.current)
            assertEquals(sourceId, notebookLinkId(notes.library.books.first { it.id == sourceId }
                .notebook.pages[0].strokes.single().linkUrl!!))
        }
    }

    @Test fun importingABackupNavigatesBetweenTheRestoredNotebooks() {
        var firstId = ""
        var secondId = ""
        compose.runOnIdle {
            notes.createNotebook("Backup A")
            firstId = notes.library.selectedId!!
            notes.add(text())
            notes.createNotebook("Backup B")
            secondId = notes.library.selectedId!!
            notes.addPage()
            val target = notes.notebook.page
            notes.openNotebook(firstId)
            notes.editCanvasLink(0)
            notes.savePageLink(secondId, target)
        }
        lateinit var snapshot: NotebookLibrary
        compose.runOnIdle { snapshot = notes.library }
        val backup = File(directory, "linked-backup.onote")
        backup.outputStream().use { NotebookLibraryCodec.write(snapshot, it) }
        compose.runOnIdle { notes.restoreFile(Uri.fromFile(backup)) }
        compose.waitUntil(15000) { !notes.operationBusy && notes.library.books.size == 4 }
        compose.runOnIdle {
            val restoredA = notes.library.books.last { it.name == "Backup A" }
            val restoredB = notes.library.books.last { it.name == "Backup B" }
            assertNotEquals(firstId, restoredA.id)
            assertNotEquals(secondId, restoredB.id)
            notes.openNotebook(restoredA.id)
            assertTrue(notes.openNotebookLink(notes.document.strokes.single().linkUrl!!))
            assertEquals(restoredB.id, notes.library.selectedId)
            assertEquals(1, notes.notebook.current)
        }
    }

    @Test fun recoveryPointLinksNavigateWithinTheRecoveredVersion() {
        var originalId = ""
        compose.runOnIdle {
            notes.createNotebook("Recovery original")
            originalId = notes.library.selectedId!!
            notes.add(text())
            notes.addPage()
            val target = notes.notebook.page
            notes.openPage(0)
            notes.editCanvasLink(0)
            notes.savePageLink(originalId, target)
            notes.createVersion()
        }
        compose.waitUntil(15000) { !notes.operationBusy && notes.versions.isNotEmpty() }
        compose.runOnIdle { notes.restoreVersion(notes.versions.first()) }
        compose.waitUntil(15000) { !notes.operationBusy && notes.library.selectedId != originalId }
        compose.runOnIdle {
            val recoveredId = notes.library.selectedId!!
            notes.openPage(0)
            assertTrue(notes.openNotebookLink(notes.document.strokes.single().linkUrl!!))
            assertEquals(recoveredId, notes.library.selectedId)
            assertEquals(1, notes.notebook.current)
        }
    }

    private class TestApplication(private val context: Context, private val directory: File) : Application() {
        private val prefix = "notebook-links-${UUID.randomUUID()}-"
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
