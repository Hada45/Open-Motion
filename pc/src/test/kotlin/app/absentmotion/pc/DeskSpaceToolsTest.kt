package app.absentmotion.pc

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.SpaceTool
import app.absentmotion.editor.gizmo
import app.absentmotion.editor.standing
import app.absentmotion.model.Scene
import app.absentmotion.ui.editor.DeskPreviewBounds
import app.absentmotion.ui.editor.previewFrame
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DeskSpaceToolsTest {
    private val saved = System.getProperty("am.data")
    private val shots = File("build/ui-shots/space-tools").also { it.mkdirs() }

    @After fun restore() { if (saved == null) System.clearProperty("am.data") else System.setProperty("am.data", saved) }

    private val project = """<scene title="Space" width="1080" height="1080" fps="30" totalTime="2000" bgcolor="#ff202020" depthOrder="true">
        <shape id="1" label="Card" startTime="0" endTime="2000" fillType="color" s=".rect"><transform><location value="500,420,60"/><tilt value="15,-30"/><rotation value="10"/></transform><fillColor value="#ff3080c0"/><property name="size" type="vec2" value="190,120"/></shape>
        <camera id="9" label="Camera" startTime="0" endTime="2000" type="perspective"><transform><location value="540,540,-935.3"/></transform><fov value="60"/></camera></scene>"""

    private fun stage(project: String = this.project, block: ComposeUiTest.(EditorState) -> Unit) {
        System.setProperty("am.data", File("build/space-tools").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        runSkikoComposeUiTest(size = Size(1500f, 950f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            runBlocking { app.openNow(app.store.create(Scene.parse(project))) }
            waitForIdle()
            val editor = app.editor!!
            runOnIdle { editor.selectedId = 1L; editor.toggleSpaceView() }
            settle(editor)
            block(editor)
        }
    }

    private fun ComposeUiTest.settle(editor: EditorState) = repeat(3) {
        waitForIdle()
        runBlocking { editor.engine.hitTest(-9999f, -9999f, 0) }
        javax.swing.SwingUtilities.invokeAndWait {}
        waitForIdle()
    }

    private fun ComposeUiTest.shoot(name: String) = ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", File(shots, "$name.png"))

    private fun EditorState.screen(at: FloatArray): Offset {
        val b = DeskPreviewBounds.bounds
        val (scale, dx, dy) = previewFrame(b.width, b.height, 0f, 1080f, 1080f, canvasZoom, canvasPan)
        return Offset(b.left + dx + at[0] * scale, b.top + dy + at[1] * scale)
    }

    private fun EditorState.length() = DeskPreviewBounds.bounds.let { b -> 84f / previewFrame(b.width, b.height, 0f, 1080f, 1080f, canvasZoom, canvasPan).first }

    @Test fun arrowsRingsHandlesAndTheFloor() = stage { editor ->
        waitUntil(timeoutMillis = 5000) { editor.gizmo(editor.length()) != null }
        shoot("move")
        for (axis in 0..2) {
            val before = editor.scene.standing(editor.selected!!, 0)
            val gizmo = editor.gizmo(editor.length())!!
            val tip = editor.screen(gizmo.tip(axis)!!)
            val way = tip - editor.screen(gizmo.middle!!)
            onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(tip); press(); repeat(6) { moveBy(way * 0.1f) }; release() }
            settle(editor)
            val now = editor.scene.standing(editor.selected!!, 0)
            for (i in 0..2) if (i == axis) assertTrue("axis $axis ${before[i]} ${now[i]}", abs(now[i] - before[i]) > 20f) else assertEquals("axis $axis part $i", before[i], now[i], 0.2f)
            runOnIdle { editor.undo() }
            settle(editor)
            assertEquals(before[axis], editor.scene.standing(editor.selected!!, 0)[axis], 0.01f)
        }
        runOnIdle { editor.spaceTool = SpaceTool.Turn }
        settle(editor)
        shoot("turn")
        val turns = editor.selected!!.let { it.tilt.toList() + it.rotation }
        val gizmo = editor.gizmo(editor.length())!!
        val ring = gizmo.ring(1).map { editor.screen(it) }
        val dots = runBlocking { editor.engine.layerQuad(1, 0, editor.spaceView) }!!.let { q -> List(4) { editor.screen(floatArrayOf(q[2 * it], q[2 * it + 1])) } }.let { c -> c + List(4) { (c[it] + c[(it + 1) % 4]) / 2f } }
        val busy = dots + (gizmo.ring(0) + gizmo.ring(2)).map { editor.screen(it) }
        val from = ring.indices.maxBy { i -> busy.minOf { (it - ring[i]).getDistance() } }
        onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(ring[from]); press(); for (k in 1..6) moveTo(ring[(from + k) % 48]); release() }
        settle(editor)
        assertTrue("$turns", editor.selected!!.let { it.tilt.toList() + it.rotation }.zip(turns).any { (a, b) -> abs(a - b) > 5f })
        runOnIdle { editor.spaceTool = SpaceTool.Size }
        settle(editor)
        shoot("size")
        onNodeWithContentDescription("Place on floor").performClick()
        waitUntil(timeoutMillis = 5000) { editor.scene.standing(editor.selected!!, 0)[1] > 600f }
        settle(editor)
        val at = editor.scene.standing(editor.selected!!, 0)
        shoot("floor")
        val low = listOf(90f, -90f).map { side ->
            runBlocking { editor.engine.layerBounds(1, 0, app.absentmotion.engine.SpaceView(side, 0f, 6f, at[0] - 540f, 540f, at[2])) }!![3]
        }
        for (y in low) assertEquals(540f, y, 0.3f)
        onNodeWithContentDescription("From camera").performClick()
        settle(editor)
        shoot("camera")
        assertEquals(0f, editor.spaceView!!.yaw, 0.01f)
    }

    @Test fun anUprightLayerStandsOnTheFloorToo() = stage(project.replace("15,-30", "0,0").replace("<rotation value=\"10\"/>", "")) { editor ->
        onNodeWithContentDescription("Place on floor").performClick()
        waitUntil(timeoutMillis = 5000) { editor.scene.standing(editor.selected!!, 0)[1] > 600f }
        settle(editor)
        assertEquals(1080f, editor.scene.standing(editor.selected!!, 0)[1] + 120f, 0.5f)
    }
}
