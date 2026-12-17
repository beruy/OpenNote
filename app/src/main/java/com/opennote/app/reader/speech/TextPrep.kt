package com.opennote.app.reader.speech

import java.io.File

/**
 * One sentence to read. [text] is what the reader shows; [spoken] is what the voice gets after
 * the physics-aware rewriting. [block] is the EPUB block (or PDF page) and [start]..[end] the
 * sentence's characters in that block's text, for highlighting.
 */
data class SpeechUnit(
    val text: String,
    val spoken: String,
    val block: Int,
    val start: Int,
    val end: Int,
    val pauseAfterMs: Long,
)

/** Splits text into sentences without breaking after "Fig.", "Eq.", "et al.", "e.g.", initials, decimals. */
object SentenceSplitter {
    private val ABBREVIATIONS = setOf(
        "fig", "figs", "eq", "eqs", "ref", "refs", "sec", "secs", "tab", "ch", "chap", "app", "no", "nos", "vol",
        "pp", "p", "al", "e.g", "i.e", "cf", "vs", "approx", "resp", "dr", "mr", "mrs", "ms", "prof", "st", "jr",
        "etc", "ca", "w.r.t", "viz", "eqn", "eqns", "thm", "lem", "def", "phys", "rev", "lett", "j", "appl",
    )

    /** Character ranges of the sentences in [text]. Very long sentences are cut at ";" or ",". */
    fun split(text: String, maxLength: Int = 320): List<IntRange> {
        val ranges = ArrayList<IntRange>()
        var start = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '.' || c == '!' || c == '?' || c == '…') {
                var end = i + 1
                while (end < text.length && text[end] in ".!?…\"'”’)]") end++
                val nextIsBreak = end >= text.length || text[end].isWhitespace()
                if (nextIsBreak && !(c == '.' && isAbbreviation(text, start, i)) && startsNewSentence(text, end)) {
                    addSentence(text, start, end, maxLength, ranges)
                    start = end
                    i = end
                    continue
                }
            }
            i++
        }
        if (start < text.length) addSentence(text, start, text.length, maxLength, ranges)
        return ranges
    }

    private fun startsNewSentence(text: String, from: Int): Boolean {
        var j = from
        while (j < text.length && text[j].isWhitespace()) j++
        if (j >= text.length) return true
        val c = text[j]
        return c.isUpperCase() || c.isDigit() || c in "\"'“‘([" || !c.isLetter()
    }

    private fun isAbbreviation(text: String, sentenceStart: Int, dot: Int): Boolean {
        var j = dot - 1
        while (j >= sentenceStart && (text[j].isLetter() || text[j] == '.')) j--
        val word = text.substring(j + 1, dot).lowercase()
        if (word.isEmpty()) return false
        if (word.length == 1 && word[0].isLetter()) return true // initials: "J. Kondo"
        return word in ABBREVIATIONS
    }

    private fun addSentence(text: String, from: Int, to: Int, maxLength: Int, out: MutableList<IntRange>) {
        var s = from
        while (s < to && text[s].isWhitespace()) s++
        var e = to
        while (e > s && text[e - 1].isWhitespace()) e--
        if (e <= s) return
        if (e - s <= maxLength) {
            out += s until e
            return
        }
        // Cut long sentences at the last ";" or "," before the limit, else at a space.
        var cut = -1
        for (k in (s + maxLength).coerceAtMost(e - 1) downTo s + maxLength / 3) {
            if (text[k] == ';') { cut = k + 1; break }
        }
        if (cut < 0) for (k in (s + maxLength).coerceAtMost(e - 1) downTo s + maxLength / 3) {
            if (text[k] == ',') { cut = k + 1; break }
        }
        if (cut < 0) cut = text.lastIndexOf(' ', s + maxLength).takeIf { it > s } ?: (s + maxLength)
        out += s until cut
        addSentence(text, cut, e, maxLength, out)
    }
}

