package com.opennote.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

enum class ExportFormat(val label: String) { PDF("PDF"), IMAGE("Image"), NOTEBOOK("OpenNote"), MARKDOWN("Markdown") }

private fun List<Int>.toPageRanges(): String = buildString {
    var index = 0
    while (index < size) {
        val first = this@toPageRanges[index] + 1
        var last = first
        index++
        while (index < size && this@toPageRanges[index] + 1 == last + 1) {
            last++
            index++
        }
        if (isNotEmpty()) append(", ")
        append(first)
        if (last != first) append('-').append(last)
    }
}

/**
 * What the export window asks for: which pages (0-based), the format, quality over speed, and a
 * size factor for PDF pages or pictures.
 */
data class ExportOptions(val pages: List<Int>, val format: ExportFormat, val quality: Boolean = true, val scale: Float = 1f,
    val includeVideos: Boolean = false) {
    val mimeType: String get() = when (format) {
        ExportFormat.PDF -> "application/pdf"
        ExportFormat.NOTEBOOK -> "application/octet-stream"
        ExportFormat.MARKDOWN -> "text/markdown"
        ExportFormat.IMAGE -> if (pages.size > 1) "application/zip" else if (quality) "image/png" else "image/jpeg"
    }
    val extension: String get() = when (format) {
        ExportFormat.PDF -> "pdf"
        ExportFormat.NOTEBOOK -> "onlb"
        ExportFormat.MARKDOWN -> "md"
        ExportFormat.IMAGE -> if (pages.size > 1) "zip" else if (quality) "png" else "jpg"
    }
}

/** The export window (Notewise style): tick pages, pick PDF, picture or OpenNote file, then export. */
@Composable
fun ExportDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    val files = LocalFileActions.current
    val pages = notes.notebook.pages
    val bookId = notes.library.selectedId
    // Null means all pages; an explicit range is revalidated if the notebook changes.
    var range by rememberSaveable(bookId) { mutableStateOf<String?>(null) }
    val rangeText = range ?: if (pages.size == 1) "1" else "1-${pages.size}"
    val parsed = remember(rangeText, pages.size) {
        if (rangeText.isBlank()) emptyList() else parsePageRange(rangeText, pages.size)
    }
    val chosen = parsed.orEmpty()
    val chosenSet = remember(chosen) { chosen.toSet() }
    var format by rememberSaveable { mutableStateOf(ExportFormat.PDF) }
    var quality by rememberSaveable { mutableStateOf(true) }
    var scale by rememberSaveable { mutableFloatStateOf(1f) }
    var includeVideos by rememberSaveable { mutableStateOf(false) }
    val hasVideos = chosen.any { index -> pages[index].savedInk().any { it.tool == InkTool.VIDEO } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 640.dp).fillMaxWidth(0.92f), shape = RoundedCornerShape(24.dp), tonalElevation = 3.dp) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.fillMaxWidth()) {
                    Text("Export", Modifier.align(Alignment.Center), style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.CenterEnd).semantics { contentDescription = "Close" }) { AppGlyph(AppIcon.CLOSE, description = "Close") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Select pages (${chosen.size}/${pages.size})", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    TextButton(onClick = { range = if (chosen.size == pages.size) "" else null }) {
                        Text(if (chosen.size == pages.size) "Deselect all" else "Select all")
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(pages.indices.toList()) { index ->
                        val on = index in chosenSet
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.width(84.dp).height(84.dp * (pages[index].pageSize.height / pages[index].pageSize.width).coerceIn(0.5f, 1.6f))
                                .clip(RoundedCornerShape(8.dp))
                                .border(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else Color(0x22000000), RoundedCornerShape(8.dp))
                                .clickable { range = (if (on) chosen - index else (chosen + index).sorted()).toPageRanges() }
                                .semantics { contentDescription = "Page ${index + 1}"; selected = on }) {
                                PageThumbnail(pages[index], Modifier.fillMaxSize())
                                if (on) Box(Modifier.align(Alignment.Center).size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                                    contentAlignment = Alignment.Center) { AppGlyph(AppIcon.CHECK, color = MaterialTheme.colorScheme.onPrimary) }
                            }
                            Text("${index + 1}", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                OutlinedTextField(
                    value = rangeText,
                    onValueChange = { range = it.take(5000) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Page ranges") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    isError = parsed == null,
                    supportingText = {
                        Text(if (parsed == null) "Enter page numbers from 1 to ${pages.size}." else "Example: 2-5, 8")
                    }
                )
                Text("Export as", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                    ExportFormat.entries.forEach { item ->
                        val on = format == item
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            .selectable(on, role = Role.RadioButton) { format = item }.padding(vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            AppGlyph(when (item) {
                                ExportFormat.PDF -> AppIcon.PAGES
                                ExportFormat.IMAGE -> AppIcon.IMAGE
                                ExportFormat.NOTEBOOK -> AppIcon.NOTES
                                ExportFormat.MARKDOWN -> AppIcon.TEXT
                            }, Modifier.size(28.dp), color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(item.label, style = MaterialTheme.typography.labelMedium,
                                color = if (on) MaterialTheme.colorScheme.primary else Color.Unspecified)
                        }
                    }
                }
                if (format == ExportFormat.MARKDOWN) Text("Exports typed text, headings and tables. Drawings and media are not embedded; use PDF or OpenNote to preserve them.", style = MaterialTheme.typography.bodySmall)
                else if (format != ExportFormat.NOTEBOOK) Surface(shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)) {
                    Column(Modifier.padding(14.dp)) {
                        if (format == ExportFormat.IMAGE) {
                            Choice("Prefer quality", "Sharper PNG pictures with larger files.", quality) { quality = true }
                            Choice("Prefer speed", "Smaller JPEG pictures that export faster.", !quality) { quality = false }
                        }
                        val first = pages.getOrNull(chosen.minOrNull() ?: 0)?.pageSize ?: PageSize()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Page scale", Modifier.width(90.dp), style = MaterialTheme.typography.bodyMedium)
                            StandardSlider(scale, { scale = (it * 20).roundToInt() / 20f }, Modifier.weight(1f)
                                .semantics { contentDescription = "Page scale" }, valueRange = 0.5f..2f)
                            Column(Modifier.width(96.dp), horizontalAlignment = Alignment.End) {
                                Text(sliderPercentText(scale, 0.5f..2f), style = MaterialTheme.typography.labelMedium)
                                Text("${(first.widthMm * scale).roundToInt()} × ${(first.heightMm * scale).roundToInt()} mm",
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (format == ExportFormat.IMAGE && chosen.size > 1) Text("Several pages are saved together as a ZIP file of pictures.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Text("An OpenNote file keeps notes editable. Open it again with Files → Import notebook.",
                        style = MaterialTheme.typography.bodySmall)
                    if (hasVideos) IncludeVideosOption(includeVideos) { includeVideos = it }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    Button(enabled = bookId != null && chosen.isNotEmpty(), onClick = {
                        files.exportWith(ExportOptions(chosen, format, quality, scale,
                            includeVideos = format == ExportFormat.NOTEBOOK && hasVideos && includeVideos)); onDismiss()
                    }) { Text("Export") }
                }
            }
        }
    }
}

@Composable
internal fun IncludeVideosOption(checked: Boolean, onChange: (Boolean) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked, null)
            Spacer(Modifier.width(8.dp))
            Text("Include video files", style = MaterialTheme.typography.bodyMedium)
        }
        Text(if (checked) "Play videos on another device. Up to 128 MB per video and 256 MB of videos per backup."
            else "Videos remain references to files on this device.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Choice(title: String, detail: String, on: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(on, null)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
