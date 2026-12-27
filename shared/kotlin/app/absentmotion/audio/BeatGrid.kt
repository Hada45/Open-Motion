package app.absentmotion.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

internal class BeatGuide(val beat: FloatArray, val down: FloatArray) {
    companion object {
        const val FPS = 50.0
    }
}

internal class AttackMeter(rate: Int) {
    private class Filter(rate: Int, hz: Double, high: Boolean) {
        private val b0: Double
        private val b1: Double
        private val a1: Double
        private val a2: Double
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        init {
            val w = 2 * PI * min(hz, rate * 0.45) / rate
            val alpha = sin(w) / sqrt(2.0)
            val a0 = 1 + alpha
            b1 = (if (high) -(1 + cos(w)) else 1 - cos(w)) / a0
            b0 = abs(b1) / 2
            a1 = -2 * cos(w) / a0
            a2 = (1 - alpha) / a0
        }

        fun next(x: Double): Double {
            val y = b0 * (x + x2) + b1 * x1 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = x
            y2 = y1
            y1 = y
            return y
        }
    }

    private val size = (rate * STEP_SECONDS).roundToInt().coerceAtLeast(1)
    private val step = size.toDouble() / rate
    private val bass = Filter(rate, 150.0, false)
    private val floor = Filter(rate, 200.0, true)
    private val roof = Filter(rate, 2500.0, false)
    private val top = Filter(rate, 2500.0, true)
    private val sums = DoubleArray(BANDS)
    private var filled = 0
    private var data = FloatArray(1024 * BANDS)
    private var steps = 0

    fun add(pcm: FloatArray, count: Int) {
        for (i in 0 until count) {
            val x = pcm[i].toDouble()
            val low = bass.next(x)
            val mid = roof.next(floor.next(x))
            val high = top.next(x)
            sums[0] += low * low
            sums[1] += mid * mid
            sums[2] += high * high
            if (++filled < size) continue
            if ((steps + 1) * BANDS > data.size) data = data.copyOf(data.size * 2)
            for (b in 0 until BANDS) {
                data[steps * BANDS + b] = (sums[b] / size).toFloat()
                sums[b] = 0.0
            }
            steps++
            filled = 0
        }
    }

    fun attacks(): Attacks {
        val energy = FloatArray(steps) { data[it * BANDS] + data[it * BANDS + 1] + data[it * BANDS + 2] }
        return Attacks(step, rises(0, 8), rises(1, 5), rises(2, 5), energy)
    }

    private fun rises(band: Int, reach: Int): FloatArray {
        val out = FloatArray(steps)
        if (steps < 2 * reach) return out
        val sorted = FloatArray(steps) { data[it * BANDS + band] }.also { it.sort() }
        val still = sorted[((steps - 1) * 0.95).toInt()] * 0.02 + 1e-9
        var before = 0.0
        var after = 0.0
        for (i in 0 until reach) after += data[i * BANDS + band]
        for (i in 0 until steps) {
            out[i] = max(0.0, ln((after / reach + still) / (max(0.0, before) / reach + still))).toFloat()
            before += data[i * BANDS + band] - (if (i >= reach) data[(i - reach) * BANDS + band] else 0f)
            after += (if (i + reach < steps) data[(i + reach) * BANDS + band] else 0f) - data[i * BANDS + band]
        }
        return out
    }

    private companion object {
        const val BANDS = 3
        const val STEP_SECONDS = 0.0029
    }
}

internal class Attacks(val step: Double, val low: FloatArray, private val mid: FloatArray, private val high: FloatArray, private val energy: FloatArray) {
    val all = FloatArray(low.size) { low[it] + 0.9f * mid[it] + 0.7f * high[it] }
    private val sums = DoubleArray(energy.size + 1).also { for (i in energy.indices) it[i + 1] = it[i] + energy[i] }
    private val quiet = energy.copyOf().also { it.sort() }.let { if (it.isEmpty()) 0f else it[((it.size - 1) * 0.95).toInt()] * 4e-5f }

