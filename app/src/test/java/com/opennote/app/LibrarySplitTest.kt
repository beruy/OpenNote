package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class LibrarySplitTest {
    @Test fun dividerMovesInEitherDirectionAndKeepsBothPanesVisible() {
        assertEquals(0.6f, resizedLibraryFraction(0.5f, 100f, 1000f), 0.001f)
        assertEquals(0.4f, resizedLibraryFraction(0.5f, -100f, 1000f), 0.001f)
        assertEquals(0.25f, resizedLibraryFraction(0.5f, -10000f, 1000f), 0.001f)
        assertEquals(0.7f, resizedLibraryFraction(0.5f, 10000f, 1000f), 0.001f)
        assertEquals(0.5f, resizedLibraryFraction(0.5f, 100f, 0f), 0f)
    }
}
