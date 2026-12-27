package app.absentmotion.media

import app.absentmotion.platform.numberOf
import app.absentmotion.platform.intOr
import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import app.absentmotion.library.AppSettings
import app.absentmotion.library.openableUri
import app.absentmotion.ai.AudioCopy
import app.absentmotion.platform.PlatformFeatures
import app.absentmotion.platform.makeProxyOnDesktop
import app.absentmotion.model.Scene
import app.absentmotion.model.layerTracks
import app.absentmotion.model.playsBackward

internal object ProxyRules {
    const val MAX_LONG_SIDE = 1920
    const val MAX_SHORT_SIDE = 1080
    const val MAX_SYNC_GAP_US = 2_000_000L
    const val SHORT_SIDE = 540
    val SHORT_SIDES = listOf(360, 540, 720)
    const val MAX_TRIES = 3
    const val FRAMES_DIFFER = "other frame times"

    const val FORGET_MS = 24 * 3_600_000L

    fun failures(record: String?, ageMs: Long = 0): Int = when {
        record == null -> 0
        record == FRAMES_DIFFER -> Int.MAX_VALUE
        ageMs !in 0..FORGET_MS -> 0
        else -> record.toIntOrNull() ?: 1
    }

    fun needed(width: Int, height: Int, syncGapUs: Long, hdr: Boolean, sdr: Boolean = false): Boolean =
        (!hdr || sdr) && width > 0 && height > 0 && (max(width, height) > MAX_LONG_SIDE || min(width, height) > MAX_SHORT_SIDE || syncGapUs > MAX_SYNC_GAP_US)

    fun size(width: Int, height: Int, shortSide: Int = SHORT_SIDE, always: Boolean = false): Pair<Int, Int> {
        val big = always || max(width, height) > MAX_LONG_SIDE || min(width, height) > MAX_SHORT_SIDE
        val scale = if (big) min(1.0, shortSide.toDouble() / min(width, height)) else 1.0
        fun even(v: Double) = max(2, (v / 2).roundToInt() * 2)
        return even(width * scale) to even(height * scale)
    }

    fun bitrate(width: Int, height: Int, fps: Int): Int = (width.toLong() * height * fps.coerceIn(1, 120) / 5).coerceIn(500_000, 8_000_000).toInt()

    const val FREE_RESERVE = 1L shl 30
    const val RETRY_NS = 60_000_000_000L

    fun bytes(width: Int, height: Int, fps: Int, durationUs: Long, shortSide: Int = SHORT_SIDE, always: Boolean = false): Long {
        val (w, h) = size(width, height, shortSide, always)
        return bitrate(w, h, fps) / 8L * (durationUs.coerceAtLeast(0) / 1_000_000 + 2)
    }

    fun roomFor(freeBytes: Long, neededBytes: Long): Boolean = freeBytes >= neededBytes + FREE_RESERVE

    fun key(uri: String, version: String?, shortSide: Int = SHORT_SIDE): String? = digest(uri, version, if (shortSide == SHORT_SIDE) "\nturned" else "\nturned\n$shortSide")

    fun earlierKey(uri: String, version: String?): String? = digest(uri, version, "")

    private fun digest(uri: String, version: String?, mark: String): String? = version?.let {
        MessageDigest.getInstance("SHA-256").digest("$uri\n$it$mark".toByteArray()).joinToString("") { b -> "%02x".format(b) }.take(32)
    }

    fun sameFrames(source: LongArray, proxy: LongArray): Boolean {
        val lead = if (proxy.size > source.size && proxy[0] == 0L) 1 else 0
        return source.size + lead == proxy.size && source.indices.all { abs(source[it] - proxy[it + lead]) <= 1_000 }
    }
}

object VideoProxies {
    const val SETTING = "previewCopies"
    const val SIZE = "proxySize"
    const val USE = "useProxies"
    const val LIMIT = "proxyLimitGb"
    val LIMITS_GB = listOf(1, 2, 5, 10, 20)
    private const val LIMIT_GB = 2
    private const val LATE_NS = 100_000_000L
    private const val STUCK_NS = 1_000_000_000L
    private const val MISSED_NS = 500_000_000L
    private val scope = CoroutineScope(SupervisorJob() + Executors.newSingleThreadExecutor { Thread(it, "am-proxy").apply { priority = Thread.MIN_PRIORITY } }.asCoroutineDispatcher())
    private val files = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    private val queued = HashMap<String, Job>()
    private val forced = HashSet<String>()
    private val backward = HashSet<String>()
    private val interrupted = HashSet<String>()
    private val removing = HashSet<String>()
    private val settled = HashSet<String>()
    private val retryAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val owners = HashMap<String, String>()
    private val evicted = HashSet<String>()
    private val open = java.util.concurrent.ConcurrentHashMap<Any, Set<String>>()
    private val copying = HashSet<String>()

    internal fun copying(uri: String, on: Boolean) { synchronized(stateLock) { if (on) copying += uri else copying -= uri } }
    private val making = MutableStateFlow<Map<String, Float>>(emptyMap())
    private val made = MutableStateFlow(0)
    private val changes = MutableStateFlow(0)
    @Volatile private var generation = 0
    private var clearing = 0
    @Volatile private var app: Context? = null
    @Volatile internal var freeDecoders: (() -> Unit)? = null
    @Volatile internal var paused = false
        set(value) {
            field = value
            if (!value) resume()
        }

