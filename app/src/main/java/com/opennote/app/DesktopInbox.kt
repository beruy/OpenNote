package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream

internal const val DESKTOP_OUTBOX_PREFIX = "OpenNote-windows-"
internal const val DESKTOP_OUTBOX_MIME = "application/x-opennote-windows"
internal const val DESKTOP_PREVIEW_MIME = "application/zip"
internal const val DESKTOP_PREVIEW_LIMIT = 32 * 1024 * 1024

internal data class DesktopPreviewRequest(val id: String, val revision: Long) {
    val filename: String get() {
        val key = java.security.MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "OpenNote-preview-$key-$revision.zip"
    }
}

internal data class DesktopOutbox(val edits: List<DesktopEdit> = emptyList(),
    val previews: List<DesktopPreviewRequest> = emptyList())

internal fun readDesktopEdits(stream: InputStream): List<DesktopEdit> = readDesktopOutbox(stream).edits

internal fun readDesktopOutbox(stream: InputStream): DesktopOutbox {
    val data = DataInputStream(stream)
    require(data.readInt() == 0x4F4E5758) { "Unsupported Windows sync file" }
    val version = data.readInt()
    require(version in 1..2) { "Unsupported Windows sync file" }
    var budget = 32 * 1024 * 1024
    val count = data.readInt()
    require(count in 0..NotebookLibrary.MAX_BOOKS)
    val edits = List(count) {
        val base = data.readLong()
        val size = data.readInt()
        require(base >= -1 && size in 1..budget)
        budget -= size
        val bytes = ByteArray(size).also(data::readFully)
        val books = NotebookLibraryCodec.read(ByteArrayInputStream(bytes)).books
        require(books.size == 1)
        val book = books.single()
        require(book.modified > base)
        DesktopEdit(base, book)
    }
    val previews = if (version == 1) emptyList() else {
        val requested = data.readInt()
        require(requested in 0..NotebookLibrary.MAX_BOOKS)
        List(requested) {
            val id = data.readUTF()
            val revision = data.readLong()
            require(id.isNotBlank() && id.length <= 80 && revision >= 0)
            DesktopPreviewRequest(id, revision)
        }
    }
    require(data.read() == -1)
    return DesktopOutbox(edits, previews)
}

/** Accessed on the cloud worker only. A new authorization session owns a fresh cache. */
internal class DesktopInbox {
    private val copies = mutableMapOf<CloudFile, DesktopOutbox>()
    /** Monotonic time of the last outbox listing, and what it found. */
    var checkedAt: Long? = null
    var last = DesktopOutbox()
    val published = mutableSetOf<DesktopPreviewRequest>()

    fun load(files: List<CloudFile>, read: (CloudFile) -> DesktopOutbox): DesktopOutbox {
        copies.keys.retainAll(files.toSet())
        val outboxes = files.map { file -> copies.getOrPut(file) { read(file) } }
        val previews = outboxes.flatMap(DesktopOutbox::previews).distinct()
        published.retainAll(previews.toSet())
        return DesktopOutbox(outboxes.flatMap(DesktopOutbox::edits), previews)
    }
}

internal fun renderDesktopPreview(book: Notebook, connected: () -> Boolean): ByteArray {
    val output = object : ByteArrayOutputStream() {
        private fun checkSpace(length: Int) {
            if (length > DESKTOP_PREVIEW_LIMIT - count) throw java.io.IOException("Windows preview is too large")
        }
        override fun write(value: Int) { checkSpace(1); super.write(value) }
        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            checkSpace(length)
            super.write(bytes, offset, length)
        }
    }
    NoteFiles.exportImagesZip(book.pages.withIndex().map { it.index to it.value }, output,
        quality = false, scale = .7f) {
        if (!connected()) throw java.util.concurrent.CancellationException()
    }
    return output.toByteArray()
}
