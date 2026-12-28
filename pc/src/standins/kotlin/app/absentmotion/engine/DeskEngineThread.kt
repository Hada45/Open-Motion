package app.absentmotion.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.view.Surface
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import app.absentmotion.R
import app.absentmotion.audio.AudioEngine
import app.absentmotion.effects.AddedEffect
import app.absentmotion.effects.AddedEffectPreview
import app.absentmotion.effects.AddedEffectStore
import app.absentmotion.effects.addedEffectSample
import app.absentmotion.effects.changeAddedEffects
import app.absentmotion.effects.previewAddedEffect
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.effects.EffectDefinition
import app.absentmotion.fonts.FontLibrary
import app.absentmotion.fonts.prepareText
import app.absentmotion.i18n.AppText
import app.absentmotion.i18n.txt
import app.absentmotion.media.Mesh
import app.absentmotion.media.videoSamples
import app.absentmotion.effects.usedEffectIds
import app.absentmotion.media.VideoProxies
import app.absentmotion.media.mediaVersion
import app.absentmotion.media.backwardVideoUris
import app.absentmotion.media.videoUris
import app.absentmotion.model.Scene
import app.absentmotion.export.ExportDebug
import app.absentmotion.export.ExportError
import app.absentmotion.export.Smoothing
import app.absentmotion.model.videoTiming
import app.absentmotion.model.feedbackStep
import app.absentmotion.model.feedbackTrail
import app.absentmotion.model.fontNames
import app.absentmotion.model.moshPlan
import app.absentmotion.model.imageUris
import app.absentmotion.model.modelUris
import app.absentmotion.model.layerTracks
import app.absentmotion.model.mediaName
import app.absentmotion.media.loadModel
import app.absentmotion.model.videoTimeUs
import app.absentmotion.pc.engine.NativeVideoSource
import app.absentmotion.pc.engine.VideoSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object EngineDebug {
    @Volatile var failStart: String? = null
    @Volatile var forceGl = false
    @Volatile var failCheck: String? = null
    @Volatile var trailMb = 0
    @Volatile var pictureReads = 0
    @Volatile var onFrame: ((Float, Float, Float, Float) -> Unit)? = null
}

class EngineThread(private val background: Int, private val context: Context? = null, private val preferOpenGl: () -> Boolean = { false }) {
    private val tasks = java.util.concurrent.LinkedBlockingQueue<Runnable>()
    private val executor = java.util.concurrent.ThreadPoolExecutor(1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS, tasks) { Thread(null, it, "am-engine", 8L shl 20).apply { isDaemon = true } }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val mediaScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val fonts = context?.let { FontLibrary(it) }
    val audio = context?.let { AudioEngine(it) }
    private val captureLock = Mutex()
    @Volatile var lastStillMs = 0.0
    @Volatile private var closed = false
    @Volatile private var playing = false
    private val effectCatalog = MutableStateFlow(EffectCatalog(message = AppText.get(R.string.engine_loading_effects)))
    private val effectsFlow = effectCatalog.asStateFlow()
    val effects: StateFlow<EffectCatalog> get() { ensureEffects(); return effectsFlow }
    private val pictureRevision = MutableStateFlow(0L)
    val mediaRevision = pictureRevision.asStateFlow()
    val memoryDivisor = MutableStateFlow(1).asStateFlow()
    private val installedSources = MutableStateFlow<Map<String, String>>(emptyMap())
    val sources = installedSources.asStateFlow()
    val instance = instances.incrementAndGet()
    val sourcesChecked: Boolean get() = true
    @Volatile var generation = 0
    @Volatile internal var simulateGpuLoss = false
    private val renderedView = MutableStateFlow(RenderedView(0L, -1))
    val rendered = renderedView.asStateFlow()
    @Volatile var renders = 0L
        private set
    internal val output = PreviewOutput()
    val frame: ImageBitmap? get() = output.frame

    private var engine: NativeEngine? = null
    private var pendingScene: Scene? = null
    private var shownScene: Scene? = null
    private var renderedScene: app.absentmotion.model.XmlNode? = null
    private var fontsDirty = false
    @Volatile private var mediaScene: Scene? = null
    @Volatile private var mediaJob: Job? = null
    private var mediaKey: Any? = null
    private val videos = HashMap<String, AutoCloseable>()
    private val proxies = HashMap<String, Pair<File, NativeVideoSource>>()
    private val proxyLock = Mutex()
    private val mosh = context?.let { DeskMosh(it) }
    private val trailed = HashSet<Pair<String, Long>>()
    private var liveFrames: List<Pair<Long, Long?>> = emptyList()
    private var lateRetries = 0
    private var unshown = false
    private var unseen = false
    private var pictured: Set<Long> = emptySet()
    private var unshownSince = 0L
    private val loadedModels = HashMap<String, Pair<String, Int>>()
    private var loadedPictures: Map<String, String> = emptyMap()
    @Volatile private var unloaded: Set<String> = emptySet()
    @Volatile private var reloadAll = true
    private var view: PreviewView? = null
    @Volatile private var drawing: PreviewView? = null
    private var viewSerial = 0L
    private val serials = AtomicLong()
    private var outSize = IntSize.Zero
    private val renderPosted = AtomicBoolean(false)
    @Volatile private var capturing = false

    @Volatile private var effectJob: Job? = null
    private val effectAudio = app.absentmotion.effects.EffectAudio(context, mediaScope) { pictureRevision.update { it + 1 }; requestRender() }
    @Volatile private var effectsReady = false

    @Synchronized private fun ensureEffects() {
        if (closed || effectJob != null) return
        val app = context ?: return
        effectJob = mediaScope.launch {
            try {
                val catalog = EffectCatalog.read(app).also { it.givePictures(NativeEngine::effectPicture) }
                val used = (synchronized(this@EngineThread) { pendingScene } ?: mediaScene)?.node?.let(::usedEffectIds).orEmpty()
                val (first, rest) = catalog.definitions.partition { it.id in used }
                val status = java.util.concurrent.ConcurrentHashMap<String, String>()
                suspend fun load(effect: EffectDefinition) = withContext(dispatcher) { if (!closed) status[effect.id] = runCatching { engine().loadEffect(effect.runtimeXml()) }.getOrElse { e -> "shader error: ${e.message}" } }
                first.forEach { load(it) }
                effectsReady = true
                withContext(dispatcher) { renderNow() }
                rest.forEach { load(it) }
                effectCatalog.value = if (closed) catalog else catalog.withStatus { status[it.id].orEmpty() }
                effectAudio.catalog(effectCatalog.value, synchronized(this@EngineThread) { pendingScene } ?: mediaScene)
            } finally {
                effectsReady = true
            }
            withContext(dispatcher) { renderNow() }
        }
    }

    internal suspend fun awaitEffects() { ensureEffects(); effectJob?.join() }

