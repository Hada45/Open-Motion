package app.absentmotion.ui.home

import android.content.Desk
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import app.absentmotion.R
import app.absentmotion.ai.AiDevice
import app.absentmotion.ai.AiMedia
import app.absentmotion.ai.AiModel
import app.absentmotion.ai.AiSmooth
import app.absentmotion.ai.BundledModels
import app.absentmotion.ai.ClipSmooth
import app.absentmotion.ai.MAX_MATTE_SECONDS
import app.absentmotion.ai.MAX_SMOOTH_FRAMES
import app.absentmotion.ai.SlowmoFps
import app.absentmotion.ai.SlowmoModel
import app.absentmotion.ai.SlowmoOptions
import app.absentmotion.ai.SlowmoPlan
import app.absentmotion.ai.SlowmoSpeeds
import app.absentmotion.ai.SplitEditSession
import app.absentmotion.ai.SplitLayers
import app.absentmotion.ai.SplitPreview
import app.absentmotion.ai.SplitResult
import app.absentmotion.ai.aiEstimate
import app.absentmotion.ai.slowmoPlan
import app.absentmotion.ai.AiKind
import app.absentmotion.ai.aiMarks
import app.absentmotion.ai.matteSeconds
import app.absentmotion.ai.processFromMs
import app.absentmotion.ai.smoothSource
import app.absentmotion.ai.withSlowmo
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.addSplitParts
import app.absentmotion.engine.EngineThread
import app.absentmotion.export.MotionBlur
import app.absentmotion.export.formatBytes
import app.absentmotion.export.holdingVideo
import app.absentmotion.ios.IosPick
import app.absentmotion.ios.Logic
import app.absentmotion.ios.screenScope
import app.absentmotion.library.openableUri
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.XmlNode
import app.absentmotion.model.fpsText
import app.absentmotion.platform.StorageAccess
import app.absentmotion.platform.Toast
import app.absentmotion.tools.Compressed
import app.absentmotion.tools.PickedMedia
import app.absentmotion.tools.TrimRange
import app.absentmotion.tools.clearCompressed
import app.absentmotion.tools.clock
import app.absentmotion.tools.clockWhole
import app.absentmotion.tools.compressFolder
import app.absentmotion.tools.fullRange
import app.absentmotion.tools.outputName
import app.absentmotion.tools.readPicked
import app.absentmotion.ui.editor.addToolResult
import app.absentmotion.tools.saveToGallery
import java.io.File
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun newToolWork(scope: CoroutineScope): ToolWork {
    val context = Desk.context
    scope.launch { withContext(Dispatchers.IO) { clearCompressed(context) } }
    return ToolWork(scope, context, StorageAccess())
}

fun newVideoPick(scope: CoroutineScope, initial: Uri?, onNew: () -> Unit): VideoPick {
    val context = Desk.context
    val pick = VideoPick()
    suspend fun read(uri: Uri) {
        val found = readPicked(context, uri)
        pick.picked = found?.takeIf { it.source.video && it.source.durationUs > 0 }
        pick.problem = if (found == null || found.source.video && found.source.durationUs <= 0) R.string.compress_unreadable else if (!found.source.video) R.string.tools_pick_video else null
    }
    if (initial != null) scope.launch { read(initial) }
    pick.launch = { IosPick.media(1, false) { uris -> uris.firstOrNull()?.let { uri -> scope.launch { onNew(); read(uri) } } } }
    return pick
}

class ImagePick(private val scope: CoroutineScope, private val onPicked: (PickedMedia?) -> Unit) {
    fun launch() {
        IosPick.media(2, false) { uris -> uris.firstOrNull()?.let { uri -> scope.launch { onPicked(readPicked(Desk.context, uri)?.takeIf { !it.source.video }) } } }
    }
}

