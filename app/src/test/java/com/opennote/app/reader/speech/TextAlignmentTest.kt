package com.opennote.app.reader.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextAlignmentTest {
    @Test
    fun findsTheOriginalOfARewrittenSentence() {
        val original = "The DFT+U gap is 3.37 eV at 300 K [12]. Fig. 3(a) shows the bands of ZnO nanoribbons."
        val rewritten = "The D F T plus U gap is 3.37 electron volts at 300 kelvin.\\n\\nFigure 3 a shows the bands of zinc oxide nanoribbons."
            .replace("\\n", "\n")
        val alignment = TextAlignment(rewritten, original)
        val second = rewritten.indexOf("Figure")
        val first = alignment.map(0, second - 2)!!
        assertEquals("The DFT+U gap is 3.37 eV at 300", original.substring(first.first, first.last + 1))
        val next = alignment.map(second, rewritten.length)!!
        assertTrue(original.substring(next.first, next.last + 1), original.substring(next.first, next.last + 1).startsWith("3(a) shows the bands"))
        assertEquals(null, TextAlignment("Nothing alike here.", original).map(0, 5))
    }
}
