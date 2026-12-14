package com.opennote.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun StudyQuizTypePicker(current: StudyQuizType, onChange: (StudyQuizType) -> Unit) {
    Column {
        Text("Question type",style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StudyQuizType.entries.forEach { type ->
                FilterChip(current == type,{ onChange(type) },label = { Text(type.label) })
            }
        }
    }
}
