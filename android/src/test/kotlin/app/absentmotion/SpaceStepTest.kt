package app.absentmotion

import app.absentmotion.editor.place
import app.absentmotion.editor.standing
import app.absentmotion.editor.steppedInSpace
import app.absentmotion.editor.steppedTogether
import app.absentmotion.engine.SpaceEye
import app.absentmotion.engine.SpaceView
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.orbitPlace
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SpaceStepTest {
    private fun scene(layers: String) = Scene.parse("""<scene width="1080" height="1080" fps="30" totalTime="2000">$layers</scene>""")

    private fun shape(id: Int, transform: String, attrs: String = "") =
        """<shape id="$id" startTime="0" endTime="2000" s=".rect" $attrs><transform>$transform</transform></shape>"""

    private val around = SpaceView(-140f, -35f, 2.2f, 120f, -60f, 300f)

    @Test fun whatIsHeldStaysUnderThePointer() {
        for (view in listOf(SpaceView(), around)) {
            val eye = SpaceEye(view, 1080, 1080)
            val at = floatArrayOf(400f, 600f, 120f)
            val from = eye.seen(at)!!
            val step = eye.step(at, from[0], from[1], from[0] + 80f, from[1] - 50f)!!
            assertArrayEquals("$view", floatArrayOf(from[0] + 80f, from[1] - 50f), eye.seen(FloatArray(3) { at[it] + step[it] }), 0.05f)
        }
    }

    @Test fun frontTopAndSideMoveAlongTwoDirectionsOnly() {
        val at = floatArrayOf(400f, 600f, 120f)
        fun step(view: SpaceView) = SpaceEye(view, 1080, 1080).step(at, 500f, 500f, 560f, 540f)!!
        val front = step(SpaceView(0f, 0f))
        assertTrue(front[0] > 60f && front[1] > 40f && at[2] + front[2] == at[2])
        val top = step(SpaceView(0f, 84f, 1.85f))
        assertTrue(top[0] > 60f && at[1] + top[1] == at[1] && top[2] < -40f)
        val side = step(SpaceView(90f, 0f))
        assertTrue(at[0] + side[0] == at[0] && side[1] > 40f && side[2] > 60f)
    }

    @Test fun aChildOfATurnedTiltedAndScaledNullMovesByTheSameStepInTheWorld() {
        val s = scene("""<nullobj id="3" startTime="0" endTime="2000"><transform><location value="600,700,100"/><tilt value="20,30"/><rotation value="25"/><scale value="2,3"/></transform></nullobj>""" + shape(4, """<location value="60,-40,30"/>""", """parent="3""""))
        val before = s.standing(s.layer(4)!!, 0)
        val moved = s.update(4) { s.steppedInSpace(it, 0, floatArrayOf(35f, -20f, 50f)) }
        assertArrayEquals(floatArrayOf(before[0] + 35f, before[1] - 20f, before[2] + 50f), moved.standing(moved.layer(4)!!, 0), 0.02f)
    }

    @Test fun severalLayersMoveWithAllTheirKeyframesAndGrowAroundTheirMiddle() {
        val s = scene(shape(1, """<location><kf t="0" v="100,200,0"/><kf t="1" v="300,200,40"/></location>""") + shape(2, """<location value="500,200,100"/>"""))
        val moved = s.steppedTogether(setOf(1L, 2L), 0, floatArrayOf(300f, 200f, 50f), 1f, floatArrayOf(10f, 20f, -30f))
        assertEquals(listOf("110.000000,220.000000,-30.000000", "310.000000,220.000000,10.000000"), moved.layer(1)!!.keyframes(PropRef.Location).map { it.v })
        val grown = s.steppedTogether(setOf(1L, 2L), 0, floatArrayOf(300f, 200f, 50f), 2f, FloatArray(3))
        assertArrayEquals(floatArrayOf(-100f, 200f, -50f), grown.standing(grown.layer(1)!!, 0), 0.01f)
        assertArrayEquals(floatArrayOf(700f, 200f, 150f), grown.standing(grown.layer(2)!!, 0), 0.01f)
        assertEquals(2f, grown.layer(2)!!.scale[0], 1e-4f)
    }

    @Test fun anOrbitingCameraKeepsItsDistanceAndTurnsByTheShortWay() {
        val s = scene("""<camera id="9" startTime="0" endTime="2000" lookAt="1"><orbit><place value="365,10,900"/></orbit></camera>""" + shape(1, """<location value="540,540,0"/>"""))
        val before = s.place(s.layer(9)!!, 0)
        val moved = s.update(9) { s.steppedInSpace(it, 0, floatArrayOf(40f, -30f, 0f)) }
        val place = moved.layer(9)!!.orbitPlace
        assertEquals(900f, place[2], 0.01f)
        assertTrue("${place.toList()}", abs(place[0] - 365f) in 1f..10f && place[1] in 10.5f..15f)
        val after = moved.place(moved.layer(9)!!, 0)
        assertTrue(after.x > before.x + 20f && after.y < before.y - 15f)
    }
}
