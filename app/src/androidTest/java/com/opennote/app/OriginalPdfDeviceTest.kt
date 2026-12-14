package com.opennote.app

import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.*
import org.junit.Assert.*

class OriginalPdfDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var folder: File
    private lateinit var app: PdfImportProcessDeviceTest.TemporaryApplication
    @Before fun setup() {
        folder = Files.createTempDirectory(context.cacheDir.toPath(),"original-pdf-test-").toFile()
        app = PdfImportProcessDeviceTest.TemporaryApplication(context,folder)
        PdfDocuments.initialize(app); PdfTiles.initialize(app); PdfMetadata.initialize(app)
        PDFBoxResourceLoader.init(context)
    }
    @After fun cleanup() { app.clean(); folder.deleteRecursively(); PdfDocuments.initialize(context); PdfMetadata.initialize(context) }
    private fun fixture(): File = File(folder,"original.pdf").also { file ->
        PDDocument().use { pdf ->
            repeat(4) { index ->
                val page = PDPage(PDRectangle(320f,440f)).apply { rotation = index * 90; cropBox = PDRectangle(10f,20f,300f,400f) }
                pdf.addPage(page)
                PDPageContentStream(pdf,page).use { content ->
                    content.beginText(); content.setFont(PDType1Font.HELVETICA,18f)
                    content.newLineAtOffset(40f,250f); content.showText("Original searchable page ${index+1}"); content.endText()
                }
            }
            pdf.save(file)
        }
    }
    @Test fun originalBytesTilesVectorExportBackupAndChunkSyncSurviveAnnotation() {
        val input = fixture()
        val imported = PdfDocumentImport.read(app,Uri.fromFile(input),null,"Original")
        val source = requireNotNull(imported.notebook.page.pdfSource())
        assertArrayEquals(input.readBytes(),PdfDocuments.file(source.id).readBytes())
        assertTrue(imported.notebook.pages.all { it.strokes.single().image.startsWith("opennote-pdf:") })
        val native = PdfTiles.engine().render(source,512,512,100,200,2400f,3200f)
        assertEquals(512,native.width); native.recycle()
        val pen = Ink(listOf(InkPoint(.2f,.2f,.3f),InkPoint(.5f,.5f,.9f)),0xFFFF0000.toInt(),3f)
        val book = imported.notebook.copy(pages = imported.notebook.pages.map { it.add(pen) })
        val exported = ByteArrayOutputStream().also { NoteFiles.exportPdf(book,it) }.toByteArray()
        PDDocument.load(exported).use { pdf ->
            assertEquals(4,pdf.numberOfPages)
            val text = PDFTextStripper().getText(pdf)
            val originalText = PDDocument.load(input).use { PDFTextStripper().getText(it) }
            assertEquals("Original textual content must survive export",originalText,text)
            val compact = text.filterNot(Char::isWhitespace)
            repeat(4) { assertTrue(compact.contains("Originalsearchablepage${it+1}")) }
        }
        val exportFile = File(folder,"exported.pdf").apply { writeBytes(exported) }
        val exportedId = PdfDocumentImport.prepare(app,Uri.fromFile(exportFile),"Export test").first
        repeat(4) { index ->
            val rendered = PdfTiles.engine().render(PdfSource(exportedId,index),600,800,0,0,600f,800f)
            try {
                val pixel = rendered.getPixel(210,280)
                assertTrue("Ink moved on rotated page $index",android.graphics.Color.red(pixel) > android.graphics.Color.green(pixel) + 30)
            } finally { rendered.recycle() }
        }
        assertArrayEquals(input.readBytes(),PdfDocuments.file(source.id).readBytes())
        val library = NotebookLibrary(listOf(NamedNotebook("test","PDF",book)),"test")
        val store = LibraryStore(File(folder,"library")); store.write(library)
        assertEquals(book.pages,store.read()!!.selected!!.notebook.pages)
        val backup = ByteArrayOutputStream().also { NotebookBackups.write(library,File(folder,"videos"),it) }.toByteArray()
        val offer = LocalPullOffer(LocalSyncPatch(NotebookLibrary(),library),LocalPageIndex())
        val receiver = File(folder,"receiver").apply { mkdirs() }
        val target = PdfImportProcessDeviceTest.TemporaryApplication(context,receiver)
        PdfDocuments.initialize(target)
        val receive = LocalPullReceive(offer.manifest,emptyMap(),LocalMediaDisk(File(receiver,"chunks")))
        var objects = 0
        while (true) {
            val request = receive.next() ?: break
            receive.receive(request, if (request.media) offer.media(request.hash) else offer.page(request.hash)); objects++
        }
        val restored = receive.patch().next
        assertEquals(4,restored.selected!!.notebook.pages.size)
        assertArrayEquals(input.readBytes(),PdfDocuments.file(source.id).readBytes())
        assertTrue(objects > 4)
        val edited = library.copy(books = library.books.map { it.copy(notebook = it.notebook.withPage(it.notebook.page.add(pen))) })
        val nextOffer = LocalPullOffer(LocalSyncPatch(library,edited),LocalPageIndex())
        val installed = LocalPageIndex().scan(listOf(restored))
        val update = LocalPullReceive(nextOffer.manifest,installed,LocalMediaDisk(File(receiver,"chunks")))
        var updatedPages = 0
        while (true) {
            val request = update.next() ?: break
            assertFalse("A stroke edit must reuse the original PDF chunks",request.media)
            update.receive(request,nextOffer.page(request.hash)); updatedPages++
        }
        assertEquals(1,updatedPages)
        assertEquals(4,update.patch().next.selected!!.notebook.pages.size)
        PdfDocuments.discard(source.id)
        NotebookBackups.prepare(backup.inputStream(),File(receiver,"videos")).use { prepared ->
            prepared.install(); prepared.accept()
            assertEquals(book.pages.size,prepared.library.selected!!.notebook.pages.size)
        }
        assertArrayEquals(input.readBytes(),PdfDocuments.file(source.id).readBytes())
        val remote = mutableMapOf<String,ByteArray>()
        val sender = CloudChunkTransfer(CloudChunkCache(File(receiver,"cloud-outbound")))
        val root = sender.prepare(library,null,null,{ hash,_,bytes -> remote[hash] = bytes; hash })
        assertEquals(3,org.json.JSONObject(String(root.encode())).getInt("version"))
        val cloudFolder = File(folder,"cloud-receiver").apply { mkdirs() }
        val cloudApp = PdfImportProcessDeviceTest.TemporaryApplication(context,cloudFolder)
        PdfDocuments.initialize(cloudApp)
        val cloud = CloudChunkTransfer(CloudChunkCache(File(cloudFolder,"cloud-cache")))
        assertEquals(4,cloud.receive(root,{ id,_ -> requireNotNull(remote[id]) }).selected!!.notebook.pages.size)
        assertArrayEquals(input.readBytes(),PdfDocuments.file(source.id).readBytes())
        var uploads = 0
        sender.prepare(edited,root,null,{ hash,media,bytes ->
            assertFalse("Drive must reuse the original PDF after an ink edit",media)
            uploads++; remote[hash]=bytes; hash
        })
        assertEquals(1,uploads)
        cloudApp.clean()
        target.clean()
    }

    @Test fun largePdfCopiesAndDisplaysWithoutRenderingTheOtherPages() {
        val fixture = InstrumentationRegistry.getArguments().getString("fixtureIndex")
        Assume.assumeTrue(fixture != null)
        val file = File(folder,"large.pdf")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
            "cat /data/local/tmp/opennote-import-fixtures/$fixture.pdf")).use { input -> file.outputStream().use(input::copyTo) }
        val started = SystemClock.elapsedRealtime()
        val result = PdfDocumentImport.read(app,Uri.fromFile(file),(0 until 300).toList(),"Large PDF")
        val opened = SystemClock.elapsedRealtime()
        val source = requireNotNull(result.notebook.page.pdfSource())
        val bitmap = PdfTiles.engine().render(source,360,504,0,0,360f,504f)
        bitmap.recycle()
        val shown = SystemClock.elapsedRealtime()
        fun hash(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer,0,count) }
            }
            return digest.digest().localHex()
        }
        assertEquals(hash(file),hash(PdfDocuments.file(source.id)))
        assertEquals(300,result.notebook.pages.size)
        instrumentation.sendStatus(0,Bundle().apply { putString("stream",
            "ORIGINAL_PDF_RESULT pages=300 bytes=${file.length()} copyAndImportMs=${opened-started} firstPageMs=${shown-started}\n") })
    }
}
