package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File

class AlightGlassDotsTest {
    private val root = File("..").canonicalFile

    private fun picture(effect: String, settings: Map<String, String>, fill: String): BufferedImage {
        val scene = Scene.parse(
            """<scene width="800" height="600" fps="30" totalTime="1000" bgcolor="#ff0000ff"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
            <transform><location value="400,300,0"/></transform><fillColor value="$fill"/><effect id="absent.$effect">${settings.entries.joinToString("") { """<property name="${it.key}" value="${it.value}"/>""" }}</effect>
            <property name="size" type="vec2" value="400,300"/></shape></scene>"""
        )
        return DesktopEngine(root.resolve("shared/assets"), root).use { it.setScene(scene, null); it.render(0, 800, 600) }
    }

    @Test fun importedGlassWithAFillShowsThePictureItself() {
        val glass = mapOf("style" to "2", "light" to "1", "blur" to "50", "refraction" to "10", "tint" to "0.5", "highlight" to "0.4", "color" to "#ffffffff")
        val full = picture("glass", glass + ("fill" to "1"), "#ffcc2200").getRGB(400, 300)
        assertEquals("filled glass", listOf(0xcc, 0x22, 0), listOf(16, 8, 0).map { full shr it and 255 })
        val empty = picture("glass", glass + ("fill" to "0"), "#ffcc2200").getRGB(400, 300)
        assertTrue("empty glass shows what is behind it", (empty and 255) > 240 && (empty shr 16 and 255) < 90)
    }

    @Test fun importedDotsAreAsBigAndAsManyAsInAlightMotion() {
        val dots = mapOf("style" to "1", "zoom" to "14.4", "dotRadius" to "0.2", "feather" to "0.1", "color1" to "#ffffffff", "color2" to "#ffffffff", "density" to "12")
        val image = picture("dots", dots, "#ff000000")
        val lit = (0 until 600).sumOf { y -> (0 until 800).count { x -> image.getRGB(x, y) shr 8 and 255 > 128 } } / 480000.0
        assertEquals("share of the picture that dots cover", 0.21, lit, 0.03)
        val one = picture("dots", dots + ("density" to "1") + ("feather" to "1") + ("dotRadius" to "0.385"), "#ff000000")
        val widest = (0 until 600).maxOf { y -> var run = 0; var most = 0; for (x in 0 until 800) { run = if (one.getRGB(x, y) shr 8 and 255 > 128) run + 1 else 0; most = maxOf(most, run) }; most }
        assertTrue("a soft dot is $widest wide", widest in 12..36)
    }
}
