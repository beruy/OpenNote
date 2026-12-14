package com.opennote.app

import android.app.Service
import android.content.*
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.*
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import androidx.core.graphics.createBitmap

internal interface PdfRenderEngine {
    fun inspect(id: String): List<Pair<Int, Int>>
    fun render(source: PdfSource, width: Int, height: Int, x: Int, y: Int, fullWidth: Float, fullHeight: Float): Bitmap
    fun metadata(source: PdfSource): String
}

/** A single caller serializes PDFium in a disposable process, including after a native crash. */
internal class AndroidPdfRenderEngine(private val context: Context) : PdfRenderEngine {
    private val replies = LinkedBlockingQueue<Message>()
    private val thread = HandlerThread("PDF viewer replies").apply { start() }
    private val messenger = Messenger(object : Handler(thread.looper) {
        override fun handleMessage(message: Message) { replies.offer(Message.obtain(message)) }
    })
    private var remote: Messenger? = null
    private var sequence = 0
    private var bound = false
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            remote = Messenger(binder)
            replies.offer(Message.obtain().apply { what = 0 })
        }
        override fun onServiceDisconnected(name: ComponentName) {
            remote = null
            replies.offer(Message.obtain().apply { what = -1 })
        }
    }

    @Synchronized private fun request(command: Int, source: PdfSource, data: Bundle = Bundle()): Bundle {
        check(Looper.myLooper() != Looper.getMainLooper())
        try {
            if (remote == null) {
                if (bound) context.unbindService(connection)
                replies.clear()
                bound = context.bindService(Intent(context, PdfRenderService::class.java), connection, Context.BIND_AUTO_CREATE)
                check(bound && replies.poll(20, TimeUnit.SECONDS)?.what == 0) { "The PDF viewer could not start" }
            }
            val id = ++sequence
            ParcelFileDescriptor.open(PdfDocuments.file(source.id), ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            requireNotNull(remote).send(Message.obtain().apply {
                what = command; arg1 = id; replyTo = messenger
                this.data = data.apply { putString("id", source.id); putInt("page", source.page); putParcelable("source", descriptor) }
            })
            }
            while (true) {
                val result = replies.poll(30, TimeUnit.SECONDS) ?: error("The PDF viewer timed out")
                check(result.what != -1) { "The PDF viewer restarted. Open this page again." }
                if (result.arg1 != id) continue
                result.data.classLoader = Bitmap::class.java.classLoader
                result.data.getString("error")?.let { error(it) }
                return result.data
            }
        } catch (error: Exception) {
            if (bound) runCatching { context.unbindService(connection) }
            bound = false; remote = null
            throw error
        }
    }

    override fun inspect(id: String): List<Pair<Int, Int>> {
        val dimensions = requireNotNull(request(1, PdfSource(id, 0)).getIntArray("dimensions"))
        return dimensions.toList().chunked(2).map { it[0] to it[1] }
    }
    @Suppress("DEPRECATION")
    override fun render(source: PdfSource, width: Int, height: Int, x: Int, y: Int, fullWidth: Float, fullHeight: Float): Bitmap =
        requireNotNull(request(2, source, Bundle().apply {
            putInt("width", width); putInt("height", height); putInt("x", x); putInt("y", y)
            putFloat("fullWidth", fullWidth); putFloat("fullHeight", fullHeight)
        }).getParcelable("bitmap"))
    override fun metadata(source: PdfSource): String = request(3, source).getString("text").orEmpty()
}

