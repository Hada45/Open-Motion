package app.absentmotion.pc

import app.absentmotion.effects.EffectDefinition
import app.absentmotion.engine.NativeEngine
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File

class DisplacementMapAndEffectsTest {
    private val root = File(System.getProperty("am.repo"))

    private fun render(xml: String, w: Int = 200, h: Int = 200): BufferedImage =
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(Scene.parse(xml), null)
            engine.render(0, w, h)
        }

    @Test fun displacementMapInGroupWithOtherEffectsPreservesSurroundings() {
        val bg = """<shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="100,100,0"/></transform><property name="size" type="vec2" value="100,100"/><fillColor value="#ffff0000"/></shape>"""
        val innerBg = """<shape id="11" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="100,100,0"/></transform><property name="size" type="vec2" value="90,90"/><fillColor value="#ff00ff00"/></shape>"""
        val disp0 = """<effect id="absent.displacementmap"><property name="offset" type="vec2" value="25,0"/><property name="xchannel" type="float" value="0"/><property name="ychannel" type="float" value="1"/><property name="edges" type="float" value="1"/><property name="fromCenter" type="bool" value="true"/><property name="map" type="float" value="0"/></effect>"""
        val disp1 = """<effect id="absent.displacementmap"><property name="offset" type="vec2" value="25,0"/><property name="xchannel" type="float" value="0"/><property name="ychannel" type="float" value="1"/><property name="edges" type="float" value="1"/><property name="fromCenter" type="bool" value="true"/><property name="map" type="float" value="1"/></effect>"""
        val exp = """<effect id="absent.exposure"><property name="exposure" type="float" value="0.5"/></effect>"""
        val blur = """<effect id="absent.gaussianblur"><property name="strength" type="float" value="0.1"/></effect>"""
        val glow = """<effect id="absent.glow"><property name="radius" type="float" value="10"/></effect>"""
        val group0 = """<scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#ff000000">$bg<embedScene id="10" startTime="0" endTime="1000"><transform><location value="100,100,0"/></transform><scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#00000000">$innerBg<shape id="3" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="100,100,0"/></transform><property name="size" type="vec2" value="30,30"/><fillColor value="#ffffffff"/>$disp0$exp</shape></scene></embedScene></scene>"""
        val group1 = """<scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#ff000000">$bg<embedScene id="10" startTime="0" endTime="1000"><transform><location value="100,100,0"/></transform><scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#00000000">$innerBg<shape id="3" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="100,100,0"/></transform><property name="size" type="vec2" value="30,30"/><fillColor value="#ffffffff"/>$disp1$exp</shape></scene></embedScene></scene>"""
        val onGroup = """<scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#ff000000">$bg<embedScene id="10" startTime="0" endTime="1000"><transform><location value="100,100,0"/></transform><scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#00000000"><shape id="3" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="100,100,0"/></transform><property name="size" type="vec2" value="30,30"/><fillColor value="#ffffffff"/></shape></scene>$disp0$blur</embedScene></scene>"""
        val withGlow = """<scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#ff000000">$bg<embedScene id="10" startTime="0" endTime="1000"><transform><location value="100,100,0"/></transform><scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#00000000">$innerBg<shape id="3" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="100,100,0"/></transform><property name="size" type="vec2" value="30,30"/><fillColor value="#ffffffff"/>$disp0$glow</shape></scene></embedScene></scene>"""

        val img0 = render(group0)
        assertEquals(0xffff0000.toInt(), img0.getRGB(5, 5))
        assertEquals(0xff00ff00.toInt(), img0.getRGB(20, 20))
        val img1 = render(group1)
        assertEquals(0xffff0000.toInt(), img1.getRGB(5, 5))
        assertEquals(0xff00ff00.toInt(), img1.getRGB(20, 20))
        assertEquals(0xffffffff.toInt(), img1.getRGB(50, 100))
        assertEquals(0xffffffff.toInt(), img1.getRGB(80, 100))
        assertEquals(0xffffffff.toInt(), img1.getRGB(100, 100))
        assertEquals(0xff00ff00.toInt(), img1.getRGB(120, 100))

        val native = NativeEngine()
        try {
            val pack = root.resolve("shared/assets/effects")
            val keys = JSONArray(pack.resolve("index.json").readText())
            for (index in 0 until keys.length()) {
                val key = keys.getString(index)
                val def = EffectDefinition.parse(JSONObject(pack.resolve("$key.json").readText()), ownImages = true)
                def.pictureFiles.forEach { NativeEngine.effectPicture(it, pack.resolve(it).readBytes()) }
                native.loadEffect(def.runtimeXml())
            }
            val buf = ByteArray(200 * 200 * 4)
            fun argb(x: Int, y: Int): Int {
                val i = (y * 200 + x) * 4
                return ((buf[i + 3].toInt() and 255) shl 24) or ((buf[i].toInt() and 255) shl 16) or ((buf[i + 1].toInt() and 255) shl 8) or (buf[i + 2].toInt() and 255)
            }
            for ((xml, expectedOutside) in listOf(group0 to 0xff00ff00.toInt(), group1 to 0xff00ff00.toInt(), withGlow to 0xff00ff00.toInt(), onGroup to 0xffff0000.toInt())) {
                native.setScene(xml)
                native.exportFrame(0.0, 200, 200, buf)
                native.exportFrame(0.0, 200, 200, buf)
                assertEquals(0xffff0000.toInt(), argb(5, 5))
                assertEquals(expectedOutside, argb(20, 20))
            }
            native.setScene(group1)
            native.exportFrame(0.0, 200, 200, buf)
            native.exportFrame(0.0, 200, 200, buf)
            assertEquals(0xffffffff.toInt(), argb(50, 100))
            assertEquals(0xffffffff.toInt(), argb(80, 100))
            assertEquals(0xffffffff.toInt(), argb(100, 100))
            assertEquals(0xff00ff00.toInt(), argb(120, 100))
            val still = buf.copyOf()
            val key = """<property name="map" type="float" value="1"/>"""
            for ((from, to) in listOf(1 to 1, 1 to 0)) {
                native.setScene(group1.replace(key, """<property name="map" type="float"><kf t="0" v="$from"/><kf t="1" v="$to"/></property>""").also { assertTrue(it != group1) })
                native.exportFrame(0.0, 200, 200, buf)
                native.exportFrame(0.0, 200, 200, buf)
                val off = still.indices.count { kotlin.math.abs((still[it].toInt() and 255) - (buf[it].toInt() and 255)) > 2 }
                assertEquals("keyed map $from to $to", 0, off)
            }
        } finally {
            native.close()
        }
    }

    @Test fun bendAt180DoesNotLeakAcrossStartLine() {
        val xml = """<scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#ff000000">
            <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
            <transform><location value="100,100,0"/></transform><property name="size" type="vec2" value="50,50"/>
            <fillColor value="#ffff0000"/>
            <effect id="absent.bend"><property name="origin" type="float" value="3"/><property name="amount" type="float" value="180"/><property name="start" type="float" value="0.5"/><property name="before" type="float" value="0"/></effect>
            </shape></scene>"""
        val img = render(xml)
        val leak = (20 until 49).count { x -> img.getRGB(x, 102) != 0xff000000.toInt() }
        assertTrue("expected no red leak across start line below center, found $leak pixels", leak == 0)
    }

    @Test fun tileScaleCanExceedOne() {
        val json = JSONObject(root.resolve("shared/assets/effects/tile.json").readText())
        val params = json.getJSONArray("params")
        val scale = (0 until params.length()).map { params.getJSONObject(it) }.single { it.getString("id") == "scale" }
        assertTrue(scale.getDouble("max") >= 2.0)
    }
}