    fun near(t: Double, reach: Double, curve: FloatArray = all): Pair<Double, Float> {
        var best = 0f
        var pick = -1
        for (i in max(1, ((t - reach) / step).toInt())..min(curve.size - 2, ((t + reach) / step).toInt() + 1)) {
            if (curve[i] > best) { best = curve[i]; pick = i }
        }
        if (pick < 0) return t to 0f
        val a = curve[pick - 1].toDouble()
        val c = curve[pick + 1].toDouble()
        val bend = a - 2.0 * curve[pick] + c
        val shift = if (abs(bend) > 1e-9) (0.5 * (a - c) / bend).coerceIn(-0.5, 0.5) else 0.0
        return (pick + shift) * step to best
    }

    fun sharp(t: Double): Float = max(near(t, 0.035, mid).second, near(t, 0.035, high).second)

    fun loudness(from: Double, until: Double): Double {
        val a = (from / step).toInt().coerceIn(0, energy.size)
        val b = (until / step).toInt().coerceIn(a, energy.size)
        return if (b > a) (sums[b] - sums[a]) / (b - a) else 0.0
    }

    fun audible(t: Double): Boolean {
        for (i in max(0, ((t - 0.02) / step).toInt())..min(energy.size - 1, ((t + 0.16) / step).toInt())) if (energy[i] > quiet) return true
        return false
    }

    fun hits(least: Float): List<Pair<Double, Float>> {
        val out = ArrayList<Pair<Double, Float>>()
        var i = PEAK
        while (i < all.size - PEAK) {
            val v = all[i]
            if (v >= least && (i - PEAK until i).all { all[it] < v } && (i + 1..i + PEAK).all { all[it] <= v } && audible(i * step)) {
                out += near(i * step, step * 0.5)
                i += PEAK
            }
            i++
        }
        return out
    }

    fun singles(sensitivity: Float): List<BeatHit> {
        val seconds = energy.size * step
        if (seconds > LONG_SOUND) return emptyList()
        val found = hits(3.4f - 2f * sensitivity).map { (t, power) -> Triple(t, power, loudness(t, t + 0.06)) }
        val loudest = found.maxOfOrNull { it.third } ?: return emptyList()
        val clear = found.filter { it.third >= loudest * (0.4 - 0.3 * sensitivity) }
        if (clear.size > 6 && clear.size > seconds * 1.2) return emptyList()
        return clear.map { BeatHit(it.first * 1000, (it.third / loudest).toFloat().coerceAtLeast(0.3f)) }
    }

    private companion object {
        const val PEAK = 10
        const val LONG_SOUND = 20.0
    }
}

internal class BeatGrid(
    val times: DoubleArray,
    private val place: IntArray,
    val power: FloatArray,
    private val hits: List<BeatHit>,
    private val drops: Set<Int>,
    val bpm: Double,
    private val steady: Boolean,
) {
    private class Mark(val hit: BeatHit, val rank: Int)

    private val marks: List<Mark> by lazy {
        var bar = 0
        times.indices.map { i ->
            if (place[i] == 0) bar++
            val rank = when {
                i in drops -> 0
                place[i] == 0 -> if (bar % 2 == 1) 0 else 1
                place[i] == 2 && fours -> 2
                else -> 3
            }
            Mark(BeatHit(times[i], power[i]), rank)
        }
    }
    private val fours = place.any { it == 3 }

    fun sure(from: Double, until: Double): Boolean {
        val inside = times.indices.filter { times[it] / 1000 in from..until }
        val last = if (fours) 3 else 2
        if (!steady || inside.size < 2 || inside.any { it > 0 && place[it] == 0 && place[it - 1] != last }) return false
        val clear = hits.filter { it.atMs / 1000 in from..until && it.strength >= STRONG }
        val met = clear.count { hit ->
            val i = times.asList().binarySearch(hit.atMs).let { if (it < 0) -it - 2 else it }.coerceIn(0, times.size - 2)
            val slot = (hit.atMs - times[i]) / (times[i + 1] - times[i]) * 4
            abs(slot - floor(slot + 0.5)) < 1e-3
        }
        return met >= 0.6 * clear.size
    }

    fun beats(rank: Int = 3): List<BeatHit> = marks.filter { it.rank <= rank }.map { it.hit }

    fun levels(tempo: Int, shift: Boolean): List<List<BeatHit>> {
        val top = if (tempo < 0) 2 else 3
        var base = marks.filter { it.rank <= top }
        if (tempo > 0) base = between(base, 4, true)
        if (shift) base = between(base, null, false)
        val rank = top + if (tempo > 0) 1 else 0
        val all = base.map { it.hit }
        val typical = power.sorted().let { if (it.isEmpty()) 1f else it[it.size / 2] }
        val more = merged(all, hits.filter { it.strength >= max(STRONG, typical * 0.8f) })
        return listOf(base.filter { it.rank <= rank - 2 }.map { it.hit }, base.filter { it.rank <= rank - 1 }.map { it.hit }, all, more, merged(more, hits))
    }

    private fun between(base: List<Mark>, rank: Int?, keep: Boolean): List<Mark> {
        val out = ArrayList<Mark>(base.size * 2)
        for (i in base.indices) {
            if (keep) out += base[i]
            if (i + 1 >= base.size) break
            val a = base[i].hit
            val b = base[i + 1].hit
            val mid = (a.atMs + b.atMs) / 2
            val next = place(hits, mid)
            val hit = listOfNotNull(hits.getOrNull(next - 1), hits.getOrNull(next)).minByOrNull { abs(it.atMs - mid) }?.takeIf { abs(it.atMs - mid) <= (b.atMs - a.atMs) * 0.1 }
            out += Mark(hit ?: BeatHit(mid, min(a.strength, b.strength) * 0.6f), rank ?: base[i].rank)
        }
        return out
    }

    private fun place(marks: List<BeatHit>, atMs: Double) = marks.binarySearchBy(atMs) { it.atMs }.let { if (it < 0) -it - 1 else it }

    private fun merged(marks: List<BeatHit>, more: List<BeatHit>): List<BeatHit> {
        val out = ArrayList(marks)
        for (hit in more.sortedByDescending { it.strength }) {
            val at = place(out, hit.atMs)
            if ((at == 0 || hit.atMs - out[at - 1].atMs >= LEAST_GAP_MS) && (at == out.size || out[at].atMs - hit.atMs >= LEAST_GAP_MS)) out.add(at, hit)
        }
        return out
    }

    companion object {
        const val STRONG = 0.6f
        const val LEAST_GAP_MS = 95.0
    }
}