class SplitJob(private val editor: EditorState?, val origin: SplitSource?, private val resetAdd: Boolean, private val close: () -> Unit) {
    private val context = Desk.context
    private val scope = screenScope()
    private val model = SplitLayers.model
    var source by mutableStateOf(origin)
        private set
    var unreadable by mutableStateOf(false)
        private set
    var picked by mutableStateOf<PickedMedia?>(null)
        private set
    var kind by mutableIntStateOf(0)
        private set
    var percent by mutableIntStateOf(0)
        private set
    var failure by mutableStateOf("")
        private set
    private var result by mutableStateOf<SplitResult?>(null)
    private var job by mutableStateOf<Job?>(null)
    private var installJob by mutableStateOf<Job?>(null)
    private var attempt by mutableIntStateOf(0)
    var keep by mutableStateOf(emptySet<Int>())
        private set
    var shown by mutableStateOf<Int?>(null)
        private set
    var adding by mutableStateOf(false)
        private set
    var editSession by mutableStateOf<SplitEditSession?>(null)
        private set
    var openingEdit by mutableStateOf(false)
        private set
    var committingEdit by mutableStateOf(false)
        private set
    var editAddMode by mutableStateOf(true)
    var editBrushSize by mutableStateOf(0.055f)
    var modelKind by mutableIntStateOf(if (model.installed(context)) 0 else 1)
        private set
    var modelPercent by mutableIntStateOf(0)
        private set
    var modelFailure by mutableStateOf("")
        private set
    var preview by mutableStateOf<SplitPreview?>(null)
        private set
    var displayed by mutableStateOf<Bitmap?>(null)
        private set
    var displaySerial by mutableIntStateOf(0)
        private set
    private var cacheFor: SplitPreview? = null
    private val partCache = LinkedHashMap<Int, Bitmap>()
    private var overviewCache: Pair<Set<Int>, Bitmap>? = null

    val done: SplitResult? get() = if (kind == 2) result else null
    val running: Boolean get() = kind == 1
    val modelReady: Boolean get() = modelKind == 0
    val modelBytes: Long get() = model.bytes
    val installing: Boolean get() = installJob != null
    val kept: List<app.absentmotion.ai.SplitPart> get() = done?.parts?.filterIndexed { i, _ -> i in keep }.orEmpty()
    val rotation: Int get() = source?.rotation ?: 0
    val canEdit: Boolean get() = !adding && !running && !openingEdit
    val partTints: List<Int> get() = app.absentmotion.ai.SPLIT_PART_TINTS.toList()
    val savedAll: Boolean get() = editor != null

    private val logic = Logic {
        LaunchedEffect(AiModel.revision) { modelKind = if (model.installed(context)) 0 else 1 }
        val current = done
        val turn = rotation
        LaunchedEffect(current, turn) {
            preview = if (current == null) null
            else if (Math.floorMod(turn, 360) == 0 && current.preview != null) current.preview
            else withContext(Dispatchers.Default) { (current.preview ?: SplitLayers.buildPreview(current)).turned(turn) }
        }
        val active = preview
        val sel = shown
        val kept = keep
        LaunchedEffect(active, sel, kept) {
            if (active == null) { displayed = null; return@LaunchedEffect }
            if (cacheFor !== active) { cacheFor = active; partCache.clear(); overviewCache = null }
            if (sel == null) {
                val snapshot = kept.toSet()
                val cached = overviewCache?.takeIf { it.first == snapshot }?.second
                val img = cached ?: withContext(Dispatchers.Default) { Bitmap.createBitmap(active.overviewPixels(snapshot), active.width, active.height, Bitmap.Config.ARGB_8888) }.also { overviewCache = snapshot to it }
                displayed = img
            } else {
                val cached = partCache[sel]
                val img = cached ?: withContext(Dispatchers.Default) { Bitmap.createBitmap(active.partPixels(sel), active.width, active.height, Bitmap.Config.ARGB_8888) }.also {
                    partCache[sel] = it
                    if (partCache.size > 4) partCache.remove(partCache.keys.first())
                }
                displayed = img
            }
            displaySerial++
        }
    }

    fun start() { logic.start() }

    fun stop() {
        logic.stop()
        done?.discard()
        scope.cancel()
    }

    fun partAt(u: Float, v: Float): Int? = preview?.partAt(u, v)?.takeIf { it < (done?.parts?.size ?: 0) }

    fun pickPicture() {
        IosPick.media(2, false) { uris ->
            val uri = uris.firstOrNull() ?: return@media
            scope.launch {
                val media = readPicked(context, uri)?.takeIf { !it.source.video }
                picked = media
                unreadable = media == null
                if (media != null) {
                    done?.discard()
                    kind = 0
                    result = null
                    source = SplitSource(media.uri.toString(), media.rotation, media.name)
                }
            }
        }
    }

    fun select(index: Int?) { shown = index }

    fun toggleKeep(i: Int) { keep = if (i in keep) keep - i else keep + i }

