package app.absentmotion.ui.editor

import android.content.Desk
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.absentmotion.R
import app.absentmotion.ai.CAPTION_LANGUAGES
import app.absentmotion.ai.CaptionModel
import app.absentmotion.ai.CaptionPosition
import app.absentmotion.ai.CaptionStyle
import app.absentmotion.ai.addCaptions
import app.absentmotion.ai.recogniseCaptions
import app.absentmotion.ai.srtChunks
import app.absentmotion.ai.srtText
import app.absentmotion.audio.BeatAnalysis
import app.absentmotion.audio.BeatBand
import app.absentmotion.audio.BeatHit
import app.absentmotion.audio.BeatMode
import app.absentmotion.audio.soundUri
import app.absentmotion.editor.BeatLinkRecord
import app.absentmotion.editor.BeatProperty
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.FullColor
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.ReframePace
import app.absentmotion.editor.ReframePlan
import app.absentmotion.editor.ReframeRatios
import app.absentmotion.editor.SourcePick
import app.absentmotion.editor.analyzeLayerBeats
import app.absentmotion.editor.applyBeatLinkHits
import app.absentmotion.editor.applyBeatMarkers
import app.absentmotion.editor.applyReframe
import app.absentmotion.editor.beatFrame
import app.absentmotion.editor.beatLinks
import app.absentmotion.editor.clearClipBookmarks
import app.absentmotion.editor.isClipBeat
import app.absentmotion.editor.reframePlan
import app.absentmotion.editor.unlinkAllBeatLinks
import app.absentmotion.editor.unlinkBeatLink
import app.absentmotion.fonts.FontLibrary
import app.absentmotion.fonts.FontName
import app.absentmotion.i18n.AppText
import app.absentmotion.i18n.failureText
import app.absentmotion.ios.IosPick
import app.absentmotion.ios.Logic
import app.absentmotion.model.Layer
import app.absentmotion.model.shownName
import app.absentmotion.platform.Toast
import app.absentmotion.platform.captionDownloadDescription
import app.absentmotion.platform.readAtMost
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val HitMatchMs = 60.0
private const val MergeGapMs = 35.0
private const val IntensitySteps = 5

class BeatMarkerHost(private val state: EditorState, start: Layer, private val close: () -> Unit) {
    private val context = Desk.context
    var layer by mutableStateOf(start)
        private set
    val clipLengthMs: Double get() = (layer.endTime - layer.startTime).coerceAtLeast(1).toDouble()
    private val existing = state.scene.node.children.mapNotNull { c ->
        if (c.name != "bookmark" || c["beat"] != "1") return@mapNotNull null
        val t = c["t"]?.toIntOrNull() ?: return@mapNotNull null
        if (state.scene.isClipBeat(start, t)) (t - start.startTime).coerceAtLeast(0).toDouble() else null
    }.sorted()
    var autoGenerate by mutableStateOf(existing.isEmpty())
    var intensity by mutableIntStateOf(2)
    var tempo by mutableIntStateOf(0)
    var shift by mutableStateOf(false)
    private var levelSets by mutableStateOf<List<List<Double>>?>(null)
    private var manualBeats by mutableStateOf(existing)
    private var deletedAuto by mutableStateOf<List<Double>>(emptyList())
    var cursorMs by mutableDoubleStateOf((state.timeMs - start.startTime).toDouble().coerceIn(0.0, (start.endTime - start.startTime).coerceAtLeast(1).toDouble()))
        private set
    var analysis by mutableStateOf<BeatAnalysis?>(null)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    val none: Boolean get() = autoGenerate && beats.isEmpty() && levelSets?.all { it.isEmpty() } == true
    private val autoBeats by derivedStateOf { if (!autoGenerate) emptyList() else levelSets?.getOrNull(intensity.coerceIn(0, IntensitySteps - 1)).orEmpty() }
    val beats: List<Double> by derivedStateOf { mergeBeatTimes(autoBeats, deletedAuto, manualBeats).filter { state.scene.beatFrame(layer, it) != null } }
    private val focused: Double? by derivedStateOf { beats.minByOrNull { abs(it - cursorMs) }?.takeIf { abs(it - cursorMs) <= HitMatchMs } }
    val onBeat: Boolean get() = focused != null
    val playing: Boolean get() = state.playing
    val bpmText: String? get() = analysis?.takeIf { it.bpm >= 40.0 }?.let { context.getString(R.string.beat_bpm_count, it.bpm.roundToInt().toString(), beats.size.toString()) }

