package com.opennote.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

const val MAX_LIBRARY_ELEMENTS = 200

/**
 * A reusable element (stickers, diagrams, formulas…): selected objects copied onto their own small
 * page whose size is the selection's bounding box, so they can be dropped onto any page later.
 */
data class LibraryElement(val name: String, val content: NoteDocument, val tags: String = "")

/** Editable strokes form one reusable sticker; every insertion remaps this group independently. */
fun LibraryElement.asSticker(): LibraryElement {
    val id = java.util.UUID.randomUUID().toString()
    return copy(content = content.copy(strokes = content.strokes.map { it.copy(groupId = id) }, undo = emptyList(), redo = emptyList()))
}

/** Copies the selected strokes into a new element; null when nothing usable is selected. */
fun elementFromSelection(name: String, document: NoteDocument, indices: Set<Int>): LibraryElement? {
    val chosen = withContents(document.strokes, indices).sorted().map { document.strokes[it] }.filterNot { it.isBackground }
    // Hidden writing travels with folded notes. Include their unfolded paper in the frame too,
    // even for an empty folded note, so reopening it after insertion preserves its real size.
    val footprint = chosen + chosen.filter { it.isFoldedSticky }.map { it.copy(points = it.stickyArea()) }
    val box = selectionBounds(footprint, footprint.indices.toSet()) ?: return null
    val page = document.pageSize
    // Page units, padded a little and never below the minimum page size.
    val pad = maxOf(8f, chosen.filter { it.tool == InkTool.PEN || it.tool == InkTool.HIGHLIGHTER || it.tool.isShape }
        .maxOfOrNull { it.visualStrokeWidth / 2 + 2f } ?: 0f)
    val left = box.minX * page.width - pad; val top = box.minY * page.height - pad
    val width = maxOf(100f, (box.maxX - box.minX) * page.width + 2 * pad)
    val height = maxOf(100f, (box.maxY - box.minY) * page.height + 2 * pad)
    val size = PageSize(width, height)
    fun map(p: InkPoint) = p.copy(x = ((p.x * page.width - left) / width).coerceIn(0f, 1f), y = ((p.y * page.height - top) / height).coerceIn(0f, 1f))
    fun control(p: InkPoint) = p.copy(x = ((p.x * page.width - left) / width).coerceIn(CONTROL_MIN, CONTROL_MAX),
        y = ((p.y * page.height - top) / height).coerceIn(CONTROL_MIN, CONTROL_MAX))
    val strokes = chosen.map { ink ->
        ink.withMappedStickyFrame(ink.copy(points = ink.points.map(::map), locked = false,
            shape = ink.shape?.let { it.copy(controls = it.controls.map(::control)) }), ::map)
    }
    return LibraryElement(name.trim().ifEmpty { "Element" }.take(60), NoteDocument(strokes = strokes, undo = emptyList(), pageSize = size))
}

/**
 * The element's strokes placed on [target] with their original physical size, centred on
 * [center] (normalized), shrunk only if they would not fit.
 */
fun LibraryElement.placedOn(target: PageSize, center: InkPoint): List<Ink> {
    val source = content.pageSize
    val scale = minOf(1f, target.width * 0.95f / source.width, target.height * 0.95f / source.height)
    val w = source.width * scale; val h = source.height * scale
    val left = (center.x * target.width - w / 2).coerceIn(0f, target.width - w)
    val top = (center.y * target.height - h / 2).coerceIn(0f, target.height - h)
    fun map(p: InkPoint) = p.copy(x = ((left + p.x * w) / target.width).coerceIn(0f, 1f), y = ((top + p.y * h) / target.height).coerceIn(0f, 1f))
    fun control(p: InkPoint) = p.copy(x = ((left + p.x * w) / target.width).coerceIn(CONTROL_MIN, CONTROL_MAX),
        y = ((top + p.y * h) / target.height).coerceIn(CONTROL_MIN, CONTROL_MAX))
    return content.strokes.map { ink ->
        ink.withMappedStickyFrame(ink.copy(points = ink.points.map(::map), width = ink.width * scale,
            shape = ink.shape?.let { it.copy(controls = it.controls.map(::control)) }), ::map)
    }
}

