package com.opennote.app

import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.core.graphics.createBitmap
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/** All native PDF access lives in this dedicated process. Replies contain only small control messages. */
class PdfImportService : Service() {
    private val executor = Executors.newSingleThreadExecutor()
    private val encoding = Executors.newSingleThreadExecutor()
    private var engine: PdfImportEngine? = null
    private var source: ParcelFileDescriptor? = null
    private var inspected: PdfRenderer? = null
    private var currentJob: String? = null
    private val messenger by lazy { Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(message: Message) {
            val request = Message.obtain(message)
            executor.execute { handle(request) }
        }
    }) }

    override fun onBind(intent: Intent): IBinder? =
        messenger.binder.takeIf { openNoteProcessName(this).endsWith(":pdfimport") }

    private fun reply(request: Message, kind: Int, data: Bundle = Bundle()) {
        runCatching { request.replyTo?.send(Message.obtain().apply {
            what = kind; arg1 = request.arg1; this.data = data
        }) }
    }

    private fun handle(message: Message) {
        try {
            val job = requireNotNull(message.data.getString("job"))
            val files = PdfImportFiles.job(cacheDir, job)
            if (job != currentJob) {
                closeJob()
                @Suppress("DEPRECATION")
                source = message.data.getParcelable("sourceDescriptor")
                require(source != null || files.source.isFile) { "The PDF import source is unavailable" }
                currentJob = job
            }
            val descriptor = source
            val openSource = { descriptor?.let { ParcelFileDescriptor.dup(it.fileDescriptor) }
                ?: ParcelFileDescriptor.open(files.source, ParcelFileDescriptor.MODE_READ_ONLY) }
            reply(message, PDF_STARTED, Bundle().apply { putInt("pid", Process.myPid()) })
            when (message.what) {
                PDF_COUNT -> {
                    val renderer = inspected ?: openPdf(openSource()).also { inspected = it }
                    val count = renderer.pageCount
                    require(count in 1..10000) { "PDF must contain 1–10000 pages" }
                    reply(message, PDF_COUNT, Bundle().apply { putInt("count", count) })
                }
                PDF_PAGE -> {
                    if (engine == null) {
                        engine = PdfImportEngine(this, files, openSource, descriptor != null, inspected, encoding)
                        inspected = null
                    }
                    val data = message.data
                    requireNotNull(engine).page(PdfPageRequest(data.getInt("order"), data.getInt("source"),
                        data.getInt("budget"), data.getInt("shrinks"), data.getInt("quality"),
                        data.getBoolean("metadata"), data.getBoolean("skipNavigation"), data.getBoolean("overlapEncoding")))
                    reply(message, PDF_PAGE)
                }
                PDF_CLOSE -> {
                    closeJob()
                    reply(message, PDF_CLOSE)
                }
            }
        } catch (error: Exception) {
            android.util.Log.w("OpenNotePdfImport", "PDF worker command ${message.what} failed", error)
            closeJob()
            reply(message, PDF_ERROR, Bundle().apply { putString("error", error.message ?: "Could not import PDF") })
        }
    }

    private fun closeJob() {
        runCatching { engine?.close() }
        runCatching { inspected?.close() }
        runCatching { source?.close() }
        engine = null
        inspected = null
        source = null
        currentJob = null
    }

    override fun onDestroy() {
        executor.shutdownNow()
        encoding.shutdownNow()
        super.onDestroy()
        // The dedicated process owns all PDF caches, including native calls that cannot be interrupted.
        if (openNoteProcessName(this).endsWith(":pdfimport")) Process.killProcess(Process.myPid())
    }
}

private fun openPdf(descriptor: ParcelFileDescriptor): PdfRenderer {
    return try {
        // Binder descriptors share their file position with earlier renderers and surviving clients.
        android.system.Os.lseek(descriptor.fileDescriptor, 0L, android.system.OsConstants.SEEK_SET)
        PdfRenderer(descriptor)
    } catch (error: Throwable) { descriptor.close(); throw error }
}

