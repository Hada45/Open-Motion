package app.absentmotion.pc

import app.absentmotion.model.Scene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class BookmarkDetailsTest {
    private val old = Scene.parse("""<scene title="T" width="100" height="100" fps="30"><bookmark t="500"/><bookmark t="1500" beat="1"/></scene>""")

    @Test fun oldProjectsKeepTheirMarkersAndGetNoNewAttributes() {
        assertEquals(listOf(500, 1500), old.bookmarks)
        assertFalse(old.toXml().contains("name="))
        assertEquals(listOf("" to null, "" to null), old.bookmarkMarks.map { it.name to it.colour })
    }

    @Test fun nameAndColourSurviveSavingAndCanBeCleared() {
        val named = old.withBookmarkDetails(500, "Drop", "#ffff3b30")
        val again = Scene.parse(named.toXml())
        assertEquals("Drop", again.bookmarkMarks.first { it.t == 500 }.name)
        assertEquals("#ffff3b30", again.bookmarkMarks.first { it.t == 500 }.colour)
        assertEquals(listOf(500, 1500), again.bookmarks)
        val cleared = again.withBookmarkDetails(500, "  ", null)
        assertNull(cleared.bookmarkMarks.first { it.t == 500 }.colour)
        assertEquals("", cleared.bookmarkMarks.first { it.t == 500 }.name)
        assertEquals(listOf(500), again.withBookmarkRemoved(1500).bookmarks)
        assertNull(old.withBookmarkDetails(500, "x", "not a colour").bookmarkMarks.first { it.t == 500 }.colour)
    }
}
