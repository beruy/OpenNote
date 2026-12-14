package com.opennote.app

/** Bounded, case-insensitive labels for reusable objects, independent of notebook tags. */
fun normalizeElementTags(value: String): String = notebookTags(value).map { it.take(40) }
    .distinctBy(::notebookTagKey).take(20).joinToString(", ")

fun elementTagCatalog(elements: List<LibraryElement>): List<LibraryTag> = elements
    .flatMap { notebookTags(it.tags) }.groupBy(::notebookTagKey).values
    .map { LibraryTag(it.first(), it.size) }.sortedBy { notebookTagKey(it.name) }

/** Keep original indices for insertion, dragging, and editing after filtering. */
fun filteredLibraryElements(elements: List<LibraryElement>, tag: String?): List<IndexedValue<LibraryElement>> =
    elements.withIndex().filter { item -> tag == null || notebookTags(item.value.tags).any { notebookTagKey(it) == notebookTagKey(tag) } }
