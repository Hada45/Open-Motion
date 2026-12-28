package app.absentmotion.engine

import app.absentmotion.effects.usedEffectIds
import android.graphics.Rect
import android.graphics.Bitmap
import android.content.Context
import android.hardware.HardwareBuffer
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import app.absentmotion.R
import app.absentmotion.audio.AudioEngine
import app.absentmotion.export.exportCheck
import app.absentmotion.i18n.AppText
import app.absentmotion.i18n.txt
import app.absentmotion.export.Smoothing
import app.absentmotion.media.VideoLibrary
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.absentmotion.effects.AddedEffect
import app.absentmotion.effects.AddedEffectPreview
import app.absentmotion.effects.AddedEffectStore
import app.absentmotion.effects.addedEffectSample
import app.absentmotion.effects.changeAddedEffects
import app.absentmotion.effects.previewAddedEffect
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.effects.EffectDefinition
import org.json.JSONArray
import org.json.JSONObject
import app.absentmotion.media.MediaLibrary
import app.absentmotion.media.Mesh
import app.absentmotion.model.layerTracks
import app.absentmotion.fonts.FontLibrary
import app.absentmotion.fonts.prepareText
import app.absentmotion.model.fontNames
import app.absentmotion.model.font
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.walkForEngine
import app.absentmotion.model.imageUris
import app.absentmotion.model.previewImages
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object EngineDebug {
    @Volatile var failStart: String? = null
    @Volatile var forceGl = false
    @Volatile var failCheck: String? = null
}

class EngineThread(private val background: Int, context: Context? = null, private val preferOpenGl: () -> Boolean = { false }) {
    private val gpuCheck = context?.let { GpuCheck(it.applicationContext) }
    internal val appContext = context?.applicationContext
    private val gpuCache = context?.cacheDir
    private val thread = HandlerThread("am-engine").apply { start() }
    private val handler = Handler(thread.looper)
    private val dispatcher = handler.asCoroutineDispatcher()
    private val mediaScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val fonts = context?.let { FontLibrary(it) }
    private var fontJob: Job? = null
    private var effectLabelsJob: Job? = null
    private var fontNames = emptyList<String>()
    private val media = context?.let { MediaLibrary(it, this) }
    private val videos = context?.let { VideoLibrary(it, this) }
    val audio = context?.let { AudioEngine(it) }
    private val captureLock = Mutex()
    private var capturing = false
    @Volatile private var droppedVideoWhileCapturing = false
    @Volatile var lastStillMs = 0.0
    @Volatile var lastRenderMs = 0.0
        private set
    @Volatile private var requestedView: PreviewView? = null
    @Volatile private var drawing: PreviewView? = null
    @Volatile private var playing = false
    private val effectCatalog = MutableStateFlow(EffectCatalog(message = AppText.get(R.string.engine_loading_effects)))
    private val effectsFlow = effectCatalog.asStateFlow()
    val effects: StateFlow<EffectCatalog> get() { ensureEffects(); return effectsFlow }

    internal suspend fun awaitEffects() { ensureEffects(); effectJob?.join() }

