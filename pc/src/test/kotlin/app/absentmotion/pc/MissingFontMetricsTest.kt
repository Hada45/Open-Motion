package app.absentmotion.pc

import app.absentmotion.pc.engine.DesktopNative
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MissingFontMetricsTest {
    private fun ink(content: String, more: String): IntRange {
        val scene = """<scene width="600" height="600" fps="30" totalTime="1000" bgcolor="#ff000000"><text id="1" startTime="0" endTime="1000" fillType="color" size="20" font="imported?name=Not Here.otf" wrapWidth="500" align="left" _fontFamily="Not Here.otf" $more>
            <transform><location value="300,300,0"/></transform><fillColor value="#ffffffff"/><content>$content</content></text></scene>"""
        val handle = DesktopNative.create()
        try {
            assertEquals(null, DesktopNative.setScene(handle, scene))
            val pixels = DesktopNative.still(handle, 0.0, 600, 600, true)!!
            assertEquals(600 * 600 * 4, pixels.size)
            val rows = (0 until 600).filter { y -> (0 until 600).any { x -> pixels[(y * 600 + x) * 4 + 1].toInt() and 255 > 128 } }
            return rows.first()..rows.last()
        } finally {
            DesktopNative.destroy(handle)
        }
    }

    @Test fun anImportedTextWithAMissingFontIsCentredOnItsPlaceLikeAnyOther() {
        val one = ink("HHH", """textMetrics="pixel"""")
        assertTrue("the letters stand above their place: $one", one.last > 300 && one.first < 300)
    }

    @Test fun anEmptyFirstLineOfAMissingFontKeepsItsHeight() {
        val one = ink("HHH", """textMetrics="pixel"""")
        val two = ink("&#10;HHH", """textMetrics="pixel"""")
        assertTrue("an empty line above moved the letters by ${two.first - one.first}", two.first - one.first in 25..50)
    }
}
