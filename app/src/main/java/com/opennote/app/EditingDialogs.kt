package com.opennote.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun AudioPlaybackDialog(notes: NoteViewModel) {
    var position by remember { mutableFloatStateOf(notes.audioPosition.toFloat()) }
    var duration by remember { mutableIntStateOf(notes.audioDuration) }
    LaunchedEffect(notes.playingAudio, notes.playingAudioKey) {
        while (notes.playingAudio) {
            position = notes.audioPosition.toFloat()
            duration = notes.audioDuration
            delay(250)
        }
    }
    val clips = remember(notes.notebook) { notebookAudioClips(notes.notebook) }
    FloatingAudioPlayer(clips.firstOrNull { it.key == notes.playingAudioKey }?.title ?: "Audio playback",
        clips, notes.playingAudioKey, position.toInt(), duration, notes.playbackPaused, notes.playbackSpeed,
        notes::pausePlayback, notes::seekAudio, notes::selectPlaybackSpeed,
        { notes.playNotebookAudio(it.page, it.stroke) }, notes::stopPlayingAudio)
}

@Composable
private fun OptionSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, onCheckedChange = onChange)
    }
}

@Composable
private fun CategoryOptions(selected: Set<InkCategory>, onChange: (Set<InkCategory>) -> Unit) {
    InkCategory.entries.forEach { category ->
        Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) {
            onChange(if (category in selected) selected - category else selected + category)
        }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(category in selected, onCheckedChange = null)
            AppGlyph(when (category) {
                InkCategory.HANDWRITING -> AppIcon.PEN
                InkCategory.HIGHLIGHTER -> AppIcon.HIGHLIGHTER
                InkCategory.SHAPES -> AppIcon.SHAPE
                InkCategory.TEXT -> AppIcon.TEXT
                InkCategory.IMAGES -> AppIcon.IMAGE
                InkCategory.AUDIO -> AppIcon.MIC
                InkCategory.TABLES -> AppIcon.TABLE
                InkCategory.STICKY_NOTES -> AppIcon.STICKY
                InkCategory.VIDEOS -> AppIcon.VIDEO
            }, Modifier.size(19.dp))
            Spacer(Modifier.width(10.dp))
            Text(category.label, style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (selected.isEmpty()) Text("No object types enabled.", color = MaterialTheme.colorScheme.error)
}

@Composable
fun SelectionOptionsDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    val options = notes.selectionOptions
    ToolSettingsPanel(onDismissRequest = onDismiss, title = { Text("Selection options") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }, text = {
            Column(Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState())) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!options.rectangle, { notes.selectSelectionOptions(options.copy(rectangle = false)) }, label = { Text("Freeform") }, leadingIcon = { AppGlyph(AppIcon.LASSO, Modifier.size(18.dp)) })
                    FilterChip(options.rectangle, { notes.selectSelectionOptions(options.copy(rectangle = true)) }, label = { Text("Rectangle") }, leadingIcon = { AppGlyph(AppIcon.RECTANGLE, Modifier.size(18.dp)) })
                }
                OptionSwitch("Fully contained objects only", options.fullyContained) {
                    notes.selectSelectionOptions(options.copy(fullyContained = it))
                }
                OptionSwitch("Include locked objects", options.includeLocked) {
                    notes.selectSelectionOptions(options.copy(includeLocked = it))
                }
                OptionSwitch("Take screenshot", notes.lassoScreenshot, notes::selectLassoScreenshot)
                if (notes.lassoScreenshot) Text("The next Lasso outline captures the page, including locked PDF backgrounds.",
                    style = MaterialTheme.typography.bodySmall)
                Text("Object types", style = MaterialTheme.typography.labelLarge)
                CategoryOptions(options.categories) { notes.selectSelectionOptions(options.copy(categories = it)) }
                Text("Locked PDF backgrounds remain protected.", style = MaterialTheme.typography.bodySmall)
            }
        })
}

