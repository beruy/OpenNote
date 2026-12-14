package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val READ_ALOUD_SPEEDS = listOf(.75f, 1f, 1.25f, 1.5f, 2f)

/** The read-aloud player: page and part, previous/play/next, speed, language and close. */
@Composable
internal fun ReadAloudBar(notes: NoteViewModel, grip: Modifier) {
    val reader = notes.pageReader
    Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Grip(grip, "Move the read-aloud player")
            Column(Modifier.widthIn(min = 120.dp, max = 220.dp).padding(horizontal = 4.dp)) {
                Text("Page ${notes.readAloudPage + 1}", fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(if (notes.readAloudLoading) "Reading the page…" else reader.status, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = notes::readAloudPrevious) { AppGlyph(AppIcon.BACK, description = "Previous part") }
            FilledIconButton(onClick = notes::toggleReadAloud, enabled = !notes.readAloudLoading) {
                if (reader.playing) AppGlyph(AppIcon.PAUSE, description = "Pause") else AppGlyph(AppIcon.PLAY, description = "Read")
            }
            IconButton(onClick = notes::readAloudNext) { AppGlyph(AppIcon.NEXT, description = "Next part") }
            TextButton(onClick = {
                val next = READ_ALOUD_SPEEDS.firstOrNull { it > reader.speed + 1e-3f } ?: READ_ALOUD_SPEEDS.first()
                reader.changeSpeed(next)
            }) { Text("${reader.speed}×".replace(".0×", "×"), fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            // Auto picks Turkish or English for each part; the others read everything in one language.
            TextButton(onClick = { notes.selectReadAloudLanguage(notes.readAloudLanguage.next()) }) {
                Text(notes.readAloudLanguage.label, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = notes::stopReadAloud) { AppGlyph(AppIcon.CLOSE, description = "Stop reading aloud") }
        }
    }
}