    val progress: StateFlow<Map<String, Float>> = making.asStateFlow()
    val revision: StateFlow<Int> = made.asStateFlow()
    val settings: StateFlow<Int> = changes.asStateFlow()
    @Volatile var playing = false
        set(value) {
            if (field && !value) late = lateNow
            field = value
            lateNow = false
            lateSince = 0L
        }
    @Volatile private var late = false
    @Volatile private var lateNow = false
    @Volatile private var lateSince = 0L
    @Volatile private var missedAt = 0L
    internal val behind: Boolean get() = if (playing) late || lateNow else missedAt.let { it != 0L && System.nanoTime() - it < MISSED_NS }

    private val stuck: Boolean get() = PlatformFeatures.desktopAi && lateSince.let { it != 0L && System.nanoTime() - it > STUCK_NS }

    internal fun showed(onTime: Boolean) {
        if (!onTime && !playing) missedAt = System.nanoTime()
        if (onTime || !playing) lateSince = 0L
        else if (lateSince == 0L) lateSince = System.nanoTime()
        else if (System.nanoTime() - lateSince > LATE_NS) lateNow = true
    }

    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(SETTING, PlatformFeatures.autoProxies)

    fun used(context: Context): Boolean = prefs(context).getBoolean(USE, enabled(context) || !PlatformFeatures.autoProxies)

    fun shortSide(context: Context): Int = prefs(context).getInt(SIZE, ProxyRules.SHORT_SIDE).takeIf { it in ProxyRules.SHORT_SIDES } ?: ProxyRules.SHORT_SIDE

    fun limitGb(context: Context): Int = prefs(context).getInt(LIMIT, LIMIT_GB).takeIf { it in LIMITS_GB } ?: LIMIT_GB

    private fun budget(context: Context): Long = limitGb(context).toLong() shl 30

    fun inUse(owner: Any, uris: Set<String>) { if (uris.isEmpty()) open.remove(owner) else open[owner] = uris }

    private fun kept(context: Context): Set<String> = open.values.flatten().toSet().flatMapTo(HashSet()) { uri ->
        val version = mediaVersion(context, uri)
        ProxyRules.SHORT_SIDES.mapNotNull { ProxyRules.key(uri, version, it) }
    }

    fun limitChanged(context: Context) {
        val app = context.applicationContext
        scope.launch { trim(app) }
    }

    fun dir(context: Context): File = File(context.cacheDir, "proxies")

    fun bytes(context: Context): Long = dir(context).listFiles()?.sumOf { it.length() } ?: 0L

    internal fun ready(context: Context, uri: String, version: String?): String? {
        if (synchronized(stateLock) { clearing > 0 || uri in removing } || !used(context)) return null
        val file = File(dir(context), (ProxyRules.key(uri, version, shortSide(context)) ?: return null) + ".mp4")
        if (!file.isFile) return null
        file.setLastModified(System.currentTimeMillis())
        return Uri.fromFile(file).toString()
    }

    fun has(context: Context, uri: String): Boolean =
        synchronized(stateLock) { clearing == 0 && uri !in removing } && ProxyRules.key(uri, mediaVersion(context, uri), shortSide(context))?.let { File(dir(context), "$it.mp4").isFile } == true

    fun makeable(context: Context, uri: String): Boolean = PlatformFeatures.proxies && !alphaVideo(context, uri) && (!PlatformFeatures.desktopAi || runCatching { !sourceInfo(context, uri).hdr }.getOrDefault(true))

    private fun alphaVideo(context: Context, uri: String): Boolean =
        runCatching { sourceInfo(context, uri).alpha }.getOrDefault(false) || !PlatformFeatures.desktop && runCatching { ffampAlpha(context, Uri.parse(openableUri(uri))) }.getOrDefault(false)

    fun among(context: Context, uris: Collection<String>): Set<String> = uris.filterTo(HashSet()) { has(context, it) }

    internal fun busy(uri: String): Boolean = synchronized(stateLock) { uri in queued }

    internal fun request(context: Context, uri: String) {
        synchronized(stateLock) {
            if (uri in settled || uri in removing || uri in copying || paused || !enabled(context) || (retryAt[uri] ?: 0L) - System.nanoTime() > 0) return
            enqueueLocked(context, uri)
        }
    }

    internal fun requestBackward(context: Context, uri: String) {
        synchronized(stateLock) { if (backward.add(uri)) settled -= uri }
        request(context, uri)
    }

    fun create(context: Context, uri: String) {
        synchronized(stateLock) {
            if (uri in removing) return
            forced += uri
            making.update { if (uri in it) it else it + (uri to 0f) }
            if (paused) interrupted += uri else enqueueLocked(context, uri)
        }
    }

