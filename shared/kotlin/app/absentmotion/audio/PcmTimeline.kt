package app.absentmotion.audio

import kotlin.math.abs

internal class PcmTimeline {
    private var next = UNSET
    private var rate = 0

    fun restart() { next = UNSET }

    fun place(ptsUs: Long, frames: Int, rate: Int): Long {
        val at = Math.floorDiv(ptsUs * rate + 500_000L, 1_000_000L)
        val from = if (next != UNSET && rate == this.rate && abs(at - next) <= rate / 20) next else at
        this.rate = rate
        next = from + frames
        return Math.floorDiv(from * 1_000_000L + rate / 2, rate.toLong())
    }

    private companion object { const val UNSET = Long.MIN_VALUE }
}
