package app.absentmotion.audio

class DeskOutput {
    @Volatile private var line: IosAudioOut? = null
    @Volatile private var accepting = false
    var written = 0L
        private set

    fun open() = synchronized(this) {
        val opened = line ?: IosAudioOut(nativeRate).also { line = it }
        opened.stop()
        written = opened.played
        accepting = opened.start()
        check(accepting) { "The audio output did not start" }
    }

    fun write(block: FloatArray, frames: Int): Boolean {
        val l = line?.takeIf { accepting } ?: return false
        val sink = capture
        sink?.invoke(block, frames)
        if (!l.push(if (sink != null) FloatArray(frames * 2) else block, frames) { accepting }) return false
        return synchronized(this) {
            if (!accepting || line !== l) return false
            written += frames
            true
        }
    }

    fun position(): Long = line?.played ?: 0L

    fun stop() = synchronized(this) {
        accepting = false
        line?.stop()
    }

    fun close() = synchronized(this) {
        stop()
        line?.close()
        line = null
    }

    companion object {
        const val BUFFER_MS = 39

        @Volatile var capture: ((FloatArray, Int) -> Unit)? = null

        fun latencyNs(): Long = IosAudioOut.latencyNs()

        val nativeRate: Int = 48_000

        fun warm() {}
    }
}

class DeskClock(private val startMs: Double, private val rate: Int) {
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
        if (lastFrames >= 0 && frames > lastFrames && (step == 0L || frames - lastFrames < step)) step = frames - lastFrames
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

    private companion object {
        const val WINDOW = 128
        const val SKIP = 3
    }
}