class PdfRenderService : Service() {
    private val executor = Executors.newSingleThreadExecutor()
    private var renderer: PdfRenderer? = null
    private var document: String? = null
    private var rendered = 0
    private val messenger by lazy { Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(message: Message) {
            val request = Message.obtain(message)
            executor.execute { handle(request) }
        }
    }) }
    override fun onBind(intent: Intent): IBinder = messenger.binder

    private fun handle(request: Message) {
        val result = Bundle()
        var bitmap: Bitmap? = null
        try {
            val id = requireNotNull(request.data.getString("id"))
            if (document != id || renderer == null || rendered >= 128) {
                renderer?.close()
                renderer = null
                @Suppress("DEPRECATION")
                val source = requireNotNull(request.data.getParcelable<ParcelFileDescriptor>("source"))
                val descriptor = ParcelFileDescriptor.dup(source.fileDescriptor)
                renderer = try { PdfRenderer(descriptor) } catch (error: Throwable) { descriptor.close(); throw error }
                document = id; rendered = 0
            }
            val pdf = requireNotNull(renderer)
            when (request.what) {
                1 -> {
                    require(pdf.pageCount in 1..10000)
                    // Read geometry without rendering, so mixed page sizes never change during a scroll.
                    val dimensions = IntArray(pdf.pageCount * 2)
                    repeat(pdf.pageCount) { index -> pdf.openPage(index).use { page ->
                        dimensions[index * 2] = page.width; dimensions[index * 2 + 1] = page.height
                    } }
                    result.putIntArray("dimensions", dimensions)
                }
                2 -> pdf.openPage(request.data.getInt("page")).use { page ->
                    val width = request.data.getInt("width"); val height = request.data.getInt("height")
                    require(width in 1..2048 && height in 1..2048)
                    val fullWidth = request.data.getFloat("fullWidth"); val fullHeight = request.data.getFloat("fullHeight")
                    require(fullWidth.isFinite() && fullHeight.isFinite() && fullWidth > 0 && fullHeight > 0)
                    val image = createBitmap(width, height)
                    bitmap = image
                    image.eraseColor(android.graphics.Color.WHITE)
                    val matrix = Matrix().apply {
                        setScale(fullWidth / page.width, fullHeight / page.height)
                        postTranslate(-request.data.getInt("x").toFloat(), -request.data.getInt("y").toFloat())
                    }
                    page.render(image, android.graphics.Rect(0, 0, width, height), matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    // Immutable bitmap parcels use shared memory instead of a large Binder byte payload.
                    val immutable = image.copy(Bitmap.Config.ARGB_8888, false)
                    bitmap = immutable; image.recycle()
                    result.putParcelable("bitmap", immutable)
                    rendered++
                }
                3 -> pdf.openPage(request.data.getInt("page")).use { page ->
                    if (Build.VERSION.SDK_INT >= 35) {
                        val blocks = page.textContents.flatMap { item ->
                            if (item.bounds.isNotEmpty()) listOf(PdfTextBlock(item.text,
                                item.bounds.minOf { it.left } / page.width, item.bounds.minOf { it.top } / page.height,
                                item.bounds.maxOf { it.right } / page.width, item.bounds.maxOf { it.bottom } / page.height))
                            else item.text.lines().map(String::trim).filter { it.isNotEmpty() }.distinct().take(48).flatMap { line ->
                                page.searchText(line).mapNotNull { found ->
                                    found.bounds.takeIf { it.isNotEmpty() }?.let { bounds -> PdfTextBlock(line,
                                        bounds.minOf { it.left } / page.width, bounds.minOf { it.top } / page.height,
                                        bounds.maxOf { it.right } / page.width, bounds.maxOf { it.bottom } / page.height) }
                                }
                            }
                        }
                        val links = page.linkContents.flatMap { link -> link.bounds.map { box ->
                            PageLink(box.left / page.width, box.top / page.height, box.right / page.width,
                                box.bottom / page.height, link.uri.toString())
                        } }.filter { safeLinkAddress(it.url) }
                        val internal = page.gotoLinks.flatMap { link -> link.bounds.map { box ->
                            PageLink(box.left / page.width, box.top / page.height, box.right / page.width,
                                box.bottom / page.height, pdfPageLink(PdfMetadata.anchor(id, link.destination.pageNumber)))
                        } }
                        result.putString("text", encodePdfPage(links + internal, blocks))
                    }
                }
            }
        } catch (error: Exception) {
            result.putString("error", error.message ?: "Could not open PDF")
        }
        try { request.replyTo.send(Message.obtain().apply { arg1 = request.arg1; data = result }) }
        finally {
            bitmap?.recycle()
            @Suppress("DEPRECATION")
            request.data.getParcelable<ParcelFileDescriptor>("source")?.close()
        }
    }
    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
        android.os.Process.killProcess(android.os.Process.myPid())
    }
}
