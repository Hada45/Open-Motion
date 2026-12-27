package app.absentmotion.pc

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EdgePicture
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.FreehandMode
import app.absentmotion.editor.SmartRegion
import app.absentmotion.model.DrawTool
import app.absentmotion.model.Scene
import app.absentmotion.model.Stroke
import app.absentmotion.model.StrokePoint
import app.absentmotion.model.StrokeTarget
import app.absentmotion.model.XmlNode
import app.absentmotion.model.strokesIn
import app.absentmotion.pc.engine.DesktopEngine
import app.absentmotion.ui.editor.DeskPreviewBounds
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.random.Random

@OptIn(ExperimentalTestApi::class)
class DeskSmartBrushTest {
    private val repo = File("..").canonicalFile
    private val created = mutableListOf<Pair<DeskAppState, String>>()

    @After fun removeWhatTheTestsCreated() {
        for ((app, id) in created) runCatching { app.store.delete(id) }
        created.clear()
    }

    private fun halves(w: Int, h: Int): EdgePicture {
        val random = Random(7)
        val px = ByteArray(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val i = (y * w + x) * 4
            val noise = random.nextInt(-4, 5)
            val rgb = if (x < w / 2) intArrayOf(30, 60, 220) else intArrayOf(235, 215, 40)
            for (c in 0 until 3) px[i + c] = (rgb[c] + noise).coerceIn(0, 255).toByte()
            px[i + 3] = 255.toByte()
        }
        return EdgePicture(w, h, px, 1f)
    }

    @Test fun theSmartBrushStopsAtAnEdgeInThePicture() {
        val region = SmartRegion(halves(100, 60))
        for (y in 15..45 step 3) region.dab(44.5f, y + 0.5f, 15f)
        assertTrue((48 to 30) in region)
        assertTrue("the brush reaches 15 px left", (30 to 30) in region)
        assertTrue("the edge pixel itself is covered so no seam is left", (50 to 30) in region)
        assertTrue("but nothing past the edge", (51 to 30) !in region && (55 to 30) !in region)
        val loops = region.outlines()
        assertEquals(1, loops.size)
        val xs = loops.single().filterIndexed { i, _ -> i % 2 == 0 }
        assertEquals("the outline runs along the edge", 51f, xs.max())
        assertTrue(xs.min() <= 30f)
        val across = SmartRegion(halves(100, 60))
        across.dab(56.5f, 30.5f, 12f)
        assertTrue("starting on the right side keeps to the right side", (52 to 30) in across && (48 to 30) !in across)
    }

    @Test fun aSmartRestoreAreaBringsThePictureBack() {
        val area = Stroke(listOf(StrokePoint(-20f, -20f, 1f), StrokePoint(20f, -20f, 1f), StrokePoint(20f, 20f, 1f), StrokePoint(-20f, 20f, 1f)), -1, DrawTool.Eraser, 30f, area = true)
        assertEquals("true", area.toNode()["fill"])
        assertEquals(area, Stroke.parse(area.toNode()))
        val mask = """<brushMask><stroke color="#ffffffff" width="60.0" type="pen" points="-150.00,0.00,1.00;150.00,0.00,1.00" />${area.toNode().toXml().substringAfter("?>").trim()}</brushMask>"""
        val shape = """<shape id="1" label="Box" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="200,200,0"/></transform>
<property name="size" type="vec2" value="100,100"/><fillColor value="#ff2040ff"/>$mask</shape>"""
        DesktopEngine(repo.resolve("shared/assets"), repo).use { engine ->
            engine.setScene(Scene.parse("""<scene width="400" height="400" fps="30" totalTime="1000" bgcolor="#ff000000">$shape</scene>"""), repo)
            val image = BufferedImage(400, 400, BufferedImage.TYPE_INT_ARGB).also { it.createGraphics().drawImage(engine.render(0, 400, 400), 0, 0, null) }
            fun blue(x: Int, y: Int) = (image.getRGB(x, y) and 255) > 230
            assertTrue("hidden by the pen", !blue(170, 200))
            assertTrue("brought back inside the area", blue(200, 200) && blue(215, 205))
            assertTrue("hidden past the area", !blue(228, 200))
        }
    }

