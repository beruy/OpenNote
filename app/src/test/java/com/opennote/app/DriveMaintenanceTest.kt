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

class DriveMaintenanceTest {
    private fun page(text: String) = NoteDocument(strokes = listOf(Ink(objectPoints(.1f, .1f, .4f, .2f), 0, 1f,
        InkTool.TEXT, text = text)), undo = emptyList())
    private fun library(vararg texts: String) =
        NotebookLibrary(listOf(NamedNotebook("book", "Book", Notebook(texts.map(::page)), modified = texts.size.toLong())), "book")

    /** Drive with creation times, the trash and listings: enough for chunked sync and its upkeep. */
    private class FakeDrive(seed: NotebookLibrary) {
        data class Item(val id: String, val name: String, var bytes: ByteArray, var version: Long = 1,
            var created: String = OLD, var trashed: Boolean = false)
        val items = linkedMapOf("root" to Item("root", "OpenNote-library.onlb", cloudLibraryBytes(seed)))
        val root get() = items.getValue("root")
        var rootModified = PUBLISHED
        fun live(id: String) = items[id]?.takeUnless { it.trashed }
        fun open(url: URL): HttpURLConnection = object : HttpURLConnection(url) {
            private val output = ByteArrayOutputStream()
            private var result: Pair<Int, ByteArray>? = null
            override fun getOutputStream() = output
            override fun setFixedLengthStreamingMode(length: Long) {}
            private fun execute(): Pair<Int, ByteArray> = result ?: run {
                val query = URLDecoder.decode(url.query.orEmpty(), "UTF-8")
                val id = url.path.substringAfterLast('/')
                fun json(value: Any) = 200 to value.toString().toByteArray()
                fun listing(entries: List<Item>) = json(JSONObject().put("files", JSONArray(entries.map {
                    JSONObject().put("id", it.id).put("name", it.name).put("version", it.version.toString()).put("createdTime", it.created)
                })))
                val response = when {
                    requestMethod == "GET" && query.contains("alt=media") -> live(id)?.let { 200 to it.bytes } ?: (404 to "{}".toByteArray())
                    requestMethod == "GET" && url.path.contains("/v2/") -> json(JSONObject()
                        .put("version", root.version.toString()).put("etag", "revision-${root.version}")
                        .put("labels", JSONObject().put("trashed", false)))
                    requestMethod == "GET" && query.contains("fields=id,trashed") -> items[id]?.let {
                        json(JSONObject().put("id", it.id).put("trashed", it.trashed))
                    } ?: (404 to "{}".toByteArray())
                    requestMethod == "GET" && id == "root" -> json(JSONObject().put("version", root.version.toString())
                        .put("trashed", false).put("modifiedTime", rootModified))
                    requestMethod == "GET" && query.contains("application/vnd.google-apps.folder") ->
                        json(JSONObject().put("files", JSONArray().put(JSONObject().put("id", "folder"))))
                    requestMethod == "GET" && query.contains("OpenNote-library.onlb") -> listing(listOf(root))
                    requestMethod == "GET" && query.contains("mimeType='application/octet-stream'") ->
                        listing(items.values.filter { !it.trashed })
                    requestMethod == "POST" && getRequestProperty("X-HTTP-Method-Override") == "PATCH" -> {
                        val item = items[id] ?: return@run 404 to "{}".toByteArray()
                        if (JSONObject(output.toString()).optBoolean("trashed")) item.trashed = true
                        json(JSONObject().put("id", id))
                    }
                    requestMethod == "POST" && id == "copy" -> {
                        val copy = Item("backup-${items.size}", "OpenNote-library-before-incremental.onlb", root.bytes)
                        items[copy.id] = copy
                        json(JSONObject().put("id", copy.id))
                    }
                    requestMethod == "POST" && query.contains("uploadType=multipart") -> {
                        val boundary = getRequestProperty("Content-Type").substringAfter("boundary=")
                        val parts = output.toString(Charsets.ISO_8859_1.name()).split("--$boundary")
                        val metadata = JSONObject(parts[1].substringAfter("\r\n\r\n").trim())
                        val bytes = parts[2].substringAfter("\r\n\r\n").removeSuffix("\r\n").toByteArray(Charsets.ISO_8859_1)
                        val item = Item("object-${items.size}", metadata.getString("name"), bytes)
                        items[item.id] = item
                        json(JSONObject().put("id", item.id).put("version", "1"))
                    }
                    requestMethod == "PUT" && id == "root" -> {
                        if (getRequestProperty("If-Match") != "revision-${root.version}") 412 to "{}".toByteArray()
                        else {
                            root.bytes = output.toByteArray();root.version++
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

    private fun referenced(server: FakeDrive) = CloudChunkRoot.decode(server.root.bytes).referencedObjects()

    @Test fun unusedObjectsGoToTheTrashWhileTheLiveRootAndRecentUploadsStayReadable() {
        val directory = Files.createTempDirectory("drive-upkeep").toFile()
        try {
            val first = library("One", "Two", "Three")
            val server = FakeDrive(first)
            val cache = CloudChunkCache(directory.resolve("sender"))
            val client = DriveClient("test", openConnection = server::open, chunkCache = cache)
            val v2 = client.writeLibrary(CloudFile("root", 1), first)
            // Entirely new pages: the first upload's page pack is no longer needed by any page.
            val changed = library("Five", "Six (edited)")
            client.writeLibrary(v2, changed)
            val strayOld = FakeDrive.Item("stray-old", "OpenNote-page-${"b".repeat(64)}.onchunk", ByteArray(3))
            val strayNew = FakeDrive.Item("stray-new", "OpenNote-page-${"c".repeat(64)}.onchunk", ByteArray(3), created = RECENT)
            val unrelated = FakeDrive.Item("unrelated", "Lecture.pdf", ByteArray(3))
            listOf(strayOld, strayNew, unrelated).forEach { server.items[it.id] = it }
            val live = referenced(server)
            val unused = server.items.values.filter {
                it.id !in live && it.id != "root" && it.name.startsWith("OpenNote-page-") && it.created == OLD
            }.map { it.id }.toSet()
            assertTrue("The first upload left objects the edited library no longer needs", unused.size > 1)

            assertEquals(unused.size, client.maintainCloudObjects(changed))
            assertEquals(unused, server.items.values.filter { it.trashed }.map { it.id }.toSet())
            assertFalse(strayNew.trashed);assertFalse(unrelated.trashed)
            assertTrue(server.items.values.filter { it.name.startsWith("OpenNote-library-before") }.none { it.trashed })
            val received = DriveClient("test", openConnection = server::open,
                chunkCache = CloudChunkCache(directory.resolve("receiver"))).readLibrary(CloudFile("root", server.root.version))
            assertTrue(changed.sameCloudContent(received))
        } finally { directory.deleteRecursively() }
    }

    @Test fun nothingIsTrashedWhenAnotherTabletHasPublishedSince() {
        val directory = Files.createTempDirectory("drive-upkeep-race").toFile()
        try {
            val server = FakeDrive(library("One"))
            val client = DriveClient("test", openConnection = server::open, chunkCache = CloudChunkCache(directory))
            val v2 = client.writeLibrary(CloudFile("root", 1), library("One"))
            client.writeLibrary(v2, library("Two", "Three"))
            server.root.version++
            assertNull(client.maintainCloudObjects(library("Two", "Three")))
            assertTrue(server.items.values.none { it.trashed })
        } finally { directory.deleteRecursively() }
    }

    @Test fun objectsRemovedFromDriveByHandAreUploadedAgainFromThisTablet() {
        val directory = Files.createTempDirectory("drive-upkeep-repair").toFile()
        try {
            val notes = library("One", "Two", "Three")
            val server = FakeDrive(notes)
            val client = DriveClient("test", openConnection = server::open, chunkCache = CloudChunkCache(directory.resolve("sender")))
            client.writeLibrary(CloudFile("root", 1), notes)
            val lost = referenced(server).first()
            server.items.getValue(lost).trashed = true
            val before = server.root.version
            assertThrows(java.io.IOException::class.java) {
                DriveClient("test", openConnection = server::open,
                    chunkCache = CloudChunkCache(directory.resolve("broken"))).readLibrary(CloudFile("root", before))
            }
            assertEquals(0, client.maintainCloudObjects(notes))
            assertEquals(before + 1, server.root.version)
            assertTrue(referenced(server).none { server.items.getValue(it).trashed })
            val received = DriveClient("test", openConnection = server::open,
                chunkCache = CloudChunkCache(directory.resolve("receiver"))).readLibrary(CloudFile("root", server.root.version))
            assertTrue(notes.sameCloudContent(received))
        } finally { directory.deleteRecursively() }
    }

    private companion object {
        const val OLD = "2026-01-01T00:00:00Z"
        const val RECENT = "2026-11-19T00:00:00Z"
        const val PUBLISHED = "2026-11-20T00:00:00Z"
    }
}
