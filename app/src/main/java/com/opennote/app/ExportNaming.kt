package com.opennote.app

/**
 * File name ending for exported pages ([pages] are 0-based): nothing for the whole notebook, "-page-5" for one page,
 * "-pages-3-7" for a run and "-pages-1-3,5,8-9" for several runs. A very long list becomes "-selected-pages"; the
 * system save dialog still lets the name be changed.
 */
internal fun exportPagesSuffix(pages: List<Int>, pageCount: Int): String {
    val chosen = pages.filter { it >= 0 }.distinct().sorted()
    if (chosen.isEmpty() || chosen.size == pageCount && chosen.last() == pageCount - 1) return ""
    if (chosen.size == 1) return "-page-${chosen[0] + 1}"
    val runs = mutableListOf<IntRange>()
    var start = chosen[0]
    var end = start
    for (page in chosen.drop(1)) {
        if (page == end + 1) end = page else { runs += start..end; start = page; end = page }
    }
    runs += start..end
    val list = runs.joinToString(",") { run -> if (run.first == run.last) "${run.first + 1}" else "${run.first + 1}-${run.last + 1}" }
    return if (list.length > 40) "-selected-pages" else "-pages-$list"
}

/** The notebook name made safe for a file name. */
internal fun exportBaseName(name: String?): String =
    name?.replace(Regex("[^\\p{L}\\p{N} _-]"), "_")?.trim()?.ifEmpty { null } ?: "OpenNote"
