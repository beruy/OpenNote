package com.opennote.app

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.PI

/**
 * Physical constants for the calculator (CODATA 2022, physics.nist.gov). Exact SI values are written out; the others
 * are derived from them so they stay consistent.
 */
internal object PhysicalConstants {
    const val SPEED_OF_LIGHT = 299_792_458.0
    const val PLANCK = 6.626_070_15e-34
    const val ELEMENTARY_CHARGE = 1.602_176_634e-19
    const val BOLTZMANN = 1.380_649e-23
    const val AVOGADRO = 6.022_140_76e23
    const val GRAVITATION = 6.674_30e-11
    const val STANDARD_GRAVITY = 9.806_65
    const val VACUUM_PERMITTIVITY = 8.854_187_8188e-12
    const val VACUUM_PERMEABILITY = 1.256_637_061_27e-6
    const val ELECTRON_MASS = 9.109_383_7139e-31
    const val PROTON_MASS = 1.672_621_925_95e-27
    const val NEUTRON_MASS = 1.674_927_500_56e-27
    const val ATOMIC_MASS = 1.660_539_068_92e-27
    const val BOHR_RADIUS = 5.291_772_105_44e-11
    const val REDUCED_PLANCK = PLANCK / (2 * PI)
    const val GAS = AVOGADRO * BOLTZMANN
    const val FARADAY = AVOGADRO * ELEMENTARY_CHARGE
    const val COULOMB = 1 / (4 * PI * VACUUM_PERMITTIVITY)
    val STEFAN_BOLTZMANN = 2 * Math.pow(PI, 5.0) * Math.pow(BOLTZMANN, 4.0) /
        (15 * Math.pow(PLANCK, 3.0) * SPEED_OF_LIGHT * SPEED_OF_LIGHT)
}

/**
 * A scientific calculator for typed expressions: + − × ÷ ^, implicit multiplication (2π, 3(4+1)), factorial, ² ³ ⁻¹,
 * √ and ∛, trigonometric, hyperbolic and logarithmic functions, π, e, physical constants and Ans. Missing closing
 * brackets at the end are added, and a comma is read as a decimal point (Turkish style).
 */
internal object ScientificCalculator {
    private val functions: Map<String, (Double, Boolean) -> Double> = mapOf(
        "sin" to { x, deg -> Math.sin(if (deg) Math.toRadians(x) else x) },
        "cos" to { x, deg -> Math.cos(if (deg) Math.toRadians(x) else x) },
        "tan" to { x, deg -> tangent(if (deg) Math.toRadians(x) else x) },
        "asin" to { x, deg -> Math.asin(x).let { if (deg) Math.toDegrees(it) else it } },
        "acos" to { x, deg -> Math.acos(x).let { if (deg) Math.toDegrees(it) else it } },
        "atan" to { x, deg -> Math.atan(x).let { if (deg) Math.toDegrees(it) else it } },
        "sinh" to { x, _ -> Math.sinh(x) }, "cosh" to { x, _ -> Math.cosh(x) }, "tanh" to { x, _ -> Math.tanh(x) },
        "asinh" to { x, _ -> Math.log(x + Math.sqrt(x * x + 1)) },
        "acosh" to { x, _ -> Math.log(x + Math.sqrt(x * x - 1)) },
        "atanh" to { x, _ -> 0.5 * Math.log((1 + x) / (1 - x)) },
        "ln" to { x, _ -> Math.log(x) }, "log" to { x, _ -> Math.log10(x) },
        "exp" to { x, _ -> Math.exp(x) }, "sqrt" to { x, _ -> Math.sqrt(x) }, "cbrt" to { x, _ -> Math.cbrt(x) },
        "abs" to { x, _ -> Math.abs(x) })

    /** Names usable in expressions; the symbol bar inserts these for constants. */
    val constants: Map<String, Double> = mapOf(
        "π" to PI, "pi" to PI, "e" to Math.E,
        "c" to PhysicalConstants.SPEED_OF_LIGHT, "h" to PhysicalConstants.PLANCK, "ℏ" to PhysicalConstants.REDUCED_PLANCK,
        "qe" to PhysicalConstants.ELEMENTARY_CHARGE, "kB" to PhysicalConstants.BOLTZMANN, "NA" to PhysicalConstants.AVOGADRO,
        "R" to PhysicalConstants.GAS, "F" to PhysicalConstants.FARADAY, "G" to PhysicalConstants.GRAVITATION,
        "g" to PhysicalConstants.STANDARD_GRAVITY, "ε0" to PhysicalConstants.VACUUM_PERMITTIVITY,
        "μ0" to PhysicalConstants.VACUUM_PERMEABILITY, "k" to PhysicalConstants.COULOMB,
        "me" to PhysicalConstants.ELECTRON_MASS, "mp" to PhysicalConstants.PROTON_MASS, "mn" to PhysicalConstants.NEUTRON_MASS,
        "u" to PhysicalConstants.ATOMIC_MASS, "σ" to PhysicalConstants.STEFAN_BOLTZMANN, "a0" to PhysicalConstants.BOHR_RADIUS)

