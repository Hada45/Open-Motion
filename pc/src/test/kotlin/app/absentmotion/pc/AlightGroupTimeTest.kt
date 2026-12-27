package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.model.layerTracks
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AlightGroupTimeTest {
    private val root = File("..").canonicalFile

    private fun mover(id: Int) = """<shape id="$id" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location><kf t="0" v="100,100,0"/><kf t="1" v="1100,100,0"/></location></transform>
        <fillColor value="#ffffffff"/><property name="size" type="vec2" value="20,20"/></shape>"""

    private fun group(id: Int, inside: String, speed: String = "") = """<embedScene id="$id" startTime="0" endTime="1000"$speed><transform><location value="600,100,0"/></transform>
        <scene width="1200" height="200" fps="60" totalTime="1000" bgcolor="#00000000">$inside</scene></embedScene>"""

    private fun place(inside: String, imported: Boolean, frame: Int, fps: Int = 30): Double {
        val scene = Scene.parse("""<scene width="1200" height="200" fps="$fps" totalTime="1000" bgcolor="#ff000000"${if (imported) " alightImport=\"true\"" else ""}>$inside</scene>""")
        val image = DesktopEngine(root.resolve("shared/assets"), root).use { it.setScene(scene, null); it.render(scene.frameStart(frame), 1200, 200) }
        val lit = (0 until 1200).filter { image.getRGB(it, 100) and 0xff > 128 }
        return (lit.first() + lit.last() + 1) / 2.0
    }

    @Test fun layersInsideAnImportedGroupRunHalfAPictureAhead() {
        assertEquals(100 + 300 + 15.7, place(group(9, mover(1)), true, 9), 1.0)
        assertEquals(100 + 300 + 7.3, place(group(9, mover(1)), true, 18, 60), 1.0)
        assertEquals("only once in a group of a group", 100 + 300 + 15.7, place(group(9, group(8, mover(1))), true, 9), 1.0)
    }

    @Test fun theLastPictureOfAnImportedGroupIsNotEmpty() {
        for (fps in listOf(24, 30, 60)) assertEquals("$fps", 1090.0, place(group(9, mover(1)), true, fps - 1, fps), 25.0)
    }

    @Test fun everyClipTheEngineShowsInAnImportedGroupGetsItsVideo() = DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
        fun clip(id: Int, start: Int, end: Int, colour: String) = """<shape id="$id" startTime="$start" endTime="$end" fillType="color" s=".rect"><transform><location value="50,50,0"/></transform>
        <fillColor value="$colour"/><property name="size" type="vec2" value="100,100"/></shape>"""
        for (deep in listOf(false, true)) for (speed in listOf(0.5, 0.75, 1.0, 1.5, 2.0, 3.0)) for (fps in listOf(24, 25, 30, 60)) for (cut in listOf(205, 333, 375, 440, 610, 815)) {
            val inside = clip(1, 0, cut - 1, "#ffff0000") + clip(2, cut, 6000, "#ff00ff00")
            fun group(id: Int, body: String, speed: Double) = """<embedScene id="$id" startTime="0" endTime="6000" speed="$speed"><transform><location value="50,50,0"/></transform>
        <scene width="100" height="100" fps="$fps" totalTime="6000" bgcolor="#00000000">$body</scene></embedScene>"""
            val scene = Scene.parse("""<scene width="100" height="100" fps="30" totalTime="6000" bgcolor="#ff000000" alightImport="true">${if (deep) group(9, group(8, inside, speed), 1.0) else group(9, inside, speed)}</scene>""")
            engine.setScene(scene, null)
            val at = scene.frameAt((cut / speed).toInt())
            for (frame in (at - 2).coerceAtLeast(0)..at + 2) for (ms in listOf(scene.frameStart(frame), scene.frameTime(frame))) {
                val colour = engine.render(ms, 100, 100).getRGB(50, 50)
                val shown = if (colour shr 16 and 0xff > 200) 1L else if (colour shr 8 and 0xff > 200) 2L else 0L
                assertTrue("speed $speed, $fps fps, cut $cut at $ms ms${if (deep) ", group in a group" else ""}: clip $shown", scene.layerTracks().any { it.layer.id == shown && it.timeAt(ms.toDouble(), true) != null })
            }
        }
    }

    @Test fun everythingElseKeepsItsTime() {
        assertEquals("layer of the project", 400.0, place(mover(1), true, 9), 1.0)
        assertEquals("own project", 400.0, place(group(9, mover(1)), false, 9), 1.0)
    }
}