/**
 * Rewrites a sentence so a voice reads physics text properly: units after numbers, powers of ten,
 * math symbols, Greek letters, common paper abbreviations, citation numbers and acronyms.
 * The user's pronunciation list is applied first and wins over the built-in rules.
 */
class SpeechNormalizer(private val dictionary: Map<String, String> = emptyMap()) {

    fun normalize(input: String): String {
        var s = dropDefinedAbbreviations(plainMathLetters(input))
        for ((term, spoken) in dictionary.entries.sortedByDescending { it.key.length }) {
            if (term.isBlank()) continue
            s = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(term) + "(?![\\p{L}\\p{N}])").replace(s) { spoken }
        }
        // Words the voices say wrongly, spelled as they sound; the user's own list above wins.
        for ((word, spoken) in RESPELLED) {
            s = Regex("(?<![\\p{L}])" + word + "(?![\\p{L}])", RegexOption.IGNORE_CASE).replace(s) { m ->
                if (m.value[0].isUpperCase()) spoken.replaceFirstChar { it.uppercaseChar() } else spoken
            }
        }
        // Citations like [12] or [3, 5–7] are not read.
        s = Regex("""\s*\[\d+(?:\s*[,–-]\s*\d+)*\]""").replace(s, "")
        // Nor author–year citations like (Kim et al., 2019) or (see Geim and Novoselov 2007; Lee, 2010a);
        // in "Kim et al. (2019) showed" only the year goes.
        s = AUTHOR_YEAR_CITATION.replace(s, "")
        s = YEAR_AFTER_NAMES.replace(s, "")
        s = s.replace(Regex("""\(cid:\d+\)"""), " ")
        // Paper abbreviations
        for ((pattern, replacement) in ABBREVIATIONS) s = pattern.replace(s, replacement)
        // Equation (3) -> Equation 3
        s = Regex("""\b(Equations?|Figures?|References?|Tables?|Sections?)\s*\(([A-Za-z]?\d+[a-z]?)\)""").replace(s) { "${it.groupValues[1]} ${it.groupValues[2]}" }
        // Powers of ten: 10⁻³, 10^-3, 10^{-3}, ×10⁻³
        s = Regex("""\s*[×x·]\s*10\s*(?:\^\s*\{?\s*([−\-+]?\d+)\s*\}?|([⁻⁺]?[⁰¹²³⁴⁵⁶⁷⁸⁹]+))""").replace(s) { " times ten to the ${power(it.groupValues[1] + it.groupValues[2])}" }
        s = Regex("""\b10\s*(?:\^\s*\{?\s*([−\-+]?\d+)\s*\}?|([⁻⁺]?[⁰¹²³⁴⁵⁶⁷⁸⁹]+))""").replace(s) { "ten to the ${power(it.groupValues[1] + it.groupValues[2])}" }
        // Units after a number
        s = UNIT_PATTERN.replace(s) { m ->
            val number = m.groupValues[1]
            val unit = UNITS.getValue(m.groupValues[2])
            val singular = number == "1" || number == "1.0"
            "$number ${if (singular) unit.first else unit.second}"
        }
        // Superscript powers on symbols: x² -> x squared
        s = Regex("""([\p{L})\]])²""").replace(s) { "${it.groupValues[1]} squared" }
        s = Regex("""([\p{L})\]])³""").replace(s) { "${it.groupValues[1]} cubed" }
        s = Regex("""([\p{L})\]])([⁻⁺]?[⁰¹²³⁴⁵⁶⁷⁸⁹]+)""").replace(s) { "${it.groupValues[1]} to the ${power(it.groupValues[2])}" }
        // Acronyms with few vowels are spelled out: DFT -> D F T, but NASA stays a word.
        s = Regex("""\b([A-Z]{2,5})\b""").replace(s) { m ->
            val word = m.value
            if (word.count { it in "AEIOU" } <= 1 && word !in KEEP_AS_WORD) word.toCharArray().joinToString(" ") else word
        }
        // Headings in capitals (ABSTRACT, ARTICLE INFO) are read as words, not letter by letter.
        s = Regex("""\b[A-Z]{4,}\b""").replace(s) { m ->
            val word = m.value
            if (word.count { it in "AEIOUY" } >= 2) "${word[0]}${word.substring(1).lowercase()}" else word
        }
        s = Regex("""(?<=[A-Za-z])\+(?=[A-Za-z])""").replace(s, " plus ")
        // Symbols
        for ((symbol, spoken) in SYMBOLS) s = s.replace(symbol, spoken)
        s = Regex("""~\s*(?=\d)""").replace(s, "about ")
        for ((letter, name) in GREEK) s = s.replace(letter, " $name ")
        return s.replace(Regex("""\s{2,}"""), " ").replace(Regex("""\s+([,.;:!?])"""), "$1").trim()
    }

    /**
     * An abbreviation in parentheses right after the words it stands for is not read:
     * "density of states (DOS)" -> "density of states", "van der Waals (vdW)" -> "van der Waals".
     * Other parentheses ("(a)", "(SEM images)", "(MoS2)") stay.
     */
    private fun dropDefinedAbbreviations(text: String): String {
        if ('(' !in text) return text
        return DEFINED_ABBREVIATION.replace(text) { m ->
            val before = text.substring(0, m.range.first).takeLast(160)
            val short = m.groupValues[1]
            if (standsFor(short, before) || isChemicalNamed(short, before)) "" else m.value
        }
    }

    /**
     * Whether [short] is the symbol or formula of the chemical just named in [before]:
     * "molybdenum (Mo)", "tungsten (W)", "molybdenum disulfide (MoS2)", "sodium hydroxide (NaOH)".
     */
    private fun isChemicalNamed(short: String, before: String): Boolean {
        val words = before.trim().split(Regex("""[\s\-–]+""")).takeLast(3).map { word -> word.lowercase().filter { it.isLetter() } }
        ELEMENTS[short]?.let { names -> return words.lastOrNull() in names }
        val parts = FORMULA_PART.findAll(short).toList()
        if (parts.joinToString("") { it.value } != short || parts.size < 2 && parts.none { it.groupValues[2].isNotEmpty() }) return false
        if (parts.any { it.groupValues[1] !in ELEMENTS }) return false
        // The name of a compound has an element in it (molybdenum, sodium) or a chemical ending (disulfide).
        return words.any { word ->
            ELEMENTS.values.any { names -> names.any { word.startsWith(it.take(5)) } } || CHEMICAL_ENDINGS.any { word.endsWith(it) }
        }
    }

    /**
     * Whether [abbreviation] stands for the words just before it ([before]): its letters appear in
     * them in order, the first one starting a word (the Schwartz–Hearst rule). Only short forms with
     * capitals count, so a word in parentheses like "(Continued)" is not taken for one.
     */
    private fun standsFor(abbreviation: String, before: String): Boolean {
        val capitals = abbreviation.count { it.isUpperCase() }
        if (capitals == 0 || capitals == 1 && abbreviation.length > 4) return false
        // A plural: TMDs, FETs.
        val short = (if (abbreviation.length > 2 && abbreviation.endsWith('s') && abbreviation[abbreviation.length - 2].isUpperCase())
            abbreviation.dropLast(1) else abbreviation).filter { it.isLetterOrDigit() }.lowercase()
        if (short.length < 2) return false
        val words = before.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val long = words.takeLast(minOf(short.length + 5, short.length * 2)).joinToString(" ").lowercase()
        var l = long.lastIndex
        for (s in short.indices.reversed()) {
            val c = short[s]
            while (l >= 0 && (long[l] != c || s == 0 && l > 0 && long[l - 1].isLetterOrDigit())) l--
            if (l < 0) return false
            l--
        }
        return true
    }

    /**
     * Mathematical italic and bold letters (𝐸𝑏, 𝑝, ℎ) become plain letters. A short symbol is read
     * letter by letter (𝐸𝑏 -> "E b"); a long one keeps its word (𝐸ℎ𝑒𝑎𝑣𝑦𝑚𝑒𝑡𝑎𝑙 -> "E heavymetal").
     */
    private fun plainMathLetters(text: String): String {
        if (text.none { it.isSurrogate() || it == 'ℎ' }) return text
        val sb = StringBuilder()
        val run = StringBuilder()
        var spaceNext = false
        fun flush() {
            if (run.isEmpty()) return
            val letters = run.toString()
            val spoken = when {
                letters.length <= 3 -> letters.toList().joinToString(" ")
                letters[0].isUpperCase() && letters[1].isLowerCase() -> "${letters[0]} ${letters.substring(1)}"
                else -> letters
            }
            if (sb.isNotEmpty() && sb.last().isLetterOrDigit()) sb.append(' ')
            sb.append(spoken)
            run.setLength(0)
            spaceNext = true
        }
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            val plain = when (cp) {
                in 0x1D400..0x1D7FF -> java.text.Normalizer.normalize(String(Character.toChars(cp)), java.text.Normalizer.Form.NFKC)
                0x210E -> "h"
                else -> null
            }
            if (plain != null && plain.length == 1 && plain[0].isLetter()) {
                run.append(plain)
                continue
            }
            flush()
            val piece = plain ?: String(Character.toChars(cp))
            if (spaceNext && piece.first().isLetterOrDigit()) sb.append(' ')
            spaceNext = false
            sb.append(piece)
        }
        flush()
        return sb.toString()
    }

    private fun power(raw: String): String {
        val plain = raw.map { SUPERSCRIPT_DIGITS[it] ?: it }.joinToString("").replace('−', '-').removePrefix("+")
        return if (plain.startsWith("-")) "minus ${plain.substring(1)}" else plain
    }

    companion object {
        private val SUPERSCRIPT_DIGITS = mapOf(
            '⁰' to '0', '¹' to '1', '²' to '2', '³' to '3', '⁴' to '4', '⁵' to '5', '⁶' to '6',
            '⁷' to '7', '⁸' to '8', '⁹' to '9', '⁻' to '-', '⁺' to '+',
        )

        private val KEEP_AS_WORD = setOf("NASA", "LASER", "RADAR", "SONAR", "CERN")

        /** unit -> (singular, plural) */
        private val UNITS: Map<String, Pair<String, String>> = linkedMapOf(
            "meV" to ("millielectron volt" to "millielectron volts"),
            "keV" to ("kiloelectron volt" to "kiloelectron volts"),
            "MeV" to ("megaelectron volt" to "megaelectron volts"),
            "GeV" to ("gigaelectron volt" to "gigaelectron volts"),
            "TeV" to ("teraelectron volt" to "teraelectron volts"),
            "eV" to ("electron volt" to "electron volts"),
            "Å" to ("angstrom" to "angstroms"),
            "nm" to ("nanometer" to "nanometers"),
            "μm" to ("micrometer" to "micrometers"),
            "µm" to ("micrometer" to "micrometers"),
            "mm" to ("millimeter" to "millimeters"),
            "cm" to ("centimeter" to "centimeters"),
            "cm⁻¹" to ("inverse centimeter" to "inverse centimeters"),
            "cm-1" to ("inverse centimeter" to "inverse centimeters"),
            "km" to ("kilometer" to "kilometers"),
            "mK" to ("millikelvin" to "millikelvin"),
            "K" to ("kelvin" to "kelvin"),
            "mT" to ("millitesla" to "millitesla"),
            "T" to ("tesla" to "tesla"),
            "THz" to ("terahertz" to "terahertz"),
            "GHz" to ("gigahertz" to "gigahertz"),
            "MHz" to ("megahertz" to "megahertz"),
            "kHz" to ("kilohertz" to "kilohertz"),
            "Hz" to ("hertz" to "hertz"),
            "fs" to ("femtosecond" to "femtoseconds"),
            "ps" to ("picosecond" to "picoseconds"),
            "ns" to ("nanosecond" to "nanoseconds"),
            "μs" to ("microsecond" to "microseconds"),
            "ms" to ("millisecond" to "milliseconds"),
            "GPa" to ("gigapascal" to "gigapascals"),
            "μB" to ("Bohr magneton" to "Bohr magnetons"),
            "µB" to ("Bohr magneton" to "Bohr magnetons"),
            "mol" to ("mole" to "moles"),
            "Ry" to ("rydberg" to "rydbergs"),
            "Ha" to ("hartree" to "hartrees"),
            "wt%" to ("weight percent" to "weight percent"),
            "at%" to ("atomic percent" to "atomic percent"),
            "%" to ("percent" to "percent"),
        )

        private val DEFINED_ABBREVIATION = Regex("""\s*\(([A-Za-z][A-Za-z0-9-]{0,9})\)""")
        private val FORMULA_PART = Regex("""([A-Z][a-z]?)(\d*)""")
        private val CHEMICAL_ENDINGS = listOf("ide", "ides", "ate", "ates", "ite", "ites")

        /** Element symbols and their English names. */
        private val ELEMENTS: Map<String, List<String>> = (
            "H hydrogen;He helium;Li lithium;Be beryllium;B boron;C carbon;N nitrogen;O oxygen;F fluorine;Ne neon;" +
                "Na sodium;Mg magnesium;Al aluminum,aluminium;Si silicon;P phosphorus;S sulfur,sulphur;Cl chlorine;Ar argon;" +
                "K potassium;Ca calcium;Sc scandium;Ti titanium;V vanadium;Cr chromium;Mn manganese;Fe iron;Co cobalt;" +
                "Ni nickel;Cu copper;Zn zinc;Ga gallium;Ge germanium;As arsenic;Se selenium;Br bromine;Kr krypton;" +
                "Rb rubidium;Sr strontium;Y yttrium;Zr zirconium;Nb niobium;Mo molybdenum;Tc technetium;Ru ruthenium;" +
                "Rh rhodium;Pd palladium;Ag silver;Cd cadmium;In indium;Sn tin;Sb antimony;Te tellurium;I iodine;Xe xenon;" +
                "Cs cesium,caesium;Ba barium;La lanthanum;Ce cerium;Pr praseodymium;Nd neodymium;Pm promethium;" +
                "Sm samarium;Eu europium;Gd gadolinium;Tb terbium;Dy dysprosium;Ho holmium;Er erbium;Tm thulium;" +
                "Yb ytterbium;Lu lutetium;Hf hafnium;Ta tantalum;W tungsten,wolfram;Re rhenium;Os osmium;Ir iridium;" +
                "Pt platinum;Au gold;Hg mercury;Tl thallium;Pb lead;Bi bismuth;Po polonium;Rn radon;Ra radium;" +
                "Th thorium;U uranium;Pu plutonium"
            ).split(';').associate { entry -> entry.substringBefore(' ') to entry.substringAfter(' ').split(',') }

        /** Words some voices say wrongly, written as they are said. */
        private val RESPELLED = listOf(
            "epitaxy" to "eppi-taxi",
            "epitaxial" to "eppi-taxial",
            "semiconductors" to "semi conductors",
            "semiconductor" to "semi conductor",
            "disulfur" to "die sulfur",
            "disulfides" to "die sulfides",
            "disulfide" to "die sulfide",
        )

        private const val NAME = """\p{Lu}[\p{L}'’-]+"""
        private const val YEAR = """(?:19|20)\d{2}[a-z]?"""
        /** An author: perhaps initials, then one to three capitalized words ("X. Chen", "Van Khai", "Oliva-Leyva"). */
        private const val AUTHOR = """(?:\p{Lu}\.\s*)*$NAME(?:\s+$NAME){0,2}"""
        private const val CITED = """$AUTHOR(?:\s*,\s*$AUTHOR|\s*,?\s+(?:and|&)\s+$AUTHOR)*(?:,?\s+et\s+al\.?)?,?\s+$YEAR(?:\s*,\s*$YEAR)*"""
        private val AUTHOR_YEAR_CITATION = Regex(
            """\s*\((?:(?:e\.g\.|see(?:\s+also)?|cf\.|reviewed\s+in)\s*,?\s*)?$CITED(?:\s*;\s*$CITED)*\)""",
        )
        private val YEAR_AFTER_NAMES = Regex("""(?<=\p{L}|\p{L}\.)\s*\($YEAR\)(?=[\s,.;:])""")

        private val UNIT_PATTERN = Regex(
            """(\d+(?:\.\d+)?)\s?(""" + UNITS.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) } +
                """)(?![\p{L}\p{N}])""",
        )

        private val ABBREVIATIONS: List<Pair<Regex, String>> = listOf(
            Regex("""\bFigs\.""") to "Figures", Regex("""\bFig\.""") to "Figure", Regex("""\bFIG\.""") to "Figure",
            Regex("""\bEqs\.""") to "Equations", Regex("""\bEq\.""") to "Equation", Regex("""\bEqn\.""") to "Equation",
            Regex("""\bRefs\.""") to "References", Regex("""\bRef\.""") to "Reference",
            Regex("""\bSecs?\.""") to "Section", Regex("""\bTab\.""") to "Table", Regex("""\bApp\.""") to "Appendix",
            Regex("""\bet al\.""") to "et al", Regex("""\be\.g\.,?""") to "for example,", Regex("""\bi\.e\.,?""") to "that is,",
            Regex("""\bcf\.""") to "compare", Regex("""\bvs\.""") to "versus", Regex("""\bapprox\.""") to "approximately",
            Regex("""\bresp\.""") to "respectively", Regex("""\bw\.r\.t\.""") to "with respect to", Regex("""\betc\.""") to "et cetera",
        )

        private val SYMBOLS: List<Pair<String, String>> = listOf(
            "±" to " plus or minus ", "∓" to " minus or plus ", "≈" to " approximately ", "≃" to " approximately ",
            "≲" to " less than about ", "≳" to " greater than about ", "≤" to " less than or equal to ", "≥" to " greater than or equal to ",
            "≠" to " not equal to ", "≡" to " is defined as ", "∝" to " proportional to ", "→" to " to ", "⟶" to " to ",
            "∞" to " infinity ", "∂" to " partial ", "∇" to " nabla ", "∫" to " integral ", "∑" to " sum ", "∏" to " product ",
            "√" to " square root of ", "×" to " times ", "°C" to " degrees Celsius", "°" to " degrees ", "ħ" to " h-bar ", "ℏ" to " h-bar ",
            "⟨" to " the expectation value of ", "⟩" to " ", "∼" to " about ", "−" to "-", "Å" to " angstrom ",
            " + " to " plus ", " = " to " equals ",
        )

        private val GREEK: List<Pair<String, String>> = listOf(
            "α" to "alpha", "β" to "beta", "γ" to "gamma", "δ" to "delta", "ε" to "epsilon", "ϵ" to "epsilon", "ζ" to "zeta",
            "η" to "eta", "θ" to "theta", "ϑ" to "theta", "ι" to "iota", "κ" to "kappa", "λ" to "lambda", "μ" to "mu", "µ" to "mu",
            "ν" to "nu", "ξ" to "xi", "π" to "pi", "ρ" to "rho", "σ" to "sigma", "τ" to "tau", "υ" to "upsilon", "φ" to "phi",
            "ϕ" to "phi", "χ" to "chi", "ψ" to "psi", "ω" to "omega", "Γ" to "Gamma", "Δ" to "Delta", "Θ" to "Theta",
            "Λ" to "Lambda", "Ξ" to "Xi", "Π" to "Pi", "Σ" to "Sigma", "Φ" to "Phi", "Ψ" to "Psi", "Ω" to "Omega",
        )
    }
}

