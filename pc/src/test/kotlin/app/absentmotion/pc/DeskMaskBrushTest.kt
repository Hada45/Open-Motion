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
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.FreehandMode
import app.absentmotion.editor.toggleMaskBrush
import app.absentmotion.editor.paintOnLayer
import app.absentmotion.model.DrawTool
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.Stroke
import app.absentmotion.model.StrokePoint
import app.absentmotion.model.StrokeTarget
import app.absentmotion.model.XmlNode
import app.absentmotion.model.brushMaskInverted
import app.absentmotion.model.brushMaskOn
import app.absentmotion.model.hasBrushMask
import app.absentmotion.model.strokesIn
import app.absentmotion.model.withBrushMask
import app.absentmotion.model.withStroke
import app.absentmotion.pc.engine.DesktopEngine
import app.absentmotion.ui.editor.DeskPreviewBounds
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class DeskMaskBrushTest {
    private val repo = File("..").canonicalFile
    private val created = mutableListOf<Pair<DeskAppState, String>>()

    @After fun removeWhatTheTestsCreated() {
        for ((app, id) in created) runCatching { app.store.delete(id) }
        created.clear()
    }

    private fun line(vararg xy: Float) = xy.toList().chunked(2).map { StrokePoint(it[0], it[1], 1f) }

    @Test fun maskStrokesAndTheSwitchAreSavedInTheLayer() {
        val base = Layer(XmlNode("shape", mapOf("id" to "1", "s" to ".rect"), listOf(XmlNode("transform"))))
        val hide = Stroke(line(0f, 0f, 50f, 0f), -1, DrawTool.Brush, 20f, 0.3f)
        val restore = Stroke(line(25f, -20f, 25f, 20f), -1, DrawTool.Eraser, 8f)
        val masked = base.withStroke(hide, StrokeTarget.Mask).withStroke(restore, StrokeTarget.Mask)
        assertTrue(masked.hasBrushMask && masked.brushMaskOn && !masked.brushMaskInverted)
        assertEquals(listOf("transform", "brushMask"), masked.node.children.map { it.name })
        val off = masked.withBrushMask(on = false)
        assertEquals("false", off.node.child("brushMask")!!["on"])
        val cut = off.withBrushMask(on = true, invert = true)
        val saved = Scene.parse(Scene(XmlNode("scene", mapOf("width" to "100", "height" to "100"), listOf(cut.node))).toXml()).layers.single()
        assertEquals(listOf(hide, restore), saved.strokesIn(StrokeTarget.Mask))
        assertTrue(saved.brushMaskOn && saved.brushMaskInverted)
        assertTrue(saved.strokesIn(StrokeTarget.Paint).isEmpty())
    }

    private fun mask(attrs: String = "", hardness: String = "") = """<brushMask$attrs>
<stroke color="#ffffffff" width="40.0" type="pen" points="-150.00,0.00,1.00;150.00,0.00,1.00"$hardness />
<stroke color="#ffffffff" width="20.0" type="eraser" points="0.00,-150.00,1.00;0.00,150.00,1.00" />
</brushMask>"""

    private fun shape(id: Int = 1, location: String = "200,200,0", extra: String = mask()) =
        """<shape id="$id" label="Box" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="$location"/></transform>
<property name="size" type="vec2" value="100,100"/><fillColor value="#ff2040ff"/>$extra</shape>"""

    private fun scene(body: String) = Scene.parse("""<scene width="400" height="400" fps="30" totalTime="1000" bgcolor="#ff000000">$body</scene>""")

    private fun rgb(p: Int) = Triple(p shr 16 and 255, p shr 8 and 255, p and 255)
    private fun blue(p: Int) = rgb(p).let { (r, g, b) -> r in 20..50 && g in 50..80 && b > 230 }
    private fun black(p: Int) = rgb(p).let { (r, g, b) -> r < 12 && g < 12 && b < 12 }
    private fun red(p: Int) = rgb(p).let { (r, g, b) -> r > 220 && g < 30 && b < 30 }
    private fun expect(what: String, image: BufferedImage, x: Int, y: Int, test: (Int) -> Boolean) = assertTrue("$what at $x,$y: ${rgb(image.getRGB(x, y))}", test(image.getRGB(x, y)))

    @Test fun theMaskHidesAndRestoresAndCanBeSwitchedOffOrInverted() {
        DesktopEngine(repo.resolve("shared/assets"), repo).use { engine ->
            fun render(body: String): BufferedImage {
                engine.setScene(scene(body), repo)
                return BufferedImage(400, 400, BufferedImage.TYPE_INT_ARGB).also { it.createGraphics().drawImage(engine.render(0, 400, 400), 0, 0, null) }
            }
            val masked = render(shape())
            expect("the brush hides the layer", masked, 150, 200, ::black)
            expect("the restore brush brings it back", masked, 200, 200, ::blue)
            expect("the rest stays", masked, 150, 140, ::blue)
            assertEquals("hit testing skips the hidden part", 0L, engine.hitTest(150f, 200f, 0))
            assertEquals(1L, engine.hitTest(150f, 140f, 0))
            val off = render(shape(extra = mask(" on=\"false\"")))
            expect("switched off", off, 150, 200, ::blue)
            val inverted = render(shape(extra = mask(" invert=\"true\"")))
            expect("inverted keeps only the painted part", inverted, 150, 200, ::blue)
            expect("and hides the rest", inverted, 150, 140, ::black)
            expect("and the restored part", inverted, 200, 200, ::black)
            val soft = render(shape(extra = mask(hardness = " hardness=\"0.00\"")))
            val edge = rgb(soft.getRGB(150, 222)).third
            assertTrue("a soft mask has a feathered edge: $edge", edge in 40..230)
            val painted = render(shape(extra = """<paint><stroke color="#ffff0000" width="20.0" type="pen" points="-100.00,0.00,1.00;100.00,0.00,1.00" /></paint>""" + mask()))
            expect("the mask hides paint too", painted, 150, 200, ::black)
            expect("paint shows where restored", painted, 200, 200, ::red)
            val group = render("""<embedScene id="10" label="Group" startTime="0" endTime="1000"><transform><location value="200,200,0"/></transform>
<scene width="400" height="400" fps="30" totalTime="1000" bgcolor="#00000000">${shape(extra = "")}</scene>${mask()}</embedScene>""")
            expect("a group can be masked", group, 150, 200, ::black)
            expect("group", group, 150, 140, ::blue)
        }
    }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val dir = File("build/ui-shots/mask").also { it.mkdirs() }
        ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", dir.resolve("$name.png"))
    }

    @Test fun theMaskBrushCutsAPartIntoItsOwnLayer() {
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val id = app.store.create(scene(shape(extra = ""))).also { created += app to it }
            runBlocking { app.openNow(id) }
            waitUntil(timeoutMillis = 30_000) { app.engine.frame != null }
            mainClock.advanceTimeBy(1000)
            val editor = app.editor!!
            runOnIdle { editor.selectedId = 1; editor.panel = EditorPanel.Blending }
            mainClock.advanceTimeBy(500)
            onAllNodesWithText("Mask Brush").onFirst().performScrollTo().performClick()
            mainClock.advanceTimeBy(500)
            val mode = editor.drawing as FreehandMode
            assertEquals(StrokeTarget.Mask, mode.target)
            runOnIdle { mode.pick(DrawTool.Pen); mode.resize(40f); mode.settings.smoothing = 0f; mode.settings.hardness = 1f; mode.opacity(1f) }
            val c = DeskPreviewBounds.bounds.center
            onRoot().performMouseInput { moveTo(c - Offset(40f, 0f)); press(); for (i in 1..8) moveTo(c - Offset(40f - i * 10f, 0f), 16); release() }
            mainClock.advanceTimeBy(400)
            assertTrue(runOnIdle { editor.scene.layer(1)!!.hasBrushMask })
            shot("mask-brush")
            onAllNodesWithText("Cut Selection to New Layer").onLast().performClick()
            mainClock.advanceTimeBy(500)
            runOnIdle {
                assertEquals(null, editor.drawing)
                val layers = editor.scene.layers
                assertEquals(2, layers.size)
                val piece = layers.last()
                assertEquals(piece.id, editor.selectedId)
                assertTrue(piece.brushMaskInverted && piece.brushMaskOn)
                assertFalse(layers.first().brushMaskInverted)
                assertEquals(layers.first().strokesIn(StrokeTarget.Mask), piece.strokesIn(StrokeTarget.Mask))
                editor.undo()
                assertEquals("one undo takes the cut back", 1, editor.scene.layers.size)
            }
            runBlocking { app.closeEditor() }
        }
    }

    @Test fun theBrushRingFollowsTheMouseAfterSwitchingToTheMask() {
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val id = app.store.create(scene(shape(extra = ""))).also { created += app to it }
            runBlocking { app.openNow(id) }
            waitUntil(timeoutMillis = 30_000) { app.engine.frame != null }
            mainClock.advanceTimeBy(1000)
            val editor = app.editor!!
            runOnIdle { editor.selectedId = 1; editor.paintOnLayer() }
            mainClock.advanceTimeBy(500)
            fun ringAt(at: Offset): Boolean {
                runOnIdle { (editor.drawing as FreehandMode).resize(40f) }
                mainClock.advanceTimeBy(1500)
                onRoot().performMouseInput { moveTo(at) }
                mainClock.advanceTimeBy(100)
                waitForIdle()
                val image = onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()
                val white = (-60..60).sumOf { dy -> (-60..60).count { dx -> rgb(image.getRGB(at.x.toInt() + dx, at.y.toInt() + dy)).let { (r, g, b) -> r > 120 && g > 120 && b > 120 } } }
                return white > 40
            }
            val c = DeskPreviewBounds.bounds.center
            assertTrue("ring while painting", ringAt(c - Offset(70f, 0f)))
            runOnIdle { editor.toggleMaskBrush() }
            mainClock.advanceTimeBy(500)
            assertEquals(StrokeTarget.Mask, (editor.drawing as FreehandMode).target)
            assertTrue("ring while masking", ringAt(c + Offset(70f, 0f)))
            runBlocking { app.closeEditor() }
        }
    }
}