    internal suspend fun previewAddedEffects(context: Context, added: List<AddedEffect>, pictured: Set<String> = emptySet()): List<AddedEffectPreview> {
        if (added.isEmpty()) return emptyList()
        val sample = withContext(Dispatchers.IO) { runCatching { addedEffectSample(context) }.getOrNull() }
        return try {
            withContext(dispatcher) {
                check(!closed)
                NativeEngine().use { preview ->
                    added.map {
                        coroutineContext.ensureActive()
                        previewAddedEffect(preview, it, sample.takeIf { _ -> it.definition.key !in pictured })
                    }
                }
            }
        } finally {
            sample?.recycle()
        }
    }

    internal suspend fun updateAddedEffects(store: AddedEffectStore, add: List<AddedEffectPreview> = emptyList(), remove: EffectDefinition? = null, newerOnly: Boolean = false): Boolean {
        awaitEffects()
        return captureLock.withLock {
            withContext(dispatcher) {
                val native = engine()
                val (catalog, success) = effects.value.changeAddedEffects(store, add, remove, native::loadEffect, newerOnly)
                effectCatalog.value = catalog
                effectAudio.catalog(catalog, mediaScene)
                native.forgetHeld()
                requestRender()
                success
            }
        }
    }

    internal suspend fun updateAddedEffectPlacement(change: (EffectCatalog) -> EffectCatalog) {
        awaitEffects()
        withContext(dispatcher) {
            if (!closed) effectCatalog.value = change(effectCatalog.value)
        }
    }

    fun relabelEffects(context: Context) {}

    suspend fun effectCheck(directory: File) {}

    internal fun publishSource(uri: String, identity: String?) = installedSources.update { if (identity == null) it - uri else it + (uri to identity) }

    fun textIdentity(revision: Long): String = "$instance:$revision:${fonts?.emojiIdentity() ?: app.absentmotion.fonts.EmojiStyle.System.id}"

    private var lostAt = 0L

    fun useGraphicsCard(on: Boolean) {
        GpuGuard.switch(on)
        mediaScope.launch {
            withContext(dispatcher) {
                lostAt = 0L
                simulateGpuLoss = true
                engine()
                GpuGuard.started()
            }
            requestRender()
        }
    }

    private fun engine(processor: Boolean = false): NativeEngine {
        check(!closed) { "engine closed" }
        engine?.takeIf { !capturing && (simulateGpuLoss || it.gpuLost()) }?.let { lost ->
            simulateGpuLoss = false
            val now = System.nanoTime()
            if (lostAt != 0L && now - lostAt < 60_000_000_000L && app.absentmotion.pc.engine.DesktopNative.gpuState() == 1) {
                GpuGuard.useProcessor(true)
                runCatching { app.absentmotion.desk.DeskNotify.show("AbsentMotion", AppText.get(R.string.gpu_lost_software)) }
            }
            lostAt = now
            closeVideos()
            lost.close()
            engine = null
            started.clear()
            loadedModels.clear()
            loadedPictures = emptyMap()
            reloadAll = true
            generation++
            mediaScope.launch(Dispatchers.Main) { refreshMedia() }
        }
        return engine ?: NativeEngine(processor = processor).also { next ->
            engine = next
            effectCatalog.value.loadInto(next::loadEffect)
        }
    }

    val startProblem: Deferred<String?> by lazy { mediaScope.async { withContext(dispatcher) { runCatching { engine() }.exceptionOrNull()?.message } } }

    fun attach(surface: Surface, retry: Boolean = true): Boolean = false

    private val surfaces = ArrayList<Pair<Any, IntSize>>()

    private val viewsBySurface = HashMap<Any?, PreviewView>()

    private fun applySurface() {
        val top = surfaces.lastOrNull()
        outSize = top?.second ?: IntSize.Zero
        if (top != null) requestRender()
    }

    fun attachDesktop(token: Any, size: IntSize) = synchronized(surfaces) {
        val entry = token to size
        val at = surfaces.indexOfFirst { it.first === token }
        if (at >= 0) surfaces[at] = entry else surfaces += entry
        applySurface()
    }

    fun detachDesktop(token: Any) = synchronized(surfaces) {
        if (surfaces.removeAll { it.first === token }) {
            viewsBySurface.remove(token)
            val back = viewsBySurface[surfaces.lastOrNull()?.first]
            if (back != null || surfaces.isEmpty()) synchronized(this) { view = back; viewSerial = serials.incrementAndGet() }
            applySurface()
        }
    }

    fun detach() {}

    private var fontNames: List<String>? = null

    fun setScene(next: Scene) = setSceneAt(next, null)

    fun setScene(next: Scene, timeMs: Int) = setSceneAt(next, timeMs)

    private fun setSceneAt(next: Scene, timeMs: Int?) {
        ensureEffects()
        if (drawing != null && next.node !== mediaScene?.node) app.absentmotion.pc.engine.DesktopNative.stopPreview()
        synchronized(this) { pendingScene = next }
        fonts?.let { library ->
            val names = next.fontNames()
            if (names != fontNames) {
                fontNames = names
                mediaScope.launch { names.forEach { library.resolve(it) } }
            }
        }
        val previous = mediaScene
        mediaScene = next
        audio?.setScene(next)
        if (next.node !== previous?.node) effectAudio.update(next)
        val key = listOf(next.node.imageUris(), next.node.modelUris(), next.media, videoUris(next), app.absentmotion.media.ModelDetail.budget.value)
        if (previous == null || key != mediaKey) {
            mediaKey = key
            mediaJob?.cancel()
            mediaJob = mediaScope.launch { loadMedia(next) }.also { it.invokeOnCompletion { requestRender() } }
        }
        requestRender()
    }

    private fun videoUris(scene: Scene): Set<String> = scene.layerTracks().mapNotNull { it.layer.node["fillVideo"] }.toSet() +
        scene.media.filter { (it.node["type"] ?: "").startsWith("video/") }.map { it.uri }

    private fun unreadable(file: File): String? = runCatching { app.absentmotion.media.FfampNative.openProblem(file.path) }.getOrNull()

    private fun file(uri: String): File? = runCatching { android.net.Uri.parse(uri).toFile() ?: File(uri) }.getOrNull()?.takeIf { it.isFile }

