package app.absentmotion.pc

import app.absentmotion.engine.NativeEngine
import app.absentmotion.media.Mesh
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskCameraInsideTest {
    private fun floor(shape: String, z: Int) = """<scene width="1920" height="1080" fps="30" totalTime="1000" bgcolor="#ff000000" depthOrder="true">
<camera id="9" startTime="0" endTime="1000" type="perspective"><transform><location value="960,540,$z"/></transform><fov value="60"/></camera>
<shape id="1" startTime="0" endTime="1000" fillType="color" s="$shape"><transform><location value="960,900,900"/><tilt value="90,0"/></transform><fillColor value="#ff4060c0"/><property name="size" type="vec2" value="700,2200"/><property name="cornerRadius" type="float" value="200"/></shape></scene>"""

    @Test fun aFloorThatReachesBehindTheCameraIsDrawnWhole() {
        for (processor in listOf(false, true)) NativeEngine(processor = processor).use { engine ->
            for (shape in listOf(".rect", ".roundrect")) for (z in listOf(-1095, -600, 300, 1400)) {
                engine.setScene(floor(shape, z))
                val px = engine.still(0.0, 640, 360)!!
                fun blue(x: Int, y: Int) = px[(y * 640 + x) * 4 + 2].toInt() and 255 > 150
                val what = "$shape, camera at $z, processor $processor"
                for (x in listOf(20, 320, 620)) assertTrue("$what: the floor at $x", blue(x, 350))
                for (x in listOf(20, 100, 320, 620)) assertFalse("$what: nothing above the floor at $x", blue(x, 60))
            }
        }
    }

    private val box = FloatArray(24) { if (it / 3 shr it % 3 and 1 == 0) -0.5f else 0.5f }.let { corners ->
        val faces = listOf(0, 1, 3, 2, 4, 5, 7, 6, 0, 1, 5, 4, 2, 3, 7, 6, 0, 2, 6, 4, 1, 3, 7, 5).chunked(4).flatMap { (a, b, c, d) -> listOf(a, b, c, a, c, d) }
        Mesh(corners, corners, FloatArray(16), IntArray(8) { 0xffff0000.toInt() }, faces.toIntArray(), IntArray(12) { -1 }, emptyList(), true)
    }

    @Test fun aModelAtTheFarEndOfAFloorStandsOnIt() {
        NativeEngine().use { engine ->
            engine.setModel("box", box)
            for (z in listOf(300, 900, 1600)) {
                engine.setScene(floor(".rect", -1663).replace("</scene>", """<model id="2" startTime="0" endTime="1000" src="box"><transform><location value="960,750,$z"/></transform><property name="size" type="float" value="300"/><property name="ambient" type="float" value="1"/><property name="intensity" type="float" value="0"/></model></scene>"""))
                val px = engine.still(0.0, 640, 360)!!
                val foot = (540 + 1662.77 * 360 / (z - 150 + 1663)).toInt() / 3
                for (y in foot - 8..foot - 2) assertTrue("the box at $z, row $y", px[(y * 640 + 320) * 4].toInt() and 255 > 200)
            }
            engine.setModel("box", null)
        }
    }

    @Test fun aModelBesideATurnedLayerKeepsItsPlace() {
        NativeEngine().use { engine ->
            engine.setModel("box", box)
            fun shown(layer: String, model: String, xs: IntRange, ys: IntRange): Boolean {
                engine.setScene("""<scene width="1920" height="1080" fps="30" totalTime="1000" bgcolor="#ff000000" depthOrder="true">
<camera id="9" startTime="0" endTime="1000" type="perspective"><transform><location value="960,540,-1662.77"/></transform><fov value="60"/></camera>
<shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">$layer<fillColor value="#ff4060c0"/></shape>
<model id="2" startTime="0" endTime="1000" src="box">$model<property name="ambient" type="float" value="1"/><property name="intensity" type="float" value="0"/></model></scene>""")
                val px = engine.still(0.0, 640, 360)!!
                return ys.all { y -> xs.all { x -> px[(y * 640 + x) * 4].toInt() and 255 > 200 } }
            }
            assertTrue("in front of the near edge", shown("""<transform><location value="1029,675,-30"/><tilt value="0,-79"/></transform><property name="size" type="vec2" value="234,360"/>""",
                """<transform><location value="1170,519,-486"/></transform><property name="size" type="float" value="240"/>""", 358..363, 120..220))
            assertTrue("in front of a corner", shown("""<transform><location value="945,423,216"/><tilt value="0,-38"/></transform><property name="size" type="vec2" value="456,174"/>""",
                """<transform><location value="537,648,255"/></transform><property name="size" type="float" value="210"/>""", 225..228, 182..191))
            engine.setModel("box", null)
        }
    }
}
