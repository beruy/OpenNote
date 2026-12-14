package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class ReadingTextTest {
    @Test fun turkishAndEnglishAreToldApart() {
        assertEquals("tr-TR", detectReadingLanguage("Kuvvet, kütle ile ivmenin çarpımına eşittir.", "en-US"))
        assertEquals("tr-TR", detectReadingLanguage("Bu bir deney ve sonuçlar tabloda verilmiştir.", "en-US"))
        assertEquals("en-US", detectReadingLanguage("The force is equal to the product of mass and acceleration.", "tr-TR"))
        assertEquals("en-US", detectReadingLanguage("Conservation of energy in a closed system", "tr-TR"))
        assertEquals("tr-TR", detectReadingLanguage("F = 12 N", "tr-TR"))
        assertEquals("en-US", detectReadingLanguage("Figure 3", "en-US"))
    }

    @Test fun pdfLinesBecomeSentencesWithTheirOwnLanguage() {
        val text = "Newton'un ikinci yasası kuvvet ile ivme ara-\nsındaki ilişkiyi verir.\nBu yasa çok önemlidir.\n\n" +
            "The second law relates force and acceleration.\nIt is written as F = ma."
        val parts = readingSegments(text, ReadingLanguage.AUTO)
        assertEquals(2, parts.size)
        assertTrue(parts[0].text.startsWith("Newton'un ikinci yasası kuvvet ile ivme arasındaki ilişkiyi verir."))
        assertEquals("tr-TR", parts[0].language)
        assertEquals("The second law relates force and acceleration. It is written as F = ma.", parts[1].text)
        assertEquals("en-US", parts[1].language)
        assertTrue(readingSegments(text, ReadingLanguage.ENGLISH).all { it.language == "en-US" })
        assertTrue(readingSegments("  \n\n ", ReadingLanguage.AUTO).isEmpty())
    }

    @Test fun longTextIsCutIntoShortPartsWithoutLosingWords() {
        val sentence = "Bu cümle sesli okuma için yeterince uzun bir örnek cümledir ve kelimeleri kaybetmeden bölünmelidir"
        val text = List(12) { "$sentence $it." }.joinToString(" ")
        val parts = readingSegments(text, ReadingLanguage.AUTO, limit = 120)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.text.length <= 120 })
        assertEquals(text.split(' ').filter(String::isNotEmpty), parts.flatMap { it.text.split(' ') })
        val long = readingSegments("a".repeat(30) + ", " + "b ".repeat(200), ReadingLanguage.ENGLISH, limit = 100)
        assertTrue(long.all { it.text.length <= 100 })
    }

    @Test fun typedTextBoxesAreReadFromTopToBottom() {
        val lower = Ink(objectPoints(.1f, .6f, .5f, .7f), 0, 20f, InkTool.TEXT, text = "İkinci kutu")
        val upper = Ink(objectPoints(.1f, .2f, .5f, .3f), 0, 20f, InkTool.TEXT, text = "Birinci kutu")
        val pen = Ink(listOf(InkPoint(.1f, .1f), InkPoint(.2f, .2f)), 0, 3f)
        val page = NoteDocument(strokes = listOf(lower, pen, upper), undo = emptyList())
        assertEquals("Birinci kutu\n\nİkinci kutu", page.readingText())
        assertEquals(ReadingLanguage.TURKISH, ReadingLanguage.AUTO.next())
        assertEquals(ReadingLanguage.AUTO, ReadingLanguage.ENGLISH.next())
    }
}