    private suspend fun loadMedia(scene: Scene, announce: Boolean = true) {
        val pictures = scene.node.imageUris()
        val clips = videoUris(scene)
        val models = scene.node.modelUris()
        val missing = HashSet<String>()
        var changed = false
        val files = withContext(Dispatchers.IO) { pictures.associateWith { file(it) } }
        val (models0, clips0) = withContext(dispatcher) {
            val native = engine()
            val kept = HashMap<String, String>()
            for (uri in pictures) {
                val before = loadedPictures[uri]
                val f = files[uri]
                if (f == null) { missing += uri; before?.let { kept[uri] = it }; continue }
                val version = "${f.length()}:${f.lastModified()}:${scene.fromAlight}"
                if (before == version) { kept[uri] = version; continue }
                EngineDebug.pictureReads++
                if (native.setPictureFile(uri, f.absolutePath, scene.fromAlight)) {
                    kept[uri] = version
                    if (before != null || uri in unloaded) changed = true
                } else { missing += uri; before?.let { kept[uri] = it } }
            }
            (loadedPictures.keys - kept.keys).forEach { native.setPicture(it, null) }
            loadedPictures = kept
            (loadedModels.keys - models).forEach { uri ->
                val count = loadedModels.remove(uri)?.second ?: 0
                repeat(count) { native.setPicture("$uri#$it", null) }
                native.setModel(uri, null)
            }
            (videos.keys - clips).forEach { uri -> videos.remove(uri)?.close(); mosh?.drop(uri); native.dropVideo(uri) }
            loadedModels.mapValues { it.value.first } to videos.keys.toSet()
        }
        for (uri in models) {
            val source = file(app.absentmotion.media.modelSource(uri)) ?: continue
            val version = "${source.length()}:${source.lastModified()}"
            if (models0[uri] == version) continue
            val resolver = context?.contentResolver ?: continue
            val (mesh, textures) = loadModel(resolver, uri, 8192) ?: continue
            try {
                if (setModel(uri, mesh, textures)) withContext(dispatcher) { loadedModels[uri] = version to textures.size }
            } finally { textures.forEach { it?.recycle() } }
        }
        if (clips.any { it !in clips0 }) app.absentmotion.pc.engine.DesktopNative.ffampFewerFrames(app.absentmotion.library.AppSettings.lighterPreview(context ?: android.content.Desk.context))
        val at = synchronized(this) { view?.timeMs } ?: 0
        val shown = runCatching { scene.videoSamples(at, false, false).mapNotNullTo(HashSet()) { it.track.layer.mediaFill?.uri } }.getOrDefault(emptySet())
        for (uri in clips.sortedBy { it !in shown }) {
            if (uri in clips0) continue
            val f = file(uri) ?: run { missing += uri; null } ?: continue
            val source = runCatching { NativeVideoSource(f) }.getOrNull() ?: runCatching { app.absentmotion.media.MediaEngine.current.videoSource(f) }.getOrNull()
            if (source == null) { android.util.Log.w("AMVideo", "cannot open the video ${f.name}"); missing += uri; continue }
            var handed = false
            try { withContext(dispatcher) { handed = true; if (closed || videos.containsKey(uri)) source.close() else videos[uri] = source } } finally { if (!handed) source.close() }
            requestRender()
            if (uri in unloaded) changed = true
        }
        context?.let { app ->
            if (announce) { scene.backwardVideoUris().forEach { VideoProxies.requestBackward(app, it) }; scene.videoUris().forEach { VideoProxies.request(app, it) } }
            loadProxies(app, scene)
        }
        if (announce) {
            if (reloadAll) changed = true
            reloadAll = false
            unloaded = missing
        }
        if (changed) pictureRevision.update { it + 1 }
    }

    private suspend fun loadProxies(app: Context, scene: Scene) = proxyLock.withLock {
        val wanted = scene.videoUris().mapNotNull { uri -> VideoProxies.ready(app, uri, mediaVersion(app, uri))?.let(::file)?.let { uri to it } }.toMap()
        val current = withContext(dispatcher) { proxies.mapValues { it.value.first } }
        val opened = wanted.filter { (uri, proxy) -> current[uri] != proxy }.mapValues { (_, proxy) -> runCatching { NativeVideoSource(proxy) }.getOrNull() }
        val dropped = current.keys.filter { wanted[it] != current[it] }
        val originals = dropped.associateWith { uri -> file(uri)?.let { f -> runCatching { NativeVideoSource(f) }.getOrNull() } }
        withContext(NonCancellable + dispatcher) {
            for (uri in dropped) {
                proxies.remove(uri)?.second?.close()
                val original = originals[uri] ?: continue
                if (closed || videos[uri] !is NativeVideoSource) original.close() else videos.put(uri, original)?.close()
            }
            for ((uri, source) in opened) {
                if (source == null) continue
                if (closed) source.close() else proxies.put(uri, wanted.getValue(uri) to source)?.second?.close()
            }
            if (!closed && (dropped.isNotEmpty() || opened.values.any { it != null })) engine?.forgetHeld()
            if (!closed) restOriginals()
        }
    }

    internal suspend fun restOriginals(): Int = withContext(dispatcher) { proxies.keys.sumOf { (videos[it] as? NativeVideoSource)?.rest() ?: 0 } }

    fun refreshMedia() { mediaScene?.let { scene -> mediaKey = null; setScene(scene) } }

    suspend fun forgetMedia() {
        mediaScene = null
        mediaKey = null
        mediaJob?.cancelAndJoin()
        captureLock.withLock {
            if (closed) return
            loadMedia(NoMedia, announce = false)
            reloadAll = true
            proxyLock.withLock { withContext(dispatcher) { proxies.values.forEach { it.second.close() }; proxies.clear() } }
        }
        trimMemory()
    }

    internal suspend fun heldGraphics(): Long = withContext(dispatcher) { engine?.gpuBytes() ?: 0L }

    internal suspend fun loadedMediaCount(): Int = withContext(dispatcher) { videos.size + proxies.size + loadedPictures.size + loadedModels.size }

    suspend fun awaitMedia() {
        do { val loading = mediaJob; loading?.join() } while (loading !== mediaJob)
    }

    suspend fun awaitVideoFrames(scene: Scene, timeMs: Int) {}

    fun holdVideo(): Job? { VideoProxies.paused = true; return null }

    fun trimMemory(all: Boolean = false) {
        if (!closed && !capturing) runCatching {
            executor.execute {
                if (!closed && !capturing) {
                    if (all) engine?.release() else engine?.trim()
                    output.trim()
                    videos.values.forEach { (it as? NativeVideoSource)?.rest() }
                    proxies.values.forEach { it.second.rest() }
                }
            }
        }
    }

    fun releaseVideo(): Job? { VideoProxies.paused = false; return null }

    fun setPlaying(value: Boolean) {
        playing = value
        VideoProxies.playing = value
        if (!value) requestRender()
    }

    suspend fun maxPictureSize(): Int = withContext(dispatcher) { if (closed) 1 else engine().maxPictureSize }

    suspend fun setPicture(uri: String, bitmap: Bitmap?, layerId: Long = 0, resized: Boolean = false): Boolean = withContext(dispatcher) {
        !closed && engine().setPicture(uri, bitmap, layerId).also { requestRender() }
    }

