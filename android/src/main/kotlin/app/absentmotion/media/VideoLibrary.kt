package app.absentmotion.media

import android.content.Context
import android.graphics.Bitmap
import app.absentmotion.ai.AiSmooth
import app.absentmotion.ai.argb
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import app.absentmotion.R
import app.absentmotion.engine.EngineThread
import app.absentmotion.engine.VideoPicture
import app.absentmotion.export.ExportError
import app.absentmotion.export.exportCheck
import app.absentmotion.i18n.AppText
import app.absentmotion.i18n.txt
import app.absentmotion.export.FrameInterpolation
import app.absentmotion.export.MotionBlur
import app.absentmotion.export.SmoothLevel
import app.absentmotion.export.Smoothing
import app.absentmotion.model.FramePair
import app.absentmotion.model.Layer
import app.absentmotion.model.MoshPlan
import app.absentmotion.model.moshPlan
import app.absentmotion.model.Scene
import app.absentmotion.model.exportFrameMs
import app.absentmotion.model.feedbackStep
import app.absentmotion.model.feedbackTrail
import app.absentmotion.model.localMs
import app.absentmotion.model.mediaName
import app.absentmotion.model.needs
import app.absentmotion.model.pairAround
import app.absentmotion.model.VideoTiming
import app.absentmotion.model.videoTimeUs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object DebugFrameInterpolation {
    @Volatile var divisor = 4
    @Volatile var levels = 5
    @Volatile var iterations = 6
    @Volatile var warps = 1
    @Volatile var alpha = 0.15f
    @Volatile var fuse = 4

    internal fun params() = floatArrayOf(divisor.toFloat(), levels.toFloat(), iterations.toFloat(), warps.toFloat(), alpha, fuse.toFloat())
}

internal fun videoUnavailable(name: String, failure: Exception?): ExportError = (failure as? ExportError)?.takeIf { it.text.id == R.string.media_error_video_unavailable }
    ?: ExportError(txt(R.string.media_error_video_unavailable, listOf("$name:", (failure as? ExportError)?.text ?: txt(R.string.media_error_read_frames))))

internal class VideoHolds {
    private val holds = java.util.concurrent.atomic.AtomicInteger()
    private val active = java.util.concurrent.atomic.AtomicInteger()
    val held: Boolean get() = holds.get() > 0
    val exporting: Boolean get() = active.get() > 0

    fun hold(export: Boolean): Int {
        holds.incrementAndGet()
        return if (export) active.getAndIncrement() else active.get()
    }

    fun release(export: Boolean) {
        holds.decrementAndGet()
        if (export) active.decrementAndGet()
    }

    fun closes(others: Int): Boolean = held && (if (others >= 0) others else active.get()) <= 0

    fun reset(): Boolean {
        active.set(0)
        return holds.getAndSet(0) > 0
    }
}

class VideoLibrary(context: Context, private val engine: EngineThread) {
    private val context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requests = Channel<Request>(Channel.CONFLATED)
    private val lock = Mutex()
    private val sessions = java.util.concurrent.ConcurrentHashMap<Long, Session>()
    private val sharedSmooth = HashMap<SmoothLevel, Pair<AiSmooth, Int>>()

    private suspend fun takeSmooth(level: SmoothLevel): AiSmooth {
        synchronized(sharedSmooth) {
            sharedSmooth[level]?.let { (model, users) -> sharedSmooth[level] = model to users + 1; return model }
        }
        val made = AiSmooth.open(context, level)
        synchronized(sharedSmooth) {
            sharedSmooth[level]?.let { (model, users) -> sharedSmooth[level] = model to users + 1; made.close(); return model }
            sharedSmooth[level] = made to 1
        }
        return made
    }

