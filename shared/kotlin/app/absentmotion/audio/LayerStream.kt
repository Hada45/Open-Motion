package app.absentmotion.audio

import app.absentmotion.platform.Log
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min

internal fun MutableMap<Long, LayerStream>.dropFailed() {
    values.removeAll { stream -> stream.failed.also { if (it) stream.close() } }
}

internal fun MutableMap<Long, LayerStream>.keepFor(clips: List<AudioClip>, t0: Double, silent: (String) -> Boolean, soonMs: Double = LayerStream.AHEAD_MS, later: Int = 0, open: (AudioClip) -> PcmSource) {
    val wanted = HashSet<Long>()
    var spare = later
    for (clip in clips) {
        if (t0 + LayerStream.AHEAD_MS < clip.startMs || t0 > clip.endMs + LayerStream.BEHIND_MS || silent(clip.uri)) continue
        wanted += clip.id
        val (pos, early) = clip.cue(t0)
        val loopMs = clip.inMs.takeIf { clip.loop }
        var s = this[clip.id]
        val back = if (clip.shifts) LayerStream.BACK_MS else 0.0
        var tries = 0
        if (s != null && (s.uri != clip.uri || s.loopMs != loopMs || s.retryDue())) { if (s.failed && s.uri == clip.uri) tries = s.tries + 1; s.close(); remove(clip.id); s = null }
        if (s != null) { s.back = back; if (early) s.prepare(pos) }
        else if (clip.startMs <= t0 + soonMs || spare-- > 0) this[clip.id] = LayerStream(clip.uri, pos - LayerStream.LEAD_MS - back, loopMs, tries, back) { open(clip) }
    }
    keys.filter { it !in wanted }.forEach { remove(it)?.close() }
}

internal class LayerStream(val uri: String, startMs: Double, val loopMs: Double? = null, val tries: Int = 0, @Volatile var back: Double = 0.0, private val open: () -> PcmSource) {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var ring = ShortArray(0)
    private var cap = 0
    private var startAbs = 0L
    private var endAbs = 0L
    private var keepFrom = 0L
    private var valid = false
    private var eof = false
    private var blank = false
    private var seekGen = 1
    private var seekMs = maxOf(0.0, startMs)
    private var head = ShortArray(0)
    private var headStart = 0L
    private var headEnd = 0L
    private var learn = loopMs == null
    private var capture = -1L

    @Volatile var durationUs = -1L
        private set
    @Volatile var rate = 0
        private set
    @Volatile private var closed = false
    @Volatile var failed = false
        private set
    @Volatile private var failedAt = 0L

    fun retryDue(now: Long = System.nanoTime()): Boolean = failed && tries < MAX_TRIES && now - failedAt >= RETRY_NS shl tries

    private val voice = Voice()

    private val thread = Thread({ run() }, "am-audio-stream").apply { isDaemon = true; start() }

    private fun run() {
        var decoder: PcmSource? = null
        try {
            decoder = open()
            durationUs = decoder.durationUs
            loopMs?.let { readHead(decoder, it) }
            var handled = 0
            var target = 0.0
            var placed = true
            while (!closed) {
                var fresh = false
                lock.withLock {
                    if (seekGen != handled) { handled = seekGen; target = seekMs; fresh = true }
                }
                if (fresh) { decoder.seek((target * 1000).toLong()); placed = false }
                val room = lock.withLock { if (blank) 0L else if (!valid) Long.MAX_VALUE else if (eof) 0L else room() }
                if (room < 2048) {
                    lock.withLock { if (seekGen == handled && !closed) changed.await(10, TimeUnit.MILLISECONDS) }
                    continue
                }
                val chunk = decoder.next()
                if (chunk == null) {
                    lock.withLock {
                        if (seekGen == handled) {
                            if (rate == 0) blank = true else {
                                if (!placed) place(rate, target)
                                placed = true
                                eof = true
                                keepHead(true)
                            }
                            changed.signalAll()
                        }
                    }
                    continue
                }
                if (!placed) lock.withLock { if (seekGen == handled) { place(chunk.rate, target); placed = true } }
                if (placed && append(chunk, handled)) keepHead(false)
            }
        } catch (e: Exception) {
            failedAt = System.nanoTime()
            failed = true
            lock.withLock { changed.signalAll() }
            Log.w("AMAudio", "Cannot decode $uri", e)
        } finally {
            decoder?.close()
        }
    }

