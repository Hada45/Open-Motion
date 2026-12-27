package app.absentmotion.pc

import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.StrokeTarget
import app.absentmotion.model.paintSpills
import app.absentmotion.model.strokesIn
import app.absentmotion.model.withPaintSpill
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

class PaintSpillTest {
    private val root = File("..").canonicalFile
    private val stroke = """<stroke color="#ffff0000" width="30.0" type="pen" points="-150.00,0.00,1.00;150.00,0.00,1.00"/>"""

    private fun box(effects: String = "", id: Int = 1) = Layer(app.absentmotion.model.XmlNode.parse("""<shape id="$id" label="Box" startTime="0" endTime="1000" fillType="color" s=".rect">
<transform><location value="200,200,0"/></transform><property name="size" type="vec2" value="80,80"/><fillColor value="#ff2040ff"/><paint>$stroke</paint>$effects</shape>"""))

    private fun scene(layer: Layer) = Scene.parse("""<scene width="400" height="400" fps="30" totalTime="1000" bgcolor="#ff000000"></scene>""").add(layer)

    @Test fun paintGoesPastTheEdgesOnlyWhenAsked() {
        val group = { l: Layer -> Layer(app.absentmotion.model.XmlNode.parse("""<embedScene id="9" label="G" startTime="0" endTime="1000" fillType="none"><transform><location value="200,200,0"/></transform>
<scene width="400" height="400" fps="30" totalTime="1000" bgcolor="#00000000"></scene></embedScene>""").let { n -> n.copy(children = n.children.map { c -> if (c.name == "scene") c.copy(children = listOf(l.node)) else c }) }) }
        val glow = """<effect id="absent.glow"/>"""
        val blur = """<effect id="absent.gaussianblur"><property name="radius" type="float" value="4"/></effect>"""
        val invert = """<effect id="absent.invert"/>"""
        val cases = listOf("off" to box(), "on" to box().withPaintSpill(true), "glow" to box(glow).withPaintSpill(true), "blur" to box(blur).withPaintSpill(true), "invert" to box(invert).withPaintSpill(true), "group" to group(box().withPaintSpill(true)))
        assertFalse(cases[0].second.paintSpills)
        assertTrue(cases[1].second.paintSpills)
        assertEquals(1, cases[1].second.strokesIn(StrokeTarget.Paint).size)
        assertEquals(cases[0].second.node, cases[1].second.withPaintSpill(false).node)
        val out = BufferedImage(400 * cases.size, 400, BufferedImage.TYPE_INT_RGB)
        val outside = DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            cases.mapIndexed { i, (_, layer) ->
                engine.setScene(scene(layer), root)
                val picture = engine.render(0, 400, 400)
                out.createGraphics().drawImage(picture, i * 400, 0, null)
                picture.getRGB(320, 200) and 0xffffff
            }
        }
        ImageIO.write(out, "png", File("build/paint-spill.png"))
        assertEquals(0, outside[0])
        cases.forEachIndexed { i, (name, _) -> if (i > 0) assertTrue("$name: ${Integer.toHexString(outside[i])}", outside[i] != 0) }
    }
}
