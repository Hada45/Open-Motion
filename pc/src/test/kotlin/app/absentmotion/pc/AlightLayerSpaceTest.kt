package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import kotlin.math.abs

class AlightLayerSpaceTest {
    private fun picture(effect: String, settings: Map<String, Any>, transform: String = "", imported: Boolean = true, background: String = "#ff000000", size: Int = 720, before: String = ""): BufferedImage {
        val scene = Scene.parse(
            """<scene width="720" height="720" fps="30" totalTime="1000" bgcolor="$background"${if (imported) " alightImport=\"true\"" else ""}>
            <shape id="1" startTime="0" endTime="1000" fillType="gradient" s=".rect"><transform><location value="360,360,0"/>$transform</transform>
            <gradient type="linear" startColor="#ffffffff" endColor="#ff808080" start="0,0" end="1,0"/><property name="size" type="vec2" value="200,150"/>
            $before<effect id="absent.$effect">${settings.entries.joinToString("") { """<property name="${it.key}" type="${if (it.value is String) "vec2" else "float"}" value="${it.value}"/>""" }}</effect></shape></scene>"""
        )
        val root = File("..").canonicalFile
        return DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(scene, null)
            engine.render(0, size, size)
        }
    }

    private fun changed(effect: String, settings: Map<String, Any>, before: String = ""): Double {
        val small = picture(effect, settings, before = before)
        val large = picture(effect, settings, before = before, size = 2160)
        return (240 until 480).map { x -> (270 until 450).map { y -> abs(small.at(x, y) - large.at(3 * x + 1, 3 * y + 1)) }.average() }.average()
    }

    private fun BufferedImage.at(x: Int, y: Int) = getRGB(x, y) and 0xff

    private fun assertEquals(message: String, wanted: Int, found: Int, by: Int) = assertTrue("$message: $found", abs(wanted - found) <= by)

    @Test fun importedStripesKeepTheirWidthWhenTheLayerIsScaled() {
        fun edges(imported: Boolean, times: Int = 1) = picture("stripes", mapOf("count" to 10, "width" to 0.5, "angle" to 0, "smoothing" to 0, "style" to 1), """<scale value="0.5,0.5"/>""", imported, size = 720 * times)
            .let { image -> (290 * times until 430 * times).count { y -> abs(image.at(360 * times, y) - image.at(360 * times, y - 1)) > 40 } }
        assertEquals("50 px apart, Alight Motion", 5, edges(true))
        assertEquals("as wide in an export three times as large", 5, edges(true, 3))
        assertEquals("25 px apart in our own projects, as before", 11, edges(false))
    }

    @Test fun importedMirrorTurnsWithTheLayer() {
        fun turned(imported: Boolean) = picture("mirror", mapOf("angle" to 90, "style" to 1), """<rotation value="90"/>""", imported)
        turned(true).let { assertTrue("the bright side is now at the bottom", it.at(360, 550) > it.at(360, 170) + 60) }
        turned(false).let { assertTrue("the bright side stays at the top in our own projects, as before", it.at(360, 170) > it.at(360, 550) + 60) }
    }

    @Test fun importedOminoDiffusionCarriesItsErrorAcrossTheFrameLikeAlight() {
        fun columns(imported: Boolean): String {
            val scene = Scene.parse("""<scene width="720" height="720" fps="30" totalTime="1000" bgcolor="#ff000000"${if (imported) " alightImport=\"true\"" else ""}>
                <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="360,360,0"/><scale value="2,2"/></transform><fillColor value="#ffc0c0c0"/>
                <property name="size" type="vec2" value="180,180"/><effect id="absent.ominodiffusion"><property name="palette" type="float" value="1"/><property name="steps" type="float" value="8"/></effect></shape></scene>""")
            val root = File("..").canonicalFile
            val image = DesktopEngine(root.resolve("shared/assets"), root).use { engine -> engine.setScene(scene, null); engine.render(0, 720, 720) }
            return (0 until 8).joinToString("") { if (image.at(45 + 90 * it, 360) > 127) "W" else "B" }
        }
        assertEquals("WWBWBWWB", columns(true))
        assertEquals("own projects keep their pattern", "WWBWWWBW", columns(false))
    }

    @Test fun importedChannelMapWithFullAlphaFillsOnlyTheLayer() {
        val image = picture("channelremaphsv", mapOf("s" to 5, "a" to 6), background = "#ffffffff")
        assertEquals("outside the layer nothing is painted", 255, image.at(20, 20))
        assertEquals("the layer turns grey", 191, image.at(360, 360), 2)
    }

    @Test fun aChannelMapInOurOwnProjectsKeepsALayerInAnEnlargedGroupSharp() {
        fun drawn(effect: String): BufferedImage {
            val scene = Scene.parse("""<scene width="720" height="720" fps="30" totalTime="1000" bgcolor="#ff000000"><embedScene id="1" startTime="0" endTime="1000" fillType="intrinsic">
                <transform><location value="360,360,0"/><scale value="2.5,2.5"/></transform><scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#00000000">
                <shape id="2" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="100,100,0"/><rotation value="20"/></transform><fillColor value="#ffffffff"/>
                <property name="size" type="vec2" value="60,40"/><effect id="absent.$effect"/></shape></scene></embedScene></scene>""")
            val root = File("..").canonicalFile
            return DesktopEngine(root.resolve("shared/assets"), root).use { engine -> engine.setScene(scene, null); engine.render(0, 720, 720) }
        }
        val rgb = drawn("channelremap")
        val hsv = drawn("channelremaphsv")
        assertEquals("the layer shows", 255, hsv.at(360, 360), 2)
        assertEquals("as sharp as with the channel map for RGB", 0, (0 until 720).maxOf { y -> (0 until 720).maxOf { x -> abs(rgb.at(x, y) - hsv.at(x, y)) } }, 4)
    }

    @Test fun importedTurbulenceStretchesLikeAlight() {
        fun crossings(imported: Int): Int {
            val image = picture("turbulence", mapOf("scale" to 0.1, "stretch" to "0.2,1", "octaves" to 1, "intensity" to 1.5, "alight" to imported, "style" to 1))
            return (240..480).map { image.at(360, it) }.zipWithNext().count { (a, b) -> (a < 60) != (b < 60) }
        }
        assertTrue("a stretch of 0.2 makes the pattern five times as fine in Alight Motion", crossings(1) > 3 * crossings(0))
    }

    @Test fun importedTurbulentDisplaceDriftsAsFarInALargerExport() {
        val waves = mapOf("style" to 1, "legacy" to 2, "singleAxis" to 1, "strength" to 0.3, "offset" to "158,0", "parallax" to "143,0", "evolution" to 1)
        assertTrue("off by ${changed("turbulentdisplace", waves)}", changed("turbulentdisplace", waves) < 2)
    }

    @Test fun lengthsInPixelsGrowWithTheExport() {
        val off = listOf(
            "mosaic" to mapOf("average" to 1, "cellSize" to 40), "pixelate" to mapOf("style" to 1, "blockSize" to 40, "vignette" to 1),
            "wipe" to mapOf("start" to 0.5, "feather" to 60), "bumpmap2" to mapOf("texture" to 7, "height" to 1),
            "bumpmap2" to mapOf("legacy" to 1, "textureScale" to 3, "height" to 1, "shadingType" to 1)
        ).map { (effect, settings) -> effect to changed(effect, settings, """<effect id="absent.mosaic"/>""".takeIf { effect == "bumpmap2" } ?: "") }
        assertTrue("$off", off.all { it.second < 2 })
    }

    @Test fun theOldTurbulentDisplaceGetsFinerWithScale() {
        fun roughness(scale: Int): Int {
            val image = picture("turbulentdisplace", mapOf("direction" to 1, "strength" to 0.1, "octaves" to 1, "scale" to scale, "stretch" to 1, "singleAxis" to 0, "legacy" to 1))
            val edge = (220..500).map { y -> (0 until 720).first { x -> image.at(x, y) > 60 } }
            return edge.zipWithNext { a, b -> abs(a - b) }.sum()
        }
        assertTrue(roughness(4) > 2 * roughness(1))
    }
}
