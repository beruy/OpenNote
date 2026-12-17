package com.opennote.app.reader.speech

import com.opennote.app.reader.article.ChatTurn
import com.opennote.app.reader.article.ClaudeApi
import com.opennote.app.reader.article.ClaudeException
import com.opennote.app.reader.article.ClaudeModel
import com.opennote.app.reader.core.replaceFile
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Has Claude rewrite a page's text the way a physicist would read it aloud: units, symbols,
 * formulas and abbreviations spoken out, citation marks and stray fragments dropped. Equations
 * stay as "Equation N." markers. Results are kept on disk, so a page is sent only once.
 */
class SpokenScript(
    private val cacheDir: File,
    private val apiKey: () -> String?,
    private val model: String = ClaudeModel.HAIKU.id,
    /** Sends (system prompt, page text) and returns Claude's answer; replaceable in tests. */
    private val ask: (key: String, system: String, text: String) -> String = { key, system, text ->
        ClaudeApi.stream(key, model, system, listOf(ChatTurn(true, text)), maxTokens = 6000) {}
    },
) {
    private val locks = ConcurrentHashMap<String, Any>()

    /** True if the page has been prepared before, so [prepare] returns at once. */
    fun isReady(text: String, pronunciations: Map<String, String>): Boolean =
        file(text, pronunciations).isFile

    /** The page text rewritten for listening. Blocks while Claude answers; call it off the main thread. */
    fun prepare(text: String, pronunciations: Map<String, String>): String {
        if (text.isBlank()) return text
        val file = file(text, pronunciations)
        synchronized(locks.computeIfAbsent(file.name) { Any() }) {
            if (file.isFile) return file.readText()
            val key = apiKey()?.takeIf { it.isNotBlank() } ?: throw ClaudeException("no Claude API key")
            val answer = ask(key, systemPrompt(pronunciations), text).trim()
            if (answer.isEmpty() && text.count { it.isLetter() } > 200) throw ClaudeException("empty answer")
            cacheDir.mkdirs()
            val temp = File(cacheDir, "${file.name}.tmp")
            temp.writeText(answer)
            replaceFile(temp, file)
            return answer
        }
    }

    private fun file(text: String, pronunciations: Map<String, String>): File {
        val digest = MessageDigest.getInstance("SHA-256")
        for (part in listOf(PROMPT_VERSION.toString(), model, pronunciations.toSortedMap().toString(), text)) {
            digest.update(part.toByteArray(Charsets.UTF_8))
            digest.update(0)
        }
        val name = digest.digest().joinToString("") { "%02x".format(it) }.take(40)
        return File(cacheDir, "$name.txt")
    }

    companion object {
        /** Raise when the prompt changes, so earlier results are not reused. */
        const val PROMPT_VERSION = 3

        fun systemPrompt(pronunciations: Map<String, String>): String = buildString {
            append("You prepare the text of one page of a scientific paper or book so that an English text-to-speech voice can read it aloud ")
            append("to an expert listener (a physicist). The text was extracted from a PDF; displayed equations, figures and tables were already removed.\n\n")
            append("Rewrite it as the plain English a physicist would say when reading the page aloud:\n")
            append("- Keep every sentence, the authors' wording and the order. Do not summarize, explain, comment, add or leave out content, except as below.\n")
            append("- Spell out what a voice cannot read: units (3.37 eV -> 3.37 electron volts, 300 K -> 300 kelvin, 5 Å -> 5 angstroms), ")
            append("powers (10^-3 -> ten to the minus three), symbols (≈ -> approximately, ± -> plus or minus, ∝ -> proportional to), ")
            append("Greek letters, variables with subscripts or superscripts (E_b -> E sub b, T_C -> T sub C, Hg2+ -> H g two plus), ")
            append("chemical formulas as chemists say them (ZnO -> zinc oxide where it means the material), ")
            append("abbreviations (Fig. 3(a) -> Figure 3 a, Eq. (2) -> Equation 2, i.e. -> that is, e.g. -> for example, et al. -> et al, vs. -> versus). ")
            append("Acronyms that are spoken letter by letter (DFT, NEGF) are written with spaces between the letters (D F T); acronyms said as words stay as they are.\n")
            append("- Short inline math is read naturally (N_z = 4 -> N sub z equals 4). Markers like \"(Equation 3.)\" stand for displayed equations: ")
            append("write each as its own sentence \"Equation 3.\" and never read the equation itself.\n")
            append("- Remove citation marks ([12], [4-6], (Kim et al., 2019), (Geim and Novoselov 2007; Lee, 2010), superscript reference numbers; ")
            append("in \"Kim et al. (2019) showed\" keep the names and drop the year), footnote marks, journal names with volume and page, ")
            append("abbreviations in parentheses right after the words they stand for (density of states (DOS) -> density of states), ")
            append("copyright lines, DOIs, URLs, e-mail addresses, and stray labels or numbers left over from figures and tables.\n")
            append("- Join words broken by a line-end hyphen and sentences broken by a column or page change.\n")
            append("- Running heads and page numbers at the page margins were already removed, so keep every title that is left, even when it repeats the book's or the chapter's name: ")
            append("chapter and section titles with their numbers (\"2 Introduction to 2D Materials\" -> \"Chapter 2. Introduction to 2D materials.\") and the authors' names under a title.\n")
            append("- Put each heading on its own line, ending with a period. Separate paragraphs with a blank line.\n")
            if (pronunciations.isNotEmpty()) {
                append("- The reader's own pronunciations take precedence; use them exactly:\n")
                pronunciations.entries.sortedBy { it.key.lowercase() }.take(200).forEach { (term, spoken) ->
                    append("  ").append(term).append(" -> ").append(spoken).append('\n')
                }
            }
            append("\nAnswer with the text to be spoken and nothing else: no title, no notes, no quotation marks around it. ")
            append("If nothing on the page should be read, answer with nothing.")
        }
    }
}
