package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class ScientificCalculatorTest {
    private fun calc(text: String, degrees: Boolean = true, ans: Double = 0.0) = ScientificCalculator.evaluate(text, degrees, ans)

    @Test fun precedenceSignsAndImplicitMultiplication() {
        assertEquals(14.0, calc("2+3×4"), 1e-12)
        assertEquals(-4.0, calc("−2^2"), 1e-12)
        assertEquals(512.0, calc("2^3^2"), 1e-9)
        assertEquals(2 * Math.PI, calc("2π"), 1e-12)
        assertEquals(15.0, calc("3(4+1)"), 1e-12)
        assertEquals(20.0, calc("(2+3)(1+3"), 1e-12)
        assertEquals(2.5, calc("5÷2"), 1e-12)
        assertEquals(1.5, calc("1,5"), 1e-12)
    }

    @Test fun functionsAnglesAndPowers() {
        assertEquals(0.5, calc("sin30"), 1e-12)
        assertEquals(0.5, calc("sin(π/6)", degrees = false), 1e-12)
        assertEquals(60.0, calc("acos(0.5)"), 1e-9)
        assertEquals(25.0, calc("5²"), 1e-12)
        assertEquals(0.25, calc("4⁻¹"), 1e-12)
        assertEquals(3.0, calc("√9"), 1e-12)
        assertEquals(3.0, calc("∛27"), 1e-12)
        assertEquals(120.0, calc("5!"), 1e-12)
        assertEquals(2.0, calc("log100"), 1e-12)
        assertEquals(1.0, calc("ln e"), 1e-12)
        assertEquals(7.0, calc("abs(−7)"), 1e-12)
        assertEquals(1e-3, calc("1×10^-3"), 1e-15)
        assertEquals(6.6e-34, calc("6.6E-34"), 1e-46)
        assertEquals(10.0, calc("Ans×2", ans = 5.0), 1e-12)
    }

    @Test fun physicalConstantsAreCodata2022() {
        assertEquals(299_792_458.0, calc("c"), 0.0)
        assertEquals(1.602_176_634e-19, calc("qe"), 1e-30)
        assertEquals(6.626_070_15e-34 * 299_792_458.0, calc("hc"), 1e-37)
        assertEquals(8.987_551_786e9, calc("k"), 1e1)
        assertEquals(8.314_462_618, calc("R"), 1e-9)
        assertEquals(96_485.332_12, calc("F"), 1e-5)
        assertEquals(5.670_374_419e-8, calc("σ"), 1e-17)
        assertEquals(1.054_571_817e-34, calc("ℏ"), 1e-43)
        assertEquals(9.806_65 * 2, calc("2g"), 1e-12)
        assertEquals(9.109_383_7139e-31, calc("me"), 1e-41)
    }

    @Test fun mistakesAreReportedInsteadOfGivingANumber() {
        for (bad in listOf("", "2+", "1/0", "tan90", "√(−1)", "2.5!", "2r", "sin(30))")) {
            assertThrows(bad, IllegalArgumentException::class.java) { calc(bad) }
        }
    }

    @Test fun superscriptExponentsAndSymbolBarKeysWorkInTheCalculator() {
        assertEquals(1e-3, calc("10⁻³"), 1e-15)
        assertEquals(32.0, calc("2⁵"), 1e-12)
        assertEquals(6.626_070_15e-34, calc("6.62607015×10⁻³⁴"), 1e-43)
        MATH_SYMBOL_GROUPS.first { it.first == "Constants" }.second.forEach { assertTrue(it.label, calc(it.calc!!).isFinite()) }
        assertTrue(MATH_SYMBOL_GROUPS.map { it.first }.containsAll(listOf("Calculus", "Vectors", "Superscript", "Subscript")))
    }

    @Test fun degreesOrHoursMinutesAndSecondsCalculateAndReadBack() {
        assertEquals(12.5, calc("12°30′"), 1e-12)
        assertEquals(2.258_333_333_3, calc("2°15′30″"), 1e-9)
        assertEquals(0.0125, calc("45″"), 1e-12)
        assertEquals(2.25, calc("1°30′ + 0°45′"), 1e-12)
        assertEquals(4.0, calc("1°20′×3"), 1e-12)
        assertEquals(-12.5, calc("-12°30′"), 1e-12)
        assertEquals(0.5, calc("sin30°"), 1e-12)
        assertEquals(12.5, calc("12°30'"), 1e-12)
        assertEquals("12°30′0″", ScientificCalculator.formatSexagesimal(12.5))
        assertEquals("2°15′30″", ScientificCalculator.formatSexagesimal(2.258_333_333_3))
        assertEquals("-1°30′0″", ScientificCalculator.formatSexagesimal(-1.5))
        assertEquals("0°0′45″", ScientificCalculator.formatSexagesimal(0.0125))
        assertEquals("1°0′0″", ScientificCalculator.formatSexagesimal(0.999_999_9))
        for (value in listOf(12.5, 2.258_333_333_3, -7.123_456, 100.25)) {
            assertEquals(value, calc(ScientificCalculator.formatSexagesimal(value)), 1.0 / 360_000)
        }
        for (bad in listOf("2°30", "2′30°", "2°30″15′")) assertThrows(bad, IllegalArgumentException::class.java) { calc(bad) }
    }

    @Test fun resultsShowTenSignificantDigits() {
        assertEquals("0.3333333333", ScientificCalculator.format(1.0 / 3))
        assertEquals("120", ScientificCalculator.format(120.0))
        assertEquals("6.62607015×10^-34", ScientificCalculator.format(6.626_070_15e-34))
        assertEquals("2.99792458×10^10", ScientificCalculator.format(2.997_924_58e10))
        assertEquals("-0.5", ScientificCalculator.format(-0.5))
        assertEquals(6.626_070_15e-34, calc(ScientificCalculator.format(6.626_070_15e-34)), 1e-43)
    }
}
