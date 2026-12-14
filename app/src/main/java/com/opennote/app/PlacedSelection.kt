package com.opennote.app

/** A second insertion never replaces the tool remembered by the first one. */
internal data class PlacedSelection(val returnTool: EditorTool? = null) {
    val active: Boolean get() = returnTool != null
    fun place(tool: EditorTool) = if (active) this else PlacedSelection(tool)
    fun dismiss(explicitTool: EditorTool? = null) = explicitTool ?: returnTool
}
