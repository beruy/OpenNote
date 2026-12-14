package com.opennote.app

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Looper
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Lazy native text uses the existing text selection, search, link and bookmark representation. */
@SuppressLint("StaticFieldLeak") // Holds the application context only, which lives as long as the process.
internal object PdfMetadata {
    private var context: Context? = null
    private val pages = ConcurrentHashMap<String, String>()
    private val navigation = ConcurrentHashMap<String, PdfNavigation>()
    fun initialize(value: Context) { context = value.applicationContext }
    fun anchor(id: String, page: Int): String = UUID.nameUUIDFromBytes("$id/$page".toByteArray()).toString()

    fun read(source: PdfSource): String {
        val key = "${source.id}/${source.page}"
        pages[key]?.let { return it }
        if (Looper.myLooper() == Looper.getMainLooper()) return ""
        val cache = File(requireNotNull(context).cacheDir, "pdf-text/$key.txt")
        if (cache.isFile) return cache.readText().also { pages[key] = it }
        val original = PdfDocuments.file(source.id)
        val selected = org.json.JSONObject(File(original.parentFile, "${source.id}.json").readText()).getInt("pageCount")
        val nav = navigation.getOrPut(source.id) {
            readPdfNavigation(requireNotNull(context), Uri.fromFile(original), original, (0 until selected).toSet(),
                true, android.os.Build.VERSION.SDK_INT < 35, bookmarkSource = source.id,
                pageAddress = { pdfPageLink(anchor(source.id, it)) })
        }
        val native = PdfTiles.engine().metadata(source)
        val ink = Ink(emptyList(), 0, 1f, InkTool.IMAGE, text = native, isBackground = true)
        val text = encodePdfPage(ink.pageLinks() + nav.links[source.page].orEmpty(), ink.pdfTextBlocks(),
            nav.bookmarks[source.page].orEmpty())
        cache.parentFile!!.mkdirs()
        cache.writeText(text)
        pages[key] = text
        return text
    }
}
