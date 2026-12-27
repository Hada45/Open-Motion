package app.absentmotion.pc

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EditorPanel
import app.absentmotion.model.Scene
import app.absentmotion.model.addEffect
import app.absentmotion.model.effectProperty
import app.absentmotion.model.effects
import app.absentmotion.pc.engine.DesktopEngine
import app.absentmotion.ui.editor.DeskPreviewBounds
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

@OptIn(ExperimentalTestApi::class)
class LightShadowDeskTest {
    private val root = File(System.getProperty("am.repo") ?: "..").canonicalFile
    private val out = File("build/lightshadow").canonicalFile.also { it.mkdirs() }
    private val w = 640
    private val h = 360

    private fun figure(name: String, arm: Boolean = false, up: Int = 0): String {
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.translate(0, -up)
        g.color = Color(70, 90, 170); g.fillRect(292, 200, 22, 120); g.fillRect(326, 200, 22, 120)
        g.color = Color(200, 190, 170); g.fillRoundRect(284, 100, 72, 112, 16, 16)
        g.color = Color(230, 180, 140); g.fillOval(298, 50, 44, 50)
        g.stroke = BasicStroke(16f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        if (arm) g.drawLine(290, 112, 236, 40) else g.drawLine(290, 112, 270, 190)
        g.dispose()
        return stored(name, image)
    }

    private fun stored(name: String, image: BufferedImage) = File(out, "$name.png").also { ImageIO.write(image, "png", it) }.toURI().toString().replaceFirst("file:/", "file:///")

    private val person by lazy { figure("person") }

    private fun scene(props: String, picture: String = person, background: String = "#ffb0b0b0", half: Pair<Int, Int> = w / 2 to h / 2, at: String = "${w / 2},${h / 2},0") = Scene.parse(
        """<scene title="light" width="$w" height="$h" fps="30" totalTime="4000" bgcolor="$background"><shape id="1" startTime="0" endTime="4000" fillType="media" fillImage="$picture" mediaFillMode="stretch" s=".rect">
<transform><location value="$at"/></transform><property name="size" type="vec2" value="${half.first},${half.second}"/>$props</shape></scene>""")

    private fun light(x: Double, y: Double, vararg p: Pair<String, Any>) = """<effect id="absent.lightshadow" hidden="false"><property name="light" type="vec2" value="$x,$y"/>${p.joinToString("") { """<property name="${it.first}" type="float" value="${it.second}"/>""" }}</effect>"""

    private fun DesktopEngine.draw(name: String, scene: Scene, time: Int = 0, width: Int = w, height: Int = h): IntArray {
        setScene(scene, root)
        val image = render(time, width, height)
        ImageIO.write(image, "png", File(out, "$name.png"))
        return (image.raster.dataBuffer as DataBufferInt).data.copyOf()
    }

    private fun engine(block: DesktopEngine.() -> Unit) = DesktopEngine(root.resolve("shared/assets"), root).use { it.block() }

    private fun luma(p: Int) = (54 * (p ushr 16 and 255) + 183 * (p ushr 8 and 255) + 19 * (p and 255)) / 256

    private fun darker(plain: IntArray, lit: IntArray, xs: IntRange, ys: IntRange) = ys.sumOf { y -> xs.sumOf { x -> maxOf(luma(plain[y * w + x]) - luma(lit[y * w + x]), 0) } }

    @Test fun theShadowFallsAwayFromTheLightAndGrowsWhenItIsLow() = engine {
        val none = draw("none", scene(light(0.1, 0.05, "shadow" to 2)))
        val left = draw("left", scene(light(0.1, 0.05)))
        val right = draw("right", scene(light(0.9, 0.05)))
        val noneRight = draw("none-right", scene(light(0.9, 0.05, "shadow" to 2)))
        val low = draw("low", scene(light(0.1, 0.5)))
        val noneLow = draw("none-low", scene(light(0.1, 0.5, "shadow" to 2)))
        val feet = 230..318
        assertTrue("light on the left: shadow on the right", darker(none, left, 360 until 600, feet) > 20 * darker(none, left, 20 until 280, feet).coerceAtLeast(500))
        assertTrue("light on the right: shadow on the left", darker(noneRight, right, 40 until 280, feet) > 20 * darker(noneRight, right, 360 until 620, feet).coerceAtLeast(500))
        val far = 560 until 640
        assertTrue("a low light throws it further", darker(noneLow, low, far, 150..300) > 2 * darker(none, left, far, 150..300) + 1000)
        assertTrue("it starts at the shoe", (349..352).all { x -> luma(none[314 * w + x]) - luma(left[314 * w + x]) > 20 })
    }

    @Test fun behindTheSubjectTheShadowComesForwardAndTheSubjectGetsDarker() = engine {
        val front = draw("front", scene(light(0.5, 0.2)))
        val behind = draw("behind", scene(light(0.5, 0.2, "behind" to 1)))
        val none = draw("behind-none", scene(light(0.5, 0.2, "behind" to 1, "shadow" to 2)))
        assertTrue("below the feet", darker(none, behind, 280 until 360, 324..356) > 8000)
        val chest = 170 * w + 320
        assertTrue("backlit", luma(behind[chest]) + 25 < luma(front[chest]))
    }

    @Test fun theWallShadowIsNextToTheSubject() = engine {
        val none = draw("wall-none", scene(light(0.1, 0.3, "shadow" to 2)))
        val wall = draw("wall", scene(light(0.1, 0.3, "shadow" to 1)))
        assertTrue(darker(none, wall, 365 until 440, 60..200) > 100_000)
        assertEquals("a lamp between the subject and the wall throws none", 0, darker(draw("wall-behind-none", scene(light(0.1, 0.3, "shadow" to 2, "behind" to 1))), draw("wall-behind", scene(light(0.1, 0.3, "shadow" to 1, "behind" to 1))), 0 until w, 0 until h))
    }

    @Test fun theLightReachesPastTheEdgesOfASmallTurnedLayer() = engine {
        val at = """${w / 2},${h / 2},0"/><rotation value="30"""
        val glow = draw("small", scene(light(0.5, 0.5, "shadow" to 2, "glow" to 3), background = "#ff000000", half = 60 to 34, at = at))
        for (y in 1 until h) for (x in 1 until w) {
            val p = glow[y * w + x]
            if (abs(x - w / 2) < 75 && abs(y - h / 2) < 75) continue
            assertTrue("a step at $x,$y", abs(luma(p) - luma(glow[y * w + x - 1])) < 5 && abs(luma(p) - luma(glow[(y - 1) * w + x])) < 5)
        }
        assertTrue("light beside the layer", luma(glow[180 * w + 420]) > 25)
        assertEquals("nothing far away", 0, glow[2 * w + 2] and 0xffffff)
    }

    @Test fun theLightReachesOutOfItsGroup() = engine {
        val lamp = light(0.3, 0.3, "shadow" to 2)
        val alone = draw("alone", scene(lamp, background = "#ff000000"))
        val grouped = draw("grouped", Scene.parse("""<scene title="light" width="$w" height="$h" fps="30" totalTime="4000" bgcolor="#ff000000"><embedScene id="1" startTime="0" endTime="4000"><transform><location value="${w / 2},${h / 2},0"/></transform>
<scene width="200" height="300" fps="30" totalTime="4000" bgcolor="#00000000"><shape id="2" startTime="0" endTime="4000" fillType="media" fillImage="$person" mediaFillMode="stretch" s=".rect"><transform><location value="100,150,0"/></transform><property name="size" type="vec2" value="${w / 2},${h / 2}"/>$lamp</shape></scene></embedScene></scene>"""))
        assertTrue("light far outside the group", luma(grouped[60 * w + 40]) > 30)
        assertTrue("the same as without a group", alone.indices.all { abs(luma(alone[it]) - luma(grouped[it])) <= 2 })
    }

    @Test fun aPictureThatIsNotCutOutGetsNoLightBorder() = engine {
        val grey = stored("grey", BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).apply { createGraphics().run { color = Color.GRAY; fillRect(0, 0, w, h); dispose() } })
        val lit = draw("whole", scene(light(0.5, 0.5, "shadow" to 2, "glow" to 0), grey))
        for (y in listOf(60, 180, 300)) assertTrue("row $y", abs(luma(lit[y * w + 1]) - luma(lit[y * w + 40])) < 7)
        for (x in listOf(100, 320, 540)) assertTrue("column $x", abs(luma(lit[w + x]) - luma(lit[40 * w + x])) < 7)
    }

