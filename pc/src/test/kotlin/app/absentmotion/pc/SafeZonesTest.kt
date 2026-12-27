package app.absentmotion.pc

import app.absentmotion.ui.editor.safeZones
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeZonesTest {
    @Test fun portraitShowsTheAreasButtonsCoverAndWideShowsTwoSafeLines() {
        val tall = safeZones(1080f, 1920f)
        assertEquals(3, tall.covered.size)
        assertTrue(tall.lines.isEmpty())
        assertTrue(tall.covered.all { it.left >= 0f && it.top >= 0f && it.right <= 1080f && it.bottom <= 1920f })
        val wide = safeZones(1920f, 1080f)
        assertTrue(wide.covered.isEmpty())
        assertEquals(listOf(96f, 192f), wide.lines.map { it.left })
        assertEquals(listOf(54f, 108f), wide.lines.map { it.top })
        assertTrue(safeZones(0f, 0f).lines.isEmpty())
    }
}