/** Versioned file of library elements; each element's content uses [NoteCodec]. */
object ElementLibraryCodec {
    private const val MAGIC = 0x4F4E454C
    private const val VERSION = 2

    fun write(elements: List<LibraryElement>, output: OutputStream) {
        require(elements.size <= MAX_LIBRARY_ELEMENTS)
        val data = DataOutputStream(output)
        data.writeInt(MAGIC); data.writeInt(VERSION); data.writeInt(elements.size)
        elements.forEach { element ->
            data.writeUTF(element.name)
            data.writeUTF(normalizeElementTags(element.tags))
            val bytes = ByteArrayOutputStream().also { NoteCodec.write(element.content, it) }.toByteArray()
            data.writeInt(bytes.size); data.write(bytes)
        }
        data.flush()
    }

    fun read(input: InputStream): List<LibraryElement> {
        val data = DataInputStream(input)
        require(data.readInt() == MAGIC) { "Invalid library file" }
        val version = data.readInt()
        require(version in 1..VERSION) { "Unsupported library version" }
        val count = data.readInt(); require(count in 0..MAX_LIBRARY_ELEMENTS)
        return List(count) {
            val name = data.readUTF()
            val tags = if (version >= 2) normalizeElementTags(data.readUTF()) else ""
            val length = data.readInt(); require(length in 1..64 * 1024 * 1024)
            val bytes = ByteArray(length).also(data::readFully)
            LibraryElement(name, NoteCodec.read(ByteArrayInputStream(bytes)), tags)
        }
    }
}

/** Library source index used for the "From clipboard" item. */
const val CLIPBOARD_SOURCE = -1

/** A library item being dragged onto the page: its [source] index and finger position in the window. */
class LibraryDrag(val source: Int, val content: NoteDocument, start: Offset) {
    var position by mutableStateOf(start)
}

/**
 * The library as a panel beside the page (Notewise style). It stays open while you write: tap an
 * item to add it to the middle of the screen, or hold it briefly and drag it to where it belongs.
 */
