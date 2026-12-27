package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AlightFrameGapTest {
    private fun shape(id: Int, start: Int, end: Int) =
        """<shape id="$id" startTime="$start" endTime="$end" fillType="color" s=".rect"><transform><location value="50,50,0"/><scale value="2,2"/></transform><fillColor value="#ffffffff"/></shape>"""

    @Test fun anAlightLayerAppearsAtTheFirstFrameNotBeforeItsStart() {
        val root = File("..").canonicalFile
        fun shown(imported: Boolean, start: Int, end: Int, frame: Int): Boolean {
            val scene = Scene.parse("""<scene width="100" height="100" fps="60" totalTime="20000" bgcolor="#ff000000"${if (imported) " alightImport=\"true\"" else ""}>${shape(1, start, end)}</scene>""")
            return DesktopEngine(root.resolve("shared/assets"), root).use { engine -> engine.setScene(scene, null); engine.render(scene.frameStart(frame), 100, 100).getRGB(50, 50) and 0xff > 200 }
        }
        assertEquals(listOf(false, true), listOf(700, 701).map { shown(true, 11667, 12332, it) })
        assertEquals(listOf(false, true), listOf(113, 114).map { shown(true, 1889, 2388, it) })
        assertEquals(listOf(true, false), listOf(113, 114).map { shown(true, 1389, 1888, it) })
        assertEquals("own projects keep their rule", listOf(true, false), listOf(113, 114).map { shown(false, 1389, 1888, it) })
    }

    @Test fun backToBackAlightLayersLeaveNoEmptyFrame() {
        val scene = Scene.parse(
            """<scene width="100" height="100" fps="60" totalTime="20000" bgcolor="#ff000000" alightImport="true">${shape(1, 12434, 13349)}${shape(2, 13350, 14316)}${shape(3, 7700, 8633)}${shape(4, 8634, 9583)}</scene>"""
        )
        val root = File("..").canonicalFile
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(scene, null)
            for (frame in listOf(517, 518, 519, 799, 800, 801)) {
                for (ms in listOf(scene.frameStart(frame), scene.frameTime(frame))) {
                    val image = engine.render(ms, 100, 100)
                    assertTrue("frame $frame at $ms ms is empty", image.getRGB(50, 50) and 0xff > 200)
                }
            }
        }
    }
}
