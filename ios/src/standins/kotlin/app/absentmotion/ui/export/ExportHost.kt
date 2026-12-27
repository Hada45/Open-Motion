package app.absentmotion.ui.export

import app.absentmotion.ios.fromSwift
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.DrawScope
import app.absentmotion.Feature
import app.absentmotion.R
import app.absentmotion.Tier
import app.absentmotion.ai.AiEstimate
import app.absentmotion.ai.AiSmooth
import app.absentmotion.ai.aiRam
import app.absentmotion.effects.AddedEffectStore
import app.absentmotion.effects.addedEffectUses
import app.absentmotion.export.AudioCodec
import app.absentmotion.export.frameTitle
import app.absentmotion.export.AudioFormat
import app.absentmotion.export.AudioSettings
import app.absentmotion.export.BackgroundBlack
import app.absentmotion.export.BackgroundWhite
import app.absentmotion.export.Choice
import app.absentmotion.export.CommunityDetails
import app.absentmotion.export.CommunityLimitBytes
import app.absentmotion.export.DeviceCapabilities
import app.absentmotion.export.ExportKind
import app.absentmotion.export.ExportSettings
import app.absentmotion.export.FrameInterpolation
import app.absentmotion.export.GifFrameRates
import app.absentmotion.export.GifResolutions
import app.absentmotion.export.ImageKind
import app.absentmotion.export.ImageQualities
import app.absentmotion.export.MotionBlur
import app.absentmotion.export.StorageStatus
import app.absentmotion.export.Support
import app.absentmotion.export.ThumbSquare
import app.absentmotion.export.VideoFrameRates
import app.absentmotion.export.VideoResolutions
import app.absentmotion.export.audioCodecChoices
import app.absentmotion.export.audioFormatChoices
import app.absentmotion.export.audioRate
import app.absentmotion.export.audioSummary
import app.absentmotion.export.bitrateChoices
import app.absentmotion.export.canBeClear
import app.absentmotion.export.channelsLabel
import app.absentmotion.export.codecChoices
import app.absentmotion.export.communityBytes
import app.absentmotion.export.communitySizeText
import app.absentmotion.export.containerChoices
import app.absentmotion.export.exportHeatText
import app.absentmotion.export.exportSize
import app.absentmotion.export.fitBitrate
import app.absentmotion.export.formatBytes
import app.absentmotion.export.imageProblem
import app.absentmotion.export.khz
import app.absentmotion.export.leftClock
import app.absentmotion.export.optionNote
import app.absentmotion.export.resolutionChoices
import app.absentmotion.export.resolutionLabel
import app.absentmotion.export.sampleRateChoices
import app.absentmotion.export.shortName
import app.absentmotion.export.soleVideo
import app.absentmotion.export.square
import app.absentmotion.export.timeLabel
import app.absentmotion.export.verificationLine
import app.absentmotion.export.videoBitrate
import app.absentmotion.export.withContainer
import app.absentmotion.export.withSquare
import app.absentmotion.i18n.AppText
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.currentLanguage
import app.absentmotion.i18n.txt
import app.absentmotion.ios.IosAppState
import app.absentmotion.ios.IosGallery
import app.absentmotion.ios.IosPick
import app.absentmotion.ios.Logic
import app.absentmotion.ios.picture
import app.absentmotion.ios.screenScope
import app.absentmotion.library.MediaAccess
import app.absentmotion.library.PresetPictures
import app.absentmotion.library.PresetPlaceholder
import app.absentmotion.library.SavedPreset
import app.absentmotion.library.renderPresetPicture
import app.absentmotion.media.mediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.platform.Toast
import app.absentmotion.platform.Uri
import app.absentmotion.platform.shareExport
import app.absentmotion.ui.editor.TimelineMath
import app.absentmotion.ui.editor.panels.Pad
import app.absentmotion.ui.home.communityGuidelines
import app.absentmotion.ui.home.decodeCommunityThumb
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.UIKit.UIImage

class ExportOption(val label: String, val on: Boolean, val enabled: Boolean, val risky: Boolean, private val go: () -> Unit) {
    fun pick() = go()
}

class ExportFact(val label: String, val value: String, val warn: Boolean)

private class Look(val session: ExportSession?, val share: PresetShare?)