    private fun giveSmooth(model: AiSmooth) {
        val last = synchronized(sharedSmooth) {
            val (held, users) = sharedSmooth[model.level] ?: return@synchronized true
            when {
                held !== model -> true
                users <= 1 -> { sharedSmooth.remove(model.level); true }
                else -> { sharedSmooth[model.level] = held to users - 1; false }
            }
        }
        if (last) model.close()
    }
    private data class PooledDecoder(val uri: String, val version: String?, val generation: Int, val decoder: VideoDecoder)
    private val spareLock = Any()
    private val spareDecoders = ArrayDeque<PooledDecoder>()
    private val installed = java.util.concurrent.ConcurrentHashMap<Long, PreviewVideoStamp>()
    private val unshown = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var latest: Request? = null
    @Volatile private var paused = false
    @Volatile private var closed = false
    @Volatile private var leadMs = 0.0
    private val holds = VideoHolds()
    private data class Request(
        val scene: Scene, val timeMs: Int, val playing: Boolean,
        val smoothing: Smoothing = Smoothing(), val fps: Int = 0, val warm: Boolean = false,
    ) { val born = System.nanoTime(); var alone = false }

    init {
        scope.launch {
            for (request in requests) lock.withLock {
                if (paused || holds.held || request !== latest) return@withLock
                if (proxiesFor !== request.scene.node || proxySettings != VideoProxies.settings.value) {
                    proxiesFor = request.scene.node
                    proxySettings = VideoProxies.settings.value
                    request.scene.backwardVideoUris().forEach { VideoProxies.requestBackward(context, it) }
                    request.scene.videoUris().forEach { VideoProxies.request(context, it) }
                }
                reconcile(request)
                request.alone = visible(request).oneAt(request.timeMs)
                for (layer in visible(request)) sessions[layer.layer.id]?.request(request, layer)
            }
        }
    }

    private var proxiesFor: Any? = null
    private var proxySettings = -1

    fun update(scene: Scene, timeMs: Int, playing: Boolean = false) {
        if (closed) return
        val next = Request(scene, timeMs, playing, warm = app.absentmotion.engine.NativeEngine.nativeMemoryState() < 2)
        if (latest == next) return
        latest = next
        if (!paused) requests.trySend(next)
    }

    @Volatile private var shown: Pair<Request, List<VideoSample>>? = null

    private fun visible(request: Request) = shown?.takeIf { it.first === request }?.second ?: request.scene.videoSamples(request.timeMs, request.playing, request.warm).also { shown = request to it }

    private fun parkSpareDecoder(source: String?, version: String?, generation: Int, decoder: VideoDecoder?) {
        if (decoder == null) return
        if (source == null || closed || generation != engine.generation) {
            runCatching { decoder.close() }
            return
        }
        var evicted: VideoDecoder? = null
        synchronized(spareLock) {
            if (closed) {
                evicted = decoder
            } else {
                spareDecoders.addLast(PooledDecoder(source, version, generation, decoder))
                if (spareDecoders.size > if (app.absentmotion.engine.NativeEngine.nativeMemoryState() > 0) 1 else MAX_SPARE_DECODERS) evicted = spareDecoders.removeFirst().decoder
            }
        }
        evicted?.let { runCatching { it.close() } }
    }

    private fun takeSpareDecoder(source: String, version: String?, generation: Int): VideoDecoder? = synchronized(spareLock) {
        val index = spareDecoders.indexOfLast { it.uri == source && it.version == version && it.generation == generation }
        if (index >= 0) spareDecoders.removeAt(index).decoder else null
    }

    private fun clearSpareDecoders() {
        val toClose = synchronized(spareLock) { spareDecoders.toList().also { spareDecoders.clear() } }
        toClose.forEach { runCatching { it.decoder.close() } }
    }

    private suspend fun reconcile(request: Request, pool: Boolean = request.playing) {
        val wanted = visible(request).associateBy { it.layer.id }
        for ((id, session) in sessions.toMap()) {
            if (wanted[id]?.layer?.mediaFill?.uri != session.uri) {
                sessions.remove(id)
                session.close(pool = pool)
            }
        }
        for ((id, layer) in wanted) sessions.getOrPut(id) { Session(id, layer.layer.mediaFill!!.uri) }
    }

