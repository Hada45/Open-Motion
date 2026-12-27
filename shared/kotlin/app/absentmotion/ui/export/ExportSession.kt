package app.absentmotion.ui.export

import android.provider.OpenableColumns
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.key.key
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.absentmotion.Feature
import app.absentmotion.R
import app.absentmotion.Risk
import app.absentmotion.RiskAsk
import app.absentmotion.Tier
import app.absentmotion.Unlock
import app.absentmotion.ai.AiSmooth
import app.absentmotion.ai.model
import app.absentmotion.audio.AudioClip
import app.absentmotion.audio.OfflineMix
import app.absentmotion.effects.AddedEffectStore
import app.absentmotion.engine.EngineThread
import app.absentmotion.export.DeviceCapabilities
import app.absentmotion.export.ExportAudio
import app.absentmotion.export.ExportClock
import app.absentmotion.export.ExportKind
import app.absentmotion.export.ExportName
import app.absentmotion.export.ExportPrefs
import app.absentmotion.export.ExportResult
import app.absentmotion.export.ExportRun
import app.absentmotion.export.ExportSettings
import app.absentmotion.export.ExportSizes
import app.absentmotion.export.ExportSpace
import app.absentmotion.export.ExportTimes
import app.absentmotion.export.Exporter
import app.absentmotion.export.FrameInterpolation
import app.absentmotion.export.GifSample
import app.absentmotion.export.ImageKind
import app.absentmotion.export.MediaStoreExport
import app.absentmotion.export.MinFreeBytes
import app.absentmotion.export.NotifyAsk
import app.absentmotion.export.SmoothedKinds
import app.absentmotion.export.StagedExports
import app.absentmotion.export.StorageFullException
import app.absentmotion.export.StorageStatus
import app.absentmotion.export.Support
import app.absentmotion.export.ThermalLevel
import app.absentmotion.export.ThermalMonitor
import app.absentmotion.export.betterChoice
import app.absentmotion.export.bytesNeeded
import app.absentmotion.export.codecFailed
import app.absentmotion.export.codecWarning
import app.absentmotion.export.estimateBytes
import app.absentmotion.export.exportBlock
import app.absentmotion.export.exportMs
import app.absentmotion.export.exportRange
import app.absentmotion.export.exportRisks
import app.absentmotion.export.exportSize
import app.absentmotion.export.exportSpaceAt
import app.absentmotion.export.fixedFormat
import app.absentmotion.export.formatBytes
import app.absentmotion.export.gifFrameCount
import app.absentmotion.export.gifTimeMs
import app.absentmotion.export.measureGif
import app.absentmotion.export.measureSequence
import app.absentmotion.export.measureVideoDraw
import app.absentmotion.export.outputMime
import app.absentmotion.export.problem
import app.absentmotion.export.rangeAllowed
import app.absentmotion.export.savable
import app.absentmotion.export.savedIn
import app.absentmotion.export.sizeLabel
import app.absentmotion.export.storageFailure
import app.absentmotion.export.storageStatus
import app.absentmotion.export.suggestionLabel
import app.absentmotion.export.withMissing
import app.absentmotion.globalState
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.text
import app.absentmotion.i18n.txt
import app.absentmotion.library.TemplateStore
import app.absentmotion.model.Scene
import app.absentmotion.model.mediaUris
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.Log
import app.absentmotion.platform.rememberStorageAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DESK = app.absentmotion.platform.PlatformFeatures.desktop

internal sealed interface Phase {
    data object Idle : Phase
    class Running(val kind: ExportKind, val job: Job, val clock: ExportClock, @StringRes val title: Int = runningTitle(kind), @StringRes val reserve: Int? = null) : Phase {
        var progress by mutableFloatStateOf(0f)
    }
    class Done(val kind: ExportKind, val result: ExportResult, val staged: app.absentmotion.export.StagedExport? = null, val saved: Boolean = false) : Phase
}

internal object SavedTemplates { var revision by androidx.compose.runtime.mutableIntStateOf(0) }

internal class ExportFailure(@StringRes val title: Int, val text: UiText, val action: UiText? = null, val proceed: (() -> Unit)? = null, val hint: Boolean = false)

internal val FormatKinds = setOf(ExportKind.Gif, ExportKind.Sequence, ExportKind.FrameAs)

internal val NoSound = txt(R.string.export_no_sound)

internal const val SpaceMeasuring = -2L

@StringRes
internal fun runningTitle(kind: ExportKind): Int = when (kind) {
    ExportKind.Video -> R.string.export_running_video
    ExportKind.Audio -> R.string.export_running_audio
    ExportKind.Gif -> R.string.export_running_gif
    ExportKind.Sequence -> R.string.export_running_sequence
    else -> R.string.export_running
}

internal val StagedKinds = setOf(ExportKind.Video, ExportKind.Gif, ExportKind.Frame, ExportKind.FrameAs)

internal val BackgroundKinds = setOf(ExportKind.Video, ExportKind.Audio, ExportKind.Gif, ExportKind.Sequence, ExportKind.Package)

