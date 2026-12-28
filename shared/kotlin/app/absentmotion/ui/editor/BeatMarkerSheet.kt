package app.absentmotion.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.audio.AUDIO_FX_TAG
import app.absentmotion.audio.BeatAnalysis
import app.absentmotion.audio.BeatHit
import app.absentmotion.audio.soundUri
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.analyzeLayerBeats
import app.absentmotion.editor.applyBeatMarkers
import app.absentmotion.editor.beatFrame
import app.absentmotion.editor.clearClipBookmarks
import app.absentmotion.editor.isClipBeat
import app.absentmotion.model.Layer
import app.absentmotion.platform.BackHandler
import app.absentmotion.platform.Toast
import app.absentmotion.platform.wheel
import app.absentmotion.ui.adaptive.adaptiveWindowIsWide
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.ui.editor.panels.NativeOverlayLayer
import app.absentmotion.ui.editor.panels.PanelSwitch
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.rememberWindowFade
import app.absentmotion.ui.theme.scrimClose
import app.absentmotion.ui.theme.windowFade
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val BeatHitMatchMs = 60.0
private const val BeatMergeGapMs = 35.0
private const val BeatIntensitySteps = 5

@Composable
internal fun BeatSheetShell(onClose: () -> Unit, footer: @Composable ColumnScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    val centered = deskLayout || adaptiveWindowIsWide()
    val shape = if (centered) RoundedCornerShape(20.dp) else RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    val fade = rememberWindowFade(onClose)
    BackHandler(onBack = fade::close)
    NativeOverlayLayer {
        Box(
            Modifier
                .fillMaxSize()
                .windowFade(fade)
                .background(Color.Black.copy(alpha = 0.62f))
                .scrimClose(fade::close)
                .systemBarsPadding()
                .padding(if (centered) 20.dp else 0.dp),
            if (centered) Alignment.Center else Alignment.BottomCenter,
        ) {
            Column(
                Modifier
                    .then(if (centered) Modifier.widthIn(max = 460.dp) else Modifier)
                    .fillMaxWidth()
                    .clip(shape)
                    .background(Am.Panel)
                    .then(if (centered) Modifier.border(1.dp, Am.OnDark.copy(alpha = 0.09f), shape) else Modifier)
                    .clickable(interactionSource = null, indication = null) {}
                    .padding(horizontal = 18.dp, vertical = 16.dp),
            ) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), content = content)
                footer()
            }
        }
    }
}

