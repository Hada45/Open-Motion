package app.absentmotion.pc

import app.absentmotion.editor.SpaceGizmo
import app.absentmotion.editor.SpaceTool
import app.absentmotion.editor.axesOf
import app.absentmotion.editor.draggedAlong
import app.absentmotion.editor.draggedAround
import app.absentmotion.editor.draggedWide
import app.absentmotion.editor.fromCamera
import app.absentmotion.editor.standing
import app.absentmotion.engine.SpaceEye
import app.absentmotion.engine.SpaceView
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskSpaceGizmoTest {
    private fun scene(more: String = "", at: String = "540,540,0", other: String = "", attrs: String = "") = Scene.parse(
        """<scene title="S" width="1080" height="1080" fps="30" totalTime="2000" bgcolor="#ff202020" depthOrder="true">$other<shape id="1" label="L" startTime="0" endTime="2000" fillType="color" s=".rect" $attrs><transform><location value="$at"/>$more</transform><fillColor value="#ff3080c0"/><property name="size" type="vec2" value="100,60"/></shape></scene>""")

    private fun gizmo(scene: Scene, layer: Layer, view: SpaceView, tool: SpaceTool): SpaceGizmo {
        val eye = SpaceEye(view, 1080, 1080)
        val at = scene.standing(layer, 0)
        return SpaceGizmo(eye, at, 120f / eye.scaleAt(at), tool, scene.axesOf(layer, 0))
    }

    @Test fun anArrowMovesTheLayerOnlyAlongItsAxis() {
        for (parent in listOf("", """<nullobj id="5" startTime="0" endTime="2000"><transform><location value="200,100,40"/><rotation value="30"/><tilt value="25,40"/><scale value="2,1.5"/></transform></nullobj>""")) {
            val scene = scene(other = parent, attrs = if (parent.isEmpty()) "" else """parent="5"""")
            val layer = scene.layer(1)!!
            val from = scene.standing(layer, 0)
            val gizmo = gizmo(scene, layer, SpaceView(), SpaceTool.Move)
            for (axis in 0..2) {
                val tip = gizmo.tip(axis)!!
                assertEquals(axis, gizmo.grab(tip[0] + 3, tip[1] - 3, 20f))
                val middle = gizmo.middle!!
                val to = floatArrayOf(tip[0] + (tip[0] - middle[0]) * 0.8f, tip[1] + (tip[1] - middle[1]) * 0.8f)
                val by = gizmo.moved(axis, tip[0], tip[1], to[0], to[1])!!
                assertTrue("$axis $by", by > 30)
                val (moved, value) = scene.draggedAlong(layer, 0, axis, by, false)
                val now = scene.update(1) { moved }.let { it.standing(it.layer(1)!!, 0) }
                for (i in 0..2) assertEquals("axis $axis part $i", if (i == axis) value else from[i], now[i], 0.05f)
                assertTrue(abs(now[axis] - from[axis]) > 30)
                val snapped = scene.draggedAlong(layer, 0, axis, by, true).second
                assertEquals(0f, abs(snapped / 10f - Math.round(snapped / 10f)), 1e-4f)
            }
        }
    }

    private fun turn(a: List<FloatArray>, axis: Int, degrees: Double): List<FloatArray> {
        val c = Math.cos(Math.toRadians(degrees)).toFloat()
        val s = Math.sin(Math.toRadians(degrees)).toFloat()
        val (p, q) = listOf(1 to 2, 2 to 0, 0 to 1)[axis]
        return a.map { v -> v.copyOf().also { it[p] = c * v[p] - s * v[q]; it[q] = s * v[p] + c * v[q] } }
    }

    @Test fun aRingTurnsTheLayerAroundTheAxisOfTheWorld() {
        for (start in listOf("", """<tilt value="20,-35"/><rotation value="15"/>""", """<tilt value="0,90"/>""", """<tilt value="-70,160"/><rotation value="200"/>""")) {
            val scene = scene(start)
            val layer = scene.layer(1)!!
            for (axis in 0..2) for (degrees in listOf(10f, -40f, 75f)) {
                val (turned, value) = scene.draggedAround(layer, 0, axis, degrees, false)
                assertEquals(degrees, value, 0f)
                val sign = if (axis == 0) 1 else -1
                val want = turn(scene.axesOf(layer, 0), axis, (degrees * sign).toDouble())
                val now = scene.axesOf(turned, 0)
                for (i in 0..2) assertArrayEquals("$start axis $axis by $degrees", want[i], now[i], 2e-3f)
            }
            assertEquals(45f, scene.draggedAround(layer, 0, 1, 41f, true).second, 0f)
        }
        val small = scene("""<tilt value="0,85"/>""").let { s -> s.draggedAround(s.layer(1)!!, 0, 1, -10f, false).first }
        assertTrue("${small.tilt.toList()}", abs(abs(small.tilt[1]) - 85f) < 10.1f || abs(small.tilt[1]) > 85f)
    }

    @Test fun draggingARingFollowsTheFinger() {
        val scene = scene()
        val layer = scene.layer(1)!!
        for (view in listOf(SpaceView(), SpaceView(0f, 0f), SpaceView(90f, 0f), SpaceView(0f, 84f, 1.85f))) {
            val gizmo = gizmo(scene, layer, view, SpaceTool.Turn)
            for (axis in 0..2) {
                val ring = gizmo.ring(axis)
                val from = ring[6]
                assertTrue(gizmo.grab(from[0], from[1], 20f) >= 0)
                val by = gizmo.turned(axis, from[0], from[1], ring[9][0], ring[9][1])
                assertNotNull("$view $axis", by)
                assertTrue("$view $axis $by", abs(by!!) in 4f..60f)
            }
        }
    }

    @Test fun aHandleStretchesOneSide() {
        val scene = scene("""<tilt value="10,-20"/><rotation value="25"/><scale value="1.2,0.8"/>""")
        val layer = scene.layer(1)!!
        val gizmo = gizmo(scene, layer, SpaceView(), SpaceTool.Size)
        for (axis in 0..1) {
            val tip = gizmo.tip(axis)!!
            val middle = gizmo.middle!!
            val factor = gizmo.sized(axis, tip[0], tip[1], tip[0] * 2 - middle[0], tip[1] * 2 - middle[1])!!
            assertTrue("$factor", factor in 1.5f..2.6f)
            val (wide, value) = layer.draggedWide(axis, factor, false)
            assertEquals(value, wide.scale[axis], 1e-3f)
            assertEquals(layer.scale[1 - axis], wide.scale[1 - axis], 1e-3f)
        }
    }

    @Test fun theViewFromTheCameraStandsWhereTheCameraStands() {
        val scene = scene(other = """<camera id="9" label="Camera" startTime="0" endTime="2000" type="perspective"><transform><location value="300,200,-700"/><tilt value="12,-25"/></transform><fov value="60"/></camera>""")
        val camera = scene.layer(9)!!
        val view = scene.fromCamera(camera, 0)
        val eye = SpaceEye(view, 1080, 1080)
        val ahead = scene.axesOf(camera, 0)[2]
        val at = scene.standing(camera, 0)
        val seen = eye.seen(FloatArray(3) { at[it] + ahead[it] * 500f })!!
        assertEquals(540f, seen[0], 0.5f)
        assertEquals(540f, seen[1], 0.5f)
        assertEquals(935.3f / 500f, eye.scaleAt(FloatArray(3) { at[it] + ahead[it] * 500f }), 0.01f)
    }
}