    @Test fun raisedArmsMoveNeitherTheFloorNorTheLight() = engine {
        val down = draw("arm-down", scene(light(0.95, 0.1)))
        val raised = draw("arm-up", scene(light(0.95, 0.1), figure("raised", arm = true)))
        for ((xs, ys) in listOf(480 until 640 to (0..140), 200 until 292 to (300..359), 350 until 420 to (240..359)))
            assertTrue("$xs $ys", ys.all { y -> xs.all { x -> abs(luma(down[y * w + x]) - luma(raised[y * w + x])) <= 2 } })
    }

    @Test fun aFloorSetByHandStaysWhenTheSubjectJumps() = engine {
        val jump = figure("jump", up = 45)
        val hand = arrayOf<Pair<String, Any>>("floor" to 1, "floorAt" to 320f / h)
        fun lowest(name: String, picture: String, vararg p: Pair<String, Any>): Int {
            val none = draw("$name-none", scene(light(0.1, 0.05, "shadow" to 2), picture))
            val lit = draw(name, scene(light(0.1, 0.05, *p), picture))
            return (0 until h).last { y -> (365 until 600).count { x -> luma(none[y * w + x]) - luma(lit[y * w + x]) > 12 } > 3 }
        }
        val standing = lowest("stand-hand", person, *hand)
        assertTrue("$standing", abs(standing - lowest("jump-hand", jump, *hand)) <= 14)
        val auto = lowest("stand-auto", person)
        assertEquals("by itself the floor goes with the feet", auto - 45f, lowest("jump-auto", jump).toFloat(), 3f)
        assertEquals("both agree while the subject stands", auto.toFloat(), standing.toFloat(), 6f)
    }

