package app.absentmotion.ai

import app.absentmotion.export.FrameInterpolation
import app.absentmotion.export.Smoothing
import app.absentmotion.model.Keyframe
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.SpeedRamp
import app.absentmotion.model.XmlNode
import app.absentmotion.model.curve
import app.absentmotion.model.flatCurve
import app.absentmotion.model.moved
import app.absentmotion.model.shapedByCurve
import app.absentmotion.model.withKeyframes
import app.absentmotion.model.withNormalSpeed
import app.absentmotion.model.withSpeedAt
import app.absentmotion.model.withSpeedCurve
import app.absentmotion.model.withSpeedKeyframeToggled
import app.absentmotion.model.withSplit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmoothCurveTest {
    private val media = MediaDeclaration(XmlNode("media", linkedMapOf("uri" to "raw.mp4", "width" to "1920", "height" to "1080", "fps" to "30.00", "duration" to "4000000", "orientation" to "0")))

    private fun clip(speed: String) = Layer(XmlNode("shape", linkedMapOf("id" to "1", "startTime" to "0", "endTime" to "4000",
        "fillType" to "media", "fillVideo" to "raw.mp4", "inTime" to "0", "outTime" to "4000", "speed" to speed)))

    @Test fun aSpeedCurveComesBackAfterSmoothSlowmoAndSmoothStartsFromTheOriginalClip() {
        val curved = clip("1").copy(node = clip("1").node.with("speed", null)).withSpeedCurve(SpeedRamp.Montage.curve)
        val keyed = clip("1").copy(node = clip("1").node.withChild("timeRemap", XmlNode("timeRemap").withKeyframes(listOf(Keyframe(0f, "0"), Keyframe(0.5f, "3"), Keyframe(1f, "1")))))
        for (base in listOf(curved, keyed)) {
            val outMs = 9000
            val slow = base.withSlowmo("slow.mp4", "raw.mp4", SlowmoOptions(), media, base, outMs)
            assertEquals("slow.mp4", slow.mediaFill!!.uri)
            assertNull(slow.node.child("speedMap"))
            assertNull(slow.node.child("timeRemap"))
            val back = slow.withoutAiMark(AiKind.Smooth)
            for (name in listOf("speedMap", "timeRemap")) assertEquals(base.node.child(name)?.toXml(), back.node.child(name)?.toXml())
            for (name in listOf("endTime", "inTime", "outTime", "fillVideo", "speed")) assertEquals(name, base.node[name], back.node[name])
            val source = slow.smoothSource(slow.aiMarks.single())
            assertEquals(base.endTime, source.endTime)
            assertEquals(base.node.child("speedMap")?.toXml(), source.node.child("speedMap")?.toXml())
            val scene = Scene.create("t", 1080, 1920, 30, 0).withMedia(media).add(slow)
            assertNull(scene.smoothChange(slow))
            val longer = scene.trimmedClip(slow, 0, slow.endTime + 2000)
            assertEquals("slow.mp4", longer.mediaFill!!.uri)
            val smooth = source.withSmoothed("smooth.mp4", "raw.mp4", Smoothing(FrameInterpolation.Flow).option, media, source)
            assertFalse(smooth.aiMarks.single().slowmo)
            assertEquals(base.node.child("speedMap")?.toXml(), smooth.withoutAiMark(AiKind.Smooth).node.child("speedMap")?.toXml())
        }
    }

    @Test fun aCutOrMovedSlowmoClipGoesBackToItsOwnPart() {
        for (base in listOf(clip("1"), clip("2").copy(node = clip("2").node.with("endTime", "2000")))) {
            val length = base.endTime
            val slow = base.withSlowmo("slow.mp4", "raw.mp4", SlowmoOptions(), media, base, 8000)
            val scene = Scene.create("t", 1080, 1920, 30, 0).withMedia(media).add(slow)
            val halves = scene.withSplit(slow, 60, 2)!!.layers.sortedBy { it.startTime }.map { it.movedTo(it.startTime + 5000) }
            val back = halves.map { it.withoutAiMark(AiKind.Smooth) }
            assertEquals(listOf(5000, 7000), back.map { it.startTime })
            assertEquals(length / 4f, (back[0].endTime - back[0].startTime).toFloat(), 2f)
            assertEquals(length * 3 / 4f, (back[1].endTime - back[1].startTime).toFloat(), 2f)
            assertEquals(1000f, back[0].mediaFill!!.outTime.toFloat(), 2f)
            assertEquals(1000f, back[1].mediaFill!!.inTime.toFloat(), 2f)
            assertEquals(4000, back[1].mediaFill!!.outTime)
            assertEquals(3000.0, halves[1].smoothSource(halves[1].aiMarks.single()).matteSeconds(media) * 1000, 2.0)
            val moved = slow.movedTo(5000).withoutAiMark(AiKind.Smooth)
            assertEquals(5000 to 5000 + length, moved.startTime to moved.endTime)
        }
    }

    @Test fun onlyAClipShapedWithTheCurveOpensOnTheCurveTab() {
        val plain = clip("1").copy(node = clip("1").node.with("speed", null))
        assertFalse(plain.shapedByCurve)
        assertFalse(plain.withNormalSpeed(2f).shapedByCurve)
        for (ramp in SpeedRamp.entries) assertTrue(plain.withSpeedCurve(ramp.curve).shapedByCurve)
        assertTrue(plain.withSpeedCurve(flatCurve(1f).moved(2, 0.4f, 3f)).shapedByCurve)
        val keyed = plain.withSpeedKeyframeToggled(0, 30).withSpeedKeyframeToggled(2000, 30).withSpeedAt(2000, 30, 3f)
        assertFalse(keyed.shapedByCurve)
    }
}
