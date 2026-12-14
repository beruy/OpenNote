package com.opennote.app

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

fun resizedLibraryFraction(current: Float, delta: Float, totalWidth: Float): Float =
    if (!current.isFinite() || !delta.isFinite() || !totalWidth.isFinite() || totalWidth <= 0f) 0.5f
    else (current + delta / totalWidth).coerceIn(0.25f, 0.7f)

/** One library and one editable notebook share the existing writer and live document state. */
@Composable
fun LibraryEditorSplit(library: @Composable () -> Unit, editor: @Composable () -> Unit) {
    var fraction by rememberSaveable { mutableFloatStateOf(0.5f) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = with(LocalDensity.current) { maxWidth.toPx() }
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(fraction).fillMaxHeight().semantics { contentDescription = "Library pane" }) { library() }
            Box(Modifier.width(20.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant)
                .semantics {
                    contentDescription = "Resize library and note panes"
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0.25f..0.7f)
                    setProgress { value ->
                        if (value.isFinite()) { fraction = value.coerceIn(0.25f, 0.7f); true } else false
                    }
                }
                .pointerInput(width) {
                    detectHorizontalDragGestures { change, delta ->
                        change.consume()
                        fraction = resizedLibraryFraction(fraction, delta, width)
                    }
                }, contentAlignment = Alignment.Center) {
                Text("⋮", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box(Modifier.weight(1f - fraction).fillMaxHeight().semantics { contentDescription = "Note pane" }) { editor() }
        }
    }
}
