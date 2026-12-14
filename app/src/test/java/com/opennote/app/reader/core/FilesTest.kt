package com.opennote.app.reader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class FilesTest {
    @Test
    fun sameNameAndSizeButDifferentContentGetDifferentIds() {
        val a = ByteArray(1000) { 1 }
        val b = ByteArray(1000) { 2 }
        val outA = ByteArrayOutputStream()
        val idA = copyWithFingerprint(ByteArrayInputStream(a), outA)
        val idB = copyWithFingerprint(ByteArrayInputStream(b), ByteArrayOutputStream())
        val idA2 = copyWithFingerprint(ByteArrayInputStream(a), ByteArrayOutputStream())
        assertTrue(idA != idB)
        assertEquals(idA, idA2)
        assertEquals(32, idA.length)
        assertTrue(outA.toByteArray().contentEquals(a))
    }

    @Test
    fun replaceKeepsTargetUntilTheNewFileIsInPlace() {
        val dir = createTempDirectory()
        val target = File(dir, "book.pdf").apply { writeText("old") }
        val temp = File(dir, ".download.part").apply { writeText("new") }
        replaceFile(temp, target)
        assertEquals("new", target.readText())
        assertTrue(!temp.exists())
        dir.deleteRecursively()
    }

    private fun createTempDirectory(): File = File.createTempFile("openreader", "").let { file ->
        file.delete()
        file.mkdirs()
        file
    }
}