internal object BeatFinder {
    private const val NEAR = 0.045
    private const val SHORTEST = 60.0 / 215
    private const val LONGEST = 60.0 / 55
    private const val NEW_BAR = 20.0
    private const val SHORT_SOUND = 12.0

    private class Run(val from: Double, val until: Double, val at: Double, val period: Double, val free: Boolean = false) {
        val length: Double get() = until - from
        fun first(t: Double): Long = ceil((t - at) / period).toLong()
        fun time(k: Long): Double = at + k * period
        fun off(t: Double): Double = abs(t - time(((t - at) / period).roundToLong()))
        fun within(from: Double, until: Double) = Run(from, until, at, period, free)
        fun beats(from: Double, until: Double): List<Double> = (first(from)..floor((until - at) / period).toLong()).map(::time)
    }

    private class Fit(val at: Double, val period: Double, val count: Int)

    fun find(guide: BeatGuide, attacks: Attacks, seconds: Double): BeatGrid? {
        val peaks = peaks(guide.beat)
        val runs = ArrayList<Run>()
        split(peaks, 0, peaks.size, if (seconds < SHORT_SOUND) 5 else 10, runs)
        if (runs.isEmpty()) return null
        val settled = sameLevel(runs.map { level(it, guide, attacks) }, guide).map { settle(it, attacks, NEAR) }
        val main = settled.filter { !it.free && it.length >= 24 * it.period }.maxByOrNull { it.length }
        val even = main?.let { steady(settled, it, peaks, attacks, seconds) }
        val laid = even?.let { patched(it, peaks, attacks) } ?: loose(settled, peaks, attacks, seconds)
        val times = laid.filter { it in 0.0..seconds && attacks.audible(it) }
        if (times.size < 4) return null
        val power = times.map { attacks.near(it, 0.03).second }
        val full = power.sorted()[((power.size - 1) * 0.9).toInt()].coerceAtLeast(1f)
        fun strength(v: Float) = (v / full).coerceIn(0f, 1f)
        val hits = attacks.hits(max(1.4f, full * 0.3f)).mapNotNull { (t, v) -> onGrid(t, times, even != null)?.let { BeatHit(it * 1000, strength(v)) } }.sortedBy { it.atMs }
        val gaps = (1 until times.size).map { times[it] - times[it - 1] }.sorted()
        val place = bars(times.map { top(guide.down, it)?.coerceIn(-6.0, 6.0) ?: 0.0 })
        return BeatGrid(
            times = DoubleArray(times.size) { times[it] * 1000 },
            place = place,
            power = FloatArray(times.size) { strength(power[it]).coerceAtLeast(0.3f) },
            hits = hits,
            drops = drops(times, place, attacks),
            bpm = 60 / (main?.period?.takeIf { even != null } ?: gaps[gaps.size / 2]),
            steady = even != null,
        )
    }

