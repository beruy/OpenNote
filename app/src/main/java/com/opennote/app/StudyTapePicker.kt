package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Uses the page renderer, so the pattern sample is the band the user will actually draw. */
@Composable
fun StudyTapePatternPicker(selected: StudyTapePattern, color: Int, onSelect: (StudyTapePattern) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        StudyTapePattern.entries.forEach { pattern ->
            Box(Modifier.size(64.dp, 44.dp)
                .selectable(selected == pattern, role = Role.RadioButton, onClick = { onSelect(pattern) })
                .semantics { contentDescription = "${pattern.label} tape pattern" }
                .padding(3.dp)
                .border(if (selected == pattern) 2.dp else .5.dp,
                    if (selected == pattern) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                StudyTapeSample(pattern, color, Modifier.fillMaxWidth().height(24.dp).padding(horizontal = 5.dp))
            }
        }
    }
}

@Composable
internal fun StudyTapeSample(pattern: StudyTapePattern, color: Int, modifier: Modifier, thickness: Float = 1f,
    shape: StudyTapeShape = StudyTapeShape.LINE) {
    val outline = remember(shape) {
        when (shape) {
            StudyTapeShape.LINE -> listOf(InkPoint(0f, .5f), InkPoint(1f, .5f))
            StudyTapeShape.FREEFORM -> listOf(InkPoint(.21f, .29f), InkPoint(.46f, .12f),
                InkPoint(.78f, .31f), InkPoint(.68f, .88f), InkPoint(.25f, .77f))
            else -> framedTapeOutline(requireNotNull(shape.frameKind), InkPoint(.2f, .12f), InkPoint(.8f, .86f), PageSize())
        }
    }
    Canvas(modifier) {
        drawStudyTape(studyTape(outline, color, 20f, pattern, shape),
            outline.map { Offset(it.x * size.width, it.y * size.height) }, size.height * thickness)
    }
}

@Composable
internal fun StudyTapePatternMenu(selected: StudyTapePattern, color: Int, onSelect: (StudyTapePattern) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = "Choose tape pattern" }) {
            StudyTapeSample(selected, color, Modifier.size(28.dp, 16.dp))
        }
        DropdownMenu(open, { open = false }) {
            StudyTapePatternPicker(selected, color) { onSelect(it); open = false }
        }
    }
}
