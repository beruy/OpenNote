package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class ToolboxSettingsTest {
    @Test fun savedOrderSurvivesUnknownAndDuplicateNamesAndIncludesNewTools() {
        val order = decodeToolboxOrder("TEXT,PEN,TEXT,UNKNOWN")
        assertEquals(listOf(ToolboxItem.TEXT, ToolboxItem.PEN), order.take(2))
        assertEquals(ToolboxItem.entries.toSet(), order.toSet())
        assertEquals(ToolboxItem.entries.size, order.size)
        assertEquals(order, decodeToolboxOrder(order.joinToString(",") { it.name }))
    }
    @Test fun movingAtTheEdgesIsSafeAndPreservesOtherTools() {
        val order = ToolboxItem.entries.toList()
        assertSame(order, movedToolboxItem(order, order.first(), -1))
        assertSame(order, movedToolboxItem(order, order.last(), 1))
        val moved = movedToolboxItem(order, ToolboxItem.TEXT, -1)
        assertEquals(order.size, moved.size)
        assertEquals(order.indexOf(ToolboxItem.TEXT) - 1, moved.indexOf(ToolboxItem.TEXT))
        assertEquals(order, movedToolboxItem(moved, ToolboxItem.TEXT, 1))
    }
    @Test fun oldDefaultOrderAdoptsTheReferenceSequenceAndKeepsExplicitCustomOrders() {
        val expected = decodeToolboxOrder("")
        assertEquals(expected, decodeToolboxOrder(ToolboxItem.entries.joinToString(",") { it.name }))
        // Orders saved by older versions lack the tools added since (study tape, brush, read aloud).
        val old = ToolboxItem.entries.filterNot { it == ToolboxItem.TAPE || it == ToolboxItem.BRUSH || it == ToolboxItem.READ_ALOUD }
        assertEquals(expected, decodeToolboxOrder(old.joinToString(",") { it.name }))
        val beforeReadAloud = ToolboxItem.entries.filterNot { it == ToolboxItem.READ_ALOUD }
        assertEquals(expected, decodeToolboxOrder(beforeReadAloud.joinToString(",") { it.name }))
        val custom = listOf(ToolboxItem.TEXT) + ToolboxItem.entries.filterNot { it == ToolboxItem.TEXT }
        assertEquals(custom, decodeToolboxOrder(custom.joinToString(",") { it.name }))
    }
    @Test fun hiddenToolsAreIndependentOfOrderAndIgnoreUnknownNames() {
        assertEquals(setOf(ToolboxItem.AUDIO), decodeHiddenTools("AUDIO,NOT_A_TOOL,AUDIO"))
        assertTrue(decodeHiddenTools("").isEmpty())
        val default = decodeToolboxOrder("")
        assertEquals(listOf(ToolboxItem.LASSO, ToolboxItem.PEN, ToolboxItem.BRUSH, ToolboxItem.HIGHLIGHTER,
            ToolboxItem.ERASER, ToolboxItem.TAPE, ToolboxItem.SHAPES, ToolboxItem.IMAGE, ToolboxItem.TEXT), default.take(9))
        assertEquals(ToolboxItem.entries.toSet(), default.toSet())
    }
    @Test fun legacyHiddenHandRemainsVisibleAndNeverAppearsInTheScrollingTools() {
        val hidden = decodeHiddenTools("HAND,AUDIO")
        assertEquals(setOf(ToolboxItem.AUDIO),hidden)
        val scrolling = scrollingToolboxItems(decodeToolboxOrder("HAND,TEXT,PEN"),hidden)
        assertFalse(ToolboxItem.HAND in scrolling)
        assertFalse(ToolboxItem.AUDIO in scrolling)
        assertEquals(listOf(ToolboxItem.TEXT,ToolboxItem.PEN),scrolling.take(2))
    }
    @Test fun customOrderAndHiddenToolsStayIndependentOfTheFixedHandPosition() {
        val order = decodeToolboxOrder("AUDIO,HAND,SHAPES,PEN")
        assertEquals(listOf(ToolboxItem.AUDIO,ToolboxItem.SHAPES),scrollingToolboxItems(order,setOf(ToolboxItem.PEN)).take(2))
        assertEquals(emptyList<ToolboxItem>(),scrollingToolboxItems(order,ToolboxItem.entries.toSet()))
    }
    @Test fun thePinnedHandCannotBeReorderedIntoTheScrollingTools() {
        val order=decodeToolboxOrder("HAND,PEN,AUDIO")
        assertSame(order,movedToolboxItem(order,ToolboxItem.HAND,1))
        assertFalse(ToolboxItem.HAND in scrollingToolboxItems(movedToolboxItem(order,ToolboxItem.AUDIO,-1),emptySet()))
    }
}