internal val SizedKinds = setOf(ExportKind.Video, ExportKind.Gif, ExportKind.Sequence)

internal fun timeKey(kind: ExportKind, s: ExportSettings): String? = when (kind) {
    ExportKind.Video -> if (s.interpolation == FrameInterpolation.Ai) "time.video.ai" else "time.video"
    ExportKind.Gif -> "time.gif"
    ExportKind.Sequence -> "time.sequence"
    else -> null
}

internal const val SaveDelayMs = 400L

internal const val MeasureDelayMs = 300L

internal val MeasuredKinds = setOf(ExportKind.Frame, ExportKind.FrameAs, ExportKind.Audio, ExportKind.Package, ExportKind.Xml)

@Composable
internal fun rememberNotifyAsk(): NotifyAsk {
    val context = LocalContext.current
    val launcher = remember { arrayOfNulls<androidx.activity.result.ActivityResultLauncher<String>>(1) }
    val ask = remember {
        val prefs = context.getSharedPreferences("export_settings", android.content.Context.MODE_PRIVATE)
        NotifyAsk(
            android.os.Build.VERSION.SDK_INT,
            { context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED },
            { prefs.getBoolean("notifyAsked", false) },
            { prefs.edit().putBoolean("notifyAsked", true).apply() },
            { launcher[0]?.launch(android.Manifest.permission.POST_NOTIFICATIONS) },
        )
    }
    launcher[0] = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ask.answered() }
    return ask
}

internal class PresetShare(val preset: app.absentmotion.library.SavedPreset, val choice: app.absentmotion.library.PresetPlaceholder, val onChoice: (app.absentmotion.library.PresetPlaceholder) -> Unit)

internal object PresetSharing {
    var preset by globalState { mutableStateOf<app.absentmotion.library.SavedPreset?>(null) }
    var revision by globalState { androidx.compose.runtime.mutableIntStateOf(0) }
}

internal class ExportPages(kind: ExportKind, community: app.absentmotion.export.CommunityDetails?) {
    var customizing by mutableStateOf(false)
    var kind by mutableStateOf(kind)
    var page by mutableStateOf<ExportKind?>(null)
    var beforeFrame by mutableStateOf(ExportKind.Video)
    var community by mutableStateOf(community)
    var includeAddedEffects by mutableStateOf(true)
    var lastPage by mutableStateOf(ExportKind.Gif)
    var audioPage by mutableStateOf(false)
    var help by mutableStateOf(false)
    var acknowledged by mutableStateOf<UiText?>(null)
    var lastPhase by mutableStateOf<Phase>(Phase.Idle)
    var asTemplate by mutableStateOf(false)
    var templateInfo by mutableStateOf(false)
    var failure by mutableStateOf<ExportFailure?>(null)
    var phase by mutableStateOf<Phase>(Phase.Idle)
    var note by mutableStateOf<UiText?>(null)
    var risk by mutableStateOf<RiskAsk?>(null)
    var saving by mutableStateOf(false)
}

internal class ExportSession(
    val ui: ExportPages, val fullScene: Scene, val scene: Scene, val kinds: List<ExportKind>, val settings: MutableMap<ExportKind, ExportSettings>, val exportName: ExportName, val hasAudio: Boolean,
    val check: (ExportSettings) -> Support, val hasEncoder: (String) -> Boolean, val bitrateFits: (ExportSettings, Boolean) -> Boolean,
    val warning: UiText?, val support: Support, val suggestion: UiText?,
    val free: Long?, val estimate: Long, val timeMs: Long?, val calculating: Boolean, val storage: StorageStatus, val blocked: UiText?, val heat: ThermalLevel,
    val explain: (UiText) -> Unit, val askRisk: (UiText, () -> Unit) -> Unit, val useBetter: () -> Unit, val start: () -> Unit, val saveStaged: (Phase.Done) -> Unit,
)

