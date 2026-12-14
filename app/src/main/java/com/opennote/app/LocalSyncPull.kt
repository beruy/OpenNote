package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

internal const val LOCAL_MEDIA_MAX = 4 * 1024 * 1024
internal val LOCAL_PULL_CAPABILITY = "1".repeat(64)
internal val PDF_PULL_CAPABILITY = "2".repeat(64)
/** Peers that understand PDF page references to one shared media object per PDF ([PDF_PAGE_MARK]). */
internal val PDF_SHARED_CAPABILITY = "3".repeat(64)
/**
 * A PDF page's media reference: the shared PDF object (with its chunk manifest) plus the page number,
 * so a 1,000-page PDF sends its manifest once instead of once per page.
 */
private const val PDF_PAGE_MARK = "#page="
private fun sharedPdfMedia(source: PdfSource): String = source.copy(page = 0).encode()
private val hashPattern = Regex("[0-9a-f]{64}")

internal fun String.requireLocalHash(): String = also { require(hashPattern.matches(it)) }

/** Verified media survives a disconnect. Temporary files are never visible to readers. */
internal class LocalMediaDisk(private val directory: File) {
    fun read(hash: String): String? {
        val file = File(directory, hash.requireLocalHash())
        if (!file.isFile || file.length() !in 1L..LOCAL_MEDIA_MAX.toLong()) return null
        val bytes = try { file.inputStream().use { it.localReadBounded(LOCAL_MEDIA_MAX) } }
        catch (_: IOException) { return null }
        if (localHash(bytes) != hash) return null
        file.setLastModified(System.currentTimeMillis())
        return EmbeddedMediaPool.share(bytes.toString(Charsets.US_ASCII))
    }

