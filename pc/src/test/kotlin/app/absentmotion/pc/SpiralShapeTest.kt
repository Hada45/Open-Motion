package app.absentmotion.pc

import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.ShapeCatalog
import app.absentmotion.model.XmlNode
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SpiralShapeTest {
    private val root = File("..").canonicalFile

    @Test fun theCatalogueListsASpiralTemplateWithItsOptions() {
        val entry = XmlNode.parse(root.resolve("shared/assets/shapes.xml").readText()).children.single { it["name"] == "Spiral" }
        assertEquals("spiral", entry["outlineShape"])
        assertTrue(ShapeCatalog.isTemplate("spiral"))
        val layer = Layer(XmlNode("shape", linkedMapOf("id" to "1") + entry.attrs, entry.children))
        val props = ShapeCatalog.paramsFor(layer).map { it.prop }
        assertTrue(props.containsAll(listOf("turns", "thickness", "offsetAngle")))
    }

    @Test fun theSpiralDrawsSomethingThatIsNotAFilledDisc() {
        val xml = """<scene title="S" width="200" height="200" bgcolor="#ff000000" totalTime="999" fps="30">
            <shape id="1" label="Spiral" startTime="0" endTime="999" fillType="color" mediaFillMode="fill" outlineShape="spiral">
              <transform><location value="100,100,0" /><scale value="0.9,0.9" /></transform>
              <fillColor value="#ffffffff" />
              <property name="roundCorners" type="float" value="0" />
              <property name="size" type="vec2" value="100,100" />
              <property name="turns" type="float" value="3" />
              <property name="thickness" type="float" value="50" />
              <property name="offsetAngle" type="float" value="0" />
            </shape></scene>"""
        val scene = Scene.parse(xml)
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(scene, root.resolve("testdata/scenes"))
            val pixels = engine.render(0, 200, 200).getRGB(0, 0, 200, 200, null, 0, 200)
            val lit = pixels.count { (it and 0xff) > 128 }
            assertTrue("lit $lit", lit in 3_000..22_000)
        }
    }
}