    private val logic = Logic {
        val key = remember(layer.node) { beatAudioKey(layer) }
        LaunchedEffect(key) {
            analysis = null
            progress = 0f
            error = null
            val result = runCatching { analyzeLayerBeats(context, state.scene, layer) { progress = it } }
            (result.exceptionOrNull() as? CancellationException)?.let { throw it }
            analysis = result.getOrNull()
            if (result.isFailure) error = context.getString(R.string.menu_beats_not_found)
        }
        LaunchedEffect(state.playing, state.frame) {
            if (state.playing) {
                val rel = (state.timeMs - layer.startTime).toDouble()
                if (rel >= clipLengthMs) {
                    state.playing = false
                    cursorMs = clipLengthMs
                } else {
                    cursorMs = rel.coerceIn(0.0, clipLengthMs)
                }
            }
        }
        LaunchedEffect(analysis, tempo, shift) {
            val ready = analysis
            levelSets = if (ready == null) null else withContext(Dispatchers.Default) { ready.levels(tempo, shift).map { level -> level.map { it.atMs } } }
        }
    }

    fun start() { logic.start() }

    fun stop() {
        logic.stop()
        state.playing = false
    }

    fun update(next: Layer) { layer = next }

    fun scrubTo(ms: Double) {
        state.playing = false
        val clamped = ms.coerceIn(0.0, clipLengthMs)
        cursorMs = clamped
        state.frame = state.scene.frameAt((layer.startTime + clamped).roundToInt())
    }

    fun togglePlay() {
        if (state.playing) {
            state.playing = false
        } else {
            val startAt = if (cursorMs >= clipLengthMs - 40.0) 0.0 else cursorMs
            cursorMs = startAt
            state.frame = state.scene.frameAt((layer.startTime + startAt).roundToInt())
            state.playing = true
        }
    }

    fun toggleBeatAtPlayhead() {
        val hit = focused
        if (hit != null) {
            val hadManual = manualBeats.any { abs(it - hit) <= MergeGapMs }
            if (hadManual) manualBeats = manualBeats.filterNot { abs(it - hit) <= MergeGapMs }
            if (autoBeats.any { abs(it - hit) <= MergeGapMs }) deletedAuto = deletedAuto + hit
        } else {
            val at = cursorMs.coerceIn(0.0, clipLengthMs)
            deletedAuto = deletedAuto.filterNot { abs(it - at) <= HitMatchMs }
            if (manualBeats.none { abs(it - at) <= MergeGapMs }) manualBeats = (manualBeats + at).sorted()
        }
    }

    fun nearest(ms: Double, within: Double): Double? = beats.minByOrNull { abs(it - ms) }?.takeIf { abs(it - ms) <= within }

    fun dismiss() {
        state.playing = false
        close()
    }