    fun remove(context: Context, uri: String) {
        val app = context.applicationContext
        val oldJob = synchronized(stateLock) {
            forced -= uri
            interrupted -= uri
            removing += uri
            queued[uri]
        }
        oldJob?.cancel()
        making.update { it - uri }
        made.update { it + 1 }
        files.launch {
            try {
                oldJob?.join()
                val version = mediaVersion(app, uri)
                val key = ProxyRules.key(uri, version) ?: return@launch
                val folder = dir(app).apply { mkdirs() }
                File(folder, "$key.off").writeText("")
                ProxyRules.SHORT_SIDES.forEach { side -> ProxyRules.key(uri, version, side)?.let { gone(File(folder, "$it.mp4")) } }
                synchronized(stateLock) { settled += uri }
            } finally {
                synchronized(stateLock) { removing -= uri }
                made.update { it + 1 }
            }
        }
    }

    private fun enqueueLocked(context: Context, uri: String) {
        val app = context.applicationContext.also { this.app = it }
        val started = generation
        if (uri in queued || uri in removing) return
        var ran = false
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext.job
            while (synchronized(stateLock) { clearing > 0 }) kotlinx.coroutines.delay(50)
            while (synchronized(stateLock) { uri !in forced && queued.keys.any { it != uri && it in forced } }) yield()
            val force = synchronized(stateLock) { uri in forced }
            ran = force
            try {
                prepare(app, uri, force, started) {
                    synchronized(stateLock) { started != generation || paused || self.isCancelled || uri in removing } || !force && !enabled(app)
                }
            } catch (e: Exception) {
                synchronized(stateLock) { forced -= uri }
                retryAt[uri] = System.nanoTime() + ProxyRules.RETRY_NS
                Log.w("AMProxy", "cannot make a preview copy of $uri", e)
            }
            synchronized(stateLock) {
                when {
                    started != generation || self.isCancelled || uri in removing -> {}
                    paused -> if (uri !in settled) interrupted += uri
                    force -> forced -= uri
                }
            }
        }
        queued[uri] = job
        job.invokeOnCompletion {
            val restart = synchronized(stateLock) {
                if (queued[uri] === job) queued.remove(uri)
                !ran && uri in forced && uri !in removing && !paused && started == generation
            }
            making.update { it - uri }
            if (restart) synchronized(stateLock) {
                if (uri in forced && uri !in removing && !paused && started == generation) enqueueLocked(app, uri)
            }
        }
        job.start()
    }

    private fun resume() {
        val app = app ?: return
        synchronized(stateLock) {
            if (paused) return
            val again = interrupted.toList()
            interrupted.clear()
            for (uri in again) {
                if (uri in removing) continue
                if (uri in forced) enqueueLocked(app, uri)
                else if (uri !in settled && enabled(app) && (retryAt[uri] ?: 0L) - System.nanoTime() <= 0) enqueueLocked(app, uri)
            }
        }
    }

    internal fun forgetChecks() {
        synchronized(stateLock) { settled.clear() }
        retryAt.clear()
    }

    fun settingChanged() {
        synchronized(stateLock) { settled.clear() }
        made.update { it + 1 }
        changes.update { it + 1 }
    }

    private fun waitWhilePlaying(cancelled: () -> Boolean): Boolean {
        var waited = false
        while (playing && !stuck && !cancelled()) {
            waited = true
            Thread.sleep(50)
        }
        return waited
    }

    fun clear(context: Context) {
        val app = context.applicationContext
        val toCancel = synchronized(stateLock) {
            generation++
            settled.clear()
            forced.clear()
            interrupted.clear()
            clearing++
            queued.values.toList()
        }
        toCancel.forEach { it.cancel() }
        making.value = emptyMap()
        made.update { it + 1 }
        files.launch {
            try {
                toCancel.forEach { runCatching { it.join() } }
                dir(app).listFiles { f -> f.extension != "off" }?.forEach(::gone)
            } finally {
                synchronized(stateLock) { clearing = (clearing - 1).coerceAtLeast(0) }
                made.update { it + 1 }
                changes.update { it + 1 }
            }
        }
    }

    fun drop(context: Context, uris: Collection<String>, used: (String) -> Boolean) {
        val folder = dir(context)
        val dropped = uris.mapNotNull { uri -> mediaVersion(context, uri)?.let { v -> uri to ProxyRules.SHORT_SIDES.mapNotNull { ProxyRules.key(uri, v, it) } } }
            .filter { (_, keys) -> keys.any { File(folder, "$it.mp4").isFile } }
        val gone = dropped.filter { !used(it.first) }
        if (gone.isEmpty()) return
        gone.forEach { (uri, keys) -> keys.forEach { key -> listOf("mp4", "failed", "off").forEach { File(folder, "$key.$it").delete() } }; synchronized(stateLock) { settled -= uri } }
        made.update { it + 1 }
    }

    private fun gone(file: File) {
        repeat(30) {
            if (!file.exists() || file.delete()) return
            Thread.sleep(100)
        }
    }

    private fun prepare(context: Context, uri: String, force: Boolean, started: Int, cancelled: () -> Boolean) {
        val version = mediaVersion(context, uri)
        val base = ProxyRules.key(uri, version) ?: return
        val short = shortSide(context)
        val key = ProxyRules.key(uri, version, short) ?: return
        val folder = dir(context).apply { mkdirs() }
        val done = File(folder, "$key.mp4")
        val failed = File(folder, "$base.failed")
        val off = File(folder, "$base.off")
        if (cancelled()) return
        if (alphaVideo(context, uri)) {
            (listOf(done) + ProxyRules.SHORT_SIDES.mapNotNull { ProxyRules.key(uri, version, it) }.map { File(folder, "$it.mp4") }).forEach { it.delete() }
            synchronized(stateLock) { settled += uri }
            return
        }
        if (force) off.delete() else if (off.isFile) { synchronized(stateLock) { settled += uri }; return }
        val failures = ProxyRules.failures(failed.takeIf { it.isFile }?.readText(), System.currentTimeMillis() - failed.lastModified())
        if (done.isFile) kept(key, uri)
        if (done.isFile || failures >= (if (force) Int.MAX_VALUE else ProxyRules.MAX_TRIES)) { synchronized(stateLock) { settled += uri }; return }
        val resized = ProxyRules.SHORT_SIDES.filter { it != short }.mapNotNull { ProxyRules.key(uri, version, it) }.map { File(folder, "$it.mp4") }.filter { it.isFile }
        val info = sourceInfo(context, uri)
        val sdr by lazy { info.hdr && !PlatformFeatures.desktopAi && sdrFromHdr(context, uri) }
        val lighter = !force && (!info.hdr || sdr) && min(info.width, info.height) >= ProxyRules.MAX_SHORT_SIDE && AppSettings.lighterPreview(context)
        val always = force || lighter || resized.isNotEmpty() || synchronized(stateLock) { uri in backward }
        if (!PlatformFeatures.proxies || PlatformFeatures.desktopAi && info.hdr || !always && !ProxyRules.needed(info.width, info.height, VideoSources.syncGapUs(context, uri), info.hdr, sdr)) { synchronized(stateLock) { settled += uri }; return }
        if (reuseEarlier(context, File(folder, "${ProxyRules.earlierKey(uri, version)}.mp4"), done, info, short, always)) {
            kept(key, uri)
            synchronized(stateLock) { settled += uri }
            made.update { it + 1 }
            return
        }
        val needed = ProxyRules.bytes(info.width, info.height, info.fps, info.durationUs, short, always)
        val budget = budget(context)
        if (needed > budget) { synchronized(stateLock) { settled += uri }; return }
        trim(context, budget - needed)
        if (!ProxyRules.roomFor(folder.usableSpace, needed)) {
            Log.w("AMProxy", "no room for a preview copy of $uri: $needed bytes needed, ${folder.usableSpace} free")
            synchronized(stateLock) { settled += uri }
            return
        }
        val part = File(folder, "$key.part")
        waitWhilePlaying(cancelled)
        if (cancelled()) return
        Log.i("AMProxy", "making a preview copy of $uri (${info.width}x${info.height})")
        val startedNs = System.nanoTime()
        try {
            making.update { it + (uri to 0f) }
            var shown = 0f
            val progress = { p: Float -> if (p - shown >= 0.01f) { shown = p; making.update { it + (uri to p) } } }
            val finished = if (PlatformFeatures.desktopAi) {
                val (width, height) = ProxyRules.size(info.width, info.height, short, always)
                makeProxyOnDesktop(uri, part, width, height, ProxyRules.bitrate(width, height, info.fps), info.durationUs, { waitWhilePlaying(cancelled); cancelled() }, progress)
            } else {
                fun copy() = transcode(context, uri, part, cancelled, plan = { w, h, fps -> proxyPlan(w, h, fps, short, always) }, rotation = info.rotation, hold = { waitWhilePlaying(cancelled) }, progress = progress, fromZero = true)
                try { copy() } catch (e: Exception) {
                    val free = freeDecoders
                    if (cancelled() || playing || free == null) throw e
                    Log.w("AMProxy", "trying the preview copy of $uri again with the preview's decoders closed", e)
                    free()
                    part.delete()
                    shown = 0f
                    copy()
                }
            }
            if (!finished || cancelled()) { part.delete(); return }
            if (!ProxyRules.sameFrames(VideoSources.timestamps(context, uri), VideoSources.timestamps(context, Uri.fromFile(part).toString()))) {
                part.delete()
                failed.writeText(ProxyRules.FRAMES_DIFFER)
                synchronized(stateLock) { settled += uri }
                Log.w("AMProxy", "the preview copy of $uri has different frame times; using the original")
                return
            }
            val commit = synchronized(stateLock) {
                if (cancelled() || started != generation || uri in removing) {
                    false
                } else {
                    check(part.renameTo(done))
                    kept(key, uri)
                    settled += uri
                    true
                }
            }
            if (!commit) { part.delete(); return }
            resized.forEach { it.delete() }
            failed.delete()
            Log.i("AMProxy", "preview copy of $uri ready in ${(System.nanoTime() - startedNs) / 1_000_000} ms, ${done.length()} bytes")
            trim(context)
            made.update { it + 1 }
        } catch (e: Exception) {
            part.delete()
            if (!cancelled() && !playing) failed.writeText("${failures + 1}")
            throw e
        }
    }

    internal fun trim(context: Context, budget: Long = budget(context)) {
        val folder = dir(context)
        folder.listFiles { f -> f.extension == "part" }?.forEach { it.delete() }
        val copies = folder.listFiles { f -> f.extension == "mp4" }?.sortedByDescending { it.lastModified() } ?: return
        val keep = kept(context)
        var total = 0L
        var removed = false
        for (f in copies) {
            val size = f.length()
            if (total + size > budget && f.nameWithoutExtension !in keep && f.delete()) {
                removed = true
                synchronized(stateLock) {
                    if (evicted.size > 2048) evicted.clear()
                    owners.remove(f.nameWithoutExtension)?.let { uri -> evicted += uri; settled -= uri }
                }
            } else total += size
        }
        if (removed) made.update { it + 1 }
    }

    private fun kept(key: String, uri: String) { synchronized(stateLock) { if (uri !in evicted) owners[key] = uri } }
}

