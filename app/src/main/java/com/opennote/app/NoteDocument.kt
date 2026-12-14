package com.opennote.app

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

/** [pressure] is the normalized stylus pressure in 0..1; finger and mouse input use 1. */
data class InkPoint(val x: Float, val y: Float, val pressure: Float = 1f)
/** New tools are appended so stored ordinals stay valid. SHAPE ink is drawn as a sharp-cornered polyline. */
enum class InkTool { PEN, HIGHLIGHTER, SHAPE, FILLED_SHAPE, TEXT, IMAGE, AUDIO, TABLE, STICKY, VIDEO }

/** Shapes keep sharp corners; filled shapes also get a translucent interior. */
val InkTool.isShape: Boolean get() = this == InkTool.SHAPE || this == InkTool.FILLED_SHAPE

/** Background ruling drawn beneath the ink; it is never part of the strokes themselves. */
/** Built-in paper. Saved by ordinal, so new entries are only ever appended. */
enum class PageTemplate(val label: String) { BLANK("Blank"), LINED("Rule"), GRID("Grid"), DOTTED("Dot"), CORNELL("Cornell A"), MUSIC("Staff"),
    HEXAGON("Hexagonal grid"), ISOMETRIC("Isometric"), LEGAL("Legal"), ENGINEERING("Engineering grid"), CORNELL_B("Cornell B"),
    MUSIC_LARGE("Large staff"), TABLATURE("Guitar tab"), MONTHLY_PLANNER("Monthly planner"),
    WEEKLY_PLANNER("Weekly planner"), DAILY_PLANNER("Daily planner"), HABIT_TRACKER("Habit tracker"), MEAL_PLANNER("Meal planner"),
    LESSON_PLAN("Lesson plan") }
/** [points] are what is drawn; [shape], when present, is the editable definition those points came from. */
data class Ink(val points: List<InkPoint>, val color: Int, val width: Float, val tool: InkTool = InkTool.PEN,
    val shape: ShapeSpec? = null, val lineStyle: ShapeLineStyle = ShapeLineStyle.SOLID, val fillColor: Int? = null,
    val text: String = "", val image: String = "", val locked: Boolean = false,
    val penStyle: PenStyle = PenStyle.NATURAL, val textStyle: TextStyleSpec = TextStyleSpec(),
    val isBackground: Boolean = false, val opacity: Float = 1f, val groupId: String? = null,
    val highlighterSquareTip: Boolean = false, val imageEditSource: ImageEditSource? = null,
    val stickyFoldId: String? = null, val stickyFoldOwner: String? = null, val linkUrl: String? = null,
    val objectId: String? = null, val rawPenStyle: Int? = null)

enum class ShapeLineStyle(val label: String) { SOLID("Solid"), DOTTED("Dotted"), DASHED("Dashed"), DASH_DOT("Dash-dot"), SHORT_DASH("Short dash"), MIXED_DASH("Mixed dash") }

const val DEFAULT_HIGHLIGHTER_COLOR = 0xFFFFE066.toInt()

/** Highlighter strokes are much wider than pen strokes for the same slider value. */
fun highlighterWidth(slider: Float): Float = 8f + slider * 3f

