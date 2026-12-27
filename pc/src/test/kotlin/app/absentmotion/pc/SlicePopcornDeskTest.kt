package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.DataBufferInt
import java.io.File

class SlicePopcornDeskTest {
    private val root = File(System.getProperty("am.repo") ?: "..").canonicalFile

    private fun slice(direction: Int, frames: Float, extra: String = "") = """<effect id="absent.timeslice"><property name="direction" type="float" value="$direction"/>
<property name="slices" type="float" value="4"/><property name="frames" type="float" value="$frames"/>$extra</effect>"""

    private fun prop(name: String, value: Float) = """<property name="$name" type="float" value="$value"/>"""

    private fun bar(effect: String) = Scene.parse("""<scene title="slice" width="320" height="120" fps="30" totalTime="2000" bgcolor="#ff000000">
<shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect">
<transform><location><kf t="0" v="0,60,0"/><kf t="1" v="320,60,0"/></location></transform>
<property name="size" type="vec2" value="8,200"/><fillColor value="#ffffffff"/>$effect</shape></scene>""")

    private fun centre(pixels: IntArray, rows: IntRange): Double {
        var sum = 0.0
        var n = 0
        for (y in rows) for (x in 0 until 320) if ((pixels[y * 320 + x] and 0xff) > 128) { sum += x; n++ }
        return if (n == 0) -1.0 else sum / n
    }

    @Test fun sliceAngleOffsetAndFeather() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            fun render(effect: String, at: Int = 1000): IntArray {
                engine.setScene(bar(effect), root)
                return (engine.render(at, 320, 120).raster.dataBuffer as DataBufferInt).data.copyOf()
            }
            val bands = render(slice(2, -6f))
            val turned = render(slice(0, -6f, prop("angle", 90f)))
            for (k in 0 until 4) assertEquals("a quarter turn makes left-to-right strips run top to bottom", centre(bands, k * 30 + 4 until k * 30 + 26), centre(turned, k * 30 + 4 until k * 30 + 26), 2.0)
            assertArrayEquals("frame offset moves every slice in time", render("", 800), render(slice(2, 0f, prop("offset", -6f))))
            val soft = render(slice(2, -6f, prop("feather", 1f)))
            for (k in 0 until 4) assertEquals("feather keeps each slice centre", centre(bands, k * 30 + 13 until k * 30 + 17), centre(soft, k * 30 + 13 until k * 30 + 17), 4.0)
            assertTrue("feather blends neighbours at a seam", soft.count { (it and 0xff) in 20..235 } > bands.count { (it and 0xff) in 20..235 } + 200)
        }
    }

    @Test fun popcornPopsCopiesInOneByOneAndLoops() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(Scene.parse("""<scene title="pop" width="320" height="240" fps="30" totalTime="6000" bgcolor="#ff000000">
<shape id="1" startTime="0" endTime="6000" fillType="color" s=".rect"><transform><location value="160,120,0"/></transform>
<property name="size" type="vec2" value="30,16"/><fillColor value="#ffffffff"/>
<effect id="absent.popcorn"><property name="area" type="vec2" value="130,90"/></effect></shape></scene>"""), root)
            fun lit(at: Int) = (engine.render(at, 320, 240).raster.dataBuffer as DataBufferInt).data.count { (it and 0xff) > 128 }
            assertEquals("nothing before the first pop", 0, lit(0))
            val early = lit(200)
            val later = lit(1200)
            assertTrue("copies keep appearing ($early then $later)", early in 1 until later)
            assertTrue("it starts again after the hold", lit(2230) < later)
        }
    }
}
