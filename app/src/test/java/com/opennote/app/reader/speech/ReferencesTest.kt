package com.opennote.app.reader.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReferencesTest {
    private val prose = "Since the discovery of graphene and its unique properties, interest in materials that are a few " +
        "atomic layers thick has been quickly increasing. These sheet-like materials are now known as 2D materials."

    @Test
    fun recognisesHeadingsButNotSentences() {
        assertTrue(References.isHeading("References"))
        assertTrue(References.isHeading("REFERENCES"))
        assertTrue(References.isHeading("7. References"))
        assertTrue(References.isHeading("Kaynakça"))
        assertTrue(References.isHeading("REFERENCES Adorinni, S., Cringoli, M. C., Perathoner, S. (2021). Green approaches."))
        assertFalse(References.isHeading("References to earlier work show that the gap is larger than expected in thin ribbons."))
        assertFalse(References.isHeading(prose))
    }

    @Test
    fun readingThatStartsInTheMiddleOfAReferenceListKnowsItIsInside() {
        val entry = "[21] A.T. Le, S.-Y. Pung, S. Sreekantan, A. Matsuda, Mechanisms of removal, Heliyon 5 (2019) e01440."
        val pages = listOf(prose, "$prose\nREFERENCES\n$entry", "$entry\n$entry", "$entry\n$entry")
        assertFalse(References.startsInside(1) { pages.getOrNull(it) })
        assertTrue(References.startsInside(2) { pages.getOrNull(it) })
        assertTrue(References.startsInside(3) { pages.getOrNull(it) })
        // A page that begins with ordinary text is not looked at further.
        assertFalse(References.startsInside(0) { pages.getOrNull(it) })
        // Text full of initials after ordinary pages, without a heading, is not a reference list.
        assertFalse(References.startsInside(1) { listOf(prose, entry).getOrNull(it) })
    }

    @Test
    fun recognisesReferenceStyles() {
        assertTrue(References.looksLikeReference("[21] A.T. Le, S.-Y. Pung, S. Sreekantan, A. Matsuda, Mechanisms of removal, Heliyon 5 (2019) e01440."))
        assertTrue(References.looksLikeReference("13. Xue, Y., et al., Opening two-dimensional materials for energy conversion. Advanced Energy Materials, 2017. 7(19): pp. 1602684."))
        assertTrue(References.looksLikeReference("Abeyrathna, Dilanga, Md Ashaduzzaman, Milind Malshe, and Parvathi Chundi. 2022. “An AI-Based Approach for Detecting Cells.”"))
        assertFalse(References.looksLikeReference(prose))
        assertFalse(References.looksLikeReference("Though “Learning” is one of the basic tasks, in 1959 it was defined as “a field of study that gives computers the ability.”"))
    }

    @Test
    fun blanksTheListAcrossPagesAndReadsTheNextChapter() {
        val end = "Conclusions\n$prose\nReferences\n[1] A. Smith, B. Jones, Phys. Rev. B 12 (2019) 345.\n[2] C. Doe, D. Roe, Nano Lett. 4 (2020) 1."
        val (first, inside) = References.blank(end, false)
        assertEquals(end.length, first.length)
        assertTrue(first.contains(prose))
        assertFalse(first.contains("References"))
        assertFalse(first.contains("Smith"))
        assertTrue(inside)

        // A page that only continues the list, under the book's running header.
        val (middle, stillInside) = References.blank("Machine Learning in 2D Materials Science\n[3] E. Poe, F. Low, Science 9 (2018) 2.", true)
        assertTrue(middle.isBlank())
        assertTrue(stillInside)

        // The next chapter: its title and authors are read again, with the text.
        val chapter = "3 An Overview of Machine Learning\nDilanga Abeyrathna and Parvathi Chundi\n$prose"
        val (next, after) = References.blank(chapter, true)
        assertEquals(chapter, next)
        assertFalse(after)
    }

    @Test
    fun skipsEpubReferenceSections() {
        val blocks = listOf(0 to "Results", 1 to prose, 2 to "References", 3 to "[1] A. Smith (2019).", 4 to "Appendix A", 5 to "Extra data.")
        val levels = mapOf(0 to 2, 2 to 2, 4 to 3)
        assertEquals(listOf(0, 1, 4, 5), References.skipBlocks(blocks, levels).map { it.first })
        // Without an appendix the list runs to the next heading of the same level.
        val chapter = listOf(0 to "References", 1 to "[1] A. Smith (2019).", 2 to "Notes", 3 to "Read this.")
        assertEquals(listOf(2, 3), References.skipBlocks(chapter, mapOf(0 to 2, 2 to 2)).map { it.first })
    }
}