    fun put(hash: String, bytes: ByteArray) {
        require(bytes.size in 1..LOCAL_MEDIA_MAX && localHash(bytes) == hash.requireLocalHash())
        if (!directory.mkdirs() && !directory.isDirectory) throw IOException("Could not create Wi-Fi media cache")
        val temporary = File.createTempFile("part-", ".tmp", directory)
        try {
            temporary.outputStream().use { it.write(bytes); it.fd.sync() }
            Files.move(temporary.toPath(), File(directory, hash).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
    }

    /** Run before starting peers, so active transfers never lose a cached file to eviction. */
    fun trim() {
        val files = directory.listFiles().orEmpty()
        val stale = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        files.filter { it.name.startsWith("part-") && it.lastModified() < stale }.forEach(File::delete)
        val blobs = files.filter { hashPattern.matches(it.name) }.sortedBy { it.lastModified() }
        var bytes = blobs.sumOf { it.length() }
        for (file in blobs) {
            if (bytes <= 512L * 1024 * 1024) break
            val size = file.length()
            if (file.delete()) bytes -= size
        }
    }
}

/** Cached descriptions never own decoded pages or embedded media; live offers pin only their page files. */
internal class LocalPageIndex {
    internal data class MediaInfo(val bytes: Long, val chunks: Map<String, Long> = emptyMap())
    internal data class Description(val hash: String, val media: Map<String, MediaInfo>,
        val expandedBytes: Long, val wireBytes: Long, val hasHistory: Boolean = false)
    internal data class Encoded(val description: Description, val wire: NoteDocument, val media: Map<String, String>)
    internal interface Source {
        fun read(): NoteDocument
        fun unpinned(): Source
    }
    private class MemorySource(note: NoteDocument, keep: Boolean = true) : Source {
        private val held = note.takeIf { keep }
        private val weak = WeakReference(note)
        override fun read() = held ?: weak.get() ?: throw IOException("The sync page is no longer available")
        override fun unpinned(): Source = MemorySource(read(), false)
    }
    private class DiskSource(private val file: File, private val position: Int,
        private val weak: WeakReference<DiskNotebookPages>, private val held: DiskNotebookPages?) : Source {
        constructor(pages: DiskNotebookPages, position: Int) : this(
            pages.file(position), position, WeakReference(pages), pages)
        fun reference(): PageFile? = (held ?: weak.get())?.reference(position)
        override fun read(): NoteDocument = (held ?: weak.get())?.get(position)
            ?: file.inputStream().buffered().use(NoteCodec::read)
        override fun unpinned(): Source = DiskSource(file, position, weak, null)
    }
    private class ArchiveSource(pages: FilePages, private val position: Int, keep: Boolean = true) : Source {
        private val held = pages.takeIf { keep }
        private val weak = WeakReference(pages)
        private fun pages() = held ?: weak.get() ?: throw IOException("The sync checkpoint is no longer available")
        override fun read() = pages()[position]
        override fun unpinned(): Source = ArchiveSource(pages(), position, false)
    }
    class Page internal constructor(internal val description: Description, private val source: Source,
        private val encode: (NoteDocument) -> Encoded) {
        val hash get() = description.hash
        val expandedBytes get() = description.expandedBytes
        val wireBytes get() = description.wireBytes
        val mediaHashes get() = description.media.keys
        val original get() = source.read()
        internal val inMemory get() = source is MemorySource
        internal val cleanFile get() = if (description.hasHistory) null else (source as? DiskSource)?.reference()
        private fun load() = encode(source.read()).also {
            require(it.description.hash == hash) { "An immutable sync page changed on disk" }
        }
        val wire get() = load().wire
        val media get() = load().media
        internal fun unpinned() = Page(description, source.unpinned(), encode)
    }

    private var diskPages = emptyMap<File, Description>()
    private val memoryPages = WeakIdentityCache<NoteDocument, Description>()
    private val archivePages = WeakIdentityCache<FilePages, Array<Description?>>()
    private val hashes = WeakHashMap<String, String>()
    private val mediaDescriptions = ConcurrentHashMap<String, MediaInfo>()
    private var mediaSource = WeakReference<NotebookLibrary>(null)
    private var mediaLocations = emptyMap<String, Page>()

    fun hashOf(notebook: Notebook, position: Int): String {
        notebook.onDisk?.let { return diskPages.getValue(it.file(position).absoluteFile).hash }
        (notebook.pages as? FilePages)?.let { return requireNotNull(archivePages[it]?.get(position)).hash }
        return requireNotNull(memoryPages[notebook.pages[position]]).hash
    }

    fun findMedia(library: NotebookLibrary, hash: String): String? {
        if (mediaSource.get() !== library) {
            mediaLocations = buildMap {
                for (page in scan(listOf(library)).values) {
                    val location = page.unpinned()
                    for (key in page.mediaHashes) putIfAbsent(key, location)
                }
            }
            mediaSource = WeakReference(library)
        }
        return mediaLocations[hash]?.media?.get(hash) ?: PdfDocuments.chunk(hash)
    }

    @Synchronized private fun mediaHashOf(value: String) =
        hashes.getOrPut(value) { localHash(value.toByteArray(Charsets.US_ASCII)) }

    fun scan(libraries: List<NotebookLibrary>, ids: Set<String>? = null): Map<String, Page> {
        val nextDisk = HashMap<File, Description>()
        val indexed = linkedMapOf<String, Page>()
        for (library in libraries) for (book in library.books) {
            if (ids != null && book.id !in ids) continue
            val disk = book.notebook.onDisk
            val archive = book.notebook.pages as? FilePages
            val archived = archive?.let { pages -> archivePages[pages]
                ?: arrayOfNulls<Description>(pages.size).also { archivePages[pages] = it } }
            for (position in book.notebook.pages.indices) {
                val source: Source
                val description: Description
                if (disk != null) {
                    val file = disk.file(position).absoluteFile
                    description = nextDisk[file] ?: diskPages[file] ?: encode(disk[position]).description
                    nextDisk[file] = description
                    source = DiskSource(disk, position)
                } else if (archive != null) {
                    description = requireNotNull(archived)[position] ?: encode(archive[position]).description.also { archived[position] = it }
                    source = ArchiveSource(archive, position)
                } else {
                    val note = book.notebook.pages[position]
                    description = memoryPages[note] ?: encode(note).description.also { memoryPages[note] = it }
                    source = MemorySource(note)
                }
                indexed[description.hash] = Page(description, source, ::encode)
            }
        }
        diskPages = nextDisk
        val liveMedia = indexed.values.flatMapTo(mutableSetOf()) { it.mediaHashes }
        mediaDescriptions.keys.retainAll(liveMedia)
        return indexed
    }

    private fun encode(note: NoteDocument): Encoded {
        val media = linkedMapOf<String, String>()
        val descriptions = linkedMapOf<String, MediaInfo>()
        var expandedDelta = 0L
        val wire = note.mapLocalMedia { original ->
            val value = PdfDocuments.portable(original)
            val pdf = if (value.isEmpty()) null else PdfSource.parse(value)
            if (value.isEmpty()) value else {
                val shared = if (pdf == null) value else sharedPdfMedia(pdf)
                val hash = mediaHashOf(shared)
                media[hash] = shared
                descriptions[hash] = mediaDescriptions.getOrPut(hash) {
                    MediaInfo(shared.length.toLong(), if (pdf == null) emptyMap() else PdfDocuments.chunkSizes(pdf))
                }
                val reference = MEDIA_REF + hash + if (pdf == null) "" else PDF_PAGE_MARK + pdf.page
                expandedDelta += value.length.toLong() - reference.length
                reference
            }
        }.withSettingsOf(NoteDocument())
        require(media.values.all { it.length <= LOCAL_MEDIA_MAX } && media.values.sumOf { it.length.toLong() } <= 32L * 1024 * 1024)
        val wireBytes = encodedSize { NoteCodec.write(wire, it) }
        return Encoded(Description(localPageHash(wire), descriptions, wireBytes + expandedDelta, wireBytes.toLong(),
            note.undo.isNotEmpty() || note.redo.isNotEmpty()), wire, media)
    }
}

private fun localPageHash(page: NoteDocument): String {
    val digest = MessageDigest.getInstance("SHA-256")
    NoteCodec.write(page, DigestOutputStream(DiscardPageBytes, digest))
    return digest.digest().localHex()
}

private object DiscardPageBytes : OutputStream() {
    override fun write(value: Int) {}
    override fun write(bytes: ByteArray, offset: Int, length: Int) {}
}

private fun pullPayload(write: (DataOutputStream) -> Unit): ByteArray {
    val output = ByteArrayOutputStream()
    GZIPOutputStream(output).use { write(DataOutputStream(it)) }
    return output.toByteArray().also { require(it.size <= LOCAL_SYNC_MAX_FRAME - 128) }
}

private fun <T> readPullPayload(bytes: ByteArray, limit: Int, read: (DataInputStream) -> T): T =
    GZIPInputStream(ByteArrayInputStream(bytes)).use { gzip ->
        val input = DataInputStream(SizeLimitedInputStream(gzip, limit))
        read(input).also { require(input.read() == -1) }
    }

internal class LocalPullManifest private constructor(private val sides: List<Side>) {
    private data class Side(val metadata: NotebookLibrary, val pages: List<List<String>>)
    val pages: Set<String> get() = sides.flatMap { it.pages.flatten() }.toSet()
    val books: Set<String> get() = sides.flatMap { it.metadata.books.map(NamedNotebook::id) }.toSet()

    fun encode(): ByteArray = pullPayload { output ->
        for (side in sides) {
            writeSized(output, MAX_MANIFEST) { writeCloudLibrary(side.metadata, it) }
            for (book in side.pages) {
                output.writeInt(book.size)
                for (hash in book) output.writeUTF(hash)
            }
        }
    }

    fun materialize(page: (String) -> NoteDocument): LocalSyncPatch {
        return materializePages { hashes -> hashes.map(page) }
    }

    fun materializePages(pages: (List<String>) -> List<NoteDocument>): LocalSyncPatch {
        val libraries = sides.map { side ->
            side.metadata.copy(books = side.metadata.books.mapIndexed { index, book ->
                book.copy(notebook = Notebook(pages(side.pages[index])))
            })
        }
        return LocalSyncPatch(libraries[0], libraries[1])
    }

    companion object {
        private const val MAX_MANIFEST = 48 * 1024 * 1024
        fun of(patch: LocalSyncPatch, hash: (Notebook, Int) -> String): LocalPullManifest =
            LocalPullManifest(listOf(patch.base, patch.next).map { library ->
                Side(library.copy(books = library.books.map { it.copy(notebook = Notebook()) }),
                    library.books.map { book -> book.notebook.pages.indices.map { hash(book.notebook, it) } })
            })

        fun decode(bytes: ByteArray): LocalPullManifest = readPullPayload(bytes, MAX_MANIFEST) { input ->
            LocalPullManifest(List(2) {
                val length = input.readInt().also { require(it in 1..MAX_MANIFEST) }
                val metadata = NotebookLibraryCodec.read(SizedInputStream(input, length))
                val pages = metadata.books.map {
                    val count = input.readInt().also { require(it in 1..NotebookCodec.MAX_PAGES) }
                    List(count) { input.readUTF().requireLocalHash() }
                }
                Side(metadata, pages)
            })
        }
    }
}

internal class LocalPullOffer(patch: LocalSyncPatch, index: LocalPageIndex) {
    private val pages = index.scan(listOf(patch.base, patch.next))
    private val media = buildMap { for (page in pages.values) for (hash in page.mediaHashes) putIfAbsent(hash, page) }
    val manifest = LocalPullManifest.of(patch, index::hashOf)
    private val documentChunks = pages.values.asSequence().flatMap { it.description.media.values.asSequence() }
        .flatMap { it.chunks.keys.asSequence() }.toSet()
    val mediaHashes: Set<String> get() = media.keys + documentChunks
    val expandedPageBytes: Collection<Long> get() = pages.values.map { it.expandedBytes }
    private val nextPages: Map<String, LocalPageIndex.Page> = run {
        val nextPages = linkedMapOf<String, LocalPageIndex.Page>()
        for (book in patch.next.books) for (position in book.notebook.pages.indices) {
            val hash = index.hashOf(book.notebook, position)
            nextPages[hash] = pages.getValue(hash)
        }
        nextPages
    }
    private val nextMedia = buildMap {
        for (page in nextPages.values) for ((hash, description) in page.description.media) put(hash, description.bytes)
    }
    private val nextChunks = buildMap {
        for (page in nextPages.values) for (description in page.description.media.values) putAll(description.chunks)
    }
    val distinctPageBytes = nextPages.values.sumOf { it.wireBytes }
    val distinctMediaBytes = (nextChunks + nextMedia).values.sum()
    val pdfChunkBytes = nextChunks.filterKeys { it !in nextMedia }.values.sum()
    /** Preserve the existing decoded-object budget; PDF file chunks are streamed separately from disk. */
    val expandedLibraryBytes = 16L * patch.next.books.size + nextPages.size * 4L + distinctPageBytes + nextMedia.values.sum()
    /** Full encoded transport budget, including distinct original-PDF chunks exactly once. */
    val transferLibraryBytes = expandedLibraryBytes + pdfChunkBytes
    val largestBooks = patch.next.books.map { book ->
        val descriptions = book.notebook.pages.indices.map { nextPages.getValue(index.hashOf(book.notebook, it)).description }.distinctBy { it.hash }
        val assets = buildMap {
            for (description in descriptions) for ((hash, media) in description.media) {
                put(hash, media.bytes); putAll(media.chunks)
            }
        }
        book.id to descriptions.sumOf { it.wireBytes } + assets.values.sum()
    }.sortedByDescending { it.second }.take(5)

    fun page(hash: String): ByteArray = pullPayload { NoteCodec.write(requireNotNull(pages[hash]).wire, it) }
    fun media(hash: String): ByteArray = requireNotNull(media[hash]?.media?.get(hash) ?: PdfDocuments.chunk(hash)).toByteArray(Charsets.US_ASCII).also {
        require(it.size in 1..LOCAL_MEDIA_MAX)
    }
}

/** Pull one missing page or media item at a time. Only a fully hydrated patch can reach the editor. */
internal class LocalPullReceive(private val manifest: LocalPullManifest, private val installed: Map<String, LocalPageIndex.Page>,
    private val disk: LocalMediaDisk, private val findInstalledMedia: (String) -> String? = { null }) {
    data class Request(val hash: String, val media: Boolean)
    private val storage = PageSnapshots()
    private val pages = linkedMapOf<String, String>()
    private val installedMedia = buildMap {
        for (page in installed.values) for (hash in page.mediaHashes) putIfAbsent(hash, page)
    }
    private val requestedMedia = mutableSetOf<String>()
    private fun readMedia(hash: String): String? = disk.read(hash) ?: findInstalledMedia(hash)
        ?: installedMedia[hash]?.media?.get(hash)
    private val missing = ArrayDeque<Request>()
    private val documents = linkedMapOf<String, PdfSource>()
    private val documentChunks = mutableSetOf<String>()
    private fun document(value: String) {
        val source = PdfSource.parse(value) ?: return
        if (documents.putIfAbsent(source.id, source) != null || PdfDocuments.file(source.id).isFile) return
        for (hash in PdfDocuments.chunkHashes(source)) if (documentChunks.add(hash))
            missing.addLast(Request(hash, media = true))
    }

    init {
        for (hash in manifest.pages) {
            val local = installed[hash]
            if (local == null) missing.addLast(Request(hash, media = false))
        }
    }

    /**
     * The next requests that still need downloading, in order, without consuming them; the first is always what
     * [next] returns. Lets a caller download several at once and then [receive] them one by one.
     */
    fun upcoming(limit: Int): List<Request> {
        val result = linkedSetOf<Request>()
        for (request in missing) {
            if (result.size >= limit) break
            val needed = when {
                !request.media -> true
                else -> readMedia(request.hash) == null
            }
            if (needed) result += request
        }
        return result.toList()
    }

    fun next(): Request? {
        while (true) {
            val request = missing.firstOrNull() ?: return null
            if (!request.media) return request
            val value = readMedia(request.hash) ?: return request
            if (request.hash !in documentChunks) document(value)
            missing.removeFirst()
        }
    }

    fun receive(request: Request, bytes: ByteArray) {
        require(missing.firstOrNull() == request)
        if (request.media) {
            disk.put(request.hash, bytes)
            if (request.hash !in documentChunks) {
                val value = EmbeddedMediaPool.share(bytes.toString(Charsets.US_ASCII))
                document(value)
            }
        } else {
            val page = readPullPayload(bytes, 64 * 1024 * 1024, NoteCodec::read)
            require(localPageHash(page) == request.hash)
            // Validate every reference before accepting the page. Sets also deduplicate repeated assets.
            val references = page.strokes.asSequence().flatMap(Ink::embeddedMedia).map(::mediaHash).toSet()
            for (hash in references) if (requestedMedia.add(hash)) missing.addLast(Request(hash, media = true))
            pages[request.hash] = storage.write(page)
        }
        missing.removeFirst()
    }

    fun patch(): LocalSyncPatch {
        check(missing.isEmpty())
        documents.values.forEach { source -> PdfDocuments.install(source, ::readMedia) }
        val hydrated = pages.mapValues { (_, name) ->
            val page = storage.read(name).mapLocalMedia { ref ->
                if (ref.startsWith(MEDIA_REF)) resolve(ref) else ref
            }
            storage.write(page)
        }.toMutableMap()
        fun restored(hash: String): NoteDocument = installed[hash]?.original?.let {
            if (it.undo.isEmpty() && it.redo.isEmpty()) it else it.copy(undo = emptyList(), redo = emptyList())
        } ?: storage.read(hydrated.getValue(hash))
        return manifest.materializePages { hashes ->
            val incoming = hashes.filterNot(installed::containsKey)
            // A live edit of an already-open notebook can reuse its existing page objects. Do not rewrite
            // every installed PDF background merely to receive one stroke; large/unopened books stay on disk.
            val reuseOpen = hashes.any { installed[it]?.inMemory == true } &&
                hashes.all { it !in installed || installed.getValue(it).inMemory } &&
                incoming.size <= 4 && incoming.sumOf { storage.size(hydrated.getValue(it)) } <= 16L * 1024 * 1024
            if (reuseOpen) hashes.map(::restored)
            else {
                val aliases = mutableMapOf<Int, PageFile>()
                val names = hashes.mapIndexed { index, hash ->
                    val reference = installed[hash]?.cleanFile
                    if (reference != null) { aliases[index] = reference; reference.file.name }
                    else hydrated.getOrPut(hash) { storage.write(restored(hash)) }
                }
                storage.pages(names, aliases)
            }
        }
    }

    private fun mediaHash(ref: String): String {
        require(ref.startsWith(MEDIA_REF))
        return ref.removePrefix(MEDIA_REF).substringBefore(PDF_PAGE_MARK).requireLocalHash()
    }

    /** Media for a reference; a PDF page reference turns the shared PDF object back into that page's source. */
    private fun resolve(ref: String): String {
        val value = requireNotNull(readMedia(mediaHash(ref))) { "Sync media is no longer available" }
        if (PDF_PAGE_MARK !in ref) return value
        val page = ref.substringAfter(PDF_PAGE_MARK)
        require(page.length in 1..4 && page.all { it in '0'..'9' }) { "Invalid PDF page reference" }
        return requireNotNull(PdfSource.parse(value)) { "A PDF page refers to media that is not a PDF" }.copy(page = page.toInt()).encode()
    }
}