internal fun mediaVersion(context: Context, uri: String): String? = if (PlatformFeatures.desktop) {
    runCatching {
        val file = File(java.net.URI(uri))
        if (file.isFile) "${file.length()}:${file.lastModified()}" else null
    }.getOrNull()
} else fileVersion(context.contentResolver, Uri.parse(uri))

internal fun Scene.backwardVideoUris(): Set<String> =
    layerTracks().mapNotNullTo(LinkedHashSet()) { track -> track.layer.takeIf { it.playsBackward }?.mediaFill?.takeIf { it.video && !isMissing(it.uri) }?.uri }

internal fun Scene.videoUris(): Set<String> =
    layerTracks().mapNotNullTo(LinkedHashSet()) { track -> track.layer.mediaFill?.takeIf { it.video && !isMissing(it.uri) }?.uri }

private fun reuseEarlier(context: Context, earlier: File, done: File, source: SourceInfo, shortSide: Int, always: Boolean): Boolean {
    if (source.rotation != 0 || !earlier.isFile) return false
    val copy = runCatching { sourceInfo(context, Uri.fromFile(earlier).toString()) }.getOrNull() ?: return false
    if (copy.width to copy.height != ProxyRules.size(source.width, source.height, shortSide, always)) return false
    return earlier.renameTo(done)
}

