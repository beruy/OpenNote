package com.opennote.app

import java.io.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal const val LOCAL_SYNC_MAX_FRAME = 32 * 1024 * 1024
private const val LOCAL_SYNC_MAX_RAW = 64 * 1024 * 1024
private const val LOCAL_SYNC_RECENT_MEDIA = 16 * 1024 * 1024
internal const val LOCAL_SYNC_MAX_MEDIA_ENTRIES = 2000
// Older peers accept this as an ordinary inventory hash. Only peers that send it use the rolling cache.
private val ROLLING_MEDIA_CAPABILITY = "0".repeat(64)
internal const val MEDIA_REF = "@local-media:"
internal fun localHash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).localHex()

internal fun ByteArray.localHex(): String {
    val digits = "0123456789abcdef"
    return buildString(size * 2) {
        for (byte in this@localHex) {
            val value = byte.toInt() and 0xff
            append(digits[value ushr 4])
            append(digits[value and 0xf])
        }
    }
}

/** The account's private Drive file distributes this random key. It is never advertised over mDNS. */
internal class LocalSyncCredentials(val libraryId: String, key: ByteArray) {
    val key=key.copyOf()
    init { require(libraryId.isNotBlank() && libraryId.length<=200 && key.size==32) }
    val group = localHash(libraryId.toByteArray()+key).take(16)
    fun stored() = "$libraryId:${Base64.getEncoder().encodeToString(key)}"
    companion object {
        fun read(value: String): LocalSyncCredentials? = runCatching {
            val parts=value.split(':',limit=2)
            LocalSyncCredentials(parts[0],Base64.getDecoder().decode(parts[1]))
        }.getOrNull()
    }
}

/** Only changed notebooks travel; unchanged books retain their local state and open page. */
internal data class LocalSyncPatch(val base: NotebookLibrary,val next: NotebookLibrary) {
    /** A peer can send our own revision back while its outbound baseline is still older. */
    fun withoutEchoes(sent: List<NotebookLibrary>): LocalSyncPatch {
        if (sent.isEmpty()) return this
        val byId = sent.flatMap { it.books }.groupBy { it.id }
        val echoes = next.books.filter { book -> byId[book.id]?.any(book::sameCloudContent) == true }
            .map { it.id }.toSet()
        if (echoes.isEmpty()) return this
        fun omit(library: NotebookLibrary): NotebookLibrary {
            val books = library.books.filterNot { it.id in echoes }
            return library.copy(books = books, selectedId = books.firstOrNull()?.id)
        }
        return LocalSyncPatch(omit(base), omit(next))
    }

    fun applyTo(local: NotebookLibrary): NotebookLibrary {
        val changed=(base.books+next.books).map { it.id }.toSet()
        val books=(local.books.filter { it.id !in changed }+next.books).filter { it.id !in next.deletedBookIds }
        val incoming=next.copy(books=books,selectedId=local.selectedId?.takeIf { id -> books.any { it.id==id } } ?: books.firstOrNull()?.id)
        return reconcileCloudLibrary(local,incoming,base)
    }
    companion object {
        fun between(base: NotebookLibrary,next: NotebookLibrary): LocalSyncPatch {
            val before=base.books.associateBy { it.id }
            val after=next.books.associateBy { it.id }
            val changed=(before.keys+after.keys).filter { id ->
                val a=before[id];val b=after[id];a==null || b==null || !a.sameCloudContent(b)
            }.toSet()
            fun scope(library: NotebookLibrary): NotebookLibrary {
                val books=library.books.filter { it.id in changed }
                return library.copy(books=books,selectedId=books.firstOrNull()?.id)
            }
            return LocalSyncPatch(scope(base),scope(next))
        }
    }
}

