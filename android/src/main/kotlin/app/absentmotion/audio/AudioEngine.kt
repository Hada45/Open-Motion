package app.absentmotion.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import app.absentmotion.export.ExportAudio
import app.absentmotion.model.Scene
import kotlin.math.abs
import kotlin.math.max

class AudioEngine(context: Context) {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var clips: List<AudioClip> = emptyList()
    private val streams = HashMap<Long, LayerStream>()
    private val sounds = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    @Volatile private var session: Session? = null
    @Volatile private var closed = false
    @Volatile private var releasing = false
    private val releaseIdle = Runnable { if (session?.stopRequested != false) closeStreams() }

    @Volatile var quality = Resampler.ULTRA

    @Volatile var log = false

    @Volatile var muted = false

    val mix = LiveMix()

    val level: Float get() = mix.master

    @Volatile private var shownFrame = -1
    @Volatile private var shownMs = 0

    @Volatile var interrupted = false
        private set
    private val manager = this.context.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(ATTRIBUTES)
        .setOnAudioFocusChangeListener({ change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) interrupt()
        }, main).build()
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) interrupt() }
    }
    private var listening = false

    private fun interrupt() {
        interrupted = true
        session?.halt()
        mix.master(0f, 0f)
    }

    private fun listen(on: Boolean) {
        if (on) {
            if (!listening) listening = runCatching {
                androidx.core.content.ContextCompat.registerReceiver(context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
            }.isSuccess
        } else {
            if (listening) runCatching { context.unregisterReceiver(noisy) }
            listening = false
            runCatching { manager?.abandonAudioFocusRequest(focus) }
        }
    }

    @Volatile private var lastScene: Scene? = null
    private val rebuild = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "am-audio-scene").apply { isDaemon = true } }
    private val rebuildLock = Any()
    private var pendingScene: Scene? = null
    private var builtScene: Scene? = null
    private var sceneGeneration = 0L
    private val blipsReady: () -> Unit = { main.post { lastScene?.let(::setScene) } }

    init {
        TextBlips.dir = java.io.File(this.context.cacheDir, "text-blips")
        TextBlips.context = this.context
        TextBlips.listeners += blipsReady
        ExportAudio.mixFor = { scene, rate -> OfflineMix.of(this.context, scene, Resampler.ULTRA, rate) }
    }

    fun setScene(scene: Scene) {
        if (closed) return
        lastScene = scene
        synchronized(rebuildLock) {
            pendingScene = scene
            sceneGeneration++
        }
        if (!rebuild.isShutdown) runCatching { rebuild.execute { drainScene() } }
    }

    private fun drainScene() {
        while (!closed) {
            val (scene, generation) = synchronized(rebuildLock) {
                val next = pendingScene ?: return
                pendingScene = null
                next to sceneGeneration
            }
            val prepared = AudioClip.of(scene, wait = false)
            if (closed) return
            val publish = synchronized(rebuildLock) {
                if (generation != sceneGeneration) false
                else {
                    clips = prepared
                    builtScene = scene
                    true
                }
            }
            if (publish) installSounds(prepared)
        }
    }

    private fun installSounds(next: List<AudioClip>) {
        for (clip in next) if (sounds.putIfAbsent(clip.uri, true) == null) {
            if (sounds.size > 256) sounds.clear()
            probe.execute { sounds[clip.uri] = OfflineMix.hasSoundTrack(context, clip.uri) }
        }
    }

    private fun ensureLatestClips() {
        val scene = synchronized(rebuildLock) {
            pendingScene ?: lastScene?.takeIf { it.node !== builtScene?.node }
        } ?: return
        val generation = synchronized(rebuildLock) { sceneGeneration }
        val prepared = AudioClip.of(scene, wait = false)
        val publish = synchronized(rebuildLock) {
            if (generation != sceneGeneration) false
            else {
                pendingScene = null
                clips = prepared
                builtScene = scene
                true
            }
        }
        if (publish) installSounds(prepared)
    }

    fun play(startMs: Double, speed: Double = 1.0): Boolean {
        ensureLatestClips()
        val previous = session
        previous?.halt()
        if (closed || !clips.audibleAfter(startMs, sounds::get)) { session = null; listen(false); return false }
        if (manager?.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_FAILED) { session = null; listen(false); return false }
        interrupted = false
        listen(true)
        main.removeCallbacks(releaseIdle)
        releasing = false
        synchronized(streams) { streams.dropFailed() }
        session = Session(startMs, speed, previous).also { it.start() }
        return true
    }

    fun stop() {
        session?.halt()
        listen(false)
        mix.master(0f, 0f)
        main.removeCallbacks(releaseIdle)
        main.postDelayed(releaseIdle, IDLE_MS)
    }

    fun frameShown(frame: Int, ms: Int) { shownFrame = frame; shownMs = ms }

    fun positionMs(): Double? = session?.let { s -> s.clock.positionMs()?.let(s.pace::projectMs) }

    fun changeSpeed(speed: Double) { session?.pace?.wanted = speed }

    fun release() {
        releasing = true
        val running = session
        running?.halt()
        listen(false)
        mix.master(0f, 0f)
        mix.restart()
        main.removeCallbacks(releaseIdle)
        if (running == null || !running.isAlive) closeStreams()
    }

    fun close() {
        closed = true
        rebuild.shutdownNow()
        synchronized(rebuildLock) { pendingScene = null }
        TextBlips.listeners -= blipsReady
        lastScene = null
        clips = emptyList()
        release()
    }

    private fun closeStreams() = synchronized(streams) {
        streams.values.forEach { it.close() }
        streams.clear()
    }

    private inner class Session(val startMs: Double, speed: Double, @Volatile private var previous: Session?) : Thread("am-audio-mixer") {
        @Volatile var stopRequested = false
        val pace = PlaySpeed(startMs, speed)
        val rate = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC).takeIf { it > 0 } ?: 48_000
        val clock = AudioClock(startMs, rate).apply { submittedFrames = 0 }
        private val rack = FxRack(rate)
        private val limiter = FullScale
        private val outputLock = Any()
        private var output: AudioTrack? = null

        fun halt() {
            synchronized(outputLock) {
                if (stopRequested) return
                clock.stop(System.nanoTime())
                stopRequested = true
                output?.let { track -> runCatching { track.pause(); track.flush() } }
            }
        }

        override fun run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            previous?.join()
            previous = null
            var track: AudioTrack? = null
            try {
                if (stopRequested) return
                val bytes = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
                val bufferFrames = max(bytes / 8, BLOCK * 6)
                track = AudioTrack.Builder()
                    .setAudioAttributes(ATTRIBUTES)
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setBufferSizeInBytes(bufferFrames * 8)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                synchronized(outputLock) {
                    if (stopRequested) return
                    output = track
                }
                preroll()
                val out = FloatArray(BLOCK * 2)
                var written = 0L
                repeat((minOf(bufferFrames, track.bufferSizeInFrames) / BLOCK - 1).coerceAtLeast(3)) {
                    if (stopRequested) return
                    mixBlock(out, pace.block(written, rate, BLOCK))
                    if (!writeAll(track, out)) return
                    written += BLOCK
                    clock.submittedFrames = written
                }
                clock.route = track.routedDevice?.id ?: 0
                clock.latencyNs = AudioClock.learned[clock.route] ?: AudioClock.outputLatency(track, rate)
                synchronized(outputLock) {
                    if (stopRequested) return
                    track.play()
                    clock.wallStart = System.nanoTime()
                }
                var measured = false
                val pending = ArrayDeque<Pair<Long, Double>>()
                val stamp = AudioTimestamp()
                while (!stopRequested) {
                    keepStreams(pace.next, LayerStream.SOON_MS * max(1.0, pace.speed), if (written / BLOCK % 5 == 0L) 1 else 0)
                    val t0 = pace.block(written, rate, BLOCK)
                    mixBlock(out, t0)
                    if (!writeAll(track, out)) break
                    if (log) pending.addLast(written to t0)
                    written += BLOCK
                    clock.submittedFrames = written
                    if (track.getTimestamp(stamp) && stamp.framePosition >= 0) {
                        clock.stamp(stamp.framePosition, stamp.nanoTime)
                        if (log && !measured && stamp.framePosition > 0) {
                            measured = true
                            Log.i("AMAudio", "output latency estimate=%.1fms measured=%.1fms".format(clock.latencyNs / 1e6, (AudioClock.learned[clock.route] ?: -1L) / 1e6))
                        }
                        while (pending.isNotEmpty() && pending.first().first <= stamp.framePosition) {
                            val (frame, ms) = pending.removeFirst()
                            val plays = stamp.nanoTime + (frame - stamp.framePosition) * 1_000_000_000L / rate
                            Log.i("AMAudio", "block projectMs=%.3f playheadFrame=%d playheadMs=%d trackFrame=%d timestamp=%d@%d late=%.1fms".format(
                                ms, shownFrame, shownMs, frame, stamp.framePosition, stamp.nanoTime, (System.nanoTime() - plays) / 1e6))
                        }
                    }
                }
            } catch (e: Exception) {
                if (stopRequested) return
                Log.w("AMAudio", "Audio stream failed", e)
                clock.failed = true
                if (clock.wallStart == 0L) clock.wallStart = System.nanoTime()
                while (!stopRequested) Thread.sleep(20)
            } finally {
                synchronized(outputLock) {
                    output = null
                    runCatching { track?.release() }
                }
                rack.close()
                mix.master(0f, 0f)
                if (releasing) closeStreams()
            }
        }

        private fun preroll() {
            val deadline = System.nanoTime() + 1_500_000_000L
            while (!stopRequested && System.nanoTime() < deadline) {
                keepStreams(startMs, LayerStream.FIRST_MS)
                val ready = clips.all { clip ->
                    if (clip.endMs <= startMs || clip.startMs >= startMs + LayerStream.FIRST_MS) return@all true
                    stream(clip)?.let { clip.resolveDuration(it.durationUs) }
                    val pos = clip.wrap(clip.mediaAt(max(startMs, clip.startMs.toDouble())))
                    if (pos < clip.inMs || pos >= clip.outMs) return@all true
                    stream(clip)?.prepare(pos) ?: true
                }
                if (ready) break
                Thread.sleep(5)
            }
            synchronized(streams) { streams.values.forEach { it.restart() } }
        }

        private fun writeAll(track: AudioTrack, block: FloatArray): Boolean {
            var offset = 0
            while (offset < block.size && !stopRequested) {
                val n = track.write(block, offset, block.size - offset, AudioTrack.WRITE_BLOCKING)
                check(n >= 0) { "AudioTrack.write returned $n" }
                offset += n
            }
            return !stopRequested
        }

        private fun mixBlock(out: FloatArray, t0: Double) {
            mixStreams(clips, out, BLOCK, t0, rate, quality, rack, pace.speed, ::stream)
            limiter.process(out, BLOCK)
            mix.measure(out, BLOCK)
            if (muted) out.fill(0f, 0, 2 * BLOCK)
        }
    }

    private fun stream(clip: AudioClip): LayerStream? = synchronized(streams) { streams[clip.id]?.takeIf { it.uri == clip.uri } }

    private fun keepStreams(t0: Double, soonMs: Double, later: Int = 0) = synchronized(streams) {
        streams.keepFor(clips, t0, { sounds[it] == false }, soonMs, later) { PcmDecoder(context, it.uri) }
    }

    private companion object {
        const val BLOCK = 1024
        const val IDLE_MS = 8000L
        val probe: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "am-audio-probe").apply { isDaemon = true } }
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    }
}