private fun sdrFromHdr(context: Context, uri: String): Boolean {
    if (android.os.Build.VERSION.SDK_INT < 33) return false
    val extractor = MediaExtractor()
    val texture = SurfaceTexture(false)
    val surface = Surface(texture)
    var codec: MediaCodec? = null
    return try {
        extractor.setDataSource(context, Uri.parse(openableUri(uri)), null)
        val format = videoTrack(extractor).second
        format.setInteger(MediaFormat.KEY_ROTATION, 0)
        if (!format.requestSdr()) return true
        codec = openDecoder(format, surface)
        codec.inputFormat.containsKey(MediaFormat.KEY_COLOR_TRANSFER_REQUEST)
    } catch (e: Exception) {
        Log.w("AMProxy", "cannot check whether $uri can be decoded to SDR", e)
        false
    } finally {
        codec?.release()
        surface.release()
        texture.release()
        extractor.release()
    }
}

private class SourceInfo(val width: Int, val height: Int, val hdr: Boolean, val fps: Int, val durationUs: Long, val rotation: Int, val alpha: Boolean)

private fun sourceInfo(context: Context, uri: String): SourceInfo {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, Uri.parse(openableUri(uri)), null)
        val format = videoTrack(extractor).second
        val (width, height) = visibleSize(format)
        val fps = (format.numberOf(MediaFormat.KEY_FRAME_RATE)?.toFloat() ?: 30f).roundToInt().coerceIn(1, 120)
        val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
        val pixels = if (format.containsKey("am-pixels")) format.getString("am-pixels").orEmpty() else ""
        val alpha = pixels.startsWith("yuva") || pixels.startsWith("gbrap") || pixels.startsWith("ya") || listOf("rgba", "bgra", "argb", "abgr").any { it in pixels }
        return SourceInfo(width, height, isHdrTransfer(format.intOr(MediaFormat.KEY_COLOR_TRANSFER, 0)), fps, durationUs, format.intOr(MediaFormat.KEY_ROTATION, 0), alpha)
    } finally { extractor.release() }
}

private fun videoTrack(extractor: MediaExtractor): Pair<Int, MediaFormat> =
    (0 until extractor.trackCount).map { it to extractor.getTrackFormat(it) }.first { it.second.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }

internal fun visibleSize(format: MediaFormat): Pair<Int, Int> {
    val width = format.getInteger(MediaFormat.KEY_WIDTH)
    val height = format.getInteger(MediaFormat.KEY_HEIGHT)
    if (!format.containsKey("crop-right") || !format.containsKey("crop-bottom")) return width to height
    return (format.getInteger("crop-right") - format.intOr("crop-left", 0) + 1) to (format.getInteger("crop-bottom") - format.intOr("crop-top", 0) + 1)
}

internal class VideoPlan(val width: Int, val height: Int, val fps: Int, val open: () -> MediaCodec)

private fun proxyPlan(visibleWidth: Int, visibleHeight: Int, fps: Int, shortSide: Int = ProxyRules.SHORT_SIDE, always: Boolean = false): VideoPlan {
    val (width, height) = ProxyRules.size(visibleWidth, visibleHeight, shortSide, always)
    return VideoPlan(width, height, fps) {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, ProxyRules.bitrate(width, height, fps))
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setFloat(MediaFormat.KEY_I_FRAME_INTERVAL, 0.25f)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }
        val codec = MediaCodec.createByCodecName(MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(format)
            ?: error("no encoder for a ${width}x$height preview copy"))
        try { codec.configureFitting(format, null, MediaCodec.CONFIGURE_FLAG_ENCODE) } catch (t: Throwable) { codec.release(); throw t }
        codec
    }
}