@Composable
internal fun BeatSheetHeader(title: String, subtitle: String, status: String, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Am.OnDark, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(subtitle, color = Am.OnDarkDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (status.isNotEmpty()) {
                    Text(status, color = Am.Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
        Box(
            Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Am.Field)
                .clickable(onClick = onClose),
            Alignment.Center,
        ) {
            Icon(ChromeIcons.Close, stringResource(R.string.cancel), Modifier.size(16.dp), tint = Am.OnDarkDim)
        }
    }
}

@Composable
internal fun BeatWaveformPreview(
    analysis: BeatAnalysis?,
    hits: List<BeatHit>,
    error: String?,
    height: Dp = 68.dp,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(Am.Well)
            .border(1.dp, Am.OnDark.copy(alpha = 0.06f), shape),
        Alignment.Center,
    ) {
        when {
            error != null -> Text(error, color = Am.OnDarkDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            analysis == null -> Text(stringResource(R.string.beat_reading), color = Am.OnDarkDim, fontSize = 13.sp, maxLines = 1)
            else -> {
                Canvas(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) { drawBeatWaveform(analysis, hits) }
            }
        }
    }
}

internal fun DrawScope.drawBeatWaveform(analysis: BeatAnalysis, hits: List<BeatHit>) {
    val waveColor = Am.OnDarkDim.copy(alpha = 0.42f)
    val pinColor = Am.Accent
    val raw = analysis.waveform
    val w = size.width
    val h = size.height
    val midY = h * 0.54f
    if (raw.isNotEmpty() && w > 0f && h > 0f) {
        val barCount = min(160, raw.size)
        val step = w / barCount
        val barW = max(1.5f, step * 0.62f)
        val r = CornerRadius(barW * 0.5f, barW * 0.5f)
        for (i in 0 until barCount) {
            val from = (i.toLong() * raw.size / barCount).toInt()
            val to = max(from + 1, ((i + 1).toLong() * raw.size / barCount).toInt())
            var peak = 0f
            for (k in from until min(raw.size, to)) if (raw[k] > peak) peak = raw[k]
            val amp = (peak * h * 0.42f).coerceAtLeast(1.5f)
            val x = i * step + (step - barW) * 0.5f
            drawRoundRect(waveColor, Offset(x, midY - amp), Size(barW, amp * 2f), r)
        }
    }
    val duration = analysis.durationMs
    if (duration > 0.0 && hits.isNotEmpty()) {
        val lineW = 1.8.dp.toPx()
        val cap = 3.2.dp.toPx()
        for (hit in hits) {
            val x = ((hit.atMs / duration).toFloat().coerceIn(0f, 1f)) * w
            val alpha = (0.55f + 0.45f * hit.strength).coerceIn(0.45f, 1f)
            val c = pinColor.copy(alpha = alpha)
            drawLine(c, Offset(x, cap * 1.4f), Offset(x, h), strokeWidth = lineW)
            val head = Path().apply {
                moveTo(x, 0f)
                lineTo(x + cap, cap)
                lineTo(x, cap * 2f)
                lineTo(x - cap, cap)
                close()
            }
            drawPath(head, c)
        }
    }
}

@Composable
internal fun BeatSegmentedRow(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(shape)
            .background(Am.Field)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (i in labels.indices) {
            val active = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) Am.Accent else Color.Transparent)
                    .clickable { onSelect(i) },
                Alignment.Center,
            ) {
                Text(
                    labels[i],
                    color = if (active) Color.White else Am.OnDarkDim,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun BeatSliderRow(
    label: String,
    valueText: String,
    value: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var widthPx by remember { mutableIntStateOf(1) }
    val thumbPx = with(LocalDensity.current) { 9.dp.toPx() }
    fun along(x: Float) = ((x - thumbPx) / (widthPx - thumbPx * 2f).coerceAtLeast(1f)).coerceIn(0f, 1f)
    val clamped = value.coerceIn(0f, 1f)
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Am.OnDarkDim, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Text(valueText, color = Am.OnDark, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(30.dp)
                .onSizeChanged { widthPx = max(1, it.width) }
                .pointerInput(onChange) {
                    detectTapGestures { offset -> onChange(along(offset.x)) }
                }
                .pointerInput(onChange) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        onChange(along(change.position.x))
                    }
                },
            Alignment.CenterStart,
        ) {
            Canvas(Modifier.fillMaxSize()) { drawBeatSlider(clamped) }
        }
    }
}

internal fun DrawScope.drawBeatSlider(clamped: Float) {
    val trackBg = Am.Well
    val accent = Am.Accent
    val thumbColor = Am.Thumb
    val trackH = 5.dp.toPx()
    val cy = size.height * 0.5f
    val r = CornerRadius(trackH * 0.5f, trackH * 0.5f)
    val thumbR = 9.dp.toPx()
    val usable = (size.width - thumbR * 2f).coerceAtLeast(1f)
    val cx = thumbR + clamped * usable
    drawRoundRect(trackBg, Offset(0f, cy - trackH * 0.5f), Size(size.width, trackH), r)
    drawRoundRect(accent, Offset(0f, cy - trackH * 0.5f), Size(cx, trackH), r)
    drawCircle(thumbColor, thumbR, Offset(cx, cy))
}

internal fun beatAudioKey(layer: Layer): Any = listOf(
    layer.id,
    layer.soundUri,
    layer.startTime,
    layer.endTime,
    layer.node["inTime"],
    layer.node["outTime"],
    layer.node["speed"],
    layer.node["loop"],
    layer.node["loopIn"],
    layer.node["keepPitch"],
    layer.node["pitchMethod"],
    layer.node.children.filter { it.name == "speedMap" || it.name == AUDIO_FX_TAG || it.name == "ai" },
)