/** One cache per encrypted connection. Large pictures/audio are defined once and then referenced. */
internal class LocalSyncMedia(initial: NotebookLibrary? = null) {
    private val sent=mutableSetOf<String>()
    private val installed = linkedMapOf<String, String>()
    private val received=mutableMapOf<String,String>()
    private val sentRecent = RecentMedia<Unit>()
    private val receivedRecent = RecentMedia<String>()
    private var rolling = false
    private var receivedBytes=0
    init {
        var installedBytes = 0
        initial?.forEachLocalMedia { value ->
            if (value.isNotEmpty() && installed.size < LOCAL_SYNC_MAX_MEDIA_ENTRIES - 2 &&
                value.length <= 4 * 1024 * 1024 && installedBytes + value.length <= LOCAL_SYNC_MAX_RAW) {
                val bytes=value.toByteArray(Charsets.US_ASCII)
                val id=localHash(bytes)
                if (id !in installed) {
                    installed[id]=value
                    installedBytes+=bytes.size
                }
            }
        }
    }
    /** Only hashes travel at connection setup; pictures already on the other tablet stay local. */
    fun inventory(): Set<String> = installed.keys + ROLLING_MEDIA_CAPABILITY
    fun acceptInventory(hashes: List<String>) {
        require(hashes.size<=LOCAL_SYNC_MAX_MEDIA_ENTRIES && hashes.all { it.matches(Regex("[0-9a-f]{64}")) })
        rolling = ROLLING_MEDIA_CAPABILITY in hashes
        sent+=hashes.filterNot { it == ROLLING_MEDIA_CAPABILITY }
    }
    fun encode(patch: LocalSyncPatch): ByteArray {
        val definitions=linkedMapOf<String,String>()
        fun reference(value: String): String {
            if (value.isEmpty()) return value
            val id=localHash(value.toByteArray(Charsets.US_ASCII))
            if (id !in sent && sentRecent[id] == null) definitions[id]=value
            return MEDIA_REF+id
        }
        val base=patch.base.mapLocalMedia(::reference)
        val next=patch.next.mapLocalMedia(::reference)
        val result=ByteArrayOutputStream()
        GZIPOutputStream(result).use { gzip ->
            val data=DataOutputStream(gzip)
            data.writeInt(0x4F4E4C50);data.writeInt(1)
            require(definitions.size<=LOCAL_SYNC_MAX_MEDIA_ENTRIES)
            data.writeInt(definitions.size)
            definitions.forEach { (id,value) ->
                val bytes=value.toByteArray(Charsets.US_ASCII)
                require(bytes.size in 1..4*1024*1024)
                data.writeUTF(id);data.writeInt(bytes.size);data.write(bytes)
            }
            listOf(base,next).forEach { library ->
                writeSized(data, LOCAL_SYNC_MAX_FRAME) { writeCloudLibrary(library, it) }
            }
        }
        require(result.size()<=LOCAL_SYNC_MAX_FRAME)
        if (rolling) definitions.forEach { (id,value) -> sentRecent.add(id, Unit, value.length) }
        else sent+=definitions.keys
        return result.toByteArray()
    }
    fun decode(bytes: ByteArray): LocalSyncPatch {
        require(bytes.size<=LOCAL_SYNC_MAX_FRAME)
        return GZIPInputStream(bytes.inputStream()).use { gzip ->
        val data=DataInputStream(SizeLimitedInputStream(gzip, LOCAL_SYNC_MAX_RAW))
        require(data.readInt()==0x4F4E4C50 && data.readInt()==1)
        val count=data.readInt();require(count in 0..LOCAL_SYNC_MAX_MEDIA_ENTRIES)
        val definitions = linkedMapOf<String, String>()
        repeat(count) {
            val id=data.readUTF();require(id.matches(Regex("[0-9a-f]{64}")))
            val size=data.readInt();require(size in 1..4*1024*1024)
            val content=ByteArray(size).also(data::readFully)
            require(localHash(content)==id)
            if (rolling) {
                require(id !in definitions) { "Duplicate local media definition" }
                definitions[id] = EmbeddedMediaPool.share(content.toString(Charsets.US_ASCII))
            } else if (id !in installed && id !in received) {
                require(receivedBytes+size<=LOCAL_SYNC_MAX_RAW)
                receivedBytes+=size;received[id]=EmbeddedMediaPool.share(content.toString(Charsets.US_ASCII))
            }
        }
        fun library(): NotebookLibrary {
            val size=data.readInt();require(size in 1..LOCAL_SYNC_MAX_FRAME)
            val value=NotebookLibraryCodec.read(SizedInputStream(data, size))
            return value.mapLocalMedia { ref ->
                if (ref.isEmpty()) ref else {
                    require(ref.startsWith(MEDIA_REF))
                    val id = ref.removePrefix(MEDIA_REF)
                    requireNotNull(definitions[id] ?: installed[id] ?: received[id] ?: receivedRecent[id]) { "Missing local media" }
                }
            }
        }
        val patch=LocalSyncPatch(library(),library());require(data.read()==-1)
        if (rolling) definitions.forEach { (id,value) -> receivedRecent.add(id, value, value.length) }
        patch
        }
    }

