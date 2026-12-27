package app.absentmotion.ai

import android.content.Context
import app.absentmotion.audio.Attacks
import app.absentmotion.audio.BeatFinder
import app.absentmotion.audio.BeatGrid
import app.absentmotion.audio.BeatGuide
import app.absentmotion.audio.Beats
import app.absentmotion.library.writeFileAtomically
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.expm1
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal class MelFrames(private val out: (FloatArray) -> Unit) {
    private class Band(val from: Int, val weights: FloatArray)

    private val window = DoubleArray(WINDOW) { (0.5 - 0.5 * cos(2 * PI * it / WINDOW)) / sqrt(WINDOW.toDouble()) }
    private val cosines = DoubleArray(WINDOW / 2) { cos(2 * PI * it / WINDOW) }
    private val sines = DoubleArray(WINDOW / 2) { -sin(2 * PI * it / WINDOW) }
    private val re = DoubleArray(WINDOW)
    private val im = DoubleArray(WINDOW)
    private val buffer = FloatArray(WINDOW)
    private var have = WINDOW / 2
    private var samples = 0L
    private var frames = 0L
    private val bands: List<Band> = run {
        val edges = DoubleArray(BANDS + 2) { hz(mel(30.0) + (mel(11000.0) - mel(30.0)) * it / (BANDS + 1)) }
        List(BANDS) { b ->
            val weights = FloatArray(WINDOW / 2 + 1) { k ->
                val f = k * RATE / WINDOW.toDouble()
                max(0.0, min((f - edges[b]) / (edges[b + 1] - edges[b]), (edges[b + 2] - f) / (edges[b + 2] - edges[b + 1]))).toFloat()
            }
            val from = weights.indexOfFirst { it > 0 }.coerceAtLeast(0)
            Band(from, weights.copyOfRange(from, weights.indexOfLast { it > 0 } + 1))
        }
    }

    fun add(pcm: FloatArray, count: Int) {
        samples += count
        push(pcm, count)
    }

    fun finish() {
        val total = 1 + samples / HOP
        val silence = FloatArray(HOP)
        while (frames < total) push(silence, HOP)
        if (frames % 2 == 1L) flush(1)
    }

    private fun push(pcm: FloatArray, count: Int) {
        var i = 0
        while (i < count) {
            val take = min(WINDOW - have, count - i)
            pcm.copyInto(buffer, have, i, i + take)
            have += take
            i += take
            if (have < WINDOW) return
            val target = if (frames % 2 == 0L) re else im
            for (k in 0 until WINDOW) target[k] = buffer[k] * window[k]
            if (++frames % 2 == 0L) flush(2)
            buffer.copyInto(buffer, 0, HOP, WINDOW)
            have = WINDOW - HOP
        }
    }

    private fun flush(count: Int) {
        if (count == 1) im.fill(0.0)
        Beats.fft(re, im, cosines, sines)
        for (part in 0 until count) {
            val frame = FloatArray(BANDS)
            for (b in 0 until BANDS) {
                val band = bands[b]
                var sum = 0.0
                for (j in band.weights.indices) {
                    val k = band.from + j
                    val m = (WINDOW - k) % WINDOW
                    val x = if (part == 0) re[k] + re[m] else im[k] + im[m]
                    val y = if (part == 0) im[k] - im[m] else re[m] - re[k]
                    sum += band.weights[j] * sqrt(x * x + y * y)
                }
                frame[b] = ln1p(500 * sum).toFloat()
            }
            out(frame)
        }
    }

    private fun mel(hz: Double) = if (hz < 1000) hz * 3 / 200 else 15 + ln(hz / 1000) * 27 / ln(6.4)
    private fun hz(mel: Double) = if (mel < 15) mel * 200 / 3 else 1000 * exp((mel - 15) * ln(6.4) / 27)

    companion object {
        const val RATE = 22050
        const val BANDS = 128
        const val HOP = 441
        private const val WINDOW = 1024
    }
}

internal class BeatModel private constructor(private val lanes: List<Pair<AiNet, AiNet>>) : Closeable {
    private var mel = ShortArray(MelFrames.BANDS * 512)
    private var frames = 0
    private val meter = MelFrames { frame ->
        if ((frames + 1) * BANDS > mel.size) mel = mel.copyOf(mel.size / 2 * 3)
        for (b in 0 until BANDS) mel[frames * BANDS + b] = (frame[b] * FINE).roundToInt().coerceIn(0, 32767).toShort()
        frames++
    }
    private var loudest = 0f
    private var silence: FloatArray? = null
    private lateinit var guide: BeatGuide

    private val parts: Int get() = max(1, (frames + PART - 1) / PART)

    fun add(pcm: FloatArray, count: Int) {
        for (i in 0 until count) loudest = max(loudest, abs(pcm[i]))
        meter.add(pcm, count)
    }

