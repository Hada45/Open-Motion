package app.absentmotion.effects

import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.feedbackStep
import app.absentmotion.model.feedbackTrail
import app.absentmotion.model.trailBudgetMb
import app.absentmotion.model.videoTimeUs
import app.absentmotion.shapeLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FeedbackTrailTest {
    private val scene = Scene.parse("""<scene width="100" height="100" fps="30" totalTime="12000"/>""")

    private fun property(name: String, value: String) =
        XmlNode("property", mapOf("name" to name, "type" to if (value == "true" || value == "false") "bool" else "float", "value" to value))

    private fun layer(vararg params: Pair<String, String>, hidden: Boolean = false, fill: String = "fillVideo", attrs: Map<String, String> = emptyMap(), effect: String = "absent.videofeedback") =
        shapeLayer(id = 3, start = 1000, end = 12000, attrs = mapOf("fillType" to "media", fill to "file:///v.mp4", "inTime" to "0", "outTime" to "20000") + attrs,
            children = listOf(XmlNode("effect", mapOf("id" to effect, "hidden" to "$hidden"), params.map { (name, value) -> property(name, value) })))

    @Test fun timeSliceKeepsOneFrameForEverySliceAfterTheFirst() {
        assertEquals(listOf(2900, 2800, 2700), layer("slices" to "4", "frames" to "-3", effect = "absent.timeslice").feedbackTrail(3000.0, scene))
        assertEquals(listOf(3100, 3200), layer("slices" to "3", "frames" to "3", effect = "absent.timeslice").feedbackTrail(3000.0, scene))
        assertEquals(listOf(1000, 1000), layer("slices" to "3", "frames" to "-6", effect = "absent.timeslice").feedbackTrail(1050.0, scene))
        assertEquals(listOf(2967, 2933, 2900, 2867, 2833, 2800), layer("slices" to "4", "frames" to "-2", effect = "absent.timeslice").feedbackTrail(3000.0, scene, inOrder = true))
        assertEquals(listOf(2933, 2867, 2800), layer("slices" to "4", "frames" to "-2", effect = "absent.timeslice").feedbackTrail(3000.0, scene))
        assertNull(layer("slices" to "4", "frames" to "0", effect = "absent.timeslice").feedbackTrail(3000.0, scene))
        assertEquals(listOf(2900, 2900, 2900), layer("slices" to "3", "frames" to "0", "offset" to "-3", effect = "absent.timeslice").feedbackTrail(3000.0, scene, inOrder = true))
        assertEquals(listOf(3100, 3033, 2967), layer("slices" to "3", "frames" to "-2", "offset" to "3", effect = "absent.timeslice").feedbackTrail(3000.0, scene))
        assertNull(layer("slices" to "1", "frames" to "-2", effect = "absent.timeslice").feedbackTrail(3000.0, scene))
        assertNull(layer("slices" to "4", "frames" to "-2", hidden = true, effect = "absent.timeslice").feedbackTrail(3000.0, scene))
        assertEquals(1f, layer("slices" to "4", "frames" to "-2", effect = "absent.timeslice").feedbackStep(3000.0, scene), 0f)
    }

    @Test fun onlyAVideoLayerWithFrameByFrameOnKeepsATrail() {
        assertNull(layer("trails" to "false").feedbackTrail(3000.0, scene))
        assertNull(layer().feedbackTrail(3000.0, scene))
        assertNull(layer("trails" to "true", hidden = true).feedbackTrail(3000.0, scene))
        assertNull(layer("trails" to "true", fill = "fillImage").feedbackTrail(3000.0, scene))
        assertEquals(24, layer("trails" to "true").feedbackTrail(3000.0, scene)!!.size)
    }

    @Test fun eachCopyIsOneProjectFrameEarlier() {
        val trail = layer("trails" to "true", "copies" to "5").feedbackTrail(scene.frameStart(100).toDouble(), scene)!!
        assertEquals((99 downTo 95).map { scene.frameStart(it) }, trail)
    }

    @Test fun delaySpacesTheCopiesInSeconds() {
        assertEquals(listOf(2750, 2500, 2250), layer("trails" to "true", "copies" to "3", "delay" to "0.25").feedbackTrail(3000.0, scene))
    }

    @Test fun copiesBeforeTheLayerStartShowItsFirstFrame() {
        val trail = layer("trails" to "true", "copies" to "4").feedbackTrail(scene.frameStart(32).toDouble(), scene)!!
        assertEquals(listOf(scene.frameStart(31), 1000, 1000, 1000), trail)
    }

    @Test fun fadedOutCopiesAreNotAskedFor() {
        assertEquals(7, layer("trails" to "true", "copies" to "64", "fade" to "0.5").feedbackTrail(6000.0, scene)!!.size)
        assertNull(layer("trails" to "true", "fade" to "0").feedbackTrail(6000.0, scene))
    }

    @Test fun mediaTimesFollowTheLayersOwnTiming() {
        val plain = layer("trails" to "true", "copies" to "2")
        val trimmed = layer("trails" to "true", "copies" to "2", attrs = mapOf("inTime" to "4000"))
        val at = scene.frameStart(90)
        val a = plain.feedbackTrail(at.toDouble(), scene)!!.map { plain.videoTimeUs(it, scene) }
        val b = trimmed.feedbackTrail(at.toDouble(), scene)!!.map { trimmed.videoTimeUs(it, scene) }
        assertEquals(listOf(plain.videoTimeUs(scene.frameStart(89), scene), plain.videoTimeUs(scene.frameStart(88), scene)), a)
        assertEquals(a.map { it + 4_000_000 }, b)
        assertEquals(33_333.0, (a[0] - a[1]).toDouble(), 1000.0)
    }

    @Test fun eachCopyShrinksByTheZoomAndTheLayersOwnScale() {
        assertEquals(0.85f, layer("trails" to "true").feedbackStep(3000.0, scene), 1e-4f)
        assertEquals(0.5f, layer("trails" to "true", "zoom" to "0.5").feedbackStep(3000.0, scene), 1e-4f)
        val scaled = shapeLayer(id = 3, start = 1000, end = 12000, children = listOf(
            XmlNode("transform", children = listOf(XmlNode("scale", mapOf("value" to "2,0.5")))),
            XmlNode("effect", mapOf("id" to "absent.videofeedback"), listOf(property("zoom", "0.5")))))
        assertEquals(1f, scaled.feedbackStep(3000.0, scene), 1e-4f)
        assertEquals(0.5f, scaled.copy(node = scaled.node.copy(children = scaled.node.children.map {
            if (it.name == "effect") it.copy(children = it.children + property("useLayerTransform", "false")) else it
        })).feedbackStep(3000.0, scene), 1e-4f)
    }

    @Test fun weakDevicesKeepTheSmallTrailBudget() {
        assertEquals(24, trailBudgetMb(3700, lowRam = false, memoryClassMb = 256, compatible = false))
        assertEquals(24, trailBudgetMb(16000, lowRam = true, memoryClassMb = 512, compatible = false))
        assertEquals(24, trailBudgetMb(16000, lowRam = false, memoryClassMb = 512, compatible = true))
        assertEquals(24, trailBudgetMb(7600, lowRam = false, memoryClassMb = 192, compatible = false))
        assertEquals(48, trailBudgetMb(7600, lowRam = false, memoryClassMb = 256, compatible = false))
        assertEquals(64, trailBudgetMb(11500, lowRam = false, memoryClassMb = 512, compatible = false))
    }
}