    /** Both ends add definitions in wire order and evict the same oldest entries. */
    private class RecentMedia<T : Any> {
        private val entries = linkedMapOf<String, Pair<T, Int>>()
        private var bytes = 0

        operator fun get(id: String): T? = entries[id]?.first

        fun add(id: String, value: T, size: Int) {
            bytes -= entries.remove(id)?.second ?: 0
            entries[id] = value to size
            bytes += size
            val oldest = entries.values.iterator()
            while (bytes > LOCAL_SYNC_RECENT_MEDIA || entries.size > LOCAL_SYNC_MAX_MEDIA_ENTRIES) {
                bytes -= oldest.next().second
                oldest.remove()
            }
        }
    }
}

internal fun NotebookLibrary.forEachLocalMedia(visit: (String) -> Unit) {
    for (book in books) for (page in book.notebook.pages) for (ink in page.strokes) {
        visit(ink.image)
        ink.imageEditSource?.image?.let(visit)
    }
}

internal fun NoteDocument.mapLocalMedia(map: (String) -> String) = copy(undo = emptyList(), redo = emptyList(),
    strokes = strokes.map { ink ->
        ink.copy(image = map(ink.image), imageEditSource = ink.imageEditSource?.let { it.copy(image = map(it.image)) })
    })

private fun NotebookLibrary.mapLocalMedia(map: (String)->String)=copy(books=books.map { book ->
    book.copy(notebook=book.notebook.copy(pages=book.notebook.pages.map { page ->
        page.mapLocalMedia(map)
    }))
})

internal fun InputStream.localReadBounded(limit: Int): ByteArray {
    val output=ByteArrayOutputStream();val buffer=ByteArray(8192)
    while (true) { val n=read(buffer);if(n<0) break
        require(output.size().toLong()+n<=limit) { "Local sync message is too large" };output.write(buffer,0,n)
    }
    return output.toByteArray()
}

/** AES-GCM authenticates both the frame and its account channel. Wrong accounts get no reply/data. */
internal class LocalSyncCipher(credentials: LocalSyncCredentials, sendingId: String? = null, receivingId: String? = null) {
    private val key=SecretKeySpec(credentials.key,"AES")
    private val aad=("OpenNote-local-v1:"+credentials.group).toByteArray()
    private val sendAad = sendingId?.let { aad + ":sender:$it".toByteArray() } ?: aad
    private val receiveAad = receivingId?.let { aad + ":sender:$it".toByteArray() } ?: aad
    init { require((sendingId == null && receivingId == null) || (sendingId != null && receivingId != null && sendingId != receivingId)) }
    private val random=SecureRandom()
    fun encrypt(plain: ByteArray): ByteArray {
        require(plain.size<=LOCAL_SYNC_MAX_FRAME)
        val nonce=ByteArray(12).also(random::nextBytes)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key,GCMParameterSpec(128,nonce));cipher.updateAAD(sendAad)
        return nonce+cipher.doFinal(plain)
    }
    fun decrypt(frame: ByteArray): ByteArray {
        require(frame.size in 28..LOCAL_SYNC_MAX_FRAME+28)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,frame.copyOfRange(0,12)));cipher.updateAAD(receiveAad)
        return cipher.doFinal(frame.copyOfRange(12,frame.size))
    }
}

internal fun localSessionCredentials(credentials: LocalSyncCredentials,myId: String,myNonce: ByteArray,
    peerId: String,peerNonce: ByteArray): LocalSyncCredentials {
    require(myNonce.size==32 && peerNonce.size==32 && myId!=peerId)
    val transcript=ByteArrayOutputStream().also { output ->
        DataOutputStream(output).apply {
            writeUTF("OpenNote-local-session-v2")
            if (myId<peerId) { writeUTF(myId);write(myNonce);writeUTF(peerId);write(peerNonce) }
            else { writeUTF(peerId);write(peerNonce);writeUTF(myId);write(myNonce) }
        }
    }.toByteArray()
    val mac=Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(credentials.key,"HmacSHA256")) }
    return LocalSyncCredentials(credentials.libraryId,mac.doFinal(transcript))
}
