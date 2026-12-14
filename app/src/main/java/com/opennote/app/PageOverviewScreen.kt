package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private enum class PagesTab(val label: String) { ALL("All pages"), BOOKMARKS("Bookmarks"), OUTLINE("Outline") }

/** Notewise-style page panel: thumbnails of all pages, bookmarked pages, and the outline. */
@Composable
fun PageOverviewScreen(notes: NoteViewModel) {
    val files = LocalFileActions.current
    var tab by rememberSaveable { mutableStateOf(PagesTab.ALL) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selectedPages by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    var confirmBulkDelete by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf<Int?>(null) }
    var headingIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var movingPages by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    val notebook = notes.notebook
    val canAdd = notes.ready && notebook.pages.size < NotebookCodec.MAX_PAGES
    val visible = notebook.pages.withIndex().filter { tab != PagesTab.BOOKMARKS || it.value.bookmarked }
    LaunchedEffect(notes.library.selectedId, notebook.pages) {
        selectedPages = emptyList(); movingPages = emptyList()
        confirmBulkDelete = false; confirmDelete = null
    }
    val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = notebook.current)
    // Drag and drop (All pages): hold a page, drag it over another and let go to move it there.
    var dragFrom by remember { mutableStateOf<Int?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var dropOn by remember { mutableStateOf<Int?>(null) }
    var autoScroll by remember { mutableFloatStateOf(0f) }
    fun updateDrop() {
        val from = dragFrom ?: return
        val items = gridState.layoutInfo.visibleItemsInfo
        val own = items.firstOrNull { it.key == from } ?: return
        val x = own.offset.x + own.size.width / 2f + dragOffset.x
        val y = own.offset.y + own.size.height / 2f + dragOffset.y
        dropOn = items.firstOrNull { x >= it.offset.x && x <= it.offset.x + it.size.width && y >= it.offset.y && y <= it.offset.y + it.size.height }?.key as? Int
        // Near the top or bottom edge the list scrolls, so pages far away can be reached.
        val height = gridState.layoutInfo.viewportSize.height.toFloat()
        autoScroll = when { y < height * 0.08f -> -18f; y > height * 0.92f -> 18f; else -> 0f }
    }
    LaunchedEffect(dragFrom) {
        while (dragFrom != null) {
            if (autoScroll != 0f) {
                val moved = gridState.scrollBy(autoScroll)
                dragOffset += Offset(0f, moved)
                updateDrop()
            }
            kotlinx.coroutines.delay(16)
        }
    }
    val tablet = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() >= 600.dp }
    Dialog(onDismissRequest = notes::closePages, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val buttonSize = if (tablet) 40.dp else 34.dp
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(vertical = 8.dp),
            contentAlignment = Alignment.Center) {
        Surface(Modifier.widthIn(max = 840.dp).fillMaxWidth(if (tablet) .8f else .96f).fillMaxHeight()
            .semantics { contentDescription = "Page overview" },
            shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    var filters by remember { mutableStateOf(false) }
                    Box(Modifier.weight(1f)) {
                        TextButton(onClick = { filters = true }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            AppGlyph(when (tab) {
                                PagesTab.ALL -> AppIcon.GRID
                                PagesTab.BOOKMARKS -> AppIcon.BOOKMARK
                                PagesTab.OUTLINE -> AppIcon.OUTLINE
                            }, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            AppGlyph(AppIcon.CHEVRON_DOWN, Modifier.size(16.dp))
                        }
                        DropdownMenu(filters, { filters = false }, shape = RoundedCornerShape(16.dp)) {
                            PagesTab.entries.forEach { item ->
                                DropdownMenuItem(text = { Text(item.label) },
                                    trailingIcon = { if (tab == item) AppGlyph(AppIcon.CHECK) },
                                    onClick = { tab = item; filters = false; selecting = false; selectedPages = emptyList() })
                            }
                        }
                    }
                    ToolbarButton(ToolbarIcon.ADD, "Add page", enabled = canAdd, size = buttonSize) { notes.insertPage(notebook.pages.size) }
                    ToolbarButton(ToolbarIcon.SELECT, if (selecting) "Done selecting pages" else "Select pages", selected = selecting,
                        enabled = tab != PagesTab.OUTLINE, size = buttonSize) { selecting = !selecting; selectedPages = emptyList() }
                    ToolbarButton(ToolbarIcon.UNDO, "Undo", enabled = notes.canUndo, size = buttonSize, onClick = notes::undo)
                    ToolbarButton(ToolbarIcon.REDO, "Redo", enabled = notes.canRedo, size = buttonSize, onClick = notes::redo)
                    ToolbarButton(ToolbarIcon.CLOSE, "Back to note", size = buttonSize, onClick = notes::closePages)
                }
                HorizontalDivider()
                if (selecting) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("${selectedPages.size} selected", style = MaterialTheme.typography.labelLarge)
                    TextButton(onClick = { selectedPages = visible.map { it.index } }) { Text("Select all") }
                    TextButton(enabled = selectedPages.isNotEmpty(), onClick = {
                        files.export("pdf:${selectedPages.sorted().joinToString(",")}")
                    }) { Text("Export PDF") }
                    TextButton(enabled = selectedPages.isNotEmpty(), onClick = { notes.shareExport("pdf", selectedPages.sorted()) }) { Text("Share") }
                    TextButton(enabled = notes.ready && selectedPages.isNotEmpty() && notebook.pages.size + selectedPages.size <= NotebookCodec.MAX_PAGES,
                        onClick = { notes.duplicatePages(selectedPages.toSet()); selecting = false; selectedPages = emptyList() }) { Text("Duplicate") }
                    TextButton(enabled = notes.ready && !notes.operationBusy && selectedPages.isNotEmpty(),
                        onClick = { confirmBulkDelete = true }) { Text("Delete") }
                    TextButton(enabled = notes.ready && !notes.operationBusy && selectedPages.isNotEmpty(),
                        onClick = { movingPages = selectedPages.sorted() }) { Text("Move to…") }
                }
                if (tab == PagesTab.OUTLINE) OutlinePanel(notes, Modifier.weight(1f).padding(16.dp)) { headingIndex = it }
                else {
                    if (visible.isEmpty()) Text(if (tab == PagesTab.BOOKMARKS) "No bookmarked pages yet. Tap the bookmark beside a page number to add one."
                        else "No pages", Modifier.padding(24.dp), style = MaterialTheme.typography.bodyMedium)
                    LazyVerticalGrid(columns = GridCells.Adaptive(if (tablet) 128.dp else 100.dp), state = gridState,
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp), contentPadding = PaddingValues(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(visible, key = { _, entry -> entry.index }) { _, entry ->
                            val index = entry.index
                            val page = entry.value
                            val current = index == notebook.current
                            val chosen = index in selectedPages
                            val dragging = dragFrom == index
                            Column(Modifier.zIndex(if (dragging) 1f else 0f).graphicsLayer {
                                if (dragging) { translationX = dragOffset.x; translationY = dragOffset.y; alpha = 0.9f; shadowElevation = 16f }
                            }.pointerInput(index, tab, selecting, notes.ready) {
                                if (tab == PagesTab.ALL && !selecting && notes.ready) detectDragGesturesAfterLongPress(
                                    onDragStart = { dragFrom = index; dragOffset = Offset.Zero; dropOn = index },
                                    onDrag = { change, amount -> change.consume(); dragOffset += amount; updateDrop() },
                                    onDragEnd = {
                                        val target = dropOn
                                        if (target != null && target != index) notes.movePage(index, target)
                                        dragFrom = null; dropOn = null; autoScroll = 0f
                                    },
                                    onDragCancel = { dragFrom = null; dropOn = null; autoScroll = 0f })
                            }.let { if (dropOn == index && dragFrom != null && !dragging) it.scale(0.92f) else it },
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                Surface(Modifier.width(if (tablet) 86.dp else 78.dp)
                                    .aspectRatio((page.pageSize.width / page.pageSize.height).coerceIn(.48f, 2f)),
                                    shape = RoundedCornerShape(6.dp), shadowElevation = 3.dp) {
                                    Box {
                                        PageThumbnail(page, Modifier.fillMaxSize()
                                            .semantics { contentDescription = "Page ${index + 1} thumbnail" }
                                            .clip(RoundedCornerShape(6.dp))
                                            .border(if (current || chosen) 3.dp else 1.dp,
                                                if (current || chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                                RoundedCornerShape(6.dp))
                                            .clickable(enabled = notes.ready, role = Role.Button,
                                                onClickLabel = if (selecting) "Select page ${index + 1}" else "Open page ${index + 1}") {
                                                if (selecting) selectedPages = if (chosen) selectedPages - index else selectedPages + index
                                                else notes.openPage(index)
                                            })
                                        if (selecting) Checkbox(chosen, onCheckedChange = { checked ->
                                            selectedPages = if (checked) (selectedPages + index).distinct() else selectedPages - index
                                        }, modifier = Modifier.align(Alignment.TopStart))
                                    }
                                }
                                if (selecting) Text("${index + 1}", Modifier.padding(8.dp))
                                else {
                                    var menu by remember { mutableStateOf(false) }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { notes.togglePageBookmark(index) }, enabled = notes.ready,
                                        modifier = Modifier.size(48.dp).minimumInteractiveComponentSize().semantics {
                                            contentDescription = if (page.bookmarked) "Remove bookmark from page ${index + 1}" else "Bookmark page ${index + 1}"
                                            this.selected = page.bookmarked
                                        }) {
                                        ToolbarGlyph(if (page.bookmarked) ToolbarIcon.BOOKMARKED else ToolbarIcon.BOOKMARK,
                                            if (page.bookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Box {
                                        Row(Modifier.clickable(enabled = notes.ready, role = Role.Button) { menu = true }
                                            .semantics { contentDescription = "Page ${index + 1} actions" }
                                            .minimumInteractiveComponentSize()
                                            .padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text("${index + 1}", style = MaterialTheme.typography.labelLarge)
                                            AppGlyph(AppIcon.CHEVRON_DOWN, Modifier.size(16.dp))
                                        }
                                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false },
                                            shape = RoundedCornerShape(18.dp), containerColor = MaterialTheme.colorScheme.surface) {
                                            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.OUTLINE) }, text = { Text(if (page.heading == null) "Add to outline" else "Edit outline entry") },
                                                onClick = { menu = false; headingIndex = index })
                                            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.COPY) }, text = { Text("Duplicate") }, enabled = canAdd,
                                                onClick = { menu = false; notes.duplicatePage(index) })
                                            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.ROTATE_LEFT) }, text = { Text("Rotate left") }, onClick = { menu = false; notes.rotatePage(index, false) })
                                            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.ROTATE_RIGHT) }, text = { Text("Rotate right") }, onClick = { menu = false; notes.rotatePage(index, true) })
                                            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TRASH) }, text = { Text("Delete") },
                                                colors = MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.error, leadingIconColor = MaterialTheme.colorScheme.error),
                                                enabled = notes.ready && !notes.operationBusy,
                                                onClick = { menu = false; confirmDelete = index })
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
    }
    headingIndex?.takeIf { it in notebook.pages.indices }?.let { index ->
        key(index) { PageHeadingEditor(notebook.pages[index].heading,{ headingIndex = null }) { heading ->
            notes.setPageHeading(index,heading);headingIndex = null
        } }
    }
    confirmDelete?.takeIf { it in notebook.pages.indices }?.let { index ->
        AlertDialog(onDismissRequest = { confirmDelete = null },
            title = { Text("Delete page ${index + 1}?") },
            text = { Text("The page and its content will be removed. Undo brings it back.") },
            confirmButton = { TextButton(onClick = { notes.deletePages(setOf(index)); confirmDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } })
    }
    if (confirmBulkDelete) AlertDialog(onDismissRequest = { confirmBulkDelete = false },
        title = { Text("Delete ${selectedPages.size} pages?") },
        text = { Text("The selected pages and their content will be removed. " +
            (if (selectedPages.size == notebook.pages.size) "One blank page will remain. " else "") + "Undo brings them back.") },
        confirmButton = { TextButton(onClick = {
            notes.deletePages(selectedPages.toSet()); selectedPages = emptyList(); confirmBulkDelete = false
        }) { Text("Delete") } }, dismissButton = { TextButton(onClick = { confirmBulkDelete = false }) { Text("Cancel") } })
    if (movingPages.isNotEmpty()) PageMoveDialog(notes, movingPages, { movingPages = emptyList() }) {
        movingPages = emptyList(); selectedPages = emptyList(); selecting = false
    }
}

