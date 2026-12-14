package com.opennote.app

/** Optional faster input dispatch never creates a second rendering path. */
fun shouldRequestImmediateInk(api: Int, enabled: Boolean, stylus: Boolean, tool: EditorTool, down: Boolean): Boolean =
    api >= 29 && enabled && stylus && down && tool in setOf(EditorTool.PEN, EditorTool.HIGHLIGHTER)