@Composable
fun LibraryPanel(notes: NoteViewModel, modifier: Modifier, onClose: () -> Unit,
    onDragStart: (LibraryDrag) -> Unit, onDragEnd: (cancelled: Boolean) -> Unit, drag: LibraryDrag?) {
    var saving by remember { mutableStateOf(false) }
    var keepTogether by remember { mutableStateOf(true) }
    var name by remember { mutableStateOf("") }
    var clipboardOnly by remember { mutableStateOf(false) }
    var showStickers by remember { mutableStateOf(false) }
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var editingTags by remember { mutableStateOf<Int?>(null) }
    var tagsText by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<Int?>(null) }
    var renamedText by remember { mutableStateOf("") }
    val tagCatalog = elementTagCatalog(notes.libraryElements)
    val activeTag = selectedTag?.takeIf { tag -> tagCatalog.any { notebookTagKey(it.name) == notebookTagKey(tag) } }
    val visibleElements = filteredLibraryElements(notes.libraryElements, activeTag)
    if (showStickers) StickerPanel(notes) { showStickers = false }
    Surface(modifier.width(280.dp).fillMaxHeight().padding(8.dp), shape = RoundedCornerShape(20.dp),
        tonalElevation = 3.dp, shadowElevation = 10.dp) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth()) {
                Text("Library", Modifier.align(Alignment.Center), style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterEnd).size(36.dp)
                    .semantics { contentDescription = "Close library" }) { AppGlyph(AppIcon.CLOSE, description = "Close") }
            }
            OutlinedButton(enabled = notes.selection.isNotEmpty() && notes.libraryElements.size < MAX_LIBRARY_ELEMENTS,
                onClick = { name = "Element ${notes.libraryElements.size + 1}"; saving = true }, modifier = Modifier.fillMaxWidth()) {
                Text(if (notes.selection.isEmpty()) "Select with Lasso to save" else "Save ${notes.selection.size} selected")
            }
            FilledTonalButton(onClick = { showStickers = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Stickers (${builtInStickers.size})")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!clipboardOnly && activeTag == null, { clipboardOnly = false; selectedTag = null }, label = { Text("All") })
                FilterChip(clipboardOnly, { clipboardOnly = true }, label = { Text("Clipboard") })
            }
            val shortcuts = if (clipboardOnly) notes.clipboardElements.withIndex().toList() else visibleElements
            if (shortcuts.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                shortcuts.forEach { item ->
                    OutlinedCard(onClick = {
                        if (clipboardOnly) notes.insertClipboardElement(item.index) else notes.insertLibraryElement(item.index)
                    }, modifier = Modifier.size(38.dp).semantics {
                        contentDescription = if (clipboardOnly) "Quick paste clipboard item ${item.index + 1}" else "Quick insert ${item.value.name}"
                    }, shape = RoundedCornerShape(6.dp)) {
                        PageThumbnail(item.value.content, Modifier.fillMaxSize().padding(2.dp))
                    }
                }
            }
            if (!clipboardOnly) LibraryTagFilters(tagCatalog, activeTag) { selectedTag = it }
            else {
                TextButton(onClick = notes::readDeviceClipboardForLibrary, enabled = !notes.operationBusy) { Text("Read device clipboard") }
                if (notes.clipboardElements.isNotEmpty()) TextButton(onClick = notes::clearClipboardHistory) { Text("Clear clipboard history") }
                else Text("Copy a selection or screenshot, or read text or an image from the device clipboard.", style = MaterialTheme.typography.bodySmall)
            }
            if (!clipboardOnly && notes.libraryElements.isEmpty()) Text("Your library is empty. Select something with Lasso and save it here.",
                style = MaterialTheme.typography.bodySmall)
            LazyVerticalGrid(GridCells.Fixed(2), Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (clipboardOnly) items(notes.clipboardElements.withIndex().toList(), key = { it.index }) { item ->
                    val index = item.index; val element = item.value; val source = clipboardHistorySource(index)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        LibraryItem(element.content, "Clipboard item ${index + 1}: ${element.name}", source, drag?.source == source,
                            onTap = { notes.insertClipboardElement(index) }, onDragStart = onDragStart, onDragEnd = onDragEnd)
                        Text(element.name, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                        Row {
                            TextButton(enabled = notes.libraryElements.size < MAX_LIBRARY_ELEMENTS,
                                onClick = { notes.keepClipboardElement(index) }) { Text("Keep") }
                            IconButton(onClick = { notes.removeClipboardElement(index) }, modifier = Modifier.size(40.dp)) {
                                AppGlyph(AppIcon.TRASH, description = "Remove clipboard item ${index + 1}")
                            }
                        }
                    }
                } else items(visibleElements, key = { it.index }) { item ->
                    val index = item.index
                    val element = item.value
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box {
                            LibraryItem(element.content, element.name, index, drag?.source == index,
                                onTap = { notes.insertLibraryElement(index) }, onDragStart = onDragStart, onDragEnd = onDragEnd)
                            var menu by remember { mutableStateOf(false) }
                            Box(Modifier.align(Alignment.TopEnd)) {
                                Surface(Modifier.size(26.dp).clickable { menu = true }.semantics { contentDescription = "Options for ${element.name}" },
                                    shape = RoundedCornerShape(13.dp), tonalElevation = 4.dp) {
                                    Box(contentAlignment = Alignment.Center) { AppGlyph(AppIcon.MORE) }
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PLUS) }, text = { Text("Insert") }, onClick = { menu = false; notes.insertLibraryElement(index) })
                                    DropdownMenuItem(text = { Text("Add to tag…") }, onClick = {
                                        menu = false; tagsText = element.tags; editingTags = index
                                    })
                                    if (activeTag != null) DropdownMenuItem(text = { Text("Remove from tag") }, onClick = {
                                        menu = false
                                        notes.tagLibraryElement(index, notebookTags(element.tags)
                                            .filterNot { notebookTagKey(it) == notebookTagKey(activeTag) }.joinToString(", "))
                                    })
                                    DropdownMenuItem(text = { Text("Rename") }, onClick = {
                                        menu = false; renamedText = element.name; renaming = index
                                    })
                                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TRASH) }, text = { Text("Delete") }, onClick = { menu = false; notes.deleteLibraryElement(index) })
                                }
                            }
                        }
                        Text(element.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                        if (element.tags.isNotBlank()) Text(notebookTags(element.tags).joinToString(" ") { "#$it" },
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            Text("Tap to add, or hold and drag onto the page.", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    editingTags?.let { index ->
        AlertDialog(onDismissRequest = { editingTags = null }, title = { Text("Library tags") }, text = {
            OutlinedTextField(tagsText, { tagsText = it.take(1000) }, label = { Text("Tags separated by commas") },
                supportingText = { Text("For example Anatomy, Biology. Clear to remove tags.") })
        }, confirmButton = { TextButton(onClick = { notes.tagLibraryElement(index, tagsText); editingTags = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editingTags = null }) { Text("Cancel") } })
    }
    renaming?.let { index ->
        AlertDialog(onDismissRequest = { renaming = null }, title = { Text("Rename library item") }, text = {
            OutlinedTextField(renamedText, { renamedText = it.take(60) }, label = { Text("Name") }, singleLine = true)
        }, confirmButton = { TextButton(enabled = renamedText.isNotBlank(), onClick = {
            notes.renameLibraryElement(index, renamedText); renaming = null
        }) { Text("Save") } }, dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } })
    }
    if (saving) AlertDialog(onDismissRequest = { saving = false }, title = { Text("Save to library") }, text = {
        Column {
            OutlinedTextField(name, { name = it.take(60) }, singleLine = true, label = { Text("Name") })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(keepTogether, { keepTogether = it }); Text("Keep together as a sticker")
            }
        }
    }, confirmButton = { TextButton(onClick = {
        if (keepTogether) notes.saveSelectionAsSticker(name) else notes.saveSelectionToLibrary(name)
        saving = false
    }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { saving = false }) { Text("Cancel") } })
}

