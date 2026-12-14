package com.opennote.app

import androidx.core.graphics.scale
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import android.webkit.MimeTypeMap
import java.io.File
import java.util.UUID
import kotlin.math.min

/** Device-local video files and cached poster frames. Documents contain no video payload. */
object VideoMedia {
    private var directory: File? = null
    private val posters = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    fun initialize(context: Context) { directory = File(context.filesDir, "videos") }
    fun file(name: String): File? = directory?.let { localVideoFile(it, name) }?.takeIf { it.isFile }

    @Synchronized
    fun poster(name: String): Bitmap? {
        val source = file(name) ?: return null
        val key = source.absolutePath + ":" + source.lastModified()
        posters.get(key)?.let { return it }
        return runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(source.absolutePath)
                retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { frame ->
                    val scale = min(1f, 1024f / maxOf(frame.width, frame.height))
                    val result = if (scale < 1f) frame.scale((frame.width * scale).toInt().coerceAtLeast(1), (frame.height * scale).toInt().coerceAtLeast(1), true)
                        .also { frame.recycle() } else frame
                    posters.put(key, result)
                    result
                }
            } finally { retriever.release() }
        }.getOrNull()
    }

    fun import(context: Context, uri: Uri, pageSize: PageSize): Ink {
        initialize(context)
        val folder = requireNotNull(directory).apply { check(isDirectory || mkdirs()) }
        val mime = context.contentResolver.getType(uri).orEmpty()
        require(mime.startsWith("video/")) { "Choose a video file" }
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            ?.takeIf { it.matches(Regex("[A-Za-z0-9]{1,10}")) } ?: "mp4"
        val target = File(folder, "${UUID.randomUUID()}.$extension")
        try {
            requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                target.outputStream().use { copyBackupBytes(input, it, NotebookBackups.MAX_VIDEO_BYTES) }
            }
            require(target.length() > 0) { "The video is empty" }
            val retriever = MediaMetadataRetriever()
            val ratio = try {
                retriever.setDataSource(target.absolutePath)
                val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toFloatOrNull() ?: 16f
                val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toFloatOrNull() ?: 9f
                val rotated = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() in listOf(90, 270)
                if (rotated) w / h.coerceAtLeast(1f) else h / w.coerceAtLeast(1f)
            } finally { retriever.release() }
            var width = 0.6f
            var height = width * pageSize.width / pageSize.height * ratio
            if (height > 0.6f) { width *= 0.6f / height; height = 0.6f }
            poster(target.name)
            return Ink(objectPoints(0.5f - width / 2, 0.5f - height / 2, 0.5f + width / 2, 0.5f + height / 2),
                Color.WHITE, 1f, InkTool.VIDEO, text = target.name)
        } catch (error: Exception) { target.delete(); throw error }
    }

    fun draw(canvas: Canvas, ink: Ink, width: Float, height: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.color = Color.rgb(35, 40, 49)
        canvas.drawRect(0f, 0f, width, height, paint)
        if (file(ink.text) == null) {
            paint.color = Color.WHITE
            paint.textSize = min(height * 0.12f, width / 15f).coerceAtLeast(1f)
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("Video not on this device", width / 2, height / 2, paint)
            return
        }
        poster(ink.text)?.let { canvas.drawBitmap(it, null, RectF(0f, 0f, width, height), paint) }
        val radius = min(width, height) * 0.14f
        paint.color = 0xB0000000.toInt()
        canvas.drawCircle(width / 2, height / 2, radius, paint)
        paint.color = Color.WHITE
        canvas.drawPath(Path().apply {
            moveTo(width / 2 - radius * 0.3f, height / 2 - radius * 0.5f)
            lineTo(width / 2 + radius * 0.55f, height / 2)
            lineTo(width / 2 - radius * 0.3f, height / 2 + radius * 0.5f)
            close()
        }, paint)
    }
}
