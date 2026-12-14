package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WholeGridTest {
    @Test fun engineeringGridHoldsOnlyWholeBlocksCentredOnThePage() {
        val page = PageSize()
        val step = 24f * 0.6f
        listOf(page.width, page.height).forEach { length ->
            val (start, squares) = wholeGrid(length, 40f, step, 5)
            assertEquals(0, squares % 5)
            assertTrue(start >= 40f - 1e-3f)
            assertEquals(length - start, start + squares * step, 1e-3f)
        }
    }
}
