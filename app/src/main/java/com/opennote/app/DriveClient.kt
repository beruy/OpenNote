package com.opennote.app

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

/** Thrown when the access token has expired or was revoked, so a new one must be requested. */
class DriveAuthException(message: String) : IOException(message)
internal class DriveStorageFull : IOException("Google Drive storage is full")
/** Google asked OpenNote to slow down (HTTP 429 or a 403 rate-limit reason); [retryAfterMs] if Google said when. */
internal class DriveRateLimited(val retryAfterMs: Long?) : IOException("Google Drive rate limit reached")

private class DriveHttpException(val status: Int, details: String) : IOException("Google Drive error $status: $details")

internal enum class DriveTransfer { DOWNLOAD, UPLOAD }
internal data class DriveProgress(val transfer: DriveTransfer, val percent: Int?)

/**
 * A small Google Drive v3 REST client. It only uses the drive.file scope, so it can see nothing
 * but the files OpenNote itself created: an "OpenNote" folder holding the library copy and any
 * shared PDFs. Calls block; run them off the main thread.
 */
internal class DriveClient(private val token: String, private val desktopInbox: DesktopInbox = DesktopInbox(),
    private val libraryName: String = LIBRARY_NAME,
    private val openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val chunkCache: CloudChunkCache? = null,
    private val connected: () -> Boolean = { true }) : CloudLibraryStore {
    private val api = "https://www.googleapis.com/drive/v3"
    private val upload = "https://www.googleapis.com/upload/drive/v3"
    internal var lastWriteWasConditional = false
        private set
    internal var beforeLibraryUpload: (() -> Unit)? = null
    internal var onLibraryProgress: ((DriveProgress) -> Unit)? = null
    internal var onNotebookProgress: ((DriveTransfer, NotebookTransferProgress) -> Unit)? = null

    private fun notebookProgress(transfer: DriveTransfer): ((NotebookTransferProgress) -> Unit)? =
        onNotebookProgress?.let { report -> { progress -> report(transfer, progress) } }

    private fun progressCounter(transfer: DriveTransfer, length: Long): ((Long) -> Unit)? {
        val report = onLibraryProgress ?: return null
        report(DriveProgress(transfer, if (length > 0) 0 else null))
        if (length <= 0) return null
        var transferred = 0L
        var lastPercent = 0
        return { count ->
            if (count > 0) {
                transferred = (transferred + count).coerceAtMost(length)
                val percent = (transferred.toDouble() * 20 / length).toInt() * 5
                if (percent != lastPercent) {
                    lastPercent = percent
                    report(DriveProgress(transfer, percent))
                }
            }
        }
    }

    private fun request(method: String, url: String, body: ByteArray? = null, contentType: String? = null,
        override: String? = null, ifMatch: String? = null): ByteArray =
        request(method, url, body, contentType, override, InputStream::readBytes,ifMatch)

    private fun <T> request(method: String, url: String, body: ByteArray? = null, contentType: String? = null,
        override: String? = null, read: (InputStream) -> T, ifMatch: String? = null,
        bodySize: Long? = null, writeBody: ((OutputStream) -> Unit)? = null,
        transfer: DriveTransfer? = null, headers: Map<String, String> = emptyMap(),
        readHeaders: ((HttpURLConnection) -> T)? = null): T {
        val connection = openConnection(URL(url))
        try {
            connection.requestMethod = method
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.useCaches=false
            connection.instanceFollowRedirects = false
            headers.forEach(connection::setRequestProperty)
            ifMatch?.let { connection.setRequestProperty("If-Match",it) }
            // HttpURLConnection has no PATCH; Google APIs accept the method override header.
            override?.let { connection.setRequestProperty("X-HTTP-Method-Override", it) }
            if (body != null || writeBody != null) {
                connection.doOutput = true
                contentType?.let { connection.setRequestProperty("Content-Type", it) }
                val size = body?.size?.toLong() ?: requireNotNull(bodySize)
                connection.setFixedLengthStreamingMode(size)
                val count = if (transfer == DriveTransfer.UPLOAD) progressCounter(transfer, size) else null
                val raw = connection.outputStream
                val stream = if (count == null) raw else object : OutputStream() {
                    override fun write(value: Int) { raw.write(value); count(1) }
                    override fun write(bytes: ByteArray, offset: Int, length: Int) {
                        raw.write(bytes, offset, length)
                        count(length.toLong())
                    }
                    override fun flush() = raw.flush()
                    override fun close() = raw.close()
                }
                stream.buffered().use { output ->
                    if (body != null) output.write(body) else requireNotNull(writeBody)(output)
                }
            }
            val code = connection.responseCode
            if (code == 401) throw DriveAuthException("Google sign-in expired")
            if (code !in 200..299) {
                val details = connection.errorStream?.bufferedReader()?.use { reader ->
                    val buffer = CharArray(8192)
                    var length = 0
                    while (length < buffer.size) {
                        val count = reader.read(buffer, length, buffer.size - length)
                        if (count <= 0) break
                        length += count
                    }
                    String(buffer, 0, length)
                }.orEmpty()
                val retryAfter = connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull()?.times(1000)
                if (code == 429) throw DriveRateLimited(retryAfter)
                if (code == 403) {
                    val errors = runCatching { JSONObject(details).optJSONObject("error")?.optJSONArray("errors") }.getOrNull()
                    val reasons = if (errors == null) emptyList() else (0 until errors.length()).map { errors.optJSONObject(it)?.optString("reason").orEmpty() }
                    if ("storageQuotaExceeded" in reasons) throw DriveStorageFull()
                    if (reasons.any { it == "userRateLimitExceeded" || it == "rateLimitExceeded" }) throw DriveRateLimited(retryAfter)
                }
                throw DriveHttpException(code, details.take(300))
            }
            if (readHeaders != null) return readHeaders(connection)
            return connection.inputStream.use { raw ->
                val count = if (transfer == DriveTransfer.DOWNLOAD) {
                    progressCounter(transfer, connection.contentLengthLong)
                } else null
                val stream = if (count == null) raw else object : InputStream() {
                    override fun read(): Int = raw.read().also { if (it >= 0) count(1) }
                    override fun read(bytes: ByteArray, offset: Int, length: Int): Int =
                        raw.read(bytes, offset, length).also { count(it.toLong()) }
                    override fun skip(length: Long): Long = raw.skip(length).also(count)
                }
                read(stream)
            }
        } finally { connection.disconnect() }
    }

    private fun json(bytes: ByteArray) = JSONObject(String(bytes, Charsets.UTF_8))
    private fun query(q: String) = URLEncoder.encode(q, "UTF-8")

    /** Id of the first file matching [q] (Drive query syntax), or null. */
    private fun find(q: String): String? {
        val result = json(request("GET", "$api/files?q=${query("$q and trashed=false")}&fields=files(id,modifiedTime)&pageSize=1"))
        val files = result.optJSONArray("files") ?: return null
        return if (files.length() == 0) null else files.getJSONObject(0).getString("id")
    }

    /** The app's folder in My Drive, created on first use. If two tablets created one at once, both use the oldest. */
    fun folder(): String {
        val condition = "name='OpenNote' and mimeType='application/vnd.google-apps.folder'"
        oldestId(condition)?.let { return it }
        val created = json(request("POST", "$api/files?fields=id", JSONObject()
            .put("name", "OpenNote").put("mimeType", "application/vnd.google-apps.folder").toString().toByteArray(),
            "application/json; charset=UTF-8")).getString("id")
        return oldestId(condition) ?: created
    }

    /** Like [oldest], for files whose version is not needed (folders). */
    private fun oldestId(condition: String): String? {
        val filter = query("$condition and trashed=false")
        val fields = query("nextPageToken,files(id,createdTime)")
        var page = ""
        do {
            val result = json(request("GET", "$api/files?q=$filter&fields=$fields&orderBy=createdTime$page"))
            val files = result.getJSONArray("files")
            val first = (0 until files.length()).map(files::getJSONObject)
                .minWithOrNull(compareBy({ it.optString("createdTime") }, { it.getString("id") }))
            if (first != null) return first.getString("id")
            page = result.optString("nextPageToken").takeIf { it.isNotEmpty() }?.let { "&pageToken=${query(it)}" }.orEmpty()
        } while (page.isNotEmpty())
        return null
    }

    override fun findLibrary(): CloudFile? = oldest("name='$libraryName' and mimeType='$LIBRARY_MIME'")

    private fun currentLibraryFile(id: String): CloudFile {
        val metadata = json(request("GET", "$api/files/$id?fields=version,trashed"))
        if (metadata.getBoolean("trashed")) throw CloudVersionChanged()
        return CloudFile(id, metadata.getString("version").toLong())
    }

    private fun oldest(condition: String): CloudFile? {
        val filter = query("$condition and trashed=false")
        val fields = query("nextPageToken,files(id,version,createdTime)")
        var page = ""
        do {
            val result = json(request("GET", "$api/files?q=$filter&fields=$fields&orderBy=createdTime$page"))
            val files = result.getJSONArray("files")
            // If two devices created the library at first setup, both look up the same copy.
            val first = (0 until files.length()).map(files::getJSONObject)
                .minWithOrNull(compareBy({ it.getString("createdTime") }, { it.getString("id") }))
            if (first != null) return CloudFile(first.getString("id"), first.getString("version").toLong())
            page = result.optString("nextPageToken").takeIf { it.isNotEmpty() }?.let { "&pageToken=${query(it)}" }.orEmpty()
        } while (page.isNotEmpty())
        return null
    }

    private fun localKeyQuery(libraryId: String): String = "name='OpenNote-local-${localHash(libraryId.toByteArray())}.key' " +
        "and mimeType='application/x-opennote-local-key' and 'me' in owners"

    /** A random per-library key, privately stored in My Drive root (never in a possibly shared folder). */
    internal fun localSyncCredentials(libraryId: String): LocalSyncCredentials {
        var file=oldest(localKeyQuery(libraryId))
        if (file==null) {
            val key=ByteArray(32).also(java.security.SecureRandom()::nextBytes)
            create("OpenNote-local-${localHash(libraryId.toByteArray())}.key","application/x-opennote-local-key","root",key)
            // Concurrent setup on two tablets always selects the same oldest key.
            file=requireNotNull(oldest(localKeyQuery(libraryId)))
        }
        val key=request("GET","$api/files/${file.id}?alt=media",read={ it.localReadBounded(32) })
        require(key.size==32) { "Invalid local sync key" }
        return LocalSyncCredentials(libraryId,key)
    }

    internal fun localSyncKeyFile(libraryId: String): String? = oldest(localKeyQuery(libraryId))?.id

    override fun readLibrary(file: CloudFile): NotebookLibrary = try {
        if (chunkCache != null) onLibraryProgress?.invoke(DriveProgress(DriveTransfer.DOWNLOAD, null))
        fun download(): Result<NotebookLibrary> = request("GET", "$api/files/${file.id}?alt=media",
            read = { input ->
                try {
                    val buffered = input.buffered()
                    buffered.mark(4)
                    val magic = java.io.DataInputStream(buffered).readInt()
                    buffered.reset()
                    if (magic == 0x4F4E4C42) {
                        chunkCache?.apply { scope(file.id);root = file to null }
                        Result.success(NotebookLibraryCodec.read(buffered, notebookProgress(DriveTransfer.DOWNLOAD)))
                    } else {
                        val root = CloudChunkRoot.decode(buffered.localReadBounded(CLOUD_CHUNK_ROOT_MAX))
                        val cache = chunkCache ?: throw IllegalArgumentException("Update OpenNote to read incremental cloud sync")
                        cache.scope(file.id)
                        val library = CloudChunkTransfer(cache, CloudChunkTransfer.DRIVE_PARALLEL_TRANSFERS).receive(root, download = { id, media ->
                            if (!connected()) throw java.util.concurrent.CancellationException()
                            try { objectTransfer { request("GET", "$api/files/$id?alt=media", read = {
                                it.localReadBounded(if (media) LOCAL_MEDIA_MAX else LOCAL_SYNC_MAX_FRAME)
                            }) } } catch (error: DriveHttpException) {
                                if (error.status == 404) throw IOException("A cloud sync object is missing. Keep your local notes and retry.", error)
                                throw error
                            }
                        }, progress = chunkProgress(DriveTransfer.DOWNLOAD), downloadRange = { id, first, last ->
                            if (!connected()) throw java.util.concurrent.CancellationException()
                            val expected = (last - first + 1).toInt()
                            val bytes = try { objectTransfer { request("GET", "$api/files/$id?alt=media", read = {
                                it.localReadBounded(LOCAL_SYNC_MAX_FRAME + CloudChunkTransfer.PACK_MAX_BYTES)
                            }, headers = mapOf("Range" to "bytes=$first-$last")) } } catch (error: DriveHttpException) {
                                if (error.status == 404) throw IOException("A cloud sync object is missing. Keep your local notes and retry.", error)
                                throw error
                            }
                            // A server that ignores Range returns the whole file; take the requested part from it.
                            if (bytes.size == expected) bytes
                            else if (bytes.size > last) bytes.copyOfRange(first.toInt(), last.toInt() + 1)
                            else throw IOException("Google Drive returned an incomplete page pack")
                        })
                        cache.root = file to root
                        Result.success(library)
                    }
                }
                catch (error: IllegalArgumentException) { Result.failure(error) }
                catch (error: java.io.UTFDataFormatException) { Result.failure(error) }
                catch (error: java.io.EOFException) { Result.failure(error) }
                catch (error: org.json.JSONException) { Result.failure(IllegalArgumentException("Invalid cloud sync index", error)) }
            }, transfer = if (chunkCache == null) DriveTransfer.DOWNLOAD else null)
        val first = download()
        // Check metadata even after a decode failure; a changed or removed file is retryable.
        if (currentLibraryFile(file.id) != file) throw CloudVersionChanged()
        if (first.isSuccess) first.getOrThrow().also {
            if (chunkCache != null) onLibraryProgress?.invoke(DriveProgress(DriveTransfer.DOWNLOAD, 100))
        } else {
            val second = download()
            if (currentLibraryFile(file.id) != file) throw CloudVersionChanged()
            second.getOrElse { throw CloudLibraryFormatException(it) }
        }
    } catch (error: DriveHttpException) {
        if (error.status == 404) throw CloudVersionChanged()
        throw error
    }

    private var previewRequests = emptyList<DesktopPreviewRequest>()

    override fun desktopEdits(): List<DesktopEdit> = try {
        // Every Drive check would otherwise list the Windows outbox too; edits there only apply to their exact base.
        val now = System.nanoTime() / 1_000_000
        val checked = desktopInbox.checkedAt
        val outbox = if (checked != null && now - checked in 0 until DESKTOP_CHECK_INTERVAL_MS) desktopInbox.last
            else readDesktopInbox().also { desktopInbox.checkedAt = now;desktopInbox.last = it }
        previewRequests = outbox.previews
        outbox.edits
    } catch (_: IOException) {
        // A missing or temporarily unreachable Windows outbox should not stop tablet sync.
        emptyList()
    } catch (_: org.json.JSONException) {
        emptyList()
    }

    private fun readDesktopInbox(): DesktopOutbox {
        val filter = query("name contains '$DESKTOP_OUTBOX_PREFIX' and mimeType='$DESKTOP_OUTBOX_MIME' and trashed=false")
        val fields = query("nextPageToken,files(id,name,version)")
        val files = mutableListOf<CloudFile>()
        var page = ""
        do {
            val result = json(request("GET", "$api/files?q=$filter&fields=$fields&pageSize=100$page"))
            val entries = result.getJSONArray("files")
            for (index in 0 until entries.length()) {
                val entry = entries.getJSONObject(index)
                if (DESKTOP_OUTBOX_NAME.matches(entry.getString("name")))
                    files += CloudFile(entry.getString("id"), entry.getString("version").toLong())
            }
            page = result.optString("nextPageToken").takeIf(String::isNotEmpty)?.let { "&pageToken=${query(it)}" }.orEmpty()
        } while (page.isNotEmpty())
        return desktopInbox.load(files) { file ->
            try {
                request("GET", "$api/files/${file.id}?alt=media", read = ::readDesktopOutbox)
            } catch (error: DriveHttpException) {
                if (error.status == 404) DesktopOutbox() else throw error
            } catch (_: IllegalArgumentException) { DesktopOutbox() }
            catch (_: java.io.EOFException) { DesktopOutbox() }
        }
    }

    /** Windows asks only for books its editable reader cannot open. The original is untouched. */
    fun publishDesktopPreview(library: NotebookLibrary, connected: () -> Boolean) {
        for (preview in previewRequests) {
            if (preview in desktopInbox.published || !connected()) continue
            val book = library.books.firstOrNull { it.id == preview.id && it.modified == preview.revision }
                ?.takeUnless(library::isNotebookTrashed) ?: continue
            val query = "name='${preview.filename}' and mimeType='$DESKTOP_PREVIEW_MIME'"
            if (find(query) == null) {
                val bytes = renderDesktopPreview(book.notebook, connected)
                if (!connected()) return
                if (find(query) == null) create(preview.filename, DESKTOP_PREVIEW_MIME, folder(), bytes)
            }
            desktopInbox.published += preview
            return
        }
    }

    override fun writeLibrary(expected: CloudFile?, library: NotebookLibrary): CloudFile {
        chunkCache?.let { return writeChunkedLibrary(expected, library, it) }
        val size = encodedSize { writeCloudLibrary(library, it) }.toLong()
        val onBook = notebookProgress(DriveTransfer.UPLOAD)
        return writeLibraryContent(expected, size) { writeCloudLibrary(library, it, onBook = onBook) }
    }

    private fun chunkProgress(transfer: DriveTransfer): (Int, Int) -> Unit = { completed, total ->
        onLibraryProgress?.invoke(DriveProgress(transfer, if (total == 0) 0 else (completed * 95L / total).toInt()))
    }

    /** [missing] Drive files are not reused: the pages and media they held are uploaded again. */
    private fun writeChunkedLibrary(expected: CloudFile?, library: NotebookLibrary, cache: CloudChunkCache,
        missing: Set<String> = emptySet()): CloudFile {
        if (!connected()) throw java.util.concurrent.CancellationException()
        val parent by lazy { folder() }
        cache.scope(expected?.id ?: initialCloudUploadScope(parent))
        cache.expireJournal(System.currentTimeMillis())
        cache.forget(missing)
        val previous = if (expected == null) null else if (cache.root?.first == expected) cache.root!!.second
            else request("GET", "$api/files/${expected.id}?alt=media", read = { input ->
                val buffered = input.buffered()
                buffered.mark(4)
                val magic = java.io.DataInputStream(buffered).readInt()
                buffered.reset()
                if (magic == 0x4F4E4C42) null else CloudChunkRoot.decode(buffered.localReadBounded(CLOUD_CHUNK_ROOT_MAX))
            }).also {
                if (currentLibraryFile(expected.id) != expected) throw CloudVersionChanged()
                cache.root = expected to it
            }
        val backup = if (expected != null && previous == null) {
            // Drive makes the safety copy on its servers; the old library is never re-uploaded.
            cache.legacyBackup?.takeIf { it.first == expected }?.second ?: json(request("POST", "$api/files/${expected.id}/copy?fields=id",
                JSONObject().put("name", "OpenNote-library-before-incremental-${expected.version}.onlb")
                    .toString().toByteArray(), "application/json; charset=UTF-8")).getString("id").also {
                        cache.legacyBackup = expected to it;cache.persistUploads()
                    }
        } else previous?.legacyBackup
        val root = CloudChunkTransfer(cache, CloudChunkTransfer.DRIVE_PARALLEL_TRANSFERS, packPages = true).prepare(library, previous?.without(missing), backup, upload = { hash, media, bytes ->
            if (!connected()) throw java.util.concurrent.CancellationException()
            objectTransfer { create("OpenNote-${if (media) "media" else "page"}-$hash.onchunk", LIBRARY_MIME, parent, bytes) }
        }, progress = chunkProgress(DriveTransfer.UPLOAD))
        val bytes = root.encode()
        if (!connected()) throw java.util.concurrent.CancellationException()
        val file = writeLibraryContent(expected, bytes.size.toLong(), transfer = null) { it.write(bytes) }
        cache.scope(file.id)
        cache.root = file to root
        cache.published()
        onLibraryProgress?.invoke(DriveProgress(DriveTransfer.UPLOAD, 100))
        return file
    }

    private fun writeLibraryContent(expected: CloudFile?, size: Long, transfer: DriveTransfer? = DriveTransfer.UPLOAD,
        writeContent: (OutputStream) -> Unit): CloudFile {
        return try {
            if (expected == null) {
                val parent = folder()
                if (findLibrary() != null) throw CloudVersionChanged()
                val file = createFile(libraryName, LIBRARY_MIME, parent, size, "id,version",
                    transfer = transfer, writeContent = writeContent)
                val created = CloudFile(file.getString("id"), file.getString("version").toLong())
                // Concurrent first setup can create two files. Retry against the canonical one
                // before reporting success or distributing a private Wi-Fi key for the loser.
                val canonical = findLibrary()
                if (canonical != null && canonical.id != created.id) {
                    runCatching { trashFile(created.id) }
                    throw CloudVersionChanged()
                }
                created
            } else {
                val id = expected.id
                // v3 doesn't return the file's ETag. v2 exposes it explicitly and accepts an
                // If-Match media update, closing the race between checking and uploading.
                val latest = json(request("GET", "https://www.googleapis.com/drive/v2/files/$id?fields=version,etag,labels(trashed)"))
                val etag=latest.optString("etag").takeIf { it.isNotBlank() }
                    ?: throw IOException("Drive did not return a safe update token")
                lastWriteWasConditional=true
                if (latest.getJSONObject("labels").optBoolean("trashed") || latest.getString("version").toLong() != expected.version) {
                    throw CloudVersionChanged()
                }
                beforeLibraryUpload?.invoke()
                val endpoint = "https://www.googleapis.com/upload/drive/v2/files/$id"
                val updated = if (size > SIMPLE_UPLOAD_MAX) resumableUpload("PUT", endpoint, "version",
                    LIBRARY_MIME, size, ifMatch = etag, transfer = transfer, writeContent = writeContent)
                else json(request("PUT", "$endpoint?uploadType=media&fields=version",
                    contentType=LIBRARY_MIME,ifMatch=etag,read=InputStream::readBytes,
                    bodySize=size,writeBody=writeContent, transfer = transfer))
                CloudFile(id, updated.getString("version").toLong())
            }
        } catch (error: DriveHttpException) {
            if (error.status in listOf(404, 409, 412)) throw CloudVersionChanged()
            throw error
        }
    }

    private data class CloudObject(val id: String, val created: Long)

    /** Every page, pack and media object OpenNote created, wherever it is (a second OpenNote folder included). */
    private fun listCloudObjects(): List<CloudObject> {
        val filter = query("mimeType='$LIBRARY_MIME' and trashed=false")
        val fields = query("nextPageToken,files(id,name,createdTime)")
        val objects = mutableListOf<CloudObject>()
        var page = ""
        do {
            if (!connected()) throw java.util.concurrent.CancellationException()
            val result = json(objectTransfer { request("GET", "$api/files?q=$filter&fields=$fields&pageSize=1000$page") })
            val files = result.getJSONArray("files")
            for (index in 0 until files.length()) {
                val entry = files.getJSONObject(index)
                if (CLOUD_OBJECT_NAME.matches(entry.optString("name")))
                    objects += CloudObject(entry.getString("id"), java.time.Instant.parse(entry.getString("createdTime")).toEpochMilli())
            }
            page = result.optString("nextPageToken").takeIf(String::isNotEmpty)?.let { "&pageToken=${query(it)}" }.orEmpty()
        } while (page.isNotEmpty())
        return objects
    }

    /** True when Drive no longer serves [id]: deleted, or moved to the trash by hand. */
    private fun objectGone(id: String): Boolean = try {
        json(objectTransfer { request("GET", "$api/files/$id?fields=id,trashed") }).optBoolean("trashed")
    } catch (error: DriveHttpException) {
        if (error.status == 404) true else throw error
    }

    /**
     * Upkeep after a successful sync, while the root this client published or read is still the live one:
     * 1. Objects the root needs but Drive no longer serves (removed by hand) are uploaded again from [library],
     *    which holds that root's content, and a repaired root is published conditionally.
     * 2. Otherwise objects the root no longer references move to the Drive trash (recoverable for 30 days).
     *    Only objects created more than [CLOUD_OBJECT_GRACE_MS] before the root was published are touched, measured
     *    by Drive's clock: newer ones can belong to another tablet's unpublished upload.
     * Returns the number of objects moved to the trash, or null when this client does not know the live root yet.
     */
    internal fun maintainCloudObjects(library: NotebookLibrary): Int? {
        val cache = chunkCache ?: return null
        val (file, root) = cache.root ?: return null
        if (root == null) return null
        val metadata = json(request("GET", "$api/files/${file.id}?fields=version,trashed,modifiedTime"))
        if (metadata.getBoolean("trashed") || metadata.getString("version").toLong() != file.version) return null
        val published = java.time.Instant.parse(metadata.getString("modifiedTime")).toEpochMilli()
        val objects = listCloudObjects()
        val referenced = root.referencedObjects()
        val listed = objects.mapTo(HashSet()) { it.id }
        // A just-created object can be missing from a listing for a moment; ask for each one directly.
        val missing = (referenced - listed).filterTo(HashSet()) { id ->
            if (!connected()) throw java.util.concurrent.CancellationException()
            objectGone(id)
        }
        if (missing.isNotEmpty()) {
            writeChunkedLibrary(file, library, cache, missing)
            return 0
        }
        val keep = referenced + cache.uploadedPages.values.map(::cloudObjectFileId) + cache.uploadedMedia.values
        val cutoff = published - CLOUD_OBJECT_GRACE_MS
        var trashed = 0
        for (entry in objects) {
            if (trashed >= MAX_TRASHED_PER_RUN) break
            if (entry.id in keep || entry.created >= cutoff) continue
            if (!connected()) throw java.util.concurrent.CancellationException()
            try { objectTransfer { trashFile(entry.id) };trashed++ } catch (error: DriveHttpException) {
                if (error.status != 404) throw error
            }
        }
        return trashed
    }

    /** Shared by all transfer threads: when Google rate-limits one request, every thread waits until this time. */
    @Volatile private var pauseUntil = 0L

    /**
     * One sync object transfer with retries. A rate limit, a Google server error or a dropped connection waits
     * (longer each time, and as long as Google asks) and tries again, instead of failing the whole sync.
     * Sign-in, storage-full, missing-object and cancellation errors are not retried.
     */
    private fun <T> objectTransfer(block: () -> T): T {
        var attempt = 0
        while (true) {
            val wait = pauseUntil - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait)
            if (!connected()) throw java.util.concurrent.CancellationException()
            try { return block() } catch (error: IOException) {
                val retryable = error is DriveRateLimited || (error is DriveHttpException && error.status in 500..599) ||
                    error is java.net.SocketException || error is java.net.SocketTimeoutException ||
                    error is java.net.UnknownHostException || error is javax.net.ssl.SSLException
                if (!retryable || ++attempt > OBJECT_RETRIES) throw error
                val backoff = minOf(64_000L, 1_000L shl (attempt - 1)) + (0L..1_000L).random()
                val delay = maxOf(backoff, (error as? DriveRateLimited)?.retryAfterMs ?: 0L)
                if (error is DriveRateLimited) synchronized(this) { pauseUntil = maxOf(pauseUntil, System.currentTimeMillis() + delay) }
                else Thread.sleep(delay)
            }
        }
    }

    fun create(name: String, mime: String, parent: String, content: ByteArray): String =
        createFile(name, mime, parent, content, "id").getString("id")

    /** Recoverable cleanup for temporary exports and isolated integration-test files. */
    internal fun trashFile(id: String) {
        request("POST","$api/files/$id",JSONObject().put("trashed",true).toString().toByteArray(),
            "application/json; charset=UTF-8",override="PATCH")
    }

    private fun createFile(name: String, mime: String, parent: String, content: ByteArray, fields: String): JSONObject {
        return createFile(name, mime, parent, content.size.toLong(), fields) { it.write(content) }
    }

    private fun createFile(name: String, mime: String, parent: String, size: Long, fields: String, transfer: DriveTransfer? = null,
        writeContent: (OutputStream) -> Unit): JSONObject {
        val boundary = "opennote-" + System.nanoTime()
        val metadata = JSONObject().put("name", name).put("parents", org.json.JSONArray().put(parent)).toString()
        if (size > SIMPLE_UPLOAD_MAX) return resumableUpload("POST", "$upload/files", fields, mime, size,
            metadata = JSONObject(metadata).put("mimeType", mime).toString().toByteArray(), transfer = transfer,
            writeContent = writeContent)
        val header = ("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n" +
            "--$boundary\r\nContent-Type: $mime\r\n\r\n").toByteArray()
        val footer = "\r\n--$boundary--\r\n".toByteArray()
        return json(request("POST", "$upload/files?uploadType=multipart&fields=$fields",
            contentType="multipart/related; boundary=$boundary",read=InputStream::readBytes,
            bodySize=header.size+size+footer.size, transfer = transfer, writeBody={ output ->
                output.write(header);writeContent(output);output.write(footer)
            }))
    }

    private fun resumableUpload(method: String, endpoint: String, fields: String, mime: String, size: Long,
        metadata: ByteArray = "{}".toByteArray(), ifMatch: String? = null, transfer: DriveTransfer? = null,
        writeContent: (OutputStream) -> Unit): JSONObject {
        val location: String = request(method, "$endpoint?uploadType=resumable&fields=$fields",
            body = metadata, contentType = "application/json; charset=UTF-8", read = { error("Expected upload session headers") },
            ifMatch = ifMatch, headers = mapOf("X-Upload-Content-Type" to mime, "X-Upload-Content-Length" to size.toString()),
            readHeaders = { it.getHeaderField("Location") ?: throw IOException("Drive did not return an upload session") })
        val session = URL(location)
        if (session.protocol != "https" || session.host != "www.googleapis.com" || session.userInfo != null ||
            session.port !in listOf(-1, 443)) throw IOException("Invalid Drive upload session")
        if (ifMatch != null) {
            val id = endpoint.substringAfterLast('/')
            val current = json(request("GET", "https://www.googleapis.com/drive/v2/files/$id?fields=etag,labels(trashed)"))
            if (current.optString("etag") != ifMatch || current.getJSONObject("labels").optBoolean("trashed"))
                throw CloudVersionChanged()
        }
        // A single PUT streams the known-length body. If interrupted, normal sync re-reads
        // the current revision and starts a new conditional session before sending again.
        return json(request("PUT", session.toString(), contentType = mime, read = InputStream::readBytes,
            ifMatch = ifMatch, bodySize = size, writeBody = writeContent, transfer = transfer))
    }

    /** Lets anyone with the link view the file and returns that link. */
    fun shareWithLink(id: String): String {
        setLinkSharing(id, true)
        return json(request("GET", "$api/files/$id?fields=webViewLink")).getString("webViewLink")
    }

    /**
     * Turns "anyone with the link can view" on or off ("Share with everyone"). When it is off the
     * link only opens for the owner.
     */
    fun setLinkSharing(id: String, on: Boolean) {
        if (on) {
            request("POST", "$api/files/$id/permissions?fields=id", JSONObject().put("role", "reader").put("type", "anyone")
                .toString().toByteArray(), "application/json; charset=UTF-8")
            return
        }
        val permissions = json(request("GET", "$api/files/$id/permissions?fields=permissions(id,type)")).optJSONArray("permissions")
            ?: return
        for (i in 0 until permissions.length()) {
            val permission = permissions.getJSONObject(i)
            if (permission.optString("type") == "anyone") request("DELETE", "$api/files/$id/permissions/${permission.getString("id")}")
        }
    }

    private companion object {
        /** Tries per sync object before the sync attempt fails (about four minutes of waiting at most). */
        const val OBJECT_RETRIES = 6
        val DESKTOP_OUTBOX_NAME = Regex("OpenNote-windows-[0-9a-f]{32}\\.onwx")
        const val LIBRARY_NAME = "OpenNote-library.onlb"
        const val LIBRARY_MIME = "application/octet-stream"
        const val SIMPLE_UPLOAD_MAX = 5_000_000L
        /** Sync objects are named after the SHA-256 of their content (see [writeChunkedLibrary]). */
        val CLOUD_OBJECT_NAME = Regex("OpenNote-(page|media)-[0-9a-f]{64}\\.onchunk")
        /** Requests per maintenance run stay bounded; the rest wait for the next run. */
        const val MAX_TRASHED_PER_RUN = 300
        /** A Windows outbox listing at most this often (milliseconds); edits there wait for their exact base. */
        const val DESKTOP_CHECK_INTERVAL_MS = 60_000L
    }
}
