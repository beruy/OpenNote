package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Most pages one custom template may hold (a yearly planner has 12 or more). */
const val MAX_TEMPLATE_PAGES = 200
const val MAX_CUSTOM_TEMPLATES = 100

/**
 * A template made from the user's own image or PDF. Only the first page is kept in memory as
 * [preview]; all pages are read from [file] when the template is applied.
 */
data class CustomTemplate(val name: String, val created: Long, val pageCount: Int, val preview: NoteDocument, val file: File)

/** Paper colours offered with the built-in templates: paper and matching ruling colour. */
val TEMPLATE_PAPERS = listOf(
    "White" to PaperStyle(0xFFFFFFFF.toInt(), 0xFFC9D6EA.toInt()),
    "Kraft" to PaperStyle(0xFFDCC29C.toInt(), 0xFFA88E68.toInt()),
    "Mist" to PaperStyle(0xFFDDE4EE.toInt(), 0xFFA4B2C6.toInt()),
    "Dark" to PaperStyle(0xFF25272B.toInt(), 0xFF535B6C.toInt()),
    "Cream" to PaperStyle(0xFFF8F3E8.toInt(), 0xFFD3C7AE.toInt()),
    "Lime" to PaperStyle(0xFFEEF6C6.toInt(), 0xFFB7C784.toInt()),
    "Peach" to PaperStyle(0xFFFFEEE4.toInt(), 0xFF986C57.toInt()),
    "Rose" to PaperStyle(0xFFFFEDF0.toInt(), 0xFFA06A7A.toInt()),
    "Sage" to PaperStyle(0xFFEDF2E7.toInt(), 0xFF687C5A.toInt()))

/** Built-in templates by group, in the order the template window shows them. */
val TEMPLATE_GROUPS = listOf(
    "Basic" to listOf(PageTemplate.BLANK, PageTemplate.LINED, PageTemplate.GRID, PageTemplate.DOTTED),
    "Education" to listOf(PageTemplate.HEXAGON, PageTemplate.CORNELL, PageTemplate.CORNELL_B, PageTemplate.LEGAL,
        PageTemplate.ENGINEERING, PageTemplate.ISOMETRIC),
    "Music" to listOf(PageTemplate.MUSIC, PageTemplate.MUSIC_LARGE, PageTemplate.TABLATURE),
    "Planning" to listOf(PageTemplate.MONTHLY_PLANNER, PageTemplate.WEEKLY_PLANNER, PageTemplate.DAILY_PLANNER,
        PageTemplate.HABIT_TRACKER, PageTemplate.MEAL_PLANNER, PageTemplate.LESSON_PLAN))

/** A template page made from an imported image: the picture fills a page of the same proportions. */
fun templatePageFromImage(image: String, ratio: Float): NoteDocument {
    require(image.isNotEmpty() && ratio.isFinite() && ratio > 0f)
    val height = (210f * ratio).coerceIn(21f, 2100f)
    val size = PageSize.millimeters(210f, height)
    val background = Ink(objectPoints(0f, 0f, 1f, 1f), 0xFF000000.toInt(), 1f, InkTool.IMAGE, image = image,
        locked = true, isBackground = true)
    return NoteDocument(strokes = listOf(background), undo = emptyList(), pageSize = size)
}

/** The background image of a template page, if it has one. */
val NoteDocument.templateBackground: Ink? get() = strokes.firstOrNull { it.isBackground }

/**
 * [page] wearing the template page [template]: same size as the template, its background image
 * underneath the page's own ink (which is scaled to fit), and no ruling on top of the picture.
 */
fun NoteDocument.withTemplatePage(template: NoteDocument): NoteDocument =
    withPageSize(template.pageSize).copy(template = PageTemplate.BLANK, paperStyle = PaperStyle())
        .withBackground(template.templateBackground)

/** One file per custom template: name, creation time, then each page in [NoteCodec] format. */
object CustomTemplateCodec {
    private const val MAGIC = 0x4F4E5450
    private const val VERSION = 1

    fun write(name: String, created: Long, pages: List<NoteDocument>, output: OutputStream) {
        require(pages.size in 1..MAX_TEMPLATE_PAGES)
        val data = DataOutputStream(output)
        data.writeInt(MAGIC); data.writeInt(VERSION)
        data.writeUTF(name.take(80)); data.writeLong(created); data.writeInt(pages.size)
        pages.forEach { page ->
            val bytes = ByteArrayOutputStream().also { NoteCodec.write(page.copy(undo = emptyList(), redo = emptyList()), it) }.toByteArray()
            data.writeInt(bytes.size); data.write(bytes)
        }
        data.flush()
    }

    /** Reads the header and the first [limit] pages. */
    fun read(input: InputStream, file: File, limit: Int = Int.MAX_VALUE): Pair<CustomTemplate, List<NoteDocument>> {
        val data = DataInputStream(input)
        require(data.readInt() == MAGIC) { "Invalid template file" }
        require(data.readInt() in 1..VERSION) { "Unsupported template version" }
        val name = data.readUTF(); val created = data.readLong()
        val count = data.readInt(); require(count in 1..MAX_TEMPLATE_PAGES)
        val pages = List(minOf(count, limit)) {
            val length = data.readInt(); require(length in 1..64 * 1024 * 1024)
            val bytes = ByteArray(length).also(data::readFully)
            NoteCodec.read(ByteArrayInputStream(bytes))
        }
        return CustomTemplate(name, created, count, pages.first(), file) to pages
    }
}

/** The folder of custom templates; every call blocks, so use it off the main thread. */
class CustomTemplateStore(private val folder: File) {
    fun list(): List<CustomTemplate> = (folder.listFiles { f -> f.isFile && f.name.endsWith(".ontp") } ?: emptyArray())
        .mapNotNull { file -> runCatching { file.inputStream().buffered().use { CustomTemplateCodec.read(it, file, 1).first } }.getOrNull() }
        .sortedByDescending { it.created }

    fun add(name: String, pages: List<NoteDocument>): CustomTemplate {
        require(list().size < MAX_CUSTOM_TEMPLATES) { "Template limit reached" }
        folder.mkdirs()
        val created = System.currentTimeMillis()
        val file = File(folder, "$created-${java.util.UUID.randomUUID()}.ontp")
        writeAtomically(file) { CustomTemplateCodec.write(name, created, pages, it) }
        return CustomTemplate(name.take(80), created, pages.size, pages.first(), file)
    }

    fun pages(template: CustomTemplate): List<NoteDocument> =
        template.file.inputStream().buffered().use { CustomTemplateCodec.read(it, template.file).second }

    fun rename(template: CustomTemplate, name: String) {
        val pages = pages(template)
        writeAtomically(template.file) { CustomTemplateCodec.write(name, template.created, pages, it) }
    }

    fun delete(template: CustomTemplate) { template.file.delete() }

    private fun writeAtomically(file: File, write: (OutputStream) -> Unit) {
        val temporary = File(file.parentFile, file.name + ".tmp")
        temporary.outputStream().buffered().use(write)
        require(temporary.renameTo(file) || (file.delete() && temporary.renameTo(file))) { "Could not save the template" }
    }
}
