package com.opennote.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal val LocalFloatingToolbar = staticCompositionLocalOf { false }

/** The scroll viewport excludes the fixed control slots, so scrolling cannot move or cover them. */
@Composable
fun PinnedToolbarLayout(position: ToolbarPosition = ToolbarPosition.TOP,
    navigation: @Composable () -> Unit, pinned: @Composable () -> Unit,
    tools: @Composable () -> Unit, trailing: @Composable () -> Unit,
    showDrawingTools: Boolean = true, quickToggle: @Composable () -> Unit = {}) {
    CompositionLocalProvider(LocalFloatingToolbar provides true) {
        if (position == ToolbarPosition.LEFT || position == ToolbarPosition.RIGHT) {
            Surface(Modifier.width(100.dp).fillMaxHeight().padding(4.dp), shape = RoundedCornerShape(20.dp), tonalElevation = 2.dp) {
                Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    FlowRow(maxItemsInEachRow = 2, modifier = Modifier.fillMaxWidth(), content = { navigation() })
                    if (showDrawingTools) {
                        FlowRow(maxItemsInEachRow = 2, modifier = Modifier.fillMaxWidth(), content = { pinned() })
                        androidx.compose.material3.HorizontalDivider()
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                            .semantics { contentDescription = "Drawing tools" }, horizontalAlignment = Alignment.CenterHorizontally) { tools() }
                        androidx.compose.material3.HorizontalDivider()
                        quickToggle()
                    } else Spacer(Modifier.weight(1f))
                    FlowRow(maxItemsInEachRow = 2, modifier = Modifier.fillMaxWidth(), content = { trailing() })
                }
            }
        } else BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            val wide = maxWidth >= 600.dp
            val controls: @Composable (Modifier) -> Unit = { modifier ->
                ToolbarCapsule(modifier) {
                    pinned()
                    VerticalDivider(Modifier.height(24.dp).padding(horizontal = 4.dp), thickness = 2.dp,
                        color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())
                        .semantics { contentDescription = "Drawing tools" },
                        verticalAlignment = Alignment.CenterVertically) { tools() }
                    VerticalDivider(Modifier.height(24.dp).padding(horizontal = 4.dp), thickness = 2.dp,
                        color = MaterialTheme.colorScheme.outlineVariant)
                    quickToggle()
                }
            }
            if (wide || !showDrawingTools) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                ToolbarCapsule { navigation() }
                if (showDrawingTools) controls(Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                ToolbarCapsule { trailing() }
            } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    ToolbarCapsule { navigation() }
                    ToolbarCapsule { trailing() }
                }
                controls(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ToolbarCapsule(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Surface(modifier, shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp, shadowElevation = 3.dp) {
        Row(Modifier.height(44.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically, content = content)
    }
}
