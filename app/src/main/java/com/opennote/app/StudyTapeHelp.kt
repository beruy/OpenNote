package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.delay

private const val STUDY_TAPE_PURPOSE = "Study tape covers answers or key words so you can test yourself."
private const val STUDY_TAPE_INSTRUCTIONS = "Tap a tape to reveal it; tap again to hide."

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudyTapeToolbarButton(selected: Boolean, enabled: Boolean, size: Dp, onClick: () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text("Study tape") } },
        state = rememberTooltipState()
    ) {
        ToolbarButton(ToolbarIcon.TAPE, "Study tape", selected, enabled, size = size, onClick = onClick)
    }
}

@Composable
internal fun StudyTapeDescription() {
    Text("$STUDY_TAPE_PURPOSE\n$STUDY_TAPE_INSTRUCTIONS")
}

@Composable
internal fun StudyTapeHint(modifier: Modifier) {
    Surface(modifier, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(STUDY_TAPE_HINT, Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun StudyTapeIntro(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Study tape") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                StudyTapeDescription()
                var phase by remember { mutableIntStateOf(0) }
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(900)
                        phase = 1
                        delay(300)
                        phase = 2
                        delay(1400)
                        phase = 0
                    }
                }
                val writing = MaterialTheme.colorScheme.onSurface
                val tap = MaterialTheme.colorScheme.primary
                Canvas(Modifier.width(140.dp).height(38.dp)) {
                    val start = Offset(10.dp.toPx(), size.height / 2)
                    val end = Offset(size.width - start.x, start.y)
                    val example = studyTape(emptyList(), DEFAULT_TAPE_COLOR, 22f).withStudyTapeRevealed(phase == 2)
                    drawLine(writing, start + Offset(8.dp.toPx(), 0f), end - Offset(8.dp.toPx(), 0f), 3.dp.toPx())
                    drawStudyTape(example, listOf(start, end), 22.dp.toPx())
                    if (phase == 1) {
                        drawCircle(Color.White, 6.dp.toPx(), center)
                        drawCircle(tap, 4.dp.toPx(), center)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Got it") } }
    )
}
