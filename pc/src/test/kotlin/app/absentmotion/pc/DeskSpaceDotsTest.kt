package app.absentmotion.pc

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.place
import app.absentmotion.editor.standing
import app.absentmotion.engine.SpaceEye
import app.absentmotion.engine.SpaceView
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.orbitPlace
import app.absentmotion.platform.Matrix
import app.absentmotion.ui.editor.DeskPreviewBounds
import app.absentmotion.ui.editor.layerFace
import app.absentmotion.ui.editor.previewFrame
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DeskSpaceDotsTest {
    private val saved = System.getProperty("am.data")
    private val shots = File("build/ui-shots/space-dots").also { it.mkdirs() }

    @After fun restore() {
        MultiSelect.clear()
        if (saved == null) System.clearProperty("am.data") else System.setProperty("am.data", saved)
    }

    private val tilted = """<tilt value="20,-35"/><rotation value="15"/>"""

    private fun shape(id: Int, at: String, size: String, more: String = "", attrs: String = "", color: String = "#ff3080c0") =
        """<shape id="$id" label="L$id" startTime="0" endTime="2000" fillType="color" s=".rect" $attrs><transform><location value="$at"/>$more</transform><fillColor value="$color"/><property name="size" type="vec2" value="$size"/></shape>"""

    private fun camera(attrs: String = "", more: String = "") =
        """<camera id="9" label="Camera" startTime="0" endTime="2000" type="perspective" $attrs><transform><location value="540,540,-935.3"/></transform><fov value="60"/>$more</camera>"""

    private fun scene(layers: String) = """<scene title="Space" width="1080" height="1080" fps="30" totalTime="2000" bgcolor="#ff202020" depthOrder="true">$layers</scene>"""

    private inner class Stage(val test: ComposeUiTest, val editor: EditorState) {
        fun screen(x: Float, y: Float): Offset {
            val b = DeskPreviewBounds.bounds
            val (scale, dx, dy) = previewFrame(b.width, b.height, 0f, 1080f, 1080f, editor.canvasZoom, editor.canvasPan)
            return Offset(b.left + dx + x * scale, b.top + dy + y * scale)
        }

        fun settle() {
            repeat(5) {
                test.mainClock.advanceTimeBy(200)
                test.waitForIdle()
                runBlocking { editor.engine.hitTest(-9999f, -9999f, 0) }
                javax.swing.SwingUtilities.invokeAndWait {}
                test.waitForIdle()
            }
        }

        fun show(view: SpaceView?, id: Long?) {
            test.runOnIdle {
                if ((editor.spaceView != null) != (view != null)) editor.toggleSpaceView()
                if (view != null) editor.turnSpace { view }
                editor.selectedId = id
                editor.panel = EditorPanel.Tools
            }
            settle()
        }

        fun corners(id: Long): List<Offset> = runBlocking { editor.engine.layerQuad(id, editor.timeMs, editor.spaceView) }!!.let { q -> List(4) { screen(q[2 * it], q[2 * it + 1]) } }

        fun middle(id: Long): Offset = SpaceEye(editor.spaceView!!, 1080, 1080).seen(editor.scene.standing(editor.scene.layer(id)!!, editor.sampleMs))!!.let { screen(it[0], it[1]) }

        fun grip(c: List<Offset>): Offset {
            val dots = c + List(4) { (c[it] + c[(it + 1) % 4]) / 2f }
            val inside = (3..17).flatMap { u -> (3..17).map { v -> u / 20f to v / 20f } }.map { (u, v) -> (c[0] * (1 - u) + c[1] * u) * (1 - v) + (c[3] * (1 - u) + c[2] * u) * v }
            return inside.maxBy { p -> dots.minOf { (it - p).getDistance() } }
        }

        fun drag(from: Offset, to: Offset, holding: Key? = null) {
            test.onRoot().performMultiModalInput {
                if (holding != null) key { keyDown(holding) }
                mouse { moveTo(from); press(); moveTo(from + (to - from) * 0.5f); moveTo(to); release() }
                if (holding != null) key { keyUp(holding) }
            }
            settle()
        }

        fun shot(name: String) = ImageIO.write(test.onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", shots.resolve("$name.png"))
    }

    private fun desk(name: String, layers: String, block: Stage.() -> Unit) {
        System.setProperty("am.data", File("build/space-dots-$name").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            runBlocking { app.openNow(app.store.create(Scene.parse(scene(layers)))) }
            waitUntil(timeoutMillis = 30_000) { app.engine.effects.value.definitions.isNotEmpty() && app.engine.frame != null }
            mainClock.advanceTimeBy(1000)
            Stage(this, app.editor!!).block()
            runBlocking { app.closeEditor() }
        }
    }

    private fun near(what: String, expected: Offset, actual: Offset, by: Float = 1.5f) = assertTrue("$what: $actual instead of $expected", (expected - actual).getDistance() < by)

    private val everything = camera() + shape(1, "400,500,0", "260,170") + shape(2, "700,420,250", "240,200", tilted) +
        """<nullobj id="3" label="Null" startTime="0" endTime="2000"><transform><location value="600,700,100"/><tilt value="0,30"/><rotation value="25"/><scale value="2.6,2.6"/></transform></nullobj>""" +
        shape(4, "20,-10,10", "85,70", attrs = """parent="3"""") +
        """<embedScene id="5" label="Group" startTime="0" endTime="2000"><transform><location value="480,640,-120"/><tilt value="15,0"/><pivot value="40,20"/></transform><scene width="640" height="480" fps="30" totalTime="2000" bgcolor="#ff406020"></scene></embedScene>"""

    @Test fun theDotsScaleStretchAndMoveEveryLayerInTheThreeDViewAndStayUnderThePointer() = desk("all", everything) {
        for ((at, view) in listOf(SpaceView(), SpaceView(-40f, 12f, 1.3f, 60f, -40f, 80f)).withIndex()) for (id in listOf(1L, 2L, 3L, 4L, 5L)) {
            val what = "layer $id, view $at"
            show(view, id)
            val start = editor.scene
            val before = corners(id)
            val layer = start.layer(id)!!
            val centre = (before[0] + before[2]) / 2f
            shot("$id-$at-a")

            val corner = before[2] + (before[2] - centre) * 0.4f
            drag(before[2], corner)
            val bigger = editor.scene.layer(id)!!
            shot("$id-$at-b")
            assertEquals("$what is turned instead of scaled", view, editor.spaceView)
            assertTrue("$what grows: ${bigger.scale.toList()}", bigger.scale[0] > layer.scale[0] * 1.15f)
            assertEquals("$what keeps its shape", bigger.scale[0] / layer.scale[0], bigger.scale[1] / layer.scale[1], 1e-3f)
            near("$what, corner", corner, corners(id)[2])
            if (id != 5L) assertArrayEquals("$what stays in place", layer.location, bigger.location, 1e-3f)
            test.runOnIdle { editor.undo() }
            settle()
            assertEquals("$what, one step back", start.node, editor.scene.node)

            val side = (before[1] + before[2]) / 2f
            val across = side - (before[0] + before[3]) / 2f
            val out = side + across * (maxOf(45f, across.getDistance() * 0.25f) / across.getDistance())
            drag(side, out)
            val wider = editor.scene.layer(id)!!
            assertTrue("$what gets wider: ${wider.scale.toList()}", wider.scale[0] > layer.scale[0] * 1.08f)
            assertEquals("$what keeps its height", layer.scale[1], wider.scale[1], 1e-4f)
            test.runOnIdle { editor.undo() }
            settle()

            val held = middle(id)
            val grip = grip(before)
            drag(grip, grip + Offset(70f, -45f))
            shot("$id-$at-c")
            assertEquals("$what is moved, the view stays", view, editor.spaceView)
            near("$what follows the pointer", held + Offset(70f, -45f), middle(id))
            assertArrayEquals("$what keeps its size", layer.scale, editor.scene.layer(id)!!.scale, 1e-4f)
            test.runOnIdle { editor.undo() }
            settle()
            assertEquals("$what, move undone", start.node, editor.scene.node)
        }
    }

    @Test fun besideTheLayerADragStillTurnsTheViewAndShiftSlidesIt() = desk("look", camera() + shape(1, "400,560,0", "200,150")) {
        show(SpaceView(), 1L)
        val scene = editor.scene
        val b = DeskPreviewBounds.bounds
        val free = Offset(b.right - 60f, b.top + 60f)
        drag(free, free + Offset(-100f, 40f))
        val turned = editor.spaceView!!
        assertEquals(67f, turned.yaw, 2f)
        assertEquals(36f, turned.pitch, 2f)
        val corner = corners(1)[2]
        val out = corner + (corner - middle(1)) * 0.5f
        drag(corner, out)
        assertEquals("the dots are caught where they are after turning", turned, editor.spaceView)
        near("corner after turning", out, corners(1)[2])
        test.runOnIdle { editor.undo() }
        settle()
        drag(free, free + Offset(-60f, 0f), Key.ShiftLeft)
        val slid = editor.spaceView!!
        assertEquals(turned.yaw, slid.yaw, 1e-3f)
        assertNotEquals(turned.panX, slid.panX)
        assertEquals("looking around changes nothing", scene.node, editor.scene.node)
    }

    @Test fun frontTopAndSideMoveAlongTheirTwoDirectionsWithShiftAndSnapping() = desk("straight", camera() + shape(1, "420,560,40", "240,300") + shape(2, "900,200,0", "60,60")) {
        val start = editor.scene.layer(1)!!.location
        fun moved(view: SpaceView, by: Offset, holding: Key? = null): List<Float> {
            show(view, 1L)
            val from = grip(corners(1))
            drag(from, from + by, holding)
            return editor.scene.layer(1)!!.location.let { at -> List(3) { at[it] - start[it] } }.also { test.runOnIdle { editor.undo() }; settle() }
        }
        val front = moved(SpaceView(0f, 0f), Offset(-60f, 40f))
        assertTrue("$front", front[0] < -20f && front[1] > 20f && front[2] == 0f)
        val top = moved(SpaceView(0f, 84f, 1.85f), Offset(-60f, 40f))
        assertTrue("$top", top[0] < -20f && top[1] == 0f && top[2] < -20f)
        val side = moved(SpaceView(90f, 0f), Offset(30f, 50f))
        assertTrue("$side", side[0] == 0f && side[1] > 20f && side[2] > 10f)
        val locked = moved(SpaceView(0f, 0f), Offset(-70f, 20f), Key.ShiftLeft)
        assertTrue("Shift keeps one direction: $locked", locked[0] < -20f && locked[1] == 0f && locked[2] == 0f)

        show(SpaceView(0f, 0f), 1L)
        val eye = SpaceEye(editor.spaceView!!, 1080, 1080)
        val from = grip(corners(1))
        val near = from + (eye.seen(floatArrayOf(556f, 560f, 40f))!!.let { screen(it[0], it[1]) } - middle(1))
        test.onRoot().performMouseInput { moveTo(from); press(); moveTo(from + (near - from) * 0.5f); moveTo(near) }
        test.waitForIdle()
        assertEquals("the middle of the picture holds the layer", 540f, editor.scene.layer(1)!!.location[0], 1e-3f)
        assertTrue("a red line shows it", editor.snapGuides.any { it.vertical && it.at == 540f && it.wide })
        test.mainClock.advanceTimeBy(200)
        shot("snap")
        test.onRoot().performMouseInput { release() }
        settle()
        assertTrue(editor.snapGuides.isEmpty())
    }

    @Test fun altTurnsTheLayerAndKeyframesAreWrittenAtThePlayhead() = desk("turn", camera() + shape(1, "540,540,0", "300,200")) {
        show(SpaceView(), 1L)
        val before = corners(1)
        val pivot = middle(1)
        drag(before[1], before[2], Key.AltLeft)
        val turn = editor.scene.layer(1)!!.rotation
        assertEquals("dragging the upper right dot to the lower right one", -67.4f, turn, 3f)
        near("the layer turns around its middle", pivot, middle(1), 0.5f)
        test.runOnIdle { editor.undo(); editor.editSelected { it.copy(node = Scene.parse(scene(shape(1, "0,0,0", "300,200").replace("""<location value="0,0,0"/>""", """<location><kf t="0" v="540,540,0"/><kf t="1" v="700,540,0"/></location>"""))).layers.single().node) } }
        settle()
        test.runOnIdle { editor.frame = 30 }
        settle()
        val at = middle(1)
        val hold = grip(corners(1))
        drag(hold, hold + Offset(20f, -60f))
        assertEquals(3, editor.scene.layer(1)!!.keyframes(PropRef.Location).size)
        near("the new keyframe", at + Offset(20f, -60f), middle(1))
    }

    @Test fun theCameraAndSeveralLayersCanBeDraggedToo() = desk("camera", camera() + shape(1, "300,500,0", "90,70") + shape(2, "760,560,200", "90,70")) {
        val view = SpaceView(50f, 20f, 2.6f)
        show(view, null)
        val eye = SpaceEye(view, 1080, 1080)
        val body = eye.seen(floatArrayOf(540f, 540f, -800f))!!.let { screen(it[0], it[1]) }
        test.onRoot().performMouseInput { click(body) }
        test.waitUntil(timeoutMillis = 10_000) { editor.selectedId == 9L }
        settle()
        val camera = middle(9)
        drag(body, body + Offset(30f, 35f))
        near("the camera follows", camera + Offset(30f, 35f), middle(9))
        assertEquals(view, editor.spaceView)
        test.runOnIdle { editor.undo(); editor.selectedId = null; MultiSelect.active = true; MultiSelect.ids = setOf(1L, 2L) }
        settle()
        val a = middle(1)
        val b = middle(2)
        val between = (a + b) / 2f
        shot("several")
        drag(between, between + Offset(-40f, 50f))
        val by = List(3) { editor.scene.layer(1)!!.location[it] - floatArrayOf(300f, 500f, 0f)[it] }
        val other = List(3) { editor.scene.layer(2)!!.location[it] - floatArrayOf(760f, 560f, 200f)[it] }
        for (i in 0..2) assertEquals("both layers move alike", by[i], other[i], 0.01f)
        assertTrue("$by", by.any { abs(it) > 20f })
        assertEquals(view, editor.spaceView)
    }

    @Test fun anOrbitingCameraGoesRoundItsLayerWhenItIsDragged() = desk("orbit", camera("""lookAt="1"""", """<orbit><place value="20,10,900"/></orbit>""") + shape(1, "540,540,0", "120,80")) {
        val view = SpaceView(60f, 25f, 3f)
        show(view, 9L)
        val before = middle(9)
        drag(before, before + Offset(25f, -20f))
        val place = editor.scene.layer(9)!!.orbitPlace
        assertEquals("the distance stays", 900f, place[2], 0.01f)
        assertTrue("${place.toList()}", abs(place[0] - 20f) > 1f || abs(place[1] - 10f) > 1f)
        assertTrue("it goes with the pointer", (middle(9) - before).let { it.x > 5f && it.y < -5f })
    }

    @Test fun aModelIsHeldAndChosenWhereItIsSeen() {
        val file = File("build/space-dots-files").also { it.mkdirs() }.resolve("block.obj")
        val v = (0..7).joinToString("\n") { "v ${if (it and 1 == 0) -1 else 1} ${if (it and 2 == 0) -0.6 else 0.6} ${if (it and 4 == 0) -1 else 1}" }
        file.writeText(v + "\nf 1 3 4 2\nf 5 6 8 7\nf 1 2 6 5\nf 3 7 8 4\nf 1 5 7 3\nf 2 4 8 6\n")
        desk("model", camera() + """<model id="1" label="Block" startTime="0" endTime="2000" src="${file.canonicalFile.toURI()}"><transform><location value="540,540,0"/></transform><property name="size" type="float" value="260"/></model>""") {
            show(SpaceView(90f, 0f), null)
            test.waitUntil(timeoutMillis = 20_000) { runBlocking { editor.engine.layerBounds(1, 0, editor.spaceView) } != null }
            val body = runBlocking { editor.engine.layerBounds(1, 0, editor.spaceView) }!!
            shot("model-side")
            val at = screen(body[0] + (body[2] - body[0]) * 0.2f, body[1] + (body[3] - body[1]) * 0.7f)
            test.onRoot().performMouseInput { click(at) }
            test.waitUntil(timeoutMillis = 10_000) { editor.selectedId == 1L }
            settle()
            drag(at, at + Offset(45f, 30f))
            val now = editor.scene.layer(1)!!.location
            assertEquals(540f, now[0], 1e-3f)
            assertTrue("${now.toList()}", now[1] > 555f && now[2] > 15f)
            assertEquals(90f, editor.spaceView!!.yaw, 0f)
        }
    }

    @Test fun aLayerSeenFromTheSideIsScaledByScreenDistances() {
        val quad = listOf(Offset(90f, 40f), Offset(110f, 40f), Offset(110f, 60f), Offset(90f, 60f))
        val place = Scene.parse(scene(shape(1, "0,0,0", "10,10", """<scale value="2,3"/>"""))).let { it.place(it.layer(1)!!, 0) }
        fun face(across: Float) = layerFace(Matrix().apply { setValues(floatArrayOf(across, 0f, 100f, 0f, 3f, 50f, 0f, 0f, 1f)) }, place, FloatArray(2), quad)
        near("a point on the layer", Offset(20f, 30f), face(2f)!!(Offset(120f, 80f))!!, 0.01f)
        assertNull(face(0.2f))
    }

    @Test fun theThreeDViewLeavesTheNumbersOfALayerAlone() = desk("numbers", camera() + shape(1, "540,540,0", "160,100")) {
        val plain = runBlocking { editor.engine.layerBounds(1, 0) }!!
        show(SpaceView(55f, 30f, 2f), 1L)
        assertArrayEquals("bounds asked for by panels", plain, runBlocking { editor.engine.layerBounds(1, 0) }, 1e-3f)
        val seen = runBlocking { editor.engine.layerBounds(1, 0, editor.spaceView) }!!
        assertTrue(abs(seen[2] - seen[0] - (plain[2] - plain[0])) > 20f)
        test.runOnIdle { editor.panel = EditorPanel.MoveTransform }
        settle()
        test.onNode(hasText("Size") and hasClickAction()).performClick()
        settle()
        assertEquals("the size is the layer's own", 1, test.onAllNodesWithText("320.0").fetchSemanticsNodes().size)
        assertEquals(1, test.onAllNodesWithText("200.0").fetchSemanticsNodes().size)
    }
}
