package app.absentmotion.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal class Shift(val method: Int, val ratio: Double = 1.0, val mix: Float = 1f) {
    companion object {
        const val MUSIC = 1
        const val VOICE = 2
    }
}

internal class PitchVocoder(method: Int) {
    private val size = if (method == Shift.VOICE) 2048 else 4096
    private val hop = size / 4
    private val half = size / 2
    private val formants = method == Shift.VOICE

    private val window = DoubleArray(size) { 0.5 - 0.5 * cos(2 * PI * it / size) }
    private val cosines = DoubleArray(half) { cos(2 * PI * it / size) }
    private val sines = DoubleArray(half) { -sin(2 * PI * it / size) }
    private val re = DoubleArray(size)
    private val im = DoubleArray(size)
    private val pre = DoubleArray(size)
    private val pim = DoubleArray(size)
    private val x = DoubleArray(4 * (half + 1))
    private val before = DoubleArray(4 * (half + 1))
    private val last = DoubleArray(4 * (half + 1))
    private val power = DoubleArray(half + 1)
    private val peaks = IntArray(half + 1)
    private val envelope = DoubleArray(half + 1)
    private val lpc = DoubleArray(ORDER + 1)
    private val lags = DoubleArray(ORDER + 1)
    private val out = FloatArray(2 * size)
    private val sample = FloatArray(2)
    private val sinc = SincBank()
    private val loud = DoubleArray(BLOCKS)

    var ratio = 1.0

    private var origin = 0L
    private var next = 0L
    private var fresh = true
    private var attack = -1.0e18
    private var attackAt = 0.0
    private var locked = false

    private lateinit var win: FloatArray
    private var base = 0L
    private var frames = 0

    fun reset() {
        out.fill(0f)
        fresh = true
        locked = false
        attack = -1.0e18
    }

    fun render(n: Long, pos: Double, step: Double, grain: Double, quality: Int, win: FloatArray, base: Long, frames: Int, to: FloatArray) {
        this.win = win
        this.base = base
        this.frames = frames
        if (fresh) {
            origin = n
            next = n - 3 * hop
        }
        while (n >= next) {
            val centre = next + half
            frame(next, pos + step * (centre - n), centre.toDouble(), max(step, 1e-6), grain, quality)
            next += hop
        }
        val at = 2 * ((n - origin) % size).toInt()
        to[0] = out[at]
        to[1] = out[at + 1]
        out[at] = 0f
        out[at + 1] = 0f
    }

    private fun read(at: Double, step: Double, quality: Int) {
        val p = (at - base).coerceIn(Resampler.TAPS.toDouble(), (frames - Resampler.TAPS - 2).toDouble())
        val j = p.toInt()
        Resampler.sample(win, j, (p - j).toFloat(), quality, step, sample, sinc)
    }

    private fun analyse(centre: Double, grain: Double, quality: Int, re: DoubleArray, im: DoubleArray, into: DoubleArray) {
        for (i in 0 until size) {
            read(centre + grain * (i - half), grain, quality)
            re[i] = sample[0] * window[i]
            im[i] = sample[1] * window[i]
        }
        Beats.fft(re, im, cosines, sines)
        for (k in 0..half) {
            val m = (size - k) % size
            into[4 * k] = 0.5 * (re[k] + re[m])
            into[4 * k + 1] = 0.5 * (im[k] - im[m])
            into[4 * k + 2] = 0.5 * (im[k] + im[m])
            into[4 * k + 3] = 0.5 * (re[m] - re[k])
        }
    }