data class IndexedInk(val index: Int, val ink: Ink)
data class InkEdit(val added: List<IndexedInk> = emptyList(), val removed: List<IndexedInk> = emptyList()) {
    fun applyTo(strokes: List<Ink>, reverse: Boolean = false): List<Ink> {
        val result = strokes.toMutableList()
        val remove = if (reverse) added else removed
        val insert = if (reverse) removed else added
        remove.sortedByDescending { it.index }.forEach {
            require(it.index in result.indices && result[it.index] == it.ink)
            result.removeAt(it.index)
        }
        insert.sortedBy { it.index }.forEach {
            require(it.index in 0..result.size)
            result.add(it.index, it.ink)
        }
        return result
    }
}
data class NoteDocument(
    val strokes: List<Ink> = emptyList(),
    val undo: List<InkEdit> = strokes.mapIndexed { i, ink -> InkEdit(added = listOf(IndexedInk(i, ink))) },
    val redo: List<InkEdit> = emptyList(),
    val color: Int = 0xFF18243B.toInt(),
    val width: Float = 3f,
    val highlighterColor: Int = DEFAULT_HIGHLIGHTER_COLOR,
    val template: PageTemplate = PageTemplate.BLANK,
    val bookmarked: Boolean = false,
    val paperStyle: PaperStyle = PaperStyle(),
    val pageSize: PageSize = PageSize(),
    val heading: PageHeading? = null,
    val linkAnchor: String? = null
) {
    /** Replacements preserve layer order and form one undo step. */
    fun replace(changes: Map<Int, Ink>): NoteDocument {
        val changed = changes.filter { (i, ink) -> i in strokes.indices && strokes[i] != ink }
        if (changed.isEmpty()) return this
        return edit(InkEdit(changed.map { IndexedInk(it.key, it.value) },
            changed.map { IndexedInk(it.key, strokes[it.key]) }))
    }
    fun addAll(inks: List<Ink>): NoteDocument = if (inks.isEmpty()) this else
        edit(InkEdit(added = inks.mapIndexed { i, ink -> IndexedInk(strokes.size + i, ink) }))
    fun add(ink: Ink): NoteDocument = edit(InkEdit(added = listOf(IndexedInk(strokes.size, ink))))
    fun erase(indices: Set<Int>): NoteDocument {
        val removed = strokes.mapIndexedNotNull { i, ink -> if (i in indices && !ink.locked) IndexedInk(i, ink) else null }
        return if (removed.isEmpty()) this else edit(InkEdit(removed = removed))
    }
    /** Moves and/or resizes the given strokes as one undoable edit, keeping them on the page. */
    fun transform(indices: Set<Int>, dx: Float, dy: Float, scale: Float): NoteDocument {
        val visible = indices.filter { it in strokes.indices && !strokes[it].locked }.toSet()
        val selected = withFoldedContents(strokes, visible).filter { !strokes[it].locked }.sorted()
        val box = selectionBounds(strokes, visible) ?: return this
        if (!dx.isFinite() || !dy.isFinite() || !scale.isFinite()) return this
        // A plain move of folded notes: each circle goes where it is dragged; its hidden paper follows as far as it fits.
        if (scale == 1f && visible.any { strokes[it].isFoldedSticky }) return movedWithFoldedNotes(visible, box, dx, dy)
        val footprint = selectionFootprintBounds(strokes, selected.toSet()) ?: return this
        var maxScale = SelectionBounds.MAX_SCALE
        fun limit(anchor: Float, min: Float, max: Float) {
            if (min < anchor) maxScale = minOf(maxScale, anchor / (anchor - min))
            if (max > anchor) maxScale = minOf(maxScale, (1f - anchor) / (max - anchor))
        }
        limit(box.minX, footprint.minX, footprint.maxX); limit(box.minY, footprint.minY, footprint.maxY)
        if (maxScale <= 0f) return this
        val s = scale.coerceIn(minOf(SelectionBounds.MIN_SCALE, maxScale), maxScale)
        val scaled = SelectionBounds(box.minX + (footprint.minX - box.minX) * s, box.minY + (footprint.minY - box.minY) * s,
            box.minX + (footprint.maxX - box.minX) * s, box.minY + (footprint.maxY - box.minY) * s)
        val (tx, ty) = scaled.clampTranslation(dx, dy)
        val changes = selected.mapNotNull { i ->
            val moved = strokes[i].transformed(box, s, tx, ty)
            if (moved == strokes[i]) null else i to moved
        }
        if (changes.isEmpty()) return this
        // Removing and re-adding at the same indices keeps the original layer order.
        return edit(InkEdit(added = changes.map { IndexedInk(it.first, it.second) },
            removed = changes.map { IndexedInk(it.first, strokes[it.first]) }))
    }
    /**
     * Replaces the page's background images (imported PDF pages or templates) with [background],
     * drawn below everything else, as one undoable step. Null only removes them.
     */
    fun withBackground(background: Ink?): NoteDocument {
        require(background == null || background.isBackground)
        val removed = strokes.mapIndexedNotNull { i, ink -> if (ink.isBackground) IndexedInk(i, ink) else null }
        if (removed.isEmpty() && background == null) return this
        return edit(InkEdit(added = listOfNotNull(background?.let { IndexedInk(0, it) }), removed = removed))
    }
    /**
     * One undoable step that removes [remove], puts [replaceWith] in place of other objects and adds
     * [append] on top (for example handwriting turned into the text of a text box).
     */
    fun exchange(remove: Set<Int>, replaceWith: Map<Int, Ink> = emptyMap(), append: List<Ink> = emptyList()): NoteDocument {
        val gone = remove.filter { it in strokes.indices }.toSet()
        val swapped = replaceWith.filterKeys { it in strokes.indices && it !in gone }
        val touched = (gone + swapped.keys).sorted()
        if (touched.isEmpty() && append.isEmpty()) return this
        val result = ArrayList<Ink>(strokes.size + append.size)
        val added = ArrayList<IndexedInk>()
        strokes.forEachIndexed { i, ink ->
            if (i in gone) return@forEachIndexed
            val next = swapped[i]
            if (next != null) added += IndexedInk(result.size, next)
            result += next ?: ink
        }
        append.forEach { added += IndexedInk(result.size, it); result += it }
        return edit(InkEdit(added = added, removed = touched.map { IndexedInk(it, strokes[it]) }))
    }
    private fun edit(edit: InkEdit): NoteDocument {
        val proposed = edit.applyTo(strokes)
        if (proposed.none { it.shape?.connector != null })
            return copy(strokes=proposed,undo=undo+edit,redo=emptyList())
        val resolved = resolveConnectors(proposed, strokes, pageSize)
        // Track untouched objects through insertions/deletions so attached lines join the same undo step.
        val origins = strokes.indices.map<Int, Int?> { it }.toMutableList()
        edit.removed.sortedByDescending { it.index }.forEach { origins.removeAt(it.index) }
        edit.added.sortedBy { it.index }.forEach { origins.add(it.index, null) }
        val extra = resolved.indices.filter { origins[it] != null && resolved[it] != proposed[it] }
        val combined = InkEdit(edit.added.map { it.copy(ink = resolved[it.index]) } + extra.map { IndexedInk(it, resolved[it]) },
            edit.removed + extra.map { IndexedInk(origins[it]!!, strokes[origins[it]!!]) })
        return copy(strokes = resolved, undo = undo + combined, redo = emptyList())
    }
    fun undoLast(): NoteDocument = if (undo.isEmpty()) this else copy(
        strokes = undo.last().applyTo(strokes, reverse = true), undo = undo.dropLast(1), redo = redo + undo.last())
    fun redoLast(): NoteDocument = if (redo.isEmpty()) this else copy(
        strokes = redo.last().applyTo(strokes), undo = undo + redo.last(), redo = redo.dropLast(1))
}

