package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ExportNamingTest {
    @Test fun exportedFileNamesDescribeTheChosenPages() {
        assertEquals("", exportPagesSuffix(listOf(0, 1, 2), 3))
        assertEquals("", exportPagesSuffix(emptyList(), 3))
        assertEquals("-page-5", exportPagesSuffix(listOf(4), 10))
        assertEquals("-pages-3-7", exportPagesSuffix(listOf(6, 2, 3, 4, 5), 10))
        assertEquals("-pages-1-3,5,8-9", exportPagesSuffix(listOf(0, 1, 2, 4, 7, 8), 10))
        assertEquals("-pages-2,4", exportPagesSuffix(listOf(3, 1, 1), 10))
        assertEquals("-selected-pages", exportPagesSuffix((0 until 60 step 2).toList(), 100))
        assertEquals("Fizik 9_ Konu_1", exportBaseName("Fizik 9: Konu/1"))
        assertEquals("OpenNote", exportBaseName(null))
        assertEquals("OpenNote", exportBaseName("   "))
    }
}