internal fun mergeBeatTimes(auto: List<Double>, deletedAuto: List<Double>, manual: List<Double>): List<Double> {
    val activeAuto = auto.filter { t ->
        deletedAuto.none { d -> abs(d - t) <= BeatMergeGapMs } && manual.none { m -> abs(m - t) <= BeatMergeGapMs }
    }
    val all = (activeAuto + manual).sorted()
    val out = ArrayList<Double>(all.size)
    for (t in all) {
        if (out.isEmpty() || t - out.last() > BeatMergeGapMs) out += t
    }
    return out
}

@Composable
private fun BeatTempoChip(label: String, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.4f)
            .height(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Am.Accent else Am.Field)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) Am.OnAccent else Am.OnDark,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun BeatIntensitySlider(
    step: Int,
    enabled: Boolean,
    onStep: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var widthPx by remember { mutableIntStateOf(1) }
    val thumbPx = with(LocalDensity.current) { 7.5.dp.toPx() }
    val latestOnStep by rememberUpdatedState(onStep)
    fun toStep(x: Float): Int {
        val usable = (widthPx - thumbPx * 2f).coerceAtLeast(1f)
        val frac = ((x - thumbPx) / usable).coerceIn(0f, 1f)
        return (frac * (BeatIntensitySteps - 1)).roundToInt().coerceIn(0, BeatIntensitySteps - 1)
    }
    Column(modifier.alpha(if (enabled) 1f else 0.4f)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(26.dp)
                .onSizeChanged { widthPx = max(1, it.width) }
                .pointerInput(Unit) {
                    detectTapGestures { offset -> latestOnStep(toStep(offset.x)) }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        latestOnStep(toStep(change.position.x))
                    }
                },
            Alignment.CenterStart,
        ) {
            Canvas(Modifier.fillMaxSize()) { drawBeatIntensity(step) }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.beat_intensity_light), color = Am.OnDarkDim, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Text(stringResource(R.string.beat_intensity_intense), color = Am.OnDarkDim, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

internal fun DrawScope.drawBeatIntensity(step: Int) {
    val inactiveColor = Am.Field
    val accentColor = Am.Accent
    val thumbColor = Am.Thumb
    val trackH = 2.6.dp.toPx()
    val cy = size.height * 0.5f
    val thumbR = 7.5.dp.toPx()
    val usable = (size.width - thumbR * 2f).coerceAtLeast(1f)
    val clamped = step.coerceIn(0, BeatIntensitySteps - 1)
    val cx = thumbR + (clamped.toFloat() / (BeatIntensitySteps - 1)) * usable
    drawLine(inactiveColor, Offset(thumbR, cy), Offset(size.width - thumbR, cy), strokeWidth = trackH, cap = StrokeCap.Round)
    drawLine(accentColor, Offset(thumbR, cy), Offset(cx, cy), strokeWidth = trackH, cap = StrokeCap.Round)
    val tickR = 2.5.dp.toPx()
    for (i in 0 until BeatIntensitySteps) {
        val tx = thumbR + (i.toFloat() / (BeatIntensitySteps - 1)) * usable
        drawCircle(if (i <= clamped) accentColor else inactiveColor, tickR, Offset(tx, cy))
    }
    drawCircle(thumbColor, thumbR, Offset(cx, cy))
}

@Composable
private fun BeatScrollingTimeline(
    analysis: BeatAnalysis?,
    progress: Float,
    beats: List<Double>,
    cursorMs: Double,
    clipLengthMs: Double,
    onBeat: Boolean,
    none: Boolean,
    error: String?,
    onScrub: (Double) -> Unit,
) {
    val density = LocalDensity.current
    val pxPerSec = with(density) { 96.dp.toPx() }
    val pxPerMs = pxPerSec / 1000.0
    var widthPx by remember { mutableIntStateOf(1) }
    val latestCursor by rememberUpdatedState(cursorMs)
    val latestBeats by rememberUpdatedState(beats)
    val latestOnScrub by rememberUpdatedState(onScrub)
    val latestClipLen by rememberUpdatedState(clipLengthMs)
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(104.dp)
            .clip(shape)
            .background(Am.Well)
            .border(1.dp, Am.OnDark.copy(alpha = 0.06f), shape)
            .onSizeChanged { widthPx = max(1, it.width) }
            .then(
                wheel { delta, _, _ ->
                    val dx = if (abs(delta.x) > abs(delta.y)) delta.x else delta.y
                    val next = (latestCursor + dx * 24.0 / pxPerMs).coerceIn(0.0, latestClipLen)
                    latestOnScrub(next)
                },
            )
            .pointerInput(pxPerMs) {
                detectTapGestures { offset ->
                    val centerX = widthPx * 0.5
                    val tappedMs = (latestCursor + (offset.x - centerX) / pxPerMs).coerceIn(0.0, latestClipLen)
                    val snapMs = 14.dp.toPx() / pxPerMs
                    val near = latestBeats.minByOrNull { abs(it - tappedMs) }?.takeIf { abs(it - tappedMs) <= snapMs }
                    latestOnScrub(near ?: tappedMs)
                }
            }
            .pointerInput(pxPerMs) {
                detectHorizontalDragGestures { change, dragAmount ->
                    change.consume()
                    val next = (latestCursor - dragAmount / pxPerMs).coerceIn(0.0, latestClipLen)
                    latestOnScrub(next)
                }
            },
        Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) { drawBeatTimeline(analysis, beats, cursorMs, clipLengthMs, onBeat, if (error == null) progress else 0f) }
        when {
            error != null -> Text(error, color = Am.OnDarkDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            analysis == null -> Text(stringResource(R.string.beat_reading), color = Am.OnDarkDim, fontSize = 13.sp, maxLines = 1)
            none -> Text(stringResource(R.string.beat_none), Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 9.dp), color = Am.OnDarkDim, fontSize = 13.sp, maxLines = 1)
        }
    }
}