/** The notebook outline: headings indented by level; tap opens the page, Edit renames or removes. */
@Composable
private fun OutlinePanel(notes: NoteViewModel, modifier: Modifier, onEdit: (Int) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val notebook = notes.notebook
    val outline = remember(notebook.pages, decodedImageVersion.intValue) { notebook.outline() }
    // Page-index keys must never transfer a collapsed state to another heading after reordering.
    var collapsed by rememberSaveable(outline) { mutableStateOf(emptyList<String>()) }
    // Only the headings added in OpenNote; the bookmarks inside imported PDFs are left out.
    val entries = OutlineFilter.CUSTOM.apply(outline)
    val expandable = remember(entries) { entries.expandableKeys() }
    val visible = visibleOutline(entries, collapsed.toSet(), query)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(query, { query = it.take(120) }, singleLine = true, label = { Text("Find in outline") }, modifier = Modifier.weight(1f))
            FilledTonalButton(onClick = { onEdit(notebook.current) }) { Text("Add current page") }
        }
        if (visible.isEmpty()) Text(if (entries.isEmpty()) "The outline is empty. Use \"Add current page\" or a page's menu to add entries."
            else "No matching entries", style = MaterialTheme.typography.bodyMedium)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(visible, key = { it.key }) { entry ->
                Row(Modifier.fillMaxWidth().clickable { notes.openPage(entry.pageIndex) }
                    .padding(start = (8 + entry.heading.level * 20).dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (entry.key in expandable && query.isBlank()) TextButton(onClick = {
                        collapsed = if (entry.key in collapsed) collapsed - entry.key else collapsed + entry.key
                    }, contentPadding = PaddingValues(0.dp), modifier = Modifier.width(48.dp).semantics {
                        contentDescription = (if (entry.key in collapsed) "Expand " else "Collapse ") + entry.heading.title
                    }) {
                        AppGlyph(AppIcon.CHEVRON_DOWN, Modifier.rotate(if (entry.key in collapsed) -90f else 0f))
                    } else Spacer(Modifier.width(48.dp))
                    PageThumbnail(notes.notebook.pages[entry.pageIndex], Modifier.size(width = 34.dp, height = 46.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(entry.heading.title, Modifier.weight(1f), style = if (entry.heading.level == 0) MaterialTheme.typography.titleSmall
                        else MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = if (entry.pageIndex == notes.notebook.current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    Text("${entry.pageIndex + 1}", Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelMedium)
                    if (entry.pdfSource == null) TextButton(onClick = { onEdit(entry.pageIndex) }) { Text("Edit") }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
}

@Composable
internal fun rememberNotebookPage(book: NamedNotebook, index: Int): NoteDocument? {
    if (book.loaded) return book.notebook.pages.getOrNull(index)
    return key(book.notebook, index) {
        produceState<NoteDocument?>(null) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { book.notebook.pages.getOrNull(index) }.getOrNull()
            }
        }.value
    }
}

@Composable
internal fun NotebookThumbnail(book: NamedNotebook, modifier: Modifier) =
    PageThumbnail(rememberNotebookPage(book, 0) ?: emptyThumbnail, modifier)

private val emptyThumbnail = NoteDocument()

@Composable
internal fun PageThumbnail(page: NoteDocument, modifier: Modifier) {
    Canvas(modifier.background(Color(0xFFE2E5EA))) {
        val view = PageViewport(size.width, size.height, pageSize = page.pageSize)
        drawRect(Color(page.paperStyle.color), Offset(view.left, view.top), Size(page.pageSize.width * view.scale, page.pageSize.height * view.scale))
        clipRect(view.left, view.top, view.left + page.pageSize.width * view.scale, view.top + page.pageSize.height * view.scale) {
            drawPageTemplate(page.template, view, page.paperStyle)
            page.shownStrokes().forEach { drawPageInk(it, view, minimumWidth = 0.25f) }
        }
    }
}
