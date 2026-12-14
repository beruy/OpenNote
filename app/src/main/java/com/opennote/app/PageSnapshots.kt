package com.opennote.app

import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.util.UUID

/** Temporary immutable pages. A returned page list owns its files until its last reader releases it. */
internal class PageSnapshots {
    private val directory: File
    private val cached = mutableMapOf<String, WeakReference<NoteDocument>>()

    init {
        synchronized(active) {
            val old = active.entries.iterator()
            while (old.hasNext()) {
                val entry = old.next()
                if (entry.value.get() == null) { entry.key.deleteRecursively(); old.remove() }
            }
            directory = File(root, UUID.randomUUID().toString())
            check(directory.mkdirs()) { "Cannot create temporary page storage" }
            active[directory] = WeakReference(this)
        }
    }

    fun write(page: NoteDocument): String {
        val name = "${UUID.randomUUID()}.onote"
        val target = File(directory, name)
        val pending = File(directory, "$name.tmp")
        try {
            FileOutputStream(pending).use { raw ->
                val output = raw.buffered()
                NoteCodec.write(page, output)
                output.flush(); raw.fd.sync()
            }
            check(pending.renameTo(target)) { "Cannot finish temporary page" }
            cached[name] = WeakReference(page)
            return name
        } finally { pending.delete() }
    }

    fun read(name: String): NoteDocument = cached[name]?.get()
        ?: File(directory, name).inputStream().buffered().use(NoteCodec::read)

    fun size(name: String): Long = File(directory, name).length()

    fun pages(names: List<String>, aliases: Map<Int, PageFile> = emptyMap()): DiskNotebookPages =
        DiskNotebookPages(directory, names.toList(), null, this, aliases.toMap()).also { pages ->
        names.forEachIndexed { index, name -> if (index !in aliases) cached[name]?.get()?.let { pages.seed(index, it) } }
    }

    companion object {
        // Each process has its own namespace; a PDF worker or another JVM cannot prune live pages.
        private val root = File(System.getProperty("java.io.tmpdir"), "opennote-page-snapshots/${UUID.randomUUID()}")
        private val active = mutableMapOf<File, WeakReference<PageSnapshots>>()
    }
}

/** Streaming builders keep newly transformed unopened books off the heap too. */
internal fun buildNotebookPages(onDisk: Boolean, build: MutableList<NoteDocument>.() -> Unit): List<NoteDocument> {
    if (!onDisk) return buildList(build)
    val storage = PageSnapshots()
    val names = mutableListOf<String>()
    val builder = object : AbstractMutableList<NoteDocument>() {
        override val size: Int get() = names.size
        override fun get(index: Int): NoteDocument = storage.read(names[index])
        override fun add(index: Int, element: NoteDocument) { names.add(index, storage.write(element)) }
        override fun set(index: Int, element: NoteDocument): NoteDocument = get(index).also { names[index] = storage.write(element) }
        override fun removeAt(index: Int): NoteDocument = get(index).also { names.removeAt(index) }
    }
    builder.build()
    return storage.pages(names)
}

internal fun Notebook.mapStoredPages(transform: (Int, NoteDocument) -> NoteDocument): Notebook {
    var changed = false
    val backing = onDisk
    if (backing == null) {
        val next = pages.mapIndexed { index, page ->
            val value = transform(index, page)
            if (value !== page) changed = true
            value
        }
        return if (changed) copy(pages = next) else this
    }
    val storage = PageSnapshots()
    val aliases = mutableMapOf<Int, PageFile>()
    val names = pages.indices.map { index ->
        val page = pages[index]
        val value = transform(index, page)
        if (value === page || value == page) {
            val reference = backing.reference(index)
            aliases[index] = reference
            reference.file.name
        } else { changed = true; storage.write(value) }
    }
    return if (changed) copy(pages = storage.pages(names, aliases)) else this
}