/** Versioned binary format; reject damaged files instead of replacing them with an empty page. */
object NoteCodec {
    private const val MAGIC = 0x4F4E4F54
    private const val VERSION = 28
    private const val MAX_POINTS = 4_000_000
    private const val MAX_STROKES = 100_000

    fun write(note: NoteDocument, output: OutputStream) {
        val ink = note.savedInk()
        // Only pages using new features require a newer reader, including their saved histories.
        val version = when {
            note.template == PageTemplate.LESSON_PLAN -> 28
            note.linkAnchor != null || ink.any { it.linkUrl?.startsWith("opennote:") == true } -> 27
            ink.any { it.objectId != null || it.shape?.connector != null } -> 26
            note.template == PageTemplate.HABIT_TRACKER || note.template == PageTemplate.MEAL_PLANNER -> 25
            ink.any { it.linkUrl != null } -> 24
            ink.any { it.tool == InkTool.TABLE && it.text.startsWith("$TABLE_HEADER_STYLE_MAGIC\n") } -> 23
            ink.any { it.stickyFoldId != null || it.stickyFoldOwner != null } -> 22
            ink.any { it.shape?.kind == ShapeKind.FREE_CURVE } -> 21
            ink.any { it.imageEditSource != null } -> 20
            else -> 19
        }
        val data = DataOutputStream(output)
        data.writeInt(MAGIC)
        data.writeInt(version)
        data.writeInt(note.color)
        require(note.width.isFinite() && note.width in 1f..10f)
        data.writeFloat(note.width)
        data.writeInt(note.highlighterColor)
        data.writeByte(note.template.ordinal)
        data.writeBoolean(note.bookmarked)
        data.writeInt(note.paperStyle.color); data.writeInt(note.paperStyle.rulingColor); data.writeFloat(note.paperStyle.spacing); data.writeFloat(note.paperStyle.lineWidth)
        data.writeFloat(note.pageSize.width); data.writeFloat(note.pageSize.height)
        data.writeBoolean(note.heading != null)
        note.heading?.let { data.writeUTF(it.title);data.writeByte(it.level) }
        if (version >= 27) {
            require(note.linkAnchor == null || validPageAnchor(note.linkAnchor))
            data.writeUTF(note.linkAnchor.orEmpty())
        }
        // Deduplicate image payloads across visible ink and undo/redo snapshots.
        val images = ink.flatMap(Ink::embeddedMedia).distinct().toList()
        require(images.size <= 1000)
        var imageBudget = 32 * 1024 * 1024
        data.writeInt(images.size)
        images.forEach {
            val bytes = it.toByteArray(Charsets.US_ASCII)
            require(bytes.size in 1..minOf(4 * 1024 * 1024, imageBudget))
            imageBudget -= bytes.size
            data.writeInt(bytes.size); data.write(bytes)
        }
        val imageIds = images.withIndex().associate { it.value to it.index }
        var remaining = MAX_POINTS
        fun writeInk(ink: Ink) {
            require(ink.width.isFinite() && ink.width > 0f)
            require(ink.points.isNotEmpty() && ink.points.size <= remaining)
            remaining -= ink.points.size
            data.writeInt(ink.color)
            data.writeFloat(ink.width)
            data.writeByte(ink.tool.ordinal)
            val shape = ink.shape
            data.writeBoolean(shape != null)
            if (shape != null) {
                data.writeByte(shape.kind.ordinal)
                data.writeFloat(shape.rotation)
                data.writeInt(shape.controls.size)
                shape.controls.forEach {
                    data.writeFloat(it.x)
                    data.writeFloat(it.y)
                }
                data.writeFloat(shape.detail)
                data.writeInt(shape.corners)
                // Version 13: corner radius, for all corners and corner by corner.
                data.writeFloat(shape.rounding)
                data.writeInt(shape.cornerRounds.size)
                shape.cornerRounds.forEach(data::writeFloat)
                data.writeByte(shape.startHead.ordinal); data.writeByte(shape.endHead.ordinal)
                data.writeBoolean(shape.squareCaps); data.writeBoolean(shape.show3dLines)
                if (version >= 26) writeConnector(data, shape.connector)
            }
            data.writeByte(ink.lineStyle.ordinal)
            data.writeBoolean(ink.fillColor != null)
            ink.fillColor?.let(data::writeInt)
            require(ink.text.length <= 16000)
            data.writeUTF(ink.text)
            data.writeInt(imageIds[ink.image] ?: -1)
            data.writeBoolean(ink.locked)
            val styleOrdinal = ink.rawPenStyle ?: ink.penStyle.ordinal
            require(styleOrdinal in 0..255)
            data.writeByte(styleOrdinal)
            data.writeBoolean(ink.textStyle.bold); data.writeBoolean(ink.textStyle.italic)
            data.writeBoolean(ink.textStyle.underline); data.writeBoolean(ink.textStyle.strike)
            data.writeByte(ink.textStyle.font.ordinal); data.writeByte(ink.textStyle.alignment.ordinal)
            data.writeBoolean(ink.textStyle.background != null)
            ink.textStyle.background?.let(data::writeInt)
            data.writeFloat(ink.textStyle.backgroundRounding)
            data.writeFloat(ink.textStyle.padding)
            require(!ink.isBackground || ink.locked && ink.tool == InkTool.IMAGE)
            data.writeBoolean(ink.isBackground)
            require(ink.opacity.isFinite() && ink.opacity in 0f..1f)
            data.writeFloat(ink.opacity)
            require(ink.groupId == null || ink.groupId.isNotBlank() && ink.groupId.length <= 80)
            data.writeBoolean(ink.groupId != null)
            ink.groupId?.let(data::writeUTF)
            data.writeBoolean(ink.highlighterSquareTip)
            if (version >= 20) {
                val source = ink.imageEditSource
                data.writeInt(source?.let { imageIds.getValue(it.image) } ?: -1)
                if (source != null) {
                    require(ink.tool == InkTool.IMAGE && ink.image.isNotEmpty() && ink.points.size == 4)
                    val crop = source.bounds
                    data.writeFloat(crop.left); data.writeFloat(crop.top)
                    data.writeFloat(crop.right); data.writeFloat(crop.bottom)
                }
            }
            if (version >= 22) {
                data.writeUTF(ink.stickyFoldId.orEmpty())
                data.writeUTF(ink.stickyFoldOwner.orEmpty())
            }
            if (version >= 24) {
                require(ink.linkUrl == null || ink.canCarryCanvasLink && canvasLinkAddress(ink.linkUrl) == ink.linkUrl)
                data.writeUTF(ink.linkUrl.orEmpty())
            }
            if (version >= 26) {
                require(ink.objectId == null || validConnectorId(ink.objectId))
                data.writeUTF(ink.objectId.orEmpty())
            }
            data.writeInt(ink.points.size)
            ink.points.forEach {
                require(it.x.isFinite() && it.x in 0f..1f && it.y.isFinite() && it.y in 0f..1f)
                require(it.pressure.isFinite() && it.pressure in 0f..1f)
                data.writeFloat(it.x)
                data.writeFloat(it.y)
                data.writeFloat(it.pressure)
            }
        }
        fun writeCount(count: Int) {
            require(count in 0..MAX_STROKES)
            data.writeInt(count)
        }
        writeCount(note.strokes.size)
        note.strokes.forEach(::writeInk)
        for (history in listOf(note.undo, note.redo)) {
            writeCount(history.size)
            for (edit in history) for (entries in listOf(edit.added, edit.removed)) {
                writeCount(entries.size)
                entries.forEach {
                    require(it.index in 0..MAX_STROKES)
                    data.writeInt(it.index)
                    writeInk(it.ink)
                }
            }
        }
        data.flush()
    }

