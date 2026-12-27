package app.absentmotion.audio

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.absentmotion.export.ExportAudio
import app.absentmotion.model.Scene
import kotlin.math.max

class AudioEngine(context: Context) {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var clips: List<AudioClip> = emptyList()
    private val streams = HashMap<Long, LayerStream>()
    private val sounds = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val versions = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val checking = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val output = DeskOutput()
    @Volatile private var session: Session? = null
    @Volatile private var closed = false
    @Volatile private var releasing = false
    private val releaseIdle = Runnable { if (session?.stopRequested != false) { closeStreams(); closeOutput() } }

    @Volatile var quality = Resampler.ULTRA

    @Volatile var log = false

    @Volatile var muted = false

    val mix = LiveMix()

    val level: Float get() = mix.master

    @Volatile private var shownFrame = -1
    @Volatile private var shownMs = 0

    @Volatile var interrupted = false
        private set

    @Volatile private var lastScene: Scene? = null
    private val asked = java.util.concurrent.atomic.AtomicLong()
    private val queued = java.util.concurrent.atomic.AtomicBoolean()
    private val building = Any()
    private var built = 0L
    private val builder = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "am-audio-scene").apply { isDaemon = true } }
    private val blipsReady: () -> Unit = { main.post { lastScene?.let(::setScene) } }

    init {
        TextBlips.dir = java.io.File(this.context.cacheDir, "text-blips")
        TextBlips.context = this.context
        TextBlips.listeners += blipsReady
        ExportAudio.mixFor = { scene, rate -> OfflineMix.of(this.context, scene, Resampler.ULTRA, rate) }
        DeskOutput.warm()
    }

    fun setScene(scene: Scene) {
        if (closed) return
        lastScene = scene
        asked.incrementAndGet()
        if (queued.compareAndSet(false, true)) runCatching { builder.execute { queued.set(false); buildClips() } }
    }

    private fun buildClips() = synchronized(building) {
        val version = asked.get()
        val scene = lastScene
        if (closed || scene == null || version == built) return@synchronized
        val next = AudioClip.of(scene, wait = false)
        clips = next
        built = version
        for (clip in next) {
            sounds.putIfAbsent(clip.uri, true)
            if (checking.add(clip.uri)) probe.execute {
                checking.remove(clip.uri)
                val version = runCatching { android.net.Uri.parse(clip.uri).toFile()?.let { it.lastModified() * 31 + it.length() } }.getOrNull() ?: 0L
                if (versions.put(clip.uri, version) != version) sounds[clip.uri] = OfflineMix.hasSoundTrack(context, clip.uri)
            }
        }
    }

    fun play(startMs: Double, speed: Double = 1.0): Boolean {
        buildClips()
        val previous = session
        previous?.halt()
        if (closed || !clips.audibleAfter(startMs, sounds::get)) { session = null; return false }
        interrupted = false
        main.removeCallbacks(releaseIdle)
        releasing = false
        synchronized(streams) { streams.dropFailed() }
        session = Session(startMs, speed, previous).also { it.start() }
        return true
    }

    fun stop() {
        session?.halt()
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
        mix.master(0f, 0f)
        mix.restart()
        main.removeCallbacks(releaseIdle)
        if (running == null || !running.isAlive) {
            closeStreams()
            closeOutput()
        }
    }

    fun close() {
        closed = true
        TextBlips.listeners -= blipsReady
        builder.shutdown()
        lastScene = null
        clips = emptyList()
        release()
    }

    private fun closeStreams() = synchronized(streams) {
        streams.values.forEach { it.close() }
        streams.clear()
    }

    private fun closeOutput() = output.close()

    private inner class Session(val startMs: Double, speed: Double, @Volatile private var previous: Session?) : Thread("am-audio-mixer") {
        @Volatile var stopRequested = false
        val pace = PlaySpeed(startMs, speed)
        val rate = DeskOutput.nativeRate
        val clock = DeskClock(startMs, rate).apply { submittedFrames = 0 }
        private val rack = FxRack(rate)
        private val limiter = FullScale

        init { priority = MAX_PRIORITY; isDaemon = true }

        fun halt() {
            clock.stop(System.nanoTime())
            stopRequested = true
            output.stop()
        }

        override fun run() {
            previous?.join()
            previous = null
            try {
                if (stopRequested) return
                keepStreams(startMs, LayerStream.FIRST_MS)
                output.open()
                if (stopRequested) { output.stop(); return }
                clock.latencyNs = DeskOutput.latencyNs()
                preroll()
                val out = FloatArray(BLOCK * 2)
                var written = 0L
                clock.base = output.written
                repeat(PRIME) {
                    if (stopRequested) return
                    mixBlock(out, pace.block(written, rate, BLOCK))
                    if (stopRequested || !output.write(out, BLOCK)) return
                    written += BLOCK
                    clock.submittedFrames = written
                }
                clock.wallStart = System.nanoTime()
                clock.observe(output.position(), System.nanoTime())
                while (!stopRequested) {
                    keepStreams(pace.next, LayerStream.SOON_MS * max(1.0, pace.speed), if (written / BLOCK % 5 == 0L) 1 else 0)
                    val t0 = pace.block(written, rate, BLOCK)
                    mixBlock(out, t0)
                    if (stopRequested || !output.write(out, BLOCK)) break
                    written += BLOCK
                    clock.submittedFrames = written
                    clock.observe(output.position(), System.nanoTime())
                    if (log) Log.i("AMAudio", "block projectMs=%.3f playheadFrame=%d playheadMs=%d clockMs=%.3f".format(java.util.Locale.ROOT, t0, shownFrame, shownMs, clock.positionMs() ?: -1.0))
                }
            } catch (e: Exception) {
                if (stopRequested) return
                Log.e("AMAudio", "Audio stream failed", e)
                clock.failed = true
                if (clock.wallStart == 0L) clock.wallStart = System.nanoTime()
                output.close()
                while (!stopRequested) sleep(20)
            } finally {
                rack.close()
                mix.master(0f, 0f)
                if (releasing) { closeStreams(); closeOutput() }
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
                sleep(2)
            }
            synchronized(streams) { streams.values.forEach { it.restart() } }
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
        const val BLOCK = 512
        val PRIME = if (app.absentmotion.desk.DeskOs.windows) 3 else 2
        const val IDLE_MS = 8000L
        val probe: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "am-audio-probe").apply { isDaemon = true } }
    }
}
