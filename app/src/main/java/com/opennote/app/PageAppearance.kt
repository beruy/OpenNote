package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

/** Both scope choices use the same transformation and become one notebook undo command. */
fun Notebook.withPageAppearance(template: PageTemplate, style: PaperStyle, size: PageSize,
    allPages: Boolean, removeBackground: Boolean = false): Notebook = copy(pages = pages.mapIndexed { index, page ->
    if (!allPages && index != current) page
    else page.withPageSize(size).copy(template = template, paperStyle = style)
        .let { if (removeBackground) it.withBackground(null) else it }
})

@Composable
internal fun PageScopeSelector(allPages: Boolean, onChange: (Boolean) -> Unit) {
    Column {
        Text("Apply to", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!allPages, { onChange(false) }, label = { Text("Current page") })
            FilterChip(allPages, { onChange(true) }, label = { Text("Whole notebook") })
        }
    }
}
