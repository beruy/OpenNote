package com.opennote.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * The template window (Notewise style): built-in papers by group with paper colour and size, or
 * custom templates made from your own images and PDFs, applied to this page or every page.
 */
@Composable
fun TemplateDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    val document = notes.document
    var custom by remember { mutableStateOf(false) }
    var builtIn by remember { mutableStateOf(document.template) }
    var paper by remember { mutableStateOf(document.paperStyle) }
    var size by remember { mutableStateOf(document.pageSize) }
    var chosenFile by remember { mutableStateOf<String?>(null) }
    val chosenCustom = notes.customTemplates.firstOrNull { it.file.name == chosenFile }
    var newestFirst by remember { mutableStateOf(true) }
    var applyMenu by remember { mutableStateOf(false) }
    val hasBackground = document.strokes.any { it.isBackground }
    var removeBackground by remember { mutableStateOf(false) }
    val collapsed = remember { mutableStateMapOf<String, Boolean>() }
    var renaming by remember { mutableStateOf<CustomTemplate?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(notes::importTemplate) }
    val customs = if (newestFirst) notes.customTemplates else notes.customTemplates.reversed()
    val allPages = notes.templateApplyAllPages
    val singlePageAction = if (custom && (chosenCustom?.pageCount ?: 1) > 1) "Apply template pages" else "Apply to current page"
    val allPagesAction = "Apply to all pages"
    fun applyTemplate(allPages: Boolean) {
        if (custom) chosenCustom?.let { notes.applyCustomTemplate(it, allPages) }
        else notes.applyBuiltInTemplate(builtIn, paper, size, allPages, removeBackground)
        onDismiss()
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 760.dp).fillMaxWidth(0.94f).fillMaxHeight(0.88f), shape = RoundedCornerShape(24.dp), tonalElevation = 3.dp) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                Box(Modifier.fillMaxWidth()) {
                    Text("Template", Modifier.align(Alignment.Center), style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.CenterEnd).semantics { contentDescription = "Close" }) { AppGlyph(AppIcon.CLOSE, description = "Close") }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(!custom, { custom = false }, label = { Text("Built-in") }, leadingIcon = if (!custom) {{ AppGlyph(AppIcon.CHECK) }} else null)
                    Spacer(Modifier.width(8.dp))
                    FilterChip(custom, { custom = true }, label = { Text("Custom") }, leadingIcon = if (custom) {{ AppGlyph(AppIcon.CHECK) }} else null)
                    Spacer(Modifier.width(16.dp))
                    if (!custom) SizeMenu(size) { size = it }
                }
                if (!custom) LazyVerticalGrid(GridCells.Adaptive(118.dp), Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TEMPLATE_GROUPS.forEach { (group, templates) ->
                        item(key = "group-$group", span = { GridItemSpan(maxLineSpan) }) {
                            Row(Modifier.fillMaxWidth().clickable { collapsed[group] = collapsed[group] != true }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(group, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                AppGlyph(AppIcon.CHEVRON_DOWN, Modifier.rotate(if (collapsed[group] == true) 0f else 180f))
                            }
                        }
                        if (collapsed[group] != true) items(templates, key = { it.name }) { template ->
                            TemplateTile(template.label, builtIn == template && !custom,
                                NoteDocument(undo = emptyList(), template = template, paperStyle = paper, pageSize = size)) { builtIn = template }
                        }
                    }
                } else LazyVerticalGrid(GridCells.Adaptive(130.dp), Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        TextButton(onClick = { newestFirst = !newestFirst }) { AppActionLabel(AppIcon.SORT, if (newestFirst) "Date created: newest" else "Date created: oldest") }
                    }
                    item {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(118.dp, 118.dp).clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f))
                                .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary), RoundedCornerShape(12.dp))
                                .clickable { picker.launch(arrayOf("image/*", "application/pdf")) }
                                .semantics { contentDescription = "Add a template from an image or PDF" }, contentAlignment = Alignment.Center) {
                                Surface(Modifier.size(44.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                                    Box(contentAlignment = Alignment.Center) { AppGlyph(AppIcon.PLUS, color = MaterialTheme.colorScheme.onPrimary) }
                                }
                            }
                            Text("Image or PDF", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    items(customs, key = { it.file.name }) { template ->
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            TemplateTile(template.name, chosenCustom == template, template.preview, badge = template.pageCount,
                                trailing = { AppGlyph(AppIcon.CHEVRON_DOWN, Modifier.clickable { menu = true }.padding(horizontal = 4.dp), description = "Template actions") }) { chosenFile = template.file.name }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PEN) }, text = { Text("Rename") }, onClick = { menu = false; renaming = template })
                                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TRASH) }, text = { Text("Delete") }, onClick = {
                                    menu = false; notes.deleteTemplate(template)
                                })
                            }
                        }
                    }
                    if (customs.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("Add a planner, calendar or colouring page from an image or PDF. Every PDF page becomes a template page.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                if (!custom) Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Paper", style = MaterialTheme.typography.labelLarge)
                    TEMPLATE_PAPERS.forEach { (name, style) ->
                        val chosen = paper.color == style.color
                        Box(Modifier.size(34.dp).clip(CircleShape).background(Color(style.color))
                            .border(if (chosen) 3.dp else 1.dp, if (chosen) MaterialTheme.colorScheme.primary else Color(0x33000000), CircleShape)
                            .clickable { paper = style.copy(spacing = paper.spacing, lineWidth = paper.lineWidth) }.semantics { contentDescription = "$name paper"; selected = chosen })
                    }
                }
                if (!custom) {
                    PaperRulingSlider("Ruling spacing", paper.spacing, 0.5f..3f,
                        { paper = paper.copy(spacing = it) }, MaterialTheme.typography.labelSmall)
                    PaperRulingSlider("Ruling thickness", paper.lineWidth, 0.25f..4f,
                        { paper = paper.copy(lineWidth = it) }, MaterialTheme.typography.labelSmall)
                }
                Column(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalAlignment = Alignment.End) {
                    Column(Modifier.fillMaxWidth()) {
                        if (custom && (chosenCustom?.pageCount ?: 1) > 1) Text("Its ${chosenCustom?.pageCount} pages start on this page; the rest are added after it. The all-pages action repeats the first template page.",
                            style = MaterialTheme.typography.bodySmall)
                        if (!custom && hasBackground) Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(removeBackground, { removeBackground = it })
                            Text("Remove the background image (template or PDF)", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val enabled = !notes.operationBusy && (!custom || chosenCustom != null)
                        Button(enabled = enabled, onClick = { applyTemplate(allPages) }, modifier = Modifier.weight(1f)) {
                            Text(if (allPages) allPagesAction else singlePageAction)
                        }
                        Box {
                            FilledTonalIconButton(onClick = { applyMenu = true }, enabled = enabled,
                                modifier = Modifier.semantics { contentDescription = "Template apply options" }) {
                                AppGlyph(AppIcon.CHEVRON_DOWN)
                            }
                            DropdownMenu(applyMenu, { applyMenu = false }) {
                                DropdownMenuItem(text = { Text(if (allPages) singlePageAction else allPagesAction) },
                                    leadingIcon = { AppGlyph(AppIcon.PAGES) }, onClick = {
                                        applyMenu = false
                                        notes.selectTemplateApplyScope(!allPages)
                                        applyTemplate(!allPages)
                                    })
                            }
                        }
                    }
                }
            }
        }
    }
    renaming?.let { template ->
        var name by remember(template) { mutableStateOf(template.name) }
        AlertDialog(onDismissRequest = { renaming = null }, title = { Text("Rename template") }, text = {
            OutlinedTextField(name, { name = it.take(80) }, singleLine = true, label = { Text("Name") })
        }, confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { notes.renameTemplate(template, name); renaming = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } })
    }
}

