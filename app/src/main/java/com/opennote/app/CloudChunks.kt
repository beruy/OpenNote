package com.opennote.app

import java.io.File
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject

internal const val CLOUD_CHUNK_ROOT_MAX = 32 * 1024 * 1024
private const val CLOUD_CHUNK_FORMAT = "OpenNote-chunked-sync"

/** Only this small root is replaced conditionally. Its referenced objects are immutable. */
internal class CloudChunkRoot(val manifest: LocalPullManifest, val pages: Map<String, String>,
    val media: Map<String, String>, val legacyBackup: String? = null, val originalPdfs: Boolean = false) {
    // Version 3: PDF pages refer to one shared media object per PDF (see LocalPageIndex); older apps must refuse it.
    // Version 4: pages may live inside packs ("fileId@offset+length", see [PagePackRef]).
    private val packed: Boolean get() = pages.values.any { PagePackRef.parse(it) != null }
    fun encode(): ByteArray = JSONObject().put("format", CLOUD_CHUNK_FORMAT)
        .put("version", if (packed) 4 else if (originalPdfs) 3 else 1).put("originalPdfs", originalPdfs)
        .put("manifest", Base64.getEncoder().encodeToString(manifest.encode()))
        .put("pages", JSONObject(pages)).put("media", JSONObject(media))
        .put("legacyBackup", legacyBackup ?: JSONObject.NULL).toString().toByteArray().also {
            require(it.size <= CLOUD_CHUNK_ROOT_MAX) { "The cloud sync index is too large" }
        }

    /** Drive files this root needs: page objects, page packs and media (the legacy backup is kept separately). */
    fun referencedObjects(): Set<String> = pages.values.mapTo(HashSet()) { cloudObjectFileId(it) } + media.values

    /** The same index without references to [missing] Drive files, so their pages and media upload again. */
    fun without(missing: Set<String>): CloudChunkRoot = if (missing.isEmpty()) this else CloudChunkRoot(manifest,
        pages.filterValues { cloudObjectFileId(it) !in missing }, media.filterValues { it !in missing }, legacyBackup, originalPdfs)

    companion object {
        fun decode(bytes: ByteArray): CloudChunkRoot {
            require(bytes.size <= CLOUD_CHUNK_ROOT_MAX)
            val json = JSONObject(bytes.toString(Charsets.UTF_8))
            val version = json.getInt("version")
            require(json.getString("format") == CLOUD_CHUNK_FORMAT && version in 1..4) {
                "Unsupported cloud sync index. Update OpenNote on all devices."
            }
            fun objects(name: String, packs: Boolean): Map<String, String> {
                val values = json.getJSONObject(name)
                require(values.length() <= 200_000)
                return values.keys().asSequence().associateWith { hash ->
                    hash.requireLocalHash()
                    values.getString(hash).also { id ->
                        require(id.matches(DRIVE_ID) || packs && PagePackRef.parse(id) != null) { "Invalid cloud object reference" }
                    }
                }
            }
            val manifest = LocalPullManifest.decode(Base64.getDecoder().decode(json.getString("manifest")))
            val pages = objects("pages", packs = version >= 4)
            require(manifest.pages == pages.keys) { "Incomplete cloud page index" }
            return CloudChunkRoot(manifest, pages, objects("media", packs = false),
                json.optString("legacyBackup").takeUnless { it.isEmpty() || it == "null" },
                if (version >= 4) json.optBoolean("originalPdfs") else version >= 2)
        }
    }
}

private val DRIVE_ID = Regex("[A-Za-z0-9_-]{1,200}")

/** The Drive file holding a page or media reference: the reference itself, or the pack of a packed page. */
internal fun cloudObjectFileId(reference: String): String = PagePackRef.parse(reference)?.fileId ?: reference

/** The Drive folder exists before the first library root and is specific to the authorized account. */
internal fun initialCloudUploadScope(folderId: String): String {
    require(DRIVE_ID.matches(folderId))
    return "initial:$folderId"
}

/**
 * A page stored inside a pack: many small pages share one Drive file ("fileId@offset+length"), so a first sync
 * of thousands of pages needs a few requests instead of one per page. Each page is still verified by its hash.
 */
