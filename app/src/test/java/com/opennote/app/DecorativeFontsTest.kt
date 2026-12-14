package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class DecorativeFontsTest {
    @Test fun existingOrdinalsArePreservedAndDecorativeFontsAreAppended() {
        assertEquals(listOf("SANS", "SERIF", "MONO", "CONDENSED", "LIGHT", "HANDWRITING", "CASUAL", "SMALL_CAPS", "TYPEWRITER", "MEDIUM"),
            TextFont.entries.take(10).map { it.name })
        assertEquals(listOf(TextFont.CAVEAT, TextFont.DANCING_SCRIPT, TextFont.PACIFICO, TextFont.PATRICK_HAND, TextFont.SHADOWS_INTO_LIGHT),
            TextFont.entries.drop(10))
        assertTrue(TextFont.entries.drop(10).all { it.resId != null })
    }
    @Test fun everyBundledFontHasAnUnmodifiedBinaryAndItsOwnOflLicense() {
        val source = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
        for (name in listOf("caveat", "dancing_script", "pacifico", "patrick_hand", "shadows_into_light")) {
            val font = File(source, "res/font/$name.ttf").readBytes()
            assertTrue(font.size > 10000)
            assertArrayEquals(byteArrayOf(0, 1, 0, 0), font.take(4).toByteArray())
            assertTrue(File(source, "assets/licenses/${name}_OFL.txt").readText().contains("SIL OPEN FONT LICENSE"))
        }
    }
    @Test fun allFontStylesRoundTripAndUndoInCurrentNoteCodec() {
        for (font in TextFont.entries) {
            val original = Ink(objectPoints(0.1f, 0.1f, 0.8f, 0.3f), 0, 28f, InkTool.TEXT, text = "Hücre biology")
            val note = NoteDocument().add(original).replace(mapOf(0 to original.copy(textStyle = TextStyleSpec(font = font, bold = true, italic = true))))
            val bytes = ByteArrayOutputStream().also { NoteCodec.write(note, it) }.toByteArray()
            assertEquals(19, java.io.DataInputStream(ByteArrayInputStream(bytes)).let { it.readInt(); it.readInt() })
            val loaded = NoteCodec.read(ByteArrayInputStream(bytes))
            assertEquals(font, loaded.strokes.single().textStyle.font)
            assertEquals(listOf(original), loaded.undoLast().strokes)
        }
    }
}