    private fun readHead(decoder: PcmSource, loopMs: Double) {
        val fromMs = maxOf(0.0, loopMs - LEAD_MS - back)
        decoder.seek((fromMs * 1000).toLong())
        var buf = ShortArray(0)
        var start = -1L
        var end = 0L
        while (!closed) {
            val c = decoder.next() ?: break
            if (start < 0) { start = Math.round(fromMs * c.rate / 1000.0); end = start; buf = ShortArray(2 * (c.rate * (HEAD_MS + 2 * back) / 1000).toInt()) }
            val capacity = start + buf.size / 2
            val a = (c.ptsUs * c.rate + 500_000L) / 1_000_000L
            if (a > end) end = minOf(a, capacity)
            val skip = (end - a).coerceIn(0L, c.frames.toLong()).toInt()
            val n = minOf(c.frames - skip, (capacity - end).toInt())
            System.arraycopy(c.pcm, 2 * skip, buf, (2 * (end - start)).toInt(), 2 * n)
            end += n
            if (end >= capacity) break
        }
        if (start >= 0) lock.withLock { head = buf; headStart = start; headEnd = end }
    }

    private fun place(sourceRate: Int, targetMs: Double) {
        rate = sourceRate
        if (cap != 3 * sourceRate) { cap = 3 * sourceRate; ring = ShortArray(cap * 2) }
        startAbs = Math.round(targetMs * sourceRate / 1000.0).coerceAtLeast(0)
        endAbs = startAbs
        eof = false
        valid = true
        capture = if (learn) startAbs else -1L
    }

    private fun keepHead(ended: Boolean) = lock.withLock {
        val from = capture
        val frames = rate.toLong() * HEAD_MS / 1000
        if (from < 0 || !valid || (endAbs - from < frames && !ended)) return@withLock
        capture = -1L
        val n = minOf(frames, endAbs - from).toInt()
        if (from < startAbs || n <= 0) return@withLock
        val buf = ShortArray(2 * n)
        for (i in 0 until n) {
            val at = ((from + i) % cap).toInt() * 2
            buf[2 * i] = ring[at]
            buf[2 * i + 1] = ring[at + 1]
        }
        head = buf
        headStart = from
        headEnd = from + n
    }

    private fun append(c: PcmChunk, gen: Int): Boolean {
        val a = (c.ptsUs * c.rate + 500_000L) / 1_000_000L
        var off = 0
        var n = c.frames
        var gap = 0L
        lock.withLock {
            if (seekGen != gen) return false
            if (a + n <= endAbs) return true
            if (a < endAbs) { off = (endAbs - a).toInt(); n -= off }
            else if (a - endAbs > 64) { if (a - endAbs <= cap / 2) gap = a - endAbs else { startAbs = a; endAbs = a } }
        }
        if (gap > 0 && !write(null, 0, gap.toInt(), gen)) return false
        return write(c.pcm, off, n, gen)
    }

