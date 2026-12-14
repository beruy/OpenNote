package com.opennote.app

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput

internal val LocalEditorToolbarAction = staticCompositionLocalOf<() -> Unit> { {} }

/** Observe toolbar presses without consuming the button's own gesture. */
internal fun Modifier.dismissPlacedOnPress(notes: NoteViewModel) = pointerInput(notes) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.any { it.changedToDown() }) notes.dismissPlacedSelection()
        }
    }
}
