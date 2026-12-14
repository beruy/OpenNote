package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class PlanningUpgradeTest {
    @Test fun oddSpreadsKeepEveryPageInOrderWithoutDuplicatingTheLast() {
        assertEquals(listOf(listOf(0, 1), listOf(2, 3), listOf(4)), pageSpreads(5, true))
        assertEquals(listOf(listOf(0)), pageSpreads(1, true))
        assertEquals((0..4).toList(), pageSpreads(5, false).map { it.single() })
    }

    @Test fun catalogProvidesMoreThanOneHundredUniqueSearchableStickers() {
        assertTrue(builtInStickers.size > 100)
        assertEquals(builtInStickers.size, builtInStickers.distinctBy { it.id }.size)
        assertTrue(findStickers("  GuItAr ").single().emoji == "🎸")
        assertTrue(findStickers("", "Animals").all { it.category == "Animals" })
        assertEquals(16, findStickers("", "Animals").size)
        assertTrue(findStickers("no matching sticker").isEmpty())
    }

    @Test fun recentStickersRetainUsageOrderAndIgnoreRetiredIds() {
        val ids = listOf("Music/Guitar", "Animals/Cat")
        assertEquals(ids, findStickers("", "Recent", ids + "retired").map { it.id })
        assertEquals(listOf("Animals/Cat"), findStickers("cat", "Recent", ids).map { it.id })
    }
}