    fun confirm() {
        if (beats.isEmpty() && autoGenerate && levelSets == null && error == null) return
        state.playing = false
        if (beats.isEmpty()) {
            state.clearClipBookmarks(layer)
        } else {
            val count = state.applyBeatMarkers(layer, beats.map { BeatHit(it, 1f) }, replaceInClip = true)
            val msg = if (count == 0) context.getString(R.string.menu_no_new_beats) else context.resources.getQuantityString(R.plurals.menu_beats_marked, count, count.toString())
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
        close()
    }
}

class BeatLinkHost(private val state: EditorState, start: Layer, private val close: () -> Unit) {
    private val context = Desk.context
    var source by mutableStateOf(start)
        private set
    val modes = listOf(BeatMode.Beats, BeatMode.Hits)
    val bands = listOf(BeatBand.All, BeatBand.Bass, BeatBand.Mid, BeatBand.High)
    val properties = listOf(BeatProperty.Scale, BeatProperty.Position, BeatProperty.Rotation, BeatProperty.Opacity)
    val candidates: List<Layer> get() = state.scene.layers.filter { it.kind != "audio" && it.kind != "camera" && it.kind != "light" }
    val links: List<BeatLinkRecord> get() = source.beatLinks
    private val firstLink = start.beatLinks.firstOrNull()
    private var targetId by mutableStateOf(firstLink?.targetId)
    val target: Layer? get() = candidates.let { all -> all.firstOrNull { it.id == targetId } ?: all.firstOrNull { it.id == source.id } ?: all.lastOrNull() }
    var property by mutableIntStateOf(firstLink?.let { properties.indexOf(it.property) }?.coerceAtLeast(0) ?: 0)
    var mode by mutableIntStateOf(firstLink?.let { modes.indexOf(it.mode) }?.coerceAtLeast(0) ?: 0)
    var band by mutableIntStateOf(firstLink?.let { bands.indexOf(it.band) }?.coerceAtLeast(0) ?: 0)
    var sensitivity by mutableFloatStateOf(firstLink?.sensitivity ?: 0.5f)
    var strength by mutableFloatStateOf((firstLink?.strength ?: 0.6f).coerceIn(0.1f, 2f))
    var markers by mutableStateOf(firstLink?.markers ?: true)
    var analysis by mutableStateOf<BeatAnalysis?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var picked by mutableStateOf<Pair<List<Any?>, List<BeatHit>>?>(null)
    private val pickKey: List<Any?> get() = listOf(analysis, mode, band, sensitivity)
    val hits: List<BeatHit> get() = picked?.second.orEmpty()
    val canApply: Boolean get() = target != null && analysis != null && picked?.first == pickKey && hits.isNotEmpty()
    val status: String get() {
        val ready = analysis
        return when {
            error != null -> ""
            ready == null || picked == null -> context.getString(R.string.beat_reading)
            hits.isEmpty() -> context.getString(R.string.beat_none)
            ready.bpm >= 40.0 -> context.getString(R.string.beat_bpm_count, ready.bpm.roundToInt().toString(), hits.size.toString())
            else -> context.getString(R.string.beat_found, hits.size.toString())
        }
    }

    private val logic = Logic {
        val key = remember(source.node) { beatAudioKey(source) }
        LaunchedEffect(key) {
            analysis = null
            error = null
            val result = runCatching { analyzeLayerBeats(context, state.scene, source, bands = true) }
            (result.exceptionOrNull() as? CancellationException)?.let { throw it }
            analysis = result.getOrNull()
            if (result.isFailure) error = context.getString(R.string.menu_beats_not_found)
        }
        val pick = pickKey
        LaunchedEffect(pick) {
            val ready = analysis
            if (ready == null) {
                picked = null
                return@LaunchedEffect
            }
            if (picked != null) delay(120)
            val chosen = withContext(Dispatchers.Default) { ready.pick(bands[band], modes[mode], sensitivity) }
            picked = pick to chosen
        }
    }

    fun start() { logic.start() }

    fun stop() { logic.stop() }

    fun update(next: Layer) { source = next }

    fun pickTarget(id: Long) { targetId = id }

    fun unlinkAll() { state.unlinkAllBeatLinks(source.id) }

    fun unlink(record: BeatLinkRecord) { state.unlinkBeatLink(source.id, record) }

    fun propertyIndex(record: BeatLinkRecord): Int = properties.indexOf(record.property).coerceAtLeast(0)

    fun apply() {
        val chosen = target ?: return
        state.applyBeatLinkHits(
            sourceId = source.id, targetId = chosen.id, hits = hits, band = bands[band], mode = modes[mode],
            sensitivity = sensitivity, property = properties[property], strength = strength, markers = markers,
        )
        close()
    }

    fun name(layer: Layer): String = layer.shownName()

    fun nameOf(id: Long): String = candidates.firstOrNull { it.id == id }?.shownName() ?: "#$id"

    fun dismiss() { close() }
}

class ReframeHost(private val state: EditorState, start: Layer, private val scope: CoroutineScope, private val close: () -> Unit) {
    private val context = Desk.context
    var layer by mutableStateOf(start)
        private set
    var ratio by mutableIntStateOf(0)
    var pace by mutableIntStateOf(ReframePace.Normal.ordinal)
    var zoom by mutableFloatStateOf(1f)
    var progress by mutableStateOf<Float?>(null)
        private set
    var error by mutableStateOf("")
        private set
    private var plan: ReframePlan? = null
    private var job: Job? = null
    private fun key(of: Layer) = listOf(of.id, of.startTime, of.endTime, of.mediaFill?.uri, of.node["inTime"], of.node["outTime"], of.node["speed"], state.scene.fps)
    private var planKey = key(start)
    val ratioLabels: List<String> get() = ReframeRatios.map { (a, b) -> "$a:$b" }
    val paceLabels: List<String> get() = ReframePace.entries.map { context.getString(it.label) }
    val subtitle: String get() = layer.shownName()
    val status: String get() = progress?.let { context.getString(R.string.reframe_looking, "${(it * 100).roundToInt()}%") } ?: error

