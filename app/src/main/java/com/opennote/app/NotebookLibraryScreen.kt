package com.opennote.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

@Composable
fun NotebookLibraryScreen(notes: NoteViewModel) {
    val files = LocalFileActions.current
    val iconSize=notes.libraryIconSize
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("All notes") }
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableIntStateOf(2) }
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var listView by rememberSaveable { mutableStateOf(false) }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    /** The rail's folder button shows every folder as a tree, so nested folders are one tap away. */
    var browsingFolders by rememberSaveable { mutableStateOf(false) }
    /** Several notebooks can be chosen at once for moving, favoriting or trashing. */
    var selecting by rememberSaveable { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var chosenFolders by remember { mutableStateOf(emptySet<String>()) }
    fun toggleChosen(id: String) { chosen = if (id in chosen) chosen - id else chosen + id }
    fun toggleFolder(id: String) { chosenFolders = if (id in chosenFolders) chosenFolders - id else chosenFolders + id }
    fun stopSelecting() { selecting = false; chosen = emptySet(); chosenFolders = emptySet() }
    /** Chosen notebooks that are not inside a chosen folder; those move or go to Trash with their folder. */
    fun notebooksOutside(ids: Set<String>, folderIds: Set<String>): Set<String> {
        val scope = folderIds.flatMap(notes.library::folderSubtree).toSet()
        return ids.filter { id -> notes.library.books.firstOrNull { it.id == id }?.folder !in scope }.toSet()
    }
    fun showHome() {
        filter = "All notes"; folder = null; selectedTag = null; query = ""; searching = false; browsingFolders = false
    }
    val tags = remember(notes.library) { notes.library.tagCatalog() }
    LaunchedEffect(tags) {
        if (selectedTag != null && tags.none { notebookTagKey(it.name) == notebookTagKey(selectedTag!!) }) selectedTag = null
    }
    LaunchedEffect(notes.library.folders, notes.library.folderDetails) {
        if (folder != null && (folder !in notes.library.folders || notes.library.isFolderTrashed(folder!!))) folder = null
    }
    val folderScope = folder?.let { if (query.isBlank() && selectedTag == null) setOf(it) else notes.library.folderSubtree(it) }
    // Browsing (no search, all notes) shows this folder's own notebooks next to its subfolders, as in Notewise.
    val browsing = query.isBlank() && selectedTag == null && filter == "All notes"
    val candidates = notes.library.books.filter { book ->
        notes.library.isNotebookTrashed(book) == (filter == "Trash") && (filter != "Favorites" || book.favorite) &&
            (filter == "Trash" || selectedTag == null || book.hasTag(selectedTag!!)) &&
            (if (browsing) book.folder == folder.orEmpty() else folderScope == null || book.folder in folderScope)
    }
    val indexVersion = notes.searchIndexVersion
    val hits by key(query, candidates, indexVersion) {
        produceState(emptyMap<String, NotebookSearchHit>()) {
            if (query.isBlank()) return@produceState
            value = withContext(Dispatchers.IO) {
                buildMap {
                    for (book in candidates) {
                        ensureActive()
                        val hit = try { notebookSearchHit(book, query, notes::indexedText) { ensureActive() } }
                        catch (error: java.io.IOException) { null }
                        catch (error: IllegalArgumentException) { null }
                        if (hit != null) put(book.id, hit)
                    }
                }
            }
        }
    }
    val filtered = if (query.isBlank()) candidates else candidates.filter { it.id in hits }
    val books = when (sort) { 1 -> filtered.sortedBy { it.name.lowercase() }; 2 -> filtered.sortedByDescending { it.modified }; else -> filtered }
    // Subfolders shown as tiles; a folder counts as modified when anything inside it was.
    fun folderModified(item: FolderInfo): Long = notes.library.folderSubtree(item.id).let { tree ->
        maxOf(item.modified, notes.library.books.filter { it.folder in tree }.maxOfOrNull { it.modified } ?: 0L)
    }
    val matchingFolders = when {
        browsing -> notes.library.folderChildren(folder.orEmpty())
        filter == "All notes" && selectedTag == null && query.isNotBlank() ->
            notes.library.folderTree().filter { item ->
                item.id != folder && (folderScope == null || item.id in folderScope) &&
                    item.name.contains(query.trim(), ignoreCase = true)
            }
        else -> emptyList()
    }
    val folderTiles = matchingFolders.let { list ->
        when (sort) { 1 -> list.sortedBy { folderLabel(it.name).lowercase() }; 2 -> list.sortedByDescending(::folderModified); else -> list }
    }
    val trashedFolders = if (filter == "Trash") notes.library.trashFolderRoots().filter { it.name.contains(query.trim(), true) } else emptyList()
    var folderColor by rememberSaveable { mutableIntStateOf(FOLDER_COLORS.first()) }
    /** The style chosen in the folder's colour-and-style window; null follows the default style. */
    var folderStyleChoice by remember { mutableStateOf<FolderStyle?>(null) }
    fun openDialog(type: String, id: String? = null, value: String = "") {
        dialog = type; editingId = id; name = value
    }
    fun openFolder(id: String) {
        browsingFolders = false
        folder = id
        filter = "All notes"
        selectedTag = null
        query = ""
        searching = false
    }
    @Composable
    fun FolderActions(item: FolderInfo, close: () -> Unit) {
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.NOTES) }, text = { Text("Open") }, onClick = { close(); openFolder(item.id) })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PEN) }, text = { Text("Rename") },
            onClick = { close(); openDialog("Rename folder", item.id, item.name) })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.FILL) }, text = { Text("Colour and style") },
            onClick = { close(); folderColor = item.displayColor()
                folderStyleChoice = if (notes.hasOwnFolderStyle(item.id)) notes.folderStyle(item.id) else null
                openDialog("Folder colour", item.id) })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.MOVE) }, text = { Text("Move") }, onClick = { close(); openDialog("Move folder", item.id) })
        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TRASH) }, text = { Text("Move folder to trash") },
            onClick = { close(); openDialog("Trash folder", item.id) })
    }
    var creating by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(searching) { if (searching) searchFocus.requestFocus() }
    fun newFolder() { creating = false; folderColor = FOLDER_COLORS.first(); folderStyleChoice = null; openDialog("New folder") }
    LaunchedEffect(notes.libraryFolderRequest) {
        notes.libraryFolderRequest?.let { destination ->
            folder = destination.takeIf { it in notes.library.folders && !notes.library.isFolderTrashed(it) }
            filter = "All notes"
            selectedTag = null
            query = ""
            searching = false
            creating = false
            menu = false
            notes.consumeLibraryFolderRequest()
        }
    }
    LaunchedEffect(notes.newFolderParent) {
        notes.newFolderParent?.let { parent ->
            folder = parent.takeIf(String::isNotEmpty)
            filter = "All notes"
            selectedTag = null
            query = ""
            searching = false
            newFolder()
            notes.consumeNewFolderRequest()
        }
    }
    Scaffold(modifier = Modifier.notebookShortcuts(requestFocus = notes.showingLibrary || notes.library.selected == null) { shortcut ->
        if (!notes.ready || notes.operationBusy || dialog != null) false
        else when (shortcut) {
            NotebookShortcut.NEW_NOTE -> if (filter == "Trash") false else { notes.createCanvas(folder.orEmpty()); true }
            NotebookShortcut.NEW_FOLDER -> if (filter == "Trash") false else { newFolder(); true }
            NotebookShortcut.FIND -> { if (searching) searchFocus.requestFocus() else searching = true; true }
            else -> false
        }
    }, containerColor = MaterialTheme.colorScheme.surface, floatingActionButton = {
        if (filter != "Trash") HomeCreateButton(creating, notes.ready && !notes.operationBusy,
            onToggle = { creating = !creating }, onDismiss = { creating = false },
            onCanvas = { creating = false; notes.createCanvas(folder.orEmpty()) },
            onPdf = { creating = false; files.importPdfInFolder(folder.orEmpty()) },
            onRestore = { creating = false; files.restore() },
            onPhoto = { creating = false; files.takePhoto(folder.orEmpty()) },
            onScan = { creating = false; files.scanDocument(folder.orEmpty()) },
            onImages = { creating = false; files.importImages(folder.orEmpty()) },
            onFolder = ::newFolder,
            canCreateCanvas = notes.library.books.size < NotebookLibrary.MAX_BOOKS)
    }) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
          val wide = maxWidth >= 680.dp
          Row(Modifier.fillMaxSize()) {
            if (wide) HomeNavigationRail(onHome = { showHome() },
                onFavorites = { filter = "Favorites"; folder = null; browsingFolders = false },
                onFolders = { showHome(); browsingFolders = true }, onCreate = { creating = true },
                destination = if (filter == "Favorites") "Favorites" else if (browsingFolders || folder != null) "Folders" else if (filter == "All notes") "Home" else "")
            Column(Modifier.weight(1f).fillMaxHeight()) {
            Box {
                HomeHeaderBackdrop(Modifier.matchParentSize())
                Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(folder?.let(notes.library::folderName) ?: "Hey", style = MaterialTheme.typography.displaySmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Serif)
                            Text(if (folder != null) notes.library.folderPath(folder!!) else "What’s still on your mind?",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val searchOpen = searching || query.isNotEmpty()
                        IconButton(onClick = {
                            searching = !searchOpen
                            if (searchOpen) query = ""
                        }, modifier = Modifier.semantics { contentDescription = if (searchOpen) "Close search" else "Search notes" }) {
                            AppGlyph(if (searchOpen) AppIcon.CLOSE else AppIcon.SEARCH)
                        }
                        IconButton(onClick = { notes.showCloudDialog = true }, modifier = Modifier.semantics { contentDescription = "Google Drive sync: " + notes.cloudStatus }) {
                            AppGlyph(AppIcon.SYNC, color = if (notes.cloudNeedsAttention) MaterialTheme.colorScheme.error else LocalContentColor.current)
                        }
                        Box {
                            IconButton(onClick = { menu = true }, enabled = notes.ready, modifier = Modifier.semantics { contentDescription = "Files" }) { AppGlyph(AppIcon.MORE) }
                            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.IMPORT) }, text = { Text("Import PDF / Office") }, onClick = { menu = false; files.importPdfInFolder(folder.orEmpty()) })
                                val reader = LocalReader.current
                                if (reader != null) DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.EYE) }, text = { Text("Reader: PDFs from Google Drive") },
                                    onClick = { menu = false; reader.showLibrary(notes) })
                                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.IMPORT) }, text = { Text("Import notebook / restore backup") }, onClick = { menu = false; files.restore() })
                                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.EXPORT) }, text = { Text("Back up all notebooks") }, onClick = { menu = false; files.export("backup") })
                                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SYNC) }, text = { Text("Google Drive sync…") }, onClick = { menu = false; notes.showCloudDialog = true })
                                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.GRID) }, text = { Text("Icon size and folder style…") }, onClick = { menu = false; openDialog("Icon size") })
                                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.FOLDER) }, text = { Text("New folder") }, onClick = { menu = false; openDialog("New folder") })
                                if (filter != "Trash" && !browsingFolders) DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SELECT_ALL) }, text = { Text("Select") },
                                    enabled = books.isNotEmpty() || folderTiles.isNotEmpty(), onClick = { menu = false; selecting = true; chosen = emptySet(); chosenFolders = emptySet() })
                                if (folder != null) {
                                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PEN) }, text = { Text("Rename folder") },onClick = { openDialog("Rename folder",folder,notes.library.folderName(folder!!));menu = false })
                                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.MOVE) }, text = { Text("Move folder") },onClick = { openDialog("Move folder",folder);menu = false })
                                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TRASH) }, text = { Text("Move folder to trash") },onClick = { openDialog("Trash folder",folder);menu = false })
                                }
                            }
                        }
                    }
                    if (searching || query.isNotEmpty()) OutlinedTextField(query, { query = it }, singleLine = true,
                        placeholder = { Text("Search your notes") },
                        leadingIcon = { InterfaceGlyph(InterfaceIcon.SEARCH) },
                        shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(top = 12.dp).focusRequester(searchFocus),
                        trailingIcon = { if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("Clear") } })
                    if (notes.cloudNeedsAction) CloudAttentionBanner(notes.cloudStatus, onDetails = { notes.showCloudDialog = true },
                        onSyncNow = notes::syncNow)
                    if (filter != "Trash") LibraryTagFilters(tags, selectedTag) { tag ->
                        selectedTag = tag
                        if (tag != null) { folder = null; filter = "All notes" }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("All notes", "Favorites", "Trash").forEach { label ->
                            FilterChip(selected = filter == label && folder == null,
                                onClick = { if (label == "All notes") showHome() else { filter = label; folder = null } }, label = { Text(label) })
                        }
                    }
                    if (folder != null) Row(Modifier.horizontalScroll(rememberScrollState()),verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { showHome() },modifier = Modifier.semantics { contentDescription = "Open library root" }) { Text("All notes") }
                        notes.library.folderAncestors(folder!!).forEach { item ->
                            AppGlyph(AppIcon.NEXT)
                            TextButton(onClick = { folder = item.id }) { Text(item.name) }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (folder != null) TextButton(onClick = { folder = notes.library.folderInfo(folder!!)?.parentId?.ifEmpty { null } },
                    modifier = Modifier.semantics { contentDescription = "Back to the parent folder" }) {
                    AppActionLabel(AppIcon.BACK, notes.library.folderInfo(folder!!)?.parentId?.ifEmpty { null }?.let(notes.library::folderName) ?: "Home")
                }
                var sortMenu by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { sortMenu = true }) { AppActionLabel(AppIcon.SORT, listOf("Date created", "Name", "Last modified")[sort]) }
                    DropdownMenu(sortMenu, onDismissRequest = { sortMenu = false }) {
                        listOf("Date created", "Name", "Last modified").forEachIndexed { index, label ->
                            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SORT) }, text = { Text(label) }, trailingIcon = { if (sort == index) AppGlyph(AppIcon.CHECK) },
                                onClick = { sort = index; sortMenu = false })
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Text("${folderTiles.size.takeIf { it > 0 }?.let { "$it folders · " } ?: ""}${books.size} notebooks",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconToggleButton(checked = listView, onCheckedChange = { listView = it },
                    modifier = Modifier.semantics { contentDescription = if (listView) "Switch to grid view" else "Switch to list view" }) {
                    InterfaceGlyph(if (listView) InterfaceIcon.GRID else InterfaceIcon.LIST)
                }
            }
            // Routine "Saving…/Saved" messages are not shown here: the row appearing and disappearing made the tiles jump.
            if (notes.failed || !notes.ready && notes.status.isNotEmpty()) Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(notes.status, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                if (notes.failed) TextButton(onClick = notes::retry) { Text("Retry") }
            }
            if (selecting && filter != "Trash" && !browsingFolders) {
                val visibleIds = books.map { it.id }
                val visibleFolderIds = folderTiles.map { it.id }
                val visibleChosen = chosen.intersect(visibleIds.toSet())
                val visibleChosenFolders = chosenFolders.intersect(visibleFolderIds.toSet())
                val allChosen = visibleChosen.size == visibleIds.size && visibleChosenFolders.size == visibleFolderIds.size
                LibrarySelectionBar(visibleChosen.size + visibleChosenFolders.size,
                    allChosen = (visibleIds.isNotEmpty() || visibleFolderIds.isNotEmpty()) && allChosen,
                    enabled = notes.ready && (visibleChosen.isNotEmpty() || visibleChosenFolders.isNotEmpty()),
                    favoriteEnabled = notes.ready && visibleChosen.isNotEmpty(),
                    onSelectAll = {
                        if (allChosen) { chosen = chosen - visibleIds.toSet(); chosenFolders = chosenFolders - visibleFolderIds.toSet() }
                        else { chosen = chosen + visibleIds; chosenFolders = chosenFolders + visibleFolderIds }
                    },
                    onFavorite = { notes.metadata(visibleChosen, favorite = !books.filter { it.id in visibleChosen }.all { it.favorite }) },
                    onMove = { chosen = visibleChosen; chosenFolders = visibleChosenFolders; openDialog("Move selected") },
                    onTrash = {
                        notes.metadata(notebooksOutside(visibleChosen, visibleChosenFolders), trashed = true)
                        notes.trashFolders(visibleChosenFolders)
                        stopSelecting()
                    },
                    onDone = ::stopSelecting)
            }
            if (filter == "Trash" && (notes.library.books.any { notes.library.isNotebookTrashed(it) } || notes.library.trashFolderRoots().isNotEmpty())) {
                TextButton(enabled = notes.ready, onClick = { openDialog("Empty trash") }, modifier = Modifier.padding(horizontal = 20.dp)) {
                    AppActionLabel(AppIcon.TRASH, "Empty trash")
                }
            }
            if (!notes.ready && !notes.failed) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (browsingFolders && notes.ready) FolderBrowser(notes.library, Modifier.weight(1f), onOpen = ::openFolder, onNewFolder = ::newFolder)
            if (!browsingFolders && notes.ready && books.isEmpty() && folderTiles.isEmpty() && trashedFolders.isEmpty()) Column(Modifier.fillMaxWidth().weight(1f).padding(24.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    InterfaceGlyph(if (filter == "Trash") InterfaceIcon.TRASH else InterfaceIcon.NOTES,
                        Modifier.padding(24.dp).size(40.dp), MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(20.dp))
                Text(if (query.isNotBlank()) "No matching notes" else if (filter == "Trash") "Trash is empty" else if (filter == "Favorites") "No favorites yet" else "Your next idea starts here",
                    style = MaterialTheme.typography.titleLarge)
                Text(if (query.isNotBlank()) "Try another name, tag or phrase." else if (filter == "Favorites") "Mark a notebook as a favorite to find it here." else if (filter == "Trash") "Folders and notebooks you remove will appear here." else "Create a notebook or import a PDF to get started.",
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (query.isBlank() && filter == "All notes") TextButton(onClick = { openDialog("New notebook") }) { Text("Create notebook") }
            }
            if (!browsingFolders && !listView && browsing && (books.isNotEmpty() || folderTiles.isNotEmpty())) LazyVerticalGrid(GridCells.Adaptive(iconSize.tileWidth.dp), Modifier.weight(1f),
                contentPadding = PaddingValues(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 120.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(folderTiles, key = { "folder:" + it.id }) { item ->
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopStart) {
                        FolderTile(item, notes.library.books.count { !notes.library.isNotebookTrashed(it) && it.folder in notes.library.folderSubtree(item.id) },
                            onOpen = { if (selecting) toggleFolder(item.id) else openFolder(item.id) }, iconSize=iconSize,
                            style = notes.folderStyle(item.id), tall = notes.libraryFolderTall) { close ->
                            FolderActions(item, close)
                        }
                        if (selecting) SelectionCheck(item.id in chosenFolders, item.name, Modifier.align(Alignment.TopStart)) { toggleFolder(item.id) }
                    }
                }
                items(books, key = { it.id }) { book ->
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopStart) {
                        NotebookTile(book, notes.ready, onOpen = { if (selecting) toggleChosen(book.id) else notes.openNotebook(book.id) }, iconSize=iconSize) { close ->
                            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.NOTES) }, text = { Text("Open") }, onClick = { close(); notes.openNotebook(book.id) })
                            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SPLIT) }, text = { Text("Open in split view") }, onClick = { close(); notes.openInSplitView(book.id) })
                            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PEN) }, text = { Text("Rename") }, onClick = { close(); openDialog("Rename notebook", book.id, book.name) })
                            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.STAR) }, text = { Text(if (book.favorite) "Remove favorite" else "Add favorite") },
                                onClick = { close(); notes.metadata(book.id, favorite = !book.favorite) })
                            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.MOVE) }, text = { Text("Move to folder") }, onClick = { close(); openDialog("Move to folder", book.id) })
                            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TAG) }, text = { Text("Edit tags") }, onClick = { close(); openDialog("Edit tags", book.id, book.tags) })
                            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.COPY) }, text = { Text("Duplicate") }, enabled = notes.library.books.size < NotebookLibrary.MAX_BOOKS,
                                onClick = { close(); notes.duplicateNotebook(book.id) })
                            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TRASH) }, text = { Text("Move to trash") }, onClick = { close(); notes.metadata(book.id, trashed = true) })
                        }
                        if (selecting) SelectionCheck(book.id in chosen, book.name, Modifier.align(Alignment.TopStart)) { toggleChosen(book.id) }
                    }
                }
            }
            if (!browsingFolders && (listView || !browsing) && (books.isNotEmpty() || trashedFolders.isNotEmpty() || folderTiles.isNotEmpty()))
                LazyVerticalGrid(if (listView) GridCells.Fixed(1) else GridCells.Adaptive(iconSize.tileWidth.dp), Modifier.weight(1f),
                contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(trashedFolders, key = { "trash-folder:" + it.id }) { item ->
                    TrashedFolderCard(item, notes.library.books.count { it.folder in notes.library.folderSubtree(item.id) }, notes.ready,
                        onRestore = { notes.restoreFolder(item.id) }, onDelete = { openDialog("Delete folder permanently", item.id) })
                }
                items(folderTiles, key = { "folder:" + it.id }) { item ->
                    OutlinedCard(onClick = { if (selecting) toggleFolder(item.id) else openFolder(item.id) }, shape = RoundedCornerShape(16.dp)) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            if (selecting) Checkbox(item.id in chosenFolders, onCheckedChange = { toggleFolder(item.id) },
                                modifier = Modifier.semantics { contentDescription = (if (item.id in chosenFolders) "Deselect " else "Select ") + item.name })
                            Box(Modifier.size((when(iconSize) { LibraryIconSize.SMALL -> 32;LibraryIconSize.MEDIUM -> 40;LibraryIconSize.LARGE -> 52 }).dp).background(androidx.compose.ui.graphics.Color(item.displayColor()), RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center) { Text(folderBadge(item.name), color = androidx.compose.ui.graphics.Color.White) }
                            Column(Modifier.weight(1f)) {
                                Text(folderLabel(item.name), style = MaterialTheme.typography.titleMedium)
                                if (query.isNotBlank() && item.parentId.isNotEmpty()) {
                                    Text(notes.library.folderPath(item.parentId), style = MaterialTheme.typography.bodySmall)
                                }
                                Text("Folder · ${notes.library.books.count { !notes.library.isNotebookTrashed(it) && it.folder in notes.library.folderSubtree(item.id) }} notebooks",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            var menu by remember(item.id) { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = "Folder actions" }) {
                                    InterfaceGlyph(InterfaceIcon.MORE)
                                }
                                DropdownMenu(menu, { menu = false }) { FolderActions(item) { menu = false } }
                            }
                        }
                    }
                }
                items(books, key = { it.id }) { book ->
                    var bookMenu by remember { mutableStateOf(false) }
                    val hit = hits[book.id]
                    OutlinedCard(onClick = { if (selecting && !notes.library.isNotebookTrashed(book)) toggleChosen(book.id)
                        else if (notes.library.isNotebookTrashed(book)) bookMenu = true else {
                        notes.openNotebookAt(book.id, hit?.pageIndex)
                    } },
                        enabled = notes.ready, shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        if (!listView) {
                            val preview = rememberNotebookPage(book, hit?.pageIndex ?: book.notebook.current)
                            Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 12.dp, end = 14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(preview?.template?.label.orEmpty(), style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (book.favorite) InterfaceGlyph(InterfaceIcon.STAR, Modifier.size(16.dp), MaterialTheme.colorScheme.primary)
                            }
                            PageThumbnail(preview ?: NoteDocument(), Modifier.fillMaxWidth().height(iconSize.previewHeight.dp).padding(14.dp))
                        }
                        if (notes.library.isNotebookTrashed(book)) TrashItemActions(notes.ready,
                            onRestore = { notes.metadata(book.id, trashed = false) },
                            onDelete = { openDialog("Delete permanently", book.id) })
                        Row(Modifier.padding(start = 16.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (selecting && !notes.library.isNotebookTrashed(book)) Checkbox(book.id in chosen, onCheckedChange = { toggleChosen(book.id) },
                                modifier = Modifier.semantics { contentDescription = (if (book.id in chosen) "Deselect " else "Select ") + book.name })
                            Column(Modifier.weight(1f)) {
                                Text(highlightedSearchText((if (book.favorite) "\u2605 " else "") + book.name, query), maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                                Text("${book.pageCount} pages" + if (book.folder.isNotEmpty()) " / ${notes.library.folderPath(book.folder)}" else "",
                                    maxLines = 1, style = MaterialTheme.typography.bodySmall)
                                if (book.tags.isNotEmpty()) Text(book.tags, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                if (hit != null) {
                                    hit.pageIndex?.let { Text("Page ${it + 1}", style = MaterialTheme.typography.labelSmall) }
                                    Text(highlightedSearchText(hit.excerpt, query), maxLines = 3,
                                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Box {
                                TextButton(onClick = { bookMenu = true },
                                    modifier = Modifier.semantics { contentDescription = "Options for ${book.name}" }) { InterfaceGlyph(InterfaceIcon.MORE) }
                                DropdownMenu(bookMenu, onDismissRequest = { bookMenu = false }) {
                                    if (notes.library.isNotebookTrashed(book)) {
                                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.RESTORE) }, text = { Text("Restore") }, onClick = { notes.metadata(book.id, trashed = false); bookMenu = false })
                                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TRASH) }, text = { Text("Delete permanently") }, onClick = { openDialog("Delete permanently", book.id); bookMenu = false })
                                    } else {
                                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PEN) }, text = { Text("Rename") }, onClick = { openDialog("Rename notebook", book.id, book.name); bookMenu = false })
                                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.STAR) }, text = { Text(if (book.favorite) "Remove favorite" else "Add favorite") },
                                            onClick = { notes.metadata(book.id, favorite = !book.favorite); bookMenu = false })
                                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SPLIT) }, text = { Text("Open in split view") },
                                            onClick = { bookMenu = false; notes.openInSplitView(book.id) })
                                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.MOVE) }, text = { Text("Move to folder") }, onClick = { openDialog("Move to folder", book.id); bookMenu = false })
                                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TAG) }, text = { Text("Edit tags") }, onClick = { openDialog("Edit tags", book.id, book.tags); bookMenu = false })
                                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.COPY) }, text = { Text("Duplicate") }, enabled = notes.library.books.size < NotebookLibrary.MAX_BOOKS,
                                            onClick = { notes.duplicateNotebook(book.id); bookMenu = false })
                                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TRASH) }, text = { Text("Move to trash") }, onClick = { notes.metadata(book.id, trashed = true); bookMenu = false })
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
          }
        }
    }
    if (dialog == "Move to folder" || dialog == "Move folder" || dialog == "Move selected") AlertDialog(onDismissRequest = { dialog = null }, title = { Text(dialog.orEmpty()) },
        text = { Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
            val excluded = when (dialog) {
                "Move folder" -> editingId?.let(notes.library::folderSubtree).orEmpty()
                "Move selected" -> chosenFolders.flatMap(notes.library::folderSubtree).toSet()
                else -> emptySet()
            }
            (listOf("") + notes.library.folderTree().map { it.id }.filterNot { it in excluded }).forEach { item -> TextButton(onClick = {
                if (dialog == "Move selected") { notes.metadata(notebooksOutside(chosen, chosenFolders), folder = item); notes.moveFolders(chosenFolders, item); stopSelecting() }
                else editingId?.let { if (dialog == "Move folder") notes.moveFolder(it,item) else notes.metadata(it,folder = item) }
                dialog = null
            }) { Text(if (item.isEmpty()) "Library root" else notes.library.folderPath(item)) } }
        } },confirmButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } })
    else if (dialog == "Trash folder") AlertDialog(onDismissRequest = { dialog = null },title = { Text("Move folder to trash?") },
        text = { Text("This folder, its subfolders and their notebooks will move to Trash. You can restore them later.") },
        confirmButton = { TextButton(onClick = {
            editingId?.let { id ->
                val parent = notes.library.folderInfo(id)?.parentId.orEmpty()
                notes.trashFolder(id)
                if (folder == id) folder = parent.ifEmpty { null }
            };dialog = null
        }) { Text("Move to trash") } },dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } })
    else if (dialog == "Delete folder permanently" || dialog == "Empty trash") TrashConfirmationDialog(
        title = if (dialog == "Empty trash") "Empty trash?" else "Delete folder permanently?",
        message = if (dialog == "Empty trash") "All folders and notebooks in Trash will be permanently deleted. This cannot be undone."
            else "This folder, all its subfolders and their notebooks will be permanently deleted. This cannot be undone.",
        enabled = notes.ready, onConfirm = {
            if (dialog == "Empty trash") notes.emptyTrash() else editingId?.let(notes::deleteTrashedFolder)
            dialog = null
        }, onDismiss = { dialog = null })
    else if (dialog == "Folder colour") AlertDialog(onDismissRequest = { dialog = null }, title = { Text("Colour and style") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            FolderColorPicker(folderColor) { folderColor = it }
            FolderStylePicker(folderStyleChoice, notes.libraryFolderStyle, notes.libraryFolderTall, folderColor,
                editingId?.let { folderBadge(notes.library.folderName(it)) }.orEmpty()) { folderStyleChoice = it }
        } },
        confirmButton = { TextButton(onClick = { editingId?.let { notes.colorFolder(it, folderColor); notes.setFolderStyle(it, folderStyleChoice) }; dialog = null }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } })
    else if (dialog == "Delete permanently") AlertDialog(onDismissRequest = { dialog = null },
        title = { Text("Delete permanently?") }, text = { Text("All pages in this notebook will be removed. This cannot be undone.") },
        confirmButton = { TextButton(onClick = { editingId?.let(notes::deleteNotebook); dialog = null }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } })
    else if (dialog == "Icon size") AlertDialog(onDismissRequest = { dialog = null }, title = { Text("Icon size and folder style") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Folder and notebook icons",style=MaterialTheme.typography.bodyMedium)
            LibraryIconSize.entries.forEach { size ->
                Row(Modifier.fillMaxWidth().heightIn(min=48.dp).selectable(selected=iconSize==size,role=Role.RadioButton,
                    onClick={ notes.selectLibraryIconSize(size) }).padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
                    RadioButton(selected=iconSize==size,onClick=null)
                    Text(size.label,Modifier.padding(start=12.dp))
                }
            }
            Text("Folder shape",Modifier.padding(top=16.dp),style=MaterialTheme.typography.bodyMedium)
            listOf(false to "Wide", true to "Tall").forEach { (tall, label) ->
                Row(Modifier.fillMaxWidth().heightIn(min=48.dp).selectable(selected=notes.libraryFolderTall==tall,role=Role.RadioButton,
                    onClick={ notes.selectLibraryFolderTall(tall) }).padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
                    RadioButton(selected=notes.libraryFolderTall==tall,onClick=null)
                    Text(label,Modifier.padding(start=12.dp))
                }
            }
            Text("Folder style",Modifier.padding(top=16.dp,bottom=8.dp),style=MaterialTheme.typography.bodyMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                FolderStyle.entries.forEach { style ->
                    val chosen = notes.libraryFolderStyle == style
                    Column(Modifier.clip(RoundedCornerShape(12.dp))
                        .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                        .selectable(selected=chosen,role=Role.RadioButton,onClick={ notes.selectLibraryFolderStyle(style) })
                        .padding(10.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        FolderArt(style, androidx.compose.ui.graphics.Color(FOLDER_COLORS[1]), "A", 7, 72, notes.libraryFolderTall)
                        Text(style.label,Modifier.padding(top=6.dp),style=MaterialTheme.typography.labelLarge)
                    }
                }
            }
        } }, confirmButton = { TextButton(onClick={ dialog=null }) { Text("Done") } })
    else if (dialog != null) AlertDialog(onDismissRequest = { dialog = null }, title = { Text(dialog.orEmpty()) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            OutlinedTextField(name, { if (it.length <= if (dialog == "Edit tags") 500 else 80) name = it },
                label = { Text(if (dialog == "Edit tags") "Tags, separated by commas" else "Name") }, singleLine = true,
                supportingText = if (dialog == "New folder") {{ Text("Start the name with an emoji to show it on the folder.") }} else null)
            if (dialog == "New folder") {
                FolderColorPicker(folderColor) { folderColor = it }
                FolderStylePicker(folderStyleChoice, notes.libraryFolderStyle, notes.libraryFolderTall, folderColor,
                    folderBadge(name.ifBlank { "A" })) { folderStyleChoice = it }
            }
        } },
        confirmButton = { TextButton(enabled = notes.ready && (dialog == "Edit tags" || NotebookLibrary.validName(name.trim())), onClick = {
            when (dialog) {
                "New notebook" -> notes.createNotebook(name,folder.orEmpty())
                "Rename notebook" -> editingId?.let { notes.renameNotebook(it, name) }
                "New folder" -> {
                    val parent = folder.orEmpty()
                    val before = notes.library.folders.toSet()
                    notes.addFolder(name,parent,folderColor)
                    notes.library.folders.firstOrNull { it !in before }?.let { notes.setFolderStyle(it, folderStyleChoice) }
                    filter = "All notes"
                }
                "Rename folder" -> editingId?.let { notes.renameFolder(it,name) }
                "Edit tags" -> editingId?.let { notes.metadata(it, tags = name) }
            }
            dialog = null
        }) { Text("Save") } }, dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } })
}

