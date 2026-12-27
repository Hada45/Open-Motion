package app.absentmotion.ai

import androidx.annotation.StringRes
import app.absentmotion.Feature
import app.absentmotion.R
import app.absentmotion.Risk
import app.absentmotion.RiskAsk
import app.absentmotion.Tier
import app.absentmotion.Unlock
import app.absentmotion.export.SmoothLevel
import app.absentmotion.i18n.AppText
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.txt
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.extractedAudio
import app.absentmotion.export.FrameInterpolation
import app.absentmotion.export.Smoothing
import app.absentmotion.export.holdingVideo
import app.absentmotion.library.CrashLogs
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.XmlNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.sqrt

enum class AiAction(@StringRes val title: Int) {
    Background(R.string.ai_remove_background), Noise(R.string.ai_reduce_noise), Video(R.string.ai_remove_background_video), Smooth(R.string.smooth_slowmo),
    Enhance(R.string.ai_enhance), Reverse(R.string.speed_reverse), Remove(R.string.ai_remove_object), Split(R.string.split_layers_title), Stems(R.string.split_sound_title), Depth(R.string.depth_title),
    Fix(R.string.cutout_fix);

    val offered: Boolean get() = when (this) {
        Noise -> true
        Enhance -> true
        Remove -> true
        Split -> true
        Stems -> true
        Depth -> true
        Smooth -> true
        Video -> BackgroundRemoval.AVAILABLE
        Background -> BackgroundRemoval.AVAILABLE
        Reverse, Fix -> false
    }

    val sound: Boolean get() = this == Noise || this == Stems

    val aliases: List<String> get() = when (this) {
        Smooth -> listOf("twixtor", "slowmo", "slow mo", "slow motion", "rife", "optical flow")
        Stems -> listOf("vocals", "instrumental", "stems", "karaoke", "acapella")
        Depth -> listOf("depthmap", "heatmap", "parallax", "2d to 3d")
        else -> emptyList()
    }

    fun unavailable(layer: Layer?): UiText? = when (this) {
        Background -> when {
            layer?.mediaFill?.video != false -> txt(R.string.ai_select_image_layer)
            layer.aiBuried(AiKind.Background) -> txt(R.string.ai_undo_newer_first)
            else -> null
        }
        Noise -> if (layer?.kind == "audio") null else txt(R.string.ai_select_audio_layer)
        Split -> if (layer?.mediaFill?.video != false) txt(R.string.ai_select_image_layer) else null
        Stems -> if (layer?.kind == "audio" || layer?.extractedAudio(0) != null) null else txt(R.string.ai_select_audio_layer)
        Depth -> if (layer?.mediaFill == null) txt(R.string.ai_select_media_layer) else null
        Enhance -> when {
            layer?.mediaFill == null -> txt(R.string.ai_select_media_layer)
            layer.aiBuried(AiKind.Enhance) -> txt(R.string.ai_undo_newer_first)
            else -> null
        }
        Remove -> when {
            layer?.mediaFill == null -> txt(R.string.ai_select_media_layer)
            layer.aiBuried(AiKind.Remove) -> txt(R.string.ai_undo_newer_first)
            else -> null
        }
        Smooth -> videoReason(layer, AiKind.Smooth)
        Reverse -> videoReason(layer, null) ?: layer?.aiMarks.orEmpty().let { marks ->
            if (marks.any { it.kind == AiKind.Smooth || it.kind == AiKind.Enhance }) txt(R.string.speed_reverse_remove_ai)
            else if (marks.any { it.kind == AiKind.Remove }) txt(R.string.speed_reverse_remove_object) else null
        }
        Video -> videoReason(layer, null) ?: if (layer?.shape.isNullOrEmpty()) txt(R.string.ai_select_video_layer) else null
        Fix -> null
    }

    private fun videoReason(layer: Layer?, kind: AiKind?): UiText? = when {
        layer?.mediaFill?.video != true -> txt(R.string.ai_select_video_layer)
        kind != null && layer.aiBuried(kind) -> txt(R.string.ai_undo_newer_first)
        else -> null
    }
}

internal data class AiMedia(val file: File, val declaration: MediaDeclaration)
internal typealias AiProgress = suspend (Float, String) -> Unit

