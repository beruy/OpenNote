package com.opennote.app

/** Text export only: handwriting is not silently OCR'd and private media is never published. */
fun notebookMarkdown(title: String, pages: List<Pair<Int, NoteDocument>>): String = buildString {
    append("# ").append(markdownEscape(title)).append("\n\n")
    append("> Text export: drawings, images, audio and video are not embedded. Use PDF or OpenNote export to preserve them.\n\n")
    pages.forEach { (index, page) ->
        append("## ").append(markdownEscape(page.heading?.title ?: "Page ${index + 1}")).append("\n\n")
        // Match the canvas' visible content: folded sticky-note contents stay hidden.
        page.shownStrokes().forEach { ink ->
            when (ink.tool) {
                InkTool.TEXT -> {
                    val style = ink.textStyle
                    val marker = (if (style.strike) "~~" else "") + (if (style.bold) "**" else "") + (if (style.italic) "*" else "")
                    val closing = (if (style.italic) "*" else "") + (if (style.bold) "**" else "") + (if (style.strike) "~~" else "")
                    append(ink.text.orEmpty().lines().joinToString("  \n") { line -> if (line.isBlank()) "" else marker + markdownEscape(line) + closing }).append("\n\n")
                }
                InkTool.TABLE -> ink.table?.let { table ->
                    repeat(table.rows) { row ->
                        append("| ")
                        append((0 until table.columns).joinToString(" | ") { column ->
                            markdownEscape(table.cell(row, column)).replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
                        })
                        append(" |\n")
                        if (row == 0) append("| ").append(List(table.columns) { "---" }.joinToString(" | ")).append(" |\n")
                    }
                    append('\n')
                }
                else -> Unit
            }
        }
    }
}

internal fun markdownEscape(text: String): String = buildString {
    text.forEach { char ->
        if (char in "\\`*_{}[]()<>#+-.!|~") append('\\')
        append(char)
    }
}