    suspend fun setModel(uri: String, mesh: Mesh?, textures: List<Bitmap?>): Boolean = withContext(dispatcher) {
        if (closed) return@withContext false
        val native = engine()
        textures.forEachIndexed { index, bitmap -> native.setPicture("$uri#$index", bitmap) }
        native.setModel(uri, mesh).also { if (mesh != null) { native.forgetHeld(); pictureRevision.update { it + 1 } }; requestRender() }
    }

    suspend fun setPicture(uri: String, buffer: HardwareBuffer, layerId: Long = 0, opaque: Boolean = true): Boolean = false

    fun setView(view: PreviewView): Long {
        drawing?.let { if (it != view) app.absentmotion.pc.engine.DesktopNative.stopPreview() }
        val serial = serials.incrementAndGet()
        synchronized(this) { this.view = view; viewSerial = serial }
        synchronized(surfaces) { viewsBySurface[surfaces.lastOrNull()?.first] = view }
        requestRender()
        return serial
    }

    fun restart() { requestRender() }

    internal fun videoFrameReady() = requestRender()

    private fun requestRender() {
        if (closed || !renderPosted.compareAndSet(false, true)) return
        try {
            executor.execute { renderPosted.set(false); renderNow() }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
    }

    private var timedText = false
    private var physicsTextActive = false
    private var preparedAt = Int.MIN_VALUE
    private var physicsAt = Int.MIN_VALUE
    private val physicsText = app.absentmotion.editor.PhysicsTextCache()
    private var liveTime = Int.MIN_VALUE
    private var movedAt = 0L
    private var settleFor = -1L
    private var sharpShown = false

    private fun applyPending(timeMs: Int) {
        if (closed || capturing) return
        effectAudio.install(engine())
        engine().setSpaceView(null)
        val (pending, again) = synchronized(this) { pendingScene.also { pendingScene = null } to fontsDirty.also { fontsDirty = false } }
        val next = pending ?: shownScene.takeIf { again || timedText && preparedAt != timeMs }
        if (next != null) {
            try {
                installScene(next, timeMs, keepHeld = pending == null && !again)
                if (next.node !== shownScene?.node) {
                    timedText = animatesTextSpacing(next.node)
                    physicsTextActive = app.absentmotion.editor.hasTextPhysics(next.node)
                    physicsAt = Int.MIN_VALUE
                }
                preparedAt = timeMs
                shownScene = next
                if (physicsTextActive) physicsAt = timeMs
            } catch (e: IllegalArgumentException) {
                android.util.Log.e("AMEngine", "scene rejected", e)
            }
            return
        }
        val active = shownScene
        if (active != null && physicsTextActive && physicsAt != timeMs) {
            engine().applyTextPhysics(physicsText, active, timeMs)
            physicsAt = timeMs
        }
    }

    private fun syncVideo(scene: Scene?, timeMs: Int, exact: Boolean = true, strict: Boolean = false, preview: Boolean = false): Boolean {
        scene ?: return true
        fun source(uri: String): AutoCloseable? = (if (preview) proxies[uri]?.second else null) ?: videos[uri] ?: proxies[uri]?.second
        var current = true
        unshown = false
        unseen = false
        engine().clearLayerFrames()
        val late = ArrayList<Triple<String, Long, Pair<NativeVideoSource, Long>>>()
        val trails = ArrayList<Triple<app.absentmotion.model.LayerTrack, Long, Double>>()
        val stale = HashSet<Long>()
        for (track in scene.layerTracks()) {
            val layer = track.layer
            val uri = layer.node["fillVideo"] ?: continue
            val mapped = track.timeAt(timeMs.toDouble(), true) ?: continue
            val localTime = mapped.ms.toInt()
            val at = layer.videoTimeUs(localTime, track.scene).coerceAtLeast(0)
            when (val source = source(uri)) {
                is NativeVideoSource -> {
                    val stalled = strict && (stalls[uri] ?: 0) >= MOST_STALLS
                    val shown = if (stalled) -1 else if (strict && ExportDebug.stuckVideo.getAndUpdate { maxOf(it - 1, 0) } > 0) 0 else engine().showVideoLayer(uri, layer.id, source, at, exact, if (exact) 15000 else 0)
                    if (strict) {
                        if (shown == 0) {
                            stalls.merge(uri, 1, Int::plus)
                            android.util.Log.w("AMExport", "the decoder of a clip stopped at $timeMs ms, opening it again")
                            videos.values.forEach { (it as? NativeVideoSource)?.rest() }
                        }
                        if (shown != 1 || ExportDebug.lostVideo.getAndUpdate { maxOf(it - 1, 0) } > 0) showSpare(scene, uri, layer.id, at, localTime)
                    } else if (shown == 0) { if (exact) current = false else late += Triple(uri, layer.id, source to at) }
                    if (shown != 1 && exact) stale += layer.id
                }
                is VideoSource -> {
                    val frame = source.frame(at / 1000)
                    if (frame != null) engine().setLayerFrame(uri, layer.id, frame.width, frame.height, frame.rgba) else if (strict) showSpare(scene, uri, layer.id, at, localTime)
                    if (frame == null) stale += layer.id
                }
                null -> if (strict && !scene.isMissing(uri)) file(uri)?.let { throw ExportError(txt(R.string.media_error_video_unavailable, listOfNotNull(scene.mediaName(uri), unreadable(it)).joinToString(": "))) }
            }
            mosh?.apply(track.scene, layer, localTime, engine(), strict)
            trails += Triple(track, at, mapped.ms)
        }
        val until = System.nanoTime() + LIVE_VIDEO_WAIT_MS * 1_000_000L
        for ((uri, id, pick) in late) {
            val left = ((until - System.nanoTime()) / 1_000_000L).toInt().coerceAtLeast(0)
            if (engine().showVideoLayer(uri, id, pick.first, pick.second, false, left) == 0) {
                current = false
                stale += id
                if (!engine().hasLayerFrame(uri, id)) {
                    unshown = true
                    if (id !in pictured) unseen = true
                }
            }
        }
        if (!exact && playing) {
            val asked = trails.mapTo(HashSet()) { it.first.layer.id }
            for (cuts in 1..2) {
                var ready = true
                for (sample in scene.videoSamples(timeMs, true, warm = true, cuts = cuts)) {
                    val layer = sample.layer
                    val uri = layer.node["fillVideo"] ?: continue
                    val source = source(uri) as? NativeVideoSource ?: continue
                    if (asked.add(layer.id) && engine().showVideoLayer(uri, layer.id, source, layer.videoTimeUs(sample.timeMs.toInt(), sample.scene).coerceAtLeast(0), false, WARM_VIDEO) == 0) ready = false
                }
                if (!ready) break
            }
        }
        for ((track, at, localMs) in trails) if (track.layer.id !in stale && !syncTrail(track, at, localMs, exact, ::source)) current = false
        if (!exact) {
            val frames = trails.map { (track, at) -> track.layer.id to at.takeIf { track.layer.id !in stale && track.layer.node["fillVideo"]?.let(::source) != null } }
            if (!playing && frames != liveFrames) engine().forgetHeld()
            liveFrames = frames
            pictured = trails.mapNotNullTo(HashSet()) { (track) -> track.layer.id.takeIf { id -> id in pictured || track.layer.node["fillVideo"]?.let { engine().hasLayerFrame(it, id) } == true } }
        }
        return current
    }

    private val spares = HashMap<String, VideoSource?>()
    private val stalls = HashMap<String, Int>()

    private fun showSpare(scene: Scene, uri: String, layer: Long, at: Long, timeMs: Int) {
        val source = spares.getOrPut(uri) { file(uri)?.let { f -> listOf(true, false).firstNotNullOfOrNull { runCatching { app.absentmotion.media.MediaEngine.current.videoSource(f, Int.MAX_VALUE, software = it) }.getOrNull() } } }
        val step = 1000 / (source?.info?.fps?.takeIf { it > 0 } ?: 30.0)
        val frame = source?.let { s -> (0..SPARE_FRAMES).firstNotNullOfOrNull { back -> s.frame((at / 1000 - back * step).toLong().coerceAtLeast(0)) } }
            ?: throw ExportError(txt(R.string.media_error_video_unavailable, "${scene.mediaName(uri)}, ${"%d:%02d".format(java.util.Locale.ROOT, timeMs / 60000, timeMs / 1000 % 60)}"))
        android.util.Log.w("AMExport", "a video frame at $timeMs ms could not be decoded, showing the one before it")
        engine().setLayerFrame(uri, layer, frame.width, frame.height, frame.rgba)
    }

    private fun syncTrail(track: app.absentmotion.model.LayerTrack, at: Long, localMs: Double, exact: Boolean, sources: (String) -> AutoCloseable?): Boolean {
        val layer = track.layer
        val uri = layer.node["fillVideo"] ?: return true
        val times = layer.feedbackTrail(localMs, track.scene, exact || playing)
        if (times == null) {
            if (trailed.remove(uri to layer.id)) engine().videoTrail(uri, layer.id, 0, LongArray(0), 1f)
            return true
        }
        trailed += uri to layer.id
        EngineDebug.trailMb.takeIf { it > 0 }?.let { engine().trailBudget(it, it * 2) }
        val timing = layer.videoTiming
        val missing = engine().videoTrail(uri, layer.id, at, LongArray(times.size) { layer.videoTimeUs(times[it], track.scene, timing).coerceAtLeast(0) }, layer.feedbackStep(localMs, track.scene))
        if (missing.isEmpty() || (!exact && playing) || layer.moshPlan(localMs, track.scene) != null) return true
        fun show(us: Long): Boolean = when (val source = sources(uri)) {
            is NativeVideoSource -> engine().showVideoLayer(uri, layer.id, source, us, true, if (exact) 15000 else 500) == 1
            is VideoSource -> source.frame(us / 1000)?.let { engine().setLayerFrame(uri, layer.id, it.width, it.height, it.rgba) } == true
            else -> false
        }
        val batch = missing.sorted().let { if (exact) it else it.takeLast(TRAIL_BATCH) }
        batch.forEach { if (show(it)) engine().videoTrailKeep(uri, layer.id, it) }
        show(at)
        return exact || batch.size == missing.size
    }

    private class Started(var serial: Long, var timeMs: Int, val width: Int, val height: Int, val at: Long, val drawMs: Double, val feedMs: Float)

    private val started = ArrayDeque<Started>()
    private val finishPosted = AtomicBoolean(false)
    private var finishedAt = 0L
    private var ahead = true

    private fun finishOne(): Boolean {
        val native = engine ?: return false.also { started.clear() }
        if (started.isEmpty() || !native.previewReady()) return false
        val first = started.removeFirst()
        val now = System.nanoTime()
        val gpuMs = (now - maxOf(first.at, finishedAt)) / 1e6
        finishedAt = now
        if (!output.finish(native, first.width, first.height)) {
            started.clear()
            ahead = false
            requestRender()
            return false
        }
        lastRenderMs = maxOf(first.drawMs, gpuMs)
        EngineDebug.onFrame?.invoke(first.feedMs, first.drawMs.toFloat(), gpuMs.toFloat(), (System.nanoTime() - now) / 1e6f)
        renders++
        renderedView.value = RenderedView(first.serial, first.timeMs)
        return true
    }

    private fun finishStarted() {
        while (started.isNotEmpty() && (started.size > 1 || tasks.isEmpty()) && !closed) if (!finishOne()) Thread.sleep(0, 300_000)
        if (started.isNotEmpty() && !closed && finishPosted.compareAndSet(false, true)) executor.execute { finishPosted.set(false); if (!closed) app.absentmotion.platform.withAutoReleasePool { finishStarted() } }
    }

    private fun renderNow() {
        if (closed || capturing || (effectJob != null && !effectsReady)) return
        app.absentmotion.platform.withAutoReleasePool {
            val (v, serial) = synchronized(this) { view to viewSerial }
            try {
                applyPending(v?.timeMs ?: 0)
                if (v == null || outSize.width <= 0 || outSize.height <= 0) return@withAutoReleasePool
                val w = (outSize.width / v.divisor).coerceAtLeast(1)
                val h = (outSize.height / v.divisor).coerceAtLeast(1)
                val now = System.nanoTime()
                if (v.timeMs != liveTime) { liveTime = v.timeMs; movedAt = now; lateRetries = 0 }
                val sharp = proxies.isNotEmpty() && !playing && now - movedAt >= SHARP_AFTER_MS * 1_000_000L
                if (sharp != sharpShown) {
                    sharpShown = sharp
                    engine().forgetHeld()
                    if (!sharp) proxies.keys.forEach { (videos[it] as? NativeVideoSource)?.rest() }
                }
                if (!sharp && !playing && proxies.isNotEmpty() && settleFor != movedAt) {
                    settleFor = movedAt
                    mediaScope.launch { delay(SHARP_AFTER_MS + 5); requestRender() }
                }
                engine().setPlaying(playing)
                val fed = System.nanoTime()
                val onTime = syncVideo(mediaScene, v.timeMs, exact = false, preview = !sharp)
                VideoProxies.showed(onTime)
                if (onTime) lateRetries = 0
                else {
                    val wait = when { playing || ++lateRetries < 60 -> 8L; lateRetries < 90 -> 100L; else -> 1000L }
                    mediaScope.launch { delay(wait); requestRender() }
                }
                val sceneChanged = shownScene?.node !== renderedScene
                if (!unshown) unshownSince = 0L else if (unshownSince == 0L) unshownSince = System.nanoTime()
                if (!sceneChanged && unshown && output.shown && (playing && unseen || System.nanoTime() - unshownSince < UNSHOWN_HOLD_MS * 1_000_000L)) return@withAutoReleasePool
                val native = engine()
                native.setCameraView(v.camera)
                native.setSpaceView(v.space)
                native.setAccurateBlur(v.accurateBlur)
                native.setMoving(playing || v.moving)
                val begun = System.nanoTime()
                if (playing && output.same(native, w, h, background, v)) {
                    renderedScene = shownScene?.node
                    EngineDebug.onFrame?.invoke((begun - fed) / 1e6f, (System.nanoTime() - begun) / 1e6f, 0f, 0f)
                    lastRenderMs = minOf(lastRenderMs, 1000.0 / maxOf(30, mediaScene?.fps ?: 30))
                    renders++
                    val last = started.lastOrNull()?.also { it.serial = serial; it.timeMs = v.timeMs }
                    if (last == null) renderedView.value = RenderedView(serial, v.timeMs) else finishStarted()
                    return@withAutoReleasePool
                }
                if (playing && ahead && !v.accurateBlur && output.shown && output.start(native, w, h, background, v)) {
                    renderedScene = shownScene?.node
                    val now = System.nanoTime()
                    started += Started(serial, v.timeMs, w, h, now, (now - begun) / 1e6, (begun - fed) / 1e6f)
                    finishStarted()
                    return@withAutoReleasePool
                }
                started.clear()
                drawing = v.takeIf { it.accurateBlur }
                val drawn = try { output.draw(native, w, h, background, v) } finally { drawing = null }
                if (drawn) {
                    renderedScene = shownScene?.node
                    lastRenderMs = output.renderMs(native, begun)
                    EngineDebug.onFrame?.let { tell -> app.absentmotion.pc.engine.DesktopNative.previewTimes().let { tell((begun - fed) / 1e6f, it[0], it[1], it[2]) } }
                    renders++
                    renderedView.value = RenderedView(serial, v.timeMs)
                }
            } catch (e: Exception) {
                if (!closed) android.util.Log.e("AMEngine", "preview rendering failed", e)
            }
        }
    }

    suspend fun capturePreviewFrame(document: Scene, timeMs: Int, width: Int, height: Int, accurateBlur: Boolean, accept: () -> Boolean): ByteArray? {
        ensureEffects()
        if (closed || playing || mediaJob?.isActive == true || effectJob?.isActive == true || !accept() || !captureLock.tryLock()) return null
        try {
            return withContext(dispatcher) {
                if (closed || mediaScene != document || !accept()) return@withContext null
                applyPending(timeMs)
                if (!syncVideo(document, timeMs, preview = true)) return@withContext null
                val started = System.nanoTime()
                engine().previewStill(timeMs.toDouble(), width, height, accurateBlur).also { lastStillMs = (System.nanoTime() - started) / 1e6 }
            }
        } finally { captureLock.unlock() }
    }

    private suspend fun <T> query(timeMs: Int, space: SpaceView? = null, block: (NativeEngine) -> T): T = captureLock.withLock {
        withContext(dispatcher) { applyPending(timeMs); block(engine().also { it.setSpaceView(space) }) }
    }

    suspend fun layerQuad(layerId: Long, timeMs: Int, space: SpaceView? = null): FloatArray? = query(timeMs, space) { it.layerQuad(layerId, timeMs.toDouble()) }
    suspend fun propertyNumbers(layerId: Long, effect: Int, name: String, timeMs: Int): FloatArray? = query(timeMs) { it.propertyNumbers(layerId, effect, name, timeMs.toDouble()) }
    suspend fun layerMatrix(layerId: Long, timeMs: Int, space: SpaceView? = null): FloatArray? = query(timeMs, space) { it.layerMatrix(layerId, timeMs.toDouble()) }
    suspend fun layerBounds(layerId: Long, timeMs: Int, space: SpaceView? = null): FloatArray? = query(timeMs, space) { it.layerBounds(layerId, timeMs.toDouble()) }

    suspend fun layerBounds(ids: LongArray, timeMs: Int): List<FloatArray?> = query(timeMs) { engine -> ids.map { engine.layerBounds(it, timeMs.toDouble()) } }
    suspend fun modelJoints(layerId: Long, timeMs: Int, space: SpaceView? = null): FloatArray? = query(timeMs, space) { it.modelJoints(layerId, timeMs.toDouble()) }
    suspend fun layerOutline(layerId: Long, timeMs: Int): String? = query(timeMs) { it.layerOutline(layerId, timeMs.toDouble()) }
    suspend fun hitTest(x: Float, y: Float, timeMs: Int, space: SpaceView? = null): Long = query(timeMs, space) { it.hitTest(x, y, timeMs.toDouble()) }

    internal suspend fun previewForTest(width: Int, height: Int): ByteArray? = withContext(dispatcher) { applyPending(0); engine().still(0.0, width, height) }

    private fun installScene(document: Scene, timeMs: Int, keepHeld: Boolean = false) {
        engine().setScene(fonts?.prepareText(document, timeMs) ?: document.node, context?.cacheDir, keepHeld)
        if (app.absentmotion.editor.hasTextPhysics(document.node)) engine().applyTextPhysics(physicsText, document, timeMs)
    }

    private suspend fun <T> withDocument(document: Scene, timeMs: Int, block: suspend () -> T): T = captureLock.withLock {
        awaitMedia()
        ensureEffects()
        effectJob?.join()
        fonts?.let { library -> document.fontNames().forEach { library.resolve(it) } }
        val sound = effectAudio.capture(document)
        var shown: Scene? = null
        try {
            loadMedia(document, announce = false)
            withContext(dispatcher) {
                check(!closed) { "engine closed" }
                applyPending(timeMs)
                shown = shownScene
                capturing = true
                app.absentmotion.pc.engine.DesktopNative.ffampFullFrames(true)
                installScene(document, timeMs)
                effectAudio.install(engine(), sound)
            }
            block()
        } finally {
            withContext(NonCancellable + dispatcher) {
                try {
                    (mediaScene ?: shown)?.let { back ->
                        val at = view?.timeMs ?: 0
                        installScene(back, at)
                        shownScene = back
                        timedText = animatesTextSpacing(back.node)
                        physicsTextActive = app.absentmotion.editor.hasTextPhysics(back.node)
                        preparedAt = at
                        physicsAt = at
                    }
                } finally {
                    capturing = false
                    spares.values.forEach { it?.close() }
                    spares.clear()
                    stalls.clear()
                    app.absentmotion.pc.engine.DesktopNative.ffampFullFrames(false)
                }
            }
            withContext(NonCancellable) { if (!closed && (mediaScene != null || engine != null)) loadMedia(mediaScene ?: NoMedia, announce = false) }
            requestRender()
        }
    }

    suspend fun stillPng(xml: String, timeMs: Int, width: Int, height: Int, file: File): Boolean =
        stillPng(withContext(Dispatchers.Default) { Scene.parse(xml) }, timeMs, width, height, file)

    suspend fun stillPng(document: Scene, timeMs: Int, width: Int, height: Int, file: File): Boolean = runCatching {
        withDocument(document, timeMs) {
            val pixels = withContext(dispatcher) { syncVideo(document, timeMs, strict = true); engine().still(timeMs.toDouble(), width, height) }
            pixels != null && writePng(pixels, width, height, file)
        }
    }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; false }

