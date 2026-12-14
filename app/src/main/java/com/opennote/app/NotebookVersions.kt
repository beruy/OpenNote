package com.opennote.app

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.UUID

data class NotebookVersion(val fileName: String, val created: Long, val bytes: Long)

/** Recovery-queue storage. Each point owns a complete manifest and shares immutable page objects. */
class NotebookVersions(private val directory: File, private val maxBytes: Long = 256L * 1024 * 1024) {
    private val pagesDirectory = File(directory, "pages")
    private val encoded = WeakIdentityCache<NoteDocument, PageRef>()
    internal var lastPagesWritten = 0
        private set
    internal var lastPagesHashed = 0
        private set

    private data class PageRef(val hash: String, val size: Long, val source: String = "") {
        val name get() = "$hash.onote"
    }
    private data class Manifest(val pages: List<PageRef>, val current: Int) {
        val bytes get() = 16L + pages.sumOf { it.size + 4 }
    }
    private fun prefix(bookId: String) = digest().digest(bookId.toByteArray(Charsets.UTF_8)).hex()
    private fun created(file: File) = file.name.substringAfter('-').substringBefore('-').toLong()
    private fun files() = directory.listFiles()?.filter {
        it.isFile && NAME.matches(it.name) && it.name.substringAfter('-').substringBefore('-').toLongOrNull() != null
    }.orEmpty().sortedWith(compareByDescending<File> { created(it) }.thenByDescending { it.name })
    private fun version(file: File) = NotebookVersion(file.name, created(file),
        if (file.extension == "onrp") manifest(file).bytes else file.length())

    fun list(bookId: String): List<NotebookVersion> = synchronized(lock) {
        files().filter { it.name.startsWith(prefix(bookId) + "-") }.map(::version)
    }

    fun create(bookId: String, notebook: Notebook, now: Long = System.currentTimeMillis()): NotebookVersion = synchronized(lock) {
        require(maxBytes > 0 && now >= 0)
        require(notebook.pages.size in 1..NotebookCodec.MAX_PAGES)
        check(pagesDirectory.isDirectory || pagesDirectory.mkdirs()) { "Cannot create recovery folder" }
        lastPagesWritten = 0; lastPagesHashed = 0
        val existing = files()
        val bookPrefix = prefix(bookId) + "-"
        // Persisted immutable-file identities avoid even reading unchanged saved pages after restart.
        val previous = existing.firstOrNull { it.name.startsWith(bookPrefix) && it.extension == "onrp" }?.let(::manifest)
        val sources = previous?.pages?.filter { it.source.isNotEmpty() }?.associateBy { it.source }.orEmpty().toMutableMap()
        val added = mutableListOf<File>()
        val target = File(directory, "$bookPrefix$now-${UUID.randomUUID()}.onrp")
        val pending = File(directory, target.name + ".tmp")
        var committed = false
        try {
            val unique = mutableMapOf<String, Long>()
            var used = 0L
            val pages = notebook.pages.indices.map { index ->
                val source = notebook.onDisk?.file(index)
                val identity = source?.let { "${it.absolutePath}:${it.length()}:${it.lastModified()}" }.orEmpty()
                require(identity.length <= MAX_SOURCE_LENGTH)
                var page: NoteDocument? = null
                val write: (OutputStream) -> Unit = if (source != null) {
                    { output -> source.inputStream().buffered().use { it.copyTo(output) } }
                } else {
                    page = notebook.pages[index]
                    { output -> NoteCodec.write(requireNotNull(page), output) }
                }
                val cached = if (source != null) sources[identity] else encoded[requireNotNull(page)]
                val ref = (cached?.takeIf(::available) ?: identify(write)).copy(source = identity)
                if (unique.putIfAbsent(ref.hash, ref.size) == null) used += ref.size
                require(used <= maxBytes) { "Recovery point exceeds storage limit" }
                if (!available(ref)) {
                    writeObject(ref, write)
                    added += File(pagesDirectory, ref.name)
                    lastPagesWritten++
                }
                if (source != null) sources[identity] = ref else encoded[requireNotNull(page)] = ref
                ref
            }
            val point = Manifest(pages, notebook.current)
            FileOutputStream(pending).use { raw ->
                val output = DataOutputStream(raw.buffered())
                output.writeInt(MAGIC); output.writeInt(VERSION)
                output.writeInt(pages.size); output.writeInt(point.current)
                pages.forEach { output.writeUTF(it.hash); output.writeLong(it.size); output.writeUTF(it.source) }
                output.flush()
                require(pending.length() <= MAX_MANIFEST_BYTES && used + pending.length() <= maxBytes) {
                    "Recovery point exceeds storage limit"
                }
                raw.fd.sync()
            }
            check(pending.renameTo(target)) { "Cannot finish recovery point" }
            committed = true
            prune(target)
            version(target)
        } finally {
            pending.delete()
            // A failed write cannot prune completed points or leave its newly installed objects behind.
            if (!committed) added.forEach { it.delete() }
        }
    }

    fun read(bookId: String, fileName: String): Notebook = synchronized(lock) {
        require(NAME.matches(fileName) && fileName.startsWith(prefix(bookId) + "-")) { "Recovery point unavailable" }
        val file = File(directory, fileName)
        require(file.isFile) { "Recovery point unavailable" }
        if (file.extension == "onbk") return@synchronized file.inputStream().buffered().use(NotebookCodec::read)
        val point = manifest(file)
        // Preserve the existing loaded-notebook API. Readers never depend on later retention decisions.
        val decoded = mutableMapOf<String, NoteDocument>()
        val pages = point.pages.map { ref -> decoded.getOrPut(ref.hash) {
            require(available(ref)) { "Recovery page unavailable" }
            val hash = digest()
            val page = DigestInputStream(File(pagesDirectory, ref.name).inputStream().buffered(), hash).use(NoteCodec::read)
            require(hash.digest().hex() == ref.hash) { "Damaged recovery page" }
            page
        } }
        Notebook(pages, point.current)
    }

