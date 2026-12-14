package com.opennote.app

import androidx.compose.ui.unit.*
import org.junit.Assert.*
import org.junit.Test

class ToolPanelPositionTest {
    private val window = IntSize(1400,1000)
    private val panel = IntSize(340,600)
    private fun position(tool: IntRect, side: ToolbarPosition = ToolbarPosition.TOP) =
        ToolPanelPosition(tool,8,side).calculatePosition(IntRect.Zero,window,LayoutDirection.Ltr,panel)

    @Test fun topToolbarPanelStartsImmediatelyBelowItsTool() {
        assertEquals(IntOffset(450,68),position(IntRect(600,20,640,60)))
    }
    @Test fun bottomAndSideToolbarsOpenTowardThePage() {
        assertEquals(IntOffset(450,292),position(IntRect(600,900,640,940),ToolbarPosition.BOTTOM))
        assertEquals(IntOffset(68,100),position(IntRect(20,100,60,140),ToolbarPosition.LEFT))
        assertEquals(IntOffset(952,100),position(IntRect(1300,100,1340,140),ToolbarPosition.RIGHT))
    }
    @Test fun edgeToolsKeepTheWholePanelInTheWindow() {
        assertEquals(8,position(IntRect(0,20,40,60)).x)
        assertEquals(1052,position(IntRect(1360,20,1400,60)).x)
        assertEquals(392,position(IntRect(600,970,640,1000)).y)
    }
}