internal data class PagePackRef(val fileId: String, val offset: Long, val length: Int) {
    override fun toString() = "$fileId@$offset+$length"
    companion object {
        private val PATTERN = Regex("([A-Za-z0-9_-]{1,200})@([0-9]{1,12})\\+([0-9]{1,9})")
        fun parse(value: String): PagePackRef? = PATTERN.matchEntire(value)?.let { match ->
            val length = match.groupValues[3].toInt()
            if (length !in 1..LOCAL_SYNC_MAX_FRAME) null
            else PagePackRef(match.groupValues[1], match.groupValues[2].toLong(), length)
        }
    }
}

/** Session-local object IDs never cross accounts; verified media can be reused from local disk. */
internal class CloudChunkCache(private val directory: File) {
    var installed = NotebookLibrary()
    val outbound = LocalPageIndex()
    val inbound = LocalPageIndex()
    var onPrepareMetrics: ((CloudPrepareMetrics) -> Unit)? = null
    val disk = LocalMediaDisk(directory)
    var root: Pair<CloudFile, CloudChunkRoot?>? = null
    var scope: String? = null
    val uploadedPages = mutableMapOf<String, String>()
    val uploadedMedia = mutableMapOf<String, String>()
    var legacyBackup: Pair<CloudFile, String>? = null
    /** When the oldest unpublished upload in the journal was recorded (this device's clock). */
    private var journalStarted = 0L
    private var loaded = false
    private var pendingJournal = 0

    fun scope(id: String) {
        require(id.isNotBlank() && id.length <= 225 && id.none(Char::isISOControl))
        if (!loaded) {
            loaded = true
            disk.trim()
            runCatching {
                val file = File(directory, "uploaded.json")
                require(file.length() in 1..CLOUD_CHUNK_ROOT_MAX)
                val json = JSONObject(file.readText())
                scope = json.getString("scope")
                fun restore(name: String, target: MutableMap<String, String>, packs: Boolean) {
                    val entries = json.getJSONObject(name)
                    require(entries.length() <= 200_000)
                    for (hash in entries.keys()) runCatching {
                        val key = hash.requireLocalHash()
                        val reference = entries.getString(hash)
                        require(DRIVE_ID.matches(reference) || packs && PagePackRef.parse(reference) != null)
                        target[key] = reference
                    }
                }
                restore("pages", uploadedPages, packs = true);restore("media", uploadedMedia, packs = false)
                journalStarted = json.optLong("started", file.lastModified())
                if (json.has("backupId")) runCatching {
                    val backup = json.getString("backupId").also { require(DRIVE_ID.matches(it)) }
                    val version = json.getLong("backupVersion").also { require(it >= 0) }
                    legacyBackup = CloudFile(requireNotNull(scope), version) to backup
                }
            }.onFailure { scope = null;uploadedPages.clear();uploadedMedia.clear();legacyBackup = null }
        }
        val next = id
        if (scope == next) return
        scope = next;root = null;uploadedPages.clear();uploadedMedia.clear();legacyBackup = null
        persistUploads()
    }

    @Synchronized fun remember(hash: String, media: Boolean, id: String) {
        if (uploadedPages.isEmpty() && uploadedMedia.isEmpty()) journalStarted = System.currentTimeMillis()
        (if (media) uploadedMedia else uploadedPages)[hash] = id
        if (++pendingJournal >= 8) persistUploads()
    }