@Composable
internal fun rememberExportSession(fullScene: Scene, frame: Int, engine: EngineThread, appSettings: app.absentmotion.library.AppSettings, fromProjectList: Boolean, preset: PresetShare? = null): ExportSession {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bundles = remember(appSettings.bundlesFolder) { app.absentmotion.platform.bundleStore(context, appSettings.bundlesFolder) }
    val videos = remember(appSettings.videoFolder) { app.absentmotion.platform.bundleStore(context, appSettings.videoFolder) }
    val sounds = remember(appSettings.soundFolder) { app.absentmotion.platform.bundleStore(context, appSettings.soundFolder) }
    val defaultStore = remember(context) { MediaStoreExport(context) }
    val exporter = remember(context, engine, bundles, videos, sounds) { Exporter(context, engine, defaultStore, bundles = bundles, videos = videos, sounds = sounds) }
    val kinds = if (preset != null) listOf(ExportKind.Package) else appSettings.exportMenu.filter { it.second }.map { it.first }
    val ui = remember { ExportPages(if (preset != null) ExportKind.Package else if (ExportKind.Video in kinds) ExportKind.Video else kinds.first(), preset?.let { app.absentmotion.export.CommunityDetails(fullScene.title.trim().take(80), creator = appSettings.communityCreator, preset = true) }) }
    with(ui) {
    val exportName = remember(fullScene.title) { ExportName(fullScene.title).also { n ->
        val a = app.absentmotion.export.ExportMarks.inMs.takeIf { !fromProjectList }
        val b = app.absentmotion.export.ExportMarks.outMs.takeIf { !fromProjectList }
        n.rangeStart = ((a ?: 0) / 1000.0).toString()
        n.rangeEnd = ((b ?: fullScene.totalTime) / 1000.0).toString()
        n.rangeOn = a != null || b != null
        if (n.rangeWrong(fullScene.totalTime)) n.rangeOn = false
    } }
    val ranged = remember(fullScene, exportName.rangeOn, exportName.rangeStart, exportName.rangeEnd) { exportName.range(fullScene.totalTime)?.let { (a, b) -> fullScene.exportRange(a, b) } ?: fullScene }
    val scene = if (kind.rangeAllowed) ranged else fullScene
    val prefs = remember { ExportPrefs(context) }
    val settings = remember { mutableStateMapOf<ExportKind, ExportSettings>().apply { ExportKind.entries.forEach { put(it, prefs.load(it, scene)) } } }
    val stored = remember { HashMap(settings.toMap()) }
    val persist = {
        settings.forEach { (k, v) ->
            val keep = savable(v, stored.getValue(k), if (k == ExportKind.Video) DeviceCapabilities.of(context).check(v, scene) else Support.Supported)
            if (stored[k] != keep) { prefs.save(k, keep); stored[k] = keep }
        }
    }
    val unlock = remember { Unlock() }
    LaunchedEffect(settings) {
        snapshotFlow { settings.toMap() }.collectLatest {
            delay(SaveDelayMs)
            persist()
        }
    }
    DisposableEffect(settings) { onDispose { persist() } }
    page?.let { if (it in FormatKinds) lastPage = it }
    if (phase !is Phase.Idle) lastPhase = phase
    DisposableEffect(engine) {
        engine.holdVideo()
        onDispose { engine.releaseVideo() }
    }
    val anyAudio = remember(scene) { ExportAudio.mixFor != null && AudioClip.of(scene).isNotEmpty() }
    val audioProbe by produceState<Boolean?>(if (anyAudio) null else false, scene) {
        value = if (!anyAudio) false else withContext(Dispatchers.IO) { OfflineMix.audible(context, scene).isNotEmpty() }
    }
    val hasAudio = audioProbe ?: anyAudio
    val gifSettings = settings.getValue(ExportKind.Gif)
    var gifFailed by remember { mutableStateOf(false) }
    val gifMeasured by produceState<Pair<Pair<Scene, ExportSettings>, GifSample>?>(null, kind, scene, gifSettings, phase) {
        value = null
        gifFailed = false
        if (kind == ExportKind.Gif && phase is Phase.Idle) {
            try { delay(MeasureDelayMs); value = (scene to gifSettings) to measureGif(engine, scene, gifSettings) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w("AMExport", "Cannot sample GIF size", e); gifFailed = true }
        }
    }
    val gifSample = gifMeasured?.second
    val caps = remember { DeviceCapabilities.of(context) }
    val report by caps.report.collectAsState()
    val videoSettings = settings.getValue(ExportKind.Video)
    val drawMs by produceState<Double?>(null, kind, scene, videoSettings.shortSide, videoSettings.smoothing, videoSettings.fps, phase is Phase.Idle) {
        value = null
        if (kind == ExportKind.Video && phase is Phase.Idle) {
            try { delay(MeasureDelayMs); value = measureVideoDraw(engine, scene, videoSettings) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w("AMExport", "Cannot sample the drawing time", e); value = Double.NaN }
        }
    }
    val videoSizeFailed = false
    val videoBytes: Long? = null
    val sequenceSettings = settings.getValue(ExportKind.Sequence)
    val sequenceSample by produceState<app.absentmotion.export.SequenceSample?>(null, kind, scene, sequenceSettings, phase is Phase.Idle) {
        value = null
        if (kind == ExportKind.Sequence && phase is Phase.Idle) {
            try { delay(MeasureDelayMs); value = measureSequence(engine, scene, sequenceSettings) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w("AMExport", "Cannot sample the drawing time", e); value = app.absentmotion.export.SequenceSample(Double.NaN, null) }
        }
    }
    val sequenceMs = sequenceSample?.frameMs
    var sizeFailed by remember { mutableStateOf(false) }
    val measuredCommunity = community?.copy(title = "", description = "", creator = "", tags = emptyList(), confirmed = false, guidelinesConfirmed = false)
    val measuredBytes by produceState<Long?>(null, kind, scene, settings.getValue(kind), frame, hasAudio, includeAddedEffects, measuredCommunity, phase is Phase.Idle) {
        value = null
        sizeFailed = false
        if (kind in MeasuredKinds && phase is Phase.Idle) {
            try { delay(MeasureDelayMs); value = exporter.measureBytes(kind, scene, settings.getValue(kind), frame, community, includeAddedEffects) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w("AMExport", "Cannot measure the ${kind.name.lowercase()} size", e); sizeFailed = true }
        }
    }
    var refreshSpace by remember { mutableIntStateOf(0) }
    val selectedSettings = settings.getValue(kind)
    val selectedMime = kind.outputMime(selectedSettings)
    val free by produceState<Long?>(SpaceMeasuring, kind, selectedMime, phase, refreshSpace, exporter) {
        value = withContext(Dispatchers.IO) {
            val space = if (kind in StagedKinds) StagedExports.storage(context) else null
            (space ?: exporter.storage(kind, selectedSettings)).availableBytes
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshSpace++
            if (event == Lifecycle.Event.ON_START) ExportRun.visible = true
            if (event == Lifecycle.Event.ON_STOP) ExportRun.visible = false
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); if (!ExportRun.running) ExportRun.visible = true }
    }

    var checking by remember { mutableStateOf(false) }
    var reportTried by remember { mutableStateOf(false) }
    LaunchedEffect(caps) {
        try { caps.load() } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("AMExport", "Cannot read the encoders", e) }
    }
    val videoSize = exportSize(scene, settings.getValue(ExportKind.Video).shortSide, even = true)
    LaunchedEffect(report != null, videoSize) { if (report != null) caps.confirmSize(videoSize.first, videoSize.second) }
    val sizes = remember { ExportSizes(context) }
    val sampled = when (kind) {
        ExportKind.Gif -> true
        ExportKind.Video -> !videoSizeFailed
        ExportKind.Sequence -> sequenceSample?.let { it.bytes != null } ?: true
        else -> kind in MeasuredKinds && !sizeFailed
    }
    val quick = kind == ExportKind.Video && sampled && videoBytes == null
    val modelBytes = if (quick || !sampled && kind != ExportKind.Gif) remember(kind, scene, selectedSettings, hasAudio, report) {
        val bitrates = if (kind == ExportKind.Video) videoSize.let { (w, h) -> report?.bitrates(selectedSettings, w, h) } else null
        estimateBytes(kind, scene, selectedSettings, hasAudio, bitrates)
    } else -1L
    val rawEstimate = if (kind == ExportKind.Gif) gifSample?.bytes ?: -1L
    else if (quick) modelBytes
    else if (kind == ExportKind.Video && sampled) videoBytes ?: -1L
    else if (kind == ExportKind.Sequence && sampled) sequenceSample?.bytes ?: -1L
    else if (sampled) measuredBytes ?: -1L
    else modelBytes
    val sizeKey = ExportSizes.key(kind, settings.getValue(kind), sampled && !quick)
    val estimate = remember(rawEstimate, sizeKey, phase is Phase.Idle) { if (rawEstimate < 0 || sizeKey == null) rawEstimate else (rawEstimate * sizes.ratio(sizeKey)).toLong() }
    val check: (ExportSettings) -> Support = remember(report, scene, hasAudio) { { caps.check(it, scene, hasAudio) } }
    val hasEncoder: (String) -> Boolean = remember(report) { { mime -> report?.encodersFor(mime)?.isNotEmpty() ?: true } }
    val bitrateFits: (ExportSettings, Boolean) -> Boolean = remember(report) { { s, audioOnly -> report?.takesBitrate(s, audioOnly) ?: true } }
    val thermal = remember { ThermalMonitor.of(context) }
    DisposableEffect(thermal) {
        thermal.start()
        onDispose { thermal.stop() }
    }
    val heat by thermal.state.collectAsState()
    val times = remember { ExportTimes(context) }
    fun ratioKey(k: ExportKind, s: ExportSettings) = timeKey(k, s)?.takeUnless { k == ExportKind.Video && times.learns(s, scene, report?.probe) }
    val video = settings.getValue(ExportKind.Video)
    val support = remember(video, check) { check(video) }
    val better = remember(video, support, check) { betterChoice(video, support, check) }
    val warning = codecWarning(video, support)?.takeIf { it != acknowledged || support is Support.Unsupported }
    val current = settings.getValue(kind)
    val aiMs = if (kind == ExportKind.Video && current.interpolation == FrameInterpolation.Ai) {
        val gmac = remember(scene, current.interpolationLevel, current.fps, videoSize) { AiSmooth.exportGmac(scene, current.interpolationLevel, current.fps, videoSize.first, videoSize.second, app.absentmotion.ai.aiRam(context)) }
        if (gmac > 0) aiSmoothEstimate(gmac, current.interpolationLevel)?.let { (it.seconds * 1000).toLong() } ?: 0L else 0L
    } else 0L
    val modelMs = remember(kind, current, report, heat.level, estimate, phase is Phase.Idle, gifSample, drawMs, sequenceMs, aiMs) {
        when (kind) {
            ExportKind.Video -> times.estimateMs(current, scene, report?.probe, heat.level, report, drawMs?.takeUnless(Double::isNaN), aiMs)
                ?: if (drawMs?.isNaN() == true) times.roughMs(current, scene) else null
            ExportKind.Gif -> gifSample?.let { gifTimeMs(gifFrameCount(scene, current.fps), it, times.estimateMs(current, scene, report?.probe, heat.level)) }
            ExportKind.Sequence -> times.estimateMs(current, scene, report?.probe, heat.level, null, sequenceMs?.takeUnless(Double::isNaN))
                ?: if (sequenceMs?.isNaN() == true) times.roughMs(current, scene) else null
            ExportKind.Package -> estimate.coerceAtLeast(0) / 100_000
            ExportKind.Audio -> scene.exportMs / if (current.audioFormat.lossless) 20L else 14L
            else -> 0L
        }
    }
    val calculating = phase is Phase.Idle && when (kind) {
        ExportKind.Video -> drawMs == null
        ExportKind.Sequence -> sequenceMs == null
        ExportKind.Gif -> gifSample == null && !gifFailed
        else -> false
    } || estimate < 0 && !gifFailed
    val timeMs = remember(modelMs, kind, phase is Phase.Idle) { modelMs?.let { m -> ratioKey(kind, current)?.let { (m * sizes.ratio(it)).toLong() } ?: m } }
    val storage = free?.takeIf { it >= 0 }?.let { storageStatus(estimate, it) } ?: StorageStatus.Enough
    val audioOnly = settings.getValue(ExportKind.Audio)
    val audioProblem = remember(report, audioOnly) { caps.checkAudioOnly(audioOnly) }
    val blocked = if (kind.rangeAllowed && exportName.rangeWrong(fullScene.totalTime)) txt(R.string.export_range_wrong) else if (checking) txt(R.string.export_calculating) else exportBlock(storage, when {
        kind == ExportKind.Video -> support
        kind == ExportKind.Audio && audioProblem != null -> Support.Unsupported(audioProblem, null)
        else -> Support.Supported
    })
    val explain: (UiText) -> Unit = { failure = ExportFailure(R.string.export_not_available, it) }
    val askRisk: (UiText, () -> Unit) -> Unit = { reason, go ->
        risk = RiskAsk(listOf(Risk(reason, reason))) {
            go()
            unlock.confirm(exportRisks(kind, settings.getValue(kind), if (kind == ExportKind.Video) check(settings.getValue(kind)) else Support.Supported))
        }
    }

    fun useBetter() {
        better?.let { settings[ExportKind.Video] = it }
    }

    val storageAccess = rememberStorageAccess()
    val notifyAsk = rememberNotifyAsk()

    fun start(ignoreMissing: Boolean = false, aiReady: Boolean = false) {
        if (phase !is Phase.Idle || checking || !storageAccess.ready { start(ignoreMissing, aiReady) }) return
        if (ExportRun.running) {
            failure = ExportFailure(R.string.export_failed_title, txt(R.string.desk_export_busy))
            return
        }
        if ((kind == ExportKind.Video || kind == ExportKind.Audio) && report == null && !reportTried) {
            reportTried = true
            checking = true
            scope.launch {
                try { caps.load() } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("AMExport", "Cannot read the encoders", e) }
                checking = false
                start(ignoreMissing, aiReady)
            }
            return
        }
        if (kind in BackgroundKinds && !notifyAsk.ready { start(ignoreMissing, aiReady) }) return
        val s = settings.getValue(kind)
        val aiLevel = s.interpolationLevel.takeIf { s.interpolation == FrameInterpolation.Ai && kind in SmoothedKinds }
        if (kind == ExportKind.Package) community?.problem(scene, app.absentmotion.library.MediaAccess.forApp(context),
            if (includeAddedEffects) AddedEffectStore(context.filesDir).bundleBytes(scene) else 0L)?.let {
            failure = ExportFailure(R.string.export_failed_title, it)
            return
        }
        if (scene.layers.isEmpty() && kind != ExportKind.Xml && kind != ExportKind.Package) {
            failure = ExportFailure(R.string.export_failed_title, txt(R.string.export_failed_empty))
            return
        }
        if (kind == ExportKind.Audio && audioProbe == false) {
            failure = ExportFailure(R.string.export_nothing_title, NoSound)
            return
        }
        if (kind == ExportKind.Audio && audioProbe == null) {
            checking = true
            scope.launch {
                val audible = withContext(Dispatchers.IO) { OfflineMix.audible(context, scene).isNotEmpty() }
                checking = false
                if (!audible) failure = ExportFailure(R.string.export_nothing_title, NoSound)
                else start(ignoreMissing, aiReady)
            }
            return
        }
        val fresh = check(s)
        if (kind == ExportKind.Video && fresh is Support.Unsupported && !fresh.risky) {
            val fix = betterChoice(s, fresh, check)
            failure = ExportFailure(R.string.export_not_supported_title, codecWarning(s, fresh) ?: txt(R.string.export_block_unsupported), fix?.let { suggestionLabel(s, it) },
                fix?.let { { settings[ExportKind.Video] = it } })
            return
        }
        if (kind == ExportKind.Audio) caps.checkAudioOnly(s)?.let {
            failure = ExportFailure(R.string.export_not_supported_title, it)
            return
        }
        val risks = exportRisks(kind, s, fresh)
        unlock.pending(risks).takeIf { it.isNotEmpty() }?.let {
            risk = RiskAsk(it) { unlock.confirm(it); start(ignoreMissing, aiReady) }
            return
        }
        if (aiLevel != null && !aiReady && !AiSmooth.installed(context, aiLevel)) {
            failure = ExportFailure(R.string.ai_smooth_download_title, txt(R.string.ai_smooth_download_text, formatBytes(AiSmooth.downloadBytes(aiLevel))),
                txt(R.string.ai_download_and_start), proceed = { start(ignoreMissing, true) })
            return
        }
        val fetching = aiLevel?.takeIf { !AiSmooth.installed(context, it) }
        val chosen = kind
        val estimateAtStart = estimate.takeIf { it >= 0 }
        val estimated = rawEstimate
        val sampledGif = gifMeasured?.takeIf { chosen == ExportKind.Gif && it.first.first == scene && it.first.second == s }?.second?.bytes
        val bitrates = if (chosen == ExportKind.Video) videoSize.let { (w, h) -> report?.bitrates(s, w, h) } else null
        val sizeOnFailure by lazy { estimateAtStart ?: estimateBytes(chosen, scene, s, hasAudio, bitrates) }
        val learnKey = sizeKey
        val modelled = modelMs
        val ratio = ratioKey(chosen, s)
        persist()
        val alsoTemplate = asTemplate && kind != ExportKind.FrameAs
        val name = exportName.next(chosen)
        val planned = timeMs
        note = null
        val background = chosen in BackgroundKinds
        Log.i("AMExport", "start ${chosen.name.lowercase()} estimated ${timeMs ?: -1} ms, drawing ${drawMs ?: -1.0} ms per frame")
        val report: (Float) -> Unit = { done -> (phase as? Phase.Running)?.let { it.clock.add(done); it.progress = (done * 100).toInt() / 100f }; ExportRun.progress = done }
        val job = app.absentmotion.platform.exportScope(scope).launch {
            var outcome: Boolean? = null
            var gifBytes: Long? = null
            var activeExporter = exporter
            try {
                var exported = scene
                if (chosen != ExportKind.Xml) {
                    val missing = withContext(Dispatchers.IO) {
                        scene.node.mediaUris().filter { uri ->
                            try { context.contentResolver.openAssetFileDescriptor(app.absentmotion.platform.Uri.parse(uri), "r")?.close() == null } catch (e: Exception) { true }
                        }
                    }
                    if (missing.isNotEmpty() && !ignoreMissing) {
                        val names = missing.map { scene.media(it)?.filename?.ifEmpty { null } ?: it }
                        failure = ExportFailure(R.string.export_missing_title, txt(R.string.export_missing_text, names.joinToString("\n")), txt(R.string.export_anyway), proceed = { start(true, aiReady) })
                        phase = Phase.Idle
                        return@launch
                    }
                    if (chosen != ExportKind.Package) exported = scene.withMissing(missing.toSet())
                }
                val stageKey = if (chosen in StagedKinds && !DESK) withContext(Dispatchers.IO) {
                    val media = StagedExports.mediaVersions(exported) { app.absentmotion.media.fileVersion(context.contentResolver, android.net.Uri.parse(it)) }
                    StagedExports.key(exported, s, chosen, frame, listOf(java.io.File(context.filesDir, "effects-added").lastModified(), java.io.File(context.filesDir, "fonts/google").lastModified(), java.io.File(context.filesDir, "fonts/imported").lastModified(), context.getSharedPreferences("settings", 0).getBoolean(app.absentmotion.fonts.FontLibrary.ANDROID_EMOJI, false)).hashCode().toLong(), media)
                } else null
                val (stageExt, stageMime) = when (chosen) {
                    ExportKind.Gif -> "gif" to "image/gif"
                    ExportKind.Frame -> ImageKind.Png.ext to ImageKind.Png.mime
                    ExportKind.FrameAs -> s.image.ext to s.image.mime
                    else -> s.fixedFormat(app.absentmotion.platform.platformSdk).let { it.container.ext to it.container.mime }
                }
                fun staged() = stageKey?.let { StagedExports.find(context, it, name, stageExt, stageMime) }
                if (!alsoTemplate && preset == null) staged()?.let { ready ->
                    val (reuse, checked, savedWhere) = withContext(Dispatchers.IO) {
                        Triple(StagedExports.reusable(ready.file), StagedExports.checkedBefore(ready.file), runCatching { StagedExports.savedWhere(ready.file, ready.name) { uri ->
                            runCatching { context.contentResolver.openAssetFileDescriptor(app.absentmotion.platform.Uri.parse(uri), "r")?.close() != null }.getOrDefault(false)
                        } }.getOrNull())
                    }
                    if (reuse) {
                        outcome = true
                        phase = Phase.Done(chosen, ExportResult(listOf(ready.uri), ready.mime, savedWhere.orEmpty(), checked), ready, saved = savedWhere != null)
                        return@launch
                    }
                }
                val stage = stageKey?.let { StagedExports.store(context, it) }
                activeExporter = when {
                    background -> Exporter(context.applicationContext, app.absentmotion.platform.exportEngine(engine), defaultStore, bundles = bundles, stage = stage, videos = videos, sounds = sounds)
                    stage != null -> Exporter(context, engine, defaultStore, bundles = bundles, stage = stage, videos = videos, sounds = sounds)
                    else -> exporter
                }
                suspend fun blockedBySpace(bytes: Long?): ExportSpace? = withContext(Dispatchers.IO) {
                    val space = activeExporter.storage(chosen, s)
                    val freeBytes = space.availableBytes ?: return@withContext null
                    space.takeIf { freeBytes < MinFreeBytes || bytes != null && storageStatus(bytes, freeBytes) is StorageStatus.NotEnough }
                }
                if (chosen != ExportKind.Gif) blockedBySpace(estimateAtStart)?.let { space ->
                    failure = ExportFailure(R.string.export_storage_title, space.details(sizeOnFailure))
                    phase = Phase.Idle
                    return@launch
                }
                if (fetching != null) {
                    val modelSpace = withContext(Dispatchers.IO) { exportSpaceAt(fetching.model.dir(context)) }
                    if (modelSpace.availableBytes?.let { it < bytesNeeded(AiSmooth.downloadBytes(fetching)) } == true) {
                        failure = ExportFailure(R.string.export_storage_title, modelSpace.details(sizeOnFailure))
                        phase = Phase.Idle
                        return@launch
                    }
                    try {
                        AiSmooth.download(context, fetching, report)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        ensureActive()
                        Log.w("AMExport", "the AI Smooth download failed", e)
                        outcome = false
                        phase = Phase.Idle
                        failure = ExportFailure(R.string.ai_smooth_download_failed, e.message?.let { txt(R.string.library_text_value, it) } ?: txt(R.string.ai_model_download_failed))
                        return@launch
                    }
                    if (chosen != ExportKind.Gif) blockedBySpace(estimateAtStart)?.let { throw StorageFullException(it) }
                    phase = Phase.Running(chosen, coroutineContext.job, ExportClock(planned), reserve = R.string.export_running_ai_smooth)
                    ExportRun.title = runningTitle(chosen)
                    ExportRun.progress = 0f
                }
                var predicted = estimated
                if (chosen == ExportKind.Gif) {
                    val measured = sampledGif.takeIf { exported == scene } ?: measureGif(engine, exported, s).bytes
                    predicted = measured
                    gifBytes = measured
                    blockedBySpace(measured)?.let { space ->
                        failure = ExportFailure(R.string.export_storage_title, space.details(measured))
                        phase = Phase.Idle
                        return@launch
                    }
                }
                val began = System.nanoTime()
                unlock.spend()
                val result = Tier.unlocking(risks.mapNotNull { it.key as? Feature }) {
                    activeExporter.export(chosen, exported, s, frame, name, { note = it }, community.takeIf { chosen == ExportKind.Package }, includeAddedEffects, report)
                }
                outcome = true
                if (background) runCatching { app.absentmotion.platform.exportDone(result) }.onFailure { Log.w("AMExport", "export completion callback failed", it) }
                val ready = runCatching { staged() }.onFailure { Log.w("AMExport", "could not inspect staged export", it) }.getOrNull()
                ready?.let { withContext(NonCancellable + Dispatchers.IO) { runCatching { StagedExports.markChecked(it.file, result.verification) } } }
                phase = Phase.Done(chosen, result, ready)
                if (ready != null && StagedExports.savesByItself(scope.isActive, ExportRun.visible)) withContext(NonCancellable + Dispatchers.IO) {
                    runCatching {
                        val (uri, target) = savedIn(videos.takeIf { chosen == ExportKind.Video || chosen == ExportKind.Gif }, defaultStore) { StagedExports.save(context.applicationContext, ready, it) }
                        val where = target.location("${if (chosen == ExportKind.Video) "Movies" else "Pictures"}/${app.absentmotion.export.AppFolder}")
                        StagedExports.markSaved(ready.file, ready.name, uri.toString(), where)
                        uri to where
                    }.onFailure { Log.w("AMExport", "could not save the export that finished out of sight", it) }.getOrNull()
                }?.let { (uri, where) -> phase = Phase.Done(chosen, ExportResult(listOf(uri), ready.mime, where, result.verification), ready, saved = true) }
                if (preset != null) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        runCatching { app.absentmotion.library.PresetStore(context).setPlaceholder(preset.preset.id, preset.choice) }
                    }
                    PresetSharing.revision++
                }
                ratio?.let { key -> modelled?.let { runCatching { sizes.record(key, it, (System.nanoTime() - began) / 1_000_000) } } }
                learnKey?.let { key ->
                    withContext(NonCancellable + Dispatchers.IO) {
                        runCatching {
                            val written = result.uris.sumOf { uri ->
                                runCatching { context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) else 0L } }.getOrNull() ?: 0L
                            }
                            sizes.record(key, predicted, written)
                        }
                    }
                }
                if (alsoTemplate) withContext(NonCancellable) {
                    try {
                        TemplateStore(context).add(fullScene, fullScene.frameStart(frame), engine)
                        SavedTemplates.revision++
                    } catch (e: Exception) {
                        Log.w("AMExport", "could not store the template", e)
                        app.absentmotion.platform.Toast.makeText(context, context.getString(R.string.export_template_failed), app.absentmotion.platform.Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: CancellationException) {
                phase = Phase.Idle
                throw e
            } catch (e: Throwable) {
                Log.e("AMExport", "export failed", e)
                outcome = false
                phase = Phase.Idle
                val storageError = withContext(Dispatchers.IO) { storageFailure(e) { activeExporter.storage(chosen, s) } }
                val space = storageError?.space
                failure = ExportFailure(R.string.export_failed_title, when {
                    space != null -> space.details(storageError.fileBytes ?: gifBytes ?: sizeOnFailure, exact = storageError.fileBytes != null)
                    e is OutOfMemoryError -> if (chosen in SizedKinds) txt(R.string.export_error_too_large, sizeLabel(s.shortSide)) else txt(R.string.crash_reason_memory_export)
                    risks.any { it.key is String } && generateSequence(e) { it.cause }.take(16).any(::codecFailed) -> txt(R.string.export_error_encoder_busy)
                    else -> txt(R.string.library_text_value, e.message ?: e.toString())
                }, hint = true)
            } finally {
                if (background) ExportRun.end(outcome)
            }
        }
        val first = if (fetching == null) Phase.Running(chosen, job, ExportClock(planned))
            else Phase.Running(chosen, job, ExportClock(null, skipsStalls = false), R.string.export_running_ai_smooth, runningTitle(chosen))
        phase = first
        if (background) ExportRun.begin(context, first.title) { job.cancel() }
        if (background && !ExportRun.running) phase = Phase.Idle
    }

    fun saveStaged(done: Phase.Done) {
        val staged = done.staged ?: return
        if (saving) return
        saving = true
        app.absentmotion.platform.exportScope(scope).launch {
            val chosen = videos.takeIf { done.kind == ExportKind.Video || done.kind == ExportKind.Gif }
            var destination = chosen ?: defaultStore
            try {
                val (uri, target) = withContext(Dispatchers.IO) {
                    savedIn(chosen, defaultStore) {
                        destination = it
                        val space = it.storage(staged.mime)
                        val bytes = staged.file.length()
                        if (space.availableBytes?.let { freeBytes -> freeBytes < bytes } == true) throw StorageFullException(space)
                        StagedExports.save(context, staged, it)
                    }
                }
                val folder = if (done.kind == ExportKind.Video) "Movies" else "Pictures"
                val where = target.location("$folder/${app.absentmotion.export.AppFolder}")
                withContext(Dispatchers.IO) { runCatching { StagedExports.markSaved(staged.file, staged.name, uri.toString(), where) } }
                if (phase === done) phase = Phase.Done(done.kind, ExportResult(listOf(uri), staged.mime, where, done.result.verification), staged, saved = true)
                app.absentmotion.platform.Toast.makeText(context, context.getString(R.string.compress_saved_to, where), app.absentmotion.platform.Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AMExport", "saving the export failed", e)
                val space = withContext(Dispatchers.IO) { storageFailure(e) { destination.storage(staged.mime) }?.space }
                failure = ExportFailure(R.string.export_failed_title, space?.details(staged.file.length(), exact = true)
                    ?: txt(R.string.library_text_value, e.message ?: e.toString()), hint = true)
            } finally {
                saving = false
            }
        }
    }

    return ExportSession(
        ui, fullScene, scene, kinds, settings, exportName, hasAudio, check, hasEncoder, bitrateFits, warning, support, better?.let { suggestionLabel(video, it) },
        free, estimate, timeMs, calculating, storage, blocked, heat.level, explain, askRisk, ::useBetter, { start() }, ::saveStaged,
    )
    }
}

@Composable
internal fun rememberPresetShare(preset: app.absentmotion.library.SavedPreset, onClose: () -> Unit): Pair<Scene, PresetShare>? {
    val context = LocalContext.current
    var choice by remember { mutableStateOf(preset.placeholder) }
    val scene by produceState<Scene?>(null, choice) {
        value = app.absentmotion.library.placeholderScene(context, preset, choice)
            ?: app.absentmotion.library.PresetPlaceholder.Picture(preset.pictureIndex).let { fallback -> app.absentmotion.library.placeholderScene(context, preset, fallback)?.also { choice = fallback } }
        if (value == null) onClose()
    }
    return scene?.let { it to PresetShare(preset, choice) { picked -> choice = picked } }
}
