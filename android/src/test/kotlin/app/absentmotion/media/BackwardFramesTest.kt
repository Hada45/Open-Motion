package app.absentmotion.media

import org.junit.Assert.assertEquals
import org.junit.Test

class BackwardFramesTest {
    private val stamps = LongArray(90) { it * 33_333L }

    private fun kept(wanted: Long, count: Int) = stamps.filter { it >= stamps.keptFrom(wanted, count) && it < wanted }

    @Test fun stepsBackKeepTheFramesJustBeforeTheTarget() {
        assertEquals((52 until 60).map { stamps[it] }, kept(stamps[60], 8))
        assertEquals((0 until 3).map { stamps[it] }, kept(stamps[3], 8))
        assertEquals(emptyList<Long>(), kept(stamps[0], 8))
        assertEquals(listOf(stamps[87], stamps[88]), kept(stamps[89], 2))
    }

    @Test fun aTimeBetweenFramesKeepsTheFramesBeforeIt() {
        assertEquals((52 until 60).map { stamps[it] }, kept(stamps[59] + 10_000, 8))
    }

    @Test fun bigFramesKeepFewerFrames() {
        assertEquals(8, framesBehind(960, 540))
        assertEquals(8, framesBehind(1920, 1080))
        assertEquals(2, framesBehind(3840, 2160))
        assertEquals(2, framesBehind(7680, 4320))
        assertEquals(8, framesBehind(0, 0))
        assertEquals(5, framesBehind(1920, 1080, share = 2))
        assertEquals(2, framesBehind(1920, 1080, share = 8))
    }
}
