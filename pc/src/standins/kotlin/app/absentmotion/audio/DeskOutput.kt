package app.absentmotion.audio

import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine

internal class DeskOutput(
    private val openLine: (AudioFormat, Int) -> SourceDataLine = ::openAnyLine,
) {
    @Volatile private var line: SourceDataLine? = null
    @Volatile private var accepting = false
    private var bytes = ByteArray(0)
    private var base = 0L
    private var fed = 0L
    private var capped = false
    var written = 0L
        private set

    @Synchronized fun open() {
        if (app.absentmotion.desk.DeskOs.linux && fed > 0) {
            line?.let { runCatching { it.close() } }
            line = null
            base = 0
        }
        val opened = line ?: run {
            val r = nativeRate
            val format = AudioFormat(r.toFloat(), 16, 2, true, false)
            openLine(format, maxOf(wanted, r * BUFFER_MS / 1000 * 4)).also { line = it }
        }
        opened.flush()
        written = base + opened.longFramePosition
        fed = 0
        accepting = true
    }

    fun write(block: FloatArray, frames: Int): Boolean {
        var l = line?.takeIf { accepting } ?: return false
        if (bytes.size < frames * 4) bytes = ByteArray(frames * 4)
        val sink = capture
        sink?.invoke(block, frames)
        val quiet = sink != null
        for (i in 0 until 2 * frames) {
            val v = if (quiet) 0 else (block[i] * 32767f).toInt().coerceIn(-32768, 32767)
            bytes[2 * i] = v.toByte()
            bytes[2 * i + 1] = (v shr 8).toByte()
        }
        if (fed * 4 > l.bufferSize && !capped && l.bufferSize < MAX_FRAMES * 4 && l.isRunning && l.available() >= l.bufferSize - frames * 4) {
            l = grow(l) ?: return false
        }
        var off = 0
        var restarted = false
        var waits = 0
        while (off < frames * 4 && accepting) {
            val n = l.write(bytes, off, frames * 4 - off)
            if (!accepting) return false
            if (n == 0 && !restarted && !l.isRunning) {
                restarted = true
                synchronized(this) {
                    if (!accepting || line !== l) return false
                    if (!l.isRunning) l.start()
                }
                continue
            }
            if (n == 0) {
                check(++waits <= 200) { "Audio output closed" }
                Thread.sleep(5)
                continue
            }
            check(n > 0) { "Audio output closed" }
            off += n
        }
        return synchronized(this) {
            if (!accepting || line !== l) return false
            written += frames
            fed += frames
            if (!l.isRunning) l.start()
            true
        }
    }

    fun position(): Long = line?.let { base + it.longFramePosition } ?: 0L

    @Synchronized private fun grow(old: SourceDataLine): SourceDataLine? {
        if (!accepting || line !== old) return null
        val format = old.format
        val size = minOf(old.bufferSize * 2, MAX_FRAMES * 4)
        runCatching { old.stop(); old.close() }
        base = written
        fed = 0
        val fresh = runCatching { openLine(format, size) }.getOrElse { openLine(format, old.bufferSize) }
        if (fresh.bufferSize <= old.bufferSize) capped = true
        wanted = maxOf(wanted, fresh.bufferSize)
        line = fresh
        return fresh
    }

    @Synchronized fun stop() {
        accepting = false
        line?.let { runCatching { it.stop(); it.flush() } }
    }

    @Synchronized fun close() {
        stop()
        line?.let { runCatching { it.close() } }
        line = null
    }

    companion object {
        const val BUFFER_MS = 39
        const val MAX_FRAMES = 8192
        @Volatile internal var wanted = 0

        @Volatile var capture: ((FloatArray, Int) -> Unit)? = null

        @JvmStatic external fun deviceLatencyNs(): Long

        fun latencyNs(): Long = runCatching { deviceLatencyNs() }.getOrDefault(-1L)

        val nativeRate: Int by lazy {
            val listed = runCatching {
                AudioSystem.getMixerInfo().asSequence().map { AudioSystem.getMixer(it) }.flatMap { it.sourceLineInfo.asSequence() }
                    .filterIsInstance<DataLine.Info>().flatMap { it.formats.asSequence() }.map { it.sampleRate }.toList()
            }.getOrDefault(emptyList())
            pickRate(listed) { r -> runCatching { AudioSystem.isLineSupported(DataLine.Info(SourceDataLine::class.java, AudioFormat(r.toFloat(), 16, 2, true, false))) }.getOrDefault(false) }
        }

        internal fun pickRate(listed: List<Float>, plays: (Int) -> Boolean): Int {
            val fixed = listed.filter { it > 0 && it != AudioSystem.NOT_SPECIFIED.toFloat() }.map { it.toInt() }.distinct()
            fixed.firstOrNull { it in 44_100..48_000 }?.let { return it }
            return listOf(48_000, 44_100).firstOrNull(plays) ?: fixed.firstOrNull { it >= 32_000 } ?: 48_000
        }

        fun warm() { Thread({ nativeRate }, "am-audio-warm").apply { isDaemon = true; start() } }

        private val PreferredMixers = listOf("default", "pipewire", "pulse")

        internal fun openAnyLine(format: AudioFormat, size: Int): SourceDataLine {
            val first = runCatching { AudioSystem.getSourceDataLine(format).also { it.open(format, size) } }
            first.getOrNull()?.let { return it }
            val info = DataLine.Info(SourceDataLine::class.java, format)
            val mixers = runCatching { AudioSystem.getMixerInfo().toList() }.getOrDefault(emptyList())
                .sortedBy { m -> PreferredMixers.indexOfFirst { m.name.lowercase().contains(it) }.let { if (it < 0) PreferredMixers.size else it } }
            for (m in mixers) {
                val line = runCatching { AudioSystem.getMixer(m).takeIf { it.isLineSupported(info) }?.getLine(info) as? SourceDataLine }.getOrNull() ?: continue
                if (runCatching { line.open(format, size) }.isSuccess) return line
            }
            throw first.exceptionOrNull() ?: IllegalStateException("No audio output")
        }
    }
}

