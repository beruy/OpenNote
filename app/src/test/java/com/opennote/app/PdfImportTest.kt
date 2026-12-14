package com.opennote.app

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PdfImportTest {
    @get:Rule val temporary = TemporaryFolder()
    private val text = listOf(PdfTextBlock("Readable PDF",.1f,.1f,.7f,.2f))
    private fun files(selected: List<Int>) = PdfImportFiles(temporary.newFolder()).also { it.writePlan(selected,true) }
    private fun save(files: PdfImportFiles, request: PdfPageRequest, searchable: Boolean = true,
        size: PageSize = PageSize(), targets: Set<Int> = emptySet(), links: List<PageLink> = emptyList()) {
        files.savePage(request,byteArrayOf(1,2,3),size,encodePdfPage(links,if (searchable) text else emptyList()),
            targets,PdfEncodingHint().apply { shrinks = 1; quality = 2 })
    }

    @Test fun assemblesOrderedPageFilesWithExistingInkFieldsAnchorsAndCodec() {
        val files = files(listOf(1,0))
        val anchor = files.plan().getJSONArray("anchors").getString(1)
        val first = PdfPageRequest(0,1,10000,0,0,true,false)
        val second = first.copy(order=1,sourcePage=0)
        save(files,first,size=PageSize(700f,1000f),targets=setOf(0),
            links=listOf(PageLink(.1f,.6f,.3f,.7f,pdfPageLink(anchor))))
        save(files,second,size=PageSize(1200f,800f))
        val result = files.assemble(listOf(1,0),false)
        val page = result.notebook.pages.first()
        val ink = page.strokes.single()
        assertEquals(Base64.getEncoder().encodeToString(byteArrayOf(1,2,3)),ink.image)
        assertEquals(PageSize(700f,1000f),page.pageSize)
        assertEquals(PageSize(1200f,800f),result.notebook.pages[1].pageSize)
        assertTrue(ink.locked); assertTrue(ink.isBackground)
        assertEquals(text,ink.pdfTextBlocks())
        assertEquals(pdfPageLink(anchor),ink.pageLinks().single().url)
        assertNull(page.linkAnchor); assertEquals(anchor,result.notebook.pages[1].linkAnchor)
        assertTrue(page.undo.isEmpty())
        val encoded = ByteArrayOutputStream().also { NoteCodec.write(page,it) }.toByteArray()
        assertEquals(page,NoteCodec.read(encoded.inputStream()))
        assertNull(result.message)
    }

    @Test fun aMetadataCrashResumesTheSamePageWithoutMetadataThenRestoresItForTheNextPage() {
        val files = files(listOf(4,1,7))
        val requests = mutableListOf<PdfPageRequest>()
        val result = runPdfImport(files,listOf(4,1,7),100000,{ _, _ -> }) { request ->
            requests += request
            if (request.order == 1 && request.metadata) {
                files.mark(request.order,"metadata",PageSize())
                throw PdfHelperDied()
            }
            save(files,request,request.metadata)
        }
        assertEquals(listOf(0,1,1,2),requests.map { it.order })
        assertEquals(listOf(true,true,false,true),requests.map { it.metadata })
        assertEquals(listOf(true,true,false,false),requests.map { it.overlapEncoding })
        assertEquals(requests[1].budget,requests[2].budget)
        assertEquals(1,requests.last().shrinks); assertEquals(2,requests.last().quality)
        assertEquals(listOf(2),result.missingText)
        assertTrue(result.replaced.isEmpty())
        assertTrue(result.message!!.contains("pages 2"))
    }

    @Test fun aLookaheadCrashRetriesTheCurrentPageWithAllMetadataAndSerialEncoding() {
        val files = files(listOf(0,1))
        val requests = mutableListOf<PdfPageRequest>()
        val result = runPdfImport(files,listOf(0,1),100000,{ _, _ -> }) { request ->
            requests += request
            if (requests.size == 1) {
                files.mark(request.order,"lookahead")
                throw PdfHelperDied()
            }
            save(files,request,request.metadata)
        }
        assertEquals(listOf(0,0,1),requests.map { it.order })
        assertTrue(requests.all { it.metadata })
        assertEquals(listOf(true,false,false),requests.map { it.overlapEncoding })
        assertNull(result.message)
    }

    @Test fun twoRenderDeathsReplaceThePageAndImportContinues() {
        val files = files(listOf(0,7,2))
        val attempts = mutableListOf<Int>()
        val result = runPdfImport(files,listOf(0,7,2),100000,{ _, _ -> }) { request ->
            attempts += request.order
            if (request.order == 1) {
                files.mark(1,"render",PageSize(800f,600f))
                throw PdfHelperDied()
            }
            save(files,request)
        }
        assertEquals(listOf(0,1,1,2),attempts)
        assertEquals(listOf(8),result.replaced)
        val placeholder = result.notebook.pages[1]
        assertEquals(PageSize(800f,600f),placeholder.pageSize)
        assertEquals("Page 8 could not be imported",placeholder.strokes.single().text)
        assertEquals(InkTool.TEXT,placeholder.strokes.single().tool)
        assertEquals(3,result.notebook.pages.size)
    }

    @Test fun aLostAcknowledgementUsesTheCommittedResultWithoutDuplicatingOrRetryingIt() {
        val files = files(listOf(0,1))
        var calls = 0
        val result = runPdfImport(files,listOf(0,1),100000,{ _, _ -> }) { request ->
            calls++
            save(files,request)
            if (request.order == 0) throw PdfHelperDied()
        }
        assertEquals(2,calls)
        assertEquals(2,result.notebook.pages.size)
        assertTrue(result.missingText.isEmpty())
        assertTrue(result.replaced.isEmpty())
    }

    @Test fun failedGlobalNavigationIsNotReparsedAfterTheHelperRestarts() {
        val files = files(listOf(0,1))
        val requests = mutableListOf<PdfPageRequest>()
        val result = runPdfImport(files,listOf(0,1),100000,{ _, _ -> }) { request ->
            requests += request
            if (!request.skipNavigation) {
                files.mark(request.order,"navigation")
                throw PdfHelperDied()
            }
            save(files,request,request.metadata)
        }
        assertEquals(listOf(false,true,true),requests.map { it.skipNavigation })
        assertTrue(requests.last().metadata)
        assertTrue(result.navigationSkipped)
        assertEquals(listOf(1),result.missingText)
    }

    @Test fun retryPolicyBoundsFailuresAfterAMetadataCrashAndTwoSafePasses() {
        val recovery = PdfPageRecovery()
        assertFalse(recovery.failed("metadata"))
        assertTrue(recovery.metadataDisabled)
        assertFalse(recovery.failed("metadata"))
        assertTrue(recovery.failed("render"))
    }

    @Test fun incompleteMetadataDoesNotCountAsACompletedPage() {
        val files = files(listOf(0))
        files.image(0).writeBytes(byteArrayOf(1))
        File(files.directory,"0.json.tmp").writeText("{}")
        assertFalse(files.complete(0))
    }

    @Test fun interruptedImportsStopBeforeCallingTheHelper() {
        val files = files(listOf(0))
        Thread.currentThread().interrupt()
        try {
            runPdfImport(files,listOf(0),100000,{ _, _ -> }) { fail("Cancelled work must not start") }
            fail("Expected interruption")
        } catch (_: InterruptedException) {
            assertFalse(files.complete(0))
        } finally { Thread.interrupted() }
    }

    @Test fun pageWarningsUseCompactSourcePageRanges() {
        assertEquals("1–3, 6, 8–9",pdfPageRanges(listOf(3,1,2,9,8,6,2)))
    }

    @Test fun startupCleanupRemovesOnlyAbandonedImportJobDirectories() {
        val cache = temporary.newFolder()
        val job = PdfImportFiles.job(cache,java.util.UUID.randomUUID().toString())
        assertTrue(job.directory.mkdirs())
        File(job.directory,"PDFBox-scratch.tmp").writeText("partial helper scratch")
        val unrelated = File(cache,"pdf-import/unrelated").apply { mkdirs() }
        File(unrelated,"keep.txt").writeText("unrelated")
        PdfImportClient.cleanAbandoned(cache)
        assertFalse(job.directory.exists())
        assertTrue(File(unrelated,"keep.txt").isFile)
    }
}
