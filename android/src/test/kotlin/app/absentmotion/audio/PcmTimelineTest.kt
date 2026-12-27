package app.absentmotion.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmTimelineTest {
    private class Uneven(private val smooth: Boolean, private val drift: Double = 1.0, private val holeAt: Int = -1) : PcmSource {
        override val durationUs = 10_000_000L
        private val timeline = PcmTimeline()
        private val chunk = PcmChunk().apply { rate = RATE; frames = 1024; pcm = ShortArray(2048) }
        private var index = 0

        override fun seek(us: Long) { index = (us * RATE / 1_000_000 / 1024).toInt(); timeline.restart() }

        override fun next(): PcmChunk? {
            if (index >= 430) return null
            for (i in 0 until 1024) {
                val v = (12000 * sin(2 * PI * 440 * (index * 1024 + i) / RATE)).toInt().toShort()
                chunk.pcm[2 * i] = v
                chunk.pcm[2 * i + 1] = v
            }
            val hole = if (holeAt in 0..index) 200_000L else 0L
            val pts = (index * 1024 * drift * 1_000_000 / RATE).toLong() + longArrayOf(0, 4000, -3000, 6000, -5000)[index % 5] + hole
            chunk.ptsUs = if (smooth) timeline.place(pts, 1024, RATE) else pts
            index++
            return chunk
        }

        override fun close() = Unit
    }

    private fun jumps(source: PcmSource, seconds: Int = 5): Int = OfflineSource("a", { source }).use { sound ->
        sound.open(0.0)
        val out = FloatArray(2 * RATE * seconds)
        for (at in 0 until RATE * seconds step 2048) {
            val n = minOf(2048, RATE * seconds - at)
            val part = FloatArray(2 * n)
            sound.window(at.toLong(), n, part)
            part.copyInto(out, 2 * at)
        }
        (1 until RATE * seconds).count { abs(out[2 * it] - out[2 * (it - 1)]) > 0.04f }
    }

    @Test fun unevenPacketTimesDoNotCutTheSound() {
        val raw = jumps(Uneven(false))
        val smooth = jumps(Uneven(true))
        println("jumps: $raw before, $smooth after")
        assertTrue("$raw", raw > 100)
        assertEquals(0, smooth)
    }

    @Test fun aSlowDriftIsCorrectedNowAndThenAndARealGapStays() {
        val drifting = jumps(Uneven(true, drift = 1.002), 9)
        println("drift: $drifting")
        assertTrue("$drifting", drifting in 0..2)
        val hole = Uneven(true, holeAt = 40)
        var end = 0L
        var gap = 0L
        repeat(60) {
            val c = checkNotNull(hole.next())
            if (it > 0) gap = maxOf(gap, c.ptsUs - end)
            end = c.ptsUs + c.frames * 1_000_000L / RATE
        }
        assertTrue("$gap", gap in 190_000L..210_000L)
    }

    @Test fun timesFallOnWholeSamples() {
        val timeline = PcmTimeline()
        var expected = -1L
        for (i in 0 until 5000) {
            val at = (timeline.place(1_234_567L + i * 1024L * 1_000_000 / RATE, 1024, RATE) * RATE + 500_000L) / 1_000_000L
            if (expected >= 0) assertEquals(expected, at)
            expected = at + 1024
        }
    }

    private companion object { const val RATE = 44_100 }
}
