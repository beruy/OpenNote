package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class LibraryIconSize(val label: String, val tileWidth: Int, val folderWidth: Int, val pictureHeight: Int, val previewHeight: Int) {
    SMALL("Small",132,88,100,125),
    MEDIUM("Medium",172,118,128,165),
    LARGE("Large",216,148,164,210)
}

/** How folders are drawn on the home screen; chosen in "Icon size and folder style". */
enum class FolderStyle(val label: String) {
    FLAT("Flat"), SOFT("Soft"), GLASS("Glass"), REALISTIC("Realistic"), BINDER("Binder"), CARD("Card")
}

/** A coloured folder with its emoji or first letter, its name and a ⌄ menu. */
@Composable
fun FolderTile(folder: FolderInfo, count: Int, onOpen: () -> Unit, iconSize: LibraryIconSize = LibraryIconSize.MEDIUM,
    style: FolderStyle = FolderStyle.FLAT, tall: Boolean = false, menu: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    Column(Modifier.widthIn(max=iconSize.tileWidth.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(iconSize.pictureHeight.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onOpen)
            .semantics { contentDescription = "Folder ${folder.name}, $count notebooks" }, contentAlignment = Alignment.Center) {
            FolderArt(style, Color(folder.displayColor()), folderBadge(folder.name), count, iconSize.folderWidth, tall)
        }
        TileName(folderLabel(folder.name), iconSize.tileWidth-40, menu)
    }
}

/**
 * The folder picture alone, sized for a [width] dp slot; also used as the preview in the style chooser.
 * A [tall] folder is portrait (about 0.76 wide per 1 high) and fits the same tile height.
 */
