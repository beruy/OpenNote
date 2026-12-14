package com.opennote.app

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Small, original line icons shared by library and editor; no external assets. */
internal enum class InterfaceIcon { NOTES, FOLDER, STAR, TRASH, SEARCH, PLUS, GRID, LIST, MORE, BACK, NEXT, UNDO, REDO, PAGES }

@Composable
internal fun InterfaceGlyph(icon: InterfaceIcon, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    AppGlyph(when (icon) {
        InterfaceIcon.NOTES -> AppIcon.NOTES
        InterfaceIcon.FOLDER -> AppIcon.FOLDER
        InterfaceIcon.STAR -> AppIcon.STAR
        InterfaceIcon.TRASH -> AppIcon.TRASH
        InterfaceIcon.SEARCH -> AppIcon.SEARCH
        InterfaceIcon.PLUS -> AppIcon.PLUS
        InterfaceIcon.GRID -> AppIcon.GRID
        InterfaceIcon.LIST -> AppIcon.LIST
        InterfaceIcon.MORE -> AppIcon.MORE
        InterfaceIcon.BACK -> AppIcon.BACK
        InterfaceIcon.NEXT -> AppIcon.NEXT
        InterfaceIcon.UNDO -> AppIcon.UNDO
        InterfaceIcon.REDO -> AppIcon.REDO
        InterfaceIcon.PAGES -> AppIcon.PAGES
    }, modifier.size(22.dp), color)
}