    fun installModel() {
        if (installJob != null) return
        modelKind = 2
        modelPercent = 0
        installJob = scope.launch {
            try {
                val bundled = withContext(Dispatchers.IO) {
                    BundledModels.install(context, model) { p ->
                        val pct = (p * 100).toInt().coerceIn(0, 100)
                        scope.launch { if (installJob != null && modelKind == 2) modelPercent = pct }
                    }
                }
                if (!bundled && !model.installed(context)) {
                    withContext(Dispatchers.IO) {
                        model.download(context) { p ->
                            val pct = (p * 100).toInt().coerceIn(0, 100)
                            scope.launch { if (installJob != null && modelKind == 2) modelPercent = pct }
                        }
                    }
                }
                modelKind = if (model.installed(context)) 0 else 1
            } catch (e: CancellationException) {
                modelKind = 1
                throw e
            } catch (e: Exception) {
                modelFailure = e.message ?: context.getString(R.string.ai_model_download_failed)
                modelKind = 3
            } finally {
                installJob = null
            }
        }
    }

    fun cancelInstall() { installJob?.cancel() }

    fun run(next: Int) {
        val from = source ?: return
        if (job != null || !modelReady) return
        done?.discard()
        attempt = next
        kind = 1
        percent = 0
        job = scope.launch {
            try {
                val made = SplitLayers.run(context, from.uri, next) { p -> withContext(Dispatchers.Main) { percent = (p * 100).toInt() } }
                keep = made.parts.indices.toSet()
                shown = null
                if (made.parts.size < 2) {
                    made.discard()
                    failure = context.getString(R.string.split_none)
                    kind = 3
                } else {
                    result = made
                    kind = 2
                }
            } catch (e: CancellationException) {
                kind = 0
                throw e
            } catch (e: Exception) {
                failure = e.message ?: e.javaClass.simpleName
                kind = 3
            } finally {
                job = null
            }
        }
    }

    fun begin() = run(if (kind == 3) attempt + 1 else attempt)

    fun again() = run(attempt + 1)

    fun cancelRun() { job?.cancel() }

    fun startEdit(part: Int) {
        val current = done ?: return
        val from = source ?: return
        if (openingEdit || committingEdit || adding || job != null || part !in current.parts.indices) return
        openingEdit = true
        scope.launch {
            try {
                val opened = withContext(Dispatchers.Default) { SplitEditSession.open(current, from.rotation, part) }
                editAddMode = true
                editSession = opened
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: e.javaClass.simpleName, Toast.LENGTH_LONG).show()
            } finally {
                openingEdit = false
            }
        }
    }

    fun cancelEdit() { editSession = null }

    fun commitEdit() {
        val active = editSession ?: return
        committingEdit = true
        scope.launch {
            try {
                val updated = withContext(Dispatchers.Default) { active.commit() }
                result = updated
                kind = 2
                editSession = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: e.javaClass.simpleName, Toast.LENGTH_LONG).show()
            } finally {
                committingEdit = false
            }
        }
    }

    fun addAll() {
        val from = source ?: return
        adding = true
        scope.launch {
            try {
                val files = kept.map { it.name to it.file }
                if (editor != null) {
                    editor.addSplitParts(context, from.layerId, from.name, from.rotation, files)
                    if (resetAdd) editor.addOpen = false
                } else {
                    withContext(Dispatchers.IO) { files.forEach { (_, f) -> saveToGallery(context, Compressed(f, "image/png", false)) } }
                    Toast.makeText(context, context.getString(R.string.compress_saved), Toast.LENGTH_SHORT).show()
                }
                if (editor != null) close()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: e.javaClass.simpleName, Toast.LENGTH_LONG).show()
            } finally {
                adding = false
            }
        }
    }

    fun back() {
        when {
            editSession != null -> if (!committingEdit) editSession = null
            installJob != null -> installJob?.cancel()
            running -> job?.cancel()
            !adding && !openingEdit -> close()
        }
    }

    companion object {
        fun forLayer(state: EditorState, id: Long, close: () -> Unit): SplitJob = SplitJob(state, checkNotNull(splitSource(state, id)), false, close)
    }
}

fun splitSource(state: EditorState, id: Long): SplitSource? {
    val layer = state.scene.layer(id)
    val fill = layer?.mediaFill?.takeIf { !it.video }
    if (layer == null || fill == null) return null
    return SplitSource(fill.uri, state.scene.media(fill.uri)?.orientation ?: 0, layer.label, id)
}

