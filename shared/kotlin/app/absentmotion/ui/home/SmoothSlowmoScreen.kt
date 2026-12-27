package app.absentmotion.ui.home

import app.absentmotion.ui.editor.panels.textScale
import androidx.compose.foundation.layout.heightIn
import android.net.Uri
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import app.absentmotion.ui.AppDialog
import kotlinx.coroutines.Job
import kotlin.math.roundToInt
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.ai.AiDevice
import app.absentmotion.ai.AiMedia
import app.absentmotion.ai.AiModel
import app.absentmotion.ai.AiSmooth
import app.absentmotion.ai.ClipSmooth
import app.absentmotion.ai.MAX_MATTE_SECONDS
import app.absentmotion.ai.MAX_SMOOTH_FRAMES
import app.absentmotion.ai.SlowmoFps
import app.absentmotion.ai.SlowmoModel
import app.absentmotion.ai.SlowmoOptions
import app.absentmotion.ai.SlowmoPlan
import app.absentmotion.ai.SlowmoSpeeds
import app.absentmotion.ai.aiEstimate
import app.absentmotion.ai.slowmoPlan
import app.absentmotion.engine.EngineThread
import app.absentmotion.export.ExportKind
import app.absentmotion.export.MotionBlur
import app.absentmotion.export.formatBytes
import app.absentmotion.export.holdingVideo
import app.absentmotion.library.openableUri
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.XmlNode
import app.absentmotion.model.fpsText
import app.absentmotion.platform.ExportMediaPreview
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.PlatformFeatures
import app.absentmotion.platform.rememberLauncherForActivityResult
import app.absentmotion.tools.Compressed
import app.absentmotion.tools.TrimRange
import app.absentmotion.tools.clock
import app.absentmotion.tools.clockWhole
import app.absentmotion.tools.compressFolder
import app.absentmotion.tools.fullRange
import app.absentmotion.tools.outputName
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.animatedColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToLong

internal data class SlowmoSource(
    val uri: String,
    val media: MediaDeclaration,
    val fromMs: Int,
    val spanMs: Int,
    val name: String,
    val layerId: Long? = null,
    val defaultFps: Int = 60,
)

internal fun speedTag(speed: Float): String {
    val raw = String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.')
    return "${raw}x"
}

