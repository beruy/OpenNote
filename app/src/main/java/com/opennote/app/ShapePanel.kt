package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.roundToInt

/** Gallery selections update the preview. Applying commits the drawing or object settings. */
@Composable
fun ShapePanel(initialKind: ShapeKind, initialStyle: ShapeStyle, initialSpec: ShapeSpec?,
    initialDetail: Float, initialCorners: Int, initialRotation: Float,
    onDismiss: () -> Unit, onApply: (ShapeKind, ShapeStyle, Float, Int, Float) -> Unit,
    pageSize: PageSize = PageSize(), anchor: IntRect? = null, toolbarAttached: Boolean = false,
    drawingTools: @Composable () -> Unit = {}) {
    var kind by remember { mutableStateOf(initialSpec?.kind ?: initialKind) }
    var style by remember { mutableStateOf(initialStyle) }
    var detail by remember {
        val value = initialSpec?.detail ?: initialDetail
        mutableFloatStateOf(if (kind == ShapeKind.ARC || kind == ShapeKind.OPEN_ARC) value.coerceIn(MIN_ARC_SWEEP, 1f) else value)
    }
    var corners by remember { mutableIntStateOf(initialSpec?.corners ?: initialCorners) }
    var rotation by remember { mutableFloatStateOf(initialSpec?.rotation ?: initialRotation) }
    val originalKind = remember { kind }
    val originalStyle = remember { style }
    val originalDetail = remember { detail }
    val originalCorners = remember { corners }
    val originalRotation = remember { rotation }
    var confirmDiscard by remember { mutableStateOf(false) }
    fun requestClose() {
        if (kind != originalKind || style != originalStyle || detail != originalDetail ||
            corners != originalCorners || rotation != originalRotation) confirmDiscard = true
        else onDismiss()
    }
    var advanced by remember { mutableStateOf(false) }
    val detailsScroll=rememberScrollState()
    LaunchedEffect(advanced) {
        withFrameNanos { }
        detailsScroll.animateScrollTo(if(advanced) detailsScroll.maxValue else 0)
    }
    val window=LocalWindowInfo.current.containerSize
    val density=LocalDensity.current
    val width=(with(density) {window.width.toDp()}-24.dp).coerceAtMost(340.dp).coerceAtLeast(180.dp)
    val top=with(density) { (if (toolbarAttached) anchor?.bottom ?: 0 else anchor?.top ?: 0).toDp() }
    val side = LocalToolPanelPosition.current
    val available = if (toolbarAttached && side == ToolbarPosition.BOTTOM) with(density) { (anchor?.top ?: window.height).toDp() }-20.dp
        else if (toolbarAttached && side in setOf(ToolbarPosition.LEFT,ToolbarPosition.RIGHT)) with(density) { window.height.toDp() }-24.dp
        else with(density) {window.height.toDp()}-top-20.dp
    val height=available.coerceIn(180.dp,620.dp)
    val position=remember(anchor,density,toolbarAttached,side) {
        if (toolbarAttached) ToolPanelPosition(anchor,with(density) { 8.dp.roundToPx() },side)
        else ShapePanelPosition(anchor,with(density) { 12.dp.roundToPx() })
    }
    val pager=rememberPagerState(initialPage=shapeGalleryPages.indexOfFirst { kind in it }.coerceAtLeast(0),pageCount={shapeGalleryPages.size})
    val scope=rememberCoroutineScope()
    Popup(popupPositionProvider=position,onDismissRequest=::requestClose,
        properties=PopupProperties(focusable=true,clippingEnabled=true)) {
        Surface(Modifier.width(width).heightIn(max=height),shape=RoundedCornerShape(18.dp),shadowElevation=12.dp,
            color=MaterialTheme.colorScheme.surface) {
            Column {
                Row(Modifier.fillMaxWidth().height(42.dp).padding(start=14.dp,end=4.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(if(initialSpec==null) "Shape" else "Edit shape",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                    IconButton(onClick=::requestClose,modifier=Modifier.size(36.dp).semantics {contentDescription="Close shape panel"}) { Text("×",style=MaterialTheme.typography.headlineSmall) }
                }
                Column(Modifier.weight(1f,fill=false).verticalScroll(detailsScroll).padding(horizontal=12.dp),
                    verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Canvas(Modifier.fillMaxWidth().height(84.dp).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha=0.25f))) {
                        val spacing=24.dp.toPx()
                        var x=spacing/2
                        while(x<size.width) { var y=spacing/2;while(y<size.height) {drawCircle(Color.Gray.copy(alpha=0.18f),1.dp.toPx(),Offset(x,y));y+=spacing};x+=spacing }
                        val frame=if(kind in setOf(ShapeKind.LINE,ShapeKind.ARROW,ShapeKind.VECTOR)) listOf(InkPoint(0.14f,0.5f),InkPoint(0.86f,0.5f))
                            else if(kind==ShapeKind.SPRING) listOf(InkPoint(0.32f,0.08f),InkPoint(0.68f,0.92f))
                            else listOf(InkPoint(0.12f,0.24f),InkPoint(0.88f,0.76f))
                        val spec=initialSpec?.takeIf {kind==it.kind && kind.editsPoints} ?: shapeSpecFromFrame(kind,frame,rotation,detail,corners,pageSize)
                        previewShape(spec,style,pageSize)
                    }
                    HorizontalPager(state=pager,modifier=Modifier.fillMaxWidth().height(142.dp).semantics {contentDescription="Shape gallery"}) { page ->
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val cell=((maxWidth-20.dp)/6).coerceAtMost(44.dp)
                            Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
                                shapeGalleryPages[page].chunked(6).forEach { row ->
                                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                                        row.forEach { candidate ->
                                            val chosen=kind==candidate
                                            Box(Modifier.size(cell).clip(RoundedCornerShape(12.dp))
                                                .background(if(chosen) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                                .clickable(role=Role.RadioButton) {
                                                    if(kind!=candidate) {corners=5;detail=shapeDetailAfterKindChange(kind,candidate,detail)}
                                                    kind=candidate;if(kind.editsPoints) rotation=0f
                                                }.semantics {contentDescription=candidate.label;selected=chosen},contentAlignment=Alignment.Center) {
                                                ShapeIcon(candidate,if(chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,Modifier.size(minOf(cell-4.dp,26.dp)))
                                            }
                                        }
                                        repeat(6-row.size) {Spacer(Modifier.size(cell))}
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                        shapeGalleryPages.indices.forEach { page ->
                            Box(Modifier.size(24.dp).clickable {scope.launch {pager.animateScrollToPage(page)}}
                                .semantics {contentDescription="Shape page ${page+1}"},contentAlignment=Alignment.Center) {
                                Box(Modifier.size(if(pager.currentPage==page) 7.dp else 5.dp).background(
                                    if(pager.currentPage==page) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,CircleShape))
                            }
                        }
                        Text(kind.label,Modifier.padding(start=8.dp),style=MaterialTheme.typography.labelMedium)
                    }
                    drawingTools()
                    if(kind==ShapeKind.AXES) {
                        Text("Origin",style=MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            FilterChip(detail>=.35f,{detail=.5f},label={Text("Center")})
                            FilterChip(detail<.35f,{detail=.15f},label={Text("Bottom left")})
                        }
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            FilterChip(corners!=3,{corners=5},label={Text("Four quadrants")})
                            FilterChip(corners==3,{corners=3},label={Text("Positive axes")})
                        }
                    }
                    CompactShapeLineType(style.line) {style=style.copy(line=it)}
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Text("Border width",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
                        Text(sliderPercentText(style.width, 1f..40f),style=MaterialTheme.typography.labelLarge)
                    }
                    Row(Modifier.height(36.dp),verticalAlignment=Alignment.CenterVertically) {
                        IconButton(onClick={style=style.copy(width=stepWholePercent(style.width.coerceIn(1f,40f),1f..40f,-1))},modifier=Modifier.size(32.dp)) {AppGlyph(AppIcon.MINUS,description="Decrease border width")}
                        StandardSlider(style.width.coerceIn(1f,40f),{style=style.copy(width=wholePercentValue(it,1f..40f))},
                            Modifier.weight(1f).semantics { contentDescription = "Border width" },valueRange=1f..40f,steps=WHOLE_PERCENT_STEPS)
                        IconButton(onClick={style=style.copy(width=stepWholePercent(style.width.coerceIn(1f,40f),1f..40f,1))},modifier=Modifier.size(32.dp)) {AppGlyph(AppIcon.PLUS,description="Increase border width")}
                    }
                    ShapeLineHeadControls(kind,style) {style=it}
                    CompactShapeColor("Border color",style.border,false,outline=true) {style=style.copy(border=it!!)}
                    if(kind.canFill) CompactShapeColor("Fill color",style.fill,true,outline=false) {style=style.copy(fill=it)}
                    if(kind in setOf(ShapeKind.ARC,ShapeKind.OPEN_ARC)) {
                        val range = MIN_ARC_SWEEP..1f
                        Text("Sweep angle: ${sliderPercentText(detail, range)} (${(detail*360).roundToInt()}°)",style=MaterialTheme.typography.labelLarge)
                        StandardSlider(detail,{detail=it},modifier=Modifier.fillMaxWidth().semantics {contentDescription="Sweep angle"},valueRange=range)
                    }
                    if(kind==ShapeKind.SPIRAL) {
                        CountControl("Spiral turns",spiralTurns(corners),1..10) {corners=cornersForSpiralTurns(it)}
                    }
                    if(kind==ShapeKind.SPRING) {
                        CountControl("Spring turns",springTurns(corners),3..12) {corners=it}
                        Text("Perspective depth: ${sliderPercentText(detail)}",style=MaterialTheme.typography.labelLarge)
                        StandardSlider(detail,{detail=it},modifier=Modifier.fillMaxWidth().semantics {contentDescription="Spring perspective depth"})
                    }
                    if(kind==ShapeKind.REGULAR_POLYGON) {
                        CountControl("Sides",corners.coerceIn(3,72),3..72) {corners=it}
                    }
                    if(kind.isThreeDimensional) Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("Show 3D lines",Modifier.weight(1f));Switch(style.show3dLines,{style=style.copy(show3dLines=it)},
                            modifier=Modifier.semantics { contentDescription="Show 3D lines" })
                    }
                    if(advanced) {
                        Text("Advanced shape options",style=MaterialTheme.typography.titleSmall,modifier=Modifier.padding(top=8.dp))
                        Row(verticalAlignment=Alignment.CenterVertically) {Text("Square line caps",Modifier.weight(1f));Switch(style.squareCaps,{style=style.copy(squareCaps=it)})}
                        if(kind in setOf(ShapeKind.STAR,ShapeKind.BLOCK_ARROW,ShapeKind.SINE,ShapeKind.COSINE,ShapeKind.CURVE)) {
                            Text((if(kind==ShapeKind.STAR) "Inner radius" else "Shape detail") + ": ${sliderPercentText(detail)}");StandardSlider(detail,{detail=it},Modifier.fillMaxWidth())
                        }
                        if(kind==ShapeKind.STAR) CountControl("Star points",corners.coerceIn(3,MAX_STAR_POINTS),3..MAX_STAR_POINTS) {corners=it}
                        if(kind in setOf(ShapeKind.SINE,ShapeKind.COSINE)) CountControl("Waves",waveCount(corners),1..8) {corners=cornersForWaves(it)}
                        if(!kind.editsPoints) {Text("Rotation: ${sliderPercentText(rotation, -PI.toFloat()..PI.toFloat())} (${(rotation*180/PI).roundToInt()}°)");StandardSlider(rotation.coerceIn(-PI.toFloat(),PI.toFloat()),{rotation=it},Modifier.fillMaxWidth(),valueRange=-PI.toFloat()..PI.toFloat())}
                    }
                }
                TextButton(onClick={advanced=!advanced},modifier=Modifier.fillMaxWidth()
                    .semantics {contentDescription="Toggle advanced shape options"}) {
                    Text(if(advanced) "Fewer options" else "More shape options")
                    Spacer(Modifier.width(6.dp))
                    Text(if(advanced) "⌃" else "⌄")
                }
                Row(Modifier.fillMaxWidth().height(42.dp).padding(horizontal=8.dp),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick=onDismiss) {Text("Cancel")}
                    TextButton(onClick={onApply(kind,style,detail,corners,rotation)}) {Text(if(initialSpec==null) "Use shape" else "Apply")}
                }
            }
        }
    }
    if (confirmDiscard) AlertDialog(onDismissRequest = { confirmDiscard = false },
        title = { Text("Discard changes?") }, text = { Text("Your shape changes have not been applied.") },
        confirmButton = { TextButton(onClick = { confirmDiscard = false; onDismiss() }) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") } })
}

/** A whole-number setting (sides, points, turns): the number itself, −/+ and a full-width slider. */
@Composable
private fun CountControl(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
        IconButton(onClick={onChange((value-1).coerceIn(range))},enabled=value>range.first,modifier=Modifier.size(32.dp)) {
            AppGlyph(AppIcon.MINUS,description="Fewer ${label.lowercase()}")
        }
        Text("$value",Modifier.widthIn(min=28.dp),style=MaterialTheme.typography.labelLarge)
        IconButton(onClick={onChange((value+1).coerceIn(range))},enabled=value<range.last,modifier=Modifier.size(32.dp)) {
            AppGlyph(AppIcon.PLUS,description="More ${label.lowercase()}")
        }
    }
    StandardSlider(value.toFloat(),{onChange(it.roundToInt().coerceIn(range))},
        Modifier.fillMaxWidth().semantics { contentDescription=label },
        valueRange=range.first.toFloat()..range.last.toFloat(),steps=(range.last-range.first-1).coerceAtLeast(0))
}

@Composable
private fun CompactShapeLineType(current: ShapeLineStyle, onChange: (ShapeLineStyle)->Unit) {
    LinePatternPicker(current, onChange)
}

@Composable
private fun CompactShapeColor(label: String, value: Int?, allowNone: Boolean, outline: Boolean, onChange: (Int?)->Unit) {
    var open by remember {mutableStateOf(false)}
    Row(Modifier.fillMaxWidth().height(44.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
        Box {
            IconButton(onClick={open=true},modifier=Modifier.size(40.dp).semantics {contentDescription=label}) {
                Canvas(Modifier.size(24.dp)) {if(value==null) {drawCircle(Color.Gray,style=Stroke(1.5.dp.toPx()));drawLine(Color.Gray,Offset(0f,size.height),Offset(size.width,0f),1.5.dp.toPx())}
                    else drawCircle(Color(value),style=if(outline) Stroke(3.dp.toPx()) else androidx.compose.ui.graphics.drawscope.Fill)}
            }
            DropdownMenu(open,{open=false}) {Column(Modifier.width(290.dp).padding(12.dp)) {ShapeColorPicker(label,value,allowNone,onChange = onChange)}}
        }
    }
}

/** Three rows per page keep all existing OpenNote forms accessible without a tall gallery. */
val shapeGalleryPages: List<List<ShapeKind>> = run {
    val first=listOf(ShapeKind.ELLIPSE,ShapeKind.TRIANGLE,ShapeKind.RECTANGLE,ShapeKind.DIAMOND,ShapeKind.PARALLELOGRAM,ShapeKind.TRAPEZOID,
        ShapeKind.LINE,ShapeKind.ARROW,ShapeKind.BLOCK_ARROW,ShapeKind.STAR,ShapeKind.CYLINDER,ShapeKind.HEXAGON,
        ShapeKind.AXES,ShapeKind.BEZIER,ShapeKind.SINE,ShapeKind.COSINE,ShapeKind.PARABOLA,ShapeKind.CUBIC)
    val second=listOf(ShapeKind.AXES_3D,ShapeKind.CURVE,ShapeKind.POLYGON,ShapeKind.REGULAR_POLYGON,ShapeKind.ARC,ShapeKind.OPEN_ARC,
        ShapeKind.SPHERE,ShapeKind.CONE,ShapeKind.CUBE,ShapeKind.PYRAMID,ShapeKind.PRISM,ShapeKind.HEMISPHERE,
        ShapeKind.BRACE,ShapeKind.HEART,ShapeKind.SPEECH_BUBBLE,ShapeKind.OVAL_CALLOUT,ShapeKind.CLOUD_CALLOUT)
    val remaining=ShapeKind.entries.filter {it.drawable && it !in first && it !in second}
    listOf(first)+(second+remaining).chunked(18)
}

/** Shape kinds in the order and groups shown in the shape panel. */
val shapeGroups: List<Pair<String, List<ShapeKind>>> = run {
    val groups = listOf(
        "Basic" to listOf(ShapeKind.ELLIPSE, ShapeKind.TRIANGLE, ShapeKind.RIGHT_TRIANGLE, ShapeKind.RECTANGLE, ShapeKind.DIAMOND,
            ShapeKind.PARALLELOGRAM, ShapeKind.TRAPEZOID, ShapeKind.PENTAGON, ShapeKind.HEXAGON, ShapeKind.OCTAGON, ShapeKind.REGULAR_POLYGON, ShapeKind.STAR, ShapeKind.HEART, ShapeKind.ARC, ShapeKind.OPEN_ARC),
        "Lines, arrows and symbols" to listOf(ShapeKind.LINE, ShapeKind.ARROW, ShapeKind.BLOCK_ARROW, ShapeKind.CROSS,
            ShapeKind.SPEECH_BUBBLE, ShapeKind.OVAL_CALLOUT, ShapeKind.CLOUD_CALLOUT, ShapeKind.MOON, ShapeKind.CLOUD, ShapeKind.BRACE, ShapeKind.VECTOR),
        "3D" to listOf(ShapeKind.CYLINDER, ShapeKind.CUBE, ShapeKind.CONE, ShapeKind.PYRAMID, ShapeKind.SPHERE, ShapeKind.PRISM, ShapeKind.HEMISPHERE, ShapeKind.AXES_3D, ShapeKind.SPRING),
        "Math" to listOf(ShapeKind.AXES, ShapeKind.CURVE, ShapeKind.SINE, ShapeKind.COSINE, ShapeKind.PARABOLA, ShapeKind.CUBIC, ShapeKind.RECIPROCAL, ShapeKind.LOGARITHM))
    val listed = groups.flatMap { it.second }.toSet()
    val rest = ShapeKind.entries.filter { it.drawable && it !in listed }
    if (rest.isEmpty()) groups else groups.mapIndexed { i, g -> if (i == 0) g.first to g.second + rest else g }
}

/** A small line drawing of a shape kind, for the gallery and the toolbar. */
@Composable
fun ShapeIcon(kind: ShapeKind, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(30.dp)) {
        val box = if (kind in setOf(ShapeKind.LINE, ShapeKind.ARROW, ShapeKind.VECTOR)) listOf(InkPoint(0.15f, 0.62f), InkPoint(0.85f, 0.38f))
            else if (kind == ShapeKind.SPRING) listOf(InkPoint(0.3f, 0.08f), InkPoint(0.7f, 0.92f))
            else listOf(InkPoint(0.2f, 0.2f), InkPoint(0.8f, 0.62f))
        val page = PageSize()
        val spec = shapeSpecFromFrame(kind, box)
        val ink = Ink(spec.outline(3f, page), color.toArgb(), 3f, InkTool.SHAPE, spec)
        val points = ink.points.map { androidx.compose.ui.geometry.Offset(it.x * page.width, it.y * page.height) }
        if (points.size < 2) return@Canvas
        val controls = if(kind.editsPoints) spec.controls.map { androidx.compose.ui.geometry.Offset(it.x * page.width,it.y * page.height) } else emptyList()
        val fitted = points + controls
        val left = fitted.minOf { it.x }; val top = fitted.minOf { it.y }
        val width = (fitted.maxOf { it.x } - left).coerceAtLeast(1f)
        val height = (fitted.maxOf { it.y } - top).coerceAtLeast(1f)
        val inset = size.minDimension / 8f
        val scale = minOf((size.width - 2 * inset) / width, (size.height - 2 * inset) / height)
        val offsetX = (size.width - width * scale) / 2
        val offsetY = (size.height - height * scale) / 2
        val path = androidx.compose.ui.graphics.Path().apply {
            points.forEachIndexed { index, p ->
                val x = (p.x - left) * scale + offsetX; val y = (p.y - top) * scale + offsetY
                if (index == 0 || ink.startsContour(index)) moveTo(x, y) else lineTo(x, y)
            }
        }
        val iconWidth=size.minDimension / 24f * 1.65f
        if(kind.isThreeDimensional) spec.threeDimensionalContours(page).forEach { contour ->
            val contourPath=androidx.compose.ui.graphics.Path().apply {
                contour.points.forEachIndexed { i,p ->
                    val x=(p.x*page.width-left)*scale+offsetX; val y=(p.y*page.height-top)*scale+offsetY
                    if(i==0) moveTo(x,y) else lineTo(x,y)
                }
            }
            drawPath(contourPath,color,style=Stroke(iconWidth,cap=androidx.compose.ui.graphics.StrokeCap.Round,
                join=androidx.compose.ui.graphics.StrokeJoin.Round,
                pathEffect=if(contour.hidden) androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(iconWidth*2,iconWidth*2)) else null))
        } else drawPath(path, color, style = androidx.compose.ui.graphics.drawscope.Stroke(iconWidth,
            cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        if(controls.isNotEmpty()) {
            fun mapped(p: androidx.compose.ui.geometry.Offset) = Offset((p.x-left)*scale+offsetX,(p.y-top)*scale+offsetY)
            if(kind==ShapeKind.BEZIER) {
                drawLine(color.copy(alpha=0.4f),mapped(controls[0]),mapped(controls[1]),1.dp.toPx())
                drawLine(color.copy(alpha=0.4f),mapped(controls[2]),mapped(controls[3]),1.dp.toPx())
            }
            controls.forEach {drawCircle(Color.White,2.dp.toPx(),mapped(it));drawCircle(color,2.dp.toPx(),mapped(it),style=Stroke(1.dp.toPx()))}
        }
    }
}

private fun DrawScope.previewShape(spec: ShapeSpec, style: ShapeStyle, pageSize: PageSize = PageSize()) {
    val ink = style.apply(Ink(spec.outline(style.width,pageSize), style.border, style.width, InkTool.SHAPE, spec),pageSize)
    val bounds = selectionBounds(listOf(ink), setOf(0)) ?: return
    val w = ((bounds.maxX - bounds.minX) * pageSize.width).coerceAtLeast(30f)
    val h = ((bounds.maxY - bounds.minY) * pageSize.height).coerceAtLeast(30f)
    val scale = minOf(size.width / (w + 80f), size.height / (h + 80f))
    val base = PageViewport(size.width, size.height,pageSize = pageSize)
    val view = base.copy(zoom = scale / base.fitScale,
        panX = (0.5f - (bounds.minX + bounds.maxX) / 2) * pageSize.width * scale,
        panY = (0.5f - (bounds.minY + bounds.maxY) / 2) * pageSize.height * scale)
    // Scale the preview stroke and its dash spacing together, keeping fine dotted styles legible.
    val previewWidth=maxOf(ink.width,1.8.dp.toPx()/view.scale.coerceAtLeast(.0001f))
    drawPageInk(ink.copy(width=previewWidth), view)
}

internal val shapePalette = listOf(0xFF18243B.toInt(), 0xFF2456D9.toInt(), 0xFFBA2535.toInt(),
    0xFFFFB300.toInt(), 0xFF25864B.toInt(), 0xFF853AC7.toInt(), 0xFFFF75A8.toInt(), 0xFFFFFFFF.toInt())

internal fun shapePaletteColor(color: Int, previous: Int?, fill: Boolean): Int =
    (color and 0xFFFFFF) or ((previous?.ushr(24) ?: if (fill) 0x60 else 0xFF) shl 24)

internal fun shapeHexInput(value: String): String = value.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    .take(6).uppercase(java.util.Locale.ROOT)

private val namedShapePalette = listOf("Black", "Blue", "Red", "Orange", "Green", "Purple", "Pink", "White").zip(shapePalette)

@Composable
internal fun ShapeColorPicker(label: String, value: Int?, allowNone: Boolean,
    palette: List<Pair<String, Int>> = namedShapePalette, onChange: (Int?) -> Unit) {
    var spectrum by remember { mutableStateOf(false) }
    Text(label)
    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        if (allowNone) Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.RadioButton) { onChange(null) }
            .semantics { contentDescription = "No fill"; selected = value == null }, contentAlignment = Alignment.Center) {
            AppGlyph(AppIcon.OPACITY, Modifier.size(20.dp))
        }
        palette.forEach { (name, color) ->
            ColorSwatch(Color(color), value != null && value and 0xFFFFFF == color and 0xFFFFFF, name, size = 28.dp) {
                onChange(shapePaletteColor(color, value, allowNone))
            }
        }
    }
    if (value != null) {
        OpacityControl(value,label = "$label opacity",onColor = { onChange(it) })
        var hex by remember(value and 0xFFFFFF) { mutableStateOf("%06X".format(value and 0xFFFFFF)) }
        OutlinedTextField(value = hex, onValueChange = {
            hex = shapeHexInput(it)
            if (hex.length == 6) hex.toIntOrNull(16)?.let { rgb -> onChange(rgb or (value and 0xFF000000.toInt())) }
        }, label = { Text("Custom RGB (hex)") }, singleLine = true, isError = hex.length != 6,
            supportingText = { if (hex.length != 6) Text("Enter six hexadecimal digits.") }, modifier = Modifier.fillMaxWidth())
    }
    TextButton(onClick = { spectrum = true }) { Text("Color spectrum…") }
    if (spectrum) CustomInkColorDialog(value ?: shapePaletteColor(palette.first().second, null, allowNone), allowOpacity = true,
        onDismiss = { spectrum = false }, onApply = { onChange(it); spectrum = false })
}
