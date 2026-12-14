package com.opennote.app.reader.drive

import com.opennote.app.reader.core.Json
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

/** The access token was rejected (expired or revoked); a fresh one is needed. */
class DriveAuthException(message: String) : IOException(message)

class DriveHttpException(val status: Int, message: String) : IOException(message)

data class DriveFile(
    val id: String,
    val name: String,
    val mimeType: String,
    val size: Long?,
    val modifiedTime: String?,
) {
    val isFolder get() = mimeType == FOLDER_MIME
    val isPdf get() = mimeType == "application/pdf" || name.endsWith(".pdf", ignoreCase = true)

    companion object {
        const val FOLDER_MIME = "application/vnd.google-apps.folder"
    }
}

class DrivePage(val files: List<DriveFile>, val nextPageToken: String?)

/**
 * A small Google Drive v3 client over plain HTTPS. It only reads: it lists folders and PDFs and
 * downloads a file. Calls block, so run them off the main thread.
 */
object DriveApi {
    const val READONLY_SCOPE = "https://www.googleapis.com/auth/drive.readonly"
    private const val API = "https://www.googleapis.com/drive/v3"

    private const val BOOK_FILTER =
        "(mimeType = '${DriveFile.FOLDER_MIME}' or mimeType = 'application/pdf')"

    enum class Place { MY_DRIVE, SHARED_WITH_ME }

    /**
     * Lists one folder ([folderId], or the root of [place] when null), or searches all of Drive
     * by name when [search] is not blank.
     */
    fun list(token: String, place: Place, folderId: String?, search: String?, pageToken: String?): DrivePage {
        val conditions = mutableListOf("trashed = false", BOOK_FILTER)
        when {
            !search.isNullOrBlank() -> conditions += "name contains '${escape(search.trim())}'"
            folderId != null -> conditions += "'${escape(folderId)}' in parents"
            place == Place.SHARED_WITH_ME -> conditions += "sharedWithMe = true"
            else -> conditions += "'root' in parents"
        }
        val params = linkedMapOf(
            "q" to conditions.joinToString(" and "),
            "fields" to "nextPageToken,files(id,name,mimeType,size,modifiedTime)",
            "orderBy" to "folder,name_natural",
            "pageSize" to "200",
            "supportsAllDrives" to "true",
            "includeItemsFromAllDrives" to "true",
        )
        if (pageToken != null) params["pageToken"] = pageToken
        val body = String(get(token, "$API/files?" + encode(params)), Charsets.UTF_8)
        val json = Json.obj(body)
        @Suppress("UNCHECKED_CAST")
        val files = (json["files"] as? List<Map<String, Any?>>).orEmpty().map { f ->
            DriveFile(
                id = f["id"] as String,
                name = f["name"] as? String ?: "?",
                mimeType = f["mimeType"] as? String ?: "",
                size = (f["size"] as? String)?.toLongOrNull(),
                modifiedTime = f["modifiedTime"] as? String,
            )
        }
        return DrivePage(files, json["nextPageToken"] as? String)
    }

    /** The content of the most recently changed file called [name] in the user's Drive (not in the bin), or null. */
    fun readNewest(token: String, name: String): ByteArray? {
        val params = linkedMapOf(
            "q" to "name = '${escape(name)}' and trashed = false",
            "fields" to "files(id,modifiedTime)",
            "orderBy" to "modifiedTime desc",
            "pageSize" to "1",
        )
        val json = Json.obj(String(get(token, "$API/files?" + encode(params)), Charsets.UTF_8))
        @Suppress("UNCHECKED_CAST")
        val id = (json["files"] as? List<Map<String, Any?>>)?.firstOrNull()?.get("id") as? String ?: return null
        return get(token, "$API/files/${URLEncoder.encode(id, "UTF-8")}?alt=media")
    }

    /**
     * Downloads a file's content into [destination] (a temporary file; the caller checks it and moves
     * it into place), reporting (bytes so far, total or -1). A failed download leaves no file behind.
     */
    fun download(token: String, fileId: String, destination: File, onProgress: (Long, Long) -> Unit, isCancelled: () -> Boolean) {
        val connection = open(token, "$API/files/${URLEncoder.encode(fileId, "UTF-8")}?alt=media&supportsAllDrives=true")
        try {
            check(connection)
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var lastReport = 0L
                    while (true) {
                        if (isCancelled()) throw InterruptedException("Download cancelled")
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (done - lastReport > 256 * 1024) {
                            onProgress(done, total)
                            lastReport = done
                        }
                    }
                    onProgress(done, total)
                }
            }
        } catch (e: Throwable) {
            destination.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    private fun get(token: String, url: String): ByteArray {
        val connection = open(token, url)
        try {
            check(connection)
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }

    private fun open(token: String, url: String): HttpURLConnection =
        (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("Authorization", "Bearer $token")
        }

    private fun check(connection: HttpURLConnection) {
        val code = connection.responseCode
        if (code == 401) throw DriveAuthException("Google sign-in expired")
        if (code !in 200..299) {
            val details = connection.errorStream?.use { String(it.readBytes(), Charsets.UTF_8) }.orEmpty()
            val message = runCatching {
                @Suppress("UNCHECKED_CAST")
                (Json.obj(details)["error"] as? Map<String, Any?>)?.get("message") as? String
            }.getOrNull()
            throw DriveHttpException(code, message ?: "HTTP $code")
        }
    }

    private fun escape(value: String) = value.replace("\\", "\\\\").replace("'", "\\'")

    private fun encode(params: Map<String, String>) =
        params.entries.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }
}
