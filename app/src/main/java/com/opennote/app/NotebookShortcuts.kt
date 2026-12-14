package com.opennote.app

import android.view.KeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.unit.dp

internal enum class NotebookShortcut(val label: String, val keys: String) {
    NEW_NOTE("New notebook", "N"), NEW_FOLDER("New folder", "Shift + N"),
    FIND("Find", "F"), FIND_NEXT("Next result", "G"), FIND_PREVIOUS("Previous result", "Shift + G"),
    UNDO("Undo", "Z"), REDO("Redo", "Shift + Z"), ZOOM_IN("Zoom in", "+"), ZOOM_OUT("Zoom out", "−");
}

internal fun notebookShortcut(event: KeyEvent): NotebookShortcut? {
    if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0 ||
        (!event.isCtrlPressed && !event.isMetaPressed) || event.isAltPressed) return null
    return when (event.keyCode) {
        KeyEvent.KEYCODE_N -> if (event.isShiftPressed) NotebookShortcut.NEW_FOLDER else NotebookShortcut.NEW_NOTE
        KeyEvent.KEYCODE_F -> NotebookShortcut.FIND.takeUnless { event.isShiftPressed }
        KeyEvent.KEYCODE_G -> if (event.isShiftPressed) NotebookShortcut.FIND_PREVIOUS else NotebookShortcut.FIND_NEXT
        KeyEvent.KEYCODE_Z -> if (event.isShiftPressed) NotebookShortcut.REDO else NotebookShortcut.UNDO
        KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_NUMPAD_ADD -> NotebookShortcut.ZOOM_IN
        KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> NotebookShortcut.ZOOM_OUT
        else -> null
    }
}

@Composable
internal fun Modifier.notebookShortcuts(requestFocus: Boolean, onShortcut: (NotebookShortcut) -> Boolean): Modifier {
    val focus = remember { FocusRequester() }
    LaunchedEffect(requestFocus) { if (requestFocus) focus.requestFocus() }
    return onKeyEvent { notebookShortcut(it.nativeKeyEvent)?.let(onShortcut) == true }
        .focusRequester(focus).focusable()
}

@Composable
internal fun KeyboardShortcutsDialog(onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Keyboard shortcuts") }, text = {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NotebookShortcut.entries.forEach { action ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(action.label, Modifier.weight(1f))
                    Text("Ctrl / Cmd + ${action.keys}", style = MaterialTheme.typography.labelMedium)
                }
            }
            Text("Next and previous work while notebook search is open.", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } })
}