    inner class ExportSession internal constructor(private val document: Scene, private val interpolation: DeskInterpolation?) {
        suspend fun still(timeMs: Int, width: Int, height: Int): ByteArray? = withContext(dispatcher) {
            app.absentmotion.platform.withAutoReleasePool { applyFonts(timeMs); syncVideo(document, timeMs, strict = true) }
            interpolation?.apply(document, timeMs, engine())
            app.absentmotion.platform.withAutoReleasePool { engine().still(timeMs.toDouble(), width, height) }?.let { drawn -> filled(timeMs, width, height, drawn) { it.still(timeMs.toDouble(), width, height) } }
        }
        suspend fun stillInto(timeMs: Int, width: Int, height: Int, out: ByteArray): Boolean = withContext(dispatcher) {
            app.absentmotion.platform.withAutoReleasePool { applyFonts(timeMs); syncVideo(document, timeMs, strict = true) }
            interpolation?.apply(document, timeMs, engine())
            if (app.absentmotion.platform.withAutoReleasePool { engine().stillInto(timeMs.toDouble(), width, height, out) } && ExportDebug.lostStills.getAndUpdate { maxOf(it - 1, 0) } == 0) return@withContext true.also { refill(timeMs, width, height, out) }
            val frame = Triple(timeMs, width, height)
            renew()
            redraw(frame, out) == 1 || renew(processor = true) && redraw(frame, out) == 1
        }
        private var drawn: Triple<Int, Int, Int>? = null
        private var renewed = false
        internal var processor = false
            private set
        suspend fun frameInto(timeMs: Int, width: Int, height: Int, out: ByteArray): Int = withContext(dispatcher) {
            app.absentmotion.platform.withAutoReleasePool { applyFonts(timeMs); syncVideo(document, timeMs, strict = true) }
            interpolation?.apply(document, timeMs, engine())
            val got = app.absentmotion.platform.withAutoReleasePool {
                engine().exportFrame(timeMs.toDouble(), width, height, out).let { if (it == 1 && ExportDebug.lostReads.getAndUpdate { n -> maxOf(n - 1, 0) } > 0) -1 else it }
            }
            val before = drawn.also { drawn = Triple(timeMs, width, height) }
            if (got == 1 && before != null) refill(before.first, width, height, out)
            if (got >= 0 || before == null) return@withContext got
            var fresh = renew()
            var back = redraw(before, out)
            if (back != 1 && renew(processor = true)) { fresh = true; back = redraw(before, out) }
            if (fresh && back == 1) {
                app.absentmotion.platform.withAutoReleasePool { applyFonts(timeMs); syncVideo(document, timeMs, strict = true) }
                interpolation?.apply(document, timeMs, engine())
                val queued = app.absentmotion.platform.withAutoReleasePool { engine().exportFrame(timeMs.toDouble(), width, height, out) }
                if (queued < 0) return@withContext queued
            }
            back
        }
        suspend fun lastFrameInto(out: ByteArray?): Int = withContext(NonCancellable + dispatcher) {
            val got = engine?.exportFlush(out) ?: 0
            val before = drawn.also { drawn = null }
            if (got == 1 && out != null && before != null) refill(before.first, before.second, before.third, out)
            if (got >= 0 || out == null || before == null) return@withContext got
            renew()
            val back = redraw(before, out)
            if (back == 1 || !renew(processor = true)) back else redraw(before, out)
        }
        private var cpu: NativeEngine? = null
        private var broken = false
        private var empties = 0
        private var emptyLayers = emptyList<Long>()
        internal fun closeProcessor() { cpu?.close(); cpu = null }
        private fun shownAt(timeMs: Int) = document.layerTracks().filter { it.timeAt(timeMs.toDouble(), true) != null }
        private fun plainAt(timeMs: Int): Boolean {
            val shown = shownAt(timeMs)
            return shown.any { it.layer.node["fillVideo"] != null || it.layer.node["fillImage"] != null } &&
                shown.none { track -> (track.parents.map { it.first } + track.layer).any { l -> l.node.children.any { it.name == "effect" } } }
        }
        private fun drawnEmpty(timeMs: Int, width: Int, height: Int, pixels: ByteArray): Boolean {
            if (processor || interpolation != null || GpuGuard.noGpu || !app.absentmotion.platform.PlatformFeatures.desktop) return false
            if (ExportDebug.emptyPlain && plainAt(timeMs)) pixels.fill(0)
            if (!app.absentmotion.export.flatPixels(pixels, width, height)) { empties = 0; return false }
            if (!plainAt(timeMs)) return false
            if (broken) return true
            val shown = shownAt(timeMs)
            if (shown.none { it.layer.node["fillImage"] != null || it.layer.node["fillVideo"]?.let { uri -> (videos[uri] as? NativeVideoSource)?.flat(it.layer.id) != true } == true }) return false
            val layers = shown.map { it.layer.id }
            if (layers != emptyLayers) { emptyLayers = layers; empties = 0 }
            return empties++ < EMPTY_CHECKS || empties % EMPTY_CHECK_EVERY == 0
        }
        private fun onProcessor(timeMs: Int, draw: (NativeEngine) -> ByteArray?): ByteArray? {
            ExportDebug.processorDraws.incrementAndGet()
            val card = engine()
            val name = app.absentmotion.library.CrashLogs.gpu
            val made = cpu == null
            engine = cpu ?: NativeEngine(processor = true).also { cpu = it }
            app.absentmotion.library.CrashLogs.gpu = name
            try {
                if (made) loadedPictures.keys.forEach { uri -> file(uri)?.let { engine().setPictureFile(uri, it.absolutePath, document.fromAlight) } }
                if (made || timedText || hasPhysics) installScene(document, timeMs)
                syncVideo(document, timeMs, strict = true)
                return draw(engine())
            } finally { engine = card }
        }
        private fun filled(timeMs: Int, width: Int, height: Int, drawn: ByteArray, draw: (NativeEngine) -> ByteArray?): ByteArray {
            if (!drawnEmpty(timeMs, width, height, drawn)) return drawn
            val made = onProcessor(timeMs, draw) ?: return drawn
            if (!broken && !app.absentmotion.export.flatPixels(made, width, height)) {
                broken = true
                android.util.Log.w("AMExport", "the graphics card drew an empty picture at $timeMs ms, the processor draws such pictures")
            }
            return made
        }
        private fun refill(timeMs: Int, width: Int, height: Int, out: ByteArray) {
            filled(timeMs, width, height, out) { cpu -> out.takeIf { cpu.stillInto(timeMs.toDouble(), width, height, out) } }
        }
        private suspend fun renew(processor: Boolean = false): Boolean {
            if (processor && !app.absentmotion.platform.PlatformFeatures.desktop) return false
            val lost = engine ?: return false
            if (if (processor) this.processor else renewed || !(simulateGpuLoss || lost.gpuLost())) return false
            android.util.Log.w("AMExport", if (processor) "the graphics card cannot draw this frame, going on drawing on the processor" else "the graphics card stopped responding, going on with a new engine")
            renewed = true
            simulateGpuLoss = false
            dropEngine()
            if (processor) {
                this.processor = true
                engine(processor = true)
            }
            installScene(document, 0)
            effectAudio.restore(engine())
            textTime = 0
            loadMedia(document, announce = false)
            context?.let { loadProxies(it, document) }
            return true
        }
        private suspend fun redraw(frame: Triple<Int, Int, Int>, out: ByteArray): Int {
            val (timeMs, width, height) = frame
            android.util.Log.w("AMExport", "the frame at $timeMs ms could not be read back, drawing it again")
            applyFonts(timeMs); syncVideo(document, timeMs, strict = true); interpolation?.apply(document, timeMs, engine())
            return if (engine().stillInto(timeMs.toDouble(), width, height, out) && ExportDebug.lostDraws.getAndUpdate { maxOf(it - 1, 0) } == 0) 1 else -1
        }
        suspend fun previewStill(timeMs: Int, width: Int, height: Int, accurateBlur: Boolean): ByteArray? = withContext(dispatcher) {
            app.absentmotion.platform.withAutoReleasePool {
                applyFonts(timeMs); syncVideo(document, timeMs); engine().previewStill(timeMs.toDouble(), width, height, accurateBlur)
            }
        }
        suspend fun attach(surface: Surface): Long = throw UnsupportedOperationException("Surface export is not used on desktop")
        suspend fun detach(target: Long) {}
        suspend fun render(target: Long, timeMs: Int, presentTimeNs: Long): Boolean = false
        suspend fun stampsPresentTime(): Boolean = false
        suspend fun openGl(): Boolean = false
        suspend fun renderInto(buffer: HardwareBuffer, timeMs: Int): Boolean = still(timeMs, buffer.width, buffer.height) != null
        suspend fun releaseBuffers() {}
        private var textTime = 0
        private val timedText by lazy { animatesTextSpacing(document.node) }
        private val hasPhysics by lazy { app.absentmotion.editor.hasTextPhysics(document.node) }
        private fun applyFonts(timeMs: Int) {
            if (timeMs == textTime) return
            textTime = timeMs
            if (timedText) installScene(document, timeMs, keepHeld = true)
            else if (hasPhysics) engine().applyTextPhysics(physicsText, document, timeMs)
        }
    }