    private fun chance(logit: Double) = 1 / (1 + exp(-logit))

    private fun top(curve: FloatArray, t: Double): Double? {
        val c = (t * BeatGuide.FPS).roundToInt()
        return (max(0, c - 2)..min(curve.lastIndex, c + 2)).map { curve[it] }.filterNot { it.isNaN() }.maxOrNull()?.toDouble()
    }

    private fun peaks(curve: FloatArray): DoubleArray {
        val out = ArrayList<Double>()
        var last = -9
        for (i in curve.indices) {
            val v = curve[i]
            if (v.isNaN() || v <= 0f || i - last <= 3) continue
            if ((max(0, i - 3)..min(curve.lastIndex, i + 3)).any { curve[it] > v }) continue
            var sum = 0.0
            var mass = 0.0
            for (k in max(0, i - 2)..min(curve.lastIndex, i + 2)) {
                if (curve[k].isNaN()) continue
                val c = chance(curve[k].toDouble())
                sum += c * k
                mass += c
            }
            out += sum / mass / BeatGuide.FPS
            last = i
        }
        return out.toDoubleArray()
    }

    private fun index(at: DoubleArray, t: Double): Int {
        var lo = 0
        var hi = at.size
        while (lo < hi) {
            val m = (lo + hi) ushr 1
            if (at[m] < t) lo = m + 1 else hi = m
        }
        return lo
    }

    private fun usualGap(at: DoubleArray, from: Int, to: Int): Double {
        val gaps = (from until to).map { at[it + 1] - at[it] }.filter { it in SHORTEST * 0.9..LONGEST * 1.1 }
        var best = 0.0
        var pick = 0.0
        for (g in gaps) {
            val near = gaps.filter { abs(it - g) <= g * 0.08 }
            if (near.sum() > best) { best = near.sum(); pick = near.average() }
        }
        return pick
    }

    private fun fit(at: DoubleArray, from: Int, to: Int, a: Double, p: Double, reach: Double): Fit? {
        var n = 0
        var sk = 0.0
        var st = 0.0
        var kk = 0.0
        var kt = 0.0
        for (i in from until to) {
            val k = floor((at[i] - a) / p + 0.5)
            val r = at[i] - a - k * p
            if (abs(r) > reach) continue
            n++
            sk += k
            st += r
            kk += k * k
            kt += k * r
        }
        val d = n * kk - sk * sk
        if (n < 3 || d < 1e-9) return null
        val slope = (n * kt - sk * st) / d
        return Fit(a + (st - slope * sk) / n, p + slope, n)
    }

    private fun grow(at: DoubleArray, lo: Int, hi: Int, seed: Int, gap: Double): Fit? {
        var a = at[seed]
        var p = gap
        var span = 4.5 * gap
        val whole = max(at[hi - 1] - at[seed], at[seed] - at[lo])
        while (true) {
            val from = max(lo, index(at, at[seed] - span))
            val to = min(hi, index(at, at[seed] + span))
            repeat(2) { fit(at, from, to, a, p, 0.1 * p)?.let { a = it.at; p = it.period } }
            if (abs(p / gap - 1) > 0.06) return null
            if (span >= whole) return fit(at, lo, hi, a, p, 0.035)
            span *= 1.5
        }
    }

