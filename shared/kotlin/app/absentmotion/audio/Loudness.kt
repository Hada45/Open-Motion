package app.absentmotion.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tan

internal class Loudness(rate: Int) {
    private class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
        private val z = DoubleArray(4)
        fun step(x: Double, channel: Int): Double {
            val i = channel * 2
            val y = b0 * x + z[i]
            z[i] = b1 * x - a1 * y + z[i + 1]
            z[i + 1] = b2 * x - a2 * y
            return y
        }
    }

    private val shelf = run {
        val k = tan(PI * 1681.974450955533 / rate)
        val q = 0.7071752369554196
        val high = 10.0.pow(3.999843853973347 / 20)
        val mid = high.pow(0.4996667741545416)
        val a0 = 1 + k / q + k * k
        Biquad((high + mid * k / q + k * k) / a0, 2 * (k * k - high) / a0, (high - mid * k / q + k * k) / a0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
    }
    private val lowCut = run {
        val k = tan(PI * 38.13547087602444 / rate)
        val q = 0.5003270373238773
        val a0 = 1 + k / q + k * k
        Biquad(1.0, -2.0, 1.0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
    }
    private val step = rate / 10
    private val energy = ArrayList<Double>()
    private var sum = 0.0
    private var count = 0
    var peak = 0f
        private set

    fun add(stereo: FloatArray) {
        for (n in 0 until stereo.size / 2) {
            for (c in 0..1) {
                val x = stereo[2 * n + c]
                peak = max(peak, abs(x))
                val y = lowCut.step(shelf.step(x.toDouble(), c), c)
                sum += y * y
            }
            if (++count == step) {
                energy += sum / step
                sum = 0.0
                count = 0
            }
        }
    }

    fun lufs(): Double? {
        val blocks = (0..energy.size - 4).map { i -> (energy[i] + energy[i + 1] + energy[i + 2] + energy[i + 3]) / 4 }.filter { level(it) > -70 }
        if (blocks.isEmpty()) return null
        val gate = level(blocks.average()) - 10
        return blocks.filter { level(it) > gate }.takeIf { it.isNotEmpty() }?.let { level(it.average()) }
    }

    fun gain(target: Double = TARGET): Float {
        val now = lufs() ?: return 1f
        return min(10.0.pow(min(target - now, MAX_BOOST) / 20), 10.0.pow(PEAK / 20) / max(peak, 1e-6f)).toFloat()
    }

    private fun level(power: Double) = -0.691 + 10 * log10(max(power, 1e-12))

    companion object {
        const val TARGET = -14.0
        private const val PEAK = -1.0
        private const val MAX_BOOST = 24.0
    }
}
