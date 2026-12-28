package app.absentmotion.audio

import app.absentmotion.platform.Context
import app.absentmotion.platform.Log
import app.absentmotion.export.AudioMix
import app.absentmotion.export.ExportAudio
import app.absentmotion.export.exportFrom
import app.absentmotion.export.FloatMix
import app.absentmotion.model.Scene
import java.io.Closeable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.min
import kotlin.math.roundToInt
import app.absentmotion.library.openableUri

internal class OfflineMix(
    private val open: (String) -> PcmSource, private val clips: List<AudioClip>, private val quality: Int,
    makeFx: FxMaker = NativeFx::chain,
    master: ClipFx? = null,
    private val rate: Int = ExportAudio.SAMPLE_RATE,
    private val bounded: Boolean = false,
    private val fromUs: Long = 0,
) : AudioMix, FloatMix, Closeable {
    private val limiter: ClipFx = master ?: FullScale
    private val sources = HashMap<Long, OfflineSource>()
    val unreadable: MutableSet<String> = java.util.Collections.synchronizedSet(LinkedHashSet())
    private val voices = HashMap<Long, Voice>()
    private val heard = HashMap<Long, Double>()
    private val rack = FxRack(rate, makeFx)
    private val lead = limiter.latency.coerceIn(0, BLOCK)
    private val block = FloatArray(BLOCK * 2)
    private var index = Long.MIN_VALUE
    private var gain = 1f

    suspend fun evenLoudness(lengthUs: Long) {
        gain = 1f
        val meter = Loudness(rate)
        for (from in 0 until lengthUs step 1_000_000) {
            currentCoroutineContext().ensureActive()
            meter.add(floats(from, min(from + 1_000_000, lengthUs)))
        }
        gain = meter.gain()
    }

    override fun invoke(startUs: Long, endUs: Long): ShortArray =
        floats(startUs, endUs).let { mixed -> ShortArray(mixed.size) { (mixed[it] * 32767f).roundToInt().coerceIn(-32768, 32767).toShort() } }

    override fun floats(startUs: Long, endUs: Long): FloatArray {
        val first = Math.round((fromUs + startUs) * rate / 1e6)
        val frames = (Math.round(endUs * rate / 1e6) - Math.round(startUs * rate / 1e6)).toInt()
        val out = FloatArray(frames * 2)
        var f = first
        while (f < first + frames) {
            val i = Math.floorDiv(f, BLOCK.toLong())
            val mixed = blockAt(i)
            val offset = (f - i * BLOCK).toInt()
            val take = min(BLOCK - offset, (first + frames - f).toInt())
            System.arraycopy(mixed, 2 * offset, out, (2 * (f - first)).toInt(), 2 * take)
            f += take
        }
        if (gain != 1f) for (n in out.indices) out[n] *= gain
        return out
    }

    private fun blockAt(i: Long): FloatArray {
        if (i == index) return block
        if (i != index + 1) seek(i * BLOCK)
        mix(i * BLOCK + lead, BLOCK)
        limiter.process(block, BLOCK)
        index = i
        return block
    }

    private fun seek(frame: Long) {
        voices.values.forEach { it.ready = false }
        rack.reset()
        limiter.reset()
        if (lead == 0) return
        mix(frame, lead)
        limiter.process(block, lead)
    }

    private fun mix(first: Long, frames: Int) {
        java.util.Arrays.fill(block, 0, 2 * frames, 0f)
        val dt = 1000.0 / rate
        val t0 = first * dt
        for (clip in clips) {
            if (clip.loop && clip.outMs.isInfinite() && clip.overlapsAudio(t0, t0 + frames * dt)) {
                clip.resolveDuration(source(clip).durationUs)
            }
            val dst = rack.target(clip, block, frames)
            var rendered = false
            var next = 0
            while (true) {
                val span = clip.span(t0, frames, dt, next) ?: break
                next = span.to
                if (!span.inMedia) { voices[clip.id]?.ready = false; continue }
                if (bounded) require(span.pos in 0.0..1e10)
                val source = source(clip)
                val rate = source.open(span.pos)
                if (rate == 0) break
                val voice = voices.getOrPut(clip.id) { Voice() }
                val count = span.to - span.from
                val pos0 = span.pos * rate / 1000.0
                val step = span.step * rate / 1000.0
                if (bounded) require(step in 0.0..256.0 && step * count <= 262144)
                voice.begin(pos0, step, count, if (clip.keepPitch) dt * rate / 1000.0 else 0.0, clip.shiftAt(t0))
                if (voice.jump) { source.window(voice.ghostBase, voice.ghostSize, voice.ghostWindow()); voice.ghostOk = true }
                source.window(voice.base, voice.size, voice.win)
                voice.render(dst, span.from, count, pos0, step, span.g0, span.g1, quality, span.clipMs0, dt, span.lengthMs, span.gains)
                rendered = true
            }
            if (rendered) heard[clip.id] = t0 + frames * dt
            rack.finish(clip, block, frames, rendered, t0)
        }
        rack.sweep()
        for (clip in clips) {
            if (t0 <= minOf(clip.audioEnd, heard[clip.id] ?: Double.MAX_VALUE) + 300) continue
            sources.remove(clip.id)?.close()
            voices.remove(clip.id)
            heard.remove(clip.id)
        }
    }

    private fun source(clip: AudioClip) = sources.getOrPut(clip.id) {
        if (bounded) require(sources.size < 32)
        OfflineSource(clip.uri, open, bounded) { unreadable += clip.uri }.also { if (!it.readable) unreadable += clip.uri }
    }

    override fun close() {
        sources.values.forEach { it.close() }
        sources.clear()
        rack.close()
        limiter.close()
    }

    companion object {
        private const val BLOCK = 1024

        fun of(context: Context, scene: Scene, quality: Int, rate: Int = ExportAudio.SAMPLE_RATE): AudioMix? =
            audible(context, scene).takeIf { it.isNotEmpty() }?.let { clips ->
                val app = context.applicationContext
                OfflineMix({ uri -> PcmDecoder(app, uri) }, clips, quality, rate = rate, fromUs = scene.exportFrom * 1000L)
            }

        private val soundTracks = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

        fun audible(context: Context, scene: Scene): List<AudioClip> = AudioClip.of(scene).filter { hasSoundTrack(context, it.uri) }

        fun hasSoundTrack(context: Context, uri: String): Boolean {
            val openable = runCatching { openableUri(uri) }.getOrNull() ?: return false
            val parsed = android.net.Uri.parse(uri)
            if (soundTracks.size > 128) soundTracks.clear()
            return soundTracks.getOrPut(uri + "\n" + app.absentmotion.media.fileVersion(context.contentResolver, parsed)) {
                val file = android.net.Uri.parse(openable)
                val extractor = android.media.MediaExtractor()
                val listed = try {
                    extractor.setDataSource(context.applicationContext, file, null)
                    (0 until extractor.trackCount).any { extractor.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                } catch (e: Exception) { null } finally { extractor.release() }
                app.absentmotion.media.soundFound(listed, { app.absentmotion.media.MediaBackend.ffamp(context, file, "audio/")?.reads(context, file, "audio/") == true }) {
                    app.absentmotion.media.ffampHasTrack(context, file, "audio/")
                }
            }
        }
    }
}

internal class OfflineSource(private val uri: String, open: (String) -> PcmSource, private val bounded: Boolean = false, private val lost: () -> Unit = {}) : Closeable {
    private var decoder: PcmSource? = try { open(uri) } catch (e: Exception) { Log.w("AMAudio", "Cannot decode $uri for export", e); null }
    val readable: Boolean get() = decoder != null
    val durationUs: Long get() = decoder?.durationUs ?: -1
    private var rate = 0
    private var buf = ShortArray(0)
    private var start = 0L
    private var end = 0L
    private var eof = false
    private var positioned = false
    private var emptyFrom = Double.POSITIVE_INFINITY

    private inline fun <T> decoding(fallback: T, block: (PcmSource) -> T): T {
        val d = decoder ?: return fallback
        return try {
            block(d)
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AMAudio", "Cannot decode $uri for export", e)
            decoder = null
            runCatching { d.close() }
            lost()
            fallback
        }
    }

    fun open(posMs: Double): Int {
        if (positioned) return rate
        if (posMs >= emptyFrom) return 0
        return decoding(0) { d ->
            val fromMs = (posMs - LayerStream.LEAD_MS).coerceAtLeast(0.0)
            d.seek((fromMs * 1000).toLong())
            val first = d.next()
            if (first == null) {
                emptyFrom = posMs
                return@decoding 0
            }
            positioned = true
            rate = first.rate
            start = Math.round(fromMs * rate / 1000.0)
            end = start
            append(first)
            rate
        }
    }

    fun window(base: Long, frames: Int, out: FloatArray) {
        if (rate > 0) decoding(Unit) { d ->
            val from = maxOf(base, 0L)
            if (from < start || from > end + 2L * rate) {
                start = maxOf(from - 256, 0L); end = start; eof = false
                d.seek((start * 1_000_000L / rate))
            }
            while (end < base + frames && !eof) { val c = d.next(); if (c == null) eof = true else append(c) }
            val drop = minOf(from - 32768 - start, end - start)
            if (drop > 0) {
                System.arraycopy(buf, (2 * drop).toInt(), buf, 0, (2 * (end - start - drop)).toInt())
                start += drop
            }
        }
        for (i in 0 until frames) {
            val abs = base + i
            if (abs < 0 || abs < start || abs >= end) { out[2 * i] = 0f; out[2 * i + 1] = 0f; continue }
            val at = (2 * (abs - start)).toInt()
            out[2 * i] = buf[at] / 32768f
            out[2 * i + 1] = buf[at + 1] / 32768f
        }
    }

    private fun append(c: PcmChunk) {
        if (bounded) require(c.rate in 8000..192000 && c.frames in 1..min(131072, c.pcm.size / 2) && c.ptsUs in -60_000_000L..10_000_000_000_000L)
        val a = (c.ptsUs * c.rate + 500_000L) / 1_000_000L
        var off = 0
        var n = c.frames
        if (a + n <= end) return
        if (a < end) { off = (end - a).toInt(); n -= off }
        else if (a - end > 64) { if (a - end <= 3L * rate) add(null, 0, (a - end).toInt()) else { start = a; end = a } }
        add(c.pcm, off, n)
    }

    private fun add(src: ShortArray?, off: Int, count: Int) {
        if (bounded) require(end - start + count <= 524288)
        val needed = (2 * (end - start + count)).toInt()
        if (buf.size < needed) buf = buf.copyOf(maxOf(needed, buf.size * 2))
        val at = (2 * (end - start)).toInt()
        if (src == null) java.util.Arrays.fill(buf, at, at + 2 * count, 0.toShort()) else System.arraycopy(src, 2 * off, buf, at, 2 * count)
        end += count
    }

    override fun close() { decoder?.close() }
}
