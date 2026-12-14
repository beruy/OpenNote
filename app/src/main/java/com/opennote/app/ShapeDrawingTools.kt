package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun ShapeDrawingTools(notes: NoteViewModel, onMeasuring: () -> Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        var measuring by remember { mutableStateOf(false) }
        Box(Modifier.weight(1f)) {
            OutlinedButton(onClick={measuring=true},modifier=Modifier.fillMaxWidth()) {
                AppGlyph(AppIcon.TRIANGLE_RULER);Spacer(Modifier.width(6.dp));Text("Set square")
            }
            DropdownMenu(measuring,{measuring=false}) {
                RulerKind.entries.forEach { kind ->
                    DropdownMenuItem(text={ Text(kind.label) },trailingIcon={
                        if(notes.showsRuler(kind)) AppGlyph(AppIcon.CHECK)
                    },onClick={notes.chooseRuler(kind);measuring=false;onMeasuring()})
                }
                DropdownMenuItem(text={Text("Protractor")},trailingIcon={ if (notes.protractorEnabled) AppGlyph(AppIcon.CHECK) },onClick={notes.toggleProtractor();measuring=false;onMeasuring()})
            }
        }
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text("Snap to align",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
        Switch(notes.shapeSnapAlign,notes::selectShapeSnapAlign,modifier=Modifier.semantics {contentDescription="Shape snap to align"})
    }
    if(notes.shapeSnapAlign) {
        if (paperSnapGeometry(notes.document.template, notes.document.paperStyle, notes.document.pageSize) != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Snap to paper grid", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                Switch(notes.snapToPaperGrid, notes::selectSnapToPaperGrid,
                    modifier = Modifier.semantics { contentDescription = "Snap to paper grid" })
            }
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text("Snap to angle",Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
            Switch(notes.snapToAngle,notes::selectSnapToAngle,modifier=Modifier.semantics {contentDescription="Shape snap to angle"})
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text("Snap to square / circle",Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
            Switch(notes.snapToAspectRatio,notes::selectSnapToAspectRatio,modifier=Modifier.semantics {contentDescription="Shape snap to aspect ratio"})
        }
    }
    Text("Hold the S Pen button to place freely.", style = MaterialTheme.typography.bodySmall)
}
