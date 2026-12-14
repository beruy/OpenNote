package com.opennote.app

import android.app.Application
import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.*
import org.junit.Assert.*

/** All books, input copies and preferences belong to the disposable test application. */
class PdfImportProcessDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var directory: File

    @Before fun setup() {
        directory = Files.createTempDirectory(context.cacheDir.toPath(),"pdf-import-device-").toFile()
    }

    @After fun cleanup() {
        directory.deleteRecursively()
        assertTrue("Every completed or failed import must remove its working directory",
            File(context.cacheDir,"pdf-import").listFiles().orEmpty().isEmpty())
    }

    private fun fixture(count: Int = 4): File {
        PDFBoxResourceLoader.init(context)
        val file = File(directory,"generated.pdf")
        PDDocument().use { document ->
            repeat(count) { index ->
                val page = PDPage(PDRectangle(300f,420f))
                document.addPage(page)
                PDPageContentStream(document,page).use { content ->
                    content.beginText(); content.setFont(PDType1Font.HELVETICA,16f)
                    content.newLineAtOffset(30f,360f); content.showText("Import fixture page ${index + 1}"); content.endText()
                }
                page.annotations.add(PDAnnotationLink().apply {
                    rectangle = PDRectangle(30f,280f,130f,30f)
                    action = PDActionURI().apply { uri = "https://example.org/page-${index + 1}" }
                })
                page.annotations.add(PDAnnotationLink().apply {
                    rectangle = PDRectangle(30f,230f,130f,30f)
                    destination = PDPageFitDestination().apply { this.page = document.getPage(0) }
                })
            }
            val outline = PDDocumentOutline()
            document.documentCatalog.documentOutline = outline
            repeat(count) { index ->
                outline.addLast(PDOutlineItem().apply {
                    title = "Section ${index + 1}"
                    setDestination(document.getPage(index))
                })
            }
            document.save(file)
        }
        return file
    }

    @Test fun helperImportMatchesThePreviousImporterForImagesLinksTextAndBookmarks() {
        val source = Uri.fromFile(fixture(22))
        val selected = (0 until 22).reversed().toList()
        val old = LegacyPdfFixtureImporter.pdf(context,source,selected)
        val helpers = mutableSetOf<Int>()
        val staged = AtomicBoolean(false)
        val imported = PdfImportClient.read(context,source,selected,onHelper = {
            helpers += it
            if (File(context.cacheDir,"pdf-import").listFiles().orEmpty().any { job -> File(job,"source.pdf").isFile })
                staged.set(true)
        }).notebook
        assertEquals(old.pages.size,imported.pages.size)
        fun links(book: Notebook,index: Int) = book.pages[index].strokes.single().pageLinks().map { link ->
            val anchor = pdfPageLinkAnchor(link.url)
            link.copy(url = if (anchor == null) link.url else "page:" + book.pages.indexOfFirst { it.linkAnchor == anchor })
        }
        for (index in selected.indices) {
            val expected = old.pages[index]
            val actual = imported.pages[index]
            assertEquals(expected.pageSize,actual.pageSize)
            assertEquals(expected.strokes.single().image,actual.strokes.single().image)
            assertEquals(expected.strokes.single().pdfTextBlocks(),actual.strokes.single().pdfTextBlocks())
            assertEquals(expected.strokes.single().pdfBookmarks().map { it.copy(source="fixture") },
                actual.strokes.single().pdfBookmarks().map { it.copy(source="fixture") })
            assertEquals(links(old,index),links(imported,index))
            assertEquals(expected.strokes.single().copy(text="",image=""),actual.strokes.single().copy(text="",image=""))
        }
        assertTrue(helpers.isNotEmpty())
        assertTrue(helpers.all { it != Process.myPid() })
        assertFalse("A seekable PDF must not be copied to the import directory", staged.get())
    }

    @Test fun aNonSeekablePdfStillImportsWithTheSamePageImage() {
        val file = fixture(1)
        val expected = PdfImportClient.read(context, Uri.fromFile(file)).notebook.page.strokes.single().image
        val (read, write) = ParcelFileDescriptor.createPipe()
        val writer = Thread {
            ParcelFileDescriptor.AutoCloseOutputStream(write).use { out -> file.inputStream().use { it.copyTo(out) } }
        }.apply { start() }
        read.use {
            val uri = Uri.fromFile(File("/proc/self/fd/${it.fd}"))
            val imported = PdfImportClient.read(context, uri).notebook
            assertEquals(expected, imported.page.strokes.single().image)
        }
        writer.join(5_000)
        assertFalse(writer.isAlive)
    }

    @Test fun killingTheHelperDuringTextExtractionResumesAndKeepsTheMainProcessAlive() {
        val main = Process.myPid()
        val helpers = mutableSetOf<Int>()
        val result = PdfImportClient.read(context,Uri.fromFile(fixture()),
            crashHook = PdfImportCrashHook(2),onHelper = { helpers += it })
        assertEquals(main,Process.myPid())
        assertTrue(helpers.size >= 2)
        assertEquals(4,result.notebook.pages.size)
        assertTrue(result.replaced.isEmpty())
        assertTrue(result.notebook.pages[2].nativePdfText().isEmpty())
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            assertEquals(listOf(3),result.missingText)
            assertTrue(result.notebook.pages[3].nativePdfText().contains("page 4"))
        }
    }

    @Test fun twoRenderingDeathsInsertAPlaceholderAndContinue() {
        val main = Process.myPid()
        val result = PdfImportClient.read(context,Uri.fromFile(fixture()),
            crashHook = PdfImportCrashHook(1,2,"render"))
        assertEquals(main,Process.myPid())
        assertEquals(listOf(2),result.replaced)
        assertEquals("Page 2 could not be imported",result.notebook.pages[1].strokes.single().text)
        assertEquals(4,result.notebook.pages.size)
        assertTrue(result.notebook.pages[3].strokes.single().isBackground)
    }

    @Test fun normalInspectionCancellationAndInsertionPreserveTheExistingNotebook() {
        val app = TemporaryApplication(context,directory)
        val models = ViewModelStore()
        val sentinel = NoteDocument(strokes=listOf(Ink(listOf(InkPoint(.2f,.3f)),0,3f)))
        LibraryStore(File(directory,"library")).write(NotebookLibrary(
            listOf(NamedNotebook("existing","Existing",Notebook(listOf(sentinel)))),"existing"))
        lateinit var notes: NoteViewModel
        try {
            instrumentation.runOnMainSync { notes = NoteViewModel(app); models.put("notes",notes) }
            await("Library did not load") { notes.ready }
            val uri = Uri.fromFile(fixture(16))
            instrumentation.runOnMainSync { notes.inspectPdf(uri,"existing",1) }
            await("Inspection did not finish") { !notes.operationBusy && notes.pdfImportRequest != null }
            instrumentation.runOnMainSync {
                assertEquals(16,notes.pdfImportRequest!!.pageCount)
                notes.cancelPdfImport()
                assertNull(notes.pdfImportRequest)
                assertEquals(listOf(sentinel),notes.notebook.pages)
                notes.inspectPdf(uri,"existing",1)
            }
            await("Second inspection did not finish") { !notes.operationBusy && notes.pdfImportRequest != null }
            instrumentation.runOnMainSync {
                notes.confirmPdfImport((0 until 16).toList())
                notes.cancelPdfImport()
                assertFalse(notes.operationBusy)
                assertNull(notes.operationMessage)
                assertEquals(listOf(sentinel),notes.notebook.pages)
                notes.inspectPdf(uri,"existing",1)
                notes.cancelPdfImport()
                notes.inspectPdf(uri,"existing",1)
            }
            await("Inspection after active cancellation did not finish") { !notes.operationBusy && notes.pdfImportRequest != null }
            instrumentation.runOnMainSync { notes.confirmPdfImport(listOf(2,0)) }
            await("Insertion failed",120000) { !notes.operationBusy }
            instrumentation.runOnMainSync {
                assertEquals(3,notes.notebook.pages.size)
                assertEquals(sentinel.strokes,notes.notebook.pages.first().strokes)
                assertEquals(2,notes.notebook.pages[1].pdfSource()?.page)
            }
            await("Saving did not finish") { !notes.status.startsWith("Saving") }
        } finally {
            instrumentation.runOnMainSync { models.clear() }
            app.clean()
        }
    }

    @Test fun invalidPdfFailsWithoutCrashingTheApplicationOrLeavingFiles() {
        val file = File(directory,"invalid.pdf").apply { writeText("This is not a PDF") }
        try {
            PdfImportClient.read(context,Uri.fromFile(file))
            fail("Invalid input must fail")
        } catch (_: java.io.IOException) {
            assertTrue(Process.myPid()>0)
        }
    }

    @Test fun importsProvidedPdfIntoADisposableLibraryAndMeasuresBothProcesses() {
        val suppliedIndex = InstrumentationRegistry.getArguments().getString("fixtureIndex")?.toIntOrNull()
        Assume.assumeTrue("A supplied PDF fixture is required",suppliedIndex != null)
        val index = requireNotNull(suppliedIndex)
        require(index in 0..99)
        val input = File(directory,"input.pdf")
        val remote = "/data/local/tmp/opennote-import-fixtures/$index.pdf"
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("cat $remote")).use { source ->
            input.outputStream().use(source::copyTo)
        }
        check(input.length()>100)
        val helper = AtomicInteger()
        val finished = AtomicBoolean(false)
        val manager = context.getSystemService(ActivityManager::class.java)
        val mainPeak = AtomicInteger()
        val helperPeak = AtomicInteger()
        val sampler = Thread({
            while (!finished.get()) {
                val ids = intArrayOf(Process.myPid(),helper.get())
                runCatching { manager.getProcessMemoryInfo(ids) }.getOrNull()?.let { memory ->
                    mainPeak.updateAndGet { maxOf(it,memory[0].totalPss) }
                    helperPeak.updateAndGet { maxOf(it,memory[1].totalPss) }
                }
                SystemClock.sleep(1000)
            }
        },"PDF import memory sample").apply { isDaemon=true; start() }
        val started = SystemClock.elapsedRealtime()
        try {
            val sourcePages = NoteFiles.pdfPageCount(context,Uri.fromFile(input))
            val inspectedAt = SystemClock.elapsedRealtime()
            val limit = InstrumentationRegistry.getArguments().getString("fixturePageLimit")?.toIntOrNull()
                ?.coerceIn(1, NotebookCodec.MAX_PAGES) ?: NotebookCodec.MAX_PAGES
            val selected = (0 until minOf(sourcePages,limit)).toList()
            val helpers = mutableSetOf<Int>()
            val result = PdfImportClient.read(context,Uri.fromFile(input),selected,onHelper = {
                helper.set(it); helpers += it
            },progress = { done,total ->
                if (done % 10 == 0) instrumentation.sendStatus(0,Bundle().apply {
                    putString("stream","PDF_IMPORT progress fixture=$index page=${done+1}/$total\n")
                })
            })
            val book = NamedNotebook("provided","Provided PDF",result.notebook)
            val store = LibraryStore(File(directory,"result-library"))
            store.write(NotebookLibrary(listOf(book),"provided"))
            val restored = requireNotNull(store.read())
            assertEquals(result.notebook.pages,restored.selected!!.notebook.pages)
            assertTrue(helpers.all { it != Process.myPid() })
            val elapsed = SystemClock.elapsedRealtime() - started
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            result.notebook.pages.forEach { page ->
                digest.update(page.strokes.single().image.toByteArray(Charsets.US_ASCII))
                digest.update(0.toByte())
            }
            val imageHash = digest.digest().joinToString("") { "%02x".format(it) }
            instrumentation.sendStatus(0,Bundle().apply {
                putString("stream","PDF_IMPORT_RESULT fixture=$index sourcePages=$sourcePages imported=${selected.size}" +
                    " durationMs=$elapsed inspectionMs=${inspectedAt - started} imageHash=$imageHash mainPeakPssKB=${mainPeak.get()}" +
                    " helperPeakPssKB=${helperPeak.get()} helperProcesses=${helpers.size}" +
                    " missingText=${result.missingText} replaced=${result.replaced}\n")
            })
        } finally { finished.set(true); sampler.join(2000) }
    }

    private fun await(message: String,timeout: Long = 20000,condition: ()->Boolean) {
        val end = SystemClock.elapsedRealtime()+timeout
        while (SystemClock.elapsedRealtime()<end) {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(50)
        }
        fail(message)
    }

    internal class TemporaryApplication(private val context: Context,private val directory: File): Application() {
        private val prefix = "pdf-process-${UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir() = directory
        override fun getSharedPreferences(name: String,mode: Int): SharedPreferences {
            names += prefix+name
            return context.getSharedPreferences(prefix+name,mode)
        }
        fun clean() { names.forEach(context::deleteSharedPreferences) }
    }
}
