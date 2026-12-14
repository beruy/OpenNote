package com.opennote.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** In-memory folder lifecycle checks never load, sync, or delete personal notebook files. */
class TrashPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { TrashPreview() } }
    }
}

@Composable
private fun TrashPreview() {
    val original = remember {
        NotebookLibrary().addFolder("Sample folder").create("Sample notebook","sample")
            .metadata("sample") { it.copy(folder="Sample folder") }.create("Keep notebook","keep")
    }
    var library by remember { mutableStateOf(original) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Ready") }
    if (confirm != null) TrashConfirmationDialog("Delete folder permanently?",
        "This folder, all its subfolders and their notebooks will be permanently deleted. This cannot be undone.",true,
        onConfirm={library=library.deleteTrashedFolder(confirm!!);confirm=null;status="Deleted sample folder"},
        onDismiss={confirm=null})
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            Text("Trash preview: disposable data",style=MaterialTheme.typography.titleLarge)
            Text("Active folders: ${library.folderTree().size}; trashed folders: ${library.trashFolderRoots().size}")
            Text("Notebooks: ${library.books.size}; deletion records: ${library.deletedFolderIds.size}")
            Text(status)
            TextButton(onClick={library=library.trashFolder("Sample folder");status="Moved to trash"}) { Text("Move sample folder to trash") }
            library.trashFolderRoots().forEach { folder ->
                TrashedFolderCard(folder,library.books.count { it.folder in library.folderSubtree(folder.id) },true,
                    onRestore={library=library.restoreFolder(folder.id);status="Restored sample folder"},
                    onDelete={confirm=folder.id})
            }
            TextButton(onClick={
                library=syncMerge(library,original)
                status="Merged old remote copy; active folders: ${library.folderTree().size}"
            }) { Text("Merge old remote copy") }
        }
    }
}