    fun update(next: Layer) {
        layer = next
        val now = key(next)
        if (now != planKey) { planKey = now; plan = null }
    }

    fun apply() {
        error = ""
        progress = 0f
        val target = layer
        job = scope.launch {
            try {
                val ready = plan ?: reframePlan(context, state.scene, target) { progress = it }?.also { plan = it }
                if (ready != null) state.applyReframe(target.id, ready, ReframeRatios.getOrNull(ratio - 1), zoom, ReframePace.entries[pace])
                close()
            } catch (e: CancellationException) {
                throw e
            } catch (_: LinkageError) {
                error = AppText.get(R.string.track_motion_unavailable)
            } catch (e: Exception) {
                error = failureText(AppText.get(R.string.track_motion_failed), e)
            } finally {
                progress = null
            }
        }
    }

    fun stop() { job?.cancel() }

    fun dismiss() { close() }
}

class CaptionsHost(private val state: EditorState, private val clipId: Long?, private val scope: CoroutineScope, private val close: () -> Unit) {
    private val context = Desk.context
    val fonts: FontLibrary = state.engine.fonts ?: FontLibrary(context)
    private val snapshot = state.scene
    val sources: List<Layer> = snapshot.layers.filter { it.soundUri != null }.reversed()
    val locked = clipId != null
    var chosen by mutableStateOf(listOfNotNull(clipId))
        private set
    val preciseFits = CaptionModel.preciseFits(context)
    var style by mutableStateOf(
        run {
            val have = listOf(false, true).filter { CaptionModel.installed(context, it) }
            lastStyle.let { if (have.size == 1) it.copy(highPrecision = have[0]) else it }.let { if (preciseFits) it else it.copy(highPrecision = false) }
        },
    )
        private set
    private var phase by mutableIntStateOf(0)
    val choosing: Boolean get() = !browsing && !choosingLanguage && phase == 0
    val confirming: Boolean get() = !browsing && !choosingLanguage && phase == 1
    val working: Boolean get() = phase == 2 || phase == 3
    val downloading: Boolean get() = phase == 2
    val installed: List<Boolean> get() { phase; return listOf(false, true).map { CaptionModel.installed(context, it) } }
    var progress by mutableFloatStateOf(0f)
        private set
    var status by mutableStateOf("")
        private set
    var message by mutableStateOf("")
        private set
    private var job by mutableStateOf<Job?>(null)
    var browsing by mutableStateOf(false)
    var choosingLanguage by mutableStateOf(false)
    var advancedOpen by mutableStateOf(false)
    private var phaseStart by mutableLongStateOf(0L)
    var elapsed by mutableLongStateOf(0L)
        private set
    val busy: Boolean get() = job != null
    val subSheet: Boolean get() = browsing || choosingLanguage
    val sourceTitle: String get() = if (chosen.isEmpty()) context.getString(R.string.caption_whole_project) else chosen.mapNotNull { id -> sources.firstOrNull { it.id == id } }
        .joinToString(", ") { layer -> layer.label.ifEmpty { layer.soundUri?.let(state.scene::media)?.title.orEmpty() }.ifEmpty { layer.shownName() } }
    val languageCodes: List<String> get() = CAPTION_LANGUAGES.map { it.first }
    val languageNames: List<String> get() = CAPTION_LANGUAGES.map { it.second }
    val languageLabel: String get() = if (style.effectiveLanguage == "auto") context.getString(R.string.caption_language_auto) else CAPTION_LANGUAGES.firstOrNull { it.first == style.effectiveLanguage }?.second ?: context.getString(R.string.caption_language_auto)
    val fontLabel: String get() = FontName.parse(style.font).label
    val positionOrdinal: Int get() = style.position.ordinal
    val downloadText: String get() = captionDownloadDescription(context, CaptionModel.name(style.highPrecision), CaptionModel.bytes(style.highPrecision))
    val remaining: Long? get() = captionRemainingSeconds(elapsed, progress)
    val picking: Boolean get() = state.sourcePick != null

    private val logic = Logic {
        LaunchedEffect(working, phaseStart) {
            if (!working) return@LaunchedEffect
            while (true) {
                elapsed = (System.nanoTime() - phaseStart) / 1_000_000L
                delay(1000L)
            }
        }
    }