    private fun split(at: DoubleArray, lo: Int, hi: Int, least: Int, out: MutableList<Run>, depth: Int = 0) {
        val size = hi - lo
        if (size < least || depth > 12) return
        fun fits(line: Fit, i: Int): Boolean = ((at[i] - line.at) / line.period).let { abs(it - floor(it + 0.5)) * line.period < 0.04 }
        var line: Fit? = null
        val seeds = (size / 6).coerceIn(1, 12)
        for (s in 0 until seeds) {
            val seed = lo + ((s + 0.5) * size / seeds).toInt()
            val gap = usualGap(at, max(lo, seed - 8), min(hi - 1, seed + 8))
            if (gap <= 0) continue
            for (reach in intArrayOf(size, 24)) {
                val g = grow(at, max(lo, seed - reach), min(hi, seed + reach), seed, gap) ?: continue
                val n = (lo until hi).count { fits(g, it) }
                if (line == null || n > line.count) line = Fit(g.at, g.period, n)
            }
        }
        val best = line ?: return
        val good = BooleanArray(size) { fits(best, lo + it) }
        val run = IntArray(size + 1)
        for (i in good.indices) run[i + 1] = run[i] + if (good[i]) 1 else 0
        val sure = BooleanArray(size) { i -> max(0, i - 4).let { a -> min(size, i + 5).let { b -> run[b] - run[a] >= 0.6 * (b - a) } } }
        var from = 0
        var to = -1
        var i = 0
        while (i < size) {
            if (!sure[i]) { i++; continue }
            var end = i
            var j = i
            while (j < size && j - end < 12) { if (sure[j]) end = j; j++ }
            if (end - i > to - from) { from = i; to = end }
            i = j
        }
        if (to - from < least - 2) return
        while (from < to && !good[from]) from++
        while (to > from && !good[to]) to--
        split(at, lo, lo + from, least, out, depth + 1)
        out += Run(at[lo + from], at[lo + to], best.at, best.period)
        split(at, lo + to + 1, hi, least, out, depth + 1)
    }

    private fun level(run: Run, guide: BeatGuide, attacks: Attacks): Run {
        val half = run.period / 2
        val seen = DoubleArray(4)
        val kick = DoubleArray(4)
        val rest = DoubleArray(4)
        val count = IntArray(4)
        var k = ceil((run.from - run.at) / half).toLong()
        while (run.at + k * half <= run.until + 1e-6) {
            val t = run.at + k * half
            val c = k.mod(4)
            k++
            seen[c] += chance(top(guide.beat, t) ?: continue)
            kick[c] += attacks.near(t, 0.035, attacks.low).second.toDouble()
            rest[c] += attacks.sharp(t).toDouble()
            count[c]++
        }
        for (c in 0 until 4) if (count[c] > 0) {
            seen[c] /= count[c].toDouble()
            kick[c] /= count[c].toDouble()
            rest[c] /= count[c].toDouble()
        }
        val bpm = 60 / run.period
        if (bpm * 2 <= 200 && min(seen[1], seen[3]) >= 0.45 && (bpm * 2 <= 150 || kick[1] + kick[3] >= 0.4 * (kick[0] + kick[2]))) {
            return Run(run.from, run.until, run.at, half)
        }
        if (bpm < 110) return run
        val weak = if (seen[0] < seen[2]) 0 else 2
        if (seen[weak] < 0.4 && seen[2 - weak] > seen[weak] * 1.5) return Run(run.from, run.until, run.at + (2 - weak) * half, run.period * 2)
        val soft = if (kick[0] < kick[2]) 0 else 2
        val lift = kick[soft] / (kick[2 - soft] + 1e-9)
        val short = run.length < 40
        val doubtful = seen[soft] < 0.9 && (lift < 0.15 || rest[soft] < 0.95 * rest[2 - soft]) || bpm > 160 && short
        if (bpm > 150 && lift < 0.4 && doubtful) return Run(run.from, run.until, run.at + (2 - soft) * half, run.period * 2)
        val edge = kick[2] + rest[2] - kick[0] - rest[0]
        if (bpm > 175 && short && abs(edge) > 0.35) return Run(run.from, run.until, run.at + (if (edge > 0) run.period else 0.0), run.period * 2)
        return run
    }

    private fun sameLevel(runs: List<Run>, guide: BeatGuide): List<Run> = runs.map { run ->
        fun time(ratio: Double) = runs.filter { abs(it.period / run.period / ratio - 1) < 0.02 }.sumOf { it.length }
        val same = time(1.0)
        when {
            60 / run.period > 100 && time(2.0) > same -> {
                val sum = DoubleArray(2)
                for (k in run.first(run.from - 1e-6)..run.first(run.until - 1e-6)) sum[k.mod(2)] += top(guide.beat, run.time(k)) ?: 0.0
                Run(run.from, run.until, run.at + if (sum[1] > sum[0]) run.period else 0.0, run.period * 2)
            }
            time(0.5) > same -> Run(run.from, run.until, run.at, run.period / 2)
            else -> run
        }
    }

