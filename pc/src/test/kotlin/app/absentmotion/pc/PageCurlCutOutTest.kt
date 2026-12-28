package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PageCurlCutOutTest {
    private val root = File(System.getProperty("am.repo"))

    @Test fun aPageSmallerThanItsFrameHasNoHolesAndNoShadowBesideIt() {
        val ground = 0xff20c060.toInt()
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            for (style in listOf("", "roll", "roll space")) for (follow in 0..1) for (progress in 1..19) {
                val values = style.split(' ').filter { it.isNotEmpty() }.associateWith { "1" } + mapOf("follow" to "$follow", "progress" to "${progress / 20f}", "angle" to "0", "radius" to "0.1")
                engine.setScene(Scene.parse(
                    """<scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#ff20c060"><embedScene id="1" startTime="0" endTime="1000"><transform><location value="100,100,0"/></transform>
                    <scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#00000000"><shape id="2" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="100,100,0"/></transform>
                    <property name="size" type="vec2" value="50,50"/><fillColor value="#ffff0000"/></shape></scene>
                    <effect id="absent.pagecurl">${values.entries.joinToString("") { (k, v) -> """<property name="$k" type="float" value="$v"/>""" }}</effect></embedScene></scene>"""
                ), null)
                val image = engine.render(0, 200, 200)
                val at = "$style follow $follow progress $progress"
                assertEquals("$at: pixels above the page", 0, (0 until 45).sumOf { y -> (0 until 200).count { x -> image.getRGB(x, y) != ground } })
                val row = (0 until 200).map { x -> image.getRGB(x, 100) != ground }
                val from = row.indexOf(true)
                if (from >= 0) assertTrue("$at: a hole in the page at ${(from until 200).first { !row[it] || it == 199 }}", (from..row.lastIndexOf(true)).all { row[it] })
                if (progress <= 6) assertTrue("$at: the page is there", row.count { it } > 40)
            }
        }
    }
}