    private fun manifest(file: File): Manifest {
        require(file.length() in 16..MAX_MANIFEST_BYTES) { "Invalid recovery index" }
        return DataInputStream(file.inputStream().buffered()).use { input ->
            require(input.readInt() == MAGIC && input.readInt() == VERSION) { "Unsupported recovery index" }
            val count = input.readInt(); val current = input.readInt()
            require(count in 1..NotebookCodec.MAX_PAGES && current in 0 until count)
            val pages = List(count) {
                val hash = input.readUTF(); val size = input.readLong(); val source = input.readUTF()
                require(HASH.matches(hash) && size in 1..MAX_PAGE_BYTES && source.length <= MAX_SOURCE_LENGTH)
                PageRef(hash, size, source)
            }
            require(input.read() == -1) { "Unexpected recovery data" }
            Manifest(pages, current)
        }
    }

    private fun available(ref: PageRef): Boolean {
        val file = File(pagesDirectory, ref.name)
        if (!file.exists()) return false
        require(file.isFile && file.length() == ref.size) { "Damaged recovery page" }
        return true
    }

    private fun identify(write: (OutputStream) -> Unit): PageRef {
        val hash = digest()
        val counter = PageOutput(DigestOutputStream(object : OutputStream() {
            override fun write(b: Int) {}
            override fun write(b: ByteArray, off: Int, len: Int) {}
        }, hash))
        write(counter)
        lastPagesHashed++
        return PageRef(hash.digest().hex(), counter.size)
    }

    private fun writeObject(ref: PageRef, write: (OutputStream) -> Unit) {
        val pending = File(pagesDirectory, "${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(pending).use { raw ->
                val hash = digest()
                val output = PageOutput(DigestOutputStream(raw.buffered(), hash))
                write(output); output.flush()
                require(output.size == ref.size && hash.digest().hex() == ref.hash) { "Recovery page changed while saving" }
                raw.fd.sync()
            }
            check(pending.renameTo(File(pagesDirectory, ref.name))) { "Cannot finish recovery page" }
        } finally { pending.delete() }
    }

    private class PageOutput(private val output: OutputStream) : OutputStream() {
        var size = 0L
            private set
        private fun reserve(count: Int) {
            size += count
            require(size <= MAX_PAGE_BYTES) { "Recovery page exceeds storage limit" }
        }
        override fun write(b: Int) { reserve(1); output.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) { reserve(len); output.write(b, off, len) }
        override fun flush() = output.flush()
    }

    private fun prune(newest: File) {
        val keep = mutableSetOf<File>()
        val objects = mutableMapOf<String, Long>()
        val perBook = mutableMapOf<String, Int>()
        var used = 0L
        // Protect the point just committed, including when the wall clock moved backwards.
        val candidates = listOf(newest) + files().filter { it != newest }
        candidates.forEach { file ->
            val book = file.name.substringBefore('-')
            if ((perBook[book] ?: 0) >= 20) return@forEach
            val point = if (file.extension == "onrp") manifest(file) else null
            val additions = point?.pages?.distinctBy { it.hash }?.filter { it.hash !in objects }.orEmpty()
            val cost = file.length() + additions.sumOf { it.size }
            if (used + cost > maxBytes) return@forEach
            used += cost; keep += file; perBook[book] = (perBook[book] ?: 0) + 1
            additions.forEach { objects[it.hash] = it.size }
        }
        check(newest in keep) { "Recovery point exceeds storage limit" }
        candidates.filter { it !in keep }.forEach { check(it.delete()) { "Cannot remove expired recovery point" } }
        // Run only after all surviving manifests are known and expired manifests have been removed.
        pagesDirectory.listFiles()?.filter {
            (OBJECT_NAME.matches(it.name) && it.name.removeSuffix(".onote") !in objects) || TEMP_NAME.matches(it.name)
        }?.forEach { check(it.delete()) { "Cannot remove unused recovery page" } }
        directory.listFiles()?.filter { STALE_POINT_NAME.matches(it.name) }?.forEach {
            check(it.delete()) { "Cannot remove unfinished recovery point" }
        }
    }

    companion object {
        const val INTERVAL_MS = 15 * 60 * 1000L
        private const val MAGIC = 0x4F4E5250 // "ONRP"
        private const val VERSION = 1
        private const val MAX_PAGE_BYTES = 64L * 1024 * 1024
        private const val MAX_MANIFEST_BYTES = 16L * 1024 * 1024
        private const val MAX_SOURCE_LENGTH = 4096
        // Also serialize separate instances pointing at the same directory in this process.
        private val lock = Any()
        private val NAME = Regex("[0-9a-f]{64}-[0-9]+-[0-9a-f-]{36}\\.(onbk|onrp)")
        private val STALE_POINT_NAME = Regex(NAME.pattern + "\\.tmp")
        private val HASH = Regex("[0-9a-f]{64}")
        private val OBJECT_NAME = Regex("[0-9a-f]{64}\\.onote")
        private val TEMP_NAME = Regex("[0-9a-f-]{36}\\.tmp")
        private fun digest() = MessageDigest.getInstance("SHA-256")
        private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    }
}
