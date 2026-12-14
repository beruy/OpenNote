package com.opennote.app

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream

/** Last confirmed server state, used after a restart or an offline editing session. Contains no tokens. */
internal object CloudBaselineCodec {
    fun write(value: CloudSyncResult, output: OutputStream) {
        val data=DataOutputStream(output.buffered())
        data.writeInt(0x4F4E4342);data.writeInt(1)
        require(value.file.id.isNotBlank() && value.file.id.length <= 1024 && value.file.version >= 0)
        data.writeUTF(value.file.id);data.writeLong(value.file.version)
        writeCloudLibrary(value.library, data, maxBytes = MAX_BASELINE_BYTES)
        data.flush()
    }

    /**
     * Reads the checkpoint without decoding its pages; they load from the file on demand. Reading the whole
     * library at start-up would need as much memory as the library itself.
     */
    fun read(file: File): CloudSyncResult {
        val stream = FileInputStream(file)
        try {
            val header = DataInputStream(stream)
            require(header.readInt() == 0x4F4E4342 && header.readInt() == 1)
            val id = header.readUTF(); val version = header.readLong()
            require(id.isNotBlank() && id.length <= 1024 && version >= 0)
            // An unbuffered header leaves the file position exactly at the library.
            return CloudSyncResult(CloudFile(id, version), NotebookLibraryCodec.readLazily(stream, stream.channel.position(), MAX_BASELINE_BYTES))
        } catch (error: Throwable) {
            stream.close()
            throw error
        }
    }

    /** The checkpoint mirrors the cloud library, so it follows the cloud sync capacity rather than portable files. */
    const val MAX_BASELINE_BYTES = 2_000 * 1024 * 1024
    fun read(input: InputStream): CloudSyncResult {
        val data=DataInputStream(input.buffered())
        require(data.readInt() == 0x4F4E4342 && data.readInt() == 1)
        val id=data.readUTF();val version=data.readLong()
        require(id.isNotBlank() && id.length <= 1024 && version >= 0)
        return CloudSyncResult(CloudFile(id,version),NotebookLibraryCodec.read(data))
    }
}