    /** tan at an odd multiple of 90° is undefined rather than a huge number from rounding. */
    private fun tangent(radians: Double): Double {
        val c = Math.cos(radians)
        if (Math.abs(c) < 1e-12) throw IllegalArgumentException("tan is undefined here")
        return Math.sin(radians) / c
    }

    fun evaluate(expression: String, degrees: Boolean = true, ans: Double = 0.0): Double {
        val parser = Parser(tokenize(expression), degrees, ans)
        val value = parser.parse()
        if (value.isNaN()) throw IllegalArgumentException("Not a real number")
        if (value.isInfinite()) throw IllegalArgumentException("The result is too large or divides by zero")
        return value
    }

    /** Ten significant digits; very large or small results as a × 10^n. */
    fun format(value: Double): String {
        if (value == 0.0) return "0"
        val rounded = BigDecimal(value).round(MathContext(10)).stripTrailingZeros()
        val magnitude = Math.abs(value)
        if (magnitude >= 1e10 || magnitude < 1e-6) {
            val exponent = rounded.precision() - rounded.scale() - 1
            val mantissa = rounded.movePointLeft(exponent).stripTrailingZeros().toPlainString()
            return "$mantissa×10^$exponent"
        }
        return rounded.toPlainString()
    }

    /**
     * [value] as degrees (or hours), minutes and seconds, the seconds to two decimals: 12°30′15.5″.
     * It reads back as the same value.
     */
    fun formatSexagesimal(value: Double): String {
        if (!value.isFinite() || Math.abs(value) >= 1e12) return format(value)
        val sign = if (value < 0) "-" else ""
        val total = BigDecimal.valueOf(Math.abs(value)).multiply(BigDecimal(3600)).setScale(2, RoundingMode.HALF_UP)
        val degrees = total.divideToIntegralValue(BigDecimal(3600))
        val rest = total.subtract(degrees.multiply(BigDecimal(3600)))
        val minutes = rest.divideToIntegralValue(BigDecimal(60))
        val seconds = rest.subtract(minutes.multiply(BigDecimal(60))).stripTrailingZeros()
        if (degrees.signum() == 0 && minutes.signum() == 0 && seconds.signum() == 0) return "0°0′0″"
        return "$sign${degrees.toBigInteger()}°${minutes.toBigInteger()}′${seconds.toPlainString()}″"
    }

    private sealed interface Token {
        data class Number(val value: Double) : Token
        data class Name(val name: String) : Token
        data class Symbol(val symbol: Char) : Token
    }

    private val superscripts = mapOf('⁰' to '0', '¹' to '1', '²' to '2', '³' to '3', '⁴' to '4', '⁵' to '5',
        '⁶' to '6', '⁷' to '7', '⁸' to '8', '⁹' to '9', '⁺' to '+', '⁻' to '-')

    private val names: List<String> by lazy { (functions.keys + constants.keys + "Ans").sortedByDescending { it.length } }