    @Synchronized fun persistUploads() {
        if (scope == null) return
        // The journal is an optimization. A cache write failure cannot replace or discard notes.
        runCatching {
            val json = JSONObject().put("scope", scope).put("pages", JSONObject(uploadedPages)).put("media", JSONObject(uploadedMedia))
                .put("started", journalStarted)
            legacyBackup?.let { json.put("backupId", it.second).put("backupVersion", it.first.version) }
            directory.mkdirs()
            val pending = File(directory, "uploaded.json.tmp")
            pending.writeBytes(json.toString().toByteArray())
            java.nio.file.Files.move(pending.toPath(), File(directory, "uploaded.json").toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            pendingJournal = 0
        }
    }

    fun published() {
        uploadedPages.clear();uploadedMedia.clear();legacyBackup = null;persistUploads()
    }

    /**
     * Unpublished uploads older than [JOURNAL_MAX_AGE_MS] are uploaded again rather than reused: Drive cleanup may
     * already have moved them to the trash (it only spares objects younger than [CLOUD_OBJECT_GRACE_MS]).
     */
    @Synchronized fun expireJournal(now: Long) {
        if (uploadedPages.isEmpty() && uploadedMedia.isEmpty()) return
        if (now - journalStarted in 0..JOURNAL_MAX_AGE_MS) return
        uploadedPages.clear();uploadedMedia.clear();persistUploads()
    }

    /** Forgets unpublished uploads stored in [missing] Drive files. */
    @Synchronized fun forget(missing: Set<String>) {
        if (missing.isEmpty()) return
        uploadedPages.values.removeAll { cloudObjectFileId(it) in missing }
        uploadedMedia.values.removeAll { it in missing }
        persistUploads()
    }

    companion object {
        const val JOURNAL_MAX_AGE_MS = 2L * 24 * 60 * 60 * 1000
    }
}

/**
 * [parallelTransfers] objects move at once; Drive uses several, tests default to one for a fixed order.
 * With [packPages], new pages upload in packs ([PagePackRef]); receiving always understands both forms.
 */
internal class CloudChunkTransfer(private val cache: CloudChunkCache, private val parallelTransfers: Int = 1,
    private val packPages: Boolean = false) {
    /** Publication happens separately, after every referenced object has uploaded successfully. */
    fun prepare(library: NotebookLibrary, previous: CloudChunkRoot?, backup: String?,
        upload: (hash: String, media: Boolean, bytes: ByteArray) -> String,
        progress: (Int, Int) -> Unit = { _, _ -> }): CloudChunkRoot = measuredCloudPrepare(cache.onPrepareMetrics) { probe ->
        val offer = LocalPullOffer(LocalSyncPatch(NotebookLibrary(), library), cache.outbound)
        probe.offer = offer
        // Bytes actually transferred: each distinct page and media object once, from lengths cached with immutable pages.
        if (offer.expandedLibraryBytes > CLOUD_SYNC_CAPACITY_BYTES) throw CloudCapacityException()
        if (offer.expandedPageBytes.any { it > 64L * 1024 * 1024 })
            throw CloudCapacityException("A page exceeds the current 64 MB cloud sync capacity")
        val pages = previous?.pages.orEmpty() + cache.uploadedPages
        val media = previous?.media.orEmpty() + cache.uploadedMedia
        val missingPages = offer.manifest.pages.filter { it !in pages }
        val missingMedia = offer.mediaHashes.filter { it !in media }
        val total = missingPages.size + missingMedia.size
        val completed = AtomicInteger()
        progress(0, total)
        try {
            fun done(count: Int) = synchronized(this) { progress(completed.addAndGet(count), total) }
            // Each work item is one Drive request or a group of pages packed into a few; several run at once.
            val items: List<List<Pair<String, Boolean>>> =
                (if (packPages) missingPages.chunked(PACK_MAX_PAGES) else missingPages.map { listOf(it) }).map { group -> group.map { it to false } } +
                missingMedia.map { listOf(it to true) }
            val uploaded = inParallel(items) { item ->
                val (first, isMedia) = item.first()
                if (isMedia || !packPages) {
                    val id = upload(first, isMedia, if (isMedia) offer.media(first) else offer.page(first))
                    cache.remember(first, isMedia, id); done(1)
                    listOf((first to isMedia) to id)
                } else uploadPacks(item.map { it.first }, offer, upload, ::done).map { (hash, id) -> (hash to false) to id }
            }
            val ids = uploaded.flatten().toMap()
            val nextPages = offer.manifest.pages.associateWith { hash -> pages[hash] ?: ids.getValue(hash to false) }
            val nextMedia = offer.mediaHashes.associateWith { hash -> media[hash] ?: ids.getValue(hash to true) }
            CloudChunkRoot(offer.manifest, nextPages, nextMedia, previous?.legacyBackup ?: backup,
                PdfDocuments.sources(library).isNotEmpty())
        } finally { cache.persistUploads() }
    }

    /**
     * Uploads [hashes] as packs of at most [PACK_MAX_BYTES] (a larger page gets a pack of its own). Every page of a
     * finished pack is recorded at once, so an interrupted sync resends at most the pack that was in flight.
     */
    private fun uploadPacks(hashes: List<String>, offer: LocalPullOffer,
        upload: (hash: String, media: Boolean, bytes: ByteArray) -> String, done: (Int) -> Unit): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        val buffer = java.io.ByteArrayOutputStream()
        val members = mutableListOf<Triple<String, Long, Int>>()
        fun flush() {
            if (members.isEmpty()) return
            val bytes = buffer.toByteArray()
            val fileId = upload(localHash(bytes), false, bytes)
            for ((hash, offset, length) in members) {
                val ref = PagePackRef(fileId, offset, length).toString()
                cache.remember(hash, false, ref)
                result += hash to ref
            }
            done(members.size)
            buffer.reset(); members.clear()
        }
        for (hash in hashes) {
            val payload = offer.page(hash)
            if (members.isNotEmpty() && buffer.size() + payload.size > PACK_MAX_BYTES) flush()
            members += Triple(hash, buffer.size().toLong(), payload.size)
            buffer.write(payload)
        }
        flush()
        return result
    }