    private fun settle(run: Run, attacks: Attacks, reach: Double): Run {
        val found = (run.first(run.from - 0.05)..run.first(run.until + 0.05) - 1).mapNotNull { k ->
            attacks.near(run.time(k), reach).takeIf { it.second > 0f }?.let { Triple(k.toDouble(), it.first - run.time(k), it.second) }
        }
        if (found.size < 4) return run
        val need = found.map { it.third }.sorted()[found.size / 2]
        val use = found.filter { it.third >= need }
        var a = use.map { it.second }.sorted()[use.size / 2]
        var s = 0.0
        fun miss(x: Triple<Double, Double, Float>) = abs(x.second - a - s * x.first)
        val start = a
        repeat(6) { round ->
            val limit = max(0.004, 1.8 * use.map(::miss).sorted()[use.size / 2]).coerceAtMost(if (round == 0) 0.03 else 0.02)
            val keep = use.filter { miss(it) <= limit }
            if (keep.size < 6) return Run(run.from, run.until, run.at + start, run.period, true)
            val n = keep.size.toDouble()
            val sk = keep.sumOf { it.first }
            val st = keep.sumOf { it.second }
            val d = n * keep.sumOf { it.first * it.first } - sk * sk
            s = if (d > 1e-9 && keep.size >= 12) (n * keep.sumOf { it.first * it.second } - sk * st) / d else 0.0
            a = (st - s * sk) / n
        }
        return Run(run.from, run.until, run.at + a, run.period + s, use.map(::miss).sorted()[use.size / 2] > 0.006)
    }

    private fun steady(runs: List<Run>, main: Run, peaks: DoubleArray, attacks: Attacks, seconds: Double): List<Double>? {
        var line = main
        while (line.from > 0 || line.until < seconds) {
            val more = max(8 * line.period, line.length / 2)
            val next = settle(line.within(max(0.0, line.from - more), min(seconds, line.until + more)), attacks, 0.02)
            line = if (next.free) line.within(next.from, next.until) else next
        }
        fun kept(at: Collection<Double>) = at.count { min(line.off(it), abs(line.period / 2 - line.off(it))) < 0.05 }
        fun follows(run: Run): Boolean {
            val own = peaks.slice(index(peaks, run.from - 0.01) until index(peaks, run.until + 0.01))
            val kept = kept(own)
            return if (run.free || run.length < 12 * run.period) own.size < 12 || kept >= 0.4 * own.size else kept >= 0.8 * own.size
        }
        val others = runs.filterNot(::follows)
        val rest = peaks.filter { t -> others.none { t in it.from - 0.01..it.until + 0.01 } }
        if (kept(rest) < 0.7 * rest.size) return null
        val out = ArrayList<Double>()
        var from = 0.0
        for (other in others + Run(seconds, seconds, 0.0, 1.0)) {
            val until = other.from - if (other.from < seconds) line.period * 0.6 else 0.0
            if (until - from > line.period) out += covered(line, from, until, main, peaks, attacks)
            if (other.length > 0) out += placed(other, attacks)
            from = other.until + line.period * 0.6
        }
        return out
    }

    private fun covered(line: Run, from: Double, until: Double, main: Run, peaks: DoubleArray, attacks: Attacks): List<Double> {
        val beats = line.beats(from, until)
        val seen = BooleanArray(beats.size) { i -> index(peaks, beats[i] - 0.07) < index(peaks, beats[i] + 0.07) }
        val hit = BooleanArray(beats.size) { attacks.near(beats[it], 0.025).second >= 1f }
        fun near(i: Int, size: Int, marks: BooleanArray) = max((i until i + size).count { marks.getOrElse(it) { false } }, (i downTo i - size + 1).count { marks.getOrElse(it) { false } })
        val sure = beats.indices.filter { i ->
            beats[i] in main.from - 0.01..main.until + 0.01 || (seen[i] || hit[i]) && (near(i, 4, seen) >= 2 || near(i, 8, hit) >= 6)
        }
        return if (sure.isEmpty()) emptyList() else beats.subList(sure.first(), sure.last() + 1)
    }

