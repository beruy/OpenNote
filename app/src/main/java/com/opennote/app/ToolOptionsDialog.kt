package com.opennote.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun ToolOptionsDialog(notes: NoteViewModel, tool: EditorTool, text: TextFormat,
    onTextFormat: (TextFormat) -> Unit, onCustomColor: () -> Unit, onDismiss: () -> Unit) {
    val title = when (tool) {
        EditorTool.TEXT -> "Text options"
        EditorTool.HAND -> "Reading options"
        EditorTool.LASER -> "Laser options"
        EditorTool.TAPE -> "Study tape options"
        else -> "Tool options"
    }
    ToolSettingsPanel(onDismissRequest = onDismiss, title = { Text(title) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }, text = {
            Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (tool) {
                    EditorTool.TEXT -> {
                        Text("Text formatting")
                        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                            TextFormatBar(text,onTextFormat,onCustomColor)
                        }
                    }
                    EditorTool.HAND -> {
                        Text("Scroll and zoom without adding ink.")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Continuous pages",Modifier.weight(1f))
                            Switch(notes.continuousPages,notes::selectContinuousPages)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Draw with stylus only",Modifier.weight(1f))
                            Switch(notes.stylusOnly,notes::selectStylusOnly)
                        }
                    }
                    EditorTool.TAPE -> {
                        StudyTapeDescription()
                        Text("Tape shape")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudyTapeShape.entries.forEach { shape ->
                                FilterChip(notes.tapeShape == shape, { notes.selectTapeShape(shape) }, label = { Text(shape.label) })
                            }
                        }
                        StudyTapeSample(notes.tapePattern, notes.tapeColor, Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 20.dp),
                            thickness = notes.tapeWidth / 120f, shape = notes.tapeShape)
                        val sizeLabel = if (notes.tapeShape == StudyTapeShape.LINE) "Width" else "Pattern scale"
                        Text("$sizeLabel: ${sliderPercentText(notes.tapeWidth, 16f..120f)}")
                        StandardSlider(notes.tapeWidth, notes::selectTapeWidth, valueRange = 16f..120f,
                            modifier = Modifier.semantics { contentDescription = "Tape " + sizeLabel.lowercase() })
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Pattern", Modifier.weight(1f))
                            StudyTapePatternMenu(notes.tapePattern, notes.tapeColor, notes::selectTapePattern)
                        }
                        if (notes.tapeShape == StudyTapeShape.LINE) {
                            Text("Draw straight line")
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TapeLineMode.entries.forEach { mode ->
                                    FilterChip(notes.tapeLineMode == mode, { notes.selectTapeLineMode(mode) }, label = { Text(mode.label) })
                                }
                            }
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                            TAPE_COLORS.forEach { (name, color) ->
                                ColorSwatch(color, notes.tapeColor == color.toArgb(), "$name tape") { notes.selectTapeColor(color.toArgb()) }
                            }
                            CustomColorSwatch(onCustomColor)
                        }
                    }
                    EditorTool.LASER -> {
                        Text("Temporary pointer; the trail fades without changing the note.")
                        Text("The red trail stays visible for 1.5 seconds, then fades.")
                    }
                    else -> Unit
                }
            }
        })
}
