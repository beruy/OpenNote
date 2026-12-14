package com.opennote.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.opennote.app.ui.theme.OpenNoteTheme

/** Production toolbar layout, disposable callbacks: no notebooks are opened or changed. */
class ToolbarPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val narrow = intent.getBooleanExtra("narrow",false)
        setContent { OpenNoteTheme { ToolbarPreview(narrow) } }
    }
}

@Composable
private fun ToolbarPreview(narrow: Boolean) {
    var status by remember { mutableStateOf("Ready") }
    var selected by remember { mutableStateOf("Highlighter") }
    val examples = listOf(ToolbarIcon.LASSO to "Lasso",ToolbarIcon.PEN to "Pen",ToolbarIcon.BRUSH to "Brush",
        ToolbarIcon.HIGHLIGHTER to "Highlighter",ToolbarIcon.ERASER to "Eraser",ToolbarIcon.TAPE to "Study tape",
        ToolbarIcon.SHAPE to "Shapes",ToolbarIcon.IMAGE to "Image",ToolbarIcon.TEXT to "Text",
        ToolbarIcon.TABLE to "Table",ToolbarIcon.STICKY to "Sticky",ToolbarIcon.LIBRARY to "Library",ToolbarIcon.RULER to "Ruler",
        ToolbarIcon.SPLIT to "Split",ToolbarIcon.LASER to "Laser",ToolbarIcon.MIC to "Audio")
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Text("Toolbar preview: disposable data")
            Box(if (narrow) Modifier.width(340.dp) else Modifier.fillMaxWidth()) {
                PinnedToolbarLayout(
                    navigation = {
                        listOf(ToolbarIcon.BACK to "Back", ToolbarIcon.PAGES to "Pages",
                            ToolbarIcon.QUICK_SWITCH to "Quick switch", ToolbarIcon.NAVIGATION_MENU to "Navigation menu").forEach { (icon,label) ->
                            ToolbarButton(icon,label,size=36.dp) { status=label }
                        }
                    },
                    pinned = {
                        ToolbarButton(ToolbarIcon.UNDO,"Undo",size=36.dp) { status="Undo clicked" }
                        ToolbarButton(ToolbarIcon.REDO,"Redo",size=36.dp) { status="Redo clicked" }
                        ToolbarButton(ToolbarIcon.HAND,"Hand",size=36.dp) { status="Hand clicked" }
                    },
                    tools = { examples.forEach { (icon,label) -> ToolbarButton(icon,label,selected = selected == label,size=36.dp) {
                        selected=label; status=label
                    } } },
                    quickToggle = { ToolbarButton(ToolbarIcon.QUICK_CONTROLS,"Quick controls",size=36.dp) { status="Quick controls clicked" } },
                    trailing = {
                        ToolbarButton(ToolbarIcon.VIEW,"View mode",size=36.dp) { status="View mode clicked" }
                        ToolbarButton(ToolbarIcon.MORE,"More",size=36.dp) { status="More clicked" }
                    })
            }
            Text(status)
        }
    }
}
