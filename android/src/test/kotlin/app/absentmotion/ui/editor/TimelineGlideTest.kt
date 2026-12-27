package app.absentmotion.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineGlideTest {
    @Test fun theKeptStripAlwaysCoversTheViewAtTheRightPlace() {
        val random = java.util.Random(3)
        repeat(20_000) {
            val width = 300 + random.nextInt(2300)
            val scale = (0.01f + random.nextFloat() * 3f)
            val time = TimeScale(random.nextFloat() * 600_000f, (width - 2) / 2f, scale)
            val page = TimelineMath.glidePage(time, width)
            val shift = time.x(page.nowMs) - page.originX
            assertTrue("$width $time $page", shift <= 2f && shift + 2 * width >= width - 2f)
            val at = time.time(random.nextFloat() * width)
            assertEquals(time.x(at), page.x(at) + shift, maxOf(0.05f, time.nowMs * scale * 1e-6f))
        }
    }

    @Test fun thePageStaysWhileTheTimeRunsThroughIt() {
        val pages = (0..12_000).map { TimelineMath.glidePage(TimeScale(it * 16.6f, 500f, 0.12f), 1000) }.distinct()
        assertEquals(24, pages.size)
    }
}