    suspend fun find(attacks: Attacks, seconds: Double, progress: (Float) -> Unit): BeatGrid? {
        meter.finish()
        guide = BeatGuide(FloatArray(frames) { Float.NaN }, FloatArray(frames) { Float.NaN })
        val first = if (parts <= FEW) (0 until parts).toList() else List(FEW) { (it * (parts - 1f) / (FEW - 1)).roundToInt() }
        val rest = (0 until parts) - first.toSet()
        val share = first.size.toFloat() / parts
        val started = System.nanoTime()
        listen(first) { progress(it * share) }
        val slow = System.nanoTime() - started > SLOW_NANOS
        val grid = BeatFinder.find(guide, attacks, seconds)
        val open = if (slow && grid != null) rest.filterNot { grid.sure(start(it) / BeatGuide.FPS, (start(it) + PART) / BeatGuide.FPS) } else rest
        if (open.isEmpty()) return grid
        listen(open) { progress(share + it * (1 - share)) }
        return BeatFinder.find(guide, attacks, seconds)
    }

    private fun range(part: Int): IntRange = start(part).let { it until min(frames, it + PART) }

    private fun start(part: Int) = if (part == parts - 1) max(0, frames - PART) else part * PART

    private suspend fun listen(which: List<Int>, progress: (Float) -> Unit) {
        var done = 0
        for (group in which.chunked(lanes.size)) {
            val features = group.map { FloatArray(BANDS * MAIN) }
            shared(group.size * WINDOWS) { lane, i ->
                front(lane.first, start(group[i / WINDOWS]) - BORDER + i % WINDOWS * KEPT).copyInto(features[i / WINDOWS], i % WINDOWS * KEPT * BANDS, MARGIN * BANDS, (MARGIN + KEPT) * BANDS)
            }
            progress((done + group.size * 0.7f) / which.size)
            shared(group.size) { lane, i ->
                val out = lane.second.forward(listOf(Tensor(features[i], BANDS, MAIN)), 1, 2 * MAIN)[0].data
                val from = start(group[i])
                for (t in range(group[i])) {
                    val k = 2 * (t - from + BORDER)
                    guide.beat[t] = out[k] + out[k + 1]
                    guide.down[t] = out[k + 1]
                }
            }
            done += group.size
            progress(done.toFloat() / which.size)
        }
    }

    private suspend fun front(net: AiNet, from: Int): FloatArray {
        val quiet = from - MARGIN >= frames
        silence?.takeIf { quiet }?.let { return it }
        val rows = FloatArray(BANDS * FRONT)
        val lift = if (loudest in 1e-4f..QUIET) LOUD / loudest else 1f
        for (t in max(0, from - MARGIN) until min(frames, from - MARGIN + FRONT)) {
            for (b in 0 until BANDS) {
                val v = mel[t * BANDS + b] / FINE
                rows[(t - from + MARGIN) * BANDS + b] = if (lift > 1f) ln1p(lift * expm1(v)) else v
            }
        }
        return net.forward(listOf(Tensor(rows, BANDS, FRONT)), 1, BANDS * FRONT)[0].data.also { if (quiet) silence = it }
    }

    private suspend fun shared(count: Int, work: suspend (Pair<AiNet, AiNet>, Int) -> Unit) = coroutineScope {
        val next = AtomicInteger()
        for (lane in lanes.take(count)) launch {
            while (true) {
                val i = next.getAndIncrement()
                if (i >= count) break
                work(lane, i)
            }
        }
    }

    override fun close() = lanes.forEach { it.first.close(); it.second.close() }

    companion object {
        const val RATE = MelFrames.RATE
        private const val BANDS = MelFrames.BANDS
        private const val FINE = 2048f
        private const val QUIET = 0.2f
        private const val LOUD = 0.7f
        private const val FRONT = 137
        private const val MARGIN = 6
        private const val KEPT = FRONT - 2 * MARGIN
        private const val MAIN = 1500
        private const val WINDOWS = MAIN / KEPT
        private const val BORDER = 6
        private const val PART = MAIN - 2 * BORDER
        private const val SMALL_RAM = 3_000_000_000L
        private const val FEW = 4
        private const val SLOW_NANOS = 1_500_000_000L

        fun open(context: Context): BeatModel? {
            if (!AiNative.loaded) return null
            val nets = ArrayList<AiNet>()
            return runCatching {
                fun net(name: String) = AiNet.openFiles(file(context, "$name.param"), file(context, "$name.weights"), checked = false).also(nets::add)
                BeatModel(List(AiNative.nativeCpuCores().coerceIn(1, if (aiRam(context) in 1 until SMALL_RAM) 2 else 8)) { net("front") to net("main") })
            }.onFailure {
                nets.forEach(AiNet::close)
                folder(context).listFiles()?.forEach { file -> file.delete() }
            }.getOrNull()
        }

        private fun folder(context: Context) = File(context.filesDir, "models/beats-1")

        private fun file(context: Context, name: String): File = File(folder(context), name).also { file ->
            if (!file.exists()) writeFileAtomically(file, sync = false) { out -> context.assets.open("beats/$name").use { it.copyTo(out) } }
        }
    }
}