@Composable
fun FolderArt(style: FolderStyle, color: Color, badge: String, count: Int, width: Int, tall: Boolean = false) {
    val drawWidth = if (tall) width * 0.8f else width.toFloat()
    val height = if (tall) width * 1.05f else width * 92f / 118f
    val scale = drawWidth / 118f
    Box(Modifier.size(drawWidth.dp, height.dp)) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width; val h = size.height
            when (style) {
                FolderStyle.FLAT -> {
                    val tab = Path().apply {
                        moveTo(0f, h * 0.12f); lineTo(w * 0.38f, h * 0.12f); lineTo(w * 0.46f, 0f)
                        lineTo(w, 0f); lineTo(w, h * 0.3f); lineTo(0f, h * 0.3f); close()
                    }
                    drawPath(tab, lerp(color, Color.Black, 0.12f))
                    drawRoundRect(color, Offset(0f, h * 0.16f), Size(w, h * 0.84f), CornerRadius(10.dp.toPx() * scale))
                }
                FolderStyle.SOFT -> {
                    val radius = CornerRadius(14.dp.toPx() * scale)
                    val pale = lerp(color, Color.White, 0.55f)
                    // Pale back panel with a rounded tab.
                    val back = Path().apply {
                        addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, h * 0.1f, w, h, radius))
                        addRoundRect(androidx.compose.ui.geometry.RoundRect(w * 0.06f, 0f, w * 0.46f, h * 0.3f, CornerRadius(radius.x * 0.7f)))
                    }
                    drawPath(back, pale)
                    // One clean sheet peeking out.
                    drawRoundRect(Color.White, Offset(w * 0.12f, h * 0.18f), Size(w * 0.76f, h * 0.5f), CornerRadius(4.dp.toPx() * scale))
                    // Soft shadow, then the front pocket fading from the folder colour to near white.
                    drawRoundRect(color.copy(alpha = 0.18f), Offset(0f, h * 0.36f), Size(w, h * 0.66f), radius)
                    drawRoundRect(Brush.verticalGradient(listOf(lerp(color, Color.White, 0.2f), lerp(color, Color.White, 0.78f)), h * 0.34f, h),
                        Offset(0f, h * 0.34f), Size(w, h * 0.66f), radius)
                }
                FolderStyle.GLASS -> {
                    val radius = CornerRadius(12.dp.toPx() * scale)
                    val back = Path().apply {
                        addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, h * 0.1f, w, h, radius))
                        addRoundRect(androidx.compose.ui.geometry.RoundRect(w * 0.54f, 0f, w, h * 0.3f, CornerRadius(radius.x * 0.7f)))
                    }
                    drawPath(back, Brush.linearGradient(listOf(color, lerp(color, Color.Black, 0.2f)), Offset.Zero, Offset(w, h)))
                    drawRoundRect(Color.White, Offset(w * 0.1f, h * 0.2f), Size(w * 0.8f, h * 0.5f), CornerRadius(4.dp.toPx() * scale))
                    // Frosted front panel: translucent white with a bright rim.
                    drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.72f), Color.White.copy(alpha = 0.5f)), h * 0.4f, h),
                        Offset(0f, h * 0.4f), Size(w, h * 0.6f), radius)
                    drawRoundRect(Color.White.copy(alpha = 0.9f), Offset(0f, h * 0.4f), Size(w, h * 0.6f), radius,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(1.2f.dp.toPx() * scale))
                }
                FolderStyle.REALISTIC -> {
                    val radius = CornerRadius(6.dp.toPx() * scale)
                    // Back panel with its tab, darker because it sits in shadow.
                    val back = Path().apply {
                        moveTo(0f, h * 0.08f + radius.x); lineTo(0f, h)
                        lineTo(w, h); lineTo(w, h * 0.16f); lineTo(w * 0.48f, h * 0.16f)
                        lineTo(w * 0.40f, 0f); lineTo(radius.x, 0f); lineTo(0f, radius.x); close()
                    }
                    drawPath(back, Brush.verticalGradient(listOf(lerp(color, Color.Black, 0.22f), lerp(color, Color.Black, 0.38f)), 0f, h))
                    // Sheets of paper standing inside.
                    drawRect(Color(0xFFE9E6DF), Offset(w * 0.10f, h * 0.10f), Size(w * 0.78f, h * 0.6f))
                    drawRect(Color.White, Offset(w * 0.14f, h * 0.16f), Size(w * 0.74f, h * 0.6f))
                    for (line in 1..3) drawLine(Color(0xFFCAD6E6), Offset(w * 0.2f, h * (0.2f + line * 0.06f)),
                        Offset(w * 0.8f, h * (0.2f + line * 0.06f)), 1.dp.toPx() * scale)
                    // Shadow of the front panel, then the front panel, lit from above.
                    drawRoundRect(Color.Black.copy(alpha = 0.18f), Offset(w * 0.01f, h * 0.36f), Size(w * 0.99f, h * 0.66f), radius)
                    drawRoundRect(Brush.verticalGradient(listOf(lerp(color, Color.White, 0.22f), color, lerp(color, Color.Black, 0.12f)),
                        h * 0.32f, h), Offset(0f, h * 0.32f), Size(w, h * 0.68f), radius)
                    drawLine(Color.White.copy(alpha = 0.45f), Offset(radius.x, h * 0.32f + 1.dp.toPx()),
                        Offset(w - radius.x, h * 0.32f + 1.dp.toPx()), 1.5f.dp.toPx() * scale)
                }
                FolderStyle.BINDER -> {
                    val radius = CornerRadius(8.dp.toPx() * scale)
                    drawRoundRect(Brush.horizontalGradient(listOf(lerp(color, Color.Black, 0.1f), color, lerp(color, Color.White, 0.1f)), 0f, w),
                        Offset.Zero, Size(w, h), radius)
                    drawRoundRect(lerp(color, Color.Black, 0.3f), Offset.Zero, Size(w * 0.18f, h), radius)
                    drawRect(lerp(color, Color.Black, 0.3f), Offset(w * 0.1f, 0f), Size(w * 0.08f, h))
                    for (ring in 0..2) {
                        val y = h * (0.22f + ring * 0.28f)
                        drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFF2F2F2), Color(0xFF9EA3A8)), y - 3.dp.toPx() * scale, y + 3.dp.toPx() * scale),
                            Offset(w * 0.1f, y - 3.dp.toPx() * scale), Size(w * 0.16f, 6.dp.toPx() * scale), CornerRadius(3.dp.toPx() * scale))
                    }
                    drawRoundRect(Color.White.copy(alpha = 0.92f), Offset(w * 0.36f, h * 0.3f), Size(w * 0.5f, h * 0.4f), CornerRadius(4.dp.toPx() * scale))
                }
                FolderStyle.CARD -> {
                    val radius = CornerRadius(12.dp.toPx() * scale)
                    drawRoundRect(Brush.linearGradient(listOf(lerp(color, Color.White, 0.55f), lerp(color, Color.White, 0.8f)), Offset.Zero, Offset(w, h)),
                        Offset.Zero, Size(w, h), radius)
                    drawRoundRect(color, Offset.Zero, Size(w * 0.1f, h), radius)
                    drawRect(color, Offset(w * 0.05f, 0f), Size(w * 0.05f, h))
                    // A small stack of pages in the lower right.
                    drawRoundRect(Color.White, Offset(w * 0.62f, h * 0.56f), Size(w * 0.24f, h * 0.3f), CornerRadius(2.dp.toPx() * scale))
                    drawRoundRect(lerp(color, Color.Black, 0.15f), Offset(w * 0.66f, h * 0.5f), Size(w * 0.24f, h * 0.3f),
                        CornerRadius(2.dp.toPx() * scale), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx() * scale))
                }
            }
        }
        val badgeSize = (30f * scale).sp
        when (style) {
            FolderStyle.FLAT -> Text(badge, Modifier.align(Alignment.Center).padding(top = (10 * scale).dp),
                color = Color.White.copy(alpha = 0.92f), fontSize = badgeSize, fontWeight = FontWeight.SemiBold)
            FolderStyle.SOFT -> Text(badge, Modifier.align(Alignment.Center).padding(top = (30 * scale).dp),
                color = lerp(color, Color.Black, 0.35f), fontSize = badgeSize, fontWeight = FontWeight.Medium)
            FolderStyle.GLASS -> Text(badge, Modifier.align(Alignment.Center).padding(top = (34 * scale).dp),
                color = lerp(color, Color.Black, 0.4f), fontSize = badgeSize, fontWeight = FontWeight.SemiBold)
            FolderStyle.REALISTIC -> Text(badge, Modifier.align(Alignment.Center).padding(top = (26 * scale).dp),
                color = Color.White.copy(alpha = 0.95f), fontSize = badgeSize, fontWeight = FontWeight.SemiBold)
            FolderStyle.BINDER -> Text(badge, Modifier.align(Alignment.Center).padding(start = (26 * scale).dp),
                color = lerp(color, Color.Black, 0.45f), fontSize = (24f * scale).sp, fontWeight = FontWeight.SemiBold)
            FolderStyle.CARD -> {
                Text(badge, Modifier.align(Alignment.TopStart).padding(start = (20 * scale).dp, top = (10 * scale).dp),
                    color = lerp(color, Color.Black, 0.45f), fontSize = badgeSize, fontWeight = FontWeight.SemiBold)
                Text("$count", Modifier.align(Alignment.BottomStart).padding(start = (20 * scale).dp, bottom = (8 * scale).dp),
                    color = lerp(color, Color.Black, 0.5f), fontSize = (13f * scale).sp)
            }
        }
    }
}

