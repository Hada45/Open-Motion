package app.absentmotion.ui.editor

import androidx.compose.ui.geometry.Offset
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.keyframes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionPathTest {
    @Test fun returnsNullWhenFewerThanTwoLocationKeyframes() {
        val scene = Scene.parse(
            """<scene title="T" width="1080" height="1920" fps="60" totalTime="2000">
                <shape id="1" startTime="0" endTime="1000" s=".rect">
                    <transform><location value="100,200,0"/></transform>
                </shape>
                <shape id="2" startTime="0" endTime="1000" s=".rect">
                    <transform><location><kf t="0.0" v="100,200,0"/></location></transform>
                </shape>
            </scene>""",
        )
        assertNull(motionPathData(scene, scene.layers[0], 0))
        assertNull(motionPathData(scene, scene.layers[1], 0))
    }

    @Test fun samplesSmoothPathForMultipleKeyframesWithEasing() {
        val scene = Scene.parse(
            """<scene title="T" width="1080" height="1920" fps="60" totalTime="2000">
                <shape id="1" startTime="0" endTime="1000" s=".rect">
                    <transform>
                        <location>
                            <kf t="0.000000" v="100,200,0"/>
                            <kf t="1.000000" v="500,600,0" e="cubicBezier 0.42 0.0 0.58 1.0"/>
                        </location>
                    </transform>
                </shape>
            </scene>""",
        )
        val data = motionPathData(scene, scene.layers[0], 0, samples = 16)
        assertNotNull(data)
        val (curve, points) = data!!
        assertEquals(17, curve.size)
        assertEquals(2, points.size)
        assertEquals(Offset(100f, 200f), points[0].canvas)
        assertEquals(Offset(500f, 600f), points[1].canvas)
        assertTrue(points[0].active)
        assertTrue(!points[1].active)
        // Midpoint should lie strictly between start and end
        val mid = curve[8]
        assertTrue(mid.x > 100f && mid.x < 500f)
        assertTrue(mid.y > 200f && mid.y < 600f)
    }

    @Test fun movingKeyframePreservesTimeZAndEasing() {
        val scene = Scene.parse(
            """<scene title="T" width="1080" height="1920" fps="60" totalTime="2000">
                <shape id="1" startTime="0" endTime="1000" s=".rect">
                    <transform>
                        <location>
                            <kf t="0.000000" v="100,200,-10"/>
                            <kf t="0.500000" v="300,400,-10" e="cubicBezier 0.42 0.0 0.58 1.0"/>
                        </location>
                    </transform>
                </shape>
            </scene>""",
        )
        val updated = moveLocationKeyframe(scene.layers[0], 1, 25f, -15f)
        val keys = updated.element(PropRef.Location)!!.keyframes
        assertEquals(2, keys.size)
        assertEquals("100,200,-10", keys[0].v)
        assertEquals(0.5f, keys[1].t, 1e-5f)
        assertEquals("cubicBezier 0.42 0.0 0.58 1.0", keys[1].e)
        val nums = keys[1].v.split(',').map { it.toFloat() }
        assertEquals(325f, nums[0], 0.01f)
        assertEquals(385f, nums[1], 0.01f)
        assertEquals(-10f, nums[2], 0.01f)
    }

    @Test fun samplesAndMovesSplitLocationKeyframes() {
        val scene = Scene.parse(
            """<scene title="T" width="1080" height="1920" fps="60" totalTime="2000">
                <shape id="1" startTime="0" endTime="1000" s=".rect">
                    <transform>
                        <locationX>
                            <kf t="0.000000" v="100"/>
                            <kf t="1.000000" v="500" e="cubicBezier 0.42 0.0 0.58 1.0"/>
                        </locationX>
                        <locationY>
                            <kf t="0.000000" v="200"/>
                            <kf t="0.500000" v="600"/>
                        </locationY>
                    </transform>
                </shape>
            </scene>""",
        )
        val layer = scene.layers[0]
        assertTrue(layer.hasSplitLocation)
        val data = motionPathData(scene, layer, 500, samples = 16)
        assertNotNull(data)
        val (_, points) = data!!
        assertEquals(3, points.size)
        assertEquals(0.0f, points[0].t, 1e-4f)
        assertEquals(0.5f, points[1].t, 1e-4f)
        assertEquals(1.0f, points[2].t, 1e-4f)
        assertTrue(points[1].active)

        val moved = moveLocationKeyframe(layer, 2, 30f, -20f, atT = 1.0f)
        assertTrue(moved.hasSplitLocation)
        val xKeys = moved.element(PropRef.LocationX)!!.keyframes
        assertEquals(2, xKeys.size)
        assertEquals("cubicBezier 0.42 0.0 0.58 1.0", xKeys[1].e)
        assertEquals(530f, xKeys[1].v.toFloat(), 0.01f)
        val yKeys = moved.element(PropRef.LocationY)!!.keyframes
        assertEquals(3, yKeys.size)
        assertEquals(580f, yKeys.last().v.toFloat(), 0.01f)
    }
}
