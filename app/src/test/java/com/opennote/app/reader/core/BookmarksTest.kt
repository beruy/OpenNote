package com.opennote.app.reader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class BookmarksTest {
    @Test
    fun keepsBookmarksInReadingOrderAcrossRestarts() {
        val dir = Files.createTempDirectory("marks").toFile()
        val marks = Bookmarks(dir)
        marks.add("local:sha256:ab", Bookmark("10:0.5", "Page 11", "Second\tone", 2L))
        marks.add("local:sha256:ab", Bookmark("2:0.0", "Page 3", "First one", 1L))
        marks.add("other", Bookmark("1:0.0", "Page 2", "Other book", 3L))
        marks.setHeard("local:sha256:ab", "10:4:The present work investigates")

        val reloaded = Bookmarks(dir)
        assertEquals(listOf("Page 3", "Page 11"), reloaded.of("local:sha256:ab").map { it.label })
        assertEquals("Second one", reloaded.of("local:sha256:ab")[1].snippet)
        assertEquals("10:4:The present work investigates", reloaded.heard("local:sha256:ab"))

        reloaded.remove("local:sha256:ab", 1L)
        assertEquals(listOf("Page 11"), Bookmarks(dir).of("local:sha256:ab").map { it.label })
        reloaded.removeBook("local:sha256:ab")
        val after = Bookmarks(dir)
        assertTrue(after.of("local:sha256:ab").isEmpty())
        assertEquals(null, after.heard("local:sha256:ab"))
        assertEquals(1, after.of("other").size)
        dir.deleteRecursively()
    }

    @Test
    fun ordersPositionsByTheirNumbers() {
        assertTrue(Bookmarks.compare("2:14:0", "10:0:0") < 0)
        assertTrue(Bookmarks.compare("3:0.75", "3:0.25") > 0)
        assertEquals("A short sentence.", Bookmarks.snippet("  A short\\n sentence. ".replace("\\n", "\n")))
        assertTrue(Bookmarks.snippet("word ".repeat(40), 30).endsWith("…"))
    }
}