internal class AudioClock(private val startMs: Double, private val rate: Int) {
    private class Stamp(val frames: Long, val nanos: Long)
    @Volatile private var stamp: Stamp? = null
    @Volatile private var stoppedAt = 0L
    @Volatile private var reached = startMs
    @Volatile var wallStart = 0L
    @Volatile var failed = false
    @Volatile var submittedFrames = Long.MAX_VALUE
    @Volatile var latencyNs = -1L
    @Volatile var route = 0
    @Volatile private var measured = false
    @Volatile private var settled = false
    private var seenAt = 0L

    fun stamp(frames: Long, nanos: Long) {
        val steady = frames >= rate / 2
        if (frames > 0 && wallStart > 0 && !failed && (!measured || steady && !settled)) {
            learned[route] = startLatency(frames, nanos, wallStart, rate)
            measured = true
            settled = steady
        }
        stamp = Stamp(frames, nanos)
    }

    fun stop(now: Long) { if (stoppedAt == 0L) stoppedAt = now }

    @Synchronized fun positionMs(now: Long = System.nanoTime()): Double? {
        val at = stoppedAt.takeIf { it != 0L } ?: now
        val s = stamp
        val began = wallStart
        val lag = if (failed) 0L else latencyNs
        val ms = when {
            s != null -> startMs + (s.frames + (at - s.nanos) * rate / 1e9).coerceAtLeast(0.0) * 1000.0 / rate
            began > 0 && (lag >= 0 || at - began > 1_500_000_000L) -> startMs + (at - began - lag.coerceAtLeast(0)).coerceAtLeast(0) / 1e6
            else -> return null
        }
        val limit = if (failed) Double.MAX_VALUE else startMs + submittedFrames * 1000.0 / rate
        val passed = ((at - seenAt) / 1e6).coerceAtLeast(0.0)
        seenAt = at
        val even = reached + passed
        val off = minOf(ms, limit) - even
        val eased = if (reached > startMs && abs(off) < EASED_MS) even + (off * minOf(1.0, passed / EASED_MS)).coerceIn(-EASE * passed, EASE * passed) else even + off
        return maxOf(minOf(eased, limit), reached).also { reached = it }
    }

    companion object {
        private const val EASED_MS = 200.0
        private const val EASE = 0.15
        const val MAX_LATENCY_NS = 1_000_000_000L
        val learned = java.util.concurrent.ConcurrentHashMap<Int, Long>()

        fun startLatency(frames: Long, nanos: Long, wallStart: Long, rate: Int): Long =
            (nanos - frames * 1_000_000_000L / rate - wallStart).coerceIn(0L, MAX_LATENCY_NS)

        fun outputLatency(track: AudioTrack, rate: Int): Long = runCatching {
            val ms = AudioTrack::class.java.getMethod("getLatency").invoke(track) as Int
            (ms * 1_000_000L - track.bufferSizeInFrames * 1_000_000_000L / rate).coerceIn(0L, MAX_LATENCY_NS)
        }.getOrDefault(-1L)
    }
}