internal class DeskClock(private val startMs: Double, private val rate: Int) {
    private val leads = DoubleArray(WINDOW)
    private var seen = 0
    private var skipped = 0
    private var lastFrames = -1L
    @Volatile private var lead = Double.NaN
    @Volatile private var step = 0L
    @Volatile private var stoppedAt = 0L
    @Volatile private var reached = startMs
    @Volatile var base = 0L
    @Volatile var latencyNs = -1L
    @Volatile var wallStart = 0L
    @Volatile var failed = false
    @Volatile var submittedFrames = Long.MAX_VALUE

    fun observe(frames: Long, nanos: Long) {
        if (lastFrames >= 0 && frames > lastFrames) {
            if (finest == 0L || frames - lastFrames < finest) finest = frames - lastFrames
            step = finest
        }
        lastFrames = frames
        if (++skipped <= SKIP) return
        leads[seen++ % WINDOW] = frames * 1e9 / rate - nanos
        var best = Double.NEGATIVE_INFINITY
        for (i in 0 until minOf(seen, WINDOW)) if (leads[i] > best) best = leads[i]
        lead = best
    }

    fun stop(now: Long) { if (stoppedAt == 0L) stoppedAt = now }

    fun delayNs(): Double {
        val chunk = step * 1e9 / rate
        return chunk + if (latencyNs >= 0) latencyNs.toDouble() else chunk
    }

    fun positionMs(now: Long = System.nanoTime()): Double? {
        val at = stoppedAt.takeIf { it != 0L } ?: now
        val l = lead
        val began = wallStart
        val ms = when {
            failed -> if (began > 0) startMs + (at - began) / 1e6 else return null
            !l.isNaN() && step > 0 -> startMs + ((at + l - delayNs()) * rate / 1e9 - base).coerceAtLeast(0.0) * 1000.0 / rate
            began > 0 -> startMs
            else -> return null
        }
        val available = if (failed) ms else minOf(ms, startMs + submittedFrames * 1000.0 / rate)
        return maxOf(available, reached).also { reached = it }
    }

    internal companion object {
        private const val WINDOW = 128
        private const val SKIP = 3
        @Volatile var finest = 0L
    }
}
