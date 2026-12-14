package com.opennote.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Production scrolling with in-memory pages; never reads or writes the user's library. */
class PagePullPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme {
            var notebook by remember { mutableStateOf(Notebook()) }
            var reset by remember { mutableIntStateOf(0) }
            var undo by remember { mutableStateOf<Notebook?>(null) }
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Text("Disposable pull preview: ${notebook.pages.size} pages")
                TextButton(onClick = { undo?.let { notebook = it; undo = null; reset++ } }) { Text("Undo page") }
                ContinuousPageSheets(notebook, reset, true, false, "preview",
                    onActivate = { notebook = notebook.goTo(it) },
                    onAppend = { id, count ->
                        if (id == "preview" && count == notebook.pages.size) {
                            undo = notebook
                            notebook = notebook.goTo(notebook.pages.lastIndex).insertPage(count)
                            reset++
                        }
                    }, modifier = Modifier.weight(1f)) { index, modifier ->
                    Box(modifier.background(Color.White).padding(24.dp)) { Text("Page ${index + 1}") }
                }
            }
        } }
    }
}