@Composable
internal fun SmoothSlowmoScreen(
    start: SlowmoSource? = null,
    engine: EngineThread? = null,
    onApply: (suspend (AiMedia, SlowmoOptions) -> Unit)? = null,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val work = rememberToolWork()
    val pick = rememberVideoPick(null) { work.cancel(); work.reset() }
    val picked = pick.picked
    val source = picked?.source
    val initialFps = remember(start) {
        if (start == null) 60 else SlowmoFps.firstOrNull { it >= start.defaultFps } ?: 60
    }
    var options by remember(start) { mutableStateOf(SlowmoOptions(fps = initialFps, model = SlowmoModel.first(context))) }
    var needsModel by remember { mutableStateOf(!options.model.installed(context)) }
    var range by remember(picked) { mutableStateOf(fullRange(source?.durationUs ?: 0)) }
    var generated by remember { mutableStateOf<AiMedia?>(null) }
    var applied by remember { mutableStateOf(false) }
    var applying by remember { mutableStateOf(false) }
    var showAfter by remember { mutableStateOf(true) }
    val modelRevision = AiModel.revision
    val savePicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        val current = work.step as? ToolStep.Done
        if (uri != null && current != null) work.saveTo(current, uri)
    }

    DisposableEffect(Unit) {
        onDispose {
            if (!applied && onApply != null) generated?.file?.delete()
        }
    }

    val upright = onApply == null
    val activeUri = start?.uri ?: picked?.uri?.toString()
    val beforeUri = remember(activeUri) { activeUri?.let { Uri.parse(openableUri(it)) } }
    val activeWidth = start?.media?.width ?: source?.width ?: 0
    val activeHeight = start?.media?.height ?: source?.height ?: 0
    val activeOrientation = start?.media?.orientation ?: picked?.rotation ?: 0
    val activeFromMs = start?.fromMs ?: (range.startUs / 1000L).toInt()
    val activeSpanMs = start?.spanMs ?: (range.lengthUs / 1000L).toInt()
    val beforeWindow = activeFromMs..(activeFromMs + activeSpanMs)
    val plan = remember(activeWidth, activeHeight, activeOrientation, activeFromMs, activeSpanMs, options, upright) {
        slowmoPlan(activeWidth, activeHeight, activeOrientation, activeFromMs, activeSpanMs, options, upright)
    }
    val tooLong = plan != null && (plan.outputSeconds > MAX_MATTE_SECONDS || plan.frames > MAX_SMOOTH_FRAMES)
    val missingBytes = remember(options.model, modelRevision) {
        if (options.model.installed(context)) 0L else options.model.bytes
    }
    var estimateText by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(options, plan) {
        estimateText = null
        if (plan == null || tooLong || !options.model.ai) return@LaunchedEffect
        val phone = AiDevice.phone(context)
        val gmac = AiSmooth.gmac(options.model.level, plan.frames.toDouble(), plan.width, plan.height, app.absentmotion.ai.aiRam(context))
        val model = options.model.aiModel
        estimateText = aiEstimate(phone, gmac, AiDevice.measured(model, phone.usesGpu)).text
        AiDevice.benchmark(context, model)?.let { rate -> estimateText = aiEstimate(phone, gmac, rate).text }
    }

    val summary = plan?.let {
        stringResource(
            R.string.smooth_slowmo_summary,
            clock((it.sourceSeconds * 1_000_000.0).roundToLong()),
            clock((it.outputSeconds * 1_000_000.0).roundToLong()),
            it.fps, it.width, it.height,
        )
    }
    val downloadNote = if (missingBytes > 0) stringResource(R.string.ai_download_once, formatBytes(missingBytes)) else null
    val hint = when {
        activeUri == null -> stringResource(R.string.tools_choose_first)
        plan != null && plan.outputSeconds > MAX_MATTE_SECONDS -> stringResource(R.string.ai_clip_too_long, (MAX_MATTE_SECONDS / 60).toString())
        tooLong -> stringResource(R.string.smooth_too_many_frames, MAX_SMOOTH_FRAMES.toString())
        else -> listOfNotNull(summary, downloadNote ?: estimateText).joinToString("\n")
    }
    val sideNote = if (downloadNote != null && !tooLong) estimateText.orEmpty() else ""
    val done = work.step as? ToolStep.Done
    LaunchedEffect(done) { if (done != null) showAfter = true }

    fun generate() {
        val uri = activeUri ?: return
        val currentPlan = plan ?: return
        if (tooLong) return
        val chosen = options
        val declaration = start?.media ?: MediaDeclaration(XmlNode("media", linkedMapOf(
            "uri" to uri,
            "width" to "$activeWidth",
            "height" to "$activeHeight",
            "orientation" to "$activeOrientation",
            "duration" to "${source?.durationUs ?: 0L}",
            "fps" to fpsText(source?.fps ?: 30f),
        )))
        val previous = generated
        if (!applied && onApply != null) previous?.file?.delete()
        generated = null
        applied = false
        work.start { report ->
            val runBlock: suspend () -> Compressed = {
                withContext(Dispatchers.IO) {
                    if (!chosen.model.installed(context)) {
                        withContext(Dispatchers.Main) { work.download = 0 }
                        AiSmooth.download(context, chosen.model.level) { fraction ->
                            scope.launch { work.download = (fraction * 100).toInt().coerceIn(0, 100) }
                        }
                        withContext(Dispatchers.Main) { work.download = null }
                    }
                    val output = ClipSmooth.slowmo(context, engine, uri, declaration, activeFromMs, activeSpanMs, chosen, upright) { fraction, _ ->
                        withContext(Dispatchers.Main) { report(fraction) }
                    }
                    if (onApply != null) {
                        generated = output
                        Compressed(output.file, "video/mp4", true)
                    } else {
                        try {
                            val folder = compressFolder(context).apply { mkdirs() }
                            val tag = "slowmo-${speedTag(chosen.speed)}-${chosen.fps}fps"
                            val target = File(folder, picked?.let { outputName(it, "mp4", tag) } ?: "smooth-slowmo.mp4")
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

    val startLabel = stringResource(if (missingBytes > 0) R.string.ai_download_and_start else R.string.smooth_slowmo_start)
    val canStart = activeUri != null && plan != null && !tooLong && !applying
    val back = { if (work.running) work.cancel() else if (!applying) onClose() }

    ToolSheet(
        stringResource(R.string.smooth_slowmo),
        back,
        bottom = {
            if (onApply == null) {
                ToolBar(
                    work, hint, tooLong,
                    done?.let { stringResource(R.string.smooth_slowmo_done_facts, formatBytes(it.bytes), clockWhole(((plan?.outputSeconds ?: 0.0) * 1_000_000.0).roundToLong()), options.fps) }.orEmpty(),
                    R.string.smooth_slowmo_running, startLabel, HomeIcons.Slowmo, canStart,
                    onSave = if (PlatformFeatures.desktop) { result -> savePicker.launch(result.result.file.name) } else null,
                    onStart = ::generate,
                )
            } else {
                EditorSlowmoBar(
                    work, hint, tooLong, startLabel, canStart, applying,
                    doneText = done?.let { stringResource(R.string.smooth_slowmo_done_facts, formatBytes(it.bytes), clockWhole(((plan?.outputSeconds ?: 0.0) * 1_000_000.0).roundToLong()), options.fps) }.orEmpty(),
                    onStart = ::generate,
                    onApply = {
                        val ready = generated ?: return@EditorSlowmoBar
                        if (applying) return@EditorSlowmoBar
                        applying = true
                        scope.launch {
                            try {
                                onApply(ready, options)
                                applied = true
                                onClose()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                app.absentmotion.platform.Toast.makeText(context, app.absentmotion.i18n.failureText(context.getString(R.string.ai_unable_to_process), e), app.absentmotion.platform.Toast.LENGTH_LONG).show()
                            } finally {
                                applying = false
                            }
                        }
                    },
                    onAgain = {
                        if (!applied) generated?.file?.delete()
                        generated = null
                        work.reset()
                    },
                )
            }
        },
        side = {
            SectionTitle(stringResource(R.string.smooth_slowmo_speed))
            Chips(SlowmoSpeeds.map(::speedTag), SlowmoSpeeds.indexOf(options.speed), !work.running) { i ->
                work.change { options = options.copy(speed = SlowmoSpeeds[i]) }
            }
            Label(stringResource(R.string.smooth_slowmo_fps))
            Chips(SlowmoFps.map { "${it}fps" }, SlowmoFps.indexOf(options.fps), !work.running) { i ->
                work.change { options = options.copy(fps = SlowmoFps[i]) }
            }
            FoldedChoices(stringResource(R.string.smooth_slowmo_model), stringResource(options.model.title)) { close ->
                for (model in SlowmoModel.entries) {
                    val installed = remember(model, modelRevision) { model.installed(context) }
                    val baseAbout = stringResource(model.about)
                    val about = if (installed) baseAbout else "${baseAbout.trimEnd('.')} · ${formatBytes(model.bytes)}"
                    ChoiceRow(stringResource(model.title), about, options.model == model, !work.running) {
                        work.change { options = options.copy(model = model) }
                        close()
                    }
                }
            }
            Label(stringResource(R.string.export_motion_blur))
            Chips(MotionBlur.entries.map { stringResource(it.label) }, MotionBlur.entries.indexOf(options.blur), !work.running) { i ->
                work.change { options = options.copy(blur = MotionBlur.entries[i]) }
            }
            if (sideNote.isNotEmpty()) {
                Text(sideNote, Modifier.padding(top = 12.dp), color = if (tooLong) Am.Accent else Am.HomeDim, fontSize = 14.sp, lineHeight = 19.sp)
            }
            Spacer(Modifier.height(24.dp))
        },
    ) {
        Spacer(Modifier.height(20.dp))
        if (start == null) {
            PickCard(picked, pick.problem != null, !work.running, R.string.smooth_slowmo_pick, pick.problem ?: R.string.compress_unreadable) { pick.launch() }
        }
        if (done != null && beforeUri != null) {
            SmoothSlowmoCompare(
                beforeUri = beforeUri,
                beforeWindow = beforeWindow,
                afterUri = Uri.fromFile(done.result.file),
                showAfter = showAfter,
                onSelect = { showAfter = it },
                options = options,
                plan = plan,
            )
        } else if (start != null && beforeUri != null) {
            SectionTitle(start.name)
            Box(Modifier.fillMaxWidth().height(240.dp).clip(RoundedCornerShape(12.dp)).background(Am.Scrim)) {
                key(beforeUri, beforeWindow) { ExportMediaPreview(ExportKind.Video, listOf(beforeUri), window = beforeWindow) }
                Text(
                    stringResource(R.string.ai_compare_before),
                    Modifier.align(Alignment.TopStart).padding(10.dp).clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 10.dp, vertical = 4.dp),
                    color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (start == null && picked != null && source != null) {
            SectionTitle(stringResource(R.string.tools_part))
            RangePicker(picked.uri, source.durationUs, range, null, false, MAX_MATTE_SECONDS * 1_000_000L, !work.running) { next: TrimRange ->
                work.change { range = next }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
    if (needsModel) SlowmoModelGate(onCancel = onClose) { model -> options = options.copy(model = model); needsModel = false }
}

@Composable
private fun SlowmoModelGate(onCancel: () -> Unit, onReady: (SlowmoModel) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<SlowmoModel?>(null) }
    var fraction by remember { mutableFloatStateOf(0f) }
    var failed by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun get(model: SlowmoModel) {
        if (!model.ai) return onReady(model)
        picked = model
        failed = null
        fraction = 0f
        job = scope.launch {
            try {
                AiSmooth.download(context, model.level) { fraction = it.coerceIn(0f, 1f) }
                onReady(model)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = e.message ?: context.getString(R.string.ai_model_download_failed)
            }
        }
    }
    fun stop() { job?.cancel(); onCancel() }
    val model = picked
    if (model == null) AppDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.smooth_slowmo_get_title), color = Am.Navy) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.smooth_slowmo_get_choice, stringResource(R.string.smooth_slowmo)), color = Am.HomeInk)
                ModelChoice(SlowmoModel.Fast, R.string.smooth_slowmo_get_standard) { get(SlowmoModel.Fast) }
                ModelChoice(SlowmoModel.Best, R.string.smooth_slowmo_get_pro) { get(SlowmoModel.Best) }
                ModelChoice(SlowmoModel.Quick, SlowmoModel.Quick.about) { get(SlowmoModel.Quick) }
            }
        },
        confirmButton = { DialogPill(stringResource(R.string.cancel), primary = false, onClick = onCancel) },
        containerColor = Am.Card,
    ) else AppDialog(
        onDismissRequest = ::stop,
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.smooth_slowmo_downloading, stringResource(model.title)), color = Am.Navy) },
        text = {
            val shown by animateFloatAsState(fraction, tween(160, easing = FastOutSlowInEasing), label = "modelDownload")
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val problem = failed
                if (problem != null) Text(problem, color = Am.Accent, fontSize = 14.sp, lineHeight = 19.sp)
                else {
                    LinearProgressIndicator(
                        progress = { shown }, Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                        color = Am.Accent, trackColor = Am.HomeLine, strokeCap = StrokeCap.Round, gapSize = 0.dp, drawStopIndicator = {},
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val total = model.bytes
                        Text(stringResource(R.string.update_progress, formatBytes((total * shown).toLong()), formatBytes(total)), Modifier.weight(1f), color = Am.HomeMid, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${(shown * 100f).roundToInt().coerceIn(0, 100)}%", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Am.Navy, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        },
        confirmButton = {
            if (failed != null) DialogPill(stringResource(R.string.aibrowser_retry)) { get(model) }
            else DialogPill(stringResource(R.string.cancel), primary = false, onClick = ::stop)
        },
        dismissButton = if (failed != null) { { DialogPill(stringResource(R.string.cancel), primary = false, onClick = ::stop) } } else null,
        containerColor = Am.Card,
    )
}

@Composable
private fun ModelChoice(model: SlowmoModel, about: Int, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).border(1.5.dp, Am.HomeLine, shape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(model.title), Modifier.weight(1f), color = Am.Navy, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (model.ai) Text(formatBytes(model.bytes), Modifier.padding(start = 8.dp), color = Am.HomeMid, fontSize = 13.sp)
        }
        Text(stringResource(about), Modifier.padding(top = 2.dp), color = Am.HomeDim, fontSize = 13.sp, lineHeight = 17.sp)
    }
}

@Composable
private fun SmoothSlowmoCompare(
    beforeUri: Uri,
    beforeWindow: IntRange,
    afterUri: Uri,
    showAfter: Boolean,
    onSelect: (Boolean) -> Unit,
    options: SlowmoOptions,
    plan: SlowmoPlan?,
) {
    SectionTitle(stringResource(R.string.ai_compare))
    Box(Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(12.dp)).background(Am.Scrim)) {
        val currentUri = if (showAfter) afterUri else beforeUri
        key(showAfter, currentUri) { ExportMediaPreview(ExportKind.Video, listOf(currentUri), window = beforeWindow.takeUnless { showAfter }) }
        val badge = if (showAfter) {
            val fps = plan?.fps ?: options.fps
            "${stringResource(R.string.ai_compare_after)} · ${speedTag(options.speed)} · ${fps}fps"
        } else {
            stringResource(R.string.ai_compare_before)
        }
        Text(
            badge,
            Modifier.align(Alignment.TopStart).padding(10.dp).clip(RoundedCornerShape(50))
                .background(if (showAfter) Am.Accent.copy(alpha = 0.92f) else Color.Black.copy(alpha = 0.65f))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            color = if (showAfter) Am.OnAccent else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CompareToggleButton(
            label = stringResource(R.string.ai_compare_before),
            selected = !showAfter,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(false) },
        )
        CompareToggleButton(
            label = stringResource(R.string.ai_compare_after),
            selected = showAfter,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(true) },
        )
    }
    Text(
        stringResource(R.string.smooth_slowmo_compare_hint),
        Modifier.padding(top = 8.dp),
        color = Am.HomeDim,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    )
}