    private fun ComposeUiTest.settle(done: () -> Boolean) {
        repeat(600) {
            if (runOnIdle(done)) return
            mainClock.advanceTimeBy(50)
            Thread.sleep(20)
        }
        fail("the smart brush did not finish")
    }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val dir = File("build/ui-shots/smart").also { it.mkdirs() }
        ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", dir.resolve("$name.png"))
    }

    @Test fun theSmartEdgeBrushFollowsThePictureInTheEditor() {
        val picture = File("build/smart-brush/halves.png").absoluteFile.also { it.parentFile.mkdirs() }
        ImageIO.write(BufferedImage(400, 200, BufferedImage.TYPE_INT_RGB).also { img ->
            for (y in 0 until 200) for (x in 0 until 400) img.setRGB(x, y, if (x < 200) 0x1E3CDC else 0xEBD728)
        }, "png", picture)
        val uri = picture.toURI().toString().replaceFirst("file:/", "file:///")
        val scene = Scene.parse("""<scene width="400" height="400" fps="30" totalTime="1000" bgcolor="#ff000000">
<shape id="1" label="Halves" startTime="0" endTime="1000" fillType="media" mediaFillMode="stretch" s=".rect" fillImage="$uri"><transform><location value="200,200,0"/></transform>
<property name="size" type="vec2" value="400,200"/></shape></scene>""")
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val id = app.store.create(scene).also { created += app to it }
            runBlocking { app.openNow(id) }
            waitUntil(timeoutMillis = 30_000) { app.engine.frame != null }
            mainClock.advanceTimeBy(1000)
            val editor = app.editor!!
            runOnIdle { editor.settings.bigCanvas = false; editor.selectedId = 1; editor.panel = EditorPanel.Blending }
            mainClock.advanceTimeBy(500)
            onAllNodesWithText("Mask Brush").onFirst().performScrollTo().performClick()
            mainClock.advanceTimeBy(500)
            val mode = editor.drawing as FreehandMode
            runOnIdle { mode.pick(DrawTool.Brush); mode.smart = true; mode.resize(80f); mode.settings.smoothing = 0f; mode.settings.hardness = 1f; mode.opacity(1f) }
            mainClock.advanceTimeBy(1500)
            Thread.sleep(1500)
            mainClock.advanceTimeBy(500)
            val b = DeskPreviewBounds.bounds
            val s = minOf(b.width, b.height) / 400f
            val c = b.center
            fun at(x: Float, y: Float) = Offset(c.x + (x - 200) * s, c.y + (y - 200) * s)
            onRoot().performMouseInput { moveTo(at(180f, 140f)); press(); for (i in 1..12) moveTo(at(180f, 140f + i * 10f), 16) }
            mainClock.advanceTimeBy(300)
            Thread.sleep(500)
            mainClock.advanceTimeBy(100)
            shot("smart-edge-painting")
            onRoot().performMouseInput { release() }
            settle { editor.scene.layer(1)!!.strokesIn(StrokeTarget.Mask).isNotEmpty() }
            mainClock.advanceTimeBy(500)
            shot("smart-edge-done")
            val hidden = runOnIdle { editor.scene.layer(1)!!.strokesIn(StrokeTarget.Mask) }
            assertTrue("smart strokes are filled areas: ${hidden.map { it.tool }}", hidden.all { it.tool == DrawTool.Fill })
            val xs = hidden.flatMap { it.points }.map { it.x }
            assertTrue("the hidden part stops at the edge of the picture: ${xs.max()}", xs.max() <= 1.5f)
            assertTrue("and reaches the brush's left side: ${xs.min()}", xs.min() <= -55f)
            runOnIdle { mode.pick(DrawTool.Eraser); mode.wholeStrokes = false; mode.resize(30f) }
            mainClock.advanceTimeBy(300)
            onRoot().performMouseInput { moveTo(at(192f, 170f)); press(); for (i in 1..6) moveTo(at(192f, 170f + i * 10f), 16); release() }
            settle { editor.scene.layer(1)!!.strokesIn(StrokeTarget.Mask).any { it.tool == DrawTool.Eraser } }
            mainClock.advanceTimeBy(500)
            shot("smart-edge-restore")
            val restored = runOnIdle { editor.scene.layer(1)!!.strokesIn(StrokeTarget.Mask).filter { it.tool == DrawTool.Eraser } }
            assertTrue(restored.all { it.area })
            assertTrue("the restore stops at the edge too", restored.flatMap { it.points }.maxOf { it.x } <= 1.5f)
            runOnIdle { editor.undo() }
            assertTrue(runOnIdle { editor.scene.layer(1)!!.strokesIn(StrokeTarget.Mask).none { it.tool == DrawTool.Eraser } })
            runBlocking { app.closeEditor() }
        }
    }
}
