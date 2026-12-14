package com.opennote.app

import android.os.Build
import android.view.MotionEvent
import android.view.View

/** Input delivery only. All live and committed ink is drawn by the same Compose canvas. */
fun requestImmediateStylusInput(event: MotionEvent, owner: View, enabled: Boolean, tool: EditorTool) {
    if (shouldRequestImmediateInk(Build.VERSION.SDK_INT, enabled,
            event.getToolType(event.actionIndex) == MotionEvent.TOOL_TYPE_STYLUS,
            tool, event.actionMasked == MotionEvent.ACTION_DOWN)) {
        owner.requestUnbufferedDispatch(event)
    }
}