/** A notebook shown by its first page, with its name and a ⌄ menu. */
@Composable
fun NotebookTile(book: NamedNotebook, enabled: Boolean, onOpen: () -> Unit, iconSize: LibraryIconSize = LibraryIconSize.MEDIUM,
    menu: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var options by remember { mutableStateOf(false) }
    val locale = androidx.compose.ui.platform.LocalLocale.current.platformLocale
    OutlinedCard(Modifier.widthIn(max=iconSize.tileWidth.dp).fillMaxWidth(), shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(enabled = enabled, onClick = onOpen)) {
                Text(if (book.modified > 0) java.text.SimpleDateFormat("MMM d, HH:mm", locale).format(java.util.Date(book.modified)) else "On this device",
                    maxLines=1,overflow=TextOverflow.Ellipsis,style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(book.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            }
            if (book.favorite) AppGlyph(AppIcon.STAR, Modifier.size(16.dp), color = Color(0xFFF5B400))
            Box {
                IconButton(onClick = { options = true }, enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = "Options for ${book.name}" }) { AppGlyph(AppIcon.MORE) }
                DropdownMenu(options, onDismissRequest = { options = false }) { menu { options = false } }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
        NotebookThumbnail(book, Modifier.fillMaxWidth().height(iconSize.previewHeight.dp)
            .clickable(enabled = enabled, onClick = onOpen).semantics { contentDescription = "Notebook ${book.name}" })
    }
}

@Composable
private fun TileName(name: String, nameWidth: Int, menu: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = true }.padding(horizontal = 6.dp, vertical = 6.dp)
            .semantics { contentDescription = "Options for $name" }, verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.widthIn(max = nameWidth.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium)
            AppGlyph(AppIcon.CHEVRON_DOWN, Modifier.size(16.dp))
        }
        DropdownMenu(open, onDismissRequest = { open = false }) { menu { open = false } }
    }
}

/** Colour choices for a folder; [chosen] is ARGB. */
@Composable
fun FolderColorRow(chosen: Int, onChoose: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Black is offered too; it is not one of the automatic folder colours.
        (FOLDER_COLORS + SWATCH_BLACK).forEach { value ->
            val on = value == chosen
            Box(Modifier.size(30.dp).clip(CircleShape).background(Color(value))
                .border(if (on) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                .clickable { onChoose(value) }.semantics { contentDescription = "Folder colour"; selected = on })
        }
    }
}

/** Folder colours are always opaque; #000000 remains distinct from the automatic-colour sentinel. */
fun parseFolderRgb(value: String): Int? = value.trim().removePrefix("#")
    .takeIf { it.matches(Regex("[0-9a-fA-F]{6}")) }?.toLong(16)?.let { (0xff000000L or it).toInt() }

@Composable
internal fun FolderColorPicker(chosen: Int, onChoose: (Int) -> Unit) {
    var spectrum by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FolderColorRow(chosen, onChoose)
        // Any other colour is picked by eye on the same spectrum as custom ink colours, not by typing a code.
        TextButton(onClick = { spectrum = true }) {
            Box(Modifier.size(20.dp).clip(CircleShape).background(Brush.sweepGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.8f, 0.95f) })))
            Text("More colours…", Modifier.padding(start = 8.dp))
        }
    }
    if (spectrum) CustomInkColorDialog(chosen or 0xFF000000.toInt(), allowOpacity = false, onDismiss = { spectrum = false }) {
        onChoose(it or 0xFF000000.toInt()); spectrum = false
    }
}
