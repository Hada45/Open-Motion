package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File

class AlightAreaTest {
    private val root = File("..").canonicalFile

    private fun draw(layers: String, more: String = ""): BufferedImage {
        val scene = Scene.parse("""<scene width="400" height="400" fps="30" totalTime="1000" bgcolor="#ff000000"$more>$layers</scene>""")
        return DesktopEngine(root.resolve("shared/assets"), root).use { it.setScene(scene, null); it.render(0, 400, 400) }
    }

    private fun bar(id: Int, y: Int, last: Int = y) = """<shape id="$id" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location><kf t="0" v="200,$y,0"/><kf t="1" v="200,$last,0"/></location></transform>
        <fillColor value="#ffffffff"/><property name="size" type="vec2" value="100,20"/></shape>"""

    private fun group(more: String): BufferedImage = draw("""<embedScene id="1" startTime="0" endTime="1000"><transform><location value="200,200,0"/></transform>
        <effect id="absent.gradientoverlay"><property name="color1" value="#ff000000"/><property name="color2" value="#ffffffff"/><property name="angle" value="90"/><property name="scale" value="1"/><property name="opacity" value="1"/><property name="style" value="1"/></effect>
        <scene width="400" height="400" fps="30" totalTime="1000" bgcolor="#00000000">${bar(2, 120)}${bar(3, 180, 280)}</scene></embedScene>""", more)

    private fun BufferedImage.light(x: Int, y: Int) = getRGB(x, y) shr 8 and 255

    private fun near(what: String, expected: Int, found: Int) = assertTrue("$what: $found instead of $expected", found in expected - 4..expected + 4)

    @Test fun aGradientOnAnImportedGroupRunsOverItsContentAtAllTimes() {
        val own = group("")
        near("own project, the frame counts", 120 * 255 / 400, own.light(200, 120))
        val imported = group(""" alightImport="true"""")
        near("the first bar starts the gradient", 20 * 255 / 200, imported.light(200, 120))
        near("the moving bar ends it at its last place", 80 * 255 / 200, imported.light(200, 180))
    }
}
