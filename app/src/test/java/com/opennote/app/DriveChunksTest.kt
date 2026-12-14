package com.opennote.app

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DriveChunksTest {
    private fun library(): NotebookLibrary {
        val image = java.util.Base64.getEncoder().encodeToString(ByteArray(256 * 1024).also(java.util.Random(72)::nextBytes))
        val page = NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f,
            InkTool.IMAGE, image = image)), undo = emptyList())
        return NotebookLibrary(listOf(NamedNotebook("pdf", "PDF", Notebook(List(40) { page }), modified = 1)), "pdf")
    }

    private class FakeDrive(seed: NotebookLibrary) {
        data class Item(val id: String, val name: String, var bytes: ByteArray, var version: Long = 1)
        val items = linkedMapOf("root" to Item("root", "OpenNote-library.onlb", cloudLibraryBytes(seed)))
        val root get() = items.getValue("root")
        var uploadedBytes = 0L
        var downloadedBytes = 0L
        var backups = 0
        fun open(url: URL): HttpURLConnection = object : HttpURLConnection(url) {
            private val output = ByteArrayOutputStream()
            private var result: Pair<Int, ByteArray>? = null
            override fun getOutputStream() = output
            override fun setFixedLengthStreamingMode(length: Long) {}
            private fun execute(): Pair<Int, ByteArray> = result ?: run {
                val query = URLDecoder.decode(url.query.orEmpty(), "UTF-8")
                val id = url.path.substringAfterLast('/')
                fun json(value: JSONObject) = 200 to value.toString().toByteArray()
                val response = when {
                    requestMethod == "GET" && query.contains("alt=media") -> {
                        val bytes = items.getValue(id).bytes
                        downloadedBytes += bytes.size
                        200 to bytes
                    }
                    requestMethod == "GET" && url.path.contains("/v2/") -> json(JSONObject()
                        .put("version", root.version.toString()).put("etag", "revision-${root.version}")
                        .put("labels", JSONObject().put("trashed", false)))
                    requestMethod == "GET" && id == "root" -> json(JSONObject().put("version", root.version.toString()).put("trashed", false))
                    requestMethod == "GET" && query.contains("application/vnd.google-apps.folder") ->
                        json(JSONObject().put("files", JSONArray().put(JSONObject().put("id", "folder"))))
                    requestMethod == "GET" && query.contains("OpenNote-library.onlb") -> json(JSONObject().put("files", JSONArray().put(
                        JSONObject().put("id", "root").put("version", root.version.toString()).put("createdTime", "2026-01-01"))))
                    requestMethod == "POST" && id == "copy" -> {
                        backups++
                        val copy = Item("backup-$backups", "backup", root.bytes)
                        items[copy.id] = copy
                        json(JSONObject().put("id", copy.id))
                    }
                    requestMethod == "POST" && query.contains("uploadType=multipart") -> {
                        val boundary = getRequestProperty("Content-Type").substringAfter("boundary=")
                        val parts = output.toString(Charsets.ISO_8859_1.name()).split("--$boundary")
                        val metadata = JSONObject(parts[1].substringAfter("\r\n\r\n").trim())
                        val bytes = parts[2].substringAfter("\r\n\r\n").removeSuffix("\r\n").toByteArray(Charsets.ISO_8859_1)
                        val item = Item("object-${items.size}", metadata.getString("name"), bytes)
                        items[item.id] = item;uploadedBytes += bytes.size
                        json(JSONObject().put("id", item.id).put("version", "1"))
                    }
                    requestMethod == "PUT" && id == "root" -> {
                        if (getRequestProperty("If-Match") != "revision-${root.version}") 412 to "{}".toByteArray()
                        else {
                            root.bytes = output.toByteArray();root.version++;uploadedBytes += root.bytes.size
                            json(JSONObject().put("version", root.version.toString()))
                        }
                    }
                    else -> error("Unexpected fake Drive request $requestMethod $url")
                }
                result = response;response
            }
            override fun getResponseCode() = execute().first
            override fun getInputStream() = execute().second.inputStream()
            override fun getErrorStream() = execute().second.inputStream()
            override fun connect() {}
            override fun disconnect() {}
            override fun usingProxy() = false
        }
    }

    @Test fun legacyMigrationKeepsAServerBackupAndSubsequentEditsTransferOnlyChanges() {
        val directory = Files.createTempDirectory("drive-delta").toFile()
        try {
            val seed = library()
            val server = FakeDrive(seed)
            val legacy = server.root.bytes
            val senderCache = CloudChunkCache(directory.resolve("sender"))
            val sender = DriveClient("test", openConnection = server::open, chunkCache = senderCache)
            assertTrue(seed.sameCloudContent(sender.readLibrary(CloudFile("root", 1))))
            val migrated = sender.writeLibrary(CloudFile("root", 1), seed)
            assertEquals(CloudFile("root", 2), migrated)
            assertEquals(1, server.backups)
            assertArrayEquals(legacy, server.items.getValue("backup-1").bytes)
            assertTrue(server.root.bytes.size < 16384)
            assertThrows(CloudLibraryFormatException::class.java) {
                DriveClient("old-reader", openConnection = server::open).readLibrary(migrated)
            }
            assertEquals(migrated.version, server.root.version)
            val changed = seed.metadata("pdf") { it.copy(modified = 2,
                notebook = it.notebook.withPage(it.notebook.page.add(Ink(objectPoints(.1f,.1f,.4f,.2f), 0, 1f,
                    InkTool.TEXT, text = "One new line")))) }
            server.uploadedBytes = 0
            val second = DriveClient("test", openConnection = server::open, chunkCache = senderCache)
                .writeLibrary(migrated, changed)
            assertTrue("Editing a 13 MB PDF must not upload the library or image again", server.uploadedBytes < 16384)
            assertEquals(1, server.backups)
            val receiverCache = CloudChunkCache(directory.resolve("receiver")).apply { installed = seed }
            server.downloadedBytes = 0
            val received = DriveClient("test", openConnection = server::open, chunkCache = receiverCache).readLibrary(second)
            assertTrue(changed.sameCloudContent(received))
            assertTrue("The other tablet already has every unchanged PDF page", server.downloadedBytes < 16384)
        } finally { directory.deleteRecursively() }
    }

    @Test fun aConcurrentPublicationNeverReplacesTheExistingRoot() {
        val directory = Files.createTempDirectory("drive-delta-race").toFile()
        try {
            val seed = library()
            val server = FakeDrive(seed)
            val before = server.root.bytes
            val client = DriveClient("test", openConnection = server::open, chunkCache = CloudChunkCache(directory))
            client.beforeLibraryUpload = { server.root.version++ }
            assertThrows(CloudVersionChanged::class.java) { client.writeLibrary(CloudFile("root", 1), seed) }
            assertArrayEquals(before, server.root.bytes)
        } finally { directory.deleteRecursively() }
    }
}
