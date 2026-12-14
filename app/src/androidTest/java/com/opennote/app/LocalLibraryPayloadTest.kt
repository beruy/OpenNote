package com.opennote.app

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Read-only checks of the actual library; test edits exist only in memory. */
class LocalLibraryPayloadTest {
    @Test fun realNotebookEditsCanBeSentAndDecoded() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val library=requireNotNull(LibraryStore(File(context.filesDir,"library")).read())
        val book=requireNotNull(library.books.maxByOrNull { it.notebook.pages.size })
        val current=library.copy(selectedId=book.id)
        val marker=Ink(objectPoints(.1f,.1f,.3f,.2f),0xFF111111.toInt(),24f,InkTool.TEXT,text="In-memory sync check")
        val edited=current.update(book.notebook.withPage(book.notebook.page.add(marker)))
        val media=LocalSyncMedia(current)
        val receiver=LocalSyncMedia(current)
        media.acceptInventory(receiver.inventory().toList())
        val began=android.os.SystemClock.elapsedRealtime()
        val encoded=media.encode(LocalSyncPatch.between(current,edited))
        val decoded=receiver.decode(encoded).applyTo(current)
        assertTrue("Existing PDF pictures must not be resent for a new stroke",encoded.size<64*1024)
        assertEquals(marker,decoded.selected!!.notebook.page.strokes.last())
        val next=edited.update(edited.selected!!.notebook.withPage(edited.selected!!.notebook.page.add(marker.copy(text="Second check"))))
        val second=media.encode(LocalSyncPatch.between(edited,next))
        instrumentation.sendStatus(0,Bundle().apply { putString("stream","\nReal payload: pages=${book.notebook.pages.size}; initial_bytes=${encoded.size}; next_bytes=${second.size}; elapsed_ms=${android.os.SystemClock.elapsedRealtime()-began}\n") })
    }
}