@Composable
private fun LibraryDestination(label: String, icon: InterfaceIcon, selected: Boolean, count: Int, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            InterfaceGlyph(icon, color = LocalContentColor.current)
            Text(label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            Text("$count", style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** A stalled Drive sync stays visible on the library screen instead of only inside the sync dialog. */
@Composable
private fun CloudAttentionBanner(status: String, onDetails: () -> Unit, onSyncNow: () -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(top = 12.dp), shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            AppGlyph(AppIcon.SYNC)
            Text(status, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = onDetails) { Text("Details") }
            TextButton(onClick = onSyncNow) { Text("Sync now") }
        }
    }
}

/** Every folder as an indented tree with its notebook count; tapping a row opens that folder. */
@Composable
private fun FolderBrowser(library: NotebookLibrary, modifier: Modifier, onOpen: (String) -> Unit, onNewFolder: () -> Unit) {
    val folders = remember(library) { library.folderTree() }
    if (folders.isEmpty()) {
        Column(modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("No folders yet", style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onNewFolder) { Text("New folder") }
        }
        return
    }
    val counts = remember(library) {
        folders.associate { item ->
            val scope = library.folderSubtree(item.id)
            item.id to library.books.count { !library.isNotebookTrashed(it) && it.folder in scope }
        }
    }
    androidx.compose.foundation.lazy.LazyColumn(modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 120.dp)) {
        items(folders.size, key = { "folder-tree:" + folders[it].id }) { index ->
            val item = folders[index]
            val depth = (library.folderAncestors(item.id).size - 1).coerceAtLeast(0)
            val count = counts[item.id] ?: 0
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .clickable { onOpen(item.id) }
                .semantics { contentDescription = "Folder ${item.name}, $count notebooks" }
                .padding(start = (12 + depth * 24).dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Surface(Modifier.size(32.dp), shape = RoundedCornerShape(8.dp), color = androidx.compose.ui.graphics.Color(item.displayColor()),
                    contentColor = androidx.compose.ui.graphics.Color.White) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(folderBadge(item.name), style = MaterialTheme.typography.titleSmall)
                    }
                }
                Text(folderLabel(item.name), Modifier.weight(1f).padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (count == 1) "1 notebook" else "$count notebooks", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Actions for the notebooks and folders chosen in selection mode; Favorite applies to notebooks only. */
@Composable
private fun LibrarySelectionBar(count: Int, allChosen: Boolean, enabled: Boolean, favoriteEnabled: Boolean, onSelectAll: () -> Unit,
    onFavorite: () -> Unit, onMove: () -> Unit, onTrash: () -> Unit, onDone: () -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("$count selected", Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = onSelectAll) { Text(if (allChosen) "Deselect all" else "Select all") }
            TextButton(onClick = onFavorite, enabled = favoriteEnabled) { AppActionLabel(AppIcon.STAR, "Favorite") }
            TextButton(onClick = onMove, enabled = enabled) { AppActionLabel(AppIcon.MOVE, "Move to folder") }
            TextButton(onClick = onTrash, enabled = enabled) { AppActionLabel(AppIcon.TRASH, "Move to trash") }
            TextButton(onClick = onDone) { Text("Done") }
        }
    }
}

@Composable
private fun SelectionCheck(checked: Boolean, name: String, modifier: Modifier, onToggle: () -> Unit) {
    Surface(modifier.padding(6.dp), shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surface, shadowElevation = 2.dp) {
        Checkbox(checked, onCheckedChange = { onToggle() },
            modifier = Modifier.semantics { contentDescription = (if (checked) "Deselect " else "Select ") + name })
    }
}

/** Style choices for one folder; null means it follows the default style. */
@Composable
private fun FolderStylePicker(selected: FolderStyle?, defaultStyle: FolderStyle, tall: Boolean, color: Int, badge: String,
    onPick: (FolderStyle?) -> Unit) {
    Text("Style", Modifier.padding(top = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf<FolderStyle?>(null) + FolderStyle.entries).forEach { style ->
            val chosen = selected == style
            Column(Modifier.clip(RoundedCornerShape(12.dp))
                .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                .selectable(selected = chosen, role = Role.RadioButton, onClick = { onPick(style) })
                .padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                FolderArt(style ?: defaultStyle, androidx.compose.ui.graphics.Color(color), badge, 0, 64, tall)
                Text(style?.label ?: "Default", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
