package com.opennote.app.reader.core

/**
 * A very small JSON reader (objects become Map, arrays List, numbers Double), enough for Google's
 * Drive and OAuth answers. Kept here so the Windows app needs no JSON library.
 */
object Json {
    fun parse(text: String): Any? {
        val reader = Reader(text)
        val value = reader.value()
        reader.skipSpace()
        if (!reader.atEnd()) throw IllegalArgumentException("Unexpected text after JSON value")
        return value
    }

    @Suppress("UNCHECKED_CAST")
    fun obj(text: String): Map<String, Any?> = parse(text) as? Map<String, Any?>
        ?: throw IllegalArgumentException("Expected a JSON object")

    fun quote(value: String): String {
        val out = StringBuilder("\"")
        for (c in value) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (c < ' ') out.append(String.format("\\u%04x", c.code)) else out.append(c)
            }
        }
        return out.append('"').toString()
    }

    private class Reader(val s: String) {
        var i = 0

        fun atEnd() = i >= s.length

        fun skipSpace() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun value(): Any? {
            skipSpace()
            if (atEnd()) throw IllegalArgumentException("Unexpected end of JSON")
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> array()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c.isDigit()) number() else throw IllegalArgumentException("Bad JSON at $i")
            }
        }

        private fun literal(word: String, result: Any?): Any? {
            if (!s.startsWith(word, i)) throw IllegalArgumentException("Bad JSON at $i")
            i += word.length
            return result
        }

        private fun number(): Double {
            val start = i
            i++
            while (i < s.length && (s[i].isDigit() || s[i] in ".eE+-")) i++
            return s.substring(start, i).toDouble()
        }

        private fun string(): String {
            i++
            val out = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> {
                        val e = s[i++]
                        when (e) {
                            'n' -> out.append('\n')
                            't' -> out.append('\t')
                            'r' -> out.append('\r')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'u' -> {
                                out.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> out.append(e)
                        }
                    }
                    else -> out.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun array(): List<Any?> {
            i++
            val list = ArrayList<Any?>()
            skipSpace()
            if (i < s.length && s[i] == ']') {
                i++
                return list
            }
            while (true) {
                list += value()
                skipSpace()
                when (s.getOrNull(i++)) {
                    ',' -> continue
                    ']' -> return list
                    else -> throw IllegalArgumentException("Bad JSON array")
                }
            }
        }

        private fun obj(): Map<String, Any?> {
            i++
            val map = LinkedHashMap<String, Any?>()
            skipSpace()
            if (i < s.length && s[i] == '}') {
                i++
                return map
            }
            while (true) {
                skipSpace()
                if (s.getOrNull(i) != '"') throw IllegalArgumentException("Bad JSON object key")
                val key = string()
                skipSpace()
                if (s.getOrNull(i++) != ':') throw IllegalArgumentException("Bad JSON object")
                map[key] = value()
                skipSpace()
                when (s.getOrNull(i++)) {
                    ',' -> continue
                    '}' -> return map
                    else -> throw IllegalArgumentException("Bad JSON object")
                }
            }
        }
    }
}
