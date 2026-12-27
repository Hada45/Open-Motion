package app.absentmotion.model

import app.absentmotion.media.ptsAt
import app.absentmotion.ui.editor.TimelineMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlightShownFramesTest {
    private fun scene(fps: Int, vararg clips: Layer) =
        Scene.parse("""<scene width="100" height="100" fps="$fps" alightImport="true"/>""").let { Scene(it.node.copy(children = clips.map { c -> c.node })) }

    private fun clip(id: Long, start: Int, end: Int) = Layer(XmlNode("shape", linkedMapOf("id" to "$id", "startTime" to "$start", "endTime" to "$end")))

    private fun engineShows(fps: Int, frame: Int, start: Int, end: Int): Boolean = (frame * 1000L / fps).let { it >= start && it < end }

    @Test fun aClipIsShownFromTheFirstFrameAtItsStartToTheLastFrameBeforeItsEnd() {
        val a = clip(1, 0, 83)
        val b = clip(2, 500, 700)
        val s = scene(30, a, b)
        assertEquals(2, s.lastShownFrame(83))
        assertTrue(3 in TimelineMath.snapTargets(s, b.id, 0))
        val moved = s.movedClip(b, TimelineMath.movedStart(s, b, 3))
        assertEquals(3, s.firstShownFrame(moved.startTime))
        for (frame in 0..5) assertTrue("frame $frame is empty", engineShows(30, frame, a.startTime, a.endTime) || engineShows(30, frame, moved.startTime, moved.endTime))
        assertEquals(701, scene(60).firstShownFrame(11667))
        assertEquals(34, scene(60).firstShownFrame(555))
    }

    @Test fun aClipRightBehindAnotherLeavesNoEmptyFrame() {
        val a = clip(1, 0, 333)
        val b = clip(2, 334, 800)
        assertEquals(19, scene(60, a, b).lastShownFrame(333))
        assertEquals(20, scene(60, a, b).firstShownFrame(334))
        assertEquals(21, scene(60, b).firstShownFrame(334))
    }

    @Test fun videosShowTheLastPictureAtTheExactFrameTimeLikeAlight() {
        fun shown(attrs: String, frame: Int, start: Int = 0, inTime: Int = 0, speed: Double = 1.0, sourceFps: Double = 60.0): Int {
            val scene = Scene.parse("""<scene width="100" height="100" fps="60" $attrs/>""")
            val layer = Layer(XmlNode("shape", linkedMapOf("id" to "1", "startTime" to "$start", "endTime" to "20000", "fillType" to "media",
                "fillVideo" to "file:/v.mp4", "inTime" to "$inTime", "outTime" to "20000", "speed" to "$speed")))
            val stamps = LongArray(1200) { (it * 1_000_000L / sourceFps).toLong() }
            return stamps.indexOf(stamps.ptsAt(layer.videoTimeUs(scene.frameStart(frame), scene)))
        }
        val alight = "alightImport=\"true\""
        for (frame in 0..300) assertEquals(frame, shown(alight, frame))
        for (frame in 0..300) assertEquals(frame / 2, shown(alight, frame, sourceFps = 30.0))
        assertEquals(1, shown(alight, 2, speed = 0.75))
        assertEquals(2, shown("", 2, speed = 0.9))
        assertEquals(1, shown(alight, 2, speed = 0.9))
        assertEquals(293, shown(alight, 680, start = 11333, inTime = 4891, speed = 1.1264108, sourceFps = 180843894 / 3015625.0))
    }

    @Test fun shownFramesMatchTheEngineForEveryMillisecond() {
        for (fps in listOf(9, 11, 24, 25, 30, 60)) {
            for (ms in 0..3000) {
                val frames = 0..(ms * fps / 1000 + 2)
                assertEquals("fps $fps start $ms", frames.first { engineShows(fps, it, ms, Int.MAX_VALUE) }, scene(fps).firstShownFrame(ms))
                assertEquals("fps $fps end $ms", frames.lastOrNull { engineShows(fps, it, Int.MIN_VALUE, ms) } ?: -1, scene(fps).lastShownFrame(ms))
            }
        }
    }
}