    internal suspend fun previewAddedEffects(context: Context, added: List<AddedEffect>, pictured: Set<String> = emptySet()): List<AddedEffectPreview> {
        if (added.isEmpty()) return emptyList()
        val sample = withContext(Dispatchers.IO) { runCatching { addedEffectSample(context) }.getOrNull() }
        return try {
            withContext(dispatcher) {
                check(!closed)
                NativeEngine(engine().backend).use { preview ->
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
                effectAudio.catalog(catalog, mediaScene ?: scene)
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

    fun relabelEffects(context: Context) {
        effectLabelsJob?.cancel()
        val local = context.createConfigurationContext(android.content.res.Configuration(context.resources.configuration))
        effectLabelsJob = mediaScope.launch {
            ensureEffects()
            effectJob?.join()
            val labels = EffectCatalog.read(local)
            withContext(dispatcher) { if (!closed) effectCatalog.value = labels.withRuntimeStatusFrom(effectCatalog.value) }
        }
    }

    suspend fun effectCheck(directory: File) {
        ensureEffects()
        effectJob?.join()
        val catalog = effectCatalog.value
        val entries = JSONArray()
        for (def in catalog.definitions) {
            val entry = JSONObject().put("id", def.id).put("status", def.status).put("category", def.category)
            if (def.available) entry.put("render", if (renderCheck(def)) "ok" else "empty")
            entries.put(entry)
        }
        val report = JSONObject().put("count", entries.length()).put("effects", entries)
        catalog.message?.let { report.put("error", it) }
        withContext(Dispatchers.IO) { File(directory, "effectcheck.json").writeText(report.toString(2)) }
    }

    private suspend fun renderCheck(def: EffectDefinition): Boolean = captureLock.withLock {
        withContext(dispatcher) {
            if (closed) return@withContext false
            applyPending()
            val shown = scene
            val xml = "<scene title=\"effectcheck\" width=\"256\" height=\"256\" fps=\"30\" totalTime=\"1000\" bgcolor=\"#00000000\">" +
                "<shape id=\"1\" label=\"t\" startTime=\"0\" endTime=\"999\" fillType=\"color\" s=\".rect\"><transform><location value=\"128,128,0\"/></transform>" +
                "<fillColor value=\"#ffc8503c\"/><property name=\"size\" type=\"vec2\" value=\"160,160\"/>" +
                def.instance().toXml().substringAfter("?>") + "</shape></scene>"
            try {
                setEngineScene(Scene.parse(xml))
                val pixels = engine().still(100.0, 128, 128)
                pixels != null && (3 until pixels.size step 4).any { pixels[it].toInt() != 0 }
            } finally { (mediaScene ?: shown)?.let { setEngineScene(it) } }
        }
    }

    @Volatile private var closed = false
    @Volatile private var mediaJob: Job? = null
    @Volatile private var mediaScene: Scene? = null
    private val pictureRevision = MutableStateFlow(0L)
    val mediaRevision = pictureRevision.asStateFlow()
    private val pictureLoads = PictureLoads()
    private class OpeningNeeds(val document: app.absentmotion.model.XmlNode, val timeMs: Int, val images: Set<String>, val model: Boolean)
    private var openingNeeds: OpeningNeeds? = null
    private val installedSources = MutableStateFlow<Map<String, String>>(emptyMap())
    val sources = installedSources.asStateFlow()
    val instance = instances.incrementAndGet()
    private val refreshes = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var checkedRefresh = 0L
    val sourcesChecked: Boolean get() = checkedRefresh == refreshes.get()

    internal fun publishSource(uri: String, identity: String?) = installedSources.update {
        if (it[uri] == identity) it else if (identity == null) it - uri else it + (uri to identity)
    }

    fun textIdentity(revision: Long): String = "$instance:$revision:${fonts?.emojiIdentity() ?: app.absentmotion.fonts.EmojiStyle.System.id}"

    private var engine: NativeEngine? = null
    private var target = 0L
    private var surface: Surface? = null
    private var lost = false
    @Volatile var generation = 0
        private set
    @Volatile internal var simulateGpuLoss = false
    private var view: PreviewView? = null
    private var scene: Scene? = null

    private val pendingScene = PendingScene<Scene>()
    private var mediaKey: List<Any?>? = null
    private var walkNode: app.absentmotion.model.XmlNode? = null
    private var walkBudget = -1
    private var walkFonts: List<String> = emptyList()
    private var walkImages: Set<String> = emptySet()
    private var walkKey: List<Any?> = emptyList()
    private val pendingView = AtomicReference<Pair<PreviewView, Long>?>(null)
    private val renderPosted = AtomicBoolean(false)
    private val retryRender = Runnable { requestRender() }
    private var gpuRetries = 0
    private val viewSerial = java.util.concurrent.atomic.AtomicLong()
    private var shownSerial = 0L
    private val renderedView = MutableStateFlow(RenderedView(0L, -1))
    val rendered = renderedView.asStateFlow()
    @Volatile var renders = 0L
        private set

    @Volatile private var effectJob: Job? = null
    private val effectAudio = app.absentmotion.effects.EffectAudio(appContext, mediaScope) { pictureRevision.update { it + 1 }; requestRender() }

    @Synchronized private fun ensureEffects() {
        if (closed || effectJob != null) return
        val app = appContext ?: return
        effectJob = mediaScope.launch {
            val catalog = EffectCatalog.read(app).also { it.givePictures(NativeEngine::effectPicture) }
            val used = (mediaScene ?: scene)?.node?.let(::usedEffectIds).orEmpty()
            val ordered = catalog.definitions.sortedBy { if (it.id in used) 0 else 1 }
            val sources = ordered.map { it.runtimeXml() }
            val ids = ordered.map { it.id }
            val status = HashMap<String, String>()
            var made = -1
            var at = 0
            var priorityDone = false
            while (at < sources.size && !closed) {
                val urgent = ids[at] in used
                if (!urgent) {
                    if (!priorityDone) {
                        priorityDone = true
                        requestRender()
                    }
                    while (playing && !closed) kotlinx.coroutines.delay(50)
                    if (closed) break
                }
                withContext(dispatcher) {
                    if (closed) return@withContext
                    val result = runCatching {
                        val native = engine()
                        if (made != generation) { made = generation; at = 0 }
                        if (mediaJob?.isActive == true) pauseWatch() else gpuCheck?.keep(native.openGl)
                        native.loadEffect(sources[at])
                    }.getOrElse { e -> "shader error: ${e.message}" }
                    status[sources[at]] = result
                    at++
                }
                if (!urgent && at % 4 == 0) kotlinx.coroutines.delay(4)
            }
            effectCatalog.value = if (closed) catalog else catalog.loadInto { status[it] ?: "" }
            effectAudio.catalog(effectCatalog.value, mediaScene ?: scene)
            withContext(dispatcher) { surviveLater(); renderNow() }
        }
    }

    private fun engine(): NativeEngine {
        check(!closed) { "engine closed" }
        if (engine?.failed == true || simulateGpuLoss && !capturing) {
            exportCheck(!capturing) { txt(R.string.engine_error_gpu_capture) }
            simulateGpuLoss = false
            target = 0L
            engine?.close()
            engine = null
            installed = null
            renderedScene = null
            lost = true
        }
        return engine ?: startEngine().also { next ->
            engine = next
            app.absentmotion.library.CrashLogs.gpu = app.absentmotion.library.gpuText(next.info)
            if (lost) {
                lost = false
                generation++
                synchronized(shown) { topSurface() }?.let { attachSoon(it) }
                Handler(android.os.Looper.getMainLooper()).post(::refreshMedia)
            }
            scene?.let { document ->
                val prepared = fonts?.prepareText(document, textTime) ?: document.node
                next.setScene(prepared, gpuCache)
                installed = prepared
                if (physicsTextActive) next.applyTextPhysics(physicsText, document, textTime)
            }
            effectCatalog.value.loadInto(next::loadEffect)
        }
    }

    @Volatile private var startFailure: String? = null
    private var attachedOnce = false
    private var watchedFrames = -1
    private var watchPaused = false

    private fun checked(engine: NativeEngine): NativeEngine {
        val check = gpuCheck ?: return engine
        if (check.drawsRight(engine) || check.knownBad(gl = !engine.openGl)) return engine
        check.trying(gl = !engine.openGl)
        val other = runCatching { NativeEngine(if (engine.openGl) NativeEngine.Backend.GRAPHITE else NativeEngine.Backend.GL) }.getOrNull() ?: return engine
        if (!check.drawsRight(other)) {
            other.close()
            return engine
        }
        Log.w("AMEngine", "switched to ${if (other.openGl) "OpenGL" else "Vulkan"} because the check picture came out wrong")
        engine.close()
        return other
    }

    private fun riskyVulkan(): Boolean {
        gpuCheck?.trying(gl = false)
        return GpuCheck.vulkanRisky(NativeEngine.vulkanDevice()).also { if (it) Log.w("AMEngine", "this GPU starts with OpenGL") }
    }

    private fun startEngine(): NativeEngine {
        startFailure?.let { throw IllegalStateException(it) }
        return try {
            EngineDebug.failStart?.let { throw IllegalStateException(it) }
            gpuCheck?.recover(::riskyVulkan)
            gpuCache?.let { dir -> runCatching { NativeEngine.usePipelineCache(dir, app.absentmotion.BuildConfig.VERSION_CODE) } }
            val compatible = app.absentmotion.Tier.compatible && appContext != null
            val order = GpuCheck.startOrder(EngineDebug.forceGl || preferOpenGl() || compatible, gpuCheck?.state(gl = true), gpuCheck?.state(gl = false), ::riskyVulkan)
                .map { if (it) NativeEngine.Backend.GL else NativeEngine.Backend.GRAPHITE }
            if (order.isEmpty()) throw IllegalStateException(GpuCheck.BOTH_CLOSED)
            gpuCheck?.trying(order[0] == NativeEngine.Backend.GL)
            val first = runCatching { NativeEngine(order[0]) }
            (first.getOrNull() ?: run {
                val failed = first.exceptionOrNull()
                Log.w("AMEngine", "${order[0]} cannot start, trying ${order.getOrNull(1)}", failed)
                try {
                    val next = checkNotNull(order.getOrNull(1)) { "skipped because it closed the app while starting" }
                    gpuCheck?.trying(next == NativeEngine.Backend.GL)
                    NativeEngine(next)
                } catch (second: Throwable) {
                    val (vulkan, gl) = if (order[0] == NativeEngine.Backend.GL) second to failed else failed to second
                    throw IllegalStateException("${vulkan?.message ?: vulkan}; OpenGL: ${gl?.message ?: gl}", second)
                }
            }).let(::checked).also {
                app.absentmotion.Tier.openGl = it.openGl
                if (compatible && it.openGl) VulkanProbe.whenProven(appContext) { if (!preferOpenGl()) app.absentmotion.Tier.vulkanProven = true }
                gpuCheck?.trying(it.openGl)
                appContext?.getSystemService(android.app.ActivityManager::class.java)?.let { manager ->
                    val memory = android.app.ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
                    it.setTrailBudget(app.absentmotion.model.trailBudgetMb(memory.totalMem shr 20, manager.isLowRamDevice, manager.memoryClass, app.absentmotion.Tier.compatible || it.openGl))
                }
                surviveLater()
            }
        } catch (t: Throwable) {
            val reason = t.message ?: t.toString()
            Log.e("AMEngine", "the engine cannot start", t)
            if (generation == 0 && !lost) startFailure = reason
            throw t as? Exception ?: IllegalStateException(reason, t)
        }
    }

    private var problemCheck: Deferred<String?>? = null

    @Synchronized fun startProblem(): Deferred<String?> =
        problemCheck?.takeUnless { it.isCompleted && startFailure.let { failure -> failure != null && failure != GpuCheck.BOTH_CLOSED } }
            ?: mediaScope.async {
                withContext(dispatcher) {
                    if (!closed) {
                        if (startFailure != GpuCheck.BOTH_CLOSED) startFailure = null
                        runCatching { engine() }
                    }
                    startFailure
                }
            }.also { problemCheck = it }

    private class Shown(val owner: Any) {
        var surface: Surface? = null
        var view: PreviewView? = null
    }

    private val shown = ArrayList<Shown>()

    class Still(val bitmap: android.graphics.Bitmap, val view: PreviewView, val owner: Any?)
    @Volatile var still: Still? = null
        set(value) {
            if (value != null) lastStill = value
            field = value
        }
    @Volatile var lastStill: Still? = null
    private val presentedTo = MutableStateFlow<Surface?>(null)
    val presented = presentedTo.asStateFlow()
    private val requestedFlow = MutableStateFlow(0L to null as PreviewView?)
    val requested = requestedFlow.asStateFlow()
    val shownView: PreviewView? get() = view

    private fun topSurface(): Surface? = shown.lastOrNull { it.surface?.isValid == true }?.surface

    fun attach(owner: Any, surface: Surface? = null) {
        val top = synchronized(shown) {
            val entry = shown.firstOrNull { it.owner === owner } ?: Shown(owner).also { shown += it }
            if (surface != null) entry.surface = surface
            topSurface()
        }
        if (surface != null && top === surface) attachSoon(surface)
    }

    fun forget(owner: Any) {
        val back = synchronized(shown) {
            val wasTop = shown.lastOrNull()?.owner === owner
            shown.removeAll { it.owner === owner }
            if (wasTop) shown.lastOrNull()?.view else null
        }
        back?.let(::setView)
    }

    private val attachSerial = java.util.concurrent.atomic.AtomicInteger()

    private fun attachSoon(surface: Surface, retry: Boolean = true): Boolean {
        val mine = attachSerial.incrementAndGet()
        return handler.post { if (mine == attachSerial.get()) attachNow(surface, retry) }
    }

    private fun attachNow(surface: Surface, retry: Boolean) {
        if (closed || synchronized(shown) { topSurface() } !== surface) return
        try {
            val previous = target
            target = 0L
            this.surface = null
            if (previous != 0L) engine().detach(previous)
            if (!attachedOnce) {
                attachedOnce = true
                gpuCheck?.trying(engine().openGl)
                watchedFrames = 0
                closeWatchLater()
            }
            target = engine().attach(surface, forEncoder = false)
            this.surface = surface
            mediaScene?.let { videos?.update(it, requestedView?.timeMs ?: 0, playing) }
            val own = synchronized(shown) { shown.lastOrNull { it.surface === surface }?.view } ?: return
            if (own !== view) pendingView.set(own to viewSerial.incrementAndGet())
            renderNow()
        } catch (e: Exception) {
            Log.e("AMEngine", "preview attachment failed", e)
            if (target == 0L) this.surface = surface
            if (retry) handler.postDelayed({ if (!closed && target == 0L && synchronized(shown) { topSurface() } === surface) attachSoon(surface, retry = false) }, 250)
        }
    }

    fun detach(surface: Surface) {
        synchronized(shown) { shown.forEach { if (it.surface === surface) it.surface = null } }
        val done = CountDownLatch(1)
        val release = Runnable {
            try {
                if (this.surface === surface) {
                    val previous = target
                    target = 0L
                    this.surface = null
                    renderedScene = null
                    renderedView.value = RenderedView(shownSerial, -1)
                    if (previous != 0L) engine?.detach(previous)
                }
            } finally { done.countDown() }
        }
        if (android.os.Looper.myLooper() == handler.looper) release.run()
        else if (handler.postAtFrontOfQueue(release)) try {
            done.await(2, java.util.concurrent.TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        val back = synchronized(shown) { topSurface() }
        if (back != null) attachSoon(back) else videos?.suspendPreview()
    }

    fun setScene(next: Scene) = setSceneAt(next, null)

    fun setScene(next: Scene, timeMs: Int) = setSceneAt(next, timeMs)

    private fun setSceneAt(next: Scene, timeMs: Int?) {
        ensureEffects()
        if (drawing != null && next.node !== mediaScene?.node) NativeEngine.nativeStopPreview()
        if (next.node !== mediaScene?.node) still = null
        pendingScene.set(next)
        val budget = app.absentmotion.media.ModelDetail.budget.value
        val fresh = next.node !== walkNode || budget != walkBudget
        if (fresh) {
            effectAudio.update(next)
            val scan = next.node.walkForEngine()
            walkNode = next.node
            walkBudget = budget
            walkFonts = scan.fonts
            walkImages = scan.images
            walkKey = listOf(scan.images, scan.models, scan.media, budget)
        }
        fonts?.let { library ->
            if (walkFonts != fontNames) {
                fontNames = walkFonts
                fontJob = mediaScope.launch { walkFonts.forEach { library.resolve(it) } }
            }
        }
        if (media != null) {
            val previous = mediaScene
            mediaScene = next
            audio?.setScene(next)
            videos?.update(next, timeMs ?: requestedView?.timeMs ?: 0, playing)
            val key = walkKey
            if (previous == null || key != mediaKey) {
                mediaKey = key
                val serial = refreshes.get()
                mediaJob?.cancel()
                val images = walkImages
                val at = timeMs ?: requestedView?.timeMs ?: 0
                mediaJob = mediaScope.launch {
                    media.update(next, next.previewImages(at), at)
                    pictureLoads.settled(images)
                    checked(serial)
                }.also { loading -> loading.invokeOnCompletion { requestRender() } }
            }
        }
        requestRender()
    }

    fun refreshMedia() {
        val next = mediaScene ?: return
        val serial = refreshes.incrementAndGet()
        mediaJob?.cancel()
        mediaJob = mediaScope.launch { media?.update(next, at = requestedView?.timeMs ?: 0); pictureLoads.settled(next.node.imageUris()); checked(serial); videos?.retry() }.also { loading -> loading.invokeOnCompletion { requestRender() } }
    }

    private fun checked(serial: Long) = synchronized(refreshes) { if (serial > checkedRefresh) checkedRefresh = serial }

    suspend fun awaitMedia() {
        do { val loading = mediaJob; loading?.join() } while (loading !== mediaJob)
    }

    suspend fun awaitVideoFrames(scene: Scene, timeMs: Int) {
        captureLock.withLock {
            try {
                withContext(dispatcher) { check(!closed) { "engine closed" }; capturing = true }
                videos?.withExact(scene, timeMs) {}
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AMVideo", "video frames are not ready at $timeMs ms", e)
            }
            finally {
                withContext(NonCancellable + dispatcher) { capturing = false; renderNow() }
                videos?.resumePreview()
            }
        }
    }

    fun holdVideo(active: Boolean = false): Job? = videos?.hold(active)

    suspend fun forgetMedia() {
        val empty = Scene.parse("""<scene width="1" height="1" fps="30" totalTime="0"/>""")
        mediaScene = null
        mediaKey = null
        walkNode = null
        walkBudget = -1
        walkKey = emptyList()
        walkFonts = emptyList()
        walkImages = emptySet()
        still = null
        mediaJob?.cancel()
        mediaJob = null
        captureLock.withLock {
            if (closed || mediaScene != null) return
            media?.update(empty)
            if (mediaScene == null) videos?.update(empty, 0, false)
            videos?.trim()?.join()
            withContext(dispatcher) {
                if (!closed) {
                    if (mediaScene == null) setEngineScene(empty, 0)
                    runCatching { engine?.trim() }
                }
            }
        }
    }

    private val followed = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    init {
        media?.let { library -> mediaScope.launch {
            for (step in followed) {
                val scene = mediaScene ?: continue
                runCatching { library.follow(scene, requestedView?.timeMs ?: 0) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; Log.w("AMMedia", "pictures could not follow", it) }
            }
        } }
    }

    private fun followPictures() {
        val library = media ?: return
        val scene = mediaScene ?: return
        if (mediaJob?.isActive != true && !library.follows(scene, requestedView?.timeMs ?: 0)) followed.trySend(Unit)
    }

    private val memoryStep = MutableStateFlow(1)
    val memoryDivisor = memoryStep.asStateFlow()
    @Volatile var onMemoryTight: (() -> Unit)? = null
    private var memoryState = 0
    private var memoryAt = 0L
    private var shortAt = 0L

    private fun watchMemory() {
        val state = NativeEngine.nativeMemoryState()
        val now = android.os.SystemClock.elapsedRealtime()
        if (state > memoryState || state == 2 && now - memoryAt >= MEMORY_AGAIN_MS) { memoryAt = now; onMemoryTight?.invoke() }
        memoryState = state
        val next = memoryStep(memoryStep.value, state, now - shortAt)
        if (next != memoryStep.value) { shortAt = now; memoryStep.value = next }
    }

    fun trimMemory() {
        media?.tighten()
        followPictures()
        videos?.trim()
        handler.post { if (!closed && !capturing) runCatching { engine?.trim(); videos?.refresh() } }
    }

    fun releaseVideo(active: Boolean = false): Job? = videos?.release(active)

    fun setPlaying(value: Boolean) {
        val paused = playing && !value
        playing = value
        if (paused) requestRender()
        app.absentmotion.media.VideoProxies.playing = value
        mediaScene?.let { videos?.update(it, requestedView?.timeMs ?: 0, value) }
    }

    internal suspend fun setVideoPicture(uri: String, buffer: HardwareBuffer, layerId: Long,
                                         exact: Boolean, standard: Int, range: Int, crop: Rect, shrink: Boolean, busy: (() -> Unit) -> Unit, accept: () -> Boolean): VideoPicture = withContext(dispatcher) {
        if (!exact && capturing) droppedVideoWhileCapturing = true
        if (closed || (!exact && capturing) || !accept()) VideoPicture.Refused
        else engine().setVideoPicture(uri, buffer, layerId, standard, range, crop, shrink && !exact, busy).also { if (!exact && it != VideoPicture.Refused && !playing) engine().forgetHeld() }
    }

    internal suspend fun setVideoFrame(uri: String, buffer: HardwareBuffer, layerId: Long, pts: Long, standard: Int = 0, range: Int = 0, crop: Rect? = null): Boolean = withContext(dispatcher) {
        !closed && engine().setVideoFrame(uri, layerId, pts, buffer, standard, range, crop)
    }

    internal suspend fun interpolateVideo(uri: String, layerId: Long, frames: LongArray, t: Float, mode: Int, soft: Boolean, blur: Float,
                                          params: FloatArray, made: android.graphics.Bitmap? = null): Boolean = withContext(dispatcher) {
        !closed && engine().interpolateVideo(uri, layerId, frames, t, mode, soft, blur, params, made)
    }

    internal suspend fun moshStart(uri: String, layerId: Long, pts: LongArray, mosh: FloatArray, flow: FloatArray, exact: Boolean): Int = withContext(dispatcher) {
        if (!exact && capturing) droppedVideoWhileCapturing = true
        if (closed || (!exact && capturing)) return@withContext -1
        engine().moshStart(uri, layerId, pts, mosh, flow).also { if (it == pts.size && !exact) renderNow() }
    }

    internal suspend fun moshFrame(uri: String, buffer: HardwareBuffer, layerId: Long, step: Int, last: Boolean, exact: Boolean,
                                   standard: Int, range: Int, crop: Rect, accept: () -> Boolean): Boolean = withContext(dispatcher) {
        if (!exact && capturing) droppedVideoWhileCapturing = true
        if (closed || (!exact && capturing) || !accept()) return@withContext false
        engine().moshFrame(uri, layerId, step, buffer, standard, range, crop).also { if (it && last && !exact) renderNow() }
    }

    internal suspend fun videoTrail(uri: String, layerId: Long, shown: Long, tags: LongArray, step: Float, exact: Boolean): LongArray = withContext(dispatcher) {
        if (!exact && capturing) droppedVideoWhileCapturing = true
        if (closed || (!exact && capturing)) LongArray(0) else engine().videoTrail(uri, layerId, shown, tags, step)
    }

    internal suspend fun videoTrailFrame(uri: String, buffer: HardwareBuffer, layerId: Long, tag: Long, exact: Boolean,
                                         standard: Int, range: Int, crop: Rect, accept: () -> Boolean): Boolean = withContext(dispatcher) {
        if (!exact && capturing) droppedVideoWhileCapturing = true
        if (closed || (!exact && capturing) || !accept()) return@withContext false
        engine().videoTrailFrame(uri, layerId, tag, buffer, standard, range, crop)
    }

    suspend fun maxPictureSize(): Int = withContext(dispatcher) { if (closed) 1 else engine().maxPictureSize }

    suspend fun setPicture(uri: String, bitmap: Bitmap?, layerId: Long = 0, resized: Boolean = false): Boolean = withContext(dispatcher) {
        if (closed) return@withContext false
        engine().setPicture(uri, bitmap, layerId).also { set ->
            if (bitmap == null) pictureLoads.removed(uri) else if (set && pictureLoads.installed(uri)) { if (resized) engine().forgetHeld() else pictureRevision.update { it + 1 } }
            renderNow(uri)
        }
    }

    suspend fun setModel(uri: String, mesh: Mesh?, textures: List<Bitmap?>): Boolean = withContext(dispatcher) {
        if (closed) return@withContext false
        val engine = engine()
        textures.forEachIndexed { k, bitmap -> engine.setPicture("$uri#$k", bitmap) }
        engine.setModel(uri, mesh).also { if (mesh != null) { engine.forgetHeld(); pictureRevision.update { it + 1 } }; renderNow() }
    }

    suspend fun setPicture(uri: String, buffer: HardwareBuffer, layerId: Long = 0, opaque: Boolean = true): Boolean = withContext(dispatcher) {
        if (closed) return@withContext false
        engine().setPicture(uri, buffer, layerId, opaque).also { pictureRevision.update { it + 1 }; renderNow() }
    }

    fun setView(view: PreviewView): Long {
        drawing?.let { if (it != view) NativeEngine.nativeStopPreview() }
        requestedView = view
        synchronized(shown) { shown.lastOrNull()?.view = view }
        mediaScene?.let { videos?.update(it, view.timeMs, playing) }
        followPictures()
        val serial = viewSerial.incrementAndGet()
        pendingView.set(view to serial)
        requestedFlow.value = serial to view
        requestRender()
        return serial
    }

    fun restart() {
        handler.post {
            if (closed) return@post
            simulateGpuLoss = true
            runCatching { engine() }.onFailure { Log.e("AMEngine", "the engine could not restart", it) }
            renderNow()
        }
    }

    private fun requestRender() {
        if (closed || !renderPosted.compareAndSet(false, true)) return
        if (!handler.post {
            renderPosted.set(false)
            renderNow()
        }) renderPosted.set(false)
    }

    internal fun videoFrameReady() = requestRender()

    private fun applyPending() {
        if (closed || capturing) return
        pendingView.getAndSet(null)?.let { (next, serial) -> view = next; shownSerial = serial; viewAt = System.nanoTime() }
        try {
            view?.let {
                engine().setCameraView(it.camera)
                engine().setSpaceView(null)
                engine().setAccurateBlur(it.accurateBlur)
                engine().setMoving(playing || it.moving)
            }
            pendingScene.take(scene)?.let { setEngineScene(it) }
            effectAudio.install(engine())
            prepareTextTime(view?.timeMs ?: 0)
        } catch (e: IllegalArgumentException) {
            Log.e("AMEngine", "scene rejected", e)
        }
    }

    private var animatedText = false
    private var physicsTextActive = false
    private var textTime = Int.MIN_VALUE
    private var physicsTime = Int.MIN_VALUE
    private val physicsText = app.absentmotion.editor.PhysicsTextCache()

    private var installed: app.absentmotion.model.XmlNode? = null
    private var renderedScene: app.absentmotion.model.XmlNode? = null

    init {
        fonts?.let { library -> mediaScope.launch {
            library.revision.collect {
                pendingScene.fontsChanged(); pictureRevision.update { it + 1 }; requestRender()
            }
        } }
    }

    private fun setEngineScene(document: Scene, timeMs: Int = view?.timeMs ?: 0, keepHeld: Boolean = false) {
        val native = engine()
        val prepared = fonts?.prepareText(document, timeMs) ?: document.node
        val sceneChanged = prepared !== installed
        if (sceneChanged) {
            native.setScene(prepared, gpuCache, keepHeld)
            installed = prepared
        } else if (!keepHeld) native.forgetHeld()
        rememberScene(document, timeMs)
        if (physicsTextActive && (sceneChanged || physicsTime != timeMs)) {
            native.applyTextPhysics(physicsText, document, timeMs)
            physicsTime = timeMs
        }
    }

    private fun rememberScene(document: Scene?, timeMs: Int) {
        if (scene?.node !== document?.node) {
            animatedText = document?.node?.let(::animatesTextSpacing) == true
            physicsTextActive = document?.node?.let { app.absentmotion.editor.hasTextPhysics(it) } == true
            physicsTime = Int.MIN_VALUE
        }
        scene = document
        textTime = timeMs
    }

    private fun restoreScene(document: Scene?) {
        if (closed) return
        if (engine?.failed == true) rememberScene(document, view?.timeMs ?: 0)
        else document?.let { setEngineScene(it) }
    }

    private fun prepareTextTime(timeMs: Int) {
        if (animatedText && textTime != timeMs) scene?.let { setEngineScene(it, timeMs, keepHeld = true) }
        if (physicsTextActive && physicsTime != timeMs) scene?.let {
            engine().applyTextPhysics(physicsText, it, timeMs)
            physicsTime = timeMs
        }
    }

    private fun pauseWatch() {
        if (gpuCheck?.pause() == true) watchPaused = true
    }

    private fun surviveLater() {
        handler.postDelayed({ if (engine?.failed != true && watchedFrames < 0) gpuCheck?.survived() }, SURVIVE_MS)
    }

    private fun closeWatchLater() {
        handler.postDelayed({ if (watchedFrames > 0 && !watchPaused && engine?.failed != true) { watchedFrames = -1; gpuCheck?.survived() } }, SURVIVE_MS)
    }

    private var viewAt = 0L
    private var drawnSerial = -1L
    private var drawnAt = 0L
    private val drawLater = Runnable { renderNow() }

    private fun waitsForVideo(ready: Boolean): Boolean {
        val again = shownSerial == drawnSerial
        val left = drawingWait(System.nanoTime() - if (again) drawnAt else viewAt, mediaScene?.fps ?: 30, ready && !again)
        if (left <= 0) return false
        handler.removeCallbacks(drawLater)
        handler.postDelayed(drawLater, left / 1_000_000 + 1)
        return true
    }

    private fun renderNow(changedPicture: String? = null) {
        if (closed || capturing) return
        try {
            applyPending()
            val v = view ?: return
            if (mediaJob?.isActive == true) {
                val document = mediaScene ?: return pauseWatch()
                val needed = openingNeeds?.takeIf { it.document === document.node && it.timeMs == v.timeMs } ?: OpeningNeeds(document.node, v.timeMs, document.previewImages(v.timeMs),
                    document.layerTracks().any { it.layer.kind == "model" && it.timeAt(v.timeMs.toDouble(), true) != null }).also { openingNeeds = it }
                if (changedPicture != null && changedPicture !in needed.images) return
                if (needed.model || !pictureLoads.ready(needed.images)) return pauseWatch()
            }
            val sceneChanged = scene?.node !== renderedScene
            val exact = mediaScene?.let { videos?.previewReady(it, v.timeMs, playing) } != false
            if (!sceneChanged && !exact && mediaScene?.let { videos?.previewShown(it, v.timeMs, playing) } == false) return pauseWatch()
            app.absentmotion.media.VideoProxies.showed(exact)
            if (playing && waitsForVideo(exact)) return
            if (target != 0L) {
                val native = engine()
                handler.removeCallbacks(drawLater)
                drawnSerial = shownSerial
                drawnAt = System.nanoTime()
                if (watchPaused) {
                    watchPaused = false
                    if (watchedFrames >= 0) { gpuCheck?.trying(native.openGl); closeWatchLater() }
                }
                val started = System.nanoTime()
                drawing = v.takeIf { it.accurateBlur }
                native.setSpaceView(v.space)
                val result = try {
                    if (target == 0L) 0 else native.renderScene(target, v.timeMs.toDouble(), v.scale, v.dx, v.dy, background, v.selectedId, v.handles, v)
                } finally {
                    drawing = null
                }
                if (result != 0 && result != SAME_PICTURE) {
                    Log.e("AMEngine", "preview rendering failed")
                } else {
                    renderedScene = scene?.node
                    if (result == 0 && watchedFrames >= 0 && ++watchedFrames >= GOOD_FRAMES) {
                        watchedFrames = -1
                        gpuCheck?.survived()
                    }
                    val ms = (System.nanoTime() - started) / 1e6
                    lastRenderMs = if (result == 0) ms else minOf(lastRenderMs, 1000.0 / maxOf(30, mediaScene?.fps ?: 30))
                    if (RenderStats.recording) RenderStats.add(ms, v.timeMs)
                    renders++
                    gpuRetries = 0
                    watchMemory()
                    if (presentedTo.value !== surface) presentedTo.value = surface
                    if (exact) renderedView.value = RenderedView(shownSerial, v.timeMs)
                }
            }
        } catch (e: Exception) {
            if (!closed) Log.e("AMEngine", "preview rendering failed", e)
        }
        if (!closed && (lost || engine?.failed == true)) {
            handler.removeCallbacks(retryRender)
            handler.postDelayed(retryRender, GPU_RETRY_MS shl gpuRetries)
            if (gpuRetries < 5) gpuRetries++
        }
    }

    suspend fun capturePreviewFrame(document: Scene, timeMs: Int, width: Int, height: Int, accurateBlur: Boolean,
                                    accept: () -> Boolean): ByteArray? {
        ensureEffects()
        if (closed || playing || mediaJob?.isActive == true || fontJob?.isActive == true || effectJob?.isActive == true || !accept() || !captureLock.tryLock()) return null
        try {
            media?.sharpen(document, timeMs, requestedView?.timeMs)
            return withContext(dispatcher) {
                if (closed || capturing || playing || target == 0L || mediaScene != document || !accept()) return@withContext null
                applyPending()
                if (videos?.previewReady(document, timeMs, false) == false) return@withContext null
                capturing = true
                try {
                    prepareTextTime(timeMs)
                    val started = System.nanoTime()
                    engine().previewStill(timeMs.toDouble(), width, height, accurateBlur).also { lastStillMs = (System.nanoTime() - started) / 1e6 }
                } finally {
                    val refreshVideos = droppedVideoWhileCapturing
                    droppedVideoWhileCapturing = false
                    capturing = false
                    prepareTextTime(requestedView?.timeMs ?: 0)
                    if (refreshVideos) videos?.refresh()
                    if (refreshVideos || pendingScene.hasPending() || scene?.node !== mediaScene?.node || scene?.node !== renderedScene) requestRender()
                }
            }
        } finally {
            captureLock.unlock()
        }
    }

    private fun seen(space: SpaceView?): NativeEngine = engine().also { it.setSpaceView(space) }

    suspend fun layerQuad(layerId: Long, timeMs: Int, space: SpaceView? = null): FloatArray? = captureLock.withLock {
        withContext(dispatcher) {
            applyPending()
            prepareTextTime(timeMs)
            seen(space).layerQuad(layerId, timeMs.toDouble())
        }
    }

    suspend fun propertyNumbers(layerId: Long, effect: Int, name: String, timeMs: Int): FloatArray? = captureLock.withLock {
        withContext(dispatcher) {
            applyPending()
            engine().propertyNumbers(layerId, effect, name, timeMs.toDouble())
        }
    }

    suspend fun layerMatrix(layerId: Long, timeMs: Int, space: SpaceView? = null): FloatArray? = captureLock.withLock {
        withContext(dispatcher) {
            applyPending()
            prepareTextTime(timeMs)
            seen(space).layerMatrix(layerId, timeMs.toDouble())
        }
    }

    suspend fun layerBounds(layerId: Long, timeMs: Int, space: SpaceView? = null): FloatArray? = captureLock.withLock {
        withContext(dispatcher) {
            applyPending()
            prepareTextTime(timeMs)
            seen(space).layerBounds(layerId, timeMs.toDouble())
        }
    }

    suspend fun layerBounds(ids: LongArray, timeMs: Int): List<FloatArray?> = captureLock.withLock {
        withContext(dispatcher) {
            applyPending()
            prepareTextTime(timeMs)
            ids.map { engine().layerBounds(it, timeMs.toDouble()) }
        }
    }

    suspend fun modelJoints(layerId: Long, timeMs: Int, space: SpaceView? = null): FloatArray? = captureLock.withLock {
        withContext(dispatcher) {
            applyPending()
            prepareTextTime(timeMs)
            seen(space).modelJoints(layerId, timeMs.toDouble())
        }
    }

    suspend fun layerOutline(layerId: Long, timeMs: Int): String? = captureLock.withLock {
        withContext(dispatcher) {
            applyPending()
            prepareTextTime(timeMs)
            engine().layerOutline(layerId, timeMs.toDouble())
        }
    }

    suspend fun hitTest(x: Float, y: Float, timeMs: Int, space: SpaceView? = null): Long = captureLock.withLock {
        withContext(dispatcher) {
            applyPending()
            prepareTextTime(timeMs)
            seen(space).hitTest(x, y, timeMs.toDouble())
        }
    }

    internal suspend fun previewForTest(width: Int, height: Int): ByteArray? = withContext(dispatcher) {
        applyPending()
        engine().still(0.0, width, height)
    }

    suspend fun stillPng(xml: String, timeMs: Int, width: Int, height: Int, file: File): Boolean =
        stillPng(withContext(Dispatchers.Default) { Scene.parse(xml) }, timeMs, width, height, file)

    suspend fun stillPng(document: Scene, timeMs: Int, width: Int, height: Int, file: File): Boolean = captureLock.withLock {
        awaitMedia()
        fontJob?.join()
        ensureEffects()
        effectJob?.join()
        fonts?.let { library -> document.fontNames().forEach { library.resolve(it) } }
        val sound = effectAudio.capture(document)
        var shown: Scene? = null
        try {
            media?.pinned = document
            media?.prepare(document, timeMs)
            withContext(dispatcher) {
                check(!closed) { "engine closed" }
                applyPending()
                shown = scene
                capturing = true
                setEngineScene(document, timeMs)
                effectAudio.install(engine(), sound)
            }
            suspend fun draw(): Boolean = withContext(dispatcher) {
                val start = System.nanoTime()
                val pixels = engine().still(timeMs.toDouble(), width, height)
                lastStillMs = (System.nanoTime() - start) / 1e6
                pixels != null && writePng(pixels, width, height, file)
            }
            videos?.withExact(document, timeMs) { draw() } ?: draw()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("AMVideo", "Cannot capture exact video still", e)
            false
        } finally {
            media?.pinned = null
            try {
                withContext(NonCancellable + dispatcher) {
                    try {
                        droppedVideoWhileCapturing = false
                        restoreScene(mediaScene ?: shown)
                    } finally { capturing = false }
                }
            } finally {
                videos?.resumePreview()
                followPictures()
                requestRender()
            }
        }
    }

    inner class ExportSession internal constructor(private val document: Scene, private val smoothing: Smoothing, private val fps: Int) {
        suspend fun still(timeMs: Int, width: Int, height: Int): ByteArray? =
            atFrame(document, timeMs, smoothing, fps) { engine().still(timeMs.toDouble(), width, height) }

        suspend fun previewStill(timeMs: Int, width: Int, height: Int, accurateBlur: Boolean): ByteArray? =
            atFrame(document, timeMs, smoothing, fps) { engine().previewStill(timeMs.toDouble(), width, height, accurateBlur) }

        suspend fun attach(surface: Surface): Long = withContext(dispatcher) { engine().attach(surface, forEncoder = true) }

        suspend fun detach(target: Long) = withContext(NonCancellable + dispatcher) { engine?.detach(target) }

        suspend fun render(target: Long, timeMs: Int, presentTimeNs: Long): Boolean =
            atFrame(document, timeMs, smoothing, fps) { engine().renderFrame(target, timeMs.toDouble(), 0xFF000000.toInt(), presentTimeNs) == 0 }

        suspend fun stampsPresentTime(): Boolean = withContext(dispatcher) { engine().displayTiming }

        suspend fun openGl(): Boolean = withContext(dispatcher) { engine().openGl }

        suspend fun renderInto(buffer: HardwareBuffer, timeMs: Int): Boolean =
            atFrame(document, timeMs, smoothing, fps) { engine().renderBuffer(buffer, timeMs.toDouble(), 0xFF000000.toInt()) == 0 }

        suspend fun releaseBuffers() = withContext(NonCancellable + dispatcher) { engine?.releaseBuffers() }
    }

    private suspend fun <T> atFrame(document: Scene, timeMs: Int, smoothing: Smoothing, fps: Int, draw: () -> T): T {
        media?.sharpen(document, timeMs)
        suspend fun run() = withContext(dispatcher) { prepareTextTime(timeMs); draw() }
        return if (videos != null) videos.withExact(document, timeMs, smoothing, fps) { run() } else run()
    }

    suspend fun <T> exportSession(xml: String, smoothing: Smoothing = Smoothing(), fps: Int = 0,
                                  block: suspend ExportSession.() -> T): T =
        exportSession(withContext(Dispatchers.Default) { Scene.parse(xml) }, smoothing, fps, block)

    suspend fun <T> exportSession(document: Scene, smoothing: Smoothing = Smoothing(), fps: Int = 0,
                                  block: suspend ExportSession.() -> T): T = captureLock.withLock {
        if (app.absentmotion.editor.PreviewCache.phase != app.absentmotion.editor.PreviewCache.Phase.Rendering) app.absentmotion.editor.PreviewCache.trim(android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        withContext(dispatcher) { if (!closed) runCatching { engine?.trim() } }
        awaitMedia()
        fontJob?.join()
        ensureEffects()
        effectJob?.join()
        fonts?.let { library -> document.fontNames().forEach { library.resolve(it) } }
        val sound = effectAudio.capture(document)
        var shown: Scene? = null
        var swapped = false
        var held: Job? = null
        try {
            withContext(dispatcher) { capturing = true }
            held = videos?.hold()
            held?.join()
            media?.pinned = document
            media?.prepare(document)
            videos?.suspendPreview()
            withContext(dispatcher) {
                check(!closed) { "engine closed" }
                capturing = false
                applyPending()
                shown = scene
                capturing = true
                swapped = true
                setEngineScene(document, 0)
                effectAudio.install(engine(), sound)
            }
            ExportSession(document, smoothing, fps).block()
        } finally {
            if (held != null) videos?.release()
            media?.pinned = null
            var noPreview = true
            try {
                withContext(NonCancellable + dispatcher) {
                    try {
                        droppedVideoWhileCapturing = false
                        if (swapped) restoreScene(mediaScene ?: shown)
                    } finally {
                        capturing = false
                        noPreview = target == 0L
                        if (!closed) runCatching { engine?.trim() }
                    }
                }
            } finally {
                if (noPreview) videos?.suspendPreview()
                else mediaScene?.let { videos?.update(it, requestedView?.timeMs ?: 0, playing) }
                withContext(NonCancellable) { videos?.settle()?.join() }
                followPictures()
                requestRender()
            }
        }
    }

    suspend fun shapeIcon(node: XmlNode, size: Int, color: Int): Bitmap? {
        val scan = node.walkForEngine()
        if (scan.fonts.isNotEmpty()) fontJob?.join()
        if (scan.models.isNotEmpty() || !sourcesChecked && scan.images.isNotEmpty()) awaitMedia()
        else if (scan.images.isNotEmpty()) {
            do {
                val loading = mediaJob ?: break
                pictureLoads.awaitIcons(scan.images, loading)
            } while (loading !== mediaJob)
        }
        val xml = withContext(Dispatchers.Default) { node.toXml() }
        return withContext(dispatcher) {
            if (!pictureLoads.installedAll(scan.images) || scan.models.isNotEmpty()) media?.prepareIcon(Scene(node))
            applyPending()
            engine().shapeIcon(fonts?.prepareText(xml) ?: xml, size, color)?.let { pixels ->
                Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(ByteBuffer.wrap(pixels)) }
            }
        }
    }

    private fun writePng(pixels: ByteArray, width: Int, height: Int, file: File): Boolean {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.isPremultiplied = false
        try {
            bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(pixels))
            return file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally { bitmap.recycle() }
    }

    suspend fun timing(): String = withContext(dispatcher) { if (!closed && target != 0L && engine?.failed != true) engine().timing(target) else "{}" }

    @Synchronized fun close() {
        if (closed) return
        closed = true
        if (playing) app.absentmotion.media.VideoProxies.playing = false
        audio?.close()
        mediaJob?.cancel()
        mediaScope.launch {
            try { videos?.close() }
            finally {
                handler.post {
                    try {
                        val previous = target
                        target = 0L
                        if (previous != 0L) engine?.detach(previous)
                    } finally {
                        try { engine?.close() }
                        finally { engine = null; gpuCheck?.close(); thread.quitSafely() }
                    }
                }
                mediaScope.cancel()
            }
        }
    }
}

private val instances = java.util.concurrent.atomic.AtomicLong()

internal fun drawingWait(since: Long, fps: Int, ready: Boolean): Long = if (ready) 0 else 700_000_000L / fps.coerceIn(15, 240) - since

private const val GPU_RETRY_MS = 1000L
private const val SURVIVE_MS = 8000L
private const val MEMORY_AGAIN_MS = 30_000L

internal fun memoryStep(step: Int, state: Int, sinceMs: Long): Int = when {
    state == 2 && step < 4 && sinceMs >= 1500 -> step * 2
    state == 0 && step > 1 && sinceMs >= 8000 -> step / 2
    else -> step
}
private const val GOOD_FRAMES = 3
private const val SAME_PICTURE = 100

internal class PendingScene<T> {
    private val next = AtomicReference<T?>(null)
    private val fonts = AtomicBoolean(false)

    fun set(scene: T) = next.set(scene)

    fun fontsChanged() = fonts.set(true)

    fun hasPending(): Boolean = next.get() != null || fonts.get()

    fun take(shown: T?): T? {
        val again = fonts.getAndSet(false)
        return next.getAndSet(null) ?: shown.takeIf { again }
    }
}
