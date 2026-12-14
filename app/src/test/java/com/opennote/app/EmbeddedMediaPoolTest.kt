package com.opennote.app

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class EmbeddedMediaPoolTest {
    @Test fun localRemoteAndBaselineDecodesShareTheSameLargePayload() {
        val image = java.util.Base64.getEncoder().encodeToString(ByteArray(512 * 1024) { it.toByte() })
        val page = NoteDocument(strokes = listOf(Ink(objectPoints(0f,0f,1f,1f),0,1f,InkTool.IMAGE,image=image)),undo=emptyList())
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(page,it) }.toByteArray()
        val local = NoteCodec.read(bytes.inputStream())
        val remote = NoteCodec.read(bytes.inputStream())
        val baseline = NoteCodec.read(bytes.inputStream())
        assertSame(local.strokes.single().image,remote.strokes.single().image)
        assertSame(local.strokes.single().image,baseline.strokes.single().image)
        assertEquals(image,baseline.strokes.single().image)
        assertNotEquals(EmbeddedMediaPool.share("first"),EmbeddedMediaPool.share("second"))
    }
}