    private fun patched(times: List<Double>, peaks: DoubleArray, attacks: Attacks): List<Double> {
        val usual = times.zipWithNext { a, b -> b - a }.sorted().let { it.getOrElse(it.size / 2) { 1.0 } }
        val extra = times.zipWithNext().filter { (a, b) -> b - a > 1.6 * usual }.flatMap { (a, b) ->
            (index(peaks, a + 0.6 * usual) until index(peaks, b - 0.6 * usual)).map { snapped(peaks[it], attacks) }
        }
        return (times + extra).sorted()
    }

    private fun snapped(peak: Double, attacks: Attacks): Double = attacks.near(peak, NEAR).let { (hit, power) -> if (power > 0.8f) hit else peak - 0.008 }

    private fun placed(run: Run, attacks: Attacks): List<Double> = run.beats(run.from - run.period * 0.3, run.until + run.period * 0.3).map { t ->
        if (!run.free) t else attacks.near(t, NEAR).let { (hit, power) -> if (power >= 1.2f) hit else t }
    }

    private fun loose(runs: List<Run>, peaks: DoubleArray, attacks: Attacks, seconds: Double): List<Double> {
        val out = ArrayList<Double>()
        fun add(t: Double, gap: Double) { if (out.isEmpty() || t - out.last() > gap) out += t }
        fun single(from: Double, until: Double) {
            for (i in index(peaks, from) until index(peaks, until)) add(snapped(peaks[i], attacks), 0.2)
        }
        var end = 0.0
        for ((i, run) in runs.withIndex()) {
            val open = run.from - end
            val joined = i > 0 && open < 8 * run.period && index(peaks, run.from - 0.01) - index(peaks, end) < 0.6 * open / run.period
            val from = if (joined) end + run.period * 0.6 else run.from
            if (!joined) single(end, from - run.period * 0.6)
            for (t in placed(run.within(from, run.until), attacks)) add(t, run.period * 0.6)
            end = run.until + run.period * 0.6
        }
        single(end, seconds)
        return out
    }

    private fun onGrid(t: Double, times: List<Double>, steady: Boolean): Double? {
        val i = times.binarySearch(t).let { if (it < 0) -it - 2 else it }
        val gap = if (i in 0 until times.size - 1) times[i + 1] - times[i] else return null
        if (gap > 1.5) return null
        val slot = times[i] + floor((t - times[i]) / gap * 4 + 0.5) * gap / 4
        return if (steady && abs(slot - t) <= 0.018) slot else t
    }

    private fun drops(times: List<Double>, place: IntArray, attacks: Attacks): Set<Int> {
        val rise = DoubleArray(times.size) { i ->
            val gap = if (i + 1 < times.size) times[i + 1] - times[i] else return@DoubleArray 0.0
            attacks.loudness(times[i], times[i] + 4 * gap) / (attacks.loudness(times[i] - 4 * gap, times[i] - 0.03) + 1e-9)
        }
        return times.indices.filter { i ->
            val around = max(0, i - 4)..min(times.lastIndex, i + 4)
            i > 0 && rise[i] > 6 && around.none { rise[it] > rise[i] || abs(it - i) < 2 && place[it] == 0 } && attacks.near(times[i], 0.03).second > 2f
        }.toSet()
    }

    private fun bars(down: List<Double>): IntArray {
        fun walk(beats: Int): Pair<Double, IntArray> {
            var score = DoubleArray(beats)
            val back = Array(down.size) { IntArray(beats) }
            for (i in down.indices) {
                val best = score.indices.maxByOrNull { score[it] } ?: 0
                val next = DoubleArray(beats)
                for (s in 0 until beats) {
                    var from = (s + beats - 1) % beats
                    var v = score[from]
                    if (s == 0 && score[best] - NEW_BAR > v) { v = score[best] - NEW_BAR; from = best }
                    next[s] = v + if (s == 0) down[i] else 0.0
                    back[i][s] = from
                }
                score = next
            }
            var s = score.indices.maxByOrNull { score[it] } ?: 0
            val total = score[s]
            val out = IntArray(down.size)
            for (i in down.indices.reversed()) { out[i] = s; s = back[i][s] }
            return total to out
        }
        val four = walk(4)
        val three = walk(3)
        return if (three.first > 0 && three.first > four.first * 1.25 + 6) three.second else four.second
    }
}