    /**
     * [downloadRange] reads bytes first..last (inclusive) of a Drive file, for pages stored in packs; without it a
     * pack is downloaded whole and sliced.
     */
    fun receive(root: CloudChunkRoot, download: (String, Boolean) -> ByteArray,
        progress: (Int, Int) -> Unit = { _, _ -> },
        downloadRange: ((id: String, first: Long, last: Long) -> ByteArray)? = null): NotebookLibrary {
        val current = cache.installed
        val known = cache.inbound.scan(listOf(current), root.manifest.books)
        val receive = LocalPullReceive(root.manifest, known, cache.disk) { cache.inbound.findMedia(current, it) }
        val total = root.pages.size + root.media.size
        val completed = AtomicInteger()
        progress(0, total)
        while (receive.next() != null) {
            // Media and unpacked pages are one request each; packed pages that sit close together in the same pack
            // share one ranged request. Media are verified and saved on their worker, so they are not retained.
            val batch = boundedBatch(receive.upcoming(parallelTransfers.coerceAtLeast(1) * RECEIVE_PAGES_PER_WORKER), root)
            val items = transferItems(batch, root)
            val bytes = HashMap<LocalPullReceive.Request, ByteArray>()
            inParallel(items) { item ->
                val received: Map<LocalPullReceive.Request, ByteArray> = when (item) {
                    is ReceiveItem.Single -> {
                        val payload = download(item.id, item.request.media)
                        if (item.request.media) { cache.disk.put(item.request.hash, payload); emptyMap() }
                        else mapOf(item.request to payload)
                    }
                    is ReceiveItem.PackRange -> {
                        val expected = (item.last - item.first + 1).toInt()
                        val range = downloadRange?.invoke(item.fileId, item.first, item.last)
                            ?: download(item.fileId, false).let { whole ->
                                require(whole.size > item.last) { "A cloud page pack is shorter than its index" }
                                whole.copyOfRange(item.first.toInt(), item.last.toInt() + 1)
                            }
                        require(range.size == expected) { "A cloud page pack returned the wrong number of bytes" }
                        item.members.associate { (request, ref) ->
                            val start = (ref.offset - item.first).toInt()
                            request to range.copyOfRange(start, start + ref.length)
                        }
                    }
                }
                synchronized(this) { progress(completed.addAndGet(item.count), total) }
                synchronized(bytes) { bytes.putAll(received) }
            }
            while (true) {
                val request = receive.next() ?: break
                receive.receive(request, bytes.remove(request) ?: break)
            }
        }
        return receive.patch().next
    }

    /** Look ahead across small packed pages, but never retain hundreds of large page payloads at once. */
    internal fun boundedBatch(requests: List<LocalPullReceive.Request>, root: CloudChunkRoot): List<LocalPullReceive.Request> {
        var bytes = 0L
        return requests.takeWhile { request ->
            val size = if (request.media) LOCAL_MEDIA_MAX else
                PagePackRef.parse(root.pages.getValue(request.hash))?.length ?: LOCAL_SYNC_MAX_FRAME
            val accept = bytes == 0L || bytes + size <= RECEIVE_BATCH_BYTES
            if (accept) bytes += size
            accept
        }
    }

