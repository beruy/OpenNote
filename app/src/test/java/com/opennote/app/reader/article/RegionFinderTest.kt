package com.opennote.app.reader.article

import com.opennote.app.reader.core.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Uses the characters and drawings of a two-column LaTeX page (exported once with pdfplumber):
 * a two-line numbered equation (1), a fraction equation (2), a picture with "Figure 1" below it
 * and a booktabs table with "Table 1" above it.
 */
class RegionFinderTest {
    @Suppress("UNCHECKED_CAST")
    private fun analyzeSample(): PageAnalysis {
        val text = javaClass.classLoader!!.getResource("latex-page.json")!!.readText()
        val json = Json.obj(text)
        val glyphs = (json["glyphs"] as List<Map<String, Any?>>).map {
            Glyph(it["t"] as String, (it["x"] as Double).toFloat(), (it["b"] as Double).toFloat(),
                (it["w"] as Double).toFloat(), (it["s"] as Double).toFloat(), it["f"] as String)
        }
        val graphics = (json["graphics"] as List<List<Double>>).map { Box(it[0].toFloat(), it[1].toFloat(), it[2].toFloat(), it[3].toFloat()) }
        return RegionFinder.analyze(glyphs, graphics, (json["w"] as Double).toFloat(), (json["h"] as Double).toFloat())
    }

    @Test
    fun findsNumberedEquations() {
        val equations = analyzeSample().regions.filter { it.kind == RegionKind.EQUATION }
        assertEquals(listOf("1", "2"), equations.map { it.number })
        // Equation (1) starts with "H =" at the left margin of the column.
        assertTrue(equations[0].box.left < 0.14f)
    }

    @Test
    fun findsFigureAndTableWithCaptions() {
        val regions = analyzeSample().regions
        val figure = regions.single { it.kind == RegionKind.FIGURE }
        val table = regions.single { it.kind == RegionKind.TABLE }
        assertEquals("1", figure.number)
        assertEquals("1", table.number)
        assertTrue(figure.box.height > 0.2f)
        assertTrue(table.box.top > figure.box.bottom - 0.01f)
    }

    /** Glyphs for [text] starting at [x]; letters 0.5 × size wide, spaces 0.3 × size. */
    private fun line(text: String, x: Float, baseline: Float, size: Float = 8f, letterGap: Float = 0f): List<Glyph> {
        val glyphs = ArrayList<Glyph>()
        var at = x
        for (c in text) {
            if (c == ' ') {
                at += size * 0.3f + letterGap
                continue
            }
            glyphs += Glyph(c.toString(), at, baseline, size * 0.5f, size, "Times")
            at += size * 0.5f + letterGap
        }
        return glyphs
    }

    /** An Elsevier first page: title, "Article info" beside the abstract, then two aligned columns. */
    @Test
    fun readsArticleInfoAbstractAndColumnsInOrder() {
        val glyphs = ArrayList<Glyph>()
        glyphs += line("Detection of carcinogenic heavy metals using ZnO nanoribbons: Ab-initio analysis", 40f, 100f, 12f)
        glyphs += line("ARTICLE INFO", 40f, 180f, letterGap = 3f)
        glyphs += line("ABSTRACT", 200f, 180f, letterGap = 3f)
        glyphs += line("Keywords:", 40f, 200f)
        glyphs += line("ZnO nanoribbons", 40f, 210f)
        glyphs += line("Heavy metals", 40f, 220f)
        glyphs += line("The present work investigates the behaviour of ZnO nanoribbons for the detection", 200f, 200f)
        glyphs += line("of heavy metals. Density functional theory along with Green's function is used", 200f, 210f)
        glyphs += line("to analyse the sensing behaviour towards the heavy metal atoms in this work.", 200f, 220f)
        glyphs += line("1. Introduction", 40f, 280f)
        for (i in 0 until 8) {
            glyphs += line("left column line $i of the introduction text here", 40f, 300f + i * 10f)
            glyphs += line("right column line $i of the introduction text", 312f, 300f + i * 10f)
        }
        val text = RegionFinder.analyze(glyphs, emptyList(), 600f, 800f).text
        assertTrue(text, text.contains("ARTICLE INFO"))
        assertTrue(text, text.contains("ABSTRACT"))
        val order = listOf("Detection", "ARTICLE INFO", "Keywords", "Heavy metals", "ABSTRACT", "The present work",
            "the detection of heavy", "1. Introduction", "left column line 0", "left column line 7", "right column line 0")
        val positions = order.map { text.indexOf(it) }
        assertTrue("$positions\n$text", positions.all { it >= 0 } && positions == positions.sorted())

        // The abstract's first sentence is found on its three lines, in the right column.
        val analysis = RegionFinder.analyze(glyphs, emptyList(), 600f, 800f)
        val start = analysis.speech.indexOf("The present work")
        val end = analysis.speech.indexOf("in this work.") + "in this work.".length
        val boxes = analysis.boxesFor(start, end)
        assertEquals(3, boxes.size)
        assertTrue("$boxes", boxes.all { it.left >= 199f / 600f && it.top > 190f / 800f && it.bottom < 225f / 800f })
        assertEquals(200f / 600f, boxes.first().left, 0.002f)
    }