@Composable
fun EraserOptionsDialog(notes: NoteViewModel, onClear: (() -> Unit)? = null, onDismiss: () -> Unit) {
    ToolSettingsPanel(onDismissRequest = onDismiss, title = { Text("Eraser options") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }, text = {
            Column(Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState())) {
                EraserModePicker(notes.pixelEraser) { notes.selectEraser(it, notes.eraserSize) }
                Text("Size ${sliderPercentText(notes.eraserSize, 4f..40f)}")
                StandardSlider(notes.eraserSize, { notes.selectEraser(notes.pixelEraser, it) },
                    modifier = Modifier.semantics { contentDescription = "Eraser size" }, valueRange = 4f..40f)
                OptionSwitch("Return to previous tool after erasing", notes.eraserAutoReturn, notes::selectEraserAutoReturn)
                Text("Erase object types", style = MaterialTheme.typography.labelLarge)
                CategoryOptions(notes.eraserCategories, notes::selectEraserCategories)
                Text("Text, images, audio and shapes erase as whole objects. Locked backgrounds remain protected.",
                    style = MaterialTheme.typography.bodySmall)
                if (onClear != null) TextButton(enabled = notes.document.strokes.isNotEmpty(), onClick = onClear) {
                    Text("Clear page")
                }
            }
        })
}

@Composable
fun NotebookSearchDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(query, notes.notebook, notes.searchIndexVersion, decodedImageVersion.intValue) { notes.notebook.searchText(query, notes::indexedText) }
    var resultIndex by remember(query) { mutableIntStateOf(-1) }
    val input = remember { FocusRequester() }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { input.requestFocus() }
    LaunchedEffect(resultIndex, results.size) { if (resultIndex in results.indices) list.scrollToItem(resultIndex) }
    fun openResult(result: PageSearchResult) {
        notes.openPage(result.pageIndex)
        notes.select(setOf(result.objectIndex))
    }
    fun step(forward: Boolean) {
        if (results.isEmpty()) return
        resultIndex = if (resultIndex !in results.indices) {
            if (forward) 0 else results.lastIndex
        } else Math.floorMod(resultIndex + if (forward) 1 else -1, results.size)
        openResult(results[resultIndex])
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Search this notebook") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }, text = {
            Column(Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                when (notebookShortcut(event.nativeKeyEvent)) {
                    NotebookShortcut.FIND_NEXT -> { step(true); true }
                    NotebookShortcut.FIND_PREVIOUS -> { step(false); true }
                    else -> false
                }
            }) {
                OutlinedTextField(query, { query = it.take(500) }, label = { Text("Search notes and PDF text") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(input))
                Text("${results.size} results · ✍ marks words found in handwriting, PDFs and scans (pages are read in the background).",
                    Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodySmall)
                if (query.isNotBlank() && results.isEmpty()) Text("No matching text")
                if (results.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (resultIndex in results.indices) "${resultIndex + 1} of ${results.size}" else "${results.size} matches", Modifier.weight(1f))
                    IconButton(onClick = { step(false) }) { AppGlyph(AppIcon.BACK, description = "Previous search result") }
                    IconButton(onClick = { step(true) }) { AppGlyph(AppIcon.NEXT, description = "Next search result") }
                }
                LazyColumn(Modifier.heightIn(max = 350.dp), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(results) { result ->
                        OutlinedCard(onClick = {
                            openResult(result)
                            onDismiss()
                        }) {
                            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                Text("Page ${result.pageIndex + 1}", style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary)
                                Text(result.excerpt, style = MaterialTheme.typography.bodyMedium, maxLines = 3)
                            }
                        }
                    }
                }
            }
        })
}

@Composable
fun GoToPageDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    val current = notes.notebook.current + 1
    val total = notes.notebook.pages.size
    fun pageField(page: Int): TextFieldValue {
        val text = page.toString()
        return TextFieldValue(text, TextRange(0, text.length))
    }
    var position by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(pageField(current)) }
    val target = position.text.toIntOrNull()?.takeIf { it in 1..total }
    val draft = target ?: current
    fun go(page: Int) {
        if (page !in 1..total) return
        notes.openPage(page - 1)
        onDismiss()
    }
    AlertDialog(onDismissRequest = onDismiss, title = {
        Box(Modifier.fillMaxWidth()) {
            Text("Go to page", Modifier.align(Alignment.Center))
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.CenterEnd)) {
                AppGlyph(AppIcon.CLOSE, description = "Close go to page")
            }
        }
    }, text = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = draft > 1, onClick = { position = pageField(draft - 1) }) {
                AppGlyph(AppIcon.MINUS, description = "Decrease page number")
            }
            OutlinedTextField(position, { if (it.text.length <= total.toString().length && it.text.all(Char::isDigit)) position = it },
                modifier = Modifier.widthIn(max = 160.dp).weight(1f, fill = false), singleLine = true,
                label = { Text("Page number") }, suffix = { Text("/ $total") },
                isError = position.text.isNotEmpty() && target == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { target?.let(::go) }))
            IconButton(enabled = draft < total, onClick = { position = pageField(draft + 1) }) {
                AppGlyph(AppIcon.PLUS, description = "Increase page number")
            }
        }
    }, confirmButton = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = current > 1, onClick = { go(current - 1) }) {
                AppGlyph(AppIcon.BACK, description = "Previous page")
            }
            Button(enabled = target != null, onClick = { target?.let(::go) }) { Text("Go") }
            IconButton(enabled = current < total, onClick = { go(current + 1) }) {
                AppGlyph(AppIcon.NEXT, description = "Next page")
            }
        }
    })
}