/** The user's own pronunciations ("ZnO" -> "zinc oxide"), kept in a small tab-separated file. */
class PronunciationList(dataDir: File) {
    private val file = File(dataDir, "pronunciations.tsv")

    fun load(): Map<String, String> {
        if (!file.isFile) return DEFAULTS
        return file.readLines(Charsets.UTF_8).mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size == 2 && parts[0].isNotBlank()) parts[0] to parts[1] else null
        }.toMap(LinkedHashMap())
    }

    fun save(entries: Map<String, String>) {
        file.writeText(entries.entries.joinToString("\n") { (k, v) ->
            k.replace('\t', ' ').replace('\n', ' ') + "\t" + v.replace('\t', ' ').replace('\n', ' ')
        }, Charsets.UTF_8)
    }

    companion object {
        val DEFAULTS: Map<String, String> = linkedMapOf(
            "ZnO" to "zinc oxide",
            "DFT+U" to "D F T plus U",
            "Kondo" to "Kondo",
        )
    }
}

/** Builds the sentences to read from EPUB text blocks (from [firstBlock] on) or from a PDF page's text. */
object SpeechUnits {
    /** Pause after a piece of a sentence too long to read in one go: as at a comma, not a full stop. */
    const val CUT_PAUSE_MS = 80L

    private fun endsSentence(piece: String) = piece.trimEnd().lastOrNull()?.let { it in ".!?:;…\"'”’)" } ?: true

