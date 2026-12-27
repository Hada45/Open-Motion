package app.absentmotion.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StallWatchTest {
    private fun at(state: Char, user: Int, system: Int) = StallWatch.pulse("4242 (a) b(c) $state 1 2 3 4 5 6 7 8 9 10 $user $system 0 0 20 0 90")

    @Test fun aThreadThatGetsNoTimeIsNotAskedWhereItStands() {
        assertEquals(37L, at('R', 30, 7).ticks)
        assertTrue(StallWatch.starved(at('S', 100, 20), at('R', 110, 25)))
        assertTrue(StallWatch.starved(at('R', 100, 20), at('D', 100, 20)))
        assertFalse("it works", StallWatch.starved(at('R', 100, 20), at('R', 300, 40)))
        assertFalse("it waits for something", StallWatch.starved(at('S', 100, 20), at('S', 100, 20)))
        assertFalse(StallWatch.starved(null, at('R', 100, 20)))
    }
}
