package app.absentmotion.pc

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.brushes.BrushLibrary
import app.absentmotion.brushes.CustomBrush
import app.absentmotion.brushes.importBrushes
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.FreehandMode
import app.absentmotion.editor.Pressure
import app.absentmotion.editor.editDrawing
import app.absentmotion.model.BrushPreset
import app.absentmotion.model.Layer
import app.absentmotion.model.Stroke
import app.absentmotion.model.StrokePoint
import app.absentmotion.model.XmlNode
import app.absentmotion.model.withBrushImages
import app.absentmotion.model.withStroke
import app.absentmotion.model.DrawTool
import app.absentmotion.model.Scene
import app.absentmotion.model.StrokeTarget
import app.absentmotion.model.hasBrushMask
import app.absentmotion.model.strokes
import app.absentmotion.pc.engine.DesktopEngine
import app.absentmotion.ui.editor.brushFailureLines
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class DeskDrawingPanelTest {
    private val repo = File("..").canonicalFile
    private val created = mutableListOf<Pair<DeskAppState, String>>()

    @After fun removeWhatTheTestsCreated() {
        for ((app, id) in created) runCatching { app.store.delete(id) }
        created.clear()
        BrushLibrary(android.content.Context()).let { library -> library.installed().forEach(library::delete) }
    }

    private val sceneXml = """<scene width="1080" height="1080" fps="30" totalTime="3000" bgcolor="#ff202020">
<shape id="1" label="Blue box" startTime="0" endTime="3000" fillType="color" s=".rect"><transform><location value="540,540,0"/></transform>
<property name="size" type="vec2" value="540,540"/><fillColor value="#ff2040ff"/></shape>
<drawing id="2" label="Sketch" startTime="0" endTime="3000" fillType="none"><transform><location value="540,540,0"/></transform>
<stroke color="#ffffffff" width="12.0" type="pen" points="-400.00,-400.00,1.00;-300.00,-400.00,1.00" /></drawing></scene>"""

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val dir = File("build/ui-shots/drawing").also { it.mkdirs() }
        ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", dir.resolve("$name.png"))
    }

    private fun ComposeUiTest.open(w: Int, h: Int): Pair<DeskAppState, FreehandMode> {
        app.absentmotion.ui.home.sessionAllowed = false
        val app = DeskAppState()
        setContent { DeskApp(app) }
        val id = app.store.create(Scene.parse(sceneXml)).also { created += app to it }
        runBlocking { app.openNow(id) }
        waitUntil(timeoutMillis = 30_000) { app.engine.frame != null }
        mainClock.advanceTimeBy(1000)
        val editor = app.editor!!
        runOnIdle { editor.settings.bigCanvas = false; editor.selectedId = 2; editor.editDrawing() }
        mainClock.advanceTimeBy(600)
        val mode = editor.drawing as FreehandMode
        runOnIdle { mode.pick(DrawTool.Pen); mode.pressure = Pressure.Off; mode.choose(BrushPreset.Classic); mode.resize(24f); mode.settings.smoothing = 0f; mode.settings.hardness = 1f; mode.recolour(0xFFFFFFFF.toInt()) }
        return app to mode
    }

    private fun ComposeUiTest.button(label: String): SemanticsNodeInteraction = onAllNodesWithContentDescription(label).onLast()

    private fun ComposeUiTest.canvasCenter(): Offset {
        val bar = onAllNodesWithContentDescription("Redo").fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }.first { it.top > 50f }
        val panel = button("Eyedropper").fetchSemanticsNode().boundsInRoot
        return Offset(onRoot().fetchSemanticsNode().size.width / 2f, (bar.bottom + panel.top) / 2f)
    }

    @Test fun theTopRowHoldsTheDrawingShortcutsOnPhonesAndComputers() {
        for ((w, h) in listOf(430 to 900, 1280 to 800)) runSkikoComposeUiTest(size = Size(w.toFloat(), h.toFloat())) {
            val (app, mode) = open(w, h)
            val editor = app.editor!!
            for (label in listOf("Undo", "Redo", "Eyedropper", "Layers", "Mask Brush", "Cut Selection to New Layer")) assertNotNull(label, button(label).fetchSemanticsNode())
            assertEquals("undo stays in the top bar too", 2, onAllNodesWithContentDescription("Undo").fetchSemanticsNodes().size)
            shot("${w}x$h-panel-top-row")
            val c = canvasCenter()
            button("Eyedropper").performClick()
            mainClock.advanceTimeBy(300)
            assertTrue(runOnIdle { mode.eyedropper })
            shot("${w}x$h-eyedropper-on")
            onRoot().performMouseInput { moveTo(c); press(); release() }
            mainClock.advanceTimeBy(300)
            runOnIdle {
                assertFalse("the eyedropper is used once ($w x $h, clicked at $c)", mode.eyedropper)
                val picked = mode.color
                assertTrue("picked the blue box: ${Integer.toHexString(picked)}", (picked and 0xFF) > 200 && (picked shr 16 and 0xFF) < 80)
                assertEquals("nothing was drawn while picking", 1, editor.scene.layer(2)!!.strokes.size)
            }
            button("Layers").performClick()
            mainClock.advanceTimeBy(400)
            shot("${w}x$h-layers-list")
            assertTrue(onAllNodesWithText("Blue box").fetchSemanticsNodes().isNotEmpty() && onAllNodesWithText("Sketch").fetchSemanticsNodes().isNotEmpty())
            onAllNodesWithContentDescription("Send backward").onFirst().performClick()
            mainClock.advanceTimeBy(300)
            assertEquals("Sketch moved under the box", listOf(2L, 1L), runOnIdle { editor.scene.layers.map { it.id } })
            onAllNodesWithText("Blue box").onLast().performClick()
            mainClock.advanceTimeBy(600)
            val paint = runOnIdle { editor.drawing as FreehandMode }
            assertEquals("picking a layer draws on it", 1L, paint.layerId)
            assertEquals(StrokeTarget.Paint, paint.target)
            assertTrue(runOnIdle { !paint.layersOpen })
            button("Mask Brush").performClick()
            mainClock.advanceTimeBy(500)
            val mask = runOnIdle { editor.drawing as FreehandMode }
            assertEquals(StrokeTarget.Mask, mask.target)
            assertFalse("no selection yet", runOnIdle { editor.scene.layer(1)!!.hasBrushMask })
            runOnIdle { mask.pick(DrawTool.Pen); mask.resize(60f); mask.opacity(1f) }
            onRoot().performMouseInput { moveTo(c - Offset(40f, 0f)); press(); for (i in 1..8) moveTo(c - Offset(40f - i * 10f, 0f), 16); release() }
            mainClock.advanceTimeBy(400)
            assertTrue(runOnIdle { editor.scene.layer(1)!!.hasBrushMask })
            shot("${w}x$h-mask-from-top-row")
            button("Mask Brush").performClick()
            mainClock.advanceTimeBy(500)
            assertEquals("the same button goes back to painting", StrokeTarget.Paint, runOnIdle { (editor.drawing as FreehandMode).target })
            button("Cut Selection to New Layer").assertIsEnabled().performClick()
            mainClock.advanceTimeBy(500)
            runOnIdle {
                assertNull(editor.drawing)
                assertEquals(3, editor.scene.layers.size)
                assertEquals(editor.scene.layers.last().id, editor.selectedId)
            }
            runBlocking { app.closeEditor() }
        }
    }

    @Test fun wideScreensStartWithTheToolsAtTheSidesUntilSomeoneChooses() {
        val context = android.content.Context()
        context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().remove("drawBigCanvas").apply()
        fun fresh() = app.absentmotion.library.AppSettings(context)
        assertTrue("computers and tablets", fresh().drawsBig(wide = true, low = false))
        assertFalse("phones keep the panel at the bottom", fresh().drawsBig(wide = false, low = false))
        fresh().toggleDrawsBig(wide = true, low = false)
        assertFalse("the old panel is remembered", fresh().drawsBig(wide = true, low = false))
        fresh().toggleDrawsBig(wide = true, low = false)
        assertTrue(fresh().drawsBig(wide = true, low = false))
    }

    @Test fun theBiggerCanvasKeepsEveryToolAndStaysOn() {
        for ((w, h) in listOf(430 to 900, 1280 to 800, 820 to 380)) runSkikoComposeUiTest(size = Size(w.toFloat(), h.toFloat())) {
            val (app, mode) = open(w, h)
            val editor = app.editor!!
            runOnIdle { editor.settings.bigCanvas = false }
            mainClock.advanceTimeBy(300)
            shot("${w}x$h-big-off")
            val low = h < 480
            if (low) {
                button("Bigger canvas").performClick()
                mainClock.advanceTimeBy(500)
                assertTrue("a low screen can go back to the panel", runOnIdle { editor.settings.lowDrawPanel })
                shot("${w}x$h-old-panel")
                button("Bigger canvas").performClick()
                mainClock.advanceTimeBy(500)
                assertFalse(runOnIdle { editor.settings.lowDrawPanel })
            } else {
                button("Bigger canvas").performClick()
                mainClock.advanceTimeBy(500)
                assertTrue(runOnIdle { editor.settings.bigCanvas })
            }
            shot("${w}x$h-big-on")
            for (label in listOf("Pen", "Brush", "Fill", "Eraser", "Layers", "Mask Brush", "Eyedropper", "Undo", "Redo")) assertNotNull(label, button(label).fetchSemanticsNode())
            val c = Offset(w * 0.45f, h * 0.45f)
            val before = runOnIdle { editor.scene.layer(2)!!.strokes.size }
            if (w < 700) {
                button("Brush settings").performClick()
                mainClock.advanceTimeBy(400)
                shot("${w}x$h-big-settings")
                assertTrue(onAllNodesWithText("Smoothing").fetchSemanticsNodes().isNotEmpty())
                onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(c); press(); release() }
                mainClock.advanceTimeBy(400)
                assertFalse("a tap on the canvas closes the panel", runOnIdle { mode.settingsOpen })
                assertEquals("and draws nothing", before, runOnIdle { editor.scene.layer(2)!!.strokes.size })
                runOnIdle { mode.colourOpen = true }
                mainClock.advanceTimeBy(400)
                shot("${w}x$h-big-colour")
                runOnIdle { mode.colourOpen = false }
                mainClock.advanceTimeBy(400)
                val slider = button("Size").fetchSemanticsNode().boundsInRoot
                onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(slider.center); press(); moveTo(Offset(slider.center.x, slider.top + 12f), 60); release() }
                mainClock.advanceTimeBy(100)
                shot("${w}x$h-big-size")
                assertTrue("the slider goes up to thick brushes: ${mode.width}", runOnIdle { mode.width } > 200f)
                runOnIdle { mode.resize(20f) }
                mainClock.advanceTimeBy(1000)
            } else assertTrue(onAllNodesWithText("Smoothing").fetchSemanticsNodes().isNotEmpty())
            onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(c); press(); for (i in 1..8) moveTo(c + Offset(i * 6f, i * 3f), 16); release() }
            mainClock.advanceTimeBy(400)
            assertEquals("strokes still land", before + 1, runOnIdle { editor.scene.layer(2)!!.strokes.size })
            shot("${w}x$h-big-stroke")
            runOnIdle { editor.settings.bigCanvas = false }
            runBlocking { app.closeEditor() }
        }
    }

    @Test fun thePanelSlidesUpAndDownAndIsTaller() {
        runSkikoComposeUiTest(size = Size(430f, 900f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val id = app.store.create(Scene.parse(sceneXml)).also { created += app to it }
            runBlocking { app.openNow(id) }
            waitUntil(timeoutMillis = 30_000) { app.engine.frame != null }
            mainClock.advanceTimeBy(1000)
            val editor = app.editor!!
            mainClock.autoAdvance = false
            runOnIdle { editor.selectedId = 2; editor.editDrawing() }
            mainClock.advanceTimeByFrame()
            mainClock.advanceTimeBy(70)
            val early = button("Eyedropper").getBoundsInRoot().top
            shot("panel-sliding-up")
            mainClock.advanceTimeBy(500)
            val settled = button("Eyedropper").getBoundsInRoot().top
            assertTrue("the panel rises into place: $early then $settled", early.value > settled.value + 20)
            shot("panel-open")
            val pen = onAllNodesWithContentDescription("Pen").onLast().getBoundsInRoot().top
            val brush = onAllNodesWithContentDescription("Brush").onLast().getBoundsInRoot().top
            assertTrue("the tool cells are taller than before (40 dp in a 200 dp panel): ${brush - pen}", (brush - pen).value > 45f)
            onAllNodesWithContentDescription("Back").onFirst().performClick()
            mainClock.advanceTimeBy(70)
            assertNotNull("still closing", runOnIdle { editor.drawing })
            val leaving = button("Eyedropper").getBoundsInRoot().top
            assertTrue("the panel slides down: $settled then $leaving", leaving.value > settled.value + 20)
            shot("panel-sliding-down")
            mainClock.advanceTimeBy(500)
            assertNull(runOnIdle { editor.drawing })
            mainClock.autoAdvance = true
            runBlocking { app.closeEditor() }
        }
    }

    private fun gbr(name: String, w: Int, h: Int, pixel: (Int, Int) -> Int): ByteArray {
        fun be32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
        val title = name.toByteArray() + 0
        val out = ByteArrayOutputStream()
        out.write(be32(28 + title.size)); out.write(be32(2)); out.write(be32(w)); out.write(be32(h)); out.write(be32(1))
        out.write("GIMP".toByteArray()); out.write(be32(60)); out.write(title)
        for (y in 0 until h) for (x in 0 until w) out.write(pixel(x, y))
        return out.toByteArray()
    }

    @Test fun customBrushesComeFromTheLibraryAndStampTheirTip() {
        val ring = gbr("Ring", 32, 32) { x, y -> val d = Math.hypot(x - 15.5, y - 15.5); if (d in 10.0..15.0) 255 else 0 }
        val found = importBrushes("ring.gbr", ring)
        assertEquals(emptyList<Any>(), found.failures)
        val library = BrushLibrary(android.content.Context())
        assertEquals(emptyList<Any>(), library.add(found.brushes))
        assertEquals("a second import says it is already there", "Ring: already added", brushFailureLines(library.add(found.brushes)))
        val broken = importBrushes("broken.abr", byteArrayOf(0, 6, 0, 1) + "8BIMsamp".toByteArray() + byteArrayOf(0, 0, 4, 0, 0, 0, 1))
        assertEquals("broken.abr: the file is damaged", brushFailureLines(broken.failures))
        for ((w, h) in listOf(430 to 900, 1280 to 800)) runSkikoComposeUiTest(size = Size(w.toFloat(), h.toFloat())) {
            val (app, mode) = open(w, h)
            val editor = app.editor!!
            runOnIdle { mode.pick(DrawTool.Brush) }
            if (w < 700) {
                onAllNodesWithContentDescription("Brush settings").onFirst().performClick()
                mainClock.advanceTimeBy(400)
            }
            onAllNodesWithText("Classic").onFirst().performClick()
            mainClock.advanceTimeBy(400)
            onAllNodesWithText("More brushes…").onLast().performClick()
            mainClock.advanceTimeBy(1500)
            waitForIdle()
            shot("${w}x$h-brush-library")
            assertTrue(runOnIdle { mode.brushesOpen })
            onAllNodesWithText("Ring").onFirst().performClick()
            mainClock.advanceTimeBy(600)
            runOnIdle {
                assertFalse(mode.brushesOpen)
                assertEquals("Ring", mode.custom?.name)
                mode.resize(64f)
            }
            shot("${w}x$h-brush-chosen")
            val c = canvasCenter()
            onRoot().performMouseInput { moveTo(c - Offset(90f, 60f)); press(); for (i in 1..18) moveTo(c - Offset(90f - i * 10f, 60f), 16); release() }
            mainClock.advanceTimeBy(500)
            val layer = runOnIdle { editor.scene.layer(2)!! }
            val stroke = layer.strokes.last()
            assertEquals(mode.custom!!.tipKey, stroke.look?.tip)
            assertEquals("the tip picture is kept in the drawing", 1, layer.node.children.count { it.name == "brushImage" && it["key"] == stroke.look?.tip })
            shot("${w}x$h-ring-stroke")
            runBlocking { app.closeEditor() }
        }
    }

    @Test fun aTipBrushStampsItsShapeInTheEngine() {
        val ring = gbr("Ring", 32, 32) { x, y -> val d = Math.hypot(x - 15.5, y - 15.5); if (d in 11.0..15.5) 255 else 0 }
        val wide = CustomBrush("Ring", spacing = 1.2f, tip = importBrushes("ring.gbr", ring).brushes.single().tip)
        val stroke = Stroke(listOf(StrokePoint(-150f, 0f, 1f), StrokePoint(150f, 0f, 1f)), -1, DrawTool.Brush, 80f, 1f, wide.look)
        val layer = Layer(XmlNode("drawing", mapOf("id" to "1", "label" to "D", "startTime" to "0", "endTime" to "1000", "fillType" to "none"),
            listOf(XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to "200,200,0"))))))).withStroke(stroke)
        DesktopEngine(repo.resolve("shared/assets"), repo).use { engine ->
            fun render(images: Boolean): BufferedImage {
                val node = if (images) layer.withBrushImages(wide.images).node else layer.node
                engine.setScene(Scene(XmlNode("scene", mapOf("width" to "400", "height" to "400", "fps" to "30", "totalTime" to "1000", "bgcolor" to "#ff000000"), listOf(node))), repo)
                return BufferedImage(400, 400, BufferedImage.TYPE_INT_ARGB).also { it.createGraphics().drawImage(engine.render(0, 400, 400), 0, 0, null) }
            }
            val stamped = render(true)
            ImageIO.write(stamped, "png", File("build/ui-shots/drawing").also { it.mkdirs() }.resolve("ring-stamps-engine.png"))
            fun level(x: Int, y: Int) = stamped.getRGB(x, y) and 255
            assertTrue("the middle of the first ring is empty: ${level(50, 200)}", level(50, 200) < 40)
            assertTrue("its edge is painted: ${level(50 + 34, 200)}", level(50 + 34, 200) > 150)
            val round = render(false)
            assertTrue("without its picture the stroke falls back to a round dab: ${round.getRGB(50, 200) and 255}", (round.getRGB(50, 200) and 255) > 150)
        }
    }
}