fun slowmoReady(state: EditorState, id: Long): Boolean {
    val layer = state.scene.layer(id)
    val previous = layer?.aiMarks?.firstOrNull { it.kind == AiKind.Smooth }
    val base = layer?.smoothSource(previous)
    val fill = base?.mediaFill?.takeIf { it.video }
    return layer != null && fill != null && (previous?.media ?: state.scene.media(fill.uri)) != null
}

class SplitEditPad(val view: SplitEditView, density: Float) : app.absentmotion.ui.editor.panels.Pad(density) {
    override val logic = Logic { LaunchedEffect(view.session, view.editTick) { view.refresh() } }

    init { pointer.listen { splitEditGestures(view) } }

    override fun draw(scope: DrawScope) {
        with(scope) { drawSplitChecker(8.dp.toPx(), app.absentmotion.ui.theme.Am.homeIsLight) }
        scope.drawSplitEdit(view)
    }
}

fun splitEditView(session: SplitEditSession) = SplitEditView(session)

class SlowmoJob(
    private val engine: EngineThread?, val origin: SlowmoSource?,
    private val onApply: (suspend (AiMedia, SlowmoOptions) -> Unit)?, private val close: () -> Unit,
) {
    private val context = Desk.context
    private val scope = screenScope()
    val work: ToolWork = newToolWork(scope)
    val pick: VideoPick = newVideoPick(scope, null) { work.cancel(); work.reset() }
    private val initialFps = if (origin == null) 60 else SlowmoFps.firstOrNull { it >= origin.defaultFps } ?: 60
    var options by mutableStateOf(SlowmoOptions(fps = initialFps, model = SlowmoModel.first(context)))
        private set
    var needsModel by mutableStateOf(!options.model.installed(context))
        private set
    var range by mutableStateOf(fullRange(0))
        private set
    private var generated by mutableStateOf<AiMedia?>(null)
    private var applied = false
    var applying by mutableStateOf(false)
        private set
    var showAfter by mutableStateOf(true)
    var gatePicked by mutableStateOf<SlowmoModel?>(null)
        private set
    var gateFraction by mutableStateOf(0f)
        private set
    var gateFailed by mutableStateOf<String?>(null)
        private set
    private var gateJob: Job? = null
    private var pickedFor: PickedMedia? = null
    private var estimate by mutableStateOf<String?>(null)

    val editing: Boolean get() = onApply != null
    private val picked: PickedMedia? get() = pick.picked
    private val activeUri: String? get() = origin?.uri ?: picked?.uri?.toString()
    val hasSource: Boolean get() = activeUri != null
    val beforeUri: Uri? get() = activeUri?.let { Uri.parse(openableUri(it)) }
    private val activeWidth: Int get() = origin?.media?.width ?: picked?.source?.width ?: 0
    private val activeHeight: Int get() = origin?.media?.height ?: picked?.source?.height ?: 0
    private val activeOrientation: Int get() = origin?.media?.orientation ?: picked?.rotation ?: 0
    private val activeFromMs: Int get() = origin?.fromMs ?: (range.startUs / 1000L).toInt()
    private val activeSpanMs: Int get() = origin?.spanMs ?: (range.lengthUs / 1000L).toInt()
    val beforeWindow: IntRange get() = activeFromMs..(activeFromMs + activeSpanMs)
    val plan: SlowmoPlan? get() = slowmoPlan(activeWidth, activeHeight, activeOrientation, activeFromMs, activeSpanMs, options, onApply == null)
    val tooLong: Boolean get() = plan.let { it != null && (it.outputSeconds > MAX_MATTE_SECONDS || it.frames > MAX_SMOOTH_FRAMES) }
    val missingBytes: Long get() { AiModel.revision; return if (options.model.installed(context)) 0L else options.model.bytes }
    val done: ToolStep.Done? get() = work.step as? ToolStep.Done
    val doneUri: Uri? get() = done?.let { Uri.fromFile(it.result.file) }
    val badge: String get() = "${speedTag(options.speed)} · ${plan?.fps ?: options.fps}fps"
    val speeds: List<String> get() = SlowmoSpeeds.map(::speedTag)
    val speedIndex: Int get() = SlowmoSpeeds.indexOf(options.speed)
    val fpsList: List<String> get() = SlowmoFps.map { "${it}fps" }
    val fpsIndex: Int get() = SlowmoFps.indexOf(options.fps)
    val blurIndex: Int get() = MotionBlur.entries.indexOf(options.blur)
    val blurLabels: List<String> get() = MotionBlur.entries.map { context.getString(it.label) }
    val blurTitle: String get() = context.getString(R.string.export_motion_blur)
    val models: List<SlowmoModel> get() = SlowmoModel.entries
    private val downloadNote: String? get() = if (missingBytes > 0) context.getString(R.string.ai_download_once, formatBytes(missingBytes)) else null
    val sideNote: String get() = if (downloadNote != null && !tooLong) estimate.orEmpty() else ""
    val startLabel: String get() = context.getString(if (missingBytes > 0) R.string.ai_download_and_start else R.string.smooth_slowmo_start)
    val canStart: Boolean get() = activeUri != null && plan != null && !tooLong && !applying
    val doneText: String get() = done?.let { context.getString(R.string.smooth_slowmo_done_facts, formatBytes(it.bytes), clockWhole(((plan?.outputSeconds ?: 0.0) * 1_000_000.0).roundToLong()), options.fps) }.orEmpty()
    val hint: String get() {
        val p = plan
        val summary = p?.let { context.getString(R.string.smooth_slowmo_summary, clock((it.sourceSeconds * 1_000_000.0).roundToLong()), clock((it.outputSeconds * 1_000_000.0).roundToLong()), it.fps, it.width, it.height) }
        return when {
            activeUri == null -> context.getString(R.string.tools_choose_first)
            p != null && p.outputSeconds > MAX_MATTE_SECONDS -> context.getString(R.string.ai_clip_too_long, (MAX_MATTE_SECONDS / 60).toString())
            tooLong -> context.getString(R.string.smooth_too_many_frames, MAX_SMOOTH_FRAMES.toString())
            else -> listOfNotNull(summary, downloadNote ?: estimate).joinToString("\n")
        }
    }
    fun modelAbout(model: SlowmoModel): String {
        AiModel.revision
        val base = context.getString(model.about)
        return if (model.installed(context)) base else "${base.trimEnd('.')} · ${formatBytes(model.bytes)}"
    }
    fun modelName(model: SlowmoModel): String = context.getString(model.title)
    fun modelBytes(model: SlowmoModel): String = if (model.ai) formatBytes(model.bytes) else ""
    val spanLimitUs: Long get() = MAX_MATTE_SECONDS * 1_000_000L

    private val logic = Logic {
        LaunchedEffect(pick.picked) { range = fullRange(pick.picked?.source?.durationUs ?: 0) }
        LaunchedEffect(done) { if (done != null) showAfter = true }
        LaunchedEffect(options, plan) {
            estimate = null
            val p = plan
            if (p == null || tooLong || !options.model.ai) return@LaunchedEffect
            val phone = AiDevice.phone(context)
            val gmac = AiSmooth.gmac(options.model.level, p.frames.toDouble(), p.width, p.height, app.absentmotion.ai.aiRam(context))
            val model = options.model.aiModel
            estimate = aiEstimate(phone, gmac, AiDevice.measured(model, phone.usesGpu)).text
            AiDevice.benchmark(context, model)?.let { rate -> estimate = aiEstimate(phone, gmac, rate).text }
        }
    }

    fun start() { logic.start() }

    fun stop() {
        logic.stop()
        if (!applied && onApply != null) generated?.file?.delete()
        gateJob?.cancel()
        work.cancel()
        scope.cancel()
    }

    fun setSpeed(i: Int) = work.change { options = options.copy(speed = SlowmoSpeeds[i]) }
    fun setFps(i: Int) = work.change { options = options.copy(fps = SlowmoFps[i]) }
    fun setModel(model: SlowmoModel) = work.change { options = options.copy(model = model) }
    fun setBlur(i: Int) = work.change { options = options.copy(blur = MotionBlur.entries[i]) }
    fun setRange(next: TrimRange) = work.change { range = next }
    fun setStart(us: Long) = work.change { range = TrimRange(us, range.endUs) }

    fun generate() {
        val uri = activeUri ?: return
        val currentPlan = plan ?: return
        if (tooLong) return
        val chosen = options
        val fromMs = activeFromMs
        val spanMs = activeSpanMs
        val upright = onApply == null
        val source = picked?.source
        val declaration = origin?.media ?: MediaDeclaration(
            XmlNode("media", linkedMapOf(
                "uri" to uri, "width" to "$activeWidth", "height" to "$activeHeight", "orientation" to "$activeOrientation",
                "duration" to "${source?.durationUs ?: 0L}", "fps" to fpsText(source?.fps ?: 30f),
            )),
        )
        val previous = generated
        if (!applied && onApply != null) previous?.file?.delete()
        generated = null
        applied = false
        val name = picked
        work.start { report ->
            val runBlock: suspend () -> Compressed = {
                withContext(Dispatchers.IO) {
                    if (!chosen.model.installed(context)) {
                        withContext(Dispatchers.Main) { work.download = 0 }
                        AiSmooth.download(context, chosen.model.level) { fraction -> scope.launch { work.download = (fraction * 100).toInt().coerceIn(0, 100) } }
                        withContext(Dispatchers.Main) { work.download = null }
                    }
                    val output = ClipSmooth.slowmo(context, engine, uri, declaration, fromMs, spanMs, chosen, upright) { fraction, _ ->
                        withContext(Dispatchers.Main) { report(fraction) }
                    }
                    if (onApply != null) {
                        generated = output
                        Compressed(output.file, "video/mp4", true)
                    } else {
                        try {
                            val folder = compressFolder(context).apply { mkdirs() }
                            val tag = "slowmo-${speedTag(chosen.speed)}-${chosen.fps}fps"
                            val target = File(folder, name?.let { outputName(it, "mp4", tag) } ?: "smooth-slowmo.mp4")
                            output.file.copyTo(target, overwrite = true)
                            Compressed(target, "video/mp4", true)
                        } finally {
                            output.file.delete()
                        }
                    }
                }
            }
            if (engine != null) holdingVideo(engine::holdVideo, engine::releaseVideo, runBlock) else runBlock()
        }
    }

    fun applyNow() {
        val ready = generated ?: return
        val apply = onApply ?: return
        if (applying) return
        applying = true
        scope.launch {
            try {
                apply(ready, options)
                applied = true
                close()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, app.absentmotion.i18n.failureText(context.getString(R.string.ai_unable_to_process), e), Toast.LENGTH_LONG).show()
            } finally {
                applying = false
            }
        }
    }

    fun again() {
        if (!applied) generated?.file?.delete()
        generated = null
        work.reset()
    }

    fun back() { if (work.running) work.cancel() else if (!applying) close() }

    fun cancel() { close() }

    fun gateGet(model: SlowmoModel) {
        if (!model.ai) {
            options = options.copy(model = model)
            needsModel = false
            return
        }
        gatePicked = model
        gateFailed = null
        gateFraction = 0f
        gateJob = scope.launch {
            try {
                AiSmooth.download(context, model.level) { gateFraction = it.coerceIn(0f, 1f) }
                options = options.copy(model = model)
                needsModel = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                gateFailed = e.message ?: context.getString(R.string.ai_model_download_failed)
            }
        }
    }

    fun gateStop() {
        gateJob?.cancel()
        close()
    }

    companion object {
        fun standalone(engine: EngineThread?, close: () -> Unit) = SlowmoJob(engine, null, null, close)

        fun forLayer(state: EditorState, id: Long, close: () -> Unit): SlowmoJob {
            val layer = state.scene.layer(id)
            val previous = layer?.aiMarks?.firstOrNull { it.kind == AiKind.Smooth }
            val base = layer?.smoothSource(previous)
            val fill = base?.mediaFill?.takeIf { it.video }
            val media = fill?.uri?.let { previous?.media ?: state.scene.media(it) }
            checkNotNull(layer); checkNotNull(base); checkNotNull(fill); checkNotNull(media)
            val fromMs = base.processFromMs
            val spanMs = (base.matteSeconds(media) * 1000.0).toInt().coerceAtLeast(100)
            return SlowmoJob(state.engine, SlowmoSource(fill.uri, media, fromMs, spanMs, layer.label, id, state.scene.fps), { output, options ->
                val outMs = ((output.declaration.duration / 1000L).toInt()).coerceAtLeast(1)
                state.edit { scene ->
                    scene.update(id) { current -> current.withSlowmo(output.declaration.uri, fill.uri, options, media, base, outMs) }.withMedia(output.declaration)
                }
                state.panel = EditorPanel.Tools
            }, close)
        }
    }
}

fun addToolFiles(state: EditorState, files: List<File>) {
    val context = Desk.context
    screenScope().launch { state.oneStep { files.forEach { state.addToolResult(context, Uri.fromFile(it)) } } }
}

fun addToolUris(state: EditorState, uris: List<Uri>) {
    val context = Desk.context
    screenScope().launch { if (uris.size == 1) state.addToolResult(context, uris[0]) else state.oneStep { uris.asReversed().forEach { state.addToolResult(context, it) } } }
}