    /** A superscript at the start of a right-column line stays with its word, not with the left column. */
    @Test
    fun keepsSuperscriptWithItsWord() {
        val glyphs = ArrayList<Glyph>()
        for (i in 0 until 6) {
            glyphs += line("left column words on line number $i here", 40f, 500f + i * 10.5f - 3f)
            if (i != 3) glyphs += line("right column text on line $i", 312f, 500f + i * 10.5f)
        }
        glyphs += line("Hg", 312f, 531.5f)
        glyphs += line("2+", 321f, 528.7f, size = 6f)
        glyphs += line("ions using the solvents", 330f, 531.5f)
        val text = RegionFinder.analyze(glyphs, emptyList(), 600f, 800f).text
        assertTrue(text, text.contains("Hg2+ ions"))
    }

    @Test
    fun chapterNumberTwoLinesTallDoesNotMixTheTitleLines() {
        // A book's chapter opening: a 45 pt "2" beside a 24 pt title on two lines, then the authors.
        val glyphs = ArrayList<Glyph>()
        glyphs += line("2", 77.5f, 102f, size = 45f)
        glyphs += line("Introduction to", 112.5f, 86.6f, size = 24f)
        glyphs += line("2D Materials", 112.5f, 117.1f, size = 24f)
        glyphs += line("Roberta Amendola and Amit Acharjee", 112.5f, 154.7f, size = 13f)
        val speech = RegionFinder.analyze(glyphs, emptyList(), 442f, 663f).speech
        assertTrue(speech, speech.startsWith("2 Introduction to 2D Materials"))
        assertTrue(speech, speech.contains("Roberta Amendola"))
    }

    @Test
    fun leavesOutABookRunningHeadButKeepsATitleNearTheTop() {
        val glyphs = ArrayList<Glyph>()
        // A book page: page number and running head at 6 % of the page, then body text.
        glyphs += line("2", 52f, 43f, size = 11f)
        glyphs += line("Machine Learning in 2D Materials Science", 230f, 43f, size = 11f)
        for (k in 0 until 30) glyphs += line("body text of the chapter that goes on for a whole line", 52f, 70f + 12f * k, size = 10f)
        val speech = RegionFinder.analyze(glyphs, emptyList(), 442f, 663f).speech
        assertTrue(speech, !speech.contains("Machine Learning"))
        // An article whose large title starts near the top is still read.
        val article = ArrayList<Glyph>()
        article += line("Kondo physics in nanoribbons", 52f, 50f, size = 18f)
        for (k in 0 until 30) article += line("body text of the article that goes on for a whole line", 52f, 90f + 12f * k, size = 10f)
        val articleSpeech = RegionFinder.analyze(article, emptyList(), 442f, 663f).speech
        assertTrue(articleSpeech, articleSpeech.startsWith("Kondo physics"))
    }

    @Test
    fun leavesOutFigureAndTableCaptionsButNotAParagraphAboutAFigure() {
        val speech = analyzeSample().speech
        assertTrue(speech, !speech.contains("Density of states"))
        assertTrue(speech, !speech.contains("Anderson parameters"))
        // A paragraph that starts with "Figure 2 shows" below a drawing is still read.
        val glyphs = ArrayList<Glyph>()
        for (k in 0 until 10) glyphs += line("body text of the article that goes on for a whole line", 52f, 60f + 12f * k, size = 10f)
        glyphs += line("Figure 2 shows the density of states of the ribbon", 52f, 330f, size = 10f)
        for (k in 1 until 10) glyphs += line("body text of the article that goes on for a whole line", 52f, 330f + 12f * k, size = 10f)
        val drawing = listOf(Box(60f, 200f, 380f, 310f))
        val about = RegionFinder.analyze(glyphs, drawing, 442f, 663f).speech
        assertTrue(about, about.contains("Figure 2 shows the density"))
    }

    @Test
    fun readsLeftColumnBeforeRightColumn() {
        val text = analyzeSample().text
        assertTrue(text.indexOf("Introduction") < text.indexOf("Figure 1"))
        assertTrue(RegionFinder.isMathFont("QWLTPW+CMMI10"))
        assertTrue(!RegionFinder.isMathFont("JRATNC+CMR10"))
    }
}
