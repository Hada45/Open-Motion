package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DeskGroupEdgeTest {
    private val xml = """<scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#ff000000">
        <embedScene id="10" label="Group" startTime="0" endTime="1000">
            <transform><location value="100,100,0"/><scale value="0.5,0.5"/></transform>
            <scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#00000000">
                <shape id="11" startTime="0" endTime="1000" fillType="color" s=".rect">
                    <transform><location value="200,100,0"/></transform>
                    <property name="size" type="vec2" value="50,50"/>
                    <fillColor value="#ffff0000"/>
                </shape>
            </scene>
        </embedScene>
    </scene>"""

    private fun red(p: Int) = (p shr 16 and 255) > 200 && (p shr 8 and 255) < 60

    @Test fun aSmallerGroupShowsWhatWasOutsideTheCanvas() {
        val root = File("..").canonicalFile
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(Scene.parse(xml), null)
            val image = engine.render(0, 200, 200)
            assertTrue("inside the old edge", red(image.getRGB(140, 100)))
            assertTrue("past the old edge", red(image.getRGB(160, 100)))
            val quad = engine.quad(10, 0)!!
            assertEquals(175f, maxOf(quad[0], quad[2], quad[4], quad[6]), 1f)
            assertEquals(10L, engine.hitTest(160f, 100f, 0))
        }
    }

    @Test fun aBorderGoesAllAroundTheGroup() {
        fun square(place: String) = """<shape id="11" startTime="0" endTime="1000" fillType="color" s=".rect">
            <transform>$place</transform>
            <property name="size" type="vec2" value="70,70"/>
            <fillColor value="#ffff0000"/>
        </shape>"""
        fun group(id: Int, color: String, size: Int, inner: String, side: Int = 300, look: String = """bgcolor="#00000000"""") = """<embedScene id="$id" label="Group" startTime="0" endTime="1000">
            <transform><location value="150,150,0"/></transform>
            <border direction="outside"><color value="$color"/><size value="$size"/></border>
            <scene width="$side" height="$side" fps="30" totalTime="1000" $look>$inner</scene>
        </embedScene>"""
        val text = """<text id="11" startTime="0" endTime="1000" fillType="color" size="170" font="googlefonts?name=GreatVibes&amp;weight=400" align="center">
            <transform><location value="150,150,0"/></transform><fillColor value="#ffff0000"/><content>Qf</content></text>"""
        val inside = mapOf(
            "a tilted layer" to square("""<location value="150,150,0"/><tilt value="0,60"/>"""),
            "a near layer" to square("""<location value="150,150,-60"/>"""),
            "a group with a border" to group(12, "#ffff0000", 20, square("""<location value="150,150,0"/>""")),
            "a text" to text)
        val root = File("..").canonicalFile
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val groups = inside.mapValues { (_, inner) -> group(10, "#ffffffff", 4, inner) } + mapOf(
                "a layer beside the background" to group(10, "#ffffffff", 4, square("""<location value="100,50,0"/>"""), 100, """bgcolor="#ff204060""""),
                "a tilted layer in a group with a fixed resolution" to group(10, "#ffffffff", 4, inside.getValue("a tilted layer"), look = """bgcolor="#00000000" precompose="fixedResolution""""))
            for ((name, group) in groups) {
                engine.setScene(Scene.parse("""<scene width="300" height="300" fps="30" totalTime="1000" bgcolor="#ff000000">$group</scene>"""), null)
                val image = engine.render(0, 300, 300)
                val shown = (1 until 299).flatMap { y -> (1 until 299).map { it to y } }.filter { (x, y) -> red(image.getRGB(x, y)) }
                assertTrue("$name shows ${shown.size} pixels", shown.size in 2000..60000)
                val bare = shown.count { (x, y) -> listOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1).any { (a, b) -> image.getRGB(a, b) and 0xffffff == 0 } }
                assertEquals("$name has edges without a border", 0, bare)
            }
        }
    }

    private fun filled(type: String, color: String) = """<scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#ff000000">
        <embedScene id="10" label="Group" startTime="0" endTime="1000" fillType="$type">
            <transform><location value="100,100,0"/></transform>
            $color
            <scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#00000000">
                <shape id="11" startTime="0" endTime="1000" fillType="color" s=".rect">
                    <transform><location value="60,100,0"/></transform>
                    <property name="size" type="vec2" value="30,30"/>
                    <fillColor value="#ff2060ff"/>
                </shape>
                <shape id="12" startTime="0" endTime="1000" fillType="color" s=".rect">
                    <transform><location value="140,100,0"/></transform>
                    <property name="size" type="vec2" value="30,30"/>
                    <fillColor value="#80ffffff"/>
                </shape>
            </scene>
        </embedScene>
    </scene>"""

    private fun near(p: Int, r: Int, g: Int, b: Int) =
        Math.abs((p shr 16 and 255) - r) <= 3 && Math.abs((p shr 8 and 255) - g) <= 3 && Math.abs((p and 255) - b) <= 3

    @Test fun aColouredGroupPaintsItsColourOverWhatItShows() {
        val root = File("..").canonicalFile
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(Scene.parse(filled("intrinsic", """<fillColor value="#ff000000"/>""")), null)
            var image = engine.render(0, 200, 200)
            assertTrue("intrinsic keeps the colours", near(image.getRGB(60, 100), 32, 96, 255))
            engine.setScene(Scene.parse(filled("color", """<fillColor><kf t="0" v="#ffff0000"/><kf t="1" v="#80ff0000"/></fillColor>""")), null)
            image = engine.render(0, 200, 200)
            assertTrue("full colour makes the silhouette red", near(image.getRGB(60, 100), 255, 0, 0))
            assertTrue("see-through parts stay see-through", near(image.getRGB(140, 100), 128, 0, 0))
            assertTrue("outside stays clear", near(image.getRGB(100, 20), 0, 0, 0))
            image = engine.render(990, 200, 200)
            assertTrue("half colour mixes half", near(image.getRGB(60, 100), 144, 48, 127))
        }
    }
}
