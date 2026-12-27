package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class AlightWaveWarpTest {
    private fun swing(axes: Int): Float {
        val scene = Scene.parse(
            """<scene width="1280" height="720" fps="30" totalTime="1000" bgcolor="#ff000000">
            <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="640,360,0"/></transform>
            <property name="size" type="vec2" value="3,150"/><fillColor value="#ffffffff"/>
            <effect id="absent.wavewarp"><property name="angle" type="float" value="90"/><property name="spacing" type="float" value="20"/>
            <property name="magnitude" type="float" value="1"/><property name="warp" type="float" value="90"/><property name="axes" type="float" value="$axes"/></effect></shape></scene>"""
        )
        val root = File("..").canonicalFile
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(scene, null)
            val image = engine.render(0, 1280, 720)
            val centres = (250 until 470).mapNotNull { y ->
                val xs = (560 until 720).filter { x -> image.getRGB(x, y) and 0xff > 128 }
                if (xs.isEmpty()) null else xs.average().toFloat()
            }
            return (centres.max() - centres.min()) / 2
        }
    }

    @Test fun alightWavesMoveByAHundredthOfTheFrameOnEachAxis() {
        assertEquals(7.2f, swing(0), 1f)
        assertEquals(12.8f, swing(1), 1f)
    }

    private fun picture(transform: String, size: String, settings: Map<String, Any>): java.awt.image.BufferedImage {
        val scene = Scene.parse(
            """<scene width="720" height="720" fps="30" totalTime="1000" bgcolor="#ff000000">
            <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="360,360,0"/>$transform</transform>
            <property name="size" type="vec2" value="$size"/><fillColor value="#ffffffff"/>
            <effect id="absent.wavewarp">${settings.entries.joinToString("") { """<property name="${it.key}" type="float" value="${it.value}"/>""" }}</effect></shape></scene>"""
        )
        val root = File("..").canonicalFile
        return DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(scene, null)
            engine.render(0, 720, 720)
        }
    }

    @Test fun alightWavesAreMirroredWithTheLayer() {
        val wave = mapOf("angle" to 0, "spacing" to 2, "magnitude" to 4, "warp" to 90, "speed" to 0, "axes" to 1)
        val tops = listOf("", """<scale value="-1,1"/>""").map { transform ->
            val image = picture(transform, "200,150", wave)
            (200..520 step 40).map { x -> (0 until 720).first { y -> image.getRGB(x, y) and 0xff > 128 }.toFloat() }
        }
        tops[0].zip(tops[1].reversed()).forEach { (plain, mirrored) -> assertEquals(plain, mirrored, 2f) }
        assertEquals("the wave is not the same from both sides", true, kotlin.math.abs(tops[0].first() - tops[1].first()) > 10)
    }

    @Test fun alightWavesStretchTheEdgeOfTheFrame() {
        val push = mapOf("angle" to -90, "spacing" to 0, "magnitude" to 30, "phase" to 0.25, "warp" to 90, "speed" to 0)
        assertEquals(listOf(0, 255), listOf(0, 1).map { axes -> picture("", "360,360", push + ("axes" to axes)).getRGB(700, 360) and 0xff })
    }

    @Test fun oldAlightWaveWarpUsesProjectPixelsInAFrameThatIsNot1080() {
        val scene = Scene.parse(
            """<scene width="720" height="720" fps="30" totalTime="1000" bgcolor="#ff000000">
            <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="360,360,0"/></transform>
            <property name="size" type="vec2" value="200,150"/><fillColor value="#ffffffff"/>
            <effect id="absent.wavewarp"><property name="angle" type="float" value="270"/><property name="warp" type="float" value="90"/>
            <property name="spacing" type="float" value="20"/><property name="magnitude" type="float" value="0"/>
            <property name="crossSpacing" type="float" value="60"/><property name="crossMagnitude" type="float" value="3.7037"/>
            <property name="origin" type="float" value="1"/><property name="style" type="float" value="1"/><property name="speed" type="float" value="0"/></effect></shape></scene>"""
        )
        val root = File("..").canonicalFile
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(scene, null)
            val image = engine.render(0, 720, 720)
            val tops = (180 until 540).map { x -> (0 until 720).first { y -> image.getRGB(x, y) and 0xff > 128 } }
            assertEquals("wave height, Alight Motion 80 px", 80f, (tops.max() - tops.min()).toFloat(), 4f)
        }
    }

    @Test fun alightScreenSpaceWavesStartAtTheFrameEdgeNotTheLayerEdge() {
        val scene = Scene.parse(
            """<scene width="720" height="720" fps="30" totalTime="1000" bgcolor="#ff000000">
            <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="360,360,0"/></transform>
            <property name="size" type="vec2" value="200,150"/><fillColor value="#ffffffff"/>
            <effect id="absent.wavewarp"><property name="angle" type="float" value="0"/><property name="spacing" type="float" value="20"/>
            <property name="magnitude" type="float" value="4"/><property name="warp" type="float" value="90"/><property name="axes" type="float" value="1"/>
            <property name="screenSpace" type="bool" value="true"/><property name="speed" type="float" value="0"/></effect></shape></scene>"""
        )
        val root = File("..").canonicalFile
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(scene, null)
            val image = engine.render(0, 720, 720)
            val tops = listOf(200, 260, 320, 380, 440, 500).map { x -> (0 until 720).first { y -> image.getRGB(x, y) and 0xff > 20 }.toFloat() }
            listOf(229f, 187f, 196f, 236f, 219f, 182f).zip(tops).forEach { (alight, ours) -> assertEquals(alight, ours, 4f) }
        }
    }
}