    fun start() { logic.start() }

    fun stop() {
        logic.stop()
        if (state.sourcePick != null) state.sourcePick = null
    }

    private fun update(next: CaptionStyle) { style = next; lastStyle = next }

    fun setLanguage(code: String) { update(style.copy(language = code, english = code == "en")); choosingLanguage = false }
    fun setPrecision(on: Boolean) = update(style.copy(highPrecision = on))
    fun setMaxWords(value: Int) = update(style.copy(maxWords = value))
    fun setFont(name: String) { fonts.remember(name); update(style.copy(font = name)); browsing = false }
    fun setSize(value: Int) = update(style.copy(sizePercent = value))
    fun setColor(argb: Int) = update(style.copy(color = argb))
    fun setPosition(index: Int) = update(style.copy(position = CaptionPosition.entries[index]))
    fun setOutline(on: Boolean) = update(style.copy(outline = on))
    fun setThickness(value: Int) = update(style.copy(outlineThickness = value))
    fun setOutlineColor(argb: Int) = update(style.copy(outlineColor = argb))
    fun customColor(outline: Boolean) {
        state.fullColor = FullColor(if (outline) style.outlineColor else style.color) { color, _ -> if (outline) setOutlineColor(color) else setColor(color) }
    }

    fun pick() {
        state.playing = false
        state.selectedId = null
        MultiSelect.clear()
        state.sourcePick = SourcePick(sources.map { it.id }.toSet()) { picked ->
            state.sourcePick = null
            state.selectedId = null
            MultiSelect.clear()
            if (picked != null) chosen = picked
        }
    }

    private fun begin(work: suspend () -> Unit) {
        if (job != null) return
        message = ""
        job = scope.launch {
            try { work() }
            catch (_: CancellationException) { message = context.getString(R.string.caption_cancelled) }
            catch (e: Exception) { message = failureText(context.getString(R.string.caption_unable), e) }
            catch (_: OutOfMemoryError) { message = context.getString(R.string.caption_out_of_memory) }
            catch (_: LinkageError) { message = context.getString(R.string.caption_unavailable_build) }
            finally { job = null; phase = 0 }
        }
    }

    private suspend fun captions() {
        phase = 3
        progress = 0f
        phaseStart = System.nanoTime()
        status = context.getString(R.string.caption_reading_audio)
        val chunks = recogniseCaptions(context, snapshot, chosen, style) { fraction, text ->
            scope.launch { if (phase == 3 && job?.isActive == true) { progress = fraction; status = text } }
        }
        coroutineContext.ensureActive()
        state.addCaptions(chunks, style, fonts)
        close()
    }

    fun generate() {
        if (chosen.any { id -> sources.none { it.id == id } }) { message = context.getString(R.string.ai_no_sound_to_caption); return }
        if (CaptionModel.installed(context, style.highPrecision)) begin { captions() } else { message = ""; phase = 1 }
    }

    fun importSrt() {
        IosPick.files(listOf("*/*"), false) { uris ->
            val uri = uris.firstOrNull() ?: return@files
            begin {
                val text = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { srtText(it.readAtMost(8 shl 20)) } }
                    ?: error(context.getString(R.string.caption_unable))
                val chunks = snapshot.srtChunks(text, chosen.singleOrNull()).ifEmpty { error(context.getString(R.string.caption_srt_empty)) }
                state.addCaptions(chunks, style, fonts)
                close()
            }
        }
    }

    fun download() = begin {
        phase = 2
        progress = 0f
        phaseStart = System.nanoTime()
        try { CaptionModel.download(context, style.highPrecision) { fraction -> scope.launch { if (phase == 2 && job?.isActive == true) progress = fraction } } }
        catch (_: java.io.IOException) { error(context.getString(R.string.caption_download_failed)) }
        captions()
    }

    fun notNow() { phase = 0 }

    fun cancelJob() { job?.cancel() }

    fun dismiss() {
        val running = job
        when {
            running != null -> running.cancel()
            browsing -> browsing = false
            choosingLanguage -> choosingLanguage = false
            else -> close()
        }
    }

    fun scrimTap() { if (!working && !subSheet) dismiss() }

    fun remainingText(): String? = remaining?.let { s ->
        val sec = s.coerceAtLeast(0L)
        "${sec / 60L}:${(sec % 60L).toString().padStart(2, '0')}"
    }
}