    suspend fun <T> exportSession(xml: String, smoothing: Smoothing = Smoothing(), fps: Int = 0, block: suspend ExportSession.() -> T): T =
        exportSession(withContext(Dispatchers.Default) { Scene.parse(xml) }, smoothing, fps, block)

    suspend fun <T> exportSession(document: Scene, smoothing: Smoothing = Smoothing(), fps: Int = 0, block: suspend ExportSession.() -> T): T =
        withDocument(document, 0) {
            val interpolation = if (smoothing.active) DeskInterpolation.open(checkNotNull(context) { "Frame Interpolation needs the app context" }, smoothing, fps) else null
            val session = ExportSession(document, interpolation)
            try { session.block() } finally {
                interpolation?.close()
                withContext(NonCancellable + dispatcher) { session.closeProcessor() }
                if (session.processor) {
                    withContext(NonCancellable + dispatcher) { dropEngine() }
                    if (mediaScene != null) mediaScope.launch(Dispatchers.Main) { refreshMedia() }
                }
            }
        }

    suspend fun shapeIcon(node: app.absentmotion.model.XmlNode, size: Int, color: Int): Bitmap? {
        awaitMedia()
        val xml = withContext(Dispatchers.Default) { node.toXml() }
        return withContext(dispatcher) {
            applyPending(0)
            engine().shapeIcon(fonts?.prepareText(xml) ?: xml, size, color)?.let { px ->
                Bitmap.createBitmap(size, size).apply { copyPixelsFromBuffer(ByteBuffer.wrap(px)) }
            }
        }
    }