    fun read(input: InputStream): NoteDocument {
        val data = DataInputStream(input)
        require(data.readInt() == MAGIC) { "Invalid note file" }
        val version = data.readInt()
        require(version in 1..VERSION) { "Unsupported note version" }
        val color = data.readInt()
        val width = data.readFloat()
        require(width.isFinite() && width in 1f..10f)
        // Versions 1 and 2 had no highlighter, tool, or pressure data.
        val highlighterColor = if (version >= 3) data.readInt() else DEFAULT_HIGHLIGHTER_COLOR
        // Version 4 added the page template; older notes open on a blank page.
        val template = if (version >= 4) {
            requireNotNull(PageTemplate.entries.getOrNull(data.readUnsignedByte())) { "Unknown page template" }
        } else PageTemplate.BLANK
        val bookmarked = version >= 7 && data.readBoolean()
        val paperStyle = if (version >= 9) PaperStyle(data.readInt(), data.readInt(), data.readFloat(), if (version >= 17) data.readFloat() else 1f) else PaperStyle()
        val pageSize = if (version >= 11) PageSize(data.readFloat(),data.readFloat()) else PageSize()
        val heading = if (version >= 12 && data.readBoolean()) PageHeading(data.readUTF(),data.readUnsignedByte()) else null
        val linkAnchor = if (version >= 27) data.readUTF().ifEmpty { null } else null
        require(linkAnchor == null || validPageAnchor(linkAnchor))
        val images = if (version >= 7) {
            val count = data.readInt(); require(count in 0..1000)
            var budget = 32 * 1024 * 1024
            List(count) {
                val length = data.readInt(); require(length in 1..minOf(4 * 1024 * 1024, budget))
                budget -= length
                EmbeddedMediaPool.share(ByteArray(length).also(data::readFully).toString(Charsets.US_ASCII))
            }
        } else emptyList()
        var remaining = MAX_POINTS
        fun readCount(): Int = data.readInt().also { require(it in 0..MAX_STROKES) }
        fun readInk(): Ink {
            val inkColor = data.readInt()
            val inkWidth = data.readFloat()
            require(inkWidth.isFinite() && inkWidth > 0f)
            val tool = if (version >= 3) {
                requireNotNull(InkTool.entries.getOrNull(data.readUnsignedByte())) { "Unknown ink tool" }
            } else InkTool.PEN
            // Version 5 added editable shape definitions; older shapes stay plain outlines.
            val shape = if (version >= 5 && data.readBoolean()) {
                val kind = requireNotNull(ShapeKind.entries.getOrNull(data.readUnsignedByte())) { "Unknown shape kind" }
                val rotation = data.readFloat()
                val count = data.readInt()
                require(count in 1..MAX_SHAPE_CONTROLS)
                val controls = List(count) { InkPoint(data.readFloat(), data.readFloat()) }
                val detail = if (version >= 6) data.readFloat() else 0.5f
                val corners = if (version >= 6) data.readInt() else 5
                val rounding = if (version >= 13) data.readFloat() else 0f
                val cornerRounds = if (version >= 13) {
                    val n = data.readInt()
                    require(n in 0..MAX_SHAPE_CONTROLS)
                    List(n) { data.readFloat() }
                } else emptyList()
                val startHead = if (version >= 16) requireNotNull(LineHead.entries.getOrNull(data.readUnsignedByte())) else LineHead.DEFAULT
                val endHead = if (version >= 16) requireNotNull(LineHead.entries.getOrNull(data.readUnsignedByte())) else LineHead.DEFAULT
                val squareCaps = version >= 16 && data.readBoolean()
                val show3d = version < 16 || data.readBoolean()
                val connector = if (version >= 26) readConnector(data) else null
                ShapeSpec(kind, controls, rotation, detail, corners, rounding, cornerRounds, startHead, endHead, squareCaps, show3d, connector)
            } else null
            val lineStyle = if (version >= 6) requireNotNull(ShapeLineStyle.entries.getOrNull(data.readUnsignedByte()))
                else ShapeLineStyle.SOLID
            val fillColor = if (version >= 6 && data.readBoolean()) data.readInt() else null
            val text = if (version >= 7) data.readUTF().also { require(it.length <= 16000) } else ""
            val imageId = if (version >= 7) data.readInt() else -1
            require(imageId == -1 || imageId in images.indices)
            val image = if (imageId == -1) "" else images[imageId]
            val locked = version >= 7 && data.readBoolean()
            // Version 8 added pen styles; older pen strokes are natural (pressure) strokes.
            val styleOrdinal = if (version >= 8) data.readUnsignedByte() else PenStyle.NATURAL.ordinal
            val penStyle = PenStyle.entries.getOrNull(styleOrdinal) ?: PenStyle.NATURAL
            val rawPenStyle = styleOrdinal.takeIf { it !in PenStyle.entries.indices }
            val textStyle = if (version >= 9) {
                val bold = data.readBoolean(); val italic = data.readBoolean()
                val underline = data.readBoolean(); val strike = data.readBoolean()
                val font = requireNotNull(TextFont.entries.getOrNull(data.readUnsignedByte()))
                val alignment = requireNotNull(TextAlignment.entries.getOrNull(data.readUnsignedByte()))
                val background = if (data.readBoolean()) data.readInt() else null
                val rounding = if (version >= 18) data.readFloat() else 0f
                val padding = if (version >= 18) data.readFloat() else 0f
                TextStyleSpec(bold, italic, underline, strike, font, alignment, background, rounding, padding)
            } else TextStyleSpec()
            val isBackground = if (version >= 10) data.readBoolean() else locked && tool == InkTool.IMAGE
            require(!isBackground || locked && tool == InkTool.IMAGE)
            val opacity = if (version >= 14) data.readFloat() else 1f
            require(opacity.isFinite() && opacity in 0f..1f)
            val groupId = if (version >= 15 && data.readBoolean()) data.readUTF().also { require(it.isNotBlank() && it.length <= 80) } else null
            val highlighterSquareTip = version >= 19 && data.readBoolean()
            val originalId = if (version >= 20) data.readInt() else -1
            val source = if (originalId == -1) null else {
                require(tool == InkTool.IMAGE && image.isNotEmpty() && originalId in images.indices)
                ImageEditSource(images[originalId], ImageCrop(data.readFloat(), data.readFloat(), data.readFloat(), data.readFloat()))
            }
            val foldId = if (version >= 22) data.readUTF().takeIf(String::isNotEmpty) else null
            val foldOwner = if (version >= 22) data.readUTF().takeIf(String::isNotEmpty) else null
            require((foldId == null || tool == InkTool.STICKY && foldId.length == 36) && (foldOwner == null || foldOwner.length == 36))
            val link = if (version >= 24) data.readUTF().takeIf(String::isNotEmpty) else null
            val objectId = if (version >= 26) data.readUTF().takeIf(String::isNotEmpty) else null
            require(objectId == null || validConnectorId(objectId))
            val pointCount = data.readInt()
            require(pointCount in 1..remaining)
            require(source == null || pointCount == 4)
            remaining -= pointCount
            val points = List(pointCount) {
                val x = data.readFloat()
                val y = data.readFloat()
                require(x.isFinite() && x in 0f..1f && y.isFinite() && y in 0f..1f)
                val pressure = if (version >= 3) data.readFloat() else 1f
                require(pressure.isFinite() && pressure in 0f..1f)
                InkPoint(x, y, pressure)
            }
            return Ink(points, inkColor, inkWidth, tool, shape, lineStyle, fillColor, text, image, locked, penStyle, textStyle,
                isBackground, opacity, groupId, highlighterSquareTip, source, foldId, foldOwner, link, objectId, rawPenStyle).also {
                require(link == null || it.canCarryCanvasLink && canvasLinkAddress(link) == link)
            }
        }
        val strokes = List(readCount()) { readInk() }
        val note = if (version == 1) {
            // Old files contain strokes and a stack of undone pen strokes only.
            val oldRedo = List(readCount()) { readInk() }
            NoteDocument(strokes = strokes, color = color, width = width, highlighterColor = highlighterColor, template = template,
                redo = oldRedo.mapIndexed { i, ink ->
                    InkEdit(added = listOf(IndexedInk(strokes.size + oldRedo.lastIndex - i, ink)))
                })
        } else {
            fun readEntries(): List<IndexedInk> = List(readCount()) {
                val index = readCount()
                IndexedInk(index, readInk())
            }
            fun readHistory(): List<InkEdit> = List(readCount()) {
                InkEdit(readEntries(), readEntries()).also { require(it.added.isNotEmpty() || it.removed.isNotEmpty()) }
            }
            NoteDocument(strokes, readHistory(), readHistory(), color, width, highlighterColor, template, bookmarked, paperStyle, pageSize,heading,linkAnchor)
        }
        require(data.read() == -1) { "Unexpected trailing data" }
        // Validate saved history now, so a damaged file cannot crash a later Undo or Redo.
        note.undo.asReversed().fold(note.strokes) { current, edit -> edit.applyTo(current, reverse = true) }
        note.redo.asReversed().fold(note.strokes) { current, edit -> edit.applyTo(current) }
        return note
    }
}
