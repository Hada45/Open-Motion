package app.absentmotion.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawingWaitTest {
    @Test
    fun picturesWithEveryVideoAreDrawnAtOnce() = assertEquals(0L, drawingWait(0, 60, true))

    @Test
    fun lateVideosHoldAPictureForLessThanOneFrame() {
        for (fps in listOf(1, 24, 30, 60, 120, 1000)) {
            val wait = drawingWait(0, fps, false)
            assertTrue("$fps", wait in 1 until 1_000_000_000L / fps.coerceIn(15, 240))
            assertTrue("$fps", drawingWait(wait, fps, false) <= 0)
        }
    }
}