internal fun DrawScope.drawBeatTimeline(analysis: BeatAnalysis?, beats: List<Double>, cursorMs: Double, clipLengthMs: Double, onBeat: Boolean, progress: Float) {
    val pxPerMs = 96.dp.toPx() / 1000.0
    val barFill = Am.AudioBar.copy(alpha = 0.28f)
    val barEdge = Am.AudioBar.copy(alpha = 0.55f)
    val waveFill = Am.AudioWave.copy(alpha = 0.82f)
    val markerColor = Am.Bookmark
    val headColor = if (onBeat) Am.Bookmark else Am.OnDark
    val outlineColor = Am.OnDark
    val railLine = Am.OnDark.copy(alpha = 0.06f)
    val w = size.width
    val h = size.height
    val centerX = w * 0.5f
    val stripTop = 12.dp.toPx()
    val stripH = 54.dp.toPx()
    val stripBottom = stripTop + stripH
    val midY = stripTop + stripH * 0.5f
    val dotY = stripBottom + 18.dp.toPx()
    val clipStartX = (centerX - cursorMs * pxPerMs).toFloat()
    val clipEndX = (centerX + (clipLengthMs - cursorMs) * pxPerMs).toFloat()
    val visLeft = clipStartX.coerceIn(0f, w)
    val visRight = clipEndX.coerceIn(0f, w)
    drawLine(railLine, Offset(0f, stripBottom), Offset(w, stripBottom), strokeWidth = 1.dp.toPx())
    if (visRight > visLeft) {
        val r = CornerRadius(6.dp.toPx(), 6.dp.toPx())
        drawRoundRect(barFill, Offset(visLeft, stripTop), Size(visRight - visLeft, stripH), r)
        drawRoundRect(barEdge, Offset(visLeft, stripTop), Size(visRight - visLeft, stripH), r, style = Stroke(width = 1.dp.toPx()))
    }
    val wave = analysis?.waveform
    val duration = analysis?.durationMs ?: 0.0
    if (wave != null && wave.isNotEmpty() && duration > 0.0 && visRight > visLeft) {
        val maxHalf = stripH * 0.42f
        val stepMs = duration / wave.size
        val barW = max(1.8.dp.toPx(), (stepMs * pxPerMs).toFloat() * 0.62f)
        val barR = CornerRadius(barW * 0.5f, barW * 0.5f)
        val startIdx = (((visLeft - clipStartX) / pxPerMs) / stepMs).toInt().coerceIn(0, wave.lastIndex)
        val endIdx = (((visRight - clipStartX) / pxPerMs) / stepMs + 1).toInt().coerceIn(startIdx, wave.lastIndex)
        for (i in startIdx..endIdx) {
            val x = (clipStartX + i * stepMs * pxPerMs).toFloat()
            if (x + barW < visLeft || x > visRight) continue
            val amp = (wave[i].coerceIn(0f, 1f) * maxHalf).coerceAtLeast(1.4.dp.toPx())
            drawRoundRect(waveFill, Offset(x, midY - amp), Size(barW, amp * 2f), barR)
        }
    }
    val markerR = 4.2.dp.toPx()
    val activeR = 5.6.dp.toPx()
    for (beatMs in beats) {
        val x = (centerX + (beatMs - cursorMs) * pxPerMs).toFloat()
        if (x < -activeR * 2 || x > w + activeR * 2) continue
        val focused = abs(beatMs - cursorMs) <= BeatHitMatchMs
        val r = if (focused) activeR else markerR
        val diamond = Path().apply {
            moveTo(x, dotY - r)
            lineTo(x + r, dotY)
            lineTo(x, dotY + r)
            lineTo(x - r, dotY)
            close()
        }
        drawPath(diamond, markerColor)
        if (focused) drawPath(diamond, outlineColor, style = Stroke(width = 1.4.dp.toPx()))
    }
    drawLine(
        headColor,
        Offset(centerX, 6.dp.toPx()),
        Offset(centerX, h - 6.dp.toPx()),
        strokeWidth = 1.8.dp.toPx(),
        cap = StrokeCap.Round,
    )
    if (analysis == null && progress > 0f) {
        val from = Offset(centerX - 60.dp.toPx(), midY + 32.dp.toPx())
        drawLine(Am.Field, from, from + Offset(120.dp.toPx(), 0f), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
        drawLine(Am.Accent, from, from + Offset(120.dp.toPx() * progress.coerceIn(0f, 1f), 0f), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
    }
}

@Composable
internal fun BeatMarkerSheet(state: EditorState, layer: Layer, onClose: () -> Unit) {
    val context = LocalContext.current
    val clipLengthMs = (layer.endTime - layer.startTime).coerceAtLeast(1).toDouble()
    val existingClipBeats = remember(layer.id, layer.startTime, layer.endTime) {
        state.scene.node.children.mapNotNull { c ->
            if (c.name != "bookmark" || c["beat"] != "1") return@mapNotNull null
            val t = c["t"]?.toIntOrNull() ?: return@mapNotNull null
            if (state.scene.isClipBeat(layer, t)) (t - layer.startTime).coerceAtLeast(0).toDouble() else null
        }.sorted()
    }
    var autoGenerate by remember(layer.id) { mutableStateOf(existingClipBeats.isEmpty()) }
    var intensity by remember(layer.id) { mutableIntStateOf(2) }
    var tempo by remember(layer.id) { mutableIntStateOf(0) }
    var shift by remember(layer.id) { mutableStateOf(false) }
    var levelSets by remember(layer.id) { mutableStateOf<List<List<Double>>?>(null) }
    var manualBeats by remember(layer.id) { mutableStateOf(existingClipBeats) }
    var deletedAuto by remember(layer.id) { mutableStateOf<List<Double>>(emptyList()) }
    var cursorMs by remember(layer.id) {
        mutableDoubleStateOf((state.timeMs - layer.startTime).toDouble().coerceIn(0.0, clipLengthMs))
    }
    var analysis by remember(layer.id) { mutableStateOf<BeatAnalysis?>(null) }
    var progress by remember(layer.id) { mutableFloatStateOf(0f) }
    var error by remember(layer.id) { mutableStateOf<String?>(null) }
    val noSoundText = stringResource(R.string.menu_beats_not_found)
    val audioKey = remember(layer.node) { beatAudioKey(layer) }
    LaunchedEffect(audioKey) {
        analysis = null
        progress = 0f
        error = null
        val result = runCatching { analyzeLayerBeats(context, state.scene, layer) { progress = it } }
        (result.exceptionOrNull() as? CancellationException)?.let { throw it }
        analysis = result.getOrNull()
        if (result.isFailure) error = noSoundText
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
    DisposableEffect(Unit) {
        onDispose { state.playing = false }
    }
    LaunchedEffect(analysis, tempo, shift) {
        val ready = analysis
        levelSets = if (ready == null) null else withContext(Dispatchers.Default) {
            ready.levels(tempo, shift).map { level -> level.map { it.atMs } }
        }
    }
    val autoBeats = remember(levelSets, autoGenerate, intensity) {
        if (!autoGenerate) emptyList() else levelSets?.getOrNull(intensity.coerceIn(0, BeatIntensitySteps - 1)).orEmpty()
    }
    val beats = remember(autoBeats, deletedAuto, manualBeats, clipLengthMs) {
        mergeBeatTimes(autoBeats, deletedAuto, manualBeats).filter { state.scene.beatFrame(layer, it) != null }
    }
    val focusedBeat = remember(beats, cursorMs) {
        beats.minByOrNull { abs(it - cursorMs) }?.takeIf { abs(it - cursorMs) <= BeatHitMatchMs }
    }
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
        val hit = focusedBeat
        if (hit != null) {
            val hadManual = manualBeats.any { abs(it - hit) <= BeatMergeGapMs }
            if (hadManual) manualBeats = manualBeats.filterNot { abs(it - hit) <= BeatMergeGapMs }
            if (autoBeats.any { abs(it - hit) <= BeatMergeGapMs }) deletedAuto = deletedAuto + hit
        } else {
            val at = cursorMs.coerceIn(0.0, clipLengthMs)
            deletedAuto = deletedAuto.filterNot { abs(it - at) <= BeatHitMatchMs }
            if (manualBeats.none { abs(it - at) <= BeatMergeGapMs }) {
                manualBeats = (manualBeats + at).sorted()
            }
        }
    }
    fun confirm(close: () -> Unit) {
        if (beats.isEmpty() && autoGenerate && levelSets == null && error == null) return
        state.playing = false
        val appContext = context.applicationContext
        if (beats.isEmpty()) {
            state.clearClipBookmarks(layer)
        } else {
            val finalHits = beats.map { BeatHit(it, 1f) }
            val count = state.applyBeatMarkers(layer, finalHits, replaceInClip = true)
            val msg = if (count == 0) appContext.getString(R.string.menu_no_new_beats)
            else appContext.resources.getQuantityString(R.plurals.menu_beats_marked, count, count.toString())
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
        close()
    }
    val centered = deskLayout || adaptiveWindowIsWide()
    val shape = if (centered) RoundedCornerShape(20.dp) else RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    val fade = rememberWindowFade {
        state.playing = false
        onClose()
    }
    BackHandler(onBack = fade::close)
    NativeOverlayLayer {
        Box(
            Modifier
                .fillMaxSize()
                .windowFade(fade)
                .background(Color.Black.copy(alpha = 0.62f))
                .scrimClose(fade::close)
                .systemBarsPadding()
                .padding(if (centered) 20.dp else 0.dp),
            if (centered) Alignment.Center else Alignment.BottomCenter,
        ) {
            Column(
                Modifier
                    .then(if (centered) Modifier.widthIn(max = 500.dp) else Modifier)
                    .fillMaxWidth()
                    .clip(shape)
                    .background(Am.Panel)
                    .then(if (centered) Modifier.border(1.dp, Am.OnDark.copy(alpha = 0.09f), shape) else Modifier)
                    .clickable(interactionSource = null, indication = null) {}
                    .padding(horizontal = 18.dp, vertical = 16.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            stringResource(R.string.beat_mode_beats),
                            color = Am.OnDark,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        val bpmText = analysis?.takeIf { it.bpm >= 40.0 }?.let {
                            stringResource(R.string.beat_bpm_count, it.bpm.roundToInt().toString(), beats.size.toString())
                        }
                        if (bpmText != null) {
                            Text(
                                bpmText,
                                color = Am.Accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Am.Field)
                            .clickable(onClick = fade::close),
                        Alignment.Center,
                    ) {
                        Icon(ChromeIcons.Close, stringResource(R.string.cancel), Modifier.size(16.dp), tint = Am.OnDarkDim)
                    }
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Am.Accent)
                            .clickable { confirm(fade::close) },
                        Alignment.Center,
                    ) {
                        Icon(PanelIcons.Check, stringResource(R.string.menu_mark_beats), Modifier.size(18.dp), tint = Am.OnAccent)
                    }
                }
                Spacer(Modifier.height(14.dp))
                BeatScrollingTimeline(
                    analysis = analysis,
                    progress = progress,
                    beats = beats,
                    cursorMs = cursorMs,
                    clipLengthMs = clipLengthMs,
                    onBeat = focusedBeat != null,
                    none = autoGenerate && beats.isEmpty() && levelSets?.all { it.isEmpty() } == true,
                    error = error,
                    onScrub = ::scrubTo,
                )
                Spacer(Modifier.height(14.dp))
                Box(Modifier.fillMaxWidth()) {
                    Box(
                        Modifier
                            .align(Alignment.CenterStart)
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (state.playing) Am.Accent.copy(alpha = 0.20f) else Am.Button)
                            .border(1.dp, if (state.playing) Am.Accent.copy(alpha = 0.50f) else Am.OnDark.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
                            .clickable(onClick = ::togglePlay),
                        Alignment.Center,
                    ) {
                        Icon(
                            if (state.playing) ChromeIcons.Pause else ChromeIcons.Play,
                            stringResource(if (state.playing) R.string.play_pause else R.string.play_play),
                            Modifier.size(17.dp),
                            tint = if (state.playing) Am.Accent else Am.OnDark,
                        )
                    }
                    val deleting = focusedBeat != null
                    val actionLabel = stringResource(if (deleting) R.string.beat_delete else R.string.beat_add)
                    val btnBg = if (deleting) Am.Warning.copy(alpha = 0.16f) else Am.Button
                    val btnBorder = if (deleting) Am.Warning.copy(alpha = 0.45f) else Am.OnDark.copy(alpha = 0.10f)
                    val textTint = if (deleting) Am.Warning else Am.OnDark
                    Row(
                        Modifier
                            .align(Alignment.Center)
                            .height(40.dp)
                            .widthIn(min = 152.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(btnBg)
                            .border(1.dp, btnBorder, RoundedCornerShape(12.dp))
                            .clickable(onClick = ::toggleBeatAtPlayhead)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    ) {
                        Canvas(Modifier.size(13.dp)) { drawBeatAction(deleting) }
                        Text(
                            actionLabel,
                            color = textTint,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Am.PanelInset)
                        .border(1.dp, Am.OnDark.copy(alpha = 0.06f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier.clickable(interactionSource = null, indication = null) {
                            autoGenerate = !autoGenerate
                        },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        PanelSwitch(autoGenerate) { next ->
                            autoGenerate = next
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.beat_auto_generate),
                            color = Am.OnDarkDim,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(16.dp))
                    Box(Modifier.width(1.dp).height(44.dp).background(Am.OnDark.copy(alpha = 0.10f)))
                    Spacer(Modifier.width(16.dp))
                    BeatIntensitySlider(
                        step = intensity,
                        enabled = autoGenerate,
                        onStep = { next ->
                            if (!autoGenerate) autoGenerate = true
                            intensity = next
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BeatTempoChip(stringResource(R.string.beat_tempo_half), tempo < 0, autoGenerate, Modifier.weight(1f)) {
                        tempo = if (tempo < 0) 0 else -1
                    }
                    BeatTempoChip(stringResource(R.string.beat_tempo_double), tempo > 0, autoGenerate, Modifier.weight(1f)) {
                        tempo = if (tempo > 0) 0 else 1
                    }
                    BeatTempoChip(stringResource(R.string.beat_shift), shift, autoGenerate, Modifier.weight(1f)) {
                        shift = !shift
                    }
                }
            }
        }
    }
}

internal fun DrawScope.drawBeatAction(deleting: Boolean) {
    val iconTint = if (deleting) Am.Warning else Am.Accent
    val strokeW = 2.dp.toPx()
    val cy = size.height * 0.5f
    val cx = size.width * 0.5f
    drawLine(iconTint, Offset(1.dp.toPx(), cy), Offset(size.width - 1.dp.toPx(), cy), strokeWidth = strokeW, cap = StrokeCap.Round)
    if (!deleting) {
        drawLine(iconTint, Offset(cx, 1.dp.toPx()), Offset(cx, size.height - 1.dp.toPx()), strokeWidth = strokeW, cap = StrokeCap.Round)
    }
}
