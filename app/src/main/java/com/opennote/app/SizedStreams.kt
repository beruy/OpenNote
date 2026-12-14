package com.opennote.app

import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/** Preserve length-prefixed formats without holding a second copy of the payload in memory. */
internal fun writeSized(output: DataOutputStream, limit: Int,
    onBytes: ((size: Int, transferred: Int) -> Unit)? = null, write: (OutputStream) -> Unit): Int {
    val size = encodedSize(limit, write)
    output.writeInt(size)
    if (onBytes == null) write(output)
    else {
        var transferred = 0
        onBytes(size, transferred)
        write(object : OutputStream() {
            override fun write(value: Int) {
                output.write(value)
                onBytes(size, ++transferred)
            }
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                output.write(bytes, offset, length)
                transferred += length
                onBytes(size, transferred)
            }
            override fun flush() = output.flush()
        })
    }
    return size
}

internal fun encodedSize(limit: Int = Int.MAX_VALUE, write: (OutputStream) -> Unit): Int {
    var size = 0L
    val counter = object : OutputStream() {
        override fun write(value: Int) { add(1) }
        override fun write(bytes: ByteArray, offset: Int, length: Int) { add(length) }
        private fun add(length: Int) {
            size += length
            require(size <= limit) { "Document exceeds the size limit" }
        }
    }
    write(counter)
    return size.toInt()
}

/** EOF at the declared boundary, but a truncated underlying stream is an error. */
internal class SizedInputStream(private val input: InputStream, private val size: Int,
    private val onBytes: ((size: Int, transferred: Int) -> Unit)? = null) : InputStream() {
    private var remaining = size

    init { onBytes?.invoke(size, 0) }

    override fun read(): Int {
        if (remaining == 0) return -1
        val value = input.read()
        if (value < 0) throw EOFException("Truncated document")
        remaining--
        onBytes?.invoke(size, size - remaining)
        return value
    }
    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0) return -1
        val count = input.read(bytes, offset, minOf(length, remaining))
        if (count < 0) throw EOFException("Truncated document")
        remaining -= count
        onBytes?.invoke(size, size - remaining)
        return count
    }
}

internal class SizeLimitedInputStream(private val input: InputStream, private val limit: Int) : InputStream() {
    private var count = 0L
    private fun checked(n: Int): Int {
        if (n > 0) count += n
        require(count <= limit) { "Local sync message is too large" }
        return n
    }
    override fun read(): Int = input.read().also { checked(if (it < 0) 0 else 1) }
    override fun read(bytes: ByteArray, offset: Int, length: Int): Int = checked(input.read(bytes, offset, length))
}