    /** [maxLength] bounds the source text in a single highlighted playback unit. */
    fun fromBlocks(blocks: List<Pair<Int, String>>, headings: Set<Int>, normalizer: SpeechNormalizer, maxLength: Int = 320): List<SpeechUnit> {
        val units = ArrayList<SpeechUnit>()
        for ((block, text) in blocks) {
            val ranges = SentenceSplitter.split(text, maxLength)
            ranges.forEachIndexed { i, r ->
                val sentence = text.substring(r.first, r.last + 1)
                val spoken = runCatching { normalizer.normalize(sentence) }.getOrDefault(sentence)
                if (spoken.isBlank() || spoken.none { it.isLetterOrDigit() }) return@forEachIndexed
                val pause = when {
                    i < ranges.size - 1 -> if (endsSentence(sentence)) 250L else CUT_PAUSE_MS
                    block in headings -> 700L
                    else -> 550L
                }
                units += SpeechUnit(sentence, spoken, block, r.first, r.last + 1, pause)
            }
        }
        return units
    }

    fun fromPage(page: Int, text: String, normalizer: SpeechNormalizer, maxLength: Int = 320): List<SpeechUnit> {
        val units = ArrayList<SpeechUnit>()
        // start and end are positions in [text], so the sentence can be found on the page.
        var offset = 0
        for (paragraph in text.split('\n')) {
            val ranges = SentenceSplitter.split(paragraph, maxLength)
            ranges.forEachIndexed { i, r ->
                val sentence = paragraph.substring(r.first, r.last + 1)
                val spoken = runCatching { normalizer.normalize(sentence) }.getOrDefault(sentence)
                if (spoken.count { it.isLetter() } < 2) return@forEachIndexed
                val pause = if (i == ranges.size - 1) 500L else if (endsSentence(sentence)) 250L else CUT_PAUSE_MS
                units += SpeechUnit(sentence, spoken, page, offset + r.first, offset + r.last + 1, pause)
            }
            offset += paragraph.length + 1
        }
        return units
    }
}
