package app.absentmotion

import app.absentmotion.library.SavedCurve
import app.absentmotion.library.SavedCurves
import app.absentmotion.model.Easing
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.XmlNode
import app.absentmotion.ui.editor.panels.CurveChannels
import app.absentmotion.ui.editor.panels.channelKeys
import app.absentmotion.ui.editor.panels.channelScalarAt
import app.absentmotion.ui.editor.panels.channelSpeedSamples
import app.absentmotion.ui.editor.panels.withCurveKeyframeAdded
import app.absentmotion.ui.editor.panels.withCurveKeyframeMoved
import app.absentmotion.ui.editor.panels.withCurveSegmentEasing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CurveEditorTest {
    private fun keyframedLayer(): Layer {
        val node = XmlNode(
            "shape",
            linkedMapOf("id" to "1", "label" to "Box", "startTime" to "0", "endTime" to "2000", "s" to ".rect"),
            listOf(
                XmlNode(
                    "transform",
                    children = listOf(
                        XmlNode(
                            "location",
                            children = listOf(
                                XmlNode("kf", linkedMapOf("t" to "0.0", "v" to "0,100,0")),
                                XmlNode("kf", linkedMapOf("t" to "1.0", "v" to "200,100,0")),
                            ),
                        ),
                    ),
                ),
            ),
        )
        return Layer(node)
    }

    @Test
    fun savedCurvesRoundTrip() {
        val list = listOf(
            SavedCurve("Snappy", Easing("cubicBezier", listOf(0.2f, 0.9f, 0.2f, 1f)).toString()),
            SavedCurve("Overshoot", Easing("cubicBezier", listOf(0.3f, 1.35f, 0.7f, 1f)).toString()),
        )
        val encoded = SavedCurves.encode(list)
        val decoded = SavedCurves.decode(encoded)
        assertEquals(list, decoded)
        assertTrue(SavedCurves.decode(null).isEmpty())
    }

    @Test
    fun valueAndSpeedCurvesSampleLocationChannels() {
        val layer = keyframedLayer()
        val chX = CurveChannels[0]
        val chY = CurveChannels[1]
        assertEquals(0f, layer.channelScalarAt(chX, 0f), 0.1f)
        assertEquals(100f, layer.channelScalarAt(chX, 0.5f), 0.5f)
        assertEquals(200f, layer.channelScalarAt(chX, 1f), 0.1f)
        assertEquals(100f, layer.channelScalarAt(chY, 0.5f), 0.1f)

        val speeds = layer.channelSpeedSamples(chX, 41)
        assertTrue(speeds[20] in 90f..110f)
    }

    @Test
    fun movingKeyframeOnOneAxisPreservesOtherAxes() {
        val layer = keyframedLayer()
        val chX = CurveChannels[0]
        val chY = CurveChannels[1]
        val moved = layer.withCurveKeyframeMoved(chX, 1, 0.8f, 350f)
        val keysX = moved.channelKeys(chX)
        val keysY = moved.channelKeys(chY)
        assertEquals(2, keysX.size)
        assertEquals(0.8f, keysX[1].first, 1e-3f)
        assertEquals(350f, keysX[1].second, 0.1f)
        assertEquals(100f, keysY[1].second, 0.1f)
    }

    @Test
    fun segmentEasingAndAddingKeyframeWorkOnCurveChannel() {
        val layer = keyframedLayer()
        val chX = CurveChannels[0]
        val curved = layer.withCurveSegmentEasing(chX, 1, Easing("cubicBezier", listOf(0.1f, 0.9f, 0.2f, 1f)))
        assertTrue(curved.channelScalarAt(chX, 0.5f) > 120f)

        val withMid = curved.at(1000, 30).withCurveKeyframeAdded(chX)
        assertEquals(3, withMid.channelKeys(chX).size)
        assertEquals(PropRef.Location, chX.ref)
    }
}