class AiTools(private val context: Context, private val state: EditorState, private val scope: CoroutineScope) {
    var running by mutableStateOf<AiAction?>(null)
        private set
    var last by mutableStateOf<AiAction?>(null)
        private set
    var progress by mutableStateOf(0f)
        private set
    var message by mutableStateOf("")
        private set
    var retry by mutableStateOf<AiAction?>(null)
        private set
    var videoSetup by mutableStateOf<Layer?>(null)
    var noiseSetup by mutableStateOf<Layer?>(null)
    var stemsSetup by mutableStateOf<Layer?>(null)
    var depthSetup by mutableStateOf<Layer?>(null)
    var depthLook by mutableStateOf(DepthLook.Gray)
    var noiseSource by mutableStateOf(NoiseSource.Voice)
    var noiseAmount by mutableIntStateOf(100)
    var noiseFast by mutableStateOf(false)
    var smoothSetup by mutableStateOf<Layer?>(null)
    var smoothing by mutableStateOf(Smoothing(FrameInterpolation.Flow))
    var videoSide by mutableIntStateOf(MatteSides[1])
    var enhanceSetup by mutableStateOf<Layer?>(null)
    var enhance by mutableStateOf(EnhanceOptions())
    var cutoutSetup by mutableStateOf<Layer?>(null)
    var cutoutQuality by mutableStateOf(CutoutQuality.Standard)
    var removeSetup by mutableStateOf<Layer?>(null)
    var removeQuality by mutableStateOf(RemoveQuality.Strong)
    internal var removal by mutableStateOf(RemoveSelection())
    internal var subject by mutableStateOf<List<Tap>>(emptyList())
    internal var edge by mutableStateOf(MatteEdge())
    private var fixing: Pair<FixWork, () -> Unit>? = null
    private var job: Job? = null
    private val unlock = Unlock()
    var risk by mutableStateOf<RiskAsk?>(null)

    fun ask(risk: Risk?, go: () -> Unit) {
        if (risk == null) go() else this.risk = RiskAsk(listOf(risk)) { unlock.confirm(listOf(risk, struggle)); go() }
    }

    private val struggle = Risk(AiVerdict.Cannot, txt(R.string.ai_phone_cannot))

    private fun risks(action: AiAction, confirmed: Boolean, struggles: Boolean): List<Risk> = listOfNotNull(
        Tier.risk(Feature.AiEnhance).takeIf { action == AiAction.Enhance },
        Tier.risk(Feature.AiSmooth).takeIf { confirmed && action == AiAction.Smooth && smoothing.method == FrameInterpolation.Ai },
        Tier.risk(Feature.FlowHigh).takeIf { confirmed && action == AiAction.Smooth && smoothing.method == FrameInterpolation.Flow && smoothing.level == SmoothLevel.High },
        Tier.risk(Feature.BestCutout).takeIf { confirmed && action == AiAction.Background && cutoutSetup != null && BestCutout.offered && cutoutQuality == CutoutQuality.Best },
        struggle.takeIf { struggles },
    )

    private suspend fun <T> holdingPreview(action: AiAction, block: suspend () -> T): T =
        if (action.sound || action == AiAction.Background) block() else holdingVideo(state.engine::holdVideo, state.engine::releaseVideo, block)

    private suspend fun fetched(model: AiModel, report: AiProgress) {
        if (model.installed(context)) return
        report(0f, AppText.get(R.string.ai_downloading_model))
        model.download(context) { fraction -> progress = fraction.coerceIn(0f, 1f) }
    }

    fun cancel() { job?.cancel(); message = AppText.get(R.string.ai_cancelling) }
    fun dismiss() { message = ""; retry = null }

    fun askSmooth() {
        if (running != null) return
        val layer = state.selected
        AiAction.Smooth.unavailable(layer)?.let { message = AppText.get(it); return }
        dismiss()
        state.playing = false
        if (risks(AiAction.Smooth, true, false).isNotEmpty()) smoothing = smoothing.copy(method = FrameInterpolation.Flow, level = SmoothLevel.Medium)
        smoothSetup = layer
    }

    fun fixCutout(id: Long) {
        cutoutSetup = null
        state.fixCutout(id)
    }

    internal fun fix(work: FixWork, done: () -> Unit) {
        fixing = work to done
        apply(AiAction.Fix)
    }