class ExportHost(private val app: IosAppState, private val whole: Scene?, private val frame: Int, private val fromList: Boolean, private val saved: SavedPreset?, private val close: () -> Unit) {
    private val scope = screenScope()
    private val context = app.context
    val engine get() = app.engine

    private val logic = Logic { look() }

    @Composable
    private fun look(): Look =
        if (saved == null) Look(rememberExportSession(whole!!, frame, app.engine, app.settings, fromList), null)
        else rememberPresetShare(saved, close)?.let { (scene, share) -> Look(rememberExportSession(scene, 0, app.engine, app.settings, true, share), share) } ?: Look(null, null)

    private val smooth = Logic {
        val x = session
        val kind = x?.ui?.kind
        val s = x?.settings?.get(kind)
        if (x == null || kind == null || s == null || s.interpolation != FrameInterpolation.Ai) SmoothNote(null)
        else {
            val (w, h) = exportSize(x.scene, s.shortSide, even = kind == ExportKind.Video)
            val gmac = remember(x.scene, s.interpolationLevel, s.fps, w, h) { AiSmooth.exportGmac(x.scene, s.interpolationLevel, s.fps, w, h, aiRam(context)) }
            SmoothNote(aiSmoothLine(context, if (gmac > 0) aiSmoothEstimate(gmac, s.interpolationLevel) else null, s.interpolationLevel, clip = false, idle = gmac <= 0))
        }
    }

    private class SmoothNote(val text: String?)

    val session: ExportSession? get() = logic.value?.session
    val share: PresetShare? get() = logic.value?.share
    private val x: ExportSession get() = session!!

    fun start() { logic.start(); smooth.start() }

    fun stop() {
        smooth.stop()
        logic.stop()
        scope.cancel()
    }

    private fun s(kind: ExportKind): ExportSettings = x.settings.getValue(kind)

    fun settings(kind: ExportKind): ExportSettings = s(kind)

    fun put(kind: ExportKind, next: ExportSettings) { x.settings[kind] = next }

    private fun <T> options(list: List<Choice<T>>, selected: T, label: (T) -> String, pick: (T) -> Unit): List<ExportOption> = list.map { c ->
        val on = c.value == selected
        ExportOption(label(c.value), on, c.enabled || c.risky, c.risky) { c.tap(on, x.askRisk, x.explain) { pick(c.value) } }
    }

    private fun text(id: Int, vararg args: Any): String = AppText.get(id, *args)

    private fun UiText.shown(): String = resolve(context)

    fun facts(): List<ExportFact> {
        val x = x
        val space = when (x.storage) {
            StorageStatus.Enough -> null
            is StorageStatus.Low -> text(R.string.export_space_low)
            is StorageStatus.NotEnough -> text(R.string.export_space_not_enough)
        }
        val free = when (val f = x.free) { SpaceMeasuring -> text(R.string.export_calculating); null -> text(R.string.export_time_unknown); else -> formatBytes(f) }
        val waiting = text(if (x.calculating) R.string.export_calculating else R.string.export_time_unknown)
        return listOf(
            ExportFact(text(R.string.export_available_space), free + (space?.let { " \u00B7 $it" } ?: ""), space != null),
            ExportFact(text(R.string.export_estimated_size), if (x.estimate < 0) waiting else formatBytes(x.estimate), false),
            ExportFact(text(R.string.export_estimated_time), x.timeMs?.let { timeLabel(it).shown() } ?: waiting, false),
        )
    }

    fun silent(kind: ExportKind): Boolean = kind == ExportKind.Audio && !x.hasAudio

    fun title(kind: ExportKind): String = if (kind == ExportKind.FrameAs) frameTitle(s(kind).image) else text(kind.title())

    fun note(kind: ExportKind): String? = when {
        silent(kind) -> text(R.string.export_no_sound_short)
        kind == ExportKind.Package && x.ui.community != null -> text(R.string.bundle_community)
        else -> optionNote(kind, x.scene, s(kind))?.shown()
    }

    fun choose(kind: ExportKind, open: Boolean) {
        if (silent(kind)) x.explain(NoSound) else { x.ui.kind = kind; if (open) x.ui.page = kind }
    }

