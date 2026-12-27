package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class AlightTilesTest {
    private val root = File("..").canonicalFile

    @Test fun tilesGrowOnlyWhenTheImportSaysSo() {
        fun edge(more: String): Int {
            val scene = Scene.parse("""<scene width="400" height="400" fps="30" totalTime="1000" bgcolor="#ff000000"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="200,200,0"/></transform><fillColor value="#ffffffff"/>
                <effect id="absent.tiles"><property name="zoom" value="0.5"/><property name="sizing" value="2"/>$more</effect><property name="size" type="vec2" value="100,100"/></shape></scene>""")
            val image = DesktopEngine(root.resolve("shared/assets"), root).use { it.setScene(scene, null); it.render(0, 400, 400) }
            return (0 until 400).count { image.getRGB(it, 200) shr 8 and 255 > 128 }
        }
        assertEquals("tiles as before", 200, edge(""))
        assertEquals("copies ten per cent of the layer larger", 240, edge("""<property name="growth" value="0.1,0"/>"""))
    }
}
