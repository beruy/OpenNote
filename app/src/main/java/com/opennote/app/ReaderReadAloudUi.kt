package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Over page [page] of the editor: marks the sentence being read aloud like a highlighter, and while
 * the user is choosing where to start, takes the tap that picks the sentence.
 */
@Composable
internal fun BoxScope.ReadAloudOverlay(reading: NotebookReadAloud, view: PageViewport, page: Int) {
    if (reading.picking) {
        val viewport by rememberUpdatedState(view)
        Box(Modifier.fillMaxSize().pointerInput(reading, page) {
            detectTapGestures { tap ->
                val point = viewport.normalized(InkPoint(tap.x, tap.y))
                reading.startAt(page, point.x, point.y)
            }
        })
    }
    val (shown, boxes) = reading.highlight ?: return
    if (shown != page || boxes.isEmpty()) return
    Canvas(Modifier.fillMaxSize()) {
        val pageSize = view.pageSize
        for (box in boxes) {
            val a = view.toScreen(InkPoint(box.left * pageSize.width, box.top * pageSize.height))
            val b = view.toScreen(InkPoint(box.right * pageSize.width, box.bottom * pageSize.height))
            drawRect(READ_ALOUD_MARK, Offset(a.x, a.y), Size(b.x - a.x, b.y - a.y))
        }
    }
}

private val READ_ALOUD_MARK = Color(0x55FFC83D)

/**
 * The player of the toolbar's read-aloud: page and sentence, previous/play/next, where to start
 * reading from, voices and stop. [shownPage] is the page open in the editor.
 */
@Composable
internal fun NotebookReadAloudBar(
    reading: NotebookReadAloud,
    shownPage: Int,
    onVoices: () -> Unit,
    onClose: () -> Unit,
    grip: PanelGrip,
) {
    val controller = reading.controller
    Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Grip(grip)
            Column(Modifier.widthIn(min = 160.dp, max = 340.dp).padding(horizontal = 4.dp)) {
                Text("Page ${reading.page + 1}", fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                val caption = when {
                    reading.picking -> "Tap the sentence to read from"
                    else -> reading.message ?: controller.current?.text ?: if (controller.loading) "Preparing the voice…" else ""
                }
                Text(caption, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { controller.skip(-1) }) { AppGlyph(AppIcon.BACK, description = "Previous sentence") }
            FilledIconButton(onClick = { if (controller.playing) controller.pause() else controller.resume() }) {
                when {
                    controller.loading && controller.playing -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    controller.playing -> AppGlyph(AppIcon.PAUSE, description = "Pause")
                    else -> AppGlyph(AppIcon.PLAY, description = "Read")
                }
            }
            IconButton(onClick = { controller.skip(1) }) { AppGlyph(AppIcon.NEXT, description = "Next sentence") }
            StartFromMenu(reading, shownPage)
            IconButton(onClick = onVoices) { AppGlyph(AppIcon.SETTINGS, description = "Voice and reading settings") }
            IconButton(onClick = onClose) { AppGlyph(AppIcon.CLOSE, description = "Stop reading aloud") }
        }
    }
}

/**
 * Where to read from: where reading stopped last time, the top of the page open in the editor, the
 * beginning of the notebook, or a sentence the user taps. While a sentence is being chosen, the
 * button cancels the choice.
 */
@Composable
private fun StartFromMenu(reading: NotebookReadAloud, shownPage: Int) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { if (reading.picking) reading.cancelPick() else open = true }) {
        AppGlyph(AppIcon.HAND, color = if (reading.picking) MaterialTheme.colorScheme.primary else LocalContentColor.current,
            description = if (reading.picking) "Cancel choosing where to start" else "Choose where to read from")
    }
    DropdownMenu(open, { open = false }) {
        val stopped = remember(open) { if (open) reading.stoppedPage() else null }
        if (stopped != null) {
            DropdownMenuItem(text = { Text("Where I stopped (page ${stopped + 1})") }, leadingIcon = { AppGlyph(AppIcon.BOOKMARK) },
                onClick = { open = false; reading.resumeWhereStopped() })
        }
        DropdownMenuItem(text = { Text("Top of this page (page ${shownPage + 1})") }, leadingIcon = { AppGlyph(AppIcon.PAGES) },
            onClick = { open = false; reading.start(shownPage, resume = false) })
        DropdownMenuItem(text = { Text("Beginning of the notebook") }, leadingIcon = { AppGlyph(AppIcon.NOTES) },
            onClick = { open = false; reading.start(0, resume = false) })
        DropdownMenuItem(text = { Text("A sentence I tap") }, leadingIcon = { AppGlyph(AppIcon.HAND) },
            onClick = { open = false; reading.pick() })
    }
}