    fun back() { if (x.ui.phase is Phase.Done) x.ui.phase = Phase.Idle; x.ui.page = null }

    fun customized() {
        x.ui.customizing = false
        val shown = app.settings.exportMenu.filter { it.second }.map { it.first }
        if (x.ui.kind !in shown) x.ui.kind = shown.first()
    }

    fun resolution(kind: ExportKind): String = resolutionLabel(s(kind).shortSide)

    fun resolutions(kind: ExportKind): List<ExportOption> {
        val s = s(kind)
        val list = when (kind) { ExportKind.Video -> resolutionChoices(s, x.check); ExportKind.Gif -> GifResolutions.map { Choice(it) }; else -> VideoResolutions.map { Choice(it) } }
        return list.map { c ->
            val on = c.value.shortSide == s.shortSide
            ExportOption(c.value.label, on, c.enabled || c.risky, c.risky) { c.tap(on, x.askRisk, x.explain) { x.ui.kind = kind; put(kind, s(kind).copy(shortSide = c.value.shortSide)) } }
        }
    }

    fun size(kind: ExportKind): String = exportSize(x.scene, s(kind).shortSide, even = kind == ExportKind.Video).let { (w, h) -> "${w}x$h" }

    fun containers() = s(ExportKind.Video).let { s -> options(containerChoices(s, x.check), s.container, { it.label }) { put(ExportKind.Video, withContainer(s, it, x.check)) } }

    fun codecs() = s(ExportKind.Video).let { s -> options(codecChoices(s, x.check), s.codec, { it.shortName }) { put(ExportKind.Video, s.copy(codec = it)) } }

    fun canClear(): Boolean = s(ExportKind.Video).let { canBeClear(it.container, it.codec) }

    fun clear(on: Boolean) = put(ExportKind.Video, s(ExportKind.Video).copy(transparent = on))

    fun rates(kind: ExportKind): List<Int> = when (kind) {
        ExportKind.Gif -> GifFrameRates
        else -> VideoFrameRates + x.scene.fps + s(kind).fps
    }.distinct().sorted()

    fun rate(kind: ExportKind, index: Int) { rates(kind).getOrNull(index)?.let { put(kind, s(kind).copy(fps = it)) } }

    fun methods(kind: ExportKind) = s(kind).let { s ->
        options(FrameInterpolation.entries.map { if (it == FrameInterpolation.Ai) Tier.choice(it, Feature.AiSmooth) else Choice(it) }, s.interpolation, { text(it.label) }) { put(kind, s.copy(interpolation = it)) }
    }

    fun levels(kind: ExportKind) = s(kind).let { s -> options(levelChoices(s), s.interpolationLevel, { text(it.label) }) { put(kind, s.copy(interpolationLevel = it)) } }

    fun smooths(kind: ExportKind): Boolean = s(kind).interpolation != FrameInterpolation.Off

    val smoothNote: String? get() = smooth.value?.text

    fun blurs(kind: ExportKind) = s(kind).let { s -> options(MotionBlur.entries.map { Choice(it) }, s.motionBlur, { text(it.label) }) { put(kind, s.copy(motionBlur = it)) } }

    fun rateText(): String {
        val s = s(ExportKind.Video)
        val (w, h) = exportSize(x.scene, s.shortSide, even = true)
        return "%.1f Mbps".format(Locale.ROOT, videoBitrate(w, h, s, DeviceCapabilities.of(context).report.value?.bitrates(s, w, h)) / 1e6)
    }

    fun sole(): String? = soleVideo(x.scene)

    @Throws(Exception::class)
    suspend fun source(uri: String): Int = fromSwift { soleBitrate(context, uri) ?: 0 }

    fun sources(source: Int): List<ExportOption> = s(ExportKind.Video).let { s ->
        options(listOf(Choice(false), Choice(true, if (source == 0) txt(R.string.compress_unreadable) else null)), s.bitrate > 0, { text(if (it) R.string.export_same_as_source else R.string.compress_level_custom) }) { same ->
            put(ExportKind.Video, s.copy(bitrate = if (same) source else 0))
        }
    }

    fun quality(value: Float) { put(ExportKind.Video, s(ExportKind.Video).copy(quality = value, bitrate = 0)) }