private const val END_SLACK_US = 500_000L

internal fun transcode(
    context: Context, uri: String, out: File, cancelled: () -> Boolean,
    plan: (visibleWidth: Int, visibleHeight: Int, fps: Int) -> VideoPlan = ::proxyPlan, rotation: Int = 0, sound: AudioCopy? = null,
    startUs: Long = 0, endUs: Long = Long.MAX_VALUE, progress: (Float) -> Unit, hold: () -> Boolean = { false }, fromZero: Boolean = false,
): Boolean {
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    var encoder: MediaCodec? = null
    var gl: ProxyGl? = null
    var frames: SurfaceTexture? = null
    var decoderSurface: Surface? = null
    var muxer: MediaMuxer? = null
    val thread = HandlerThread("am-proxy-frames").apply { start() }
    try {
        extractor.setDataSource(context, Uri.parse(openableUri(uri)), null)
        val (track, format) = videoTrack(extractor)
        extractor.selectTrack(track)
        if (startUs > 0) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val firstUs = if (startUs > 0 && endUs != Long.MAX_VALUE) shownFrom(extractor, startUs, endUs) else startUs
        val (visibleWidth, visibleHeight) = visibleSize(format)
        val fps = (if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) format.numberOf(MediaFormat.KEY_FRAME_RATE)?.toFloat() ?: 30f else 30f).roundToInt().coerceIn(1, 120)
        val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
        val spanUs = if (durationUs > 0) min(endUs, durationUs) - startUs else 0L
        val target = plan(visibleWidth, visibleHeight, fps)
        val gapUs = if (target.fps < fps) 1_000_000L / target.fps else 0L
        encoder = target.open()
        gl = ProxyGl(encoder.createInputSurface(), target.width, target.height)
        val available = Semaphore(0)
        frames = SurfaceTexture(gl.texture).apply { setOnFrameAvailableListener({ available.release() }, Handler(thread.looper)) }
        decoderSurface = Surface(frames)
        format.setInteger(MediaFormat.KEY_ROTATION, 0)
        format.requestSdr()
        decoder = openDecoder(format, decoderSurface)
        encoder.start()
        muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        if (rotation != 0) muxer.setOrientationHint(rotation)
        var nextUs = Long.MIN_VALUE / 2
        var lead = fromZero
        val info = MediaCodec.BufferInfo()
        val matrix = FloatArray(16)
        var inputDone = false
        var decodeDone = false
        var muxTrack = -1
        var encoded = false
        var heard = System.nanoTime()
        fun drain(wait: Boolean): Boolean {
            var quiet = System.nanoTime()
            while (true) {
                val index = encoder.dequeueOutputBuffer(info, if (wait) 10_000 else 0)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        muxTrack = muxer.addTrack(encoder.outputFormat)
                        sound?.format?.let { sound.track = muxer.addTrack(it) }
                        muxer.start()
                        quiet = System.nanoTime()
                    }
                    index >= 0 -> {
                        quiet = System.nanoTime()
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && muxTrack >= 0) {
                            muxer.writeSampleData(muxTrack, encoder.getOutputBuffer(index)!!, info)
                            sound?.copyUntil(muxer, info.presentationTimeUs)
                        }
                        encoder.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { encoded = true; return true }
                    }
                    else -> if (!wait) return false else {
                        if (cancelled()) return false
                        check(System.nanoTime() - quiet < TimeUnit.SECONDS.toNanos(10)) { "the encoder did not finish the preview copy" }
                    }
                }
            }
        }
        while (!decodeDone) {
            if (cancelled()) return false
            if (hold()) heard = System.nanoTime()
            if (!inputDone) {
                val index = decoder.dequeueInputBuffer(5_000)
                if (index >= 0) {
                    val pastEnd = endUs != Long.MAX_VALUE && extractor.sampleTime > endUs + END_SLACK_US
                    val size = if (pastEnd) -1 else extractor.readSampleData(decoder.getInputBuffer(index)!!, 0)
                    if (size < 0) { decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                    else { decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0); extractor.advance() }
                }
            }
            val index = decoder.dequeueOutputBuffer(info, 5_000)
            if (index < 0) check(System.nanoTime() - heard < TimeUnit.SECONDS.toNanos(10)) { "the decoder stopped making the preview copy" }
            else {
                heard = System.nanoTime()
                val pts = info.presentationTimeUs
                val shown = info.size > 0 && (startUs <= 0 || pts >= firstUs) && pts < endUs && (gapUs == 0L || pts + 2_000 >= nextUs)
                if (shown && gapUs > 0) nextUs = if (pts - nextUs > gapUs) pts + gapUs else nextUs + gapUs
                decodeDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                decoder.releaseOutputBuffer(index, shown)
                if (shown) {
                    check(available.tryAcquire(2, TimeUnit.SECONDS)) { "the decoder did not deliver frame $pts" }
                    frames.updateTexImage()
                    frames.getTransformMatrix(matrix)
                    val atUs = (pts - startUs).coerceAtLeast(0)
                    if (lead && atUs > 1_000) gl.draw(matrix, 0)
                    lead = false
                    gl.draw(matrix, atUs * 1000)
                    if (spanUs > 0) progress(((pts - startUs).toFloat() / spanUs).coerceIn(0f, 0.99f))
                }
                if (decodeDone) encoder.signalEndOfInputStream()
            }
            drain(false)
        }
        if (!encoded && !drain(true)) return false
        if (muxTrack >= 0) sound?.copyUntil(muxer, Long.MAX_VALUE)
        muxer.stop()
        return true
    } finally {
        runCatching { decoder?.stop() }; decoder?.release()
        decoderSurface?.release()
        frames?.release()
        gl?.close()
        runCatching { encoder?.stop() }; encoder?.release()
        runCatching { muxer?.release() }
        extractor.release()
        thread.quitSafely()
    }
}

