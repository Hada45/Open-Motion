package app.absentmotion.pc

import app.absentmotion.compat.EffectMigration
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

class ElectricEdgesAlightTest {
    private val root = File(System.getProperty("am.repo"))

    private fun uri(file: File) = file.toURI().toString().replaceFirst("file:/", "file:///")

    @Test fun electricEdgesTintTheLayerJustInsideItsEdgeLikeAlightMotion() {
        val white = File.createTempFile("white", ".png").also { file ->
            val image = BufferedImage(160, 120, BufferedImage.TYPE_INT_RGB)
            for (y in 0 until 120) for (x in 0 until 160) image.setRGB(x, y, 0xffffff)
            ImageIO.write(image, "png", file); file.deleteOnExit()
        }
        val effect = """<effect id="absent.electricedges" hidden="false"><property name="blur" type="float" value="18"/><property name="thickness" type="float" value="0.8"/>
            <property name="detail" type="float" value="2"/><property name="distortion" type="float" value="0"/><property name="color" type="color" value="#ffff77ff"/>
            <property name="glowColor" type="color" value="#ffddbbaa"/><property name="glow" type="float" value="0.5"/><property name="strength" type="float" value="0.42"/>
            <property name="contourStyle" type="float" value="1"/></effect>"""
        val image = DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(Scene.parse("""<scene width="720" height="720" fps="30" totalTime="1000" bgcolor="#ff000000"><media uri="${uri(white)}" type="image/png" width="160" height="120"/>
                <shape id="1" startTime="0" endTime="1000" fillType="media" mediaFillMode="stretch" s=".rect" fillImage="${uri(white)}"><transform><location value="360,360,0"/></transform>
                <property name="size" type="vec2" value="360,270"/>$effect</shape></scene>"""), null)
            engine.render(0, 720, 720)
        }
        val green = (100 until 620).map { x -> image.getRGB(x, 91) shr 8 and 255 }.average()
        assertTrue("green just inside the edge $green, Alight Motion 191", green in 175.0..215.0)
    }

    @Test fun importedContoursAreStraightLinesAtThePlacesOfAlightsOwnFilm() {
        val pack = root.resolve("shared/assets/effects")
        val migration = EffectMigration.parse(pack.resolve("foreign.json").readText(), EffectCatalog.parse { pack.resolve(it).inputStream() })
        val settings = mapOf("strength" to "0.42", "distance" to "0.12", "thickness" to "0.693", "complexity" to "0", "disort" to "-1", "alpha" to "1", "glowAlpha" to "0.5", "seed" to "0", "evolution" to "0", "fill" to "1",
            "maskStrength" to "0", "contourCount" to "25.5", "contourOffset" to "0.22033", "contourAngle" to "-84.4").entries.joinToString("") { (k, v) -> """<property name="$k" type="float" value="$v"/>""" }
        val image = DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(migration.migrate(Scene.parse("""<scene width="1080" height="2340" fps="60" totalTime="1000" bgcolor="#ff000000" amver="588" am="com.alightcreative.motion/4.1.0">
                <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="540,1170,0"/></transform><fillColor value="#ff202020"/>
                <effect id="com.alightcreative.effects.electricedges" locallyApplied="false">$settings<property name="color1" type="color" value="#ffff8080"/><property name="color2" type="color" value="#ff444444"/>
                <property name="renderContours" type="bool" value="true"/></effect><property name="size" type="vec2" value="687.881348,1224.174316"/></shape></scene>""")).scene, null)
            engine.render(0, 1080, 2340)
        }
        for ((x, y) in listOf(378 to 81, 985 to 81, 429 to 601, 1035 to 601, 488 to 1201, 547 to 1801, 591 to 2261)) {
            val line = image.getRGB(x, y) shr 8 and 255
            val between = image.getRGB((x + 303) % 606, y) shr 8 and 255
            assertTrue("line at $x,$y: $line, between the lines $between", line > 240 && between < 60)
        }
    }

    @Test fun contoursOnAHalfSeeThroughLayerNeverOutshineTheirAlpha() {
        val effect = """<effect id="absent.electricedges" hidden="false"><property name="fill" type="float" value="1"/><property name="contours" type="bool" value="true"/></effect>"""
        val image = DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(Scene.parse("""<scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#00000000">
                <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="100,100,0"/></transform>
                <property name="size" type="vec2" value="80,80"/><fillColor value="#80ff0000"/>$effect</shape></scene>"""), null)
            engine.render(0, 200, 200)
        }
        val raw = (image.raster.dataBuffer as java.awt.image.DataBufferInt).data
        val over = raw.count { p -> val a = p ushr 24; (p shr 16 and 255) > a + 1 || (p shr 8 and 255) > a + 1 || (p and 255) > a + 1 }
        assertTrue("$over pixels brighter than their alpha", over == 0)
    }
}
