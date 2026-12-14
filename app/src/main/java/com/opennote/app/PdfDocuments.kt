package com.opennote.app

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

/** Original bytes are immutable. The existing page store holds annotations and undo independently. */
internal object PdfDocuments {
    private const val CHUNK = 1024 * 1024
    private var directory: File? = null
    private val manifests = ConcurrentHashMap<String, String>()
    private val chunks = ConcurrentHashMap<String, Pair<File, Long>>()
    private val hashing = Executors.newSingleThreadExecutor()
    private val activeCopy = java.util.concurrent.atomic.AtomicReference<Pair<Thread, java.io.InputStream>?>(null)
    fun cancelCopy() {
        val active = activeCopy.get() ?: return
        if (active.first.isInterrupted) Thread({ runCatching { active.second.close() } }, "Cancel PDF source").start()
    }
    fun initialize(context: Context) { directory = File(context.filesDir, "documents") }
    fun file(id: String): File = File(requireNotNull(directory), "${UUID.fromString(id)}.pdf")
    private fun metadata(id: String) = File(file(id).parentFile, "$id.json")

    fun copy(context: Context, uri: Uri, name: String): String {
        initialize(context)
        val id = UUID.randomUUID().toString()
        val target = file(id)
        check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs())
        try {
            requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                val active = Thread.currentThread() to input
                activeCopy.set(active)
                try {
                target.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var size = 0L
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException("PDF import cancelled")
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        require(size <= 1024L * 1024 * 1024) { "PDF exceeds 1 GB" }
                        out.write(buffer, 0, count)
                    }
                    out.fd.sync()
                }
                } finally { activeCopy.compareAndSet(active, null) }
            }
            require(target.length() > 0) { "The PDF is empty" }
            PdfImportFiles.writeJson(metadata(id), JSONObject().put("id", id).put("fileName", name)
                .put("importedAt", System.currentTimeMillis()))
            return id
        } catch (error: Throwable) { target.delete(); throw error }
    }

    fun discard(id: String) { file(id).delete(); metadata(id).delete(); manifests.remove(id) }
    fun hashLater(id: String) { hashing.execute { runCatching { manifest(id) } } }

    @Synchronized fun manifest(id: String): String {
        manifests[id]?.let { return it }
        val source = file(id)
        val json = JSONObject(metadata(id).readText())
        val hashes = JSONArray()
        val digest = MessageDigest.getInstance("SHA-256")
        source.inputStream().use { input ->
            val buffer = ByteArray(CHUNK)
            var position = 0L
            while (true) {
                var size = 0
                while (size < buffer.size) {
                    val count = input.read(buffer, size, buffer.size - size)
                    if (count < 0) break
                    size += count
                }
                if (size == 0) break
                digest.update(buffer, 0, size)
                val encoded = Base64.getEncoder().encode(buffer.copyOf(size))
                val hash = localHash(encoded)
                hashes.put(hash)
                chunks[hash] = source to position
                position += size
            }
        }
        json.put("sha256", digest.digest().localHex()).put("chunks", hashes).put("bytes", source.length())
        PdfImportFiles.writeJson(metadata(id), json)
        return json.toString().also { manifests[id] = it }
    }

    fun portable(value: String): String = PdfSource.parse(value)?.let { source ->
        source.copy(manifest = manifest(source.id)).encode()
    } ?: value

    fun chunk(hash: String): String? = chunks[hash]?.let { (file, offset) ->
        RandomAccessFile(file, "r").use { input ->
            input.seek(offset)
            val bytes = ByteArray(minOf(CHUNK.toLong(), input.length() - offset).toInt())
            input.readFully(bytes)
            Base64.getEncoder().encodeToString(bytes)
        }
    }

    fun chunkHashes(source: PdfSource): List<String> {
        val json = JSONObject(requireNotNull(source.manifest))
        require(json.getString("id") == source.id && json.getLong("bytes") in 1..1024L * 1024 * 1024)
        json.getString("sha256").requireLocalHash()
        val values = json.getJSONArray("chunks")
        require(values.length() in 1..1024)
        return List(values.length()) { values.getString(it).requireLocalHash() }
    }

    /** Encoded transport sizes, including the final partial chunk; descriptors contain no PDF bytes. */
    fun chunkSizes(source: PdfSource): Map<String, Long> {
        val hashes = chunkHashes(source)
        val bytes = JSONObject(requireNotNull(source.manifest)).getLong("bytes")
        require(hashes.size.toLong() == (bytes + CHUNK - 1) / CHUNK) { "Invalid PDF chunk count" }
        return buildMap {
            hashes.forEachIndexed { index, hash ->
                val raw = minOf(CHUNK.toLong(), bytes - index.toLong() * CHUNK)
                val encoded = 4 * ((raw + 2) / 3)
                require(this[hash]?.let { it == encoded } != false) { "Inconsistent PDF chunk size" }
                put(hash, encoded)
            }
        }
    }

    fun install(source: PdfSource, read: (String) -> String?) {
        if (file(source.id).isFile) {
            require(JSONObject(manifest(source.id)).getString("sha256") == JSONObject(requireNotNull(source.manifest)).getString("sha256")) { "A different PDF already uses this document ID" }
            return
        }
        val hashes = chunkHashes(source)
        val target = file(source.id)
        target.parentFile!!.mkdirs()
        val temporary = File.createTempFile("restore-", ".tmp", target.parentFile)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            temporary.outputStream().use { out ->
                for (hash in hashes) {
                    val encoded = requireNotNull(read(hash)) { "PDF data is unavailable" }.toByteArray(Charsets.US_ASCII)
                    require(localHash(encoded) == hash)
                    val bytes = Base64.getDecoder().decode(encoded)
                    digest.update(bytes); out.write(bytes)
                }
                out.fd.sync()
            }
            val json = JSONObject(requireNotNull(source.manifest))
            require(temporary.length() == json.getLong("bytes") && digest.digest().localHex() == json.getString("sha256"))
            java.nio.file.Files.move(temporary.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            PdfImportFiles.writeJson(metadata(source.id), json)
            manifests.remove(source.id)
        } finally { temporary.delete() }
    }

    fun sources(library: NotebookLibrary): List<PdfSource> = library.books.asSequence().flatMap { book ->
        book.notebook.pages.asSequence().flatMap { page -> page.strokes.asSequence() +
            (page.undo.asSequence() + page.redo.asSequence()).flatMap { edit ->
                (edit.added.asSequence() + edit.removed.asSequence()).map { it.ink }
            }
        }.mapNotNull { PdfSource.parse(it.image) }
    }.distinctBy { it.id }.toList()

    /**
     * The library with every PDF reference made portable. Pages are converted one at a time as they are read, so a
     * backup never decodes all unopened notebooks at once.
     */
    fun portableLibrary(library: NotebookLibrary): NotebookLibrary = library.copy(books = library.books.map { book ->
        book.copy(notebook = book.notebook.copy(pages = PortablePages(book.notebook.pages)))
    })

    private class PortablePages(private val pages: List<NoteDocument>) : AbstractList<NoteDocument>() {
        override val size: Int get() = pages.size
        override fun get(index: Int): NoteDocument {
            fun ink(value: Ink) = value.copy(image = portable(value.image))
            fun history(values: List<InkEdit>) = values.map { edit -> edit.copy(
                added = edit.added.map { it.copy(ink = ink(it.ink)) }, removed = edit.removed.map { it.copy(ink = ink(it.ink)) }) }
            val page = pages[index]
            return page.copy(strokes = page.strokes.map(::ink), undo = history(page.undo), redo = history(page.redo))
        }
    }

    fun installRaw(source: PdfSource, temporary: File): File? {
        val json = JSONObject(requireNotNull(source.manifest))
        fun verify(file: File) {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
            }
            require(file.length() == json.getLong("bytes") && digest.digest().localHex() == json.getString("sha256")) { "The PDF checksum does not match" }
        }
        val target = file(source.id)
        if (target.isFile) { verify(target); return null }
        verify(temporary)
        target.parentFile!!.mkdirs()
        java.nio.file.Files.move(temporary.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        PdfImportFiles.writeJson(metadata(source.id), json)
        return target
    }
}
