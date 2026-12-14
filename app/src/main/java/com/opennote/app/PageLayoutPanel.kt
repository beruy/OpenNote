package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
fun PageLayoutPanel(notes: NoteViewModel,onDismiss: () -> Unit) {
    ToolSettingsPanel(onDismissRequest=onDismiss,title={Text("Scroll and layout")},
        confirmButton={TextButton(onClick=onDismiss) {Text("Done")}},text={
            Column {
                Text("Scroll direction",style=MaterialTheme.typography.labelLarge)
                PageLayoutChoice("Vertical",!notes.horizontalPages) {notes.selectHorizontalPages(false)}
                PageLayoutChoice("Horizontal",notes.horizontalPages) {notes.selectHorizontalPages(true)}
                HorizontalDivider(Modifier.padding(vertical=8.dp))
                Text("Page layout",style=MaterialTheme.typography.labelLarge)
                PageLayoutChoice("Single page",!notes.twoPageLayout) {notes.selectTwoPageLayout(false)}
                PageLayoutChoice("Two pages",notes.twoPageLayout) {notes.selectTwoPageLayout(true)}
            }
        })
}

@Composable
private fun PageLayoutChoice(label: String,selected: Boolean,onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected,role=Role.RadioButton,onClick=onClick).padding(vertical=4.dp),
        verticalAlignment=Alignment.CenterVertically) {
        RadioButton(selected,onClick=null)
        Text(label,Modifier.padding(start=8.dp))
    }
}