@Composable
private fun CompareToggleButton(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val bg = animatedColor(if (selected) Am.Accent else Am.Card)
    val borderColor = animatedColor(if (selected) Am.Accent else Am.HomeLine)
    val fg = animatedColor(if (selected) Am.OnAccent else Am.Navy)
    Box(
        modifier.height(46.dp).clip(shape).background(bg).border(1.5.dp, borderColor, shape)
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun EditorSlowmoBar(
    work: ToolWork,
    hint: String,
    warn: Boolean,
    startLabel: String,
    canStart: Boolean,
    applying: Boolean,
    doneText: String,
    onStart: () -> Unit,
    onApply: () -> Unit,
    onAgain: () -> Unit,
) {
    val step = work.step
    val view = LocalView.current
    app.absentmotion.ui.theme.ThemeFade.Hold(work.running)
    DisposableEffect(work.running) {
        view.keepScreenOn = work.running
        onDispose { view.keepScreenOn = false }
    }
    Column(Modifier.fillMaxWidth().background(Am.Card).padding(16.dp)) {
        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp * textScale), contentAlignment = Alignment.CenterStart) {
            when (step) {
                is ToolStep.Running -> ToolProgress(work, stringResource(R.string.smooth_slowmo_running, step.percent), step.percent)
                is ToolStep.Done -> BarText(doneText, Am.Navy)
                is ToolStep.Failed -> BarText(stringResource(R.string.tools_failed, step.message), Am.Accent)
                ToolStep.Ready -> BarText(hint, if (warn) Am.Accent else Am.Navy)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            when (step) {
                is ToolStep.Running -> BigButton(stringResource(R.string.cancel), Modifier.weight(1f), primary = false) { work.cancel() }
                is ToolStep.Done -> {
                    BigButton(stringResource(R.string.smooth_slowmo_again), Modifier.weight(1f).fillMaxHeight(), primary = false, enabled = !applying, onClick = onAgain)
                    BigButton(stringResource(R.string.smooth_slowmo_apply), Modifier.weight(1f).fillMaxHeight(), HomeIcons.Slowmo, enabled = !applying, onClick = onApply)
                }
                is ToolStep.Failed -> {
                    var reporting by remember { mutableStateOf(false) }
                    if (reporting) ReportDialog(stringResource(R.string.tools_failed, step.message)) { reporting = false }
                    BigButton(startLabel, Modifier.weight(1f), HomeIcons.Slowmo, enabled = canStart, onClick = onStart)
                    BigButton(stringResource(R.string.report_button), Modifier.weight(1f), primary = false) { reporting = true }
                }
                ToolStep.Ready -> BigButton(startLabel, Modifier.weight(1f), HomeIcons.Slowmo, enabled = canStart, onClick = onStart)
            }
        }
    }
}