internal fun transcodeJoined(
    context: Context, inputs: List<Pair<String, Int>>, startsUs: LongArray, out: File, width: Int, height: Int, sound: AudioCopy?,
    cancelled: () -> Boolean, open: () -> MediaCodec, progress: (Float) -> Unit,
): Boolean {
    var encoder: MediaCodec? = null
    var gl: ProxyGl? = null
    var frames: SurfaceTexture? = null
    var surface: Surface? = null
    var muxer: MediaMuxer? = null
    val thread = HandlerThread("am-join-frames").apply { start() }
    try {
        encoder = open()
        gl = ProxyGl(encoder.createInputSurface(), width, height)
        val available = Semaphore(0)
        frames = SurfaceTexture(gl.texture).apply { setOnFrameAvailableListener({ available.release() }, Handler(thread.looper)) }
        surface = Surface(frames)
        encoder.start()
        muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val info = MediaCodec.BufferInfo()
        val matrix = FloatArray(16)
        var muxTrack = -1
        var encoded = false
        val totalUs = startsUs.last().coerceAtLeast(1)
        fun drain(wait: Boolean): Boolean {
            var quiet = System.nanoTime()
            while (true) {
                val index = encoder.dequeueOutputBuffer(info, if (wait) 10_000 else 0)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        muxTrack = muxer.addTrack(encoder.outputFormat)
                        sound?.format?.let { sound.track = muxer.addTrack(it) }
                        muxer.start()
                        quiet = System.nanoTime()
                    }
                    index >= 0 -> {
                        quiet = System.nanoTime()
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && muxTrack >= 0) {
                            muxer.writeSampleData(muxTrack, encoder.getOutputBuffer(index)!!, info)
                            sound?.copyUntil(muxer, info.presentationTimeUs)
                        }
                        encoder.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { encoded = true; return true }
                    }
                    else -> if (!wait) return false else {
                        if (cancelled()) return false
                        check(System.nanoTime() - quiet < TimeUnit.SECONDS.toNanos(10)) { "the encoder did not finish the joined video" }
                    }
                }
            }
        }
        var lastUs = -1L
        for ((index, input) in inputs.withIndex()) {
            val extractor = MediaExtractor()
            var decoder: MediaCodec? = null
            try {
                extractor.setDataSource(context, Uri.parse(openableUri(input.first)), null)
                val (track, format) = videoTrack(extractor)
                extractor.selectTrack(track)
                val (visibleWidth, visibleHeight) = visibleSize(format)
                format.setInteger(MediaFormat.KEY_ROTATION, 0)
                format.requestSdr()
                decoder = openDecoder(format, surface)
                val startUs = maxOf(startsUs[index], lastUs + 1)
                var inputDone = false
                var decodeDone = false
                var heard = System.nanoTime()
                while (!decodeDone) {
                    if (cancelled()) return false
                    if (!inputDone) {
                        val slot = decoder.dequeueInputBuffer(5_000)
                        if (slot >= 0) {
                            val size = extractor.readSampleData(decoder.getInputBuffer(slot)!!, 0)
                            if (size < 0) { decoder.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                            else { decoder.queueInputBuffer(slot, 0, size, extractor.sampleTime, 0); extractor.advance() }
                        }
                    }
                    val slot = decoder.dequeueOutputBuffer(info, 5_000)
                    if (slot < 0) check(System.nanoTime() - heard < TimeUnit.SECONDS.toNanos(10)) { "the decoder stopped making the joined video" }
                    else {
                        heard = System.nanoTime()
                        val at = startUs + info.presentationTimeUs.coerceAtLeast(0)
                        val shown = info.size > 0 && at > lastUs
                        decodeDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        decoder.releaseOutputBuffer(slot, shown)
                        if (shown) {
                            check(available.tryAcquire(2, TimeUnit.SECONDS)) { "the decoder did not deliver frame $at" }
                            frames.updateTexImage()
                            frames.getTransformMatrix(matrix)
                            gl.draw(matrix, at * 1000, input.second, visibleWidth, visibleHeight)
                            lastUs = at
                            progress((at.toFloat() / totalUs).coerceIn(0f, 0.99f))
                        }
                    }
                    drain(false)
                }
            } finally {
                runCatching { decoder?.stop() }; decoder?.release()
                extractor.release()
            }
        }
        check(lastUs >= 0) { "no frames were decoded" }
        encoder.signalEndOfInputStream()
        if (!encoded && !drain(true)) return false
        if (muxTrack >= 0) sound?.copyUntil(muxer, Long.MAX_VALUE)
        muxer.stop()
        return true
    } finally {
        surface?.release()
        frames?.release()
        gl?.close()
        runCatching { encoder?.stop() }; encoder?.release()
        runCatching { muxer?.release() }
        thread.quitSafely()
    }
}

