package com.opennote.app

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Optional portable backups. Local saves and sync continue to use the ordinary library codec. */
object NotebookBackups {
    const val MAX_VIDEO_BYTES = 128L * 1024 * 1024

    /** Plain editable exports keep the legacy bytes while sharing the portable backup capacity. */
    internal fun writePlain(library: NotebookLibrary, output: OutputStream) =
        NotebookLibraryCodec.write(library, LimitedOutput(output, CloudBaselineCodec.MAX_BASELINE_BYTES.toLong()),
            null, CloudBaselineCodec.MAX_BASELINE_BYTES)
    /**
     * [media] limits videos. Original PDFs have their own [documents] budget: they are copied straight from their
     * files, so a library of large PDF books can still be backed up.
     */
    internal data class Limits(val video: Long = MAX_VIDEO_BYTES, val media: Long = 256L * 1024 * 1024,
        val library: Long = CloudBaselineCodec.MAX_BASELINE_BYTES.toLong(), val files: Int = 10_000, val documents: Long = 8L * 1024 * 1024 * 1024)

    fun write(library: NotebookLibrary, videos: File, output: OutputStream) = write(library, videos, output, Limits())
    fun writeWithPdf(library: NotebookLibrary, videos: File, output: OutputStream) = write(library, videos, output, Limits(), includeVideos = false)

