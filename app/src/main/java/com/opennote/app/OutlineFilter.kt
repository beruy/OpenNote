package com.opennote.app

internal enum class OutlineFilter(val label: String) {
    ALL("All headings"), PDF("PDF outline only"), CUSTOM("Custom outline only");

    fun apply(entries: List<OutlineEntry>): List<OutlineEntry> = when (this) {
        ALL -> entries
        PDF -> entries.filter { it.pdfSource != null }
        CUSTOM -> entries.filter { it.pdfSource == null }
    }
}

