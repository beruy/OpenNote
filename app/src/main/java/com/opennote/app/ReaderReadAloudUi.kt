package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Marks the sentence being read aloud on page [page] of the editor, like a highlighter. */
@Composable
internal fun BoxScope.ReadAloudHighlight(reading: NotebookReadAloud, view: PageViewport, page: Int) {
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

/** The player of the toolbar's read-aloud: page and sentence, previous/play/next, voices and stop. */
@Composable
internal fun NotebookReadAloudBar(reading: NotebookReadAloud, onVoices: () -> Unit, onClose: () -> Unit, grip: Modifier) {
    val controller = reading.controller
    Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Grip(grip, "Move the read-aloud player")
            Column(Modifier.widthIn(min = 160.dp, max = 340.dp).padding(horizontal = 4.dp)) {
                Text("Page ${reading.page + 1}", fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                val caption = reading.message ?: controller.current?.text ?: if (controller.loading) "Preparing the voice…" else ""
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
            IconButton(onClick = onVoices) { AppGlyph(AppIcon.SETTINGS, description = "Voice and reading settings") }
            IconButton(onClick = onClose) { AppGlyph(AppIcon.CLOSE, description = "Stop reading aloud") }
        }
    }
}