    private fun frame(start: Long, wanted: Double, centre: Double, step: Double, grain: Double, quality: Int) {
        val span = (grain / step).coerceIn(1.0, 2.0) * half
        if (locked && abs(centre - attackAt) >= span) locked = false
        if (!locked) {
            val found = onset(max(attack + hop, wanted - grain * span), wanted + grain * span)
            if (!found.isNaN()) {
                val at = centre + (found - wanted) / step
                if (abs(centre - at) < span) {
                    attack = found
                    attackAt = at
                    locked = true
                }
            }
        }
        val q = if (locked) attack + grain * (centre - attackAt) else wanted
        analyse(q, grain, quality, re, im, x)
        val keep = !locked && !fresh
        if (keep) analyse(q - grain * hop, grain, quality, pre, pim, before)
        fresh = false

        var count = 0
        for (k in 0..half) power[k] = x[4 * k] * x[4 * k] + x[4 * k + 1] * x[4 * k + 1] + x[4 * k + 2] * x[4 * k + 2] + x[4 * k + 3] * x[4 * k + 3]
        for (k in 0..half) {
            val p = power[k]
            if ((k < 1 || p > power[k - 1]) && (k < 2 || p > power[k - 2]) && (k >= half || p >= power[k + 1]) && (k >= half - 1 || p >= power[k + 2])) peaks[count++] = k
        }
        if (count == 0) peaks[count++] = 0
        var from = 0
        for (i in 0 until count) {
            val p = peaks[i]
            val end = if (i == count - 1) half else (p + peaks[i + 1]) / 2
            var c = 1.0
            var s = 0.0
            if (keep) {
                val ch = 4 * p + if (x[4 * p] * x[4 * p] + x[4 * p + 1] * x[4 * p + 1] >= x[4 * p + 2] * x[4 * p + 2] + x[4 * p + 3] * x[4 * p + 3]) 0 else 2
                val ur = last[ch] * before[ch] + last[ch + 1] * before[ch + 1]
                val ui = last[ch + 1] * before[ch] - last[ch] * before[ch + 1]
                val norm = sqrt(ur * ur + ui * ui)
                if (norm > 1e-12) { c = ur / norm; s = ui / norm }
            }
            for (k in from..end) for (ch in 4 * k until 4 * k + 4 step 2) {
                last[ch] = x[ch] * c - x[ch + 1] * s
                last[ch + 1] = x[ch] * s + x[ch + 1] * c
            }
            from = end + 1
        }

        val natural = grain / ratio
        val shaped = formants && abs(ratio - 1.0) > 1e-3 && envelopeAt(q, natural)
        for (k in 0..half) {
            val gain = if (shaped) (level(k / grain) / level(k / natural)).coerceIn(1.0 / 32, 16.0) else 1.0
            val lr = last[4 * k] * gain
            val li = last[4 * k + 1] * gain
            val rr = last[4 * k + 2] * gain
            val ri = last[4 * k + 3] * gain
            if (k == 0 || k == half) {
                re[k] = lr
                im[k] = -rr
            } else {
                re[k] = lr - ri
                im[k] = -(li + rr)
                re[size - k] = lr + ri
                im[size - k] = -(rr - li)
            }
        }
        Beats.fft(re, im, cosines, sines)
        val norm = 1.0 / (1.5 * size)
        for (i in 0 until size) {
            val n = start + i
            if (n < origin) continue
            val at = 2 * ((n - origin) % size).toInt()
            out[at] += (re[i] * window[i] * norm).toFloat()
            out[at + 1] += (-im[i] * window[i] * norm).toFloat()
        }
    }

    private fun level(bin: Double): Double {
        val at = bin.coerceIn(0.0, half - 1e-6)
        val k = at.toInt()
        return envelope[k] + (envelope[k + 1] - envelope[k]) * (at - k)
    }

    private fun envelopeAt(centre: Double, natural: Double): Boolean {
        val from = floor(centre - natural * half - base).toInt()
        val length = (natural * size).toInt()
        fun mono(i: Int): Double {
            val at = 2 * (from + i).coerceIn(0, frames - 1)
            return (win[at] + win[at + 1]).toDouble()
        }
        for (i in 0 until size) pre[i] = 0.0
        val n = min(length, size)
        val skip = (length - n) / 2
        for (i in 0 until n) pre[i] = (mono(skip + i) - PRE * mono(skip + i - 1)) * (0.5 - 0.5 * cos(2 * PI * i / n))
        for (lag in 0..ORDER) {
            var sum = 0.0
            for (i in lag until n) sum += pre[i] * pre[i - lag]
            lags[lag] = sum * exp(-0.5 * (0.008 * lag) * (0.008 * lag))
        }
        if (lags[0] < 1e-9) return false
        lpc.fill(0.0)
        lpc[0] = 1.0
        var error = lags[0] * 1.0001
        for (i in 1..ORDER) {
            var sum = lags[i]
            for (j in 1 until i) sum += lpc[j] * lags[i - j]
            val k = -sum / error
            var a = 1
            var b = i - 1
            while (a <= b) {
                val low = lpc[a]
                val high = lpc[b]
                lpc[a] = low + k * high
                lpc[b] = high + k * low
                a++
                b--
            }
            lpc[i] = k
            error *= 1 - k * k
            if (error <= 0) return false
        }
        pre.fill(0.0)
        pim.fill(0.0)
        for (i in 0..ORDER) {
            pre[i] += lpc[i]
            pre[i + 1] -= PRE * lpc[i]
        }
        Beats.fft(pre, pim, cosines, sines)
        for (k in 0..half) envelope[k] = sqrt(pre[k] * pre[k] + pim[k] * pim[k]) + 1e-9
        return true
    }

    private fun onset(lo: Double, hi: Double): Double {
        val first = floor(lo / BLOCK).toLong()
        val count = (floor(hi / BLOCK).toLong() - first + 1).toInt()
        if (count <= 0) return Double.NaN
        for (b in -BEFORE until count) {
            var e = 0.0
            val from = ((first + b) * BLOCK - base).toInt()
            for (i in max(from, 0) until min(from + BLOCK, frames)) e += win[2 * i] * win[2 * i] + win[2 * i + 1] * win[2 * i + 1]
            var top = 0.0
            for (v in loud) if (v > top) top = v
            loud[(b + BEFORE) % BLOCKS] = e
            val at = (first + b) * BLOCK.toDouble()
            if (b >= 0 && at >= lo && e > RISE * top + FLOOR) return at
            if (b == -BEFORE) loud.fill(e)
        }
        return Double.NaN
    }

    private companion object {
        const val ORDER = 46
        const val PRE = 0.97
        const val BLOCK = 128
        const val BLOCKS = 16
        const val BEFORE = 17
        const val RISE = 4.0
        const val FLOOR = 0.02
    }
}