    fun audioLine(): String = audioSummary(s(ExportKind.Video).audio).shown()

    fun audioHelp(): String = if (x.hasAudio) audioHint(s(ExportKind.Video)).shown() else text(R.string.export_audio_hint_silent)

    private fun fits(kind: ExportKind): (ExportSettings) -> Boolean = { x.bitrateFits(it, kind == ExportKind.Audio) }

    private fun audio(kind: ExportKind, next: ExportSettings) = put(kind, fitBitrate(next, fits(kind)))

    private fun audio(kind: ExportKind, change: (AudioSettings) -> AudioSettings) = s(kind).let { audio(kind, it.copy(audio = change(it.audio))) }

    fun audioCodecs() = s(ExportKind.Video).let { s -> options(audioCodecChoices(s.container, x.hasEncoder), s.audio.codec, { it.label }) { codec -> audio(ExportKind.Video) { it.copy(codec = codec) } } }

    fun audioFormats(): List<List<ExportOption>> = s(ExportKind.Audio).let { s ->
        audioFormatChoices(x.hasEncoder).chunked(3).map { row -> options(row, s.audioFormat, { text(it.label) }) { audio(ExportKind.Audio, s.copy(audioFormat = it)) } }
    }

    fun audioLossy(kind: ExportKind): Boolean = s(kind).let { if (kind == ExportKind.Audio) !it.audioFormat.lossless else it.audio.codec != AudioCodec.Pcm }

    fun audioBitrates(kind: ExportKind): List<ExportOption> = s(kind).let { s ->
        val name: Any = if (kind == ExportKind.Audio) txt(s.audioFormat.label) else s.audio.codec.label
        options(bitrateChoices(s.audioFormat.takeIf { kind == ExportKind.Audio }) { kbps -> txt(R.string.export_support_audio_settings, name).takeIf { !fits(kind)(s.copy(audio = s.audio.copy(bitrateKbps = kbps))) } },
            s.audio.bitrateKbps, { "$it" }) { kbps -> audio(kind) { it.copy(bitrateKbps = kbps) } }
    }

    fun audioRates(kind: ExportKind): List<ExportOption> = s(kind).let { s ->
        val fixed: Any? = if (kind == ExportKind.Audio) txt(s.audioFormat.label).takeIf { s.audioFormat == AudioFormat.Ogg } else AudioCodec.Opus.label.takeIf { s.audio.codec == AudioCodec.Opus }
        options(sampleRateChoices(fixed), if (kind == ExportKind.Audio) audioRate(s) else s.audio.effectiveRate, { khz(it) }) { rate -> audio(kind) { it.copy(sampleRate = rate) } }
    }

    fun audioChannels(kind: ExportKind): List<ExportOption> = options(listOf(Choice(2), Choice(1)), s(kind).audio.channels, { channelsLabel(it).shown() }) { n -> audio(kind) { it.copy(channels = n) } }

    fun even(kind: ExportKind, on: Boolean) = s(kind).let { put(kind, it.copy(audio = it.audio.copy(even = on))) }

    fun images(kind: ExportKind): List<List<ExportOption>> = s(kind).let { s ->
        ImageKind.entries.map { Choice(it, imageProblem(it, android.os.Build.VERSION.SDK_INT)) }.chunked(3).map { row -> options(row, s.image, { text(it.label) }) { put(kind, s.copy(image = it)) } }
    }

    val qualities: List<Int> get() = ImageQualities

    fun imageQuality(kind: ExportKind, index: Int) { ImageQualities.getOrNull(index)?.let { put(kind, s(kind).copy(imageQuality = it)) } }

    fun backgrounds(kind: ExportKind) = s(kind).let { s ->
        options(listOf(Choice(BackgroundWhite), Choice(BackgroundBlack)), s.background, { text(if (it == BackgroundWhite) R.string.export_white else R.string.export_black) }) { put(kind, s.copy(background = it)) }
    }

    val slow: Boolean get() = x.support is Support.SlowSoftwareOnly

    fun dismissWarning() { x.ui.acknowledged = x.warning }

    fun answerRisk(go: Boolean) {
        val risk = x.ui.risk
        x.ui.risk = null
        if (go) risk?.proceed?.invoke()
    }

    fun shareResult(done: Phase.Done) = shareExport(context, done.result)

