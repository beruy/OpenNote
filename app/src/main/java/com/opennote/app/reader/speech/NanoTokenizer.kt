package com.opennote.app.reader.speech

import com.opennote.app.reader.core.Json

/** GPT-2 byte-level BPE used by the Chatterbox Nano English checkpoint. */
internal class NanoTokenizer(json: String) {
    private val model = Json.obj(json)["model"] as Map<*, *>
    private val vocab = model["vocab"] as Map<*, *>
    private val ranks = (model["merges"] as List<*>).mapIndexed { rank, merge ->
        val parts = if (merge is List<*>) merge else (merge as String).split(' ', limit = 2)
        (parts[0] as String to parts[1] as String) to rank
    }.toMap()

    fun encode(text: String): LongArray {
        val ids = mutableListOf<Long>()
        for (part in words.findAll(text)) {
            val pieces = part.value.toByteArray(Charsets.UTF_8).map { alphabet[it.toInt() and 255].toString() }.toMutableList()
            while (pieces.size > 1) {
                val pair = pieces.zipWithNext().minByOrNull { ranks[it] ?: Int.MAX_VALUE } ?: break
                if (pair !in ranks) break
                var i = 0
                while (i < pieces.lastIndex) {
                    if (pieces[i] == pair.first && pieces[i + 1] == pair.second) {
                        pieces[i] += pieces.removeAt(i + 1)
                    }
                    i++
                }
            }
            pieces.mapTo(ids) { (vocab.getValueForToken(it)).toLong() }
        }
        return ids.toLongArray()
    }

    private fun Map<*, *>.getValueForToken(piece: String) =
        this[piece] as? Number ?: error("Missing Chatterbox vocabulary entry: $piece")

    companion object {
        private val words = Regex("""'s|'t|'re|'ve|'m|'ll|'d| ?\p{L}+| ?\p{N}+| ?[^\s\p{L}\p{N}]+|\s+(?!\S)|\s+""")
        private val alphabet = CharArray(256).apply {
            var next = 256
            for (i in indices) this[i] = if (i in 33..126 || i in 161..172 || i in 174..255) i.toChar() else (next++).toChar()
        }
    }
}