    suspend fun <T> withExact(
        scene: Scene, timeMs: Int, smoothing: Smoothing = Smoothing(), fps: Int = 0, draw: suspend () -> T,
    ): T = lock.withLock {
        paused = true
        try {
            val request = Request(scene, timeMs, false, smoothing, fps)
            reconcile(request, pool = true)
            val wanted = visible(request)
            wanted.forEach { installed.remove(it.layer.id) }
            if (wanted.isNotEmpty()) withContext(Dispatchers.IO) {
                wanted.map { layer -> async { sessions.getValue(layer.layer.id).exact(request, layer) } }.awaitAll()
            }
            draw()
        } finally {
            paused = false
            latest?.let { requests.trySend(it) }
        }
    }

    fun previewReady(scene: Scene, timeMs: Int, playing: Boolean): Boolean =
        scene.videoSamples(timeMs, playing, warm = false).all { sample ->
            val uri = sample.layer.mediaFill?.uri
            uri == null || scene.isMissing(uri) || sessions[sample.layer.id]?.failed == true ||
                installed[sample.layer.id]?.matches(scene, timeMs, playing) == true
        }

    fun previewShown(scene: Scene, timeMs: Int, playing: Boolean): Boolean =
        scene.videoSamples(timeMs, playing, warm = false).all { sample ->
            val uri = sample.layer.mediaFill?.uri
            uri == null || scene.isMissing(uri) || sessions[sample.layer.id]?.failed == true ||
                installed[sample.layer.id]?.uri == uri
        }

    fun refresh() { latest?.let { requests.trySend(it) } }

    fun resumePreview() { if (latest?.let { requests.trySend(it) } == null) suspendPreview() }

    fun trim(): Job = scope.launch {
        lock.withLock {
            if (holds.held) return@withLock
            val now = latest?.let { request -> request.scene.videoSamples(request.timeMs, request.playing, warm = false).map { it.layer.id }.toSet() }.orEmpty()
            for ((id, session) in sessions.toMap()) if (id !in now) { sessions.remove(id); session.close() }
            clearSpareDecoders()
        }
    }

    private val freeDecoders: () -> Unit = { runBlocking { rest() } }

    init { VideoProxies.freeDecoders = freeDecoders }

    private suspend fun rest() = lock.withLock {
        if (holds.held || VideoProxies.playing) return@withLock
        clearSpareDecoders()
        sessions.values.forEach { it.rest() }
    }

    fun hold(active: Boolean = false): Job {
        val others = holds.hold(active)
        VideoProxies.paused = true
        return settle(others)
    }

    fun release(active: Boolean = false): Job {
        holds.release(active)
        return settle()
    }

    fun settle(): Job = settle(-1)

    private fun settle(others: Int): Job = scope.launch {
        lock.withLock {
            if (holds.held) {
                if (holds.closes(others)) {
                    sessions.values.forEach { it.close() }
                    sessions.clear()
                    clearSpareDecoders()
                }
            } else {
                VideoProxies.paused = false
                proxiesFor = null
                val now = latest
                if (now != null) requests.trySend(now)
                else { sessions.values.forEach { it.close() }; sessions.clear(); clearSpareDecoders() }
            }
        }
    }

    fun suspendPreview() {
        latest = null
        scope.launch {
            lock.withLock {
                if (latest == null && !holds.exporting) { sessions.values.forEach { it.close() }; sessions.clear(); clearSpareDecoders() }
            }
        }
    }

    suspend fun retry() = lock.withLock {
        VideoProxies.forgetChecks()
        proxiesFor = null
        for ((id, session) in sessions.toMap()) {
            if (session.failed || session.generation != engine.generation || session.version != fileVersion(context.contentResolver, Uri.parse(session.uri))) {
                sessions.remove(id)
                session.close()
            }
        }
        clearSpareDecoders()
        latest?.let { requests.trySend(it) }
    }