@Composable
private fun SizeMenu(size: PageSize, onSize: (PageSize) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    val name = PAGE_SIZE_PRESETS.firstOrNull { it.second == size || it.second.landscape() == size }?.first ?: "Custom"
    Box {
        TextButton(onClick = { open = true }) {
            AppActionLabel(AppIcon.PAGES, "Size: $name (${size.widthMm.toInt()} × ${size.heightMm.toInt()} mm)"); AppGlyph(AppIcon.CHEVRON_DOWN, Modifier.size(16.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val landscape = size.width > size.height
            PAGE_SIZE_PRESETS.forEach { (label, value) ->
                val target = if (landscape) value.landscape() else value
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PAGES) }, text = { Text("$label  ${target.widthMm.toInt()} × ${target.heightMm.toInt()} mm") },
                    trailingIcon = { if (target == size) AppGlyph(AppIcon.CHECK) }, onClick = { onSize(target); open = false })
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text("Custom size…") }, onClick = { open = false; custom = true })
            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PORTRAIT) }, text = { Text("Portrait") }, trailingIcon = { if (!landscape) AppGlyph(AppIcon.CHECK) }, onClick = { onSize(size.portrait()); open = false })
            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.LANDSCAPE) }, text = { Text("Landscape") }, trailingIcon = { if (landscape) AppGlyph(AppIcon.CHECK) }, onClick = { onSize(size.landscape()); open = false })
        }
    }
    if (custom) CustomPageSizeDialog(size, { custom = false }) { onSize(it); custom = false }
}

@Composable
private fun TemplateTile(label: String, chosen: Boolean, preview: NoteDocument, badge: Int? = null,
    trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val ratio = (preview.pageSize.height / preview.pageSize.width).coerceIn(0.5f, 2f)
        Box(Modifier.width(110.dp).height(110.dp * ratio).clip(RoundedCornerShape(10.dp))
            .border(if (chosen) 3.dp else 1.dp, if (chosen) MaterialTheme.colorScheme.primary else Color(0x22000000), RoundedCornerShape(10.dp))
            // A tapped tile must not take focus: focus scrolls a half-visible tile into view under the finger.
            .focusProperties { canFocus = false }
            .clickable(onClick = onClick).semantics { contentDescription = label; selected = chosen }) {
            PageThumbnail(preview, Modifier.fillMaxSize())
            badge?.takeIf { it > 1 }?.let {
                Surface(Modifier.align(Alignment.TopEnd).padding(4.dp), shape = RoundedCornerShape(6.dp), color = Color.White, shadowElevation = 2.dp) {
                    Text("▤ $it", Modifier.padding(horizontal = 5.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF2F6BFF))
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.widthIn(max = 100.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelMedium, color = if (chosen) MaterialTheme.colorScheme.primary else Color.Unspecified)
            trailing?.invoke()
        }
    }
}
