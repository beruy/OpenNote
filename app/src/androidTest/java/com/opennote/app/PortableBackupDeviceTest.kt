package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.media.MediaPlayer
import android.net.Uri
import android.view.WindowManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Synthetic media and an isolated library/preferences; never opens personal notebooks. */
class PortableBackupDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private lateinit var directory: File
    private lateinit var application: TestApplication
    private lateinit var notes: NoteViewModel
    private val store = ViewModelStore()
    private val showExport = mutableStateOf(false)
    private var exportedOptions: ExportOptions? = null
    private lateinit var output: File

    @Before fun initialize() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "portable-video-").toFile()
        application = TestApplication(instrumentation.targetContext, directory)
        output = File(directory, "export.onlb")
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).forEach {
                it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            notes = NoteViewModel(application)
            store.put("notes", notes)
        }
        compose.setContent { MaterialTheme {
            val actions = FileActions({}, {}, {}, {}, {}, exportWith = {
                exportedOptions = it
                notes.exportWith(Uri.fromFile(output), it)
            })
            CompositionLocalProvider(LocalFileActions provides actions) {
                if (showExport.value) ExportDialog(notes) { showExport.value = false }
            }
        } }
        compose.waitUntil(15000) { notes.ready }
    }

    @After fun close() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { store.clear() }
        application.cleanPreferences()
        directory.deleteRecursively()
        VideoMedia.initialize(instrumentation.targetContext)
    }

    private fun insertVideo(): File {
        val source = File(directory, "videos/clip.mp4").apply { parentFile!!.mkdirs() }
        instrumentation.context.assets.open("portable-video.mp4").use { input -> source.outputStream().use { input.copyTo(it) } }
        compose.runOnIdle {
            notes.createNotebook("Portable video")
            notes.add(Ink(objectPoints(.1f, .1f, .7f, .5f), 0, 1f, InkTool.VIDEO, text = source.name))
        }
        return source
    }

    @Test fun typedPageRangesAndThumbnailsSelectTheSamePagesForExport() {
        compose.runOnIdle {
            notes.createNotebook("Range export")
            repeat(5) { notes.addPage() }
            showExport.value = true
        }
        val range = compose.onNode(hasSetTextAction())
        val export = compose.onAllNodesWithText("Export", substring = false).filterToOne(hasClickAction())
        range.performScrollTo().performTextReplacement("7")
        export.assertIsNotEnabled()
        range.performTextReplacement("5, 2-3, 3")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithContentDescription("Page 2").assertIsSelected()
        compose.onNodeWithContentDescription("Page 3").performClick().assertIsNotSelected()
        compose.onNodeWithText("Select pages (2/6)").assertExists()
        range.assertTextContains("2, 5")

        // A page can disappear while the dialog is open, for example after sync.
        compose.runOnIdle { notes.deletePages(setOf(4, 5)) }
        export.assertIsNotEnabled()
        range.performScrollTo().performTextReplacement("2, 4")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        export.performScrollTo().performClick()
        compose.waitUntil(15000) { !notes.operationBusy && notes.exportStatus?.uri != null }
        assertEquals(ExportOptions(listOf(1, 3), ExportFormat.PDF), exportedOptions)
        val descriptor = android.os.ParcelFileDescriptor.open(output, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
        android.graphics.pdf.PdfRenderer(descriptor).use { assertEquals(2, it.pageCount) }
    }

    @Test fun videoCheckboxExportsAndRestoresAPlayableVideoAfterTheSourceIsRemoved() {
        val source = insertVideo()
        val expected = source.readBytes()
        compose.runOnIdle { showExport.value = true }
        compose.onNodeWithText("OpenNote", substring = false).performClick()
        compose.onNodeWithText("Include video files").assertIsOff().performClick().assertIsOn()
        compose.onAllNodesWithText("Export", substring = false).filterToOne(hasClickAction()).performClick()
        compose.waitUntil(15000) { !notes.operationBusy && notes.exportStatus?.uri != null }
        assertTrue(exportedOptions!!.includeVideos)
        assertTrue(source.delete()) // Simulate moving the backup to a device without the original file.
        compose.runOnIdle { notes.restoreFile(Uri.fromFile(output)) }
        compose.waitUntil(15000) { !notes.operationBusy }
        var restoredName = ""
        compose.runOnIdle {
            assertEquals("Completed", notes.operationMessage)
            assertEquals(2, notes.library.books.size)
            val restored = notes.library.books.last()
            restoredName = restored.notebook.page.strokes.single().text
            assertNotEquals("clip.mp4", restoredName)
            notes.openNotebook(restored.id)
        }
        val restored = requireNotNull(VideoMedia.file(restoredName))
        assertArrayEquals(expected, restored.readBytes())
        assertNotNull(VideoMedia.poster(restoredName))
        val player = MediaPlayer()
        try {
            player.setDataSource(restored.absolutePath)
            player.setVolume(0f, 0f)
            player.prepare()
            assertTrue(player.duration > 0)
            player.start()
            assertTrue(player.isPlaying)
        } finally { player.release() }
    }

    @Test fun ordinaryExportKeepsLegacyFormatAndDoesNotBundleVideo() {
        insertVideo()
        compose.runOnIdle { notes.exportWith(Uri.fromFile(output), ExportOptions(listOf(0), ExportFormat.NOTEBOOK)) }
        compose.waitUntil(15000) { !notes.operationBusy && notes.exportStatus?.uri != null }
        val library = output.inputStream().use(NotebookLibraryCodec::read)
        assertEquals("clip.mp4", library.selected!!.notebook.page.strokes.single().text)
    }

    @Test fun fullLibraryBackupRestoresVideosSharedAcrossNotebooks() {
        val source = insertVideo()
        compose.runOnIdle {
            notes.duplicateNotebook(notes.library.selectedId!!)
            notes.exportFile(Uri.fromFile(output), "backup-videos")
        }
        compose.waitUntil(15000) { !notes.operationBusy && notes.exportStatus?.uri != null }
        assertTrue(source.delete())
        compose.runOnIdle { notes.restoreFile(Uri.fromFile(output)) }
        compose.waitUntil(15000) { !notes.operationBusy }
        compose.runOnIdle {
            assertEquals("Completed", notes.operationMessage)
            assertEquals(4, notes.library.books.size)
            val references = notes.library.books.takeLast(2).map { it.notebook.page.strokes.single().text }
            assertEquals(1, references.distinct().size)
            assertNotNull(VideoMedia.file(references.first()))
            assertEquals(1, File(directory, "videos").listFiles()!!.size)
        }
    }

    @Test fun incompletePackageLeavesLibraryAndExistingVideoUntouched() {
        val source = insertVideo()
        lateinit var before: NotebookLibrary
        compose.runOnIdle { before = notes.library }
        ZipOutputStream(output.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("library.onlb"))
            NotebookLibraryCodec.write(before, zip)
            zip.closeEntry()
        }
        compose.runOnIdle { notes.restoreFile(Uri.fromFile(output)) }
        compose.waitUntil(15000) { !notes.operationBusy }
        compose.runOnIdle {
            assertEquals(before, notes.library)
            assertEquals("The backup is missing video files", notes.operationMessage)
            assertTrue(source.isFile)
            assertEquals(listOf(source.name), File(directory, "videos").list()!!.toList())
        }
    }

    private class TestApplication(private val context: Context, private val directory: File) : Application() {
        private val prefix = "portable-backup-${UUID.randomUUID()}-"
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