    suspend fun close() {
        closed = true; latest = null
        if (VideoProxies.freeDecoders === freeDecoders) VideoProxies.freeDecoders = null
        if (holds.reset()) VideoProxies.paused = false
        requests.close()
        lock.withLock { sessions.values.forEach { it.close() }; sessions.clear(); clearSpareDecoders() }
        scope.cancel()
    }

    private companion object {
        const val MAX_LEAD_MS = 100.0
        const val RETRY_NS = 1_000_000_000L
        const val MAX_RETRIES = 3
        const val SMALL_KEEP_NS = 250_000_000L
        const val SHARP_AFTER_MS = 200L
        const val SHARP_KEEP_MS = 1500L
        const val MAX_SPARE_DECODERS = 4
        const val MANY_VIDEOS = 8
    }

    private inner class Session(val id: Long, val uri: String) {
        private val decoderLock = Mutex()
        private val queue = Channel<Triple<Request, VideoSample, Boolean>>(Channel.CONFLATED)
        private var sharpJob: Job? = null
        private var sharpRest: Job? = null
        private var decoder: VideoDecoder? = null
        private var sharp: VideoDecoder? = null
        private var publishedSharp = false
        private var publishedSmall = false
        private var publishedAt = 0L
        private var source: String? = null
        private var proxy: String? = null
        private var exactCopy: String? = null
        private var proxyRevision = -1
        val generation = engine.generation
        val version = fileVersion(context.contentResolver, Uri.parse(uri))
        @Volatile private var retryAt = 0L
        @Volatile private var failures = 0
        val failed get() = retryAt != 0L
        @Volatile private var stopped = false
        @Volatile private var keepDecoder = false
        private var publishedPts: Long? = null
        private var publishedMix: Pair<SmoothFrame, Smoothing>? = null
        private var publishedMosh: Pair<List<Long>, List<Float>>? = null
        private val held = mutableSetOf<Long>()
        private var trailing = false
        private var aiSmooth: AiSmooth? = null
        private var aiReader: Pair<String, FrameReader>? = null
        private val aiFrames = HashMap<Long, Pair<IntArray, Pair<Int, Int>>>()
        private var aiOut: IntArray? = null
        private var aiBitmap: Bitmap? = null
        private var aiFailed = false
        private val worker = scope.launch {
            try {
                for ((request, layer, full) in queue) {
                    if (paused || stopped) continue
                    if (full) {
                        if (latest !== request) { latest?.let { requests.trySend(it) }; continue }
                        try { decode(request, layer, exact = false, full = true) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) {
                            Log.w("AMVideo", "Cannot show the full-quality frame of $uri layer $id", e)
                            decoderLock.withLock { sharp?.close(); sharp = null }
                        }
                        sharpRest?.cancel()
                        sharpRest = scope.launch {
                            delay(SHARP_KEEP_MS)
                            decoderLock.withLock { sharp?.close(); sharp = null }
                        }
                        continue
                    }
                    try {
                        decode(request, layer, exact = false)
                        if (!request.playing && proxy != null && !publishedSharp) {
                            sharpJob?.cancel()
                            sharpJob = scope.launch {
                                delay(SHARP_AFTER_MS)
                                if (latest === request && !stopped) queue.trySend(Triple(request, layer, true))
                            }
                        }
                    }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        Log.w("AMVideo", "Cannot decode $uri layer $id", e)
                        decoderLock.withLock { decoder?.close(); decoder = null; sharp?.close(); sharp = null; retryAt = System.nanoTime() + RETRY_NS }
                        failedOnce(request, e)
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    decoderLock.withLock {
                        if (!keepDecoder) { decoder?.close(); decoder = null }
                        sharp?.close(); sharp = null
                    }
                }
            }
        }

        private fun failedOnce(request: Request, cause: Exception? = null) {
            engine.videoFrameReady()
            if (++failures <= MAX_RETRIES) scope.launch {
                delay(RETRY_NS / 1_000_000 + 10)
                if (!stopped) latest?.let { requests.trySend(it) }
            } else if (publishedPts == null && unshown.add(uri)) {
                val text = videoUnavailable(request.scene.mediaName(uri), cause).text
                Handler(Looper.getMainLooper()).post { Toast.makeText(context, AppText.get(text), Toast.LENGTH_LONG).show() }
            }
        }

        fun request(request: Request, sample: VideoSample) { queue.trySend(Triple(request, sample, false)) }
        suspend fun exact(request: Request, sample: VideoSample) {
            try { decode(request, sample, exact = true) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Log.w("AMVideo", "Cannot decode $uri layer $id at ${request.timeMs} ms", e)
                decoderLock.withLock { decoder?.close(); decoder = null }
                val copy = VideoProxies.ready(context, uri, version)?.takeIf { exactCopy == null }
                if (copy != null) try {
                    exactCopy = copy
                    decode(request, sample, exact = true)
                    Log.w("AMVideo", "Exporting $uri layer $id from its preview copy")
                    return
                } catch (again: CancellationException) { throw again }
                catch (again: Exception) {
                    Log.w("AMVideo", "Cannot decode the preview copy of $uri either", again)
                    decoderLock.withLock { decoder?.close(); decoder = null }
                }
                throw videoUnavailable(request.scene.mediaName(uri), e)
            }
        }

        private suspend fun decode(request: Request, sample: VideoSample, exact: Boolean, full: Boolean = false) = decoderLock.withLock {
            val source = show(request, sample, exact, full) ?: return@withLock
            trail(source, request, sample, exact)
        }

        private fun obsolete(request: Request, exact: Boolean): Boolean = !exact && latest.let { now ->
            paused || stopped || ((!request.playing || now?.playing != true) && now !== request) ||
                now.scene != request.scene || visible(now).none { it.layer.id == id }
        }

        private suspend fun trail(source: VideoDecoder, request: Request, sample: VideoSample, exact: Boolean) {
            val layer = sample.layer
            val times = layer.feedbackTrail(sample.timeMs, sample.scene, exact || request.playing)
            if (times == null) {
                if (trailing) { trailing = false; engine.videoTrail(uri, id, 0, LongArray(0), 1f, exact) }
                return
            }
            trailing = true
            val ahead = if (request.playing) (leadMs * (sample.track.timeAt(request.timeMs.toDouble(), false)?.rate ?: 1.0)).toInt() else 0
            fun stamp(ms: Int) = source.wantedPts(layer.videoTimeUs(ms, sample.scene))
            val shown = publishedPts ?: stamp(sample.timeMs.toInt())
            val missing = engine.videoTrail(uri, id, shown, LongArray(times.size) { stamp(times[it] + ahead) }, layer.feedbackStep(sample.timeMs, sample.scene), exact)
            if (missing.isEmpty() || (!exact && request.playing)) return
            var added = false
            for (pts in missing.sorted()) {
                if (obsolete(request, exact)) return
                val image = source.frame(pts, true) { obsolete(request, exact) } ?: run {
                    exportCheck(!exact) { txt(R.string.media_error_decode_frame, source.timestamps.frameNumber(pts)) }
                    continue
                }
                val kept = image.hardwareBuffer!!.use { engine.videoTrailFrame(uri, it, id, pts, exact, source.colorStandard, source.colorRange, image.cropRect) { !obsolete(request, exact) } }
                if (exact) exportCheck(kept) { txt(R.string.media_error_import_frame, source.timestamps.frameNumber(pts), uri) }
                if (kept) added = true
            }
            if (added && !exact && !obsolete(request, exact)) engine.videoFrameReady()
        }

        private suspend fun show(request: Request, sample: VideoSample, exact: Boolean, full: Boolean = false): VideoDecoder? {
            val layer = sample.layer
            if (stopped) {
                exportCheck(!exact) { txt(R.string.media_error_video_unavailable, uri) }
                return null
            }
            if (!exact && System.nanoTime() < retryAt) return null
            fun obsolete(): Boolean = obsolete(request, exact)
            fun abandoned(): Boolean = !exact && latest.let { now -> now == null || paused || stopped || visible(now).none { it.layer.id == id } }
            if (obsolete()) return null
            if (!exact && proxyRevision != VideoProxies.revision.value) {
                proxyRevision = VideoProxies.revision.value
                proxy = VideoProxies.ready(context, uri, version)
            }
            val wanted = if (exact) exactCopy ?: uri else proxy ?: uri
            if (full && wanted == uri) return null
            if (request.playing) { sharp?.close(); sharp = null }
            if (!full && this.source != wanted) { decoder?.close(); decoder = null; publishedPts = null; publishedMix = null; publishedMosh = null; publishedSharp = false }
            val source = if (full) sharp ?: VideoDecoder(context, uri).also { sharp = it } else decoder ?: open(wanted).also { decoder = it }
            fun ready() {
                if (exact) return
                installed[id] = PreviewVideoStamp(request.scene, request.timeMs, request.playing, uri)
                if (!obsolete()) engine.videoFrameReady()
            }
            val plan = layer.moshPlan(sample.timeMs, sample.scene)
            if (full && plan != null) return null
            if (plan != null && moshed(source, sample, plan, exact, ::abandoned)) {
                if (publishedMosh == null) return null
                ready()
                return source
            }
            if (exact && request.smoothing.active && mixed(source, request, sample)) return source
            val ahead = if (request.playing) leadMs * (sample.track.timeAt(request.timeMs.toDouble(), false)?.rate ?: 1.0) else 0.0
            val time = layer.videoTimeUs(minOf(sample.timeMs + ahead, maxOf(sample.timeMs, layer.endTime - 1.0)).toInt(), sample.scene)
            val pts = source.wantedPts(time)
            val largeEnough = !publishedSmall || request.playing && System.nanoTime() - publishedAt < SMALL_KEEP_NS
            if (publishedPts == pts && (publishedSharp || !full) && largeEnough) { ready(); return source }
            val seeks = source.seeks
            val image = source.frame(time, exact || !request.playing, !exact && request.playing && publishedPts != null && request.alone, ::obsolete) ?: (if (exact) source.frame(time, true, obsolete = ::obsolete) else null) ?: run {
                if (full) return null
                if (!exact && !obsolete()) {
                    retryAt = System.nanoTime() + RETRY_NS
                    failedOnce(request)
                }
                exportCheck(!exact) { txt(R.string.media_error_decode_frame, source.timestamps.frameNumber(pts)) }
                return null
            }
            return image.hardwareBuffer!!.use { buffer ->
                val picture = engine.setVideoPicture(uri, buffer, id, exact, source.colorStandard, source.colorRange, image.cropRect, request.playing, image::busy) { !obsolete() }
                val accepted = picture != VideoPicture.Refused
                if (exact) exportCheck(accepted) { txt(R.string.media_error_import_frame, source.timestamps.frameNumber(pts), uri) }
                if (accepted) {
                    publishedPts = if (source.late) source.shownPts else pts
                    publishedSharp = full
                    publishedSmall = picture == VideoPicture.Small
                    publishedAt = System.nanoTime()
                    publishedMix = null
                    publishedMosh = null
                    held.clear()
                    retryAt = 0L
                    failures = 0
                    ready()
                    if (!exact && request.playing && source.seeks == seeks && !source.late) leadMs = (leadMs * 0.8 + (System.nanoTime() - request.born) / 1e6 * 0.2).coerceIn(0.0, MAX_LEAD_MS)
                }
                source.takeIf { accepted }
            }
        }

        private fun share(): Int = if (app.absentmotion.engine.NativeEngine.nativeMemoryState() > 0) MANY_VIDEOS else (sessions.size + 2) / 3

        private fun open(wanted: String): VideoDecoder {
            takeSpareDecoder(wanted, version, generation)?.let {
                source = wanted
                return it
            }
            return try {
                VideoDecoder(context, wanted, share()).also { source = wanted }
            } catch (e: Exception) {
                if (wanted == uri) throw e
                Log.w("AMVideo", "Cannot open the preview copy of $uri, using the original", e)
                proxy = null
                takeSpareDecoder(uri, version, generation)?.let {
                    source = uri
                    return it
                }
                VideoDecoder(context, uri, share()).also { source = uri }
            }
        }

        private suspend fun mixed(source: VideoDecoder, request: Request, sample: VideoSample): Boolean {
            val layer = sample.layer
            if (request.fps <= 0) {
                Log.w("AMInterp", "Interpolation skipped: export frame rate is unavailable")
                return false
            }
            val stamps = source.timestamps
            if (stamps.isEmpty()) {
                Log.w("AMInterp", "Interpolation skipped: source frame timestamps are unavailable for layer $id")
                return false
            }
            val mapped = sample.track.timeAt(exportFrameMs(request.timeMs, request.fps), false) ?: return false
            val smoothing = request.smoothing
            val frame = layer.smoothFrame(mapped.ms, sample.scene, stamps, request.fps, mapped.rate, smoothing) {
                source.wantedPts(layer.videoTimeUs(sample.timeMs.toInt(), sample.scene))
            } ?: return false
            val key = frame to smoothing
            if (publishedMix == key) return true
            val wanted = setOf(frame.before, frame.pair.a, frame.pair.b, frame.after)
            for (pts in wanted) {
                if (pts in held) continue
                val image = source.frame(pts, true) { false } ?: throw ExportError(txt(R.string.media_error_interp_source, stamps.frameNumber(pts)))
                exportCheck(kotlin.math.abs(image.timestamp / 1000 - pts) <= 1000) { txt(R.string.media_error_interp_wrong_frame, stamps.frameNumber(pts)) }
                exportCheck(image.hardwareBuffer!!.use { engine.setVideoFrame(uri, it, id, pts, source.colorStandard, source.colorRange, image.cropRect) }) { txt(R.string.media_error_interp_import, stamps.frameNumber(pts)) }
                held += pts
            }
            val ai = smoothing.method == FrameInterpolation.Ai && frame.pair.a != frame.pair.b && frame.pair.t > 0f && !aiFailed
            val made = if (ai) aiFrameOrNull(this.source ?: uri, frame.pair.a, frame.pair.b, frame.pair.t, smoothing.level, stamps) else null
            val method = if (smoothing.method == FrameInterpolation.Ai && made == null) FrameInterpolation.Flow else smoothing.method
            if (!engine.interpolateVideo(uri, id, longArrayOf(frame.before, frame.pair.a, frame.pair.b, frame.after), frame.pair.t,
                    method.ordinal, frame.soft, frame.blur, smoothing.flowParams(DebugFrameInterpolation.params()), made)) {
                held.clear()
                throw ExportError(txt(R.string.media_error_interp_render, txt(request.smoothing.label)))
            }
            held.retainAll(wanted)
            publishedMix = key
            publishedPts = null
            publishedMosh = null
            return true
        }

        private suspend fun moshed(source: VideoDecoder, sample: VideoSample, plan: MoshPlan, exact: Boolean, abandoned: () -> Boolean): Boolean {
            val times = plan.frames.map { sample.layer.videoTimeUs(it, sample.scene) }
            val pts = times.map { source.wantedPts(it) }.toLongArray()
            val params = plan.params + if (this.source == uri) 0f else 1f
            val key = pts.toList() to params.toList()
            if (publishedMosh == key) return true
            val from = engine.moshStart(uri, id, pts, params, DebugFrameInterpolation.params(), exact)
            if (from < 0) return false
            for (step in from until pts.size) {
                if (abandoned()) return true
                val image = source.frame(times[step], exact, obsolete = abandoned) ?: run {
                    check(!exact) { "Cannot decode datamosh frame ${pts[step]}" }
                    return true
                }
                val done = image.hardwareBuffer!!.use { buffer ->
                    engine.moshFrame(uri, buffer, id, step, step == pts.size - 1, exact, source.colorStandard, source.colorRange, image.cropRect) { !abandoned() }
                }
                if (!done) {
                    check(!exact) { "Cannot datamosh video frame ${pts[step]} for $uri" }
                    return true
                }
            }
            publishedMosh = key
            publishedPts = null
            publishedMix = null
            held.clear()
            retryAt = 0L
            return true
        }

        private suspend fun aiFrameOrNull(file: String, a: Long, b: Long, t: Float, level: SmoothLevel, stamps: LongArray): Bitmap? = try {
            aiFrame(file, a, b, t, level, stamps)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            aiGaveUp(e)
        } catch (e: OutOfMemoryError) {
            aiGaveUp(e)
        }

        private fun aiGaveUp(e: Throwable): Bitmap? {
            Log.w("AMInterp", "AI interpolation failed, using optical flow for the rest of this clip", e)
            aiFailed = true
            aiSmooth?.let(::giveSmooth)
            aiSmooth = null
            aiReader?.second?.close()
            aiReader = null
            aiFrames.clear()
            releaseAiBuffers()
            return null
        }

        private suspend fun aiFrame(file: String, a: Long, b: Long, t: Float, level: SmoothLevel, stamps: LongArray): Bitmap {
            val smooth = aiSmooth?.takeIf { it.level == level } ?: takeSmooth(level).also { aiSmooth?.let(::giveSmooth); aiSmooth = it }
            val reader = aiReader?.takeIf { it.first == file }?.second ?: FrameReader(context, file).also {
                aiReader?.second?.close()
                aiReader = file to it
                aiFrames.clear()
            }
            aiFrames.keys.retainAll(setOf(a, b))
            val missing = listOf(a, b).filter { it !in aiFrames }.distinct().sorted()
            if (missing.isNotEmpty()) reader.read(missing) { pts, yuv -> aiFrames[pts] = yuv.argb(yuv.width, yuv.height, reader.colorStandard, reader.fullRange) to (yuv.width to yuv.height) }
            val (first, size) = aiFrames[a] ?: throw ExportError(txt(R.string.media_error_interp_source, stamps.frameNumber(a)))
            val second = aiFrames[b]?.first ?: throw ExportError(txt(R.string.media_error_interp_source, stamps.frameNumber(b)))
            val (w, h) = size
            val out = smooth.between(first, second, w, h, t, aiOut?.takeIf { it.size == w * h } ?: IntArray(w * h).also { aiOut = it })
            val bitmap = aiBitmap?.takeIf { !it.isRecycled && it.width == w && it.height == h }
                ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { aiBitmap?.recycle(); aiBitmap = it }
            bitmap.setPixels(out, 0, w, 0, 0, w, h)
            return bitmap
        }

        suspend fun rest() = decoderLock.withLock {
            decoder?.close(); decoder = null
            sharp?.close(); sharp = null
        }

        suspend fun close(pool: Boolean = false) {
            val reusable = pool && !failed && generation == engine.generation
            keepDecoder = reusable
            stopped = true
            installed.remove(id)
            sharpJob?.cancel()
            queue.close()
            worker.cancel(); worker.join()
            val parked = decoderLock.withLock {
                val d = decoder
                val src = source
                decoder = null
                source = null
                sharp?.close()
                sharp = null
                if (reusable && !failed && d != null) src to d else {
                    d?.close()
                    null
                }
            }
            if (parked != null) parkSpareDecoder(parked.first, version, generation, parked.second)
            engine.setPicture(uri, null, id)
            aiSmooth?.let(::giveSmooth)
            aiSmooth = null
            aiReader?.second?.close()
            aiReader = null
            releaseAiBuffers()
        }

        private fun releaseAiBuffers() {
            aiBitmap?.recycle()
            aiBitmap = null
            aiOut = null
        }
    }
}