    internal fun write(library: NotebookLibrary, videos: File, output: OutputStream, limits: Limits, includeVideos: Boolean = true) {
        val documents = PdfDocuments.sources(library)
        val portable = if (documents.isEmpty()) library else PdfDocuments.portableLibrary(library)
        val names = if (includeVideos) library.videoNames().sorted() else emptyList()
        require(names.size <= limits.files) { "Too many videos in the backup" }
        var total = 0L
        val sources = names.map { name ->
            val source = localVideoFile(videos, name)?.takeIf { it.isFile }
            requireNotNull(source) { "Video unavailable: $name. Export without videos to keep a reference." }
            require(source.length() in 1..limits.video) { "Each video must be between 1 byte and ${limits.video / 1024 / 1024} MB" }
            total += source.length()
            require(total <= limits.media) { "Videos exceed the backup's ${limits.media / 1024 / 1024} MB limit" }
            source
        }
        // Close the compressor without closing the caller's stream, just like the other codecs.
        ZipOutputStream(object : FilterOutputStream(output) {
            override fun write(bytes: ByteArray, off: Int, len: Int) = out.write(bytes, off, len)
            override fun close() = flush()
        }).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED)
            zip.putNextEntry(ZipEntry("library.onlb"))
            NotebookLibraryCodec.write(portable, LimitedOutput(zip, limits.library), null, limits.library.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            zip.closeEntry()
            if (!includeVideos) {
                zip.putNextEntry(ZipEntry("assets.json"))
                zip.write("{\"includeVideos\":false}".toByteArray())
                zip.closeEntry()
            }
            var remaining = limits.media
            sources.forEach { source ->
                zip.putNextEntry(ZipEntry("videos/${source.name}"))
                val size = source.inputStream().use { copyBackupBytes(it, zip, minOf(limits.video, remaining)) }
                require(size > 0) { "The video is empty: ${source.name}" }
                remaining -= size
                zip.closeEntry()
            }
            var documentBudget = limits.documents
            documents.forEach { document ->
                zip.putNextEntry(ZipEntry("documents/${document.id}.pdf"))
                PdfDocuments.file(document.id).inputStream().use { documentBudget -= copyBackupBytes(it, zip, documentBudget) }
                zip.closeEntry()
            }
        }
    }

    /** Validate the entire package before installing any files. Ordinary .onlb backups still open. */
    fun prepare(input: InputStream, videos: File): Prepared = prepare(input, videos, Limits())

    internal fun prepare(input: InputStream, videos: File, limits: Limits): Prepared {
        val source = input.buffered()
        source.mark(4)
        val header = ByteArray(4)
        var count = 0
        while (count < header.size) {
            val read = source.read(header, count, header.size - count)
            if (read < 0) break
            count += read
        }
        source.reset()
        if (!header.contentEquals(byteArrayOf(0x50, 0x4b, 0x03, 0x04))) {
            return Prepared(NotebookLibraryCodec.readStored(LimitedInput(source, limits.library), limits.library.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()), null, videos)
        }
        var staging: File? = null
        try {
            // The enclosing caller owns the input; this wrapper only releases the inflater.
            ZipInputStream(object : FilterInputStream(source) { override fun close() {} }).use { zip ->
                val first = zip.nextEntry
                require(first != null && !first.isDirectory && first.name == "library.onlb") { "Invalid OpenNote backup" }
                val library = NotebookLibraryCodec.readStored(LimitedInput(zip, limits.library), limits.library.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                zip.closeEntry()
                val names = library.videoNames()
                val documents = PdfDocuments.sources(library).associateBy { it.id }
                require(names.size <= limits.files) { "Too many videos in the backup" }
                require(names.all { localVideoFile(videos, it) != null }) { "Invalid video filename in backup" }
                val mapping = names.associateWith { "${UUID.randomUUID()}.${it.substringAfterLast('.')}" }
                if (names.isNotEmpty() || documents.isNotEmpty()) {
                    check(videos.isDirectory || videos.mkdirs()) { "Cannot create video folder" }
                    staging = Files.createTempDirectory(videos.toPath(), ".restore-").toFile()
                }
                val seen = mutableSetOf<String>()
                val seenDocuments = mutableSetOf<String>()
                var includeVideos = true
                var policySeen = false
                var remaining = limits.media
                var documentBudget = limits.documents
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.name == "assets.json") {
                        require(!policySeen)
                        policySeen = true
                        includeVideos = org.json.JSONObject(String(zip.localReadBounded(1024))).getBoolean("includeVideos")
                        zip.closeEntry()
                        continue
                    }
                    if (entry.name.startsWith("documents/")) {
                        val id = entry.name.removePrefix("documents/").removeSuffix(".pdf")
                        require(entry.name == "documents/$id.pdf" && id in documents && seenDocuments.add(id))
                        File(requireNotNull(staging), "$id.pdf").outputStream().use { documentBudget -= copyBackupBytes(zip, it, documentBudget) }
                        zip.closeEntry()
                        continue
                    }
                    val name = entry.name.removePrefix("videos/")
                    require(!entry.isDirectory && entry.name == "videos/$name" && name in names && seen.add(name)) {
                        "Unexpected or duplicate file in backup"
                    }
                    val target = File(requireNotNull(staging), mapping.getValue(name))
                    val size = FileOutputStream(target).use {
                        val copied = copyBackupBytes(zip, it, minOf(limits.video, remaining))
                        it.fd.sync()
                        copied
                    }
                    require(size > 0) { "Empty video in backup" }
                    remaining -= size
                    zip.closeEntry()
                }
                require(if (includeVideos) seen == names else seen.isEmpty()) { "The backup is missing video files" }
                require(seenDocuments == documents.keys) { "The backup is missing PDF files" }
                val restored = if (!includeVideos) library else library.copy(books = library.books.map { it.copy(notebook = it.notebook.remapVideoReferences(mapping)) })
                return Prepared(restored, staging, videos, if (includeVideos) mapping.values.toList() else emptyList(), documents.values.toList())
            }
        } catch (error: Throwable) {
            staging?.deleteRecursively()
            throw error
        }
    }

    /** New names prevent collisions with existing videos. Failure rolls back only this import. */
    class Prepared internal constructor(val library: NotebookLibrary, private val staging: File?, private val videos: File,
        private val stagedNames: List<String> = emptyList(), private val documents: List<PdfSource> = emptyList()) : Closeable {
        private val installed = mutableListOf<File>()
        private var accepted = false
        private var didInstall = false

        fun install() {
            check(!didInstall) { "Backup already installed" }
            try {
                stagedNames.forEach { name ->
                    val source = File(requireNotNull(staging), name)
                    val target = File(videos, name)
                    check(source.isFile && !target.exists() && source.renameTo(target)) { "Cannot restore video" }
                    installed += target
                }
                documents.forEach { source ->
                    PdfDocuments.installRaw(source, File(requireNotNull(staging), "${source.id}.pdf"))?.let { installed += it }
                }
                didInstall = true
            } catch (error: Throwable) {
                close()
                throw error
            }
        }

        fun accept() { check(didInstall); accepted = true }

        override fun close() {
            if (!accepted) installed.forEach { it.delete() }
            staging?.deleteRecursively()
        }
    }

    private class LimitedInput(input: InputStream, private val limit: Long) : FilterInputStream(input) {
        private var count = 0L
        override fun read(): Int = super.read().also {
            if (it >= 0) require(++count <= limit) { "Backup library exceeds the size limit" }
        }
        override fun read(bytes: ByteArray, off: Int, len: Int): Int =
            `in`.read(bytes, off, minOf(len.toLong(), (limit - count + 1).coerceAtLeast(1)).toInt()).also {
                if (it > 0) { count += it; require(count <= limit) { "Backup library exceeds the size limit" } }
            }
    }

    private class LimitedOutput(output: OutputStream, private val limit: Long) : FilterOutputStream(output) {
        private var count = 0L
        override fun write(value: Int) { require(++count <= limit) { "Backup library exceeds the size limit" }; out.write(value) }
        override fun write(bytes: ByteArray, off: Int, len: Int) {
            count += len
            require(count <= limit) { "Backup library exceeds the size limit" }
            out.write(bytes, off, len)
        }
    }
}

/** Streaming keeps videos out of the heap and enforces limits even when file metadata is absent. */
internal fun copyBackupBytes(input: InputStream, output: OutputStream, limit: Long): Long {
    val buffer = ByteArray(8192)
    var copied = 0L
    while (true) {
        val size = input.read(buffer, 0, minOf(buffer.size.toLong(), (limit - copied + 1).coerceAtLeast(1)).toInt())
        if (size < 0) return copied
        copied += size
        require(copied <= limit) { "A file exceeds the backup size limit" }
        output.write(buffer, 0, size)
    }
}