    private fun tokenize(text: String): List<Token> {
        val tokens = mutableListOf<Token>()
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                ch.isWhitespace() -> i++
                ch.isDigit() || ch == '.' || ch == ',' -> {
                    val start = i
                    while (i < text.length && (text[i].isDigit() || text[i] == '.' || text[i] == ',')) i++
                    // Scientific entry: 6.6E-34.
                    if (i < text.length && text[i] == 'E') {
                        var j = i + 1
                        if (j < text.length && (text[j] == '-' || text[j] == '+' || text[j] == '−')) j++
                        if (j < text.length && text[j].isDigit()) {
                            while (j < text.length && text[j].isDigit()) j++
                            i = j
                        }
                    }
                    val literal = text.substring(start, i).replace(',', '.').replace('−', '-')
                    tokens += Token.Number(literal.toDoubleOrNull() ?: throw IllegalArgumentException("Invalid number $literal"))
                }
                ch in superscripts -> {
                    // 10⁻³⁴, x², 4⁻¹: a run of superscript digits and signs is an exponent.
                    val start = i
                    while (i < text.length && text[i] in superscripts) i++
                    val exponent = text.substring(start, i).map { superscripts.getValue(it) }.joinToString("")
                    tokens += Token.Symbol('^')
                    tokens += Token.Number(exponent.toDoubleOrNull() ?: throw IllegalArgumentException("Invalid exponent"))
                }
                ch.isLetter() || ch == 'ℏ' -> {
                    val start = i
                    while (i < text.length && (text[i].isLetter() || text[i] == 'ℏ' || text[i].isDigit())) i++
                    tokens += splitNames(text.substring(start, i))
                }
                else -> {
                    val symbol = when (ch) {
                        '−', '-' -> '-'; '+' -> '+'; '×', '·', '*' -> '*'; '÷', '/' -> '/'
                        '^' -> '^'; '(' , '[' -> '('; ')', ']' -> ')'; '!' -> '!'; '√' -> '√'; '∛' -> '∛'
                        '°' -> '°'; '′', '\'' -> '′'; '″', '"' -> '″'
                        else -> throw IllegalArgumentException("Unexpected \"$ch\"")
                    }
                    tokens += Token.Symbol(symbol); i++
                }
            }
        }
        return tokens
    }

    /** "2πr" or "hc" arrive as one run of letters: split it into known names, longest first. */
    private fun splitNames(run: String): List<Token> {
        val result = mutableListOf<Token>()
        var rest = run
        while (rest.isNotEmpty()) {
            val name = names.firstOrNull { rest.startsWith(it) }
            if (name == null) {
                // Digits after a name are a number: "sin30", "2x3".
                val digits = rest.takeWhile(Char::isDigit)
                if (digits.isEmpty()) throw IllegalArgumentException("Unknown name \"${rest.takeWhile { !it.isDigit() }}\"")
                result += Token.Number(digits.toDouble()); rest = rest.drop(digits.length); continue
            }
            result += Token.Name(name); rest = rest.drop(name.length)
        }
        return result
    }

    private class Parser(private val tokens: List<Token>, private val degrees: Boolean, private val ans: Double) {
        private var position = 0
        private fun peek() = tokens.getOrNull(position)
        private fun symbol(ch: Char) = (peek() as? Token.Symbol)?.symbol == ch

        fun parse(): Double {
            if (tokens.isEmpty()) throw IllegalArgumentException("Enter an expression")
            val value = expression()
            if (position < tokens.size) throw IllegalArgumentException("Unexpected \")\"")
            return value
        }

        private fun expression(): Double {
            var value = term()
            while (true) value = when {
                symbol('+') -> { position++; value + term() }
                symbol('-') -> { position++; value - term() }
                else -> return value
            }
        }

        private fun startsFactor(token: Token?) = token is Token.Number || token is Token.Name ||
            token is Token.Symbol && (token.symbol == '(' || token.symbol == '√' || token.symbol == '∛')

        private fun term(): Double {
            var value = unary()
            while (true) value = when {
                symbol('*') -> { position++; value * unary() }
                symbol('/') -> { position++; val divisor = unary(); if (divisor == 0.0) throw IllegalArgumentException("Division by zero"); value / divisor }
                startsFactor(peek()) -> value * power()
                else -> return value
            }
        }

        /** Signs bind looser than powers: -2^2 = -4. */
        private fun unary(): Double = when {
            symbol('-') -> { position++; -unary() }
            symbol('+') -> { position++; unary() }
            else -> power()
        }

        private fun power(): Double {
            val base = postfix()
            if (!symbol('^')) return base
            position++
            return Math.pow(base, unary())
        }

        private fun postfix(): Double {
            var value = primary()
            while (symbol('!')) { position++; value = factorial(value) }
            return value
        }

        private fun primary(): Double {
            val token = peek() ?: throw IllegalArgumentException("The expression is incomplete")
            position++
            return when (token) {
                is Token.Number -> sexagesimal(token.value)
                is Token.Name -> when (val name = token.name) {
                    "Ans" -> ans
                    in constants -> constants.getValue(name)
                    else -> {
                        val function = functions.getValue(name)
                        function(if (symbol('(')) primary() else unary(), degrees)
                    }
                }
                is Token.Symbol -> when (token.symbol) {
                    '(' -> {
                        val value = expression()
                        // A closing bracket may be left out at the end.
                        if (symbol(')')) position++ else if (peek() != null) throw IllegalArgumentException("Missing \")\"")
                        value
                    }
                    '√' -> Math.sqrt(postfix())
                    '∛' -> Math.cbrt(postfix())
                    else -> throw IllegalArgumentException("Unexpected \"${token.symbol}\"")
                }
            }
        }

        /**
         * 12°30′15″ for degrees or hours, minutes and seconds: each mark divides by a further 60. The parts must
         * come in that order, and a number after a mark needs its own mark.
         */
        private fun sexagesimal(first: Double): Double {
            var unit = when {
                symbol('°') -> 0
                symbol('′') -> 1
                symbol('″') -> 2
                else -> return first
            }
            position++
            var total = first / Math.pow(60.0, unit.toDouble())
            while (true) {
                val number = peek() as? Token.Number ?: return total
                val next = when ((tokens.getOrNull(position + 1) as? Token.Symbol)?.symbol) {
                    '′' -> 1
                    '″' -> 2
                    else -> throw IllegalArgumentException("Mark minutes with ′ and seconds with ″")
                }
                if (next <= unit) throw IllegalArgumentException("Write degrees, then minutes, then seconds")
                position += 2
                total += number.value / Math.pow(60.0, next.toDouble())
                unit = next
            }
        }

        private fun factorial(value: Double): Double {
            if (value < 0 || value != Math.floor(value) || value > 170) throw IllegalArgumentException("n! needs a whole number from 0 to 170")
            var result = 1.0
            for (i in 2..value.toInt()) result *= i
            return result
        }
    }
}
