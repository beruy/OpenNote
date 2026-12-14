package com.opennote.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.*

/** Bounded previews and 512 px tiles. Cached bitmaps may still be held by a RenderThread display list. */
@SuppressLint("StaticFieldLeak") // Holds the application context only, which lives as long as the process.
internal object PdfTiles {
    private val worker = Executors.newSingleThreadExecutor()
    private val pending = ConcurrentHashMap<String, Long>()
    private val visible = ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8)
        .coerceIn(16L * 1024 * 1024, 96L * 1024 * 1024).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
        // Releasing references lets Android retire textures after submitted frames finish using them.
    }
    private val main = Handler(Looper.getMainLooper())
    private var context: Context? = null
    private var backend: PdfRenderEngine? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    fun initialize(value: Context) {
        val application = value.applicationContext
        context = application
        if (backend == null) backend = AndroidPdfRenderEngine(application)
    }
    fun engine(): PdfRenderEngine = requireNotNull(backend)
    private fun key(source: PdfSource) = "${source.id}/${source.page}"
    fun retain(source: PdfSource) { visible.computeIfAbsent(key(source)) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet() }
    fun release(source: PdfSource) {
        val prefix = key(source)
        visible.computeIfPresent(prefix) { _, count -> if (count.decrementAndGet() <= 0) null else count }
        if (!visible.containsKey(prefix)) pending.keys.removeAll { it.startsWith("$prefix/") && !it.endsWith("/preview") }
    }
    private fun cached(key: String): Bitmap? = synchronized(cache) { cache.get(key) }
    private fun request(key: String, source: PdfSource, width: Int, height: Int, x: Int, y: Int,
        fullWidth: Float, fullHeight: Float) {
        if (!key.endsWith("/preview") && !visible.containsKey(this.key(source))) return
        val now = android.os.SystemClock.uptimeMillis()
        if (pending.put(key, now) != null) return
        worker.execute {
            try {
                if (android.os.SystemClock.uptimeMillis() - (pending[key] ?: 0) > 600) return@execute
                val thumbnail = File(requireNotNull(context).cacheDir, "thumbs/${source.id}/${source.page}.webp")
                val saved = if (key.endsWith("/preview") && thumbnail.isFile) android.graphics.BitmapFactory.decodeFile(thumbnail.path) else null
                val bitmap = saved ?: engine().render(source, width, height, x, y, fullWidth, fullHeight)
                if (!pending.containsKey(key)) { bitmap.recycle(); return@execute }
                bitmap.prepareToDraw()
                synchronized(cache) { cache.put(key, bitmap) }
                main.post { decodedImageVersion.intValue++ }
                if (key.endsWith("/preview")) {
                    val file = File(requireNotNull(context).cacheDir, "thumbs/${source.id}/${source.page}.webp")
                    file.parentFile!!.mkdirs()
                    @Suppress("DEPRECATION")
                    val format = if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.PNG
                    file.outputStream().use { bitmap.compress(format, 100, it) }
                    worker.execute { runCatching { PdfMetadata.read(source) }; main.post { decodedImageVersion.intValue++ } }
                }
            } catch (_: Exception) {
                // A native worker failure leaves annotations available. The next draw retries the page.
            } finally {
                pending.remove(key)
                main.post { decodedImageVersion.intValue++ }
            }
        }
    }

    fun preview(source: PdfSource, ratio: Float = 1.414f): Bitmap? {
        val key = key(source) + "/preview"
        cached(key)?.let { return it }
        val w = (512f / maxOf(1f, ratio)).roundToInt().coerceAtLeast(1)
        val h = (w * ratio).roundToInt().coerceIn(1, 1024)
        request(key, source, w, h, 0, 0, w.toFloat(), h.toFloat())
        return null
    }

    /** The canvas already contains the background's affine frame, shared by rotation and resizing. */
    fun draw(canvas: Canvas, source: PdfSource, width: Float, height: Float) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            val clip = canvas.clipBounds
            for (y in maxOf(0, clip.top) until minOf(ceil(height).toInt(), clip.bottom) step 512)
                for (x in maxOf(0, clip.left) until minOf(ceil(width).toInt(), clip.right) step 512) {
                    val w = minOf(512, ceil(width).toInt() - x); val h = minOf(512, ceil(height).toInt() - y)
                    val bitmap = engine().render(source, w, h, x, y, width, height)
                    try { canvas.drawBitmap(bitmap, x.toFloat(), y.toFloat(), paint) }
                    finally { bitmap.recycle() }
                }
            return
        }
        preview(source, height / width)?.let { canvas.drawBitmap(it, null, RectF(0f, 0f, width, height), paint) }
        val bucket = 2f.pow(ceil(log2((width / 512f).coerceAtLeast(.25f)) * 2) / 2)
        val fullWidth = 512f * bucket
        val fullHeight = fullWidth * height / width
        val clip = canvas.clipBounds
        val factor = fullWidth / width
        val left = floor(maxOf(0f, clip.left.toFloat()) * factor / 512).toInt()
        val top = floor(maxOf(0f, clip.top.toFloat()) * factor / 512).toInt()
        val right = ceil(minOf(width, clip.right.toFloat()) * factor / 512).toInt()
        val bottom = ceil(minOf(height, clip.bottom.toFloat()) * factor / 512).toInt()
        // The screen bounds the visible work even at extreme zoom or on unusually large sheets.
        if ((right - left) * (bottom - top) > 48) return
        for (row in top until bottom) for (column in left until right) {
            val x = column * 512; val y = row * 512
            val w = minOf(512, ceil(fullWidth).toInt() - x)
            val h = minOf(512, ceil(fullHeight).toInt() - y)
            if (w <= 0 || h <= 0) continue
            val key = key(source) + "/$bucket/$column/$row"
            val bitmap = cached(key)
            if (bitmap == null) request(key, source, w, h, x, y, fullWidth, fullHeight)
            else canvas.drawBitmap(bitmap, null, RectF(x / factor, y / factor, (x + w) / factor, (y + h) / factor), paint)
        }
    }
}
