package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class PlacedSelectionTest {
    @Test fun repeatedInsertionsReturnToTheOriginalTool() {
        val state = PlacedSelection().place(EditorTool.PEN).place(EditorTool.LASSO)
        assertTrue(state.active)
        assertEquals(EditorTool.PEN, state.dismiss())
    }
    @Test fun explicitToolbarToolWinsOverTheRememberedTool() {
        val state = PlacedSelection().place(EditorTool.HIGHLIGHTER)
        assertEquals(EditorTool.SHAPE, state.dismiss(EditorTool.SHAPE))
    }
    @Test fun startingInLassoStaysInLasso() {
        assertEquals(EditorTool.LASSO, PlacedSelection().place(EditorTool.LASSO).dismiss())
        assertFalse(PlacedSelection().active)
        assertNull(PlacedSelection().dismiss())
    }
}
