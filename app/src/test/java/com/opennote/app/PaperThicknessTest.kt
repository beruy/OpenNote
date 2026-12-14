package com.opennote.app
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

class PaperThicknessTest {
    @Test fun thicknessAndSpacingRoundTripIndependently() {
        val note=NoteDocument(template=PageTemplate.GRID,paperStyle=PaperStyle(spacing=1.7f,lineWidth=2.5f))
        val bytes=ByteArrayOutputStream().also { NoteCodec.write(note,it) }.toByteArray()
        assertEquals(note,NoteCodec.read(ByteArrayInputStream(bytes)))
    }
    @Test fun version16KeepsOriginalThickness() {
        val note=NoteDocument(template=PageTemplate.GRID,paperStyle=PaperStyle(spacing=1.7f))
        val bytes=ByteArrayOutputStream().also { NoteCodec.write(note,it) }.toByteArray()
        // Version 16 has no float after the 34-byte header and paper style.
        val legacy=bytes.take(34).toByteArray()+bytes.drop(38).toByteArray()
        ByteBuffer.wrap(legacy).putInt(4,16)
        assertEquals(note,NoteCodec.read(ByteArrayInputStream(legacy)))
    }
    @Test fun invalidThicknessIsRejected() {
        for (width in listOf(Float.NaN,Float.POSITIVE_INFINITY,0f,4.1f)) {
            assertTrue(runCatching { PaperStyle(lineWidth=width) }.isFailure)
        }
    }
}
