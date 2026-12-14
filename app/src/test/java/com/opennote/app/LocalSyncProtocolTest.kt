package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class LocalSyncProtocolTest {
    private fun stroke(text: String)=Ink(objectPoints(.1f,.1f,.3f,.2f),0xFF111111.toInt(),24f,InkTool.TEXT,text=text)
    private fun library()=NotebookLibrary(listOf(NamedNotebook("a","First",Notebook(),modified=1),
        NamedNotebook("b","Second",Notebook(),modified=1)),"a")
    private fun edit(base: NotebookLibrary,text: String,time: Long=2)=base.copy(books=base.books.map { book ->
        if(book.id=="a") book.copy(modified=time,notebook=Notebook(listOf(book.notebook.page.add(stroke(text))))) else book
    })
    @Test fun patchesContainOnlyTheChangedNotebookAndKeepOtherLocalNotesAndNavigation() {
        val base=library();val next=edit(base,"Remote")
        val patch=LocalSyncPatch.between(base,next)
        assertEquals(listOf("a"),patch.next.books.map { it.id })
        val local=base.copy(selectedId="b",books=base.books.map { if(it.id=="b") it.copy(name="Local name",modified=3) else it })
        val merged=patch.applyTo(local)
        assertEquals("b",merged.selectedId);assertEquals("Local name",merged.selected!!.name)
        assertEquals(listOf("Remote"),merged.books.first { it.id=="a" }.notebook.page.strokes.map { it.text })
    }
    @Test fun independentSimultaneousDirectionsConvergeWithoutEchoDuplicates() {
        val base=library();val a=edit(base,"A");val b=edit(base,"B",3)
        val mergedA=LocalSyncPatch.between(base,b).applyTo(a)
        val mergedB=LocalSyncPatch.between(base,a).applyTo(b)
        assertTrue(mergedA.sameCloudContent(mergedB))
        assertEquals(listOf("B"), mergedA.selected!!.notebook.page.undoLast().strokes.map { it.text })
        assertEquals(listOf("A"), mergedB.selected!!.notebook.page.undoLast().strokes.map { it.text })
        val echoed=LocalSyncPatch.between(a,mergedA).applyTo(mergedB)
        assertEquals(2,echoed.books.first { it.id=="a" }.notebook.page.strokes.size)
    }

    @Test fun aDelayedEchoOfAnAddedPageDoesNotCreateARecoveryCopy() {
        val base = library()
        val sent = base.metadata("a") {
            it.copy(modified = 2, notebook = it.notebook.insertPage(1))
        }
        val local = sent.metadata("a") {
            it.copy(modified = 3, notebook = it.notebook.insertPage(2))
        }
        val peer = sent.metadata("b") { it.copy(modified = 4, name = "Peer edit") }
        val echo = LocalSyncPatch.between(base, peer)
        assertEquals(3, echo.applyTo(local).books.size)

        val merged = echo.withoutEchoes(listOf(sent, local)).applyTo(local)
        assertEquals(2, merged.books.size)
        assertEquals(local.selected, merged.selected)
        assertEquals("Peer edit", merged.books.single { it.id == "b" }.name)
        assertEquals(merged, echo.withoutEchoes(listOf(sent, local)).applyTo(merged))

        val independentlyEdited = peer.metadata("a") {
            it.copy(modified = 5, notebook = it.notebook.withPage(it.notebook.page.add(stroke("Peer writing"))))
        }
        val independent = LocalSyncPatch.between(base, independentlyEdited)
        assertEquals(3, independent.withoutEchoes(listOf(sent, local)).applyTo(local).books.size)
    }
    @Test fun authenticatedFramesRejectOtherAccountsTamperingAndTruncation() {
        val credentials=LocalSyncCredentials("private-library",ByteArray(32) { it.toByte() })
        val cipher=LocalSyncCipher(credentials)
        val plain="private notebook contents".toByteArray()
        val frame=cipher.encrypt(plain)
        assertArrayEquals(plain,cipher.decrypt(frame))
        assertFalse(frame.contentEquals(cipher.encrypt(plain)))
        assertThrows(Exception::class.java) { LocalSyncCipher(LocalSyncCredentials("other-library",credentials.key)).decrypt(frame) }
        assertThrows(Exception::class.java) { LocalSyncCipher(LocalSyncCredentials("private-library",ByteArray(32))).decrypt(frame) }
        assertThrows(Exception::class.java) { cipher.decrypt(frame.copyOf(frame.size-1)) }
        val changed=frame.copyOf();changed[changed.lastIndex]=(changed.last().toInt() xor 1).toByte()
        assertThrows(Exception::class.java) { cipher.decrypt(changed) }
    }
    @Test fun eachConnectionDerivesAFreshSymmetricKeySoOldFramesCannotBeReplayed() {
        val key=LocalSyncCredentials("library",ByteArray(32) { 7 })
        val a=ByteArray(32) { 1 };val b=ByteArray(32) { 2 }
        val first=localSessionCredentials(key,"a",a,"b",b)
        val same=localSessionCredentials(key,"b",b,"a",a)
        assertArrayEquals(first.key,same.key)
        val frame=LocalSyncCipher(first).encrypt("data".toByteArray())
        assertArrayEquals("data".toByteArray(),LocalSyncCipher(same).decrypt(frame))
        val different=localSessionCredentials(key,"a",a,"b",ByteArray(32) { 3 })
        assertThrows(Exception::class.java) { LocalSyncCipher(different).decrypt(frame) }
    }
    @Test fun aPictureIsTransmittedOnceThenReferencedAndAlwaysRestoredBeforeApplying() {
        val random=java.util.Random(19)
        val bytes=ByteArray(16000).also(random::nextBytes)
        val encoded=Base64.getEncoder().encodeToString(bytes)
        val original=library()
        val withImage=original.copy(books=original.books.map { book -> if(book.id=="a") book.copy(modified=2,
            notebook=Notebook(listOf(book.notebook.page.add(Ink(objectPoints(.2f,.2f,.5f,.5f),0,3f,InkTool.IMAGE,image=encoded))))) else book })
        val send=LocalSyncMedia();val receive=LocalSyncMedia()
        val first=send.encode(LocalSyncPatch.between(original,withImage))
        val received=receive.decode(first).applyTo(original)
        assertEquals(encoded,received.books.first { it.id=="a" }.notebook.page.strokes.single().image)
        val written=edit(withImage,"New ink",3)
        val second=send.encode(LocalSyncPatch.between(withImage,written))
        assertTrue("Pictures must not be resent for each pen stroke",second.size<first.size/4)
        val updated=receive.decode(second).applyTo(received)
        assertEquals(encoded,updated.books.first { it.id=="a" }.notebook.page.strokes.first().image)
        assertEquals(2,updated.books.first { it.id=="a" }.notebook.page.strokes.size)
        assertThrows(Exception::class.java) { LocalSyncMedia().decode(second) }
    }
    @Test fun corruptCompressedPayloadsAndInvalidSavedKeysAreRejected() {
        assertNull(LocalSyncCredentials.read("bad-data"))
        val credentials=LocalSyncCredentials("library",ByteArray(32) { 6 })
        assertArrayEquals(credentials.key,LocalSyncCredentials.read(credentials.stored())!!.key)
        assertThrows(Exception::class.java) { LocalSyncMedia().decode(byteArrayOf(1,2,3)) }
        assertThrows(Exception::class.java) { ByteArray(100).inputStream().localReadBounded(50) }
    }
    @Test fun aFullMediaWindowAcceptsNewImagesAndResendsEvictedReferences() {
        val sender = LocalSyncMedia()
        val receiver = LocalSyncMedia()
        sender.acceptInventory(receiver.inventory().toList())
        receiver.acceptInventory(sender.inventory().toList())

        val base = library()
        val images = List(5) { index -> ('A' + index).toString().repeat(4 * 1024 * 1024) }
        fun transfer(images: List<String>): Int {
            val next = base.metadata("a") { book ->
                val strokes = images.map { image ->
                    Ink(objectPoints(.1f, .1f, .4f, .4f), 0, 3f, InkTool.IMAGE, image = image)
                }
                book.copy(modified = 2, notebook = book.notebook.withPage(NoteDocument(strokes = strokes)))
            }
            val frame = sender.encode(LocalSyncPatch.between(base, next))
            val received = receiver.decode(frame).applyTo(base)
            assertEquals(images, received.selected!!.notebook.page.strokes.map { it.image })
            return frame.size
        }

        transfer(images)
        val evicted = transfer(listOf(images.first()))
        val cached = transfer(listOf(images.first()))
        assertTrue("The evicted image must be resent once", evicted > cached * 4)
        transfer(listOf("QUJD"))
    }

    @Test fun existingPicturesAreNotResentWhenTabletsReconnect() {
        val bytes=ByteArray(200000).also(java.util.Random(21)::nextBytes)
        val image=Base64.getEncoder().encodeToString(bytes)
        val original=library().let { value -> value.copy(books=value.books.map { book ->
            if(book.id=="a") book.copy(notebook=Notebook(listOf(book.notebook.page.add(
                Ink(objectPoints(.1f,.1f,.4f,.4f),0,3f,InkTool.IMAGE,image=image))))) else book
        }) }
        val sender=LocalSyncMedia(original);val receiver=LocalSyncMedia(original)
        sender.acceptInventory(receiver.inventory().toList())
        receiver.acceptInventory(sender.inventory().toList())
        val next=edit(original,"First pen stroke")
        val encoded=sender.encode(LocalSyncPatch.between(original,next))
        assertTrue("Existing pictures must not block the first edit after reconnect",encoded.size<4000)
        val decoded=receiver.decode(encoded).applyTo(original)
        assertEquals(image,decoded.books.first { it.id=="a" }.notebook.page.strokes.first().image)
        assertEquals("First pen stroke",decoded.books.first { it.id=="a" }.notebook.page.strokes.last().text)
        assertThrows(Exception::class.java) { sender.acceptInventory(listOf("invalid-hash")) }
    }
    @Test fun permanentDeletionTombstonesAreAppliedWithoutResurrection() {
        val original=library()
        val removed=original.copy(books=original.books.filter { it.id!="a" },selectedId="b",deletedBookIds=setOf("a"))
        val patch=LocalSyncPatch.between(original,removed)
        assertEquals(listOf("b"),patch.applyTo(original).books.map { it.id })
        // An offline edit to the deleted notebook survives as a separate notebook; the deleted ID stays deleted.
        val result=patch.applyTo(edit(original,"Offline edit"))
        assertTrue("a" in result.deletedBookIds);assertTrue(result.books.none { it.id=="a" })
        val kept=result.books.single { it.id!="b" }
        assertEquals("First (recovered)",kept.name)
        assertEquals(listOf("Offline edit"),kept.notebook.page.strokes.map { it.text })
        assertEquals(result,patch.applyTo(result))
    }

    @Test fun installedInventoryIsBoundedAndLeavesRoomForIncomingDefinitions() {
        val base = library()
        val points = objectPoints(.1f, .1f, .4f, .4f)
        val media = List(2100) { index ->
            val image = Base64.getEncoder().encodeToString(index.toString().toByteArray())
            Ink(points, 0, 3f, InkTool.IMAGE, image = image)
        }
        val large = base.metadata("a") { book ->
            book.copy(notebook = Notebook(media.chunked(700).map { NoteDocument(strokes = it, undo = emptyList()) }))
        }
        val receiver = LocalSyncMedia(large)
        val advertised = receiver.inventory() + LOCAL_PULL_CAPABILITY
        assertEquals(LOCAL_SYNC_MAX_MEDIA_ENTRIES, advertised.size)
        assertEquals(LOCAL_SYNC_MAX_MEDIA_ENTRIES - 1, receiver.inventory().size)
        LocalSyncMedia().acceptInventory(advertised.toList())
        val sender = LocalSyncMedia()
        sender.acceptInventory(receiver.inventory().toList())
        receiver.acceptInventory(sender.inventory().toList())
        val incoming = base.metadata("a") { book ->
            book.copy(modified = 2, notebook = book.notebook.withPage(NoteDocument(strokes = listOf(media.last()))))
        }
        assertEquals(media.last(), receiver.decode(sender.encode(LocalSyncPatch.between(base, incoming)))
            .next.books.single().notebook.page.strokes.single())
    }

    @Test fun pullTransfersMoreThan64MiBAndRequestsOnlyMissingMediaAfterReconnect() {
        val folder = java.nio.file.Files.createTempDirectory("opennote-wifi-pull").toFile()
        try {
            val images = List(18) { index -> ('A' + index).toString().repeat(LOCAL_MEDIA_MAX) }
            val original = library()
            val next = original.metadata("a") { book ->
                val pages = images.map { image ->
                    NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f,
                        InkTool.IMAGE, image = image)), undo = emptyList())
                }
                book.copy(modified = 2, notebook = Notebook(pages))
            }
            val patch = LocalSyncPatch.between(original, next)
            val offer = LocalPullOffer(patch, LocalPageIndex())
            val manifestBytes = offer.manifest.encode()
            assertTrue(manifestBytes.size < 4096)
            val known = LocalPageIndex().scan(listOf(original))
            fun reconnect() = LocalPullReceive(LocalPullManifest.decode(manifestBytes), known, LocalMediaDisk(folder))
            fun transfer(receiver: LocalPullReceive, stopAfter: Int): Int {
                var assets = 0
                while (assets < stopAfter) {
                    val request = receiver.next() ?: break
                    val payload = if (request.media) offer.media(request.hash) else offer.page(request.hash)
                    assertTrue(payload.size < LOCAL_SYNC_MAX_FRAME)
                    receiver.receive(request, payload)
                    if (request.media) assets++
                }
                return assets
            }
            val interrupted = reconnect()
            assertEquals(5, transfer(interrupted, 5))
            assertThrows(IllegalStateException::class.java) { interrupted.patch() }
            val resumed = reconnect()
            assertEquals(13, transfer(resumed, Int.MAX_VALUE))
            assertTrue(next.sameCloudContent(resumed.patch().applyTo(original)))

            val edited = edit(next, "One new stroke", 3)
            val delta = LocalPullOffer(LocalSyncPatch.between(next, edited), LocalPageIndex())
            val receiver = LocalPullReceive(LocalPullManifest.decode(delta.manifest.encode()),
                LocalPageIndex().scan(listOf(next)), LocalMediaDisk(folder))
            val request = receiver.next()!!
            assertFalse(request.media)
            receiver.receive(request, delta.page(request.hash))
            assertNull(receiver.next())
            assertTrue(edited.sameCloudContent(receiver.patch().applyTo(next)))
        } finally {
            folder.deleteRecursively()
        }
    }
}