    private sealed interface ReceiveItem {
        val count: Int
        class Single(val request: LocalPullReceive.Request, val id: String) : ReceiveItem { override val count = 1 }
        class PackRange(val fileId: String, val first: Long, val last: Long,
            val members: List<Pair<LocalPullReceive.Request, PagePackRef>>) : ReceiveItem { override val count = members.size }
    }

    /** Groups packed pages of one pack into ranges with small gaps, each at most [PACK_MAX_BYTES] long. */
    private fun transferItems(batch: List<LocalPullReceive.Request>, root: CloudChunkRoot): List<ReceiveItem> {
        val singles = mutableListOf<ReceiveItem>()
        val packed = mutableListOf<Pair<LocalPullReceive.Request, PagePackRef>>()
        for (request in batch) {
            val id = requireNotNull((if (request.media) root.media else root.pages)[request.hash]) {
                "A cloud sync object is missing from the index"
            }
            val ref = if (request.media) null else PagePackRef.parse(id)
            if (ref == null) singles += ReceiveItem.Single(request, id) else packed += request to ref
        }
        val ranges = mutableListOf<ReceiveItem>()
        for ((fileId, members) in packed.groupBy { it.second.fileId }) {
            var group = mutableListOf<Pair<LocalPullReceive.Request, PagePackRef>>()
            var first = 0L; var last = -1L
            fun close() { if (group.isNotEmpty()) ranges += ReceiveItem.PackRange(fileId, first, last, group); group = mutableListOf() }
            for (member in members.sortedBy { it.second.offset }) {
                val ref = member.second
                val end = ref.offset + ref.length - 1
                if (group.isNotEmpty() && (ref.offset - last > PACK_RANGE_GAP || maxOf(end, last) - first + 1 > PACK_MAX_BYTES)) close()
                if (group.isEmpty()) { first = ref.offset; last = end } else last = maxOf(last, end)
                group += member
            }
            close()
        }
        return ranges + singles
    }

    /** Runs [work] for every item on a few threads and returns the results in item order; the first failure is rethrown. */
    private fun <T, R> inParallel(items: List<T>, work: (T) -> R): List<R> {
        if (items.size <= 1 || parallelTransfers <= 1) return items.map(work)
        val pool = Executors.newFixedThreadPool(minOf(parallelTransfers, items.size)) { task -> Thread(task, "OpenNote Drive transfer") }
        try {
            val futures = items.map { item -> pool.submit(Callable { work(item) }) }
            return futures.map { future ->
                try { future.get() } catch (error: ExecutionException) {
                    // Stop queued work and let running transfers finish, so each completed upload is recorded
                    // before the caller saves the upload journal and nothing keeps running after the failure.
                    futures.forEach { it.cancel(false) }
                    pool.shutdown()
                    pool.awaitTermination(2, java.util.concurrent.TimeUnit.MINUTES)
                    throw error.cause ?: error
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    companion object {
        /** Simultaneous Drive uploads or downloads during sync. */
        // Four at a time stays under Google's per-user write rate; rate-limit replies slow all transfers down.
        const val DRIVE_PARALLEL_TRANSFERS = 4
        /** Pages per pack and bytes per pack or ranged download. */
        const val PACK_MAX_PAGES = 400
        const val PACK_MAX_BYTES = 8 * 1024 * 1024
        /** Unneeded bytes between two wanted pages that are still fetched in one ranged request. */
        private const val PACK_RANGE_GAP = 256 * 1024
        /** Requests looked ahead per worker when receiving; packed pages make many of them share one download. */
        private const val RECEIVE_PAGES_PER_WORKER = 64
        private const val RECEIVE_BATCH_BYTES = 16L * 1024 * 1024
    }
}

/**
 * Distinct page and media bytes one Drive sync may carry (original PDFs are sent as chunks and not counted).
 * Raised from 256 MB once preparation, checkpoints and backups stopped holding the whole library in memory;
 * it matches the cloud checkpoint limit.
 */
/** Unreferenced sync objects younger than this may belong to an upload another tablet has not published yet. */
internal const val CLOUD_OBJECT_GRACE_MS = 7L * 24 * 60 * 60 * 1000

internal val CLOUD_SYNC_CAPACITY_BYTES: Long = CloudBaselineCodec.MAX_BASELINE_BYTES.toLong()

internal class CloudCapacityException(message: String = "The library exceeds the current 2 GB cloud sync capacity") : java.io.IOException(message)