private fun shownFrom(extractor: MediaExtractor, startUs: Long, endUs: Long): Long {
    val first = firstShownUs(extractor.sampleTimes().takeWhile { it <= endUs + END_SLACK_US }.filter { it >= 0 }, startUs, endUs)
    extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
    return first
}

internal fun firstShownUs(samples: Sequence<Long>, startUs: Long, endUs: Long): Long {
    var before = Long.MIN_VALUE
    for (t in samples) {
        if (t in startUs until endUs) return startUs
        if (t < startUs) before = maxOf(before, t)
    }
    return if (before == Long.MIN_VALUE) startUs else before
}

private class ProxyGl(private val surface: Surface, private val width: Int, private val height: Int) : Closeable {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var context = EGL14.EGL_NO_CONTEXT
    private var window = EGL14.EGL_NO_SURFACE
    private var program = 0
    var texture = 0
        private set
    private val quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)).position(0) }

    init {
        try {
            check(EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0)) { "EGL is unavailable" }
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            val count = IntArray(1)
            val wanted = intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE)
            check(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) && count[0] > 0) { "no recordable EGL config" }
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            window = EGL14.eglCreateWindowSurface(display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, window, window, context)) { "cannot use the EGL surface" }
            program = link(VERTEX, FRAGMENT)
            texture = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        } catch (t: Throwable) {
            close()
            throw t
        }
    }

    fun draw(matrix: FloatArray, timeNs: Long) {
        paint(matrix, 0, 0, width, height)
        present(timeNs)
    }

    fun draw(matrix: FloatArray, timeNs: Long, turn: Int, sourceWidth: Int, sourceHeight: Int) {
        val turned = turn % 180 != 0
        val w = (if (turned) sourceHeight else sourceWidth).coerceAtLeast(1)
        val h = (if (turned) sourceWidth else sourceHeight).coerceAtLeast(1)
        val scale = min(width.toFloat() / w, height.toFloat() / h)
        val shownWidth = (w * scale).roundToInt().coerceIn(1, width)
        val shownHeight = (h * scale).roundToInt().coerceIn(1, height)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val turning = when (turn) {
            90 -> floatArrayOf(0f, 1f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 0f, 0f, 1f)
            180 -> floatArrayOf(-1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
            270 -> floatArrayOf(0f, -1f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)
            else -> null
        }
        paint(turning?.let { FloatArray(16).also { out -> android.opengl.Matrix.multiplyMM(out, 0, matrix, 0, it, 0) } } ?: matrix,
            (width - shownWidth) / 2, (height - shownHeight) / 2, shownWidth, shownHeight)
        present(timeNs)
    }

    private fun paint(matrix: FloatArray, x: Int, y: Int, width: Int, height: Int) {
        GLES20.glViewport(x, y, width, height)
        GLES20.glUseProgram(program)
        val corner = GLES20.glGetAttribLocation(program, "corner")
        GLES20.glEnableVertexAttribArray(corner)
        GLES20.glVertexAttribPointer(corner, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "transform"), 1, false, matrix, 0)
        val dx = 0.25f / width
        val dy = 0.25f / height
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "across"), matrix[0] * dx, matrix[1] * dx)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "down"), matrix[4] * dy, matrix[5] * dy)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun present(timeNs: Long) {
        EGLExt.eglPresentationTimeANDROID(display, window, timeNs)
        check(EGL14.eglSwapBuffers(display, window)) { "cannot hand a frame to the encoder" }
    }

    override fun close() {
        if (texture != 0) GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
        if (program != 0) GLES20.glDeleteProgram(program)
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
        surface.release()
    }

    private fun link(vertex: String, fragment: String): Int {
        fun shader(type: Int, code: String) = GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, code)
            GLES20.glCompileShader(it)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(it, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { GLES20.glGetShaderInfoLog(it) }
        }
        return GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, shader(GLES20.GL_VERTEX_SHADER, vertex))
            GLES20.glAttachShader(it, shader(GLES20.GL_FRAGMENT_SHADER, fragment))
            GLES20.glLinkProgram(it)
            val ok = IntArray(1)
            GLES20.glGetProgramiv(it, GLES20.GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { GLES20.glGetProgramInfoLog(it) }
        }
    }

    private companion object {
        const val VERTEX = """
attribute vec2 corner;
uniform mat4 transform;
varying vec2 uv;
void main() {
    gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
    uv = (transform * vec4(corner, 0.0, 1.0)).xy;
}
"""
        const val FRAGMENT = """#extension GL_OES_EGL_image_external : require
precision mediump float;
uniform samplerExternalOES frame;
uniform vec2 across;
uniform vec2 down;
varying vec2 uv;
void main() {
    gl_FragColor = 0.25 * (texture2D(frame, uv + across + down) + texture2D(frame, uv + across - down)
        + texture2D(frame, uv - across + down) + texture2D(frame, uv - across - down));
}
"""
    }
}
