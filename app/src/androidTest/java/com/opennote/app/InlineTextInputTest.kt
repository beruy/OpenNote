package com.opennote.app

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextRange
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class InlineTextInputTest {
    @get:Rule val compose = createComposeRule()

    @Test fun imeEditsInTheMiddleSurviveFormattingAndExternalReplacement() {
        val edit = mutableStateOf(InlineText(null, InkPoint(0.1f, 0.1f), "one three", TextFormat()))
        var bounds: TextBounds? = null
        compose.setContent {
            MaterialTheme {
                Box {
                    InlineTextEditor(edit.value, null, PageViewport(1000f, 1000f),
                        onBoundsChange = { bounds = it }, onTextChange = { edit.value = edit.value.copy(text = it) })
                }
            }
        }
        val field = compose.onNode(hasSetTextAction())
        field.performTextInputSelection(TextRange(4))
        field.performTextInput("two ")
        field.assertTextEquals("one two three")
        compose.runOnIdle {
            assertEquals("one two three", edit.value.text)
            assertTrue(requireNotNull(bounds).right > requireNotNull(bounds).left)
            edit.value = edit.value.copy(format = edit.value.format.copy(style = TextStyleSpec(font = TextFont.CAVEAT)))
        }
        field.performTextInput("new ")
        field.assertTextEquals("one two new three")
        compose.runOnIdle { edit.value = edit.value.copy(text = "Replacement") }
        field.assertTextEquals("Replacement")
        compose.runOnIdle { assertEquals(TextFont.CAVEAT, edit.value.format.style.font) }
    }
}