    fun runs(kind: ExportKind): Boolean = kind in BackgroundKinds

    fun left(run: Phase.Running): String = run.clock.secondsLeft()?.let { leftClock(it) ?: text(R.string.export_less_than_minute) } ?: ""

    fun problem(done: Phase.Done): String? = done.result.verification?.takeUnless { it.ok }?.let { verificationLine(it, still = done.kind == ExportKind.Frame || done.kind == ExportKind.FrameAs).shown() }

    fun unchecked(done: Phase.Done): Boolean = done.result.verification?.let { it.ok && it.unchecked } == true

    fun community(on: Boolean) {
        val scene = x.scene
        if (!on) x.ui.community = null
        else if (x.ui.community == null) x.ui.community = CommunityDetails(scene.title.trim().take(80), creator = app.settings.communityCreator, thumbMs = scene.totalTime / 2)
    }

    private fun edit(change: (CommunityDetails) -> CommunityDetails) { x.ui.community?.let { x.ui.community = change(it) } }

    fun title(text: String) = edit { it.copy(title = text) }
    fun about(text: String) = edit { it.copy(description = text) }
    fun creator(text: String) { app.settings.communityCreator = text; edit { it.copy(creator = text) } }
    fun confirmed(on: Boolean) = edit { it.copy(confirmed = on) }
    fun guidelines(on: Boolean) = edit { it.copy(guidelinesConfirmed = on) }
    fun tags(): List<String> = (SuggestedTags + x.ui.community?.tags.orEmpty()).distinct()
    fun tag(tag: String) = edit { c -> c.copy(tags = if (tag in c.tags) c.tags - tag else (c.tags + tag).take(8)) }
    fun thumbnail(timeMs: Int, square: ThumbSquare) = edit { it.copy(thumbMs = timeMs).withSquare(square, x.scene.width, x.scene.height) }
    fun square(): ThumbSquare? = x.ui.community?.square(x.scene.width, x.scene.height)

    fun addTag(custom: String): Boolean {
        val tag = custom.trim()
        val tags = x.ui.community?.tags ?: return false
        if (tag.isEmpty() || tag in tags) return true
        if (tags.size >= 8) return false
        edit { it.copy(tags = tags + tag) }
        return true
    }

    @Throws(Exception::class)
    suspend fun bundleBytes(scene: Scene, effects: Boolean): Long = fromSwift(Dispatchers.IO) { scene.communityBytes(MediaAccess.forApp(context)) + if (effects) AddedEffectStore(context.filesDir).bundleBytes(scene) else 0L }
    fun bytesText(bytes: Long): String = communitySizeText(bytes)
    fun tooBig(bytes: Long): Boolean = bytes > CommunityLimitBytes
    fun effectCount(scene: Scene): Int = scene.addedEffectUses().size

    fun placeholders(): List<ExportOption> {
        val share = share ?: return emptyList()
        val choice = share.choice
        return listOfNotNull(
            if (share.preset.ownLook) ExportOption(text(if (share.preset.layer?.kind == "text") R.string.preset_placeholder_text else R.string.preset_placeholder_shape), choice == PresetPlaceholder.Own, true, false) { share.onChoice(PresetPlaceholder.Own) } else null,
            ExportOption(text(R.string.preset_placeholder_random), choice is PresetPlaceholder.Picture, true, false) { if (choice !is PresetPlaceholder.Picture) share.onChoice(PresetPlaceholder.Picture(share.preset.pictureIndex)) },
            ExportOption(text(R.string.preset_placeholder_choose), choice is PresetPlaceholder.Media, true, false) { pickPlaceholder(share) },
        )
    }

    private fun pickPlaceholder(share: PresetShare) = IosPick.media(0, false) { uris ->
        val uri = uris.firstOrNull() ?: return@media
        scope.launch {
            val media = mediaDeclaration(context, uri)
            if (media != null) share.onChoice(PresetPlaceholder.Media(media)) else Toast.makeText(context, context.getString(R.string.library_err_unsupported_type), Toast.LENGTH_SHORT).show()
        }
    }

    val randomPlaceholder: Boolean get() = share?.choice is PresetPlaceholder.Picture