    private fun writePng(pixels: ByteArray, width: Int, height: Int, file: File): Boolean {
        val bitmap = Bitmap.createBitmap(width, height)
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(pixels))
        return file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Volatile var lastRenderMs = 0.0

    init {
        fonts?.let { library -> mediaScope.launch { library.revision.collect { fontsDirty = true; pictureRevision.update { it + 1 }; requestRender() } } }
        context?.let { app -> mediaScope.launch { VideoProxies.revision.drop(1).collect { mediaScene?.let { loadProxies(app, it) }; requestRender() } } }
        context?.let { app -> mediaScope.launch { VideoProxies.settings.drop(1).collect { mediaScene?.videoUris()?.forEach { VideoProxies.request(app, it) } } } }
    }

    fun pixelAt(x: Float, y: Float): Int? = output.pixel(x, y)

    fun readPixel(x: Float, y: Float, done: (Int?) -> Unit) {
        mediaScope.launch { val color = withContext(dispatcher) { if (closed) null else output.pixel(x, y) }; withContext(Dispatchers.Main) { done(color) } }
    }

    suspend fun timing(): String = "{}"

    private fun dropEngine() {
        val old = engine ?: return
        closeVideos()
        old.close()
        engine = null
        loadedModels.clear()
        loadedPictures = emptyMap()
        reloadAll = true
        generation++
    }

    private fun closeVideos() {
        videos.values.forEach { it.close() }; videos.clear(); proxies.values.forEach { it.second.close() }; proxies.clear()
    }

    @Synchronized fun close() {
        if (closed) return
        closed = true
        output.close()
        if (playing) VideoProxies.playing = false
        audio?.close()
        mediaJob?.cancel()
        mediaScope.cancel()
        executor.execute {
            try { closeVideos(); mosh?.close() }
            finally { engine?.close(); engine = null; executor.shutdown() }
        }
    }
}

private val instances = AtomicLong()
private val NoMedia by lazy { Scene.create("", 16, 16, 30, 0) }


private const val LIVE_VIDEO_WAIT_MS = 12
private const val SPARE_FRAMES = 30
private const val MOST_STALLS = 2
private const val EMPTY_CHECKS = 3
private const val EMPTY_CHECK_EVERY = 30
private const val WARM_VIDEO = -1
private const val UNSHOWN_HOLD_MS = 1000
private const val TRAIL_BATCH = 6
private const val SHARP_AFTER_MS = 350L
