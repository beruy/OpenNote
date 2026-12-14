package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp

@Composable
fun HomeHeaderBackdrop(modifier: Modifier) {
    Canvas(modifier) {
        drawRect(Brush.radialGradient(listOf(Color(0xFFB8DCF5).copy(alpha = .55f), Color.Transparent),
            center = Offset(size.width * .4f, 0f), radius = size.width * .65f))
        drawRect(Brush.radialGradient(listOf(Color(0xFFB8F0E8).copy(alpha = .4f), Color.Transparent),
            center = Offset(size.width * .85f, 0f), radius = size.width * .4f))
        val step = 18.dp.toPx()
        var x = step
        while (x < size.width) {
            var y = step / 2
            while (y < size.height) {
                drawCircle(Color.White.copy(alpha = .8f * (1f - y / size.height)), 1.dp.toPx(), Offset(x, y))
                y += step
            }
            x += step
        }
    }
}

@Composable
fun HomeNavigationRail(onHome: () -> Unit, onFavorites: () -> Unit, onFolders: () -> Unit, onCreate: () -> Unit,
    destination: String = "Home") {
    Column(Modifier.width(72.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLow)
        .padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        HomeRailAction("Home", AppIcon.HOME, destination == "Home", onHome)
        HomeRailAction("Favorites", AppIcon.STAR, destination == "Favorites", onFavorites)
        HomeRailAction("Browse folders", AppIcon.FOLDER, destination == "Folders", onFolders)
        IconButton(onClick = onCreate, modifier = Modifier.semantics { contentDescription = "Create content" }) { AppGlyph(AppIcon.PLUS) }
    }
}

@Composable
private fun HomeRailAction(label: String, icon: AppIcon, active: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.clip(RoundedCornerShape(20.dp))
        .background(if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
        .semantics { contentDescription = label; selected = active }) {
        AppGlyph(icon, color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun HomeCreateButton(expanded: Boolean, enabled: Boolean, onToggle: () -> Unit, onDismiss: () -> Unit,
    onCanvas: () -> Unit, onPdf: () -> Unit, onRestore: () -> Unit, onPhoto: () -> Unit,
    onScan: () -> Unit, onImages: () -> Unit, onFolder: () -> Unit, canCreateCanvas: Boolean = true) {
    var documents by remember { mutableStateOf(false) }
    LaunchedEffect(expanded) { if (!expanded) documents = false }
    Box {
        FloatingActionButton(onClick = { if (enabled) { documents = false; onToggle() } },
            shape = RoundedCornerShape(28.dp), modifier = Modifier.semantics { contentDescription = "Add folder or import" }) {
            AppGlyph(AppIcon.PLUS)
        }
        DropdownMenu(expanded, onDismissRequest = onDismiss, modifier = Modifier.width(400.dp).heightIn(max = 580.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Let’s get started", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = onDismiss) { AppGlyph(AppIcon.CLOSE, Modifier.semantics { contentDescription = "Close create panel" }) }
            }
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HomeCreateTile("Canvas", if (canCreateCanvas) "Draw and write" else "Notebook limit reached",
                    AppIcon.PEN, enabled && canCreateCanvas, Modifier.weight(1f), onCanvas)
                HomeCreateTile("File & Doc", "PDF, Office, OpenNote", AppIcon.IMPORT, enabled, Modifier.weight(1f)) { documents = !documents }
            }
            if (documents) {
                DropdownMenuItem(text = { Text("Import PDF / Office") }, enabled = enabled, onClick = onPdf)
                DropdownMenuItem(text = { Text("Import OpenNote file") }, enabled = enabled, onClick = onRestore)
                HorizontalDivider()
            }
            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.CAMERA) }, text = { Text("Take Photo") }, enabled = enabled, onClick = onPhoto)
            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SCREENSHOT) }, text = { Text("Scan") }, enabled = enabled, onClick = onScan)
            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.IMAGE) }, text = { Text("Photos") }, enabled = enabled, onClick = onImages)
            HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.FOLDER) }, text = { Text("Folder") }, enabled = enabled, onClick = onFolder)
        }
    }
}

@Composable
private fun HomeCreateTile(title: String, subtitle: String, icon: AppIcon, enabled: Boolean,
    modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)
        .clickable(enabled = enabled, onClick = onClick).padding(vertical = 24.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AppGlyph(icon, Modifier.size(30.dp), color = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Text(subtitle, style = MaterialTheme.typography.labelSmall)
    }
}