@Composable
fun PageExportDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    val files = LocalFileActions.current
    var range by rememberSaveable { mutableStateOf("1-${notes.notebook.pages.size}") }
    val pages = remember(range, notes.notebook.pages.size) { parsePageRange(range, notes.notebook.pages.size) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Export selected pages") }, text = {
        Column {
            OutlinedTextField(range, { range = it.take(5000) }, label = { Text("Page ranges") }, singleLine = true,
                supportingText = { Text("Example: 1-3, 5. Available: 1–${notes.notebook.pages.size}") },
                isError = pages == null)
            Text("${pages?.size ?: 0} pages selected", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(enabled = pages != null, onClick = {
        pages?.let { files.export("pdf:${it.joinToString(",")}") }; onDismiss()
    }) { Text("Export PDF") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
fun PaperStyleDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    var template by rememberSaveable { mutableStateOf(notes.document.template) }
    var color by rememberSaveable { mutableIntStateOf(notes.document.paperStyle.color) }
    var ruling by rememberSaveable { mutableIntStateOf(notes.document.paperStyle.rulingColor) }
    var spacing by rememberSaveable { mutableFloatStateOf(notes.document.paperStyle.spacing) }
    var lineWidth by rememberSaveable { mutableFloatStateOf(notes.document.paperStyle.lineWidth) }
    var allPages by rememberSaveable { mutableStateOf(false) }
    var pageWidth by rememberSaveable { mutableFloatStateOf(notes.document.pageSize.width) }
    var pageHeight by rememberSaveable { mutableFloatStateOf(notes.document.pageSize.height) }
    var widthText by rememberSaveable { mutableStateOf("%.2f".format(java.util.Locale.US,notes.document.pageSize.widthMm)) }
    var heightText by rememberSaveable { mutableStateOf("%.2f".format(java.util.Locale.US,notes.document.pageSize.heightMm)) }
    var customEdited by rememberSaveable { mutableStateOf(false) }
    var customSizeDialog by remember { mutableStateOf(false) }
    val candidate = runCatching {
        if (customEdited) PageSize.millimeters(widthText.replace(',','.').toFloat(),heightText.replace(',','.').toFloat())
        else PageSize(pageWidth,pageHeight)
    }.getOrNull()
    fun chooseSize(size: PageSize) {
        pageWidth = size.width;pageHeight = size.height;customEdited = false
        widthText = "%.2f".format(java.util.Locale.US,size.widthMm)
        heightText = "%.2f".format(java.util.Locale.US,size.heightMm)
    }
    val paper = PaperStyle(color,ruling,spacing,lineWidth)
    val preview = remember(notes.document,candidate) {
        notes.document.copy(undo = emptyList(),redo = emptyList()).withPageSize(candidate ?: notes.document.pageSize)
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Paper settings") }, text = {
        Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PageThumbnail(preview.copy(template = template,paperStyle = paper), Modifier.fillMaxWidth().height(150.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PageTemplate.entries.forEach { item -> FilterChip(template == item, { template = item }, label = { Text(item.label) }) }
            }
            Text("Page size",style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PAGE_SIZE_PRESETS.forEach { (label,value) ->
                    FilterChip(candidate == value || candidate == value.landscape(),{
                        chooseSize(if (candidate?.let { it.width > it.height } == true) value.landscape() else value)
                    },label = { Text(label) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(candidate?.let { it.height >= it.width } == true,{ candidate?.let { chooseSize(it.portrait()) } },label = { Text("Portrait") }, leadingIcon = { AppGlyph(AppIcon.PORTRAIT, Modifier.size(18.dp)) })
                FilterChip(candidate?.let { it.width >= it.height } == true,{ candidate?.let { chooseSize(it.landscape()) } },label = { Text("Landscape") }, leadingIcon = { AppGlyph(AppIcon.LANDSCAPE, Modifier.size(18.dp)) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(widthText,{ widthText = it.take(10);customEdited = true },label = { Text("Width (mm)") },singleLine = true,
                    modifier = Modifier.weight(1f),keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),isError = candidate == null)
                OutlinedTextField(heightText,{ heightText = it.take(10);customEdited = true },label = { Text("Height (mm)") },singleLine = true,
                    modifier = Modifier.weight(1f),keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),isError = candidate == null)
            }
            Text(if (candidate == null) "Enter dimensions from 21 to 2100 mm." else "Contents fit proportionally when the page size changes.",style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { customSizeDialog = true }) { Text("Custom size with aspect ratio…") }
            Text("Paper color", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0xFFFFFFFF.toInt() to "White",0xFFFFF8DC.toInt() to "Cream",0xFFEAF4EB.toInt() to "Green",0xFFECF4FF.toInt() to "Blue",0xFF25272B.toInt() to "Dark").forEach { (value,label) ->
                    FilterChip(color == value, { color = value }, label = { Text(label) })
                }
            }
            Text("Ruling color", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0xFFC9D6EA.toInt() to "Blue",0xFFB9B9B9.toInt() to "Gray",0xFF769A7B.toInt() to "Green",0xFF535B6C.toInt() to "Dark").forEach { (value,label) ->
                    FilterChip(ruling == value, { ruling = value }, label = { Text(label) })
                }
            }
            PaperRulingSlider("Ruling spacing", spacing, 0.5f..3f, { spacing = it })
            PaperRulingSlider("Ruling thickness", lineWidth, 0.25f..4f, { lineWidth = it })
            PageScopeSelector(allPages) { allPages = it }
            if (allPages) Text("This replaces the paper template and style on all pages. Ink and PDF backgrounds are kept.",style = MaterialTheme.typography.bodySmall)
        }
    },confirmButton = { TextButton(enabled = candidate != null,onClick = { candidate?.let { notes.applyPaper(template,paper,allPages,it) };onDismiss() }) { Text(if (allPages) "Apply to whole notebook" else "Apply to current page") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
    if (customSizeDialog) CustomPageSizeDialog(candidate ?: notes.document.pageSize, { customSizeDialog = false }) {
        chooseSize(it); customSizeDialog = false
    }
}

@Composable
fun HighlighterOptionsDialog(notes: NoteViewModel, onCustomColor: (() -> Unit)? = null, onDismiss: () -> Unit) {
    val color = notes.document.highlighterColor
    var width by remember(notes.highlighterWidthSetting) { mutableFloatStateOf(notes.highlighterWidthSetting) }
    fun setWidth(value: Float) {
        width = wholePercentValue(value.coerceIn(1f, 10f), 1f..10f)
        notes.selectHighlighterWidth(width)
    }
    ToolSettingsPanel(onDismissRequest = onDismiss,title = { Text("Highlighter") },text = {
        Column(Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PenPreview(PenStyle.BALL, color, width, 0f, tool = InkTool.HIGHLIGHTER,
                highlighterSquareTip = notes.highlighterSquareTip, straight = notes.straightHighlighter)
            HighlighterTipPicker(notes.highlighterSquareTip,notes::selectHighlighterSquareTip)
            OptionSwitch("Straight line", notes.straightHighlighter, notes::selectStraightHighlighter)
            if (!notes.straightHighlighter) {
                OptionSwitch("Hold to draw shape", notes.holdHighlighter, notes::selectHoldHighlighter)
            }
            OpacityControl(color, onColor = notes::selectHighlighterColor)
            Text("Thickness: ${sliderPercentText(width, 1f..10f)}")
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = width > 1f, onClick = { setWidth(stepWholePercent(width, 1f..10f, -1)) }) { AppGlyph(AppIcon.MINUS, description = "Decrease") }
                StandardSlider(width, { width = wholePercentValue(it, 1f..10f) },
                    onValueChangeFinished = { setWidth(width) },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Highlighter thickness" },
                    valueRange = 1f..10f, steps = WHOLE_PERCENT_STEPS)
                TextButton(enabled = width < 10f, onClick = { setWidth(stepWholePercent(width, 1f..10f, 1)) }) { AppGlyph(AppIcon.PLUS, description = "Increase") }
            }
            Text("Color",style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                HIGHLIGHTER_COLORS.forEach { (name, swatch) ->
                    val argb = swatch.toArgb()
                    ColorSwatch(swatch, (color and 0xFFFFFF) == (argb and 0xFFFFFF), "$name highlighter color") {
                        notes.selectHighlighterColor(withInkRgb(color, argb))
                    }
                }
                if (onCustomColor != null) CustomColorSwatch(onCustomColor)
            }
            Text("Color and opacity are saved with each stroke.",style = MaterialTheme.typography.bodySmall)
        }
    },confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } })
}

@Composable
fun RotationDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    var degrees by rememberSaveable { mutableFloatStateOf(0f) }
    ToolSettingsPanel(onDismissRequest=onDismiss,title={Text("Rotate selection")},panelWidth=300.dp,
        confirmButton={
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                TextButton(onClick=onDismiss,modifier=Modifier.weight(1f)) {Text("Cancel")}
                TextButton(enabled=kotlin.math.abs(degrees)>.1f,onClick={notes.rotateSelection(degrees);onDismiss()},
                    modifier=Modifier.weight(1f)) {Text("Apply")}
            }
        },text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    IconButton(onClick={degrees=(degrees-1).coerceAtLeast(-180f)},enabled=degrees> -180f) {
                        AppGlyph(AppIcon.MINUS,description="Decrease rotation")
                    }
                    Text("${degrees.toInt()}°",Modifier.weight(1f),textAlign=androidx.compose.ui.text.style.TextAlign.Center,
                        style=MaterialTheme.typography.titleLarge)
                    IconButton(onClick={degrees=(degrees+1).coerceAtMost(180f)},enabled=degrees<180f) {
                        AppGlyph(AppIcon.PLUS,description="Increase rotation")
                    }
                }
                StandardSlider(degrees,{degrees=kotlin.math.round(it)},valueRange= -180f..180f,
                    modifier=Modifier.fillMaxWidth().semantics {contentDescription="Rotation angle"})
                Row(Modifier.fillMaxWidth()) {
                    listOf(-180f,-90f,0f,90f,180f).forEach {angle ->
                        TextButton(onClick={degrees=angle},modifier=Modifier.weight(1f),contentPadding=PaddingValues(0.dp)) {
                            Text("${angle.toInt()}°",style=MaterialTheme.typography.labelMedium,maxLines=1)
                        }
                    }
                }
            }
        })
}