    private fun write(src: ShortArray?, off: Int, count: Int, gen: Int): Boolean {
        var done = 0
        while (done < count) {
            var n = 0
            lock.withLock {
                if (closed || seekGen != gen) return false
                n = min(room(), (count - done).toLong()).toInt()
                if (n > 0) {
                    var at = (endAbs % cap).toInt()
                    var left = n
                    var from = off + done
                    while (left > 0) {
                        val part = min(left, cap - at)
                        if (src == null) java.util.Arrays.fill(ring, 2 * at, 2 * (at + part), 0.toShort()) else System.arraycopy(src, 2 * from, ring, 2 * at, 2 * part)
                        left -= part; from += part; at = 0
                    }
                    endAbs += n
                    startAbs = maxOf(startAbs, endAbs - cap)
                    changed.signalAll()
                } else changed.await(10, TimeUnit.MILLISECONDS)
            }
            done += n
        }
        return true
    }

    private fun room(): Long = cap - (endAbs - keepFrom.coerceIn(startAbs, endAbs))

    private fun request(ms: Double, learn: Boolean = loopMs == null) {
        seekMs = maxOf(0.0, ms)
        seekGen++
        valid = false
        eof = false
        blank = false
        this.learn = learn
        changed.signalAll()
    }

    private fun holds(lo: Long, hi: Long): Boolean = (lo >= startAbs && (hi <= endAbs || eof)) || (lo >= headStart && hi <= headEnd)

    private fun covers(lo: Long, hi: Long): Boolean {
        val r = rate
        if (r == 0) return false
        val from = maxOf(lo, 0L)
        val ringEnd = if (eof) Long.MAX_VALUE else endAbs
        if (valid && from >= startAbs && hi <= ringEnd) return true
        if (from >= headStart && from < headEnd) {
            val next = maxOf(headEnd - 256, 0L)
            if (valid && startAbs <= next && hi <= ringEnd) return true
            if (if (valid) startAbs > next || endAbs < next else seekMs != next * 1000.0 / r) request(next * 1000.0 / r, false)
            return hi <= headEnd
        }
        if (!valid) return false
        if (from < startAbs || from > endAbs + r) request((from - 256) * 1000.0 / r)
        return false
    }

    fun prepare(posMs: Double, aheadMs: Double = 150.0): Boolean = lock.withLock {
        if (failed) return true
        val r = rate
        if (r == 0) { val target = maxOf(0.0, posMs - LEAD_MS - back); if (abs(seekMs - target) > 1.0) request(target); return blank }
        val lo = floor((posMs - back) * r / 1000.0).toLong() - Resampler.TAPS
        keepFrom = lo - r / 2
        covers(lo, lo + ((aheadMs + 2 * back) * r / 1000).toLong() + 2 * Resampler.TAPS)
    }

    fun restart() { voice.ready = false }

    fun mix(
        dst: FloatArray, from: Int, to: Int, posMs: Double, stepMs: Double, g0: Float, g1: Float, quality: Int,
        clipMs0: Double, dtMs: Double, clipLenMs: Double, waitUntil: Long = 0, pitchMs: Double = 0.0, gains: FloatArray? = null, shift: Shift? = null,
    ): Boolean {
        val r = rate
        val count = to - from
        if (r == 0 || failed || count <= 0) {
            voice.ready = false
            if (r == 0 && !failed) lock.withLock { val target = maxOf(0.0, posMs - LEAD_MS - back); if (blank && target < seekMs - 1.0) request(target) }
            return false
        }
        val pos0 = posMs * r / 1000.0
        val step = stepMs * r / 1000.0
        voice.begin(pos0, step, count, pitchMs * r / 1000.0, shift)
        val ok = lock.withLock {
            keepFrom = voice.base - r / 2
            changed.signalAll()
            while (!covers(voice.base, voice.last)) {
                val left = waitUntil - System.nanoTime()
                if (waitUntil == 0L || left <= 0 || closed || failed || blank) return@withLock false
                changed.awaitNanos(left)
            }
            copyWindow(voice.base, voice.size, voice.win)
            if (voice.jump && holds(voice.ghostBase, voice.ghostBase + voice.ghostSize)) {
                copyWindow(voice.ghostBase, voice.ghostSize, voice.ghostWindow(), includePrevious = true)
                voice.ghostOk = true
            }
            true
        }
        if (!ok) { voice.ready = false; return false }
        voice.render(dst, from, count, pos0, step, g0, g1, quality, clipMs0, dtMs, clipLenMs, gains)
        return true
    }

