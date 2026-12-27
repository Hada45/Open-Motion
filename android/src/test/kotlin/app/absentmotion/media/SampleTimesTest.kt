package app.absentmotion.media

import app.absentmotion.tools.CopyWindow
import app.absentmotion.tools.lastDecodedUs
import org.junit.Assert.assertEquals
import org.junit.Test

class SampleTimesTest {
    private class FakeExtractor(private val times: List<Long>, private val endInIndex: Boolean = true, private val endInAdvance: Boolean = true) {
        private var at = 0
        private var steps = 0

        fun read(): Sequence<Long> = sampleTimes({ !endInIndex || at < times.size }, { times.getOrElse(at) { -1L } }, {
            check(++steps <= times.size) { "reads on after the end" }
            at++
            !endInAdvance || at < times.size
        })
    }

    @Test
    fun packetsBeforeZeroAreNoEndAndTheEndIsFoundHoweverThePhoneTellsIt() {
        for (times in listOf(listOf(-21_333L, 0, 21_333), listOf(-2L, -1, 0, 5), listOf(0L, 40_000, 20_000), listOf(-1L))) {
            assertEquals(times, FakeExtractor(times).read().toList())
            assertEquals(times, FakeExtractor(times, endInAdvance = false).read().toList())
            assertEquals(times, FakeExtractor(times, endInIndex = false).read().toList())
        }
        assertEquals(emptyList<Long>(), FakeExtractor(emptyList()).read().toList())
        assertEquals(emptyList<Long>(), FakeExtractor(emptyList(), endInAdvance = false).read().toList())
    }

    @Test
    fun aCopyStartsAfterTheWarmUpOfTheSoundEncoder() {
        fun copied(vararg times: Long) = CopyWindow(0, Long.MAX_VALUE, 1).let { window -> FakeExtractor(times.toList()).read().filter { window.take(0, false, it, true) }.toList() }
        assertEquals(listOf(0L, 21_333L, 42_667L), copied(-21_333, 0, 21_333, 42_667))
        assertEquals(listOf(-1_333L, 20_000L), copied(-44_000, -22_667, -1_333, 20_000))
    }

    @Test
    fun theLastPictureIsFoundBehindHiddenOnes() {
        val times = listOf(-66_667L, -33_333, 0, 33_333, 66_667)
        assertEquals(33_333L, lastDecodedUs(FakeExtractor(times).read().map { it to (it == -66_667L) }, 50_000))
        assertEquals(0L, firstShownUs(FakeExtractor(times).read().takeWhile { it <= 100_000 }.filter { it >= 0 }, 0, 10_000))
    }
}
