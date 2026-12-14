package com.opennote.app.reader.speech

/**
 * Finds where a sentence of a rewritten text (Claude's text for listening) came from in the
 * original text, by matching the words the two share, in order (longest common subsequence).
 * Spelled-out units or symbols do not match anything; the words around them do.
 */
class TextAlignment(rewritten: String, private val original: String) {
    private val a = words(rewritten)
    private val b = words(original)

    /** For each word of the rewritten text, the index of the matching original word, or -1. */
    private val match = IntArray(a.size) { -1 }

    init {
        val n = a.size
        val m = b.size
        if (n > 0 && m > 0 && n.toLong() * m <= 6_000_000L) {
            // lengths[i][j]: longest common subsequence of a[i..] and b[j..].
            val lengths = Array(n + 1) { IntArray(m + 1) }
            for (i in n - 1 downTo 0) {
                for (j in m - 1 downTo 0) {
                    lengths[i][j] = if (a[i].text == b[j].text) lengths[i + 1][j + 1] + 1
                    else maxOf(lengths[i + 1][j], lengths[i][j + 1])
                }
            }
            var i = 0
            var j = 0
            while (i < n && j < m) {
                when {
                    a[i].text == b[j].text -> { match[i] = j; i++; j++ }
                    lengths[i + 1][j] >= lengths[i][j + 1] -> i++
                    else -> j++
                }
            }
        }
    }

    /** The part of the original text that rewritten[start, end) was made from, or null if none of its words match. */
    fun map(start: Int, end: Int): IntRange? {
        var from = Int.MAX_VALUE
        var to = -1
        for (k in a.indices) {
            val w = a[k]
            if (w.end <= start || w.start >= end) continue
            val j = match[k]
            if (j < 0) continue
            from = minOf(from, b[j].start)
            to = maxOf(to, b[j].end)
        }
        return if (to < 0) null else from until to
    }

    private class Word(val text: String, val start: Int, val end: Int)

    private companion object {
        val WORD = Regex("""[\p{L}\p{N}]+""")

        fun words(text: String): List<Word> =
            WORD.findAll(text).map { Word(it.value.lowercase(), it.range.first, it.range.last + 1) }.toList()
    }
}
