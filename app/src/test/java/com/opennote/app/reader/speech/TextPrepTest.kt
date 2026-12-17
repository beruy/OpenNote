package com.opennote.app.reader.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class TextPrepTest {
    private val normalizer = SpeechNormalizer(PronunciationList.DEFAULTS)

    @Test
    fun splitsSentencesButNotAbbreviations() {
        val text = "In Fig. 3 the gap is 3.37 eV, see Ref. 12 and Kondo et al. for details. The next sentence starts here! J. Kondo agreed."
        val sentences = SentenceSplitter.split(text).map { text.substring(it.first, it.last + 1) }
        assertEquals(
            listOf(
                "In Fig. 3 the gap is 3.37 eV, see Ref. 12 and Kondo et al. for details.",
                "The next sentence starts here!",
                "J. Kondo agreed.",
            ),
            sentences,
        )
    }

    @Test
    fun readsPhysicsNotation() {
        assertEquals(
            "In Figure 3, the D F T plus U gap of 3.37 electron volts at 300 kelvin is about 10 percent larger.",
            normalizer.normalize("In Fig. 3, the DFT+U gap of 3.37 eV at 300 K is ~10% larger [12]."),
        )
        assertEquals("1 electron volt and 5 angstroms", normalizer.normalize("1 eV and 5 Å"))
        assertEquals("a rate of ten to the minus 3 per second", normalizer.normalize("a rate of 10⁻³ per second"))
        assertEquals("2.1 times ten to the 5 hertz", normalizer.normalize("2.1×10^5 Hz"))
        assertEquals("as shown in Equation 2, Delta E plus or minus 2 millielectron volts", normalizer.normalize("as shown in Eq. (2), ΔE ± 2 meV"))
        assertEquals("zinc oxide nanoribbons", normalizer.normalize("ZnO nanoribbons"))
        assertEquals("x squared plus T cubed equals 1", normalizer.normalize("x² + T³ = 1"))
        assertEquals("the S T M tip, for example, Nasa", normalizer.normalize("the STM tip, e.g., NASA"))
        assertEquals("Article Info Keywords: zinc oxide nanoribbons. Abstract", normalizer.normalize("ARTICLE INFO Keywords: ZnO nanoribbons. ABSTRACT"))
        assertEquals("where, E b is the binding energy and p is the number of E heavymetal atoms",
            normalizer.normalize("where, 𝐸𝑏 is the binding energy and 𝑝 is the number of 𝐸ℎ𝑒𝑎𝑣𝑦𝑚𝑒𝑡𝑎𝑙 atoms"))
    }

    @Test
    fun leavesOutAbbreviationsDefinedInParentheses() {
        assertEquals("the density of states is flat", normalizer.normalize("the density of states (DOS) is flat"))
        assertEquals("transition metal dichalcogenides and van der Waals forces",
            normalizer.normalize("transition metal dichalcogenides (TMDs) and van der Waals (vdW) forces"))
        assertEquals("metal-organic chemical vapor deposition.", normalizer.normalize("metal-organic chemical vapor deposition (MOCVD)."))
        assertEquals("panel (a) and the images (S E M images)", normalizer.normalize("panel (a) and the images (SEM images)"))
        assertEquals("Eppi-taxi on a semi conductor", normalizer.normalize("Epitaxy on a semiconductor"))
        assertEquals("molybdenum and tungsten vacancies", normalizer.normalize("molybdenum (Mo) and tungsten (W) vacancies"))
        assertEquals("Molybdenum die sulfide was grown", normalizer.normalize("Molybdenum disulfide (MoS2) was grown"))
        assertEquals("die sulfur vacancies", normalizer.normalize("disulfur vacancies"))
        assertEquals("sample (S1) and panel (B)", normalizer.normalize("sample (S1) and panel (B)"))
    }

    @Test
    fun leavesOutAuthorYearCitations() {
        assertEquals("Graphene was isolated in 2004.", normalizer.normalize("Graphene was isolated in 2004 (Novoselov et al., 2004)."))
        assertEquals("Such stacks are common and stable.",
            normalizer.normalize("Such stacks are common (e.g., Geim and Novoselov 2007; Lee, 2010a) and stable."))
        assertEquals("Kim et al showed that the gap closes.", normalizer.normalize("Kim et al. (2019) showed that the gap closes."))
        assertEquals("The sample (A) was annealed.", normalizer.normalize("The sample (A) was annealed."))
    }

    @Test
    fun trimsTheTailAfterTheLastWord() {
        val rate = 24_000
        val speech = FloatArray(rate / 2) { i -> 0.5f * sin(2 * PI * 220 * i / rate).toFloat() }
        val hiss = FloatArray(rate / 2) { i -> 0.01f * sin(2 * PI * 5000 * i / rate).toFloat() }
        val trimmed = AudioTools.trimAndFade(FloatArray(rate / 10) + speech + hiss, rate)
        // 0.5 s of speech plus at most 30 ms before and 60 ms after it.
        assertTrue(trimmed.size in (rate / 2)..(rate / 2 + rate * 95 / 1000))
        assertEquals(0f, trimmed.last(), 1e-6f)
    }
}