    fun apply(action: AiAction, confirmed: Boolean = false, target: Long? = null, struggles: Boolean = false) {
        if (running != null) return
        val layer = (target ?: fixing?.first?.target?.holder?.id?.takeIf { action == AiAction.Fix } ?: state.selectedId)?.let(state.scene::layer)
        action.unavailable(layer)?.let { message = AppText.get(it); return }
        layer ?: return
        val risks = risks(action, confirmed, struggles)
        unlock.pending(risks).takeIf { it.isNotEmpty() }?.let { open ->
            risk = RiskAsk(open) { unlock.confirm(open + struggle); apply(action, confirmed, target, struggles) }
            return
        }
        if (action == AiAction.Reverse && layer.reverseMark != null) {
            dismiss()
            state.playing = false
            state.edit { it.unreversed(layer.id) }
            return
        }
        if (action == AiAction.Video && !confirmed) {
            if (retry != action) subject = emptyList()
            dismiss()
            videoSetup = layer
            return
        }
        if (action == AiAction.Noise && !confirmed) {
            dismiss()
            noiseSetup = layer
            return
        }
        if (action == AiAction.Stems && !confirmed) {
            dismiss()
            stemsSetup = layer
            return
        }
        if (action == AiAction.Depth && !confirmed) {
            dismiss()
            depthSetup = layer
            return
        }
        if (action == AiAction.Smooth && !confirmed) {
            if (retry == action) return askSmooth()
            dismiss()
            state.playing = false
            state.effectBrowserOpen = false
            state.smoothSlowmoLayer = layer.id
            return
        }
        if (action == AiAction.Split) {
            dismiss()
            state.splitLayer = layer.id
            return
        }
        if (action == AiAction.Enhance && !confirmed) {
            dismiss()
            enhance = EnhanceOptions(max = !layer.mediaFill!!.video && app.absentmotion.platform.PlatformFeatures.desktop)
            enhanceSetup = layer
            return
        }
        if (action == AiAction.Remove && !confirmed) {
            if (retry != action) removal = RemoveSelection()
            dismiss()
            removeQuality = RemoveQuality.Strong
            removeSetup = layer
            return
        }
        if (action == AiAction.Background && !confirmed) {
            if (retry != action) Cutout.parse(layer.backgroundMark?.node?.get("option")).let { subject = it.keep; edge = it.edge }
            dismiss()
            cutoutQuality = if (AiModel.Cutout.installed(context)) CutoutQuality.Best else CutoutQuality.Standard
            cutoutSetup = layer
            return
        }
        if (action == AiAction.Background && cutoutSetup != null && BestCutout.offered) CutoutChoice.of(context).choose(cutoutQuality)
        val quality = if (BestCutout.offered && cutoutSetup != null) cutoutQuality else if (BestCutout.kept) CutoutChoice.of(context).quality(true) else CutoutQuality.Standard
        unlock.spend()
        cutoutSetup = null
        videoSetup = null
        noiseSetup = null
        stemsSetup = null
        depthSetup = null
        smoothSetup = null
        enhanceSetup = null
        removeSetup = null
        state.playing = false
        running = action; last = action; progress = 0f; message = AppText.get(R.string.ai_preparing); retry = null
        job = scope.launch {
            var result: AiMedia? = null
            var second: AiMedia? = null
            var committed = false
            var fallback: Int? = null
            try { CrashLogs.during("running AI ${action.name.lowercase()}") { Tier.unlocking(risks.mapNotNull { it.key as? Feature }) { holdingPreview(action) {
                val report: AiProgress = { fraction, text ->
                    withContext(Dispatchers.Main) { progress = fraction.coerceIn(0f, 1f); message = text }
                }
                if (action == AiAction.Enhance) {
                    val options = enhance.forPlatform(layer.mediaFill?.video == false, app.absentmotion.platform.PlatformFeatures.desktop)
                    val media = checkNotNull(state.scene.media(layer.mediaFill!!.uri)) { AppText.get(R.string.ai_video_missing) }
                    for (model in options.models) if (!model.installed(context)) {
                        report(0f, AppText.get(R.string.ai_downloading_model))
                        model.download(context) { fraction -> progress = fraction.coerceIn(0f, 1f) }
                    }
                    val image = !layer.mediaFill!!.video
                    val output = withContext(Dispatchers.IO) {
                        (if (image) AiEnhance.image(context, layer.mediaFill!!.uri, media, options, report) else AiEnhance.run(context, layer, media, options, report)).also { result = it }
                    }
                    ensureActive()
                    check(state.scene.layer(layer.id) == layer) { AppText.get(R.string.ai_layer_changed) }
                    state.edit { scene ->
                        scene.update(layer.id) {
                            val attribute = if (image) "fillImage" else "fillVideo"
                            it.copy(node = it.node.with(attribute, output.declaration.uri))
                                .withAiMark(AiKind.Enhance, it.node[attribute], output.declaration.uri, options.xml, media, extra = if (image) mapOf("attribute" to attribute) else emptyMap())
                        }.withMedia(output.declaration)
                    }
                    if (image) {
                        val prior = layer.aiMarks.firstOrNull { it.kind == AiKind.Enhance }
                        state.enhanceCompare = app.absentmotion.ui.editor.effects.CompareImages(prior?.original ?: media.uri, output.declaration.uri,
                            prior?.media?.orientation ?: media.orientation, output.declaration.orientation)
                    }
                } else if (action == AiAction.Remove) {
                    val image = !layer.mediaFill!!.video
                    val media = checkNotNull(state.scene.media(layer.mediaFill!!.uri)) { AppText.get(R.string.ai_video_missing) }
                    val quality = removeQuality
                    val selection = removal
                    check(!selection.empty) { AppText.get(R.string.remove_nothing) }
                    if (!quality.model.installed(context)) {
                        report(0f, AppText.get(R.string.ai_downloading_model))
                        quality.model.download(context) { fraction -> progress = fraction.coerceIn(0f, 1f) }
                    }
                    val limit = strongSide(aiRam(context), app.absentmotion.platform.PlatformFeatures.desktop)
                    val output = withContext(Dispatchers.IO) {
                        (if (image) ObjectRemoval.picture(context, layer.mediaFill!!.uri, media, selection, quality, limit, report)
                            else ObjectRemoval.video(context, layer, media, selection, quality, limit, report)).also { result = it }
                    }
                    ensureActive()
                    check(state.scene.layer(layer.id) == layer) { AppText.get(R.string.ai_layer_changed) }
                    state.edit { scene ->
                        scene.update(layer.id) {
                            val attribute = if (image) "fillImage" else "fillVideo"
                            it.copy(node = it.node.with(attribute, output.declaration.uri))
                                .withAiMark(AiKind.Remove, it.node[attribute], output.declaration.uri, quality.name.lowercase(), media, extra = if (image) mapOf("attribute" to attribute) else emptyMap())
                        }.withMedia(output.declaration)
                    }
                } else if (action == AiAction.Stems) {
                    fetched(AiModel.SoundSplit, report)
                    val source = layer.node["src"] ?: layer.mediaFill!!.uri
                    val (voice, rest) = withContext(Dispatchers.IO) { SoundSplit.run(context, source, report).also { result = it.first; second = it.second } }
                    ensureActive()
                    check(state.scene.layer(layer.id) == layer) { AppText.get(R.string.ai_layer_changed) }
                    val next = checkNotNull(state.scene.withSplitSound(layer, voice, rest, AppText.get(R.string.split_sound_voice), AppText.get(R.string.split_sound_rest))) { AppText.get(R.string.ai_unable_to_process) }
                    state.edit { next }
                    state.revealCount++
                } else if (action == AiAction.Depth) {
                    fetched(AiModel.Depth, report)
                    val media = checkNotNull(state.scene.media(layer.mediaFill!!.uri)) { AppText.get(R.string.ai_video_missing) }
                    val look = depthLook
                    val output = withContext(Dispatchers.IO) { DepthMap.run(context, layer, media, look == DepthLook.Move, report).also { result = it } }
                    ensureActive()
                    check(state.scene.layer(layer.id) == layer) { AppText.get(R.string.ai_layer_changed) }
                    val (next, shown) = checkNotNull(state.scene.withDepth(layer, output.declaration, look, AppText.get(R.string.depth_title), AppText.get(R.string.depth_move))) { AppText.get(R.string.ai_unable_to_process) }
                    state.edit { next }
                    state.selectedId = shown
                } else if (action == AiAction.Video) {
                    val media = checkNotNull(state.scene.media(layer.mediaFill!!.uri)) { AppText.get(R.string.ai_video_missing) }
                    val keep = subject
                    val matte = withContext(Dispatchers.IO) { VideoBackground.run(context, layer, media, videoSide, keep, report).also { result = it.media } }
                    ensureActive()
                    check(state.scene.layer(layer.id) == layer) { AppText.get(R.string.ai_layer_changed) }
                    val groupId = Layer.newId()
                    val next = checkNotNull(state.scene.withVideoMatte(layer, matte.media.declaration, matte.frameWidth, matte.frameHeight, Layer.newId(), groupId)) { AppText.get(R.string.ai_cannot_mask) }
                    state.edit { next.update(groupId) { it.withAiMark(AiKind.Video, null, null) } }
                    state.selectedId = groupId
                } else if (action == AiAction.Smooth) {
                    val previous = layer.aiMarks.firstOrNull { it.kind == AiKind.Smooth }
                    val base = layer.smoothSource(previous)
                    val source = base.mediaFill!!.uri
                    val media = checkNotNull(previous?.media ?: state.scene.media(source)) { AppText.get(R.string.ai_video_missing) }
                    val chosen = smoothing
                    if (chosen.method == FrameInterpolation.Ai && !AiSmooth.installed(context, chosen.level)) {
                        report(0f, AppText.get(R.string.ai_downloading_model))
                        AiSmooth.download(context, chosen.level) { fraction -> progress = fraction.coerceIn(0f, 1f) }
                    }
                    val fps = state.scene.fps
                    val facts = smoothPlan(base, media, fps, chosen)?.let { smoothFacts(base, it, fps) }.orEmpty()
                    val output = withContext(Dispatchers.IO) {
                        ClipSmooth.run(context, state.engine, base, media, fps, chosen, report).also { result = it }
                    }
                    ensureActive()
                    check(state.scene.layer(layer.id) == layer) { AppText.get(R.string.ai_layer_changed) }
                    state.edit { scene ->
                        scene.update(layer.id) { (if (previous?.slowmo == true) base else it).withSmoothed(output.declaration.uri, source, chosen.option, media, base, facts) }.withMedia(output.declaration)
                    }
                } else if (action == AiAction.Reverse) {
                    val media = checkNotNull(state.scene.media(layer.mediaFill!!.uri)) { AppText.get(R.string.ai_video_missing) }
                    val output = withContext(Dispatchers.IO) { ClipReverse.run(context, layer, media, report).also { result = it.media } }
                    ensureActive()
                    check(state.scene.layer(layer.id) == layer) { AppText.get(R.string.ai_layer_changed) }
                    state.edit { scene ->
                        scene.update(layer.id) { it.reversedTo(output.media.declaration.uri, output.mirrorUs, media) }.withMedia(output.media.declaration)
                    }
                } else if (action == AiAction.Fix) {
                    val (work, done) = checkNotNull(fixing)
                    val target = work.target
                    check(layer == target.holder) { AppText.get(R.string.ai_layer_changed) }
                    val output = withContext(Dispatchers.IO) { work.write(report).also { result = it } }
                    val patches = withContext(Dispatchers.Default) { work.session.flat().patches() }
                    ensureActive()
                    check(state.scene.layer(layer.id) == layer) { AppText.get(R.string.ai_layer_changed) }
                    val media = state.scene.media(target.uri) ?: target.mark?.media
                    state.edit { scene ->
                        scene.fixing(target, output.declaration) { it.withFix(target.attribute, target.uri, output.declaration.uri, work.session.width, work.session.height, patches, media) }
                    }
                    done()
                } else {
                    val mark = layer.backgroundMark?.takeIf { action == AiAction.Background }
                    val source = if (action == AiAction.Noise) layer.node["src"]!! else mark?.original ?: layer.node["fillImage"]!!
                    val original = state.scene.media(source) ?: mark?.media
                    val cutout = Cutout(subject, edge)
                    val window = if (action == AiAction.Noise) layer.noiseWindow else NoiseWindow()
                    val fast = noiseFast
                    var note: Int? = null
                    withContext(Dispatchers.IO) {
                        result = when (action) {
                            AiAction.Background -> {
                                val limit = state.engine.maxPictureSize()
                                bestOrStandard(quality,
                                    install = {
                                        if (!AiModel.Cutout.installed(context)) report(0f, AppText.get(R.string.ai_downloading_model))
                                        BestCutout.install(context) { fraction -> progress = fraction.coerceIn(0f, 1f) }
                                    },
                                    best = { BestCutout.run(context, source, original, limit, cutout, report) },
                                    standard = {
                                        smallOrStandard(
                                            install = {
                                                if (!AiModel.CutoutSmall.installed(context)) report(0f, AppText.get(R.string.ai_downloading_model))
                                                BestCutout.installSmall(context) { fraction -> progress = fraction.coerceIn(0f, 1f) }
                                            },
                                            small = { BestCutout.runSmall(context, source, original, limit, cutout, report) },
                                            standard = { BackgroundRemoval.run(context, source, original, limit, cutout, report) },
                                        )
                                    },
                                ).also { note = it.note }.value
                            }
                            else -> {
                                val model = try {
                                    if (!AiModel.Noise.installed(context)) {
                                        report(0f, AppText.get(R.string.ai_downloading_model))
                                        AiModel.Noise.download(context) { fraction -> progress = fraction.coerceIn(0f, 1f) }
                                    }
                                    AiModel.Noise.verify(context)
                                    AiModel.Noise.file(context, AiModel.Noise.param!!)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    AiModel.Noise.file(context, NOISE_MODEL).takeIf { it.isFile } ?: run {
                                        note = R.string.ai_noise_fallback_download
                                        null
                                    }
                                }
                                NoiseReduction.run(context, source, noiseSource, noiseAmount / 100.0, model, fast, window, report)
                            }
                        }
                    }
                    ensureActive()
                    check(state.scene.layer(layer.id) == layer) { AppText.get(R.string.ai_layer_changed) }
                    val output = result!!
                    val kind = if (action == AiAction.Noise) AiKind.Noise else AiKind.Background
                    val used = noiseSource
                    state.edit { scene ->
                        scene.update(layer.id) { current ->
                            if (kind == AiKind.Noise) return@update current.withCleanedSound(output.declaration.uri, used.xml, original, window)
                            val base = if (kind == AiKind.Background && mark == null) current.withoutAiMark(kind) else current.withoutAiMark(AiKind.Fix)
                            base.copy(node = base.node.with(kind.attribute!!, output.declaration.uri))
                                .withAiMark(kind, base.node[kind.attribute], output.declaration.uri, if (kind == AiKind.Noise) used.xml else cutout.option, original)
                        }.withMedia(output.declaration)
                    }
                    fallback = note
                }
                committed = true
                message = fallback?.let { AppText.get(it) } ?: ""
                if (fallback == null && action != AiAction.Reverse && action != AiAction.Fix && state.panel != EditorPanel.Speed) {
                    state.panel = EditorPanel.Tools
                    state.effectBrowserOpen = false
                }
            } } } } catch (_: CancellationException) {
                message = AppText.get(R.string.ai_cancelled)
            } catch (e: ModelNotReady) {
                message = e.message ?: AppText.get(R.string.ai_model_not_ready_default); retry = action
            } catch (e: Exception) {
                message = app.absentmotion.i18n.failureText(AppText.get(R.string.ai_unable_to_process), e); retry = action
            } catch (_: OutOfMemoryError) {
                message = AppText.get(if (action == AiAction.Background) R.string.ai_out_of_memory_image else R.string.ai_out_of_memory_media); retry = action
            } catch (_: LinkageError) {
                message = AppText.get(when (action) {
                    AiAction.Noise -> R.string.ai_noise_unavailable
                    AiAction.Enhance, AiAction.Remove, AiAction.Stems, AiAction.Depth -> R.string.ai_runtime_unavailable
                    else -> R.string.ai_background_unavailable
                })
            } finally {
                if (!committed) { result?.file?.delete(); second?.file?.delete() }
                running = null
            }
        }
    }
}

internal const val MAX_MATTE_PIXELS = 16_000_000L

internal fun matteLimit(width: Int, height: Int, limit: Int, maxPixels: Long = MAX_MATTE_PIXELS): Int {
    val side = maxOf(width, height)
    val fit = (side * sqrt(maxPixels.toDouble() / (width.toLong() * height))).toLong()
    return minOf(limit.toLong(), fit).toInt().coerceAtLeast(1)
}

internal fun aiFile(context: Context, extension: String): File {
    val directory = File(checkNotNull(context.getExternalFilesDir(null)) { AppText.get(R.string.ai_storage_unavailable) }, "ai")
    check(directory.isDirectory || directory.mkdirs()) { AppText.get(R.string.ai_storage_cannot_create) }
    return File(directory, "${UUID.randomUUID()}.$extension")
}

internal fun aiMedia(context: Context, file: File, type: String, extra: Map<String, String>): AiMedia {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file).toString()
    return AiMedia(file, MediaDeclaration(XmlNode("media", linkedMapOf(
        "uri" to uri, "filename" to file.name, "title" to file.name, "type" to type,
        "size" to "${file.length()}", "infoUpdated" to "${System.currentTimeMillis()}",
    ) + extra)))
}
