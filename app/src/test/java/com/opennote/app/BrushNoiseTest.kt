package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrushNoiseTest {
    private val count = 4000

    @Test fun valuesAreSteadyAndCoverZeroToOne() {
        val values = (0 until count).map { brushNoise(it, 1) }
        assertEquals(values, (0 until count).map { brushNoise(it, 1) })
        assertTrue(values.all { it in 0f..1f })
        assertEquals(0.5, values.average(), 0.03)
        // Every tenth of the range is used about equally.
        val buckets = values.groupingBy { (it * 10).toInt().coerceAtMost(9) }.eachCount()
        assertEquals(10, buckets.size)
        assertTrue(buckets.values.all { it in count / 10 - 120..count / 10 + 120 })
    }

    @Test fun spillOffsetsAcrossAndAlongAreIndependent() {
        // The x and y offsets of Spill's droplets (salts 1 and 17) must not move together.
        val x = (0 until count).map { brushNoise(it, 1) * 2 - 1 }
        val y = (0 until count).map { brushNoise(it, 17) * 2 - 1 }
        val mx = x.average(); val my = y.average()
        val cov = x.indices.sumOf { (x[it] - mx) * (y[it] - my) } / count
        val sx = kotlin.math.sqrt(x.sumOf { (it - mx) * (it - mx) } / count)
        val sy = kotlin.math.sqrt(y.sumOf { (it - my) * (it - my) } / count)
        assertTrue(kotlin.math.abs(cov / (sx * sy)) < 0.06)
        // Droplets fall on both sides of the stroke in every direction.
        assertTrue(x.indices.count { x[it] > 0 && y[it] < 0 } > count / 6)
        assertTrue(x.indices.count { x[it] < 0 && y[it] > 0 } > count / 6)
    }
}
