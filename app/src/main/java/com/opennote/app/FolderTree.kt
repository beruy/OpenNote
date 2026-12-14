package com.opennote.app

import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * IDs are stable; labels and parents can change without moving notebook files. [color] is the
 * folder's ARGB colour on the home screen; 0 means one picked from its name. [style] names the folder's own
 * icon style; empty means it follows the library's default style.
 */
data class FolderInfo(val id: String,val name: String,val parentId: String = "",val color: Int = 0,
    val trashed: Boolean = false, val modified: Long = 0L, val style: String = "")

/**
 * How folders look on the home screen, shared by every device through sync. [folderStyle] is the default icon
 * style (empty: the app's default) and [modified] decides which device's choice wins.
 */
data class LibraryDisplay(val folderStyle: String = "", val tallFolders: Boolean = false, val modified: Long = 0L) {
    init { require(validFolderStyleName(folderStyle)) }
}

/** Style names are stored as text so newer styles survive on devices that don't know them yet. */
internal fun validFolderStyleName(name: String) = name.length <= 32 && name.all { it.isLetterOrDigit() || it == '_' }

internal fun writeLibraryDisplay(data: DataOutputStream, display: LibraryDisplay) {
    data.writeUTF(display.folderStyle); data.writeBoolean(display.tallFolders); data.writeLong(display.modified)
}
internal fun readLibraryDisplay(data: DataInputStream) = LibraryDisplay(data.readUTF(), data.readBoolean(), data.readLong())

/** Colours offered for folders, as on Notewise's home screen. */
val FOLDER_COLORS = listOf(0xFFF5C02E, 0xFF5B9CF5, 0xFF72CF6E, 0xFFEE6A5F, 0xFFE364E6, 0xFFF23D8A,
    0xFF22C7EE, 0xFFF29A38, 0xFF8E7CF0, 0xFF9AA4B2).map { it.toInt() }

/** The colour a folder is shown in: its own, or a steady one chosen from its id. */
fun FolderInfo.displayColor(): Int = if (color != 0) color else FOLDER_COLORS[Math.floorMod(id.hashCode(), FOLDER_COLORS.size)]

/** What a folder icon shows: a leading emoji in the name, otherwise the name's first letter. */
fun folderBadge(name: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return ""
    val first = trimmed.codePointAt(0)
    if (Character.isLetterOrDigit(first)) return String(Character.toChars(first)).uppercase()
    // An emoji may be several code points (variation selectors, joiners); keep all of them.
    var end = 0
    while (end < trimmed.length) {
        val point = trimmed.codePointAt(end)
        if (Character.isLetterOrDigit(point) || Character.isWhitespace(point)) break
        end += Character.charCount(point)
    }
    return trimmed.substring(0, end).take(16)
}
/** The folder's name without the emoji shown on its icon. */
fun folderLabel(name: String): String {
    val badge = folderBadge(name)
    return if (badge.isNotEmpty() && !Character.isLetterOrDigit(name.trim().codePointAt(0))) name.trim().removePrefix(badge).trim().ifEmpty { name } else name
}

private fun NotebookLibrary.folderNodes(): List<FolderInfo> {
    val details = folderDetails.associateBy { it.id }
    return folders.map { details[it] ?: FolderInfo(it,it) }
}

fun NotebookLibrary.folderInfo(id: String): FolderInfo? =
    if (id !in folders) null else folderDetails.firstOrNull { it.id == id } ?: FolderInfo(id,id)
fun NotebookLibrary.folderName(id: String): String = folderInfo(id)?.name ?: id
fun NotebookLibrary.folderChildren(parentId: String = "", includeTrashed: Boolean = false): List<FolderInfo> =
    folderNodes().filter { it.parentId == parentId && (includeTrashed || !isFolderTrashed(it.id)) }
fun NotebookLibrary.folderAncestors(id: String): List<FolderInfo> {
    val result = mutableListOf<FolderInfo>()
    val nodes = folderNodes().associateBy { it.id }
    val seen = mutableSetOf<String>()
    var next = nodes[id]
    while (next != null && seen.add(next.id)) {
        result += next
        next = nodes[next.parentId]
    }
    return result.asReversed()
}
fun NotebookLibrary.folderPath(id: String): String = folderAncestors(id).joinToString(" / ") { it.name }.ifEmpty { id }
fun NotebookLibrary.folderSubtree(id: String): Set<String> {
    val result = mutableSetOf<String>()
    val children = folderNodes().groupBy { it.parentId }
    fun visit(value: String) {
        if (!result.add(value)) return
        children[value].orEmpty().forEach { visit(it.id) }
    }
    if (id in folders) visit(id)
    return result
}
fun NotebookLibrary.folderTree(includeTrashed: Boolean = false): List<FolderInfo> {
    val result = mutableListOf<FolderInfo>()
    val children = folderNodes().groupBy { it.parentId }
    fun visit(parent: String) { children[parent].orEmpty().forEach { result += it;visit(it.id) } }
    visit("")
    return if (includeTrashed) result else result.filterNot { isFolderTrashed(it.id) }
}

internal fun NotebookLibrary.validateFolderTree() {
    val ids = folders.toSet()
    require(folderDetails.map { it.id }.distinct().size == folderDetails.size)
    require(folderDetails.all { it.id in ids && NotebookLibrary.validName(it.name) &&
        (it.parentId.isEmpty() || it.parentId in ids) && it.parentId != it.id && validFolderStyleName(it.style) })
    val nodes = folderNodes().associateBy { it.id }
    folders.forEach { id ->
        val seen = mutableSetOf<String>()
        var current = nodes[id]
        while (current != null) {
            require(seen.add(current.id)) { "A folder cannot contain itself" }
            require(seen.size <= 16) { "Folders support up to 16 levels" }
            current = nodes[current.parentId]
        }
    }
    val siblings = nodes.values.filterNot { isFolderTrashed(it.id) }.groupBy { it.parentId }
    require(siblings.values.all { children -> children.map { it.name }.distinct().size == children.size }) {
        "A folder with this name already exists here"
    }
}

/** Folder details: v4 adds color; v5 adds trash state and modification time; v7 adds the icon style. */
internal fun writeFolderDetails(data: DataOutputStream,details: List<FolderInfo>,withStyle: Boolean = false) {
    data.writeInt(details.size)
    details.forEach { data.writeUTF(it.id);data.writeUTF(it.name);data.writeUTF(it.parentId);data.writeInt(it.color);data.writeBoolean(it.trashed);data.writeLong(it.modified)
        if (withStyle) data.writeUTF(it.style) }
}
internal fun readFolderDetails(data: DataInputStream,withColor: Boolean,withTrash: Boolean = false,withStyle: Boolean = false): List<FolderInfo> {
    val count = data.readInt();require(count in 0..100)
    return List(count) { FolderInfo(data.readUTF(),data.readUTF(),data.readUTF(),if (withColor) data.readInt() else 0,
        withTrash && data.readBoolean(),if (withTrash) data.readLong() else 0L,if (withStyle) data.readUTF() else "") }
}

/** Libraries without folder styles keep the older format, so devices not yet updated can still read them. */
internal val NotebookLibrary.usesFolderStyles: Boolean
    get() = display != LibraryDisplay() || folderDetails.any { it.style.isNotEmpty() }
