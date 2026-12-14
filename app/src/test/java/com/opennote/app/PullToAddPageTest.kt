package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class PullToAddPageTest {
    @Test fun addsOnlyOnReleaseAndOnlyOnce() {
        val pull = PullToAddPage(88f)
        pull.begin(true); pull.scroll(-100f, true)
        assertEquals(1f, pull.progress, 0f)
        assertTrue(pull.release()); assertFalse(pull.release())
    }
    @Test fun normalScrollingAndShortPullsDoNotAdd() {
        val pull = PullToAddPage(88f)
        pull.begin(true); pull.scroll(-500f, false); pull.scroll(-40f, true)
        assertFalse(pull.release())
    }
    @Test fun reversingOrCancellingDisarmsThePull() {
        val pull = PullToAddPage(88f)
        pull.begin(true); pull.scroll(-100f, true); pull.scroll(60f, true)
        assertFalse(pull.release())
        pull.begin(true); pull.scroll(-100f, true); pull.cancel()
        assertFalse(pull.release())
    }
    @Test fun stylusAndPinchCannotAddPages() {
        val pull = PullToAddPage(88f)
        pull.begin(false); pull.scroll(-500f, true)
        assertFalse(pull.release())
        pull.begin(true); pull.scroll(-100f, true); pull.cancel(); pull.scroll(-500f, true)
        assertFalse(pull.release())
    }
    @Test fun appendInheritsLastPaperAndKeepsExistingPages() {
        val original = Notebook(listOf(NoteDocument(), NoteDocument(template = PageTemplate.GRID)), 0)
        val appended = original.goTo(1).insertPage(2)
        assertEquals(3, appended.pages.size)
        assertEquals(2, appended.current)
        assertEquals(original.pages[1].template, appended.page.template)
        assertEquals(original.pages[0].strokes, appended.pages[0].strokes)
        assertTrue(appended.page.strokes.isEmpty())
    }
}