@Composable
fun ImageCropDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    val image = notes.selection.singleOrNull()?.let { notes.document.strokes.getOrNull(it) }
        ?.takeIf { it.tool == InkTool.IMAGE && !it.locked }?.originalImage()
    if (image == null) { LaunchedEffect(Unit) { onDismiss() };return }
    var left by rememberSaveable { mutableFloatStateOf(0f) }
    var top by rememberSaveable { mutableFloatStateOf(0f) }
    var right by rememberSaveable { mutableFloatStateOf(1f) }
    var bottom by rememberSaveable { mutableFloatStateOf(1f) }
    val crop = ImageCrop(left,top,right,bottom)
    AlertDialog(onDismissRequest = onDismiss,title = { Text("Crop image") },text = {
        Column(Modifier.heightIn(max = 580.dp).verticalScroll(rememberScrollState())) {
            Canvas(Modifier.fillMaxWidth().height(180.dp).background(androidx.compose.ui.graphics.Color(0xFFE2E5EA))) {
                val view = PageViewport(size.width,size.height,pageSize = notes.document.pageSize)
                drawMedia(image,view)
                val frame = cropFrame(image.points,crop)
                val path = androidx.compose.ui.graphics.Path().apply {
                    frame.forEachIndexed { index,p ->
                        val at = view.toScreen(InkPoint(p.x*notes.document.pageSize.width,p.y*notes.document.pageSize.height))
                        if (index == 0) moveTo(at.x,at.y) else lineTo(at.x,at.y)
                    }
                    close()
                }
                drawPath(path,androidx.compose.ui.graphics.Color(0xFF2456D9),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            }
            Text("The blue frame is the area to keep.",style = MaterialTheme.typography.bodySmall)
            Text("Left edge: ${(left*100).toInt()}%")
            StandardSlider(left,{ left = it },valueRange = 0f..(right-0.01f).coerceAtLeast(0.001f))
            Text("Right edge: ${(right*100).toInt()}%")
            StandardSlider(right,{ right = it },valueRange = (left+0.01f).coerceAtMost(0.999f)..1f)
            Text("Top edge: ${(top*100).toInt()}%")
            StandardSlider(top,{ top = it },valueRange = 0f..(bottom-0.01f).coerceAtLeast(0.001f))
            Text("Bottom edge: ${(bottom*100).toInt()}%")
            StandardSlider(bottom,{ bottom = it },valueRange = (top+0.01f).coerceAtMost(0.999f)..1f)
            Text("You can restore the original from the crop toolbar.",style = MaterialTheme.typography.bodySmall)
        }
    },confirmButton = { TextButton(onClick = { notes.cropSelectedImage(crop);onDismiss() }) { Text("Crop") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
