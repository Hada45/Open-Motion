package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class AlightOscillateTest {
    private val root = File("..").canonicalFile

    private fun moves(style: Int): List<Pair<Double, Double>> {
        fun keys(name: String, a: Double, b: Double, end: Double = 1.0) = """<property name="$name" type="float"><kf t="0" v="$a"/><kf t="$end" v="$b"/></property>"""
        val scene = Scene.parse(
            """<scene width="1000" height="1000" fps="30" totalTime="200" bgcolor="#ff000000"><shape id="1" startTime="0" endTime="200" fillType="color" s=".rect"><transform><location value="500,500,0"/></transform>
            <fillColor value="#ffffffff"/><effect id="absent.oscillate"><property name="style" value="$style"/>${keys("angle", 0.0, 270.0)}${keys("frequency", 5.05, 3.4)}${keys("magnitude", 130.0, 14.0, 1.002)}</effect>
            <property name="size" type="vec2" value="20,20"/></shape></scene>"""
        )
        return DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(scene, null)
            (0..2).map { frame ->
                val image = engine.render(scene.frameStart(frame), 1000, 1000)
                val lit = (0 until 1000 step 2).flatMap { y -> (0 until 1000 step 2).filter { x -> image.getRGB(x, y) and 0xff > 128 }.map { it to y } }
                (lit.map { it.first }.average() + 1 - 500) to (lit.map { it.second }.average() + 1 - 500)
            }
        }
    }

    @Test fun aKeyframedFrequencySwingsLikeInAlightMotion() {
        val measured = listOf(34.0 to 0.0, 75.75 to 74.75, 1.25 to 71.5)
        moves(1).zip(measured).forEach { (ours, theirs) ->
            assertEquals(theirs.first, ours.first, 2.0)
            assertEquals(theirs.second, ours.second, 2.0)
        }
        assertEquals("own projects start at rest", 0.0, moves(0).first().first, 1.0)
    }
}