    fun shuffle() {
        val share = share ?: return
        (share.choice as? PresetPlaceholder.Picture)?.let { share.onChoice(it.copy(index = (it.index + kotlin.random.Random.nextInt(1, PresetPictures.size)) % PresetPictures.size)) }
    }

    @Throws(Exception::class)
    suspend fun presetStill(scene: Scene): UIImage? = fromSwift {
        try {
            withContext(Dispatchers.IO) { renderPresetPicture(app.engine, scene)?.let { decodeCommunityThumb(it)?.picture() } }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    }

    @Throws(Exception::class)
    suspend fun still(scene: Scene, time: Int): UIImage? = fromSwift {
        val long = maxOf(scene.width, scene.height, 1)
        val file = java.io.File(context.cacheDir, "export-preview-${System.nanoTime()}.png")
        try {
            val made = try {
                app.engine.stillPng(scene, time, (900 * scene.width / long).coerceAtLeast(1), (900 * scene.height / long).coerceAtLeast(1), file)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            return@fromSwift if (made) withContext(Dispatchers.IO) { android.graphics.BitmapFactory.decodeFile(file.path)?.picture() } else null
        } finally { file.delete() }
    }

    fun lossy(kind: ExportKind): Boolean = kind != ExportKind.Gif && s(kind).image.lossy
    fun flat(kind: ExportKind): Boolean = kind == ExportKind.Gif || !s(kind).image.alpha
    fun format(kind: ExportKind?): Boolean = kind in FormatKinds
    fun whole(): String = "${x.scene.width}x${x.scene.height}"
    fun heat(): String? = exportHeatText(x.heat)?.shown()
    fun rules(): app.absentmotion.ui.home.WhatsNew = communityGuidelines(context, currentLanguage(context).tag)
    fun risks(ask: app.absentmotion.RiskAsk): String = (ask.risks.map { it.reason.shown() }.distinct() + text(R.string.unlock_text)).joinToString("\n\n")

    @Throws(Exception::class)
    suspend fun smoothSpeed(): String? = fromSwift {
        val caps = DeviceCapabilities.of(context)
        caps.load()
        caps.report.value?.let { text(R.string.export_phone_speed, text(phoneSpeed(it))) }
    }
}

class SquarePad(density: Float, private val width: Int, private val height: Int, private val square: () -> ThumbSquare, change: ((ThumbSquare) -> Unit)?) : Pad(density) {
    private val handles = change != null

    init { if (change != null) pointer.listen { squareGestures({ SquareView(this@SquarePad.width, this@SquarePad.height, size.width.toFloat(), size.height.toFloat()) }, square, change) } }

    override fun draw(scope: DrawScope) = with(scope) { drawSquare(SquareView(this@SquarePad.width, this@SquarePad.height, size.width, size.height), square(), handles) }
}

class ThumbnailHost(host: ExportHost, private val scene: Scene, startMs: Int, start: ThumbSquare) {
    private val scope = screenScope()
    private val engine = host.engine
    val state = thumbnailState(android.content.Desk.context, scene, engine, startMs)
    var square by mutableStateOf(start)
    var picture by mutableStateOf<UIImage?>(null)
        private set
    private var shownMs by mutableIntStateOf(-1)
    val ready: Boolean get() = shownMs == state.timeMs
    val clock: String get() = TimelineMath.timecode(state.frame, scene.fps)

    fun start() { scope.launch { pickerStills(scene, engine, { state.timeMs }, { picture = it.picture() }) { shownMs = it } } }
    fun stop() = scope.cancel()
}

@Throws(Exception::class)
suspend fun resultPath(uri: Uri): String? = fromSwift { if (IosGallery.owns(uri)) withContext(Dispatchers.IO) { IosGallery.fileOf(uri)?.path } else uri.path }

@Throws(Exception::class)
suspend fun resultPicture(uri: Uri): UIImage? = fromSwift(Dispatchers.IO) { runCatching { app.absentmotion.media.decodePicture(android.content.Desk.context.contentResolver, uri, 2048)?.picture() }.getOrNull() }

@Throws(Exception::class)
suspend fun resultName(uri: Uri): String = fromSwift(Dispatchers.IO) {
    runCatching { android.content.Desk.context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
} ?: uri.lastPathSegment ?: ""