/** One thumbnail: tap to add it, hold and drag to place it on the page. */
@Composable
private fun LibraryItem(content: NoteDocument, label: String, source: Int, dragging: Boolean, onTap: () -> Unit,
    onDragStart: (LibraryDrag) -> Unit, onDragEnd: (Boolean) -> Unit) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    var current by remember { mutableStateOf<LibraryDrag?>(null) }
    OutlinedCard(onClick = onTap, modifier = Modifier.size(120.dp)
        .alpha(if (dragging) 0.4f else 1f)
        .onGloballyPositioned { origin = it.positionInRoot() }
        .semantics { contentDescription = label }
        .pointerInput(source, content) {
            detectDragGesturesAfterLongPress(
                onDragStart = { at -> LibraryDrag(source, content, origin + at).also { current = it; onDragStart(it) } },
                onDrag = { change, _ -> change.consume(); current?.position = origin + change.position },
                onDragEnd = { current = null; onDragEnd(false) },
                onDragCancel = { current = null; onDragEnd(true) })
        }) { PageThumbnail(content, Modifier.fillMaxSize().padding(6.dp)) }
}

/** The item following the finger while it is dragged; [origin] is the host's position in the window. */
@Composable
fun BoxScope.LibraryDragGhost(drag: LibraryDrag, origin: Offset) {
    val half = with(LocalDensity.current) { 55.dp.toPx() }
    Surface(Modifier.offset { IntOffset((drag.position.x - origin.x - half).roundToInt(), (drag.position.y - origin.y - half).roundToInt()) }
        .size(110.dp).alpha(0.85f), shape = RoundedCornerShape(12.dp), shadowElevation = 12.dp,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)) {
        PageThumbnail(drag.content, Modifier.fillMaxSize().padding(6.dp))
    }
}
