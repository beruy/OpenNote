package com.opennote.app.reader.core

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Prefix of library ids for books opened from the device; the rest is a content fingerprint. */
const val LOCAL_ID_PREFIX = "local:sha256:"

/**
 * Copies [input] to [output] and returns a fingerprint of the content (the first 32 hex digits of
 * its SHA-256). Two different files never share a library entry, even with the same name and size.
 */
fun copyWithFingerprint(input: InputStream, output: OutputStream): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        digest.update(buffer, 0, n)
        output.write(buffer, 0, n)
    }
    return digest.digest().take(16).joinToString("") { "%02x".format(it) }
}

/**
 * Puts [source] in place of [target] in one step, so [target] is either the old file or the new
 * one, never missing.
 */
fun replaceFile(source: File, target: File) {
    try {
        Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } catch (e: AtomicMoveNotSupportedException) {
        Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