    private fun copyWindow(base: Long, frames: Int, out: FloatArray, includePrevious: Boolean = false) {
        val end = base + frames
        out.fill(0f, 0, 2 * frames)
        val ringLo = if (valid || includePrevious) maxOf(base, startAbs, 0L) else 0L
        val ringHi = if (valid || includePrevious) minOf(end, endAbs) else 0L
        if (ringLo < ringHi && cap > 0) {
            var oi = ((ringLo - base) * 2).toInt()
            var ai = (ringLo % cap).toInt() * 2
            var left = (ringHi - ringLo).toInt()
            while (left > 0) {
                val part = minOf(left, cap - ai / 2)
                var k = 0
                while (k < part) {
                    out[oi] = ring[ai] * INV
                    out[oi + 1] = ring[ai + 1] * INV
                    oi += 2; ai += 2; k++
                }
                ai = 0
                left -= part
            }
        }
        val headLo = maxOf(base, headStart, 0L)
        val headHi = minOf(end, headEnd)
        if (headLo < headHi) {
            if (ringLo >= ringHi) copyHead(base, headLo, headHi, out)
            else {
                if (headLo < ringLo) copyHead(base, headLo, minOf(headHi, ringLo), out)
                if (headHi > ringHi) copyHead(base, maxOf(headLo, ringHi), headHi, out)
            }
        }
    }

    private fun copyHead(base: Long, lo: Long, hi: Long, out: FloatArray) {
        if (lo >= hi) return
        var oi = ((lo - base) * 2).toInt()
        var ai = ((lo - headStart) * 2).toInt()
        var left = (hi - lo).toInt()
        while (left-- > 0) {
            out[oi] = head[ai] * INV
            out[oi + 1] = head[ai + 1] * INV
            oi += 2; ai += 2
        }
    }

    fun close() {
        closed = true
        lock.withLock { changed.signalAll() }
    }

    companion object {
        const val LEAD_MS = 100.0
        const val BACK_MS = 600.0
        const val AHEAD_MS = 1500.0
        const val BEHIND_MS = 300.0
        const val FIRST_MS = 300.0
        const val SOON_MS = 800.0
        const val RETRY_NS = 500_000_000L
        const val MAX_TRIES = 3
        private const val HEAD_MS = 1000
        private const val INV = 1f / 32768f
    }
}

internal fun List<AudioClip>.audibleAfter(startMs: Double, sound: (String) -> Boolean?): Boolean = any { it.endMs > startMs && sound(it.uri) != false }

internal fun mixStreams(
    clips: List<AudioClip>, out: FloatArray, frames: Int, t0: Double, rate: Int, quality: Int, rack: FxRack, speed: Double = 1.0,
    stream: (AudioClip) -> LayerStream?,
) {
    java.util.Arrays.fill(out, 0, 2 * frames, 0f)
    val dt = 1000.0 * speed / rate
    val waitUntil = System.nanoTime() + 4_000_000L
    for (clip in clips) {
        val source = stream(clip)
        source?.let { clip.resolveDuration(it.durationUs) }
        val dst = rack.target(clip, out, frames)
        var rendered = false
        var next = 0
        while (source != null) {
            val span = clip.span(t0, frames, dt, next) ?: break
            next = span.to
            if (!span.inMedia) { source.restart(); continue }
            if (source.mix(dst, span.from, span.to, span.pos, span.step, span.g0, span.g1, quality, span.clipMs0, dt, span.lengthMs, waitUntil, if (clip.keepPitch) 1000.0 / rate else 0.0, span.gains, clip.shiftAt(t0))) rendered = true
        }
        rack.finish(clip, out, frames, rendered, t0)
    }
    rack.sweep()
}
