package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CopyTextShadowTest {
    private val root = File(System.getProperty("am.repo") ?: "..").canonicalFile

    @Test fun textWithCopyBackgroundKeepsItsShadow() {
        fun dark(effect: String, name: String): Int {
            val scene = Scene.parse("""<scene width="400" height="200" fps="30" totalTime="1000" bgcolor="#ff000000">
<shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="200,100,0"/></transform><property name="size" type="vec2" value="200,100"/><fillColor value="#ffff9020"/></shape>
<text id="2" startTime="0" endTime="1000" fillType="color" size="60" align="center"><transform><location value="200,100,0"/></transform><content>EIGHT</content><fillColor value="#ffffffff"/>$effect
<shadow direction="outside"><color value="#ff000000"/><opacity value="1"/><size value="8"/><hardness value="0"/><offset value="6,6"/></shadow></text></scene>""")
            return DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
                engine.setScene(scene, null)
                val image = engine.render(0, 400, 200)
                File("build/copy-shadow").mkdirs()
                javax.imageio.ImageIO.write(image, "png", File("build/copy-shadow/$name.png"))
                (0 until 200).sumOf { y -> (0 until 400).count { x -> (image.getRGB(x, y) shr 16 and 255) < 200 } }
            }
        }
        val plain = dark("", "plain")
        assertTrue("a plain text shadow shows ($plain)", plain > 300)
        val seen = dark("""<effect id="absent.backdrop"><property name="mask" type="bool" value="true"/></effect>""", "mask")
        assertTrue("the shadow stays with Copy Background ($seen of $plain)", seen > plain / 2)
    }

    @Test fun aKeyedShadowThatOvershootsStaysAtFullOpacity() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            fun frame(opacity: String): IntArray {
                engine.setScene(Scene.parse("""<scene width="200" height="120" fps="30" totalTime="1000" bgcolor="#ffffffff">
<shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="80,50,0"/></transform><property name="size" type="vec2" value="30,20"/><fillColor value="#ffff9020"/>
<shadow direction="outside"><color value="#ff000000"/>$opacity<size value="20"/><hardness value="0"/><offset value="20,16"/></shadow></shape></scene>"""), null)
                return engine.render(800, 200, 120).getRGB(0, 0, 200, 120, null, 0, 200)
            }
            fun keyed(end: Int) = """<opacity><kf t="0" v="0"/><kf t="1" v="$end" e="cubicBezier 0.3 1.8 0.6 1.6"/></opacity>"""
            val full = frame("""<opacity value="1"/>""")
            assertArrayEquals(full, frame(keyed(1)))
            assertTrue(full.sumOf { it and 255 } > frame(keyed(3)).sumOf { it and 255 })
        }
    }
}