private class PdfImportEngine(private val context: android.content.Context,
    private val files: PdfImportFiles, private val openSource: () -> ParcelFileDescriptor,
    private val useDescriptor: Boolean, initialRenderer: PdfRenderer?,
    private val encoding: ExecutorService) : AutoCloseable {
    private val plan = files.plan()
    private val selected = plan.getJSONArray("selected").let { values -> List(values.length()) { values.getInt(it) } }
    private val addresses = selected.mapIndexed { order, source -> source to plan.getJSONArray("anchors").getString(order) }.toMap()
    private val includeLinks = plan.getBoolean("includeLinks")
    private val targets = mutableSetOf<Int>()
    private val canOverlap = android.os.Build.VERSION.SDK_INT >= 35 && Runtime.getRuntime().availableProcessors() > 2 &&
        context.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == false
    private var renderer: PdfRenderer? = initialRenderer
    private var rendered = 0
    private var navigation: PdfNavigation? = null
    private class PreparedPage(val source: Int, val bitmap: Bitmap, val fullQuality: ByteArray)
    private var prepared: PreparedPage? = null

    private fun render(page: PdfRenderer.Page): Bitmap {
        val scale = minOf(2000f / page.width, 2800f / page.height)
        val bitmap = createBitmap((page.width * scale).roundToInt().coerceAtLeast(1),
            (page.height * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bitmap
        } catch (error: Throwable) {
            bitmap.recycle()
            throw error
        }
    }

    private fun prepareNext(source: Int) {
        val bitmap = requireNotNull(renderer).openPage(source).use(::render)
        try {
            prepared = PreparedPage(source, bitmap, encodeFullQualityPdf(bitmap))
        } catch (error: Throwable) {
            bitmap.recycle()
            throw error
        }
    }

    private fun address(source: Int): String? = addresses[source]?.takeIf { includeLinks }?.let {
        targets += source
        pdfPageLink(it)
    }

    private fun navigation(request: PdfPageRequest): PdfNavigation {
        if (!request.metadata || request.skipNavigation) return PdfNavigation()
        navigation?.let { return it }
        val file = File(files.directory, "navigation.json")
        if (file.isFile) {
            val cached = JSONObject(file.readText())
            val references = cached.getJSONArray("targets")
            repeat(references.length()) { targets += references.getInt(it) }
            val pages = cached.getJSONObject("pages")
            val backgrounds = selected.associateWith { source ->
                Ink(emptyList(),0,1f,InkTool.IMAGE,isBackground = true,text = pages.getString("$source"))
            }
            return PdfNavigation(backgrounds.mapValues { it.value.pdfBookmarks() },
                backgrounds.mapValues { it.value.pageLinks() }).also { navigation = it }
        }
        files.mark(request.order, "navigation")
        val result = readPdfNavigation(context, android.net.Uri.fromFile(files.source), files.source, selected.toSet(),
            includeLinks, android.os.Build.VERSION.SDK_INT < 35,
            bookmarkSource = plan.getString("bookmarkSource"), scratchDirectory = files.directory,
            sourceDescriptor = openSource.takeIf { useDescriptor },
            pageAddress = ::address)
        val pages = JSONObject()
        for (source in selected) pages.put("$source", encodePdfPage(result.links[source].orEmpty(),
            emptyList(), result.bookmarks[source].orEmpty()))
        PdfImportFiles.writeJson(file, JSONObject().put("pages", pages).put("targets", JSONArray(targets.toList())))
        navigation = result
        return result
    }

    fun page(request: PdfPageRequest) {
        require(selected.getOrNull(request.order) == request.sourcePage) { "The PDF page does not match the import plan" }
        val navigation = navigation(request)
        files.mark(request.order, "render")
        crashHook(request, "render")
        if (renderer == null || rendered == 20) {
            renderer?.close()
            renderer = openPdf(openSource())
            rendered = 0
        }
        var lookAhead = false
        val finishPage = requireNotNull(renderer).openPage(request.sourcePage).use { page ->
            val size = runCatching { PageSize.millimeters(page.width*25.4f/72f,page.height*25.4f/72f) }
                .getOrElse { throw IllegalArgumentException("PDF page ${request.sourcePage + 1} is outside the supported 21–2100 mm dimensions.",it) }
            files.mark(request.order, "render", size)
            val hint = PdfEncodingHint().apply { shrinks = request.shrinks; quality = request.quality }
            val cached = prepared
            prepared = null
            check(cached == null || cached.source == request.sourcePage)
            val bitmap = cached?.bitmap ?: render(page)
            fun encode() = try { encodePdfBitmapBytes(bitmap, request.budget, hint, cached?.fullQuality) }
                finally { bitmap.recycle() }
            // Render and extract in PDFium on the same thread. The encoder only owns this bitmap.
            val pending = if (canOverlap && request.metadata && request.overlapEncoding) {
                try { encoding.submit<ByteArray> { encode() } }
                catch (error: Exception) { bitmap.recycle(); throw error }
            } else null
            val serialImage = if (pending == null) encode() else null
            files.mark(request.order, "metadata", size)
            crashHook(request, "metadata")
            fun link(bounds: RectF, address: String) = PageLink(bounds.left/page.width,bounds.top/page.height,
                bounds.right/page.width,bounds.bottom/page.height,address)
            val web = if (request.metadata && android.os.Build.VERSION.SDK_INT >= 35) runCatching {
                page.linkContents.flatMap { item ->
                    val url = item.uri.toString()
                    if (safeLinkAddress(url)) item.bounds.map { link(it,url) } else emptyList()
                }
            }.getOrDefault(emptyList()) else emptyList()
            val internal = if (request.metadata && includeLinks && android.os.Build.VERSION.SDK_INT >= 35) runCatching {
                page.gotoLinks.flatMap { item ->
                    val url = address(item.destination.pageNumber) ?: return@flatMap emptyList()
                    item.bounds.map { link(it,url) }
                }
            }.getOrDefault(emptyList()) else emptyList()
            val text = if (request.metadata && android.os.Build.VERSION.SDK_INT >= 35) runCatching {
                val contents = page.textContents
                val direct = contents.filter { it.bounds.isNotEmpty() }.map { item ->
                    PdfTextBlock(item.text,item.bounds.minOf { it.left }/page.width,item.bounds.minOf { it.top }/page.height,
                        item.bounds.maxOf { it.right }/page.width,item.bounds.maxOf { it.bottom }/page.height)
                }
                val located = if (direct.isNotEmpty()) emptyList() else contents.filter { it.bounds.isEmpty() }
                    .flatMap { it.text.lines() }.map(String::trim).filter { it.isNotBlank() && it.length <= 2000 }
                    .distinct().take(48).flatMap { value ->
                        page.searchText(value).mapNotNull { match ->
                            val bounds = match.bounds
                            if (bounds.isEmpty()) null else match.textStartIndex to PdfTextBlock(value,
                                bounds.minOf { it.left }/page.width,bounds.minOf { it.top }/page.height,
                                bounds.maxOf { it.right }/page.width,bounds.maxOf { it.bottom }/page.height)
                        }
                    }.sortedBy { it.first }.map { it.second }
                (direct + located).distinct()
            }.getOrDefault(emptyList()) else emptyList()
            val metadata = encodePdfPage(web + internal + navigation.links[request.sourcePage].orEmpty(),
                text,navigation.bookmarks[request.sourcePage].orEmpty())
            lookAhead = cached == null && pending != null && !pending.isDone && rendered < 19 &&
                request.shrinks == 0 && request.quality <= 1 && Runtime.getRuntime().maxMemory() >= 256L * 1024 * 1024
            val finish = {
                val encoded = serialImage ?: requireNotNull(pending).get()
                files.savePage(request,encoded,size,metadata,targets,hint)
            }
            finish
        }
        val next = selected.getOrNull(request.order + 1)
        if (lookAhead && next != null) {
            // All PDFium calls stay on one thread. While the encoder finishes this page, prepare
            // one candidate for the next. Its actual budget and quality are decided in page order.
            files.mark(request.order, "lookahead")
            try { prepareNext(next) } catch (_: Exception) { /* Retry when the page is requested. */ }
        }
        finishPage()
        rendered++
    }

    private fun crashHook(request: PdfPageRequest, stage: String) {
        if (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0 ||
            plan.optInt("crashOrder",-1) != request.order || plan.optString("crashStage") != stage) return
        val file = File(files.directory,"test-crashes.json")
        val count = if (file.isFile) JSONObject(file.readText()).getInt("count") else 0
        if (count >= plan.optInt("crashTimes",1)) return
        PdfImportFiles.writeJson(file,JSONObject().put("count",count+1))
        Process.killProcess(Process.myPid())
        kotlin.system.exitProcess(1)
    }

    override fun close() {
        prepared?.bitmap?.recycle()
        prepared = null
        renderer?.close()
        renderer = null
    }
}
