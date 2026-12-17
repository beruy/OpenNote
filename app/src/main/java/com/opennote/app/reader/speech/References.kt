package com.opennote.app.reader.speech

/**
 * Leaves reference lists out of reading aloud. A list starts at a "References" (or "Bibliography",
 * "Kaynaklar", …) heading and runs over the following pages until the text is no longer a list
 * of references: an appendix or chapter heading, or a paragraph of ordinary prose such as the
 * first page of the next chapter of a book.
 */
object References {
    private const val NAMES = "references(?: and notes)?|notes and references|bibliography|literature cited|works cited|cited literature|kaynaklar|kaynakça"

    /** The heading alone, perhaps numbered ("7. References") or followed by a colon. */
    private val HEADING = Regex("""^(?:[0-9IVX]+\.?\s+)?(?:$NAMES)\s*:?$""", RegexOption.IGNORE_CASE)

    /** The heading run together with the first reference ("REFERENCES Adorinni, S., …"). */
    private val HEADING_START = Regex("""^(?:[0-9IVX]+\.?\s+)?(?:$NAMES)\s*:?\s+(.+)$""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /** Headings after which the text is read again. */
    private val RESUME = Regex("""^(?:appendix|appendices|supplementary|supporting information|chapter\s+[0-9IVX]+|part\s+[0-9IVX]+)\b""", RegexOption.IGNORE_CASE)

    private val NUMBERED = Regex("""^\s*(?:\[\d{1,4}]|\d{1,4}\.\s+\p{Lu})""")
    private val YEAR = Regex("""\((?:19|20)\d{2}[a-z]?\)|\b(?:19|20)\d{2}[a-z]?[.;,)]""")
    private val INITIAL = Regex("""\b\p{Lu}\.\s?""")
    private val LINK = Regex("""\bdoi\b|https?://""", RegexOption.IGNORE_CASE)
    /** Author–date styles: the year, a full stop, then the quoted title ("… 2022. “An AI-Based …"). */
    private val YEAR_TITLE = Regex("""\b(?:19|20)\d{2}[a-z]?\.\s*[“"]""")

    /** Whether [paragraph] reads like one or more entries of a reference list. */
    fun looksLikeReference(paragraph: String): Boolean {
        val text = paragraph.trim()
        if (text.isEmpty()) return false
        if (NUMBERED.containsMatchIn(text) && (YEAR.containsMatchIn(text) || INITIAL.findAll(text).count() >= 2)) return true
        val years = YEAR.findAll(text).count()
        val initials = INITIAL.findAll(text).count()
        // Lists of authors are full of commas; ordinary sentences have about one every 60 letters.
        val commas = text.count { it == ',' } * 100f / text.length
        return years >= 1 && (initials >= 2 || LINK.containsMatchIn(text) || YEAR_TITLE.containsMatchIn(text) || commas >= 3.5f)
    }

    /** Whether [text] (a page) begins with what reads like entries of a reference list. */
    fun continuesList(text: String): Boolean =
        text.split('\n').map { it.trim() }.firstOrNull { it.length >= 40 }?.let(::looksLikeReference) ?: false

    /**
     * Whether page [index] begins inside a reference list, for reading that starts on it without the
     * pages before it having been read. Only a page that begins like a reference list is checked: the
     * pages before it, given by [speechOf] (null where there is none), are looked at back to the one
     * where the list began, at most [limit] pages.
     */
    inline fun startsInside(index: Int, limit: Int = 30, speechOf: (Int) -> String?): Boolean {
        if (!continuesList(speechOf(index) ?: return false)) return false
        val before = ArrayList<String>()
        var k = index - 1
        while (k >= 0 && index - k <= limit) {
            val text = speechOf(k) ?: break
            before.add(0, text)
            // A page that begins with ordinary text, or has the heading, is where to start from.
            if (!continuesList(text) || text.split('\n').any { isHeading(it) }) break
            k--
        }
        var inside = false
        for (text in before) inside = blank(text, inside).second
        return inside
    }

    /** Ordinary writing: long enough, and without the names and years that fill a reference list. */
    private fun isProse(paragraph: String): Boolean {
        val text = paragraph.trim()
        return text.length >= 150 && !looksLikeReference(text) && INITIAL.findAll(text).count() <= 2
    }

    fun isHeading(paragraph: String): Boolean {
        val text = paragraph.trim()
        if (HEADING.matches(text)) return true
        val rest = HEADING_START.matchEntire(text)?.groupValues?.get(1) ?: return false
        // "References" followed by the first entry, never a sentence that only starts with the word.
        return text.substringBefore(' ').all { !it.isLetter() || it.isUpperCase() } || looksLikeReference(rest)
    }

    /**
     * The page text with its reference list blanked out (spaces of the same length, so positions on
     * the page do not move), and whether the page ends inside a reference list. [inside]: the page
     * before ended inside one. Paragraphs are separated by '\n'.
     */
    fun blank(text: String, inside: Boolean): Pair<String, Boolean> {
        val paragraphs = text.split('\n')
        val keep = BooleanArray(paragraphs.size) { true }
        var within = inside
        for ((i, paragraph) in paragraphs.withIndex()) {
            if (!within) {
                if (isHeading(paragraph)) {
                    within = true
                    keep[i] = false
                }
                continue
            }
            val text = paragraph.trim()
            if (RESUME.containsMatchIn(text) && text.length <= 120 || isProse(text)) {
                within = false
                // The title and authors just above the new text are read too (not a reference before them).
                var j = i - 1
                while (j >= 0 && !keep[j] && paragraphs[j].isNotBlank() && !looksLikeReference(paragraphs[j]) &&
                    !isHeading(paragraphs[j]) && j >= i - 3) {
                    keep[j] = true
                    j--
                }
                continue
            }
            keep[i] = false
        }
        val blanked = paragraphs.withIndex().joinToString("\n") { (i, p) -> if (keep[i]) p else " ".repeat(p.length) }
        return blanked to within
    }

    /**
     * EPUB blocks (index, text) without the reference lists: from a references heading up to the
     * next heading of the same or a higher level (a smaller [levels] number), or an appendix.
     * [levels] gives the level of each heading block (1 for h1 …).
     */
    fun skipBlocks(blocks: List<Pair<Int, String>>, levels: Map<Int, Int>): List<Pair<Int, String>> {
        var skipLevel: Int? = null
        return blocks.filter { (index, text) ->
            val level = levels[index]
            if (level != null) {
                val current = skipLevel
                if (current != null && (level <= current || RESUME.containsMatchIn(text.trim()))) skipLevel = null
                if (skipLevel == null && isHeading(text)) skipLevel = level
            }
            skipLevel == null
        }
    }
}