    @Test fun flickerIsTheSameEveryTimeAndOffStandsStill() {
        val times = List(24) { it * 100 / 3 }
        fun shots(kind: Int): List<IntArray> {
            var shots = emptyList<IntArray>()
            engine { shots = times.map { draw("flicker", scene(light(0.2, 0.3, "flicker" to kind)), it, w / 4, h / 4) } }
            return shots
        }
        val still = shots(0)
        assertTrue(still.all { it.contentEquals(still[0]) })
        for (kind in 1..3) {
            val first = shots(kind)
            first.zip(shots(kind)).forEach { (a, b) -> assertArrayEquals(a, b) }
            assertTrue("kind $kind changes", first.map { it.contentHashCode() }.toSet().size > 1)
        }
    }

    @Test fun aSmallPreviewLooksLikeTheExport() = engine {
        val full = draw("full", scene(light(0.15, 0.12)))
        val half = draw("half", scene(light(0.15, 0.12)), 0, w / 2, h / 2)
        var sum = 0L
        for (y in 0 until h / 2) for (x in 0 until w / 2) {
            val mean = (luma(full[2 * y * w + 2 * x]) + luma(full[2 * y * w + 2 * x + 1]) + luma(full[(2 * y + 1) * w + 2 * x]) + luma(full[(2 * y + 1) * w + 2 * x + 1])) / 4
            sum += abs(mean - luma(half[y * (w / 2) + x]))
        }
        assertTrue("${sum.toDouble() / half.size}", sum.toDouble() / half.size < 1.5)
    }

    @Test fun theLampStaysUnderThePointerAlsoOnACutOutVideoGroup() {
        System.setProperty("am.data", File("build/light-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        val picture = """<shape id="8" startTime="0" endTime="3000" fillType="media" fillImage="$person" mediaFillMode="stretch" s=".rect"><transform><location value="700,360,0"/></transform><property name="size" type="vec2" value="320,180"/></shape>"""
        val group = """<embedScene id="7" label="cut-out" startTime="0" endTime="3000"><transform><location value="640,360,0"/></transform><scene width="1280" height="720" fps="30" totalTime="3000" bgcolor="#00000000">$picture</scene></embedScene>"""
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val id = app.store.create(Scene.parse("""<scene width="1280" height="720" fps="30" totalTime="3000" bgcolor="#ff303030">$group</scene>"""))
            runBlocking { app.openNow(id) }
            waitUntil(timeoutMillis = 30_000) { app.engine.effects.value.definitions.isNotEmpty() && app.engine.frame != null }
            mainClock.advanceTimeBy(1000)
            val editor = app.editor!!
            fun settle() { repeat(4) { mainClock.advanceTimeBy(500); waitForIdle(); Thread.sleep(150) } }
            fun lamp() = editor.scene.layer(7)!!.effects[0].effectProperty("light")!!["value"]!!.split(',').map { it.toFloat() }
            runOnIdle {
                editor.selectedId = 7
                editor.editSelected { it.addEffect(editor.engine.effects.value.find("absent.lightshadow")!!.instance()) }
                editor.panel = EditorPanel.Effects
                editor.effectIndex = 0
            }
            settle()
            fun picture(name: String) = onRoot().captureToImage().toAwtImage().also { ImageIO.write(it, "png", File(out, "$name.png")) }
            val before = picture("editor")
            val preview = DeskPreviewBounds.bounds
            assertFalse(preview.isEmpty)
            val scale = minOf(preview.width / 1280f, preview.height / 720f)
            val start = Offset(preview.center.x + 60f, preview.center.y + 40f)
            onRoot().performMouseInput { moveTo(start); press(); moveTo(start + Offset(40f, 0f)); moveTo(start + Offset(120f, 60f)); moveTo(start + Offset(200f, 80f)); release() }
            settle()
            picture("editor-dragged")
            val (x, y) = lamp()
            println("lamp $x $y scale $scale preview $preview")
            assertEquals(0.15f + 200f / scale / 1280f, x, 0.02f)
            assertEquals(0.12f + 80f / scale / 720f, y, 0.03f)
            assertTrue(before.width > 0)
            runBlocking { app.closeEditor() }
        }
    }
}
