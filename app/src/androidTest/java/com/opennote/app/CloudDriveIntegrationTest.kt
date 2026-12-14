package com.opennote.app

import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Uses one temporary Drive file. Never reads or writes the user's OpenNote library. */
class CloudDriveIntegrationTest {
    @Test fun largeLibraryCreatesAndUpdatesThroughDriveUploadSessions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val authorization = Tasks.await(Identity.getAuthorizationClient(context).authorize(AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file"))).build()), 30, TimeUnit.SECONDS)
        assumeFalse("Existing Drive authorization is required", authorization.hasResolution())
        val client = DriveClient(requireNotNull(authorization.accessToken), libraryName = "OpenNote-large-sync-test-${UUID.randomUUID()}.onlb")
        val random = java.util.Random(42)
        val pages = List(18) {
            val bytes = ByteArray(256 * 1024).also(random::nextBytes)
            val image = java.util.Base64.getEncoder().encodeToString(bytes)
            NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f, InkTool.IMAGE, image = image)),
                undo = emptyList())
        }
        val book = NamedNotebook("large-test", "Large test PDF", Notebook(pages), modified = 1)
        val library = NotebookLibrary(listOf(book), book.id)
        assertTrue(encodedSize { writeCloudLibrary(library, it) } > 5_000_000)
        var created: CloudFile? = null
        try {
            val first = client.writeLibrary(null, library)
            created = first
            val published = retryDrive {
                val visible = client.findLibrary() ?: throw CloudVersionChanged()
                assertEquals(first.id, visible.id)
                assertTrue(client.readLibrary(visible).sameCloudContent(library))
                visible
            }
            val edited = library.metadata(book.id) { it.copy(name = "Updated large test PDF", modified = 2) }
            val updated = retryDrive { client.writeLibrary(published, edited) }
            assertTrue(client.lastWriteWasConditional)
            assertTrue(retryDrive {
                val visible = client.findLibrary() ?: throw CloudVersionChanged()
                assertEquals(updated.id, visible.id)
                if (visible.version <= published.version) throw CloudVersionChanged()
                client.readLibrary(visible)
            }.sameCloudContent(edited))
            assertThrows(CloudVersionChanged::class.java) { client.writeLibrary(published, library) }
        } finally { created?.let { client.trashFile(it.id) } }
    }

    @Test fun twoDriveClientsMergeConcurrentStrokesUsingConditionalUpdates() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val authorization=Tasks.await(Identity.getAuthorizationClient(context).authorize(AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file"))).build()),30,TimeUnit.SECONDS)
        assumeFalse("Existing Drive authorization is required; this test never opens consent",authorization.hasResolution())
        val token=requireNotNull(authorization.accessToken)
        val filename="OpenNote-sync-test-${UUID.randomUUID()}.onlb"
        val a=DriveClient(token,libraryName=filename);val b=DriveClient(token,libraryName=filename)
        fun isolated(client: DriveClient)=object : CloudLibraryStore {
            override fun findLibrary()=client.findLibrary()
            override fun readLibrary(file: CloudFile)=client.readLibrary(file)
            override fun writeLibrary(expected: CloudFile?,library: NotebookLibrary)=client.writeLibrary(expected,library)
        }
        val clientA=isolated(a);val clientB=isolated(b)
        var file: CloudFile?=null
        try {
            val original=NotebookLibrary(listOf(NamedNotebook("isolated-test","Sync test",Notebook(),modified=1)),"isolated-test")
            val first=syncCloudLibrary(clientA,original,emptySet()) { true }
            file=first.file
            val keyA=a.localSyncCredentials(first.file.id)
            val keyB=b.localSyncCredentials(first.file.id)
            assertArrayEquals("The same Drive account must distribute the same private Wi-Fi key",keyA.key,keyB.key)
            assertEquals(keyA.group,keyB.group)
            val second=syncCloudLibrary(clientB,original,emptySet(),first) { true }
            fun edit(text: String,time: Long)=original.copy(books=original.books.map { book ->
                book.copy(modified=time,notebook=Notebook(listOf(book.notebook.page.add(
                    Ink(objectPoints(.1f,.1f,.4f,.2f),0xFF111111.toInt(),24f,InkTool.TEXT,text=text)))))
            })
            var publishedB: CloudSyncResult?=null
            a.beforeLibraryUpload={
                a.beforeLibraryUpload=null
                // Device B writes after A's version check, but before A's upload.
                publishedB=syncCloudLibrary(clientB,edit("Client B",3),emptySet(),second) { true }
            }
            assertThrows(CloudVersionChanged::class.java) {
                syncCloudLibrary(clientA,edit("Client A",2),emptySet(),first) { true }
            }
            assertTrue("Drive must supply an ETag for atomic conditional writes",a.lastWriteWasConditional)
            assertTrue(b.lastWriteWasConditional)
            val observedB = retryDrive { a.readLibrary(requireNotNull(a.findLibrary())) }
            assertEquals(listOf("Client B"), observedB.selected!!.notebook.page.strokes.map { it.text })
            // Drive's listing/version replicas can briefly lag the successful conditional write.
            // Exercise the same bounded retry the view model uses, retaining the original base.
            val published = retryDrive { syncCloudLibrary(clientA, edit("Client A",2), emptySet(), first) { true } }
            assertEquals(setOf("Client A","Client B"),published.library.selected!!.notebook.page.strokes.map { it.text }.toSet())
            val received = retryDrive { syncCloudLibrary(clientB,publishedB!!.library,emptySet(),publishedB) { true } }
            assertEquals(1,received.library.books.size)
            assertEquals(setOf("Client A","Client B"),received.library.selected!!.notebook.page.strokes.map { it.text }.toSet())
        } finally { file?.let { f -> a.localSyncKeyFile(f.id)?.let(a::trashFile);a.trashFile(f.id) } }
    }

    private fun <T> retryDrive(action: () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return action()
            } catch (changed: CloudVersionChanged) {
                if (attempt == 4) throw changed
                android.os.SystemClock.sleep(500L shl attempt)
                attempt++
            }
        }
    }
}
