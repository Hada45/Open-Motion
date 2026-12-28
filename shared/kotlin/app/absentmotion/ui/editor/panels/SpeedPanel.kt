package app.absentmotion.ui.editor.panels

import app.absentmotion.audio.keepPitch
import app.absentmotion.audio.pitchMethod
import app.absentmotion.audio.pitchMethodValue
import app.absentmotion.ui.editor.DropOrRise
import app.absentmotion.ui.editor.MenuPopup
import app.absentmotion.ui.editor.MenuRow
import app.absentmotion.audio.soundUri
import app.absentmotion.platform.PlatformFeatures
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.ai.AiAction
import app.absentmotion.ai.AiKind
import app.absentmotion.ai.AiTools
import app.absentmotion.ai.aiMarks
import app.absentmotion.ai.reverseMark
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.freezeFrame
import app.absentmotion.editor.retimeVideo
import app.absentmotion.editor.reverseRemap
import app.absentmotion.editor.setRemapKeys
import app.absentmotion.editor.turnOffRemap
import app.absentmotion.editor.turnOnRemap
import app.absentmotion.editor.setVideoSpeed
import app.absentmotion.editor.stretchEndToPlayhead
import app.absentmotion.model.CurvePoint
import app.absentmotion.model.CURVE_GAP
import app.absentmotion.model.FASTEST_SPEED
import app.absentmotion.model.Layer
import app.absentmotion.model.Keyframe
import app.absentmotion.model.RemapRef
import app.absentmotion.model.RemapPreset
import app.absentmotion.model.VideoTiming
import app.absentmotion.model.XmlNode
import app.absentmotion.model.finiteFloat
import app.absentmotion.model.formatNumber
import app.absentmotion.model.keyframes
import app.absentmotion.model.keys
import app.absentmotion.model.remapMoved
import app.absentmotion.model.valueAt
import app.absentmotion.model.remapped
import app.absentmotion.model.SLOWEST_SPEED
import app.absentmotion.model.SpeedTicks
import app.absentmotion.model.SpeedRef
import app.absentmotion.model.videoTiming
import app.absentmotion.model.shapedByCurve
import app.absentmotion.model.speedKeyMs
import app.absentmotion.editor.KeyTarget
import app.absentmotion.model.layerSpeed
import app.absentmotion.model.mediaTimed
import app.absentmotion.model.rulerTick
import app.absentmotion.model.positionSpeed
import app.absentmotion.model.rulerPosition
import app.absentmotion.model.steppedSpeed
import app.absentmotion.platform.BackHandler
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.editor.deskSp
import app.absentmotion.ui.editor.effects.AiProgressDialog
import app.absentmotion.ui.editor.effects.AiSmoothDialog
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Swap
import app.absentmotion.ui.theme.animatedColor
import app.absentmotion.ui.theme.fadeBackground
import java.text.BreakIterator
import kotlin.math.roundToInt
import kotlin.math.abs
import androidx.compose.runtime.SideEffect
import app.absentmotion.ui.HoldName
import app.absentmotion.ui.home.HomeIcons
import app.absentmotion.ui.theme.Presence

@Composable
fun SpeedPanel(state: EditorState, layer: Layer, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ai = remember(state, context, scope) { AiTools(context.applicationContext, state, scope) }
    val video = layer.mediaFill?.video == true
    var tab by remember(layer.id) { mutableIntStateOf(if (layer.remapped && video) 2 else if (layer.shapedByCurve) 1 else 0) }
    var editing by remember(layer.id) { mutableStateOf<List<CurvePoint>?>(null) }
    val target = when {
        layer.remapped -> KeyTarget(RemapRef, "0.000000")
        layer.mediaTimed && tab == 0 && editing == null -> KeyTarget(SpeedRef, "1")
        else -> null
    }
    SideEffect { if (state.keyTarget != target) state.keyTarget = target }
    if (!layer.mediaTimed) {
        NormalSpeed(state, layer, ai, modifier)
        return
    }
    BackHandler(editing != null) { editing = null }
    Swap(editing != null, modifier, rise = 0.dp) {
        val base = editing
        if (base != null) SpeedCurveEditor(state, layer, ai, base, { editing = null }, Modifier.fillMaxSize())
        else Column(Modifier.fillMaxSize()) {
            val locked = layer.remapped && video
            if (locked && tab != 2) SideEffect { tab = 2 }
            Box(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                SpeedTabs(tab, if (video) 3 else 2, Modifier.align(Alignment.Center), locked) { tab = it }
                if (locked) SmoothButton(layer.aiMarks.any { it.kind == AiKind.Smooth }, ai.running == null, Modifier.align(Alignment.CenterEnd)) { ai.askSmooth() }
            }
            Swap(tab, Modifier.fillMaxWidth().weight(1f), rise = 0.dp) {
                when (tab) {
                    1 -> CurvePresets(state, layer, Modifier.fillMaxSize()) { editing = it }
                    2 -> RemapTime(state, layer, Modifier.fillMaxSize())
                    else -> NormalSpeed(state, layer, ai, Modifier.fillMaxSize())
                }
            }
        }
    }
    AiSmoothDialog(ai, state.scene)
    AiProgressDialog(ai)
}

@Composable
private fun SmoothButton(on: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val name = stringResource(R.string.smooth_clip)
    Box(modifier.padding(end = 4.dp).size(36.dp, 28.dp).alpha(if (enabled) 1f else 0.35f).clip(PanelShape).semantics { selected = on }
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick), Alignment.Center) {
        PanelIcon(HomeIcons.Slowmo, if (on) Am.Accent else Am.OnDark, size = 20.dp, description = name)
        HoldName(name)
    }
}

@Composable
private fun SpeedTabs(current: Int, count: Int, modifier: Modifier, locked: Boolean, choose: (Int) -> Unit) {
    Row(modifier.height(28.dp).clip(PanelShape).background(Am.Field)) {
        for (option in 0 until count) {
            val chosen = option == current
            val usable = !locked || option == 2
            Box(
                Modifier.width(92.dp).fillMaxHeight().alpha(if (usable) 1f else 0.35f).clip(PanelShape).fadeBackground(chosen, PanelDark)
                    .semantics { selected = chosen }.clickable(enabled = usable, role = Role.Tab) { choose(option) },
                Alignment.Center,
            ) {
                Text(stringResource(SpeedTabNames[option]), Modifier.padding(horizontal = 3.dp), color = animatedColor(if (chosen) Am.Accent else Am.OnDark),
                    maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(8.sp, 12.5.sp, 0.5.sp))
            }
        }
    }
}

private val SpeedTabNames = listOf(R.string.speed_normal, R.string.speed_curve, R.string.speed_remap)

@Composable
private fun RemapTime(state: EditorState, layer: Layer, modifier: Modifier) {
    if (!layer.remapped) {
        Column(modifier.padding(horizontal = 24.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            Text(stringResource(R.string.remap_about), Modifier.weight(1f, fill = false), color = Am.OnDarkDim, textAlign = TextAlign.Center, autoSize = TextAutoSize.StepBased(9.sp, 13.sp, 0.5.sp))
            RampChip(stringResource(R.string.remap_turn_on), true, modifier = Modifier.height(36.dp)) { state.turnOnRemap() }
        }
        return
    }
    val length = (layer.endTime - layer.startTime).coerceAtLeast(0)
    val local = (state.sampleMs - layer.startTime).coerceIn(0, length)
    val seconds = remember(layer.node, local) { (VideoTiming(layer).mediaMs(local.toDouble()) / 1000).toFloat() }
    val clip = ((layer.mediaFill?.let { state.scene.media(it.uri)?.duration } ?: 0L) / 1_000_000f).coerceAtLeast(0f)
    val longest = clip.coerceAtLeast(seconds)
    val label = stringResource(R.string.remap_clip_time)
    val remap = layer.node.child("timeRemap") ?: return
    val keys = remap.keyframes
    val top = maxOf(longest, keys.maxOfOrNull { it.v.finiteFloat() ?: 0f } ?: 0f, 0.1f)
    var picked by remember(layer.id) { mutableIntStateOf(-1) }
    val chosen = picked.takeIf { it in keys.indices }
    val playhead = (local.toFloat() / length).takeIf { length > 0 && state.sampleMs in layer.startTime..layer.endTime }
    fun scrub(u: Float) = state.scrubTo(layer, layer.startTime + (u * length).roundToInt())
    Column(modifier.padding(top = 6.dp), Arrangement.spacedBy(6.dp)) {
        RemapGraph(state, layer, remap, keys, top, length / 1000f, chosen, playhead, Modifier.padding(horizontal = 15.dp).fillMaxWidth().weight(1f),
            pick = { i, u -> picked = i ?: -1; scrub(u) }, scrub = ::scrub, move = { state.setRemapKeys(it, "remap-graph") }, drop = state::endGesture)
        Row(Modifier.padding(horizontal = 15.dp).fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            EffectRuler(seconds, 1f / state.scene.fps, 0f, longest, true, {}, { v -> state.setNumber(RemapRef, v.coerceIn(0f, longest), "remap") }, state::endGesture,
                Modifier.weight(1f).fillMaxHeight(), null, state.settings.vibration)
            Box(
                Modifier.padding(start = 8.dp).width(88.dp).height(40.dp).clip(PanelShape).background(Am.Field)
                    .typeOnDoubleTap(role = Role.Button) { state.askNumber(label, seconds, "s", 0f, longest) { state.setNumber(RemapRef, it); state.endGesture() } }
                    .padding(horizontal = 8.dp),
                Alignment.CenterEnd,
            ) { Text(formatFixed(seconds, 2) + "s", color = Am.OnDark, fontSize = 13.sp, maxLines = 1) }
        }
        Row(Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 15.dp), Arrangement.spacedBy(6.dp)) {
            if (chosen != null) RampChip(stringResource(R.string.speed_curve_delete_point), chosen in 1 until keys.lastIndex, modifier = Modifier.weight(1f), narrow = true) {
                picked = -1
                state.setRemapKeys(keys.filterIndexed { i, _ -> i != chosen })
            } else RampChip(stringResource(R.string.speed_curve_add_point), playhead != null && keys.none { abs(it.t - playhead) < CURVE_GAP }, modifier = Modifier.weight(1f), narrow = true) {
                if (playhead != null) {
                    val at = keys.indexOfFirst { it.t > playhead }.takeIf { it >= 0 } ?: keys.size
                    state.setRemapKeys(keys.take(at) + Keyframe(playhead, formatNumber(seconds), keys.getOrNull(at)?.e) + keys.drop(at))
                    picked = at
                }
            }
            for (preset in RemapPreset.entries) RemapPresetButton(preset) { picked = -1; state.setRemapKeys(preset.keys(clip.takeIf { it > 0f } ?: top)) }
            RampChip(stringResource(R.string.remap_reverse), true, modifier = Modifier.weight(1f), narrow = true) { state.reverseRemap() }
            RampChip(stringResource(R.string.remap_turn_off), true, modifier = Modifier.weight(1f), narrow = true) { state.turnOffRemap() }
        }
    }
}

@Composable
private fun RemapPresetButton(preset: RemapPreset, onClick: () -> Unit) {
    val name = stringResource(preset.label)
    Box(Modifier.width(36.dp).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(Am.Button)
        .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = name }, Alignment.Center) {
        Canvas(Modifier.size(20.dp)) { drawRemapPreset(preset.shape) }
        HoldName(name)
    }
}

internal fun DrawScope.drawRemapPreset(shape: List<Float>) {
    val k = size.width / 24
    val line = Path()
    shape.forEachIndexed { i, v ->
        val x = (2 + 20f * i / shape.lastIndex) * k
        val y = (21 - 18 * v) * k
        if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
    }
    drawPath(line, Am.OnDark, style = Stroke(1.8f * k, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

internal const val REMAP_SAMPLES = 160

@Composable
private fun RemapGraph(
    state: EditorState, layer: Layer, remap: XmlNode, keys: List<Keyframe>, top: Float, length: Float, chosen: Int?, playhead: Float?, modifier: Modifier,
    pick: (Int?, Float) -> Unit, scrub: (Float) -> Unit, move: (List<Keyframe>) -> Unit, drop: () -> Unit,
) {
    val live by rememberUpdatedState(keys)
    val ceiling by rememberUpdatedState(top)
    val onPick by rememberUpdatedState(pick)
    val onScrub by rememberUpdatedState(scrub)
    val onMove by rememberUpdatedState(move)
    val onDrop by rememberUpdatedState(drop)
    val curve = remember(remap) { FloatArray(REMAP_SAMPLES + 1) { (remap.valueAt(it / REMAP_SAMPLES.toFloat())?.finiteFloat() ?: 0f).coerceAtLeast(0f) } }
    val measurer = rememberTextMeasurer(cacheSize = 4)
    val labelStyle = TextStyle(color = PanelCaption, fontSize = deskSp(9f), fontFamily = androidx.compose.material3.LocalTextStyle.current.fontFamily)
    val graphLabel = stringResource(R.string.remap_graph)
    val previous = stringResource(R.string.speed_curve_previous_point)
    val next = stringResource(R.string.speed_curve_next_point)
    Canvas(
        modifier.clip(PanelShape).background(PanelDark).semantics {
            contentDescription = graphLabel
            stateDescription = chosen?.let { formatFixed(keys[it].v.finiteFloat() ?: 0f, 2) + "s" }.orEmpty()
            customActions = listOf(
                CustomAccessibilityAction(previous) { val i = ((chosen ?: keys.size) - 1).coerceAtLeast(0); if (i in keys.indices) onPick(i, keys[i].t); true },
                CustomAccessibilityAction(next) { val i = ((chosen ?: -1) + 1).coerceAtMost(keys.lastIndex); if (i in keys.indices) onPick(i, keys[i].t); true },
            )
        }.pointerInput(layer.id) { remapGraphGestures({ live }, { ceiling }, { i, u -> onPick(i, u) }, { onScrub(it) }, { onMove(it) }) { onDrop() } },
    ) { drawRemapGraph(curve, keys, top, length, chosen, playhead, measurer, labelStyle) }
}

internal suspend fun PointerInputScope.remapGraphGestures(live: () -> List<Keyframe>, ceiling: () -> Float, onPick: (Int?, Float) -> Unit, onScrub: (Float) -> Unit, onMove: (List<Keyframe>) -> Unit, onDrop: () -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        val g = RemapGeo(size.width.toFloat(), size.height.toFloat(), 10.dp.toPx(), ceiling())
        val start = live()
        val reach = 22.dp.toPx()
        val near = start.indices.minByOrNull { (g.at(start[it]) - down.position).getDistance() }
            ?.takeIf { (g.at(start[it]) - down.position).getDistance() <= reach }
        onPick(near, near?.let { start[it].t.coerceIn(0f, 1f) } ?: g.t(down.position.x))
        var moved = false
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            change.consume()
            if (!moved && (change.position - down.position).getDistance() < viewConfiguration.touchSlop) continue
            moved = true
            if (near == null) {
                onScrub(g.t(change.position.x))
                continue
            }
            val target = g.at(start[near]) + (change.position - down.position)
            onMove(start.remapMoved(near, g.t(target.x), g.seconds(target.y)))
        }
        if (moved && near != null) onDrop()
    }
}

internal fun DrawScope.drawRemapGraph(curve: FloatArray, keys: List<Keyframe>, top: Float, length: Float, chosen: Int?, playhead: Float?, measurer: TextMeasurer, labelStyle: TextStyle) {
    val ink = Am.OnDark
    val accent = Am.Accent
    val guide = PanelCaption
    val g = RemapGeo(size.width, size.height, 10.dp.toPx(), top)
    for (s in listOf(top, 0f)) {
        val y = g.y(s)
        drawLine(guide.copy(alpha = 0.4f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
        val text = measurer.measure(formatFixed(s, 1) + "s", labelStyle)
        drawText(text, topLeft = Offset(4.dp.toPx(), if (s == 0f) y - text.size.height - 1.dp.toPx() else y + 1.dp.toPx()))
    }
    val reach = minOf(1f, if (length > 0f) top / length else 1f)
    drawLine(ink.copy(alpha = 0.6f), Offset(g.x(0f), g.y(0f)), Offset(g.x(reach), g.y(reach * length)), 1.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
    if (playhead != null) drawLine(ink, Offset(g.x(playhead), 0f), Offset(g.x(playhead), size.height), 1.5.dp.toPx())
    val path = Path()
    curve.forEachIndexed { i, s -> val x = g.x(i / REMAP_SAMPLES.toFloat()); if (i == 0) path.moveTo(x, g.y(s)) else path.lineTo(x, g.y(s)) }
    drawPath(path, accent, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    keys.forEachIndexed { i, key ->
        val at = g.at(key)
        if (i == chosen) {
            drawCircle(ink, 8.dp.toPx(), at)
            drawCircle(accent, 6.dp.toPx(), at)
        } else drawCircle(ink, 5.dp.toPx(), at)
    }
}

internal class RemapGeo(width: Float, height: Float, pad: Float, private val top: Float) {
    private val left = pad
    private val right = width - pad
    private val upper = pad
    private val bottom = height - pad
    private val span = (bottom - upper).coerceAtLeast(1f)
    fun x(t: Float) = left + (right - left) * t
    fun y(seconds: Float) = bottom - span * seconds / top
    fun t(x: Float) = ((x - left) / (right - left).coerceAtLeast(1f)).coerceIn(0f, 1f)
    fun seconds(y: Float) = ((bottom - y) / span * top).coerceIn(0f, top)
    fun at(key: Keyframe) = Offset(x(key.t), y(key.v.finiteFloat() ?: 0f))
}

@Composable
private fun NormalSpeed(state: EditorState, layer: Layer, ai: AiTools, modifier: Modifier) {
    val timed = layer.mediaTimed
    val speed = remember(layer.node, state.sampleMs) { shownSpeed(layer, state.sampleMs, state.scene.fps) }
    val inside = state.sampleMs in (layer.startTime + 1) until layer.endTime
    val before = state.sampleMs < layer.startTime
    val past = state.sampleMs > layer.endTime
    val usable = listOf(before, inside, inside, past)
    val held = remember { arrayOfNulls<Layer>(1) }
    val anchor = remember { IntArray(1) }
    val sent = remember { FloatArray(1) }
    val speedLabel = stringResource(R.string.a11y_speed)
    val secondsLabel = stringResource(R.string.speed_seconds)
    val video = layer.mediaFill?.video == true && ai.running == null
    BoxWithConstraints(modifier) {
    val fit = if (timed) speedRowFit(maxHeight.value) else 1f
    Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
        if (timed) RetimeButtons(state, usable, Modifier.padding(horizontal = 15.dp).fillMaxWidth().height(36.dp * fit))
        Row(Modifier.padding(horizontal = 15.dp).fillMaxWidth().height(48.dp * fit), verticalAlignment = Alignment.CenterVertically) {
            EffectRuler(rulerPosition(speed), 1f, 1f, SpeedTicks.size.toFloat(), true,
                { held[0] = state.selected; anchor[0] = state.sampleMs; sent[0] = speed },
                { at -> positionSpeed(at).let { next -> held[0]?.takeIf { next != sent[0] }?.let { sent[0] = next; state.setVideoSpeed(next, it, anchor[0]) } } }, state::endGesture,
                Modifier.weight(1f).fillMaxHeight(), rulerTick(1f).toFloat(), state.settings.vibration, between = true)
            SpeedValue(speed, Modifier.padding(start = 8.dp).width(88.dp).height(40.dp * fit)) {
                state.askNumber(speedLabel, speed, "x", SLOWEST_SPEED, FASTEST_SPEED) { v -> if (v != speed) state.selected?.let { state.setVideoSpeed(steppedSpeed(v), it); state.endGesture() } }
            }
        }
        StretchRow(state, layer, Modifier.padding(horizontal = 15.dp).fillMaxWidth().height(34.dp * fit))
        if (timed) Row(Modifier.fillMaxWidth().height(34.dp * fit).horizontalScroll(rememberScrollState()).padding(horizontal = 15.dp), Arrangement.spacedBy(6.dp)) {
            RampChip(stringResource(R.string.speed_reverse), video, layer.reverseMark != null) { state.playing = false; ai.apply(AiAction.Reverse) }
            RampChip(stringResource(R.string.speed_freeze_frame), inside, typed = true) { state.askNumber(secondsLabel, 2f, if (PlatformFeatures.desktop) "s" else "", 0.1f, 30f, confirm = true) { state.freezeFrame(it) } }
            RampChip(stringResource(R.string.speed_keep_pitch), layer.soundUri != null, layer.keepPitch) {
                state.editSelected { it.copy(node = it.node.with("keepPitch", if (it.keepPitch) null else "true")) }
            }
            RampChip(stringResource(R.string.smooth_clip), video, layer.aiMarks.any { it.kind == AiKind.Smooth }) { ai.askSmooth() }
            MethodChip(state, layer)
        }
    }
    }
}

internal fun speedRowFit(height: Float): Float = ((height - 38f) / 152f).coerceIn(0.6f, 1f)

@Composable
private fun MethodChip(state: EditorState, layer: Layer) {
    var open by remember { mutableStateOf(false) }
    val names = listOf(R.string.draw_brush_classic, R.string.pitch_method_music, R.string.pitch_method_voice)
    Box {
        RampChip("${stringResource(R.string.smooth_method)}: ${stringResource(names[layer.pitchMethod])}", layer.soundUri != null && layer.keepPitch) { open = true }
        Presence(open) {
            MenuPopup(DropOrRise, { open = false }) {
                names.forEachIndexed { i, name ->
                    MenuRow(stringResource(name), trailing = if (i == layer.pitchMethod) PanelIcons.Check else null) {
                        open = false
                        state.editSelected { it.copy(node = it.node.with("pitchMethod", pitchMethodValue(i))) }
                    }
                }
            }
        }
    }
}

internal fun EditorState.scrubTo(layer: Layer, ms: Int) {
    playing = false
    frame = scene.frameAt(ms).coerceIn(scene.frameAt(layer.startTime), scene.frameAt(layer.endTime))
}

internal fun shownSpeed(layer: Layer, sampleMs: Int, fps: Int): Float =
    (if (layer.mediaTimed) layer.videoTiming.let { it.speed(it.localMs(layer.speedKeyMs(sampleMs, fps))) } else layer.layerSpeed()).coerceIn(SLOWEST_SPEED, FASTEST_SPEED)

@Composable
internal fun SpeedValue(speed: Float, modifier: Modifier, onClick: (() -> Unit)?) {
    Row(
        modifier.clip(PanelShape).background(Am.Field).then(if (onClick != null) Modifier.typeOnDoubleTap(role = Role.Button, onType = onClick) else Modifier)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PanelIcon(paceIcon(speed), Am.OnDark, size = 18.dp)
        Text(formatFixed(speed, 2) + "x", Modifier.weight(1f), color = Am.OnDark, fontSize = 13.sp, maxLines = 1, softWrap = false, textAlign = TextAlign.End)
    }
}

@Composable
internal fun RampChip(label: String, enabled: Boolean, active: Boolean = false, modifier: Modifier = Modifier, typed: Boolean = false, narrow: Boolean = false, onClick: () -> Unit) {
    Box(modifier.fillMaxHeight().alpha(if (enabled) 1f else 0.35f).clip(RoundedCornerShape(4.dp)).background(if (active) Am.Accent else Am.Button)
        .then(if (typed && PlatformFeatures.desktop) Modifier.typeOnDoubleTap(enabled, onSelect = onClick, onType = onClick) else Modifier.clickable(enabled = enabled, onClick = onClick))
        .padding(horizontal = if (narrow) 2.dp else 10.dp), Alignment.Center) {
        Text(label, color = if (active) Am.OnAccent else Am.OnDark, textAlign = TextAlign.Center, maxLines = if (narrow) 2 else 1, softWrap = narrow, autoSize = if (narrow) WholeWords else TextAutoSize.StepBased(8.sp, 12.sp, 0.5.sp))
    }
}

private object WholeWords : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        val breaks = BreakIterator.getLineInstance().apply { setText(text.text) }
        return (24 downTo 13).map { (it / 2f).sp }.firstOrNull { size ->
            performLayout(constraints, text, size).run { !hasVisualOverflow && (1 until lineCount).all { breaks.isBoundary(getLineStart(it)) } }
        } ?: 6.sp
    }

    override fun equals(other: Any?) = other === this
    override fun hashCode() = 1
}

@Composable
private fun RetimeButtons(state: EditorState, usable: List<Boolean>, modifier: Modifier) {
    Row(modifier, Arrangement.spacedBy(1.5.dp)) {
        val shown = (0..3).filter { usable[it] }.ifEmpty { (0..3).toList() }
        for (i in shown) {
            val first = i == shown.first()
            val last = i == shown.last()
            val shape = RoundedCornerShape(topStart = if (first) 4.dp else 0.dp, bottomStart = if (first) 4.dp else 0.dp, topEnd = if (last) 4.dp else 0.dp, bottomEnd = if (last) 4.dp else 0.dp)
            val name = stringResource(RetimeNames[i])
            Box(Modifier.weight(1f).fillMaxHeight().alpha(if (usable[i]) 1f else 0.35f)
                .clip(shape).background(Am.Button).clickable(enabled = usable[i], role = Role.Button) { state.retimeVideo(i < 2) }.semantics { contentDescription = name }, Alignment.Center) {
                RetimeGlyph(i, Modifier.size(23.dp))
                HoldName(name)
            }
        }
    }
}

private val RetimeNames = listOf(R.string.a11y_extend_start, R.string.a11y_trim_start, R.string.a11y_trim_end, R.string.a11y_extend_end)

internal fun paceIcon(speed: Float) = when {
    speed < 0.3f -> PanelIcons.Snail
    speed < 0.75f -> PanelIcons.Turtle
    speed < 1.5f -> PanelIcons.Walk
    speed < 4f -> PanelIcons.Rabbit
    speed < 20f -> PanelIcons.Horse
    else -> PanelIcons.Cheetah
}

@Composable
private fun RetimeGlyph(index: Int, modifier: Modifier) {
    Canvas(modifier) { drawRetimeGlyph(index) }
}

internal fun DrawScope.drawRetimeGlyph(index: Int) {
    val k = size.width / 24
    val start = index < 2
    val extend = index == 0 || index == 3
    fun p(x: Float, y: Float) = Offset((if (start) x else 24 - x) * k, y * k)
    val edge = if (extend) 1f else 12f
    drawLine(Am.OnDark, p(edge, 1f), p(edge, 23f), k, StrokeCap.Round)
    val left = if (extend) 4f else 1f
    val right = if (extend) 23f else 10f
    val box = Path().apply {
        moveTo(p(left, 6f).x, p(left, 6f).y); lineTo(p(right, 6f).x, p(right, 6f).y)
        lineTo(p(right, 18f).x, p(right, 18f).y); lineTo(p(left, 18f).x, p(left, 18f).y); close()
    }
    drawPath(box, Am.OnDark, style = Stroke(k))
    val dx = if (extend) 19f else 18f
    val diamond = Path().apply {
        val points = listOf(p(dx, 9f), p(dx + 1.7f, 12f), p(dx, 15f), p(dx - 1.7f, 12f))
        moveTo(points[0].x, points[0].y); points.drop(1).forEach { lineTo(it.x, it.y) }; close()
    }
    drawPath(diamond, Am.OnDark)
    val ax = if (extend) 8f else 6f
    drawLine(Am.OnDark, p(ax - 3f, 12f), p(ax + 2f, 12f), k)
    val tip = if (extend) ax - 3 else ax + 2
    drawLine(Am.OnDark, p(tip, 12f), p(tip + if (extend) 2 else -2, 10f), k)
    drawLine(Am.OnDark, p(tip, 12f), p(tip + if (extend) 2 else -2, 14f), k)
}

@Composable
private fun StretchRow(state: EditorState, layer: Layer, modifier: Modifier) {
    val inside = state.sampleMs > layer.startTime && state.sampleMs < layer.endTime
    val past = state.sampleMs > layer.endTime
    val shrink = stringResource(R.string.a11y_shrink_end_to_playhead)
    val stretch = stringResource(R.string.a11y_stretch_end_to_playhead)
    Row(modifier, Arrangement.spacedBy(1.5.dp)) {
        StretchButton(shrink, inside, true, Modifier.weight(1f).fillMaxHeight()) { state.stretchEndToPlayhead() }
        StretchButton(stretch, past, false, Modifier.weight(1f).fillMaxHeight()) { state.stretchEndToPlayhead() }
    }
}

@Composable
private fun StretchButton(name: String, enabled: Boolean, inward: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.alpha(if (enabled) 1f else 0.35f).clip(RoundedCornerShape(4.dp)).background(Am.Button)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = name }, Alignment.Center) {
        Canvas(Modifier.size(23.dp)) { drawStretchGlyph(inward) }
        HoldName(name)
    }
}

internal fun DrawScope.drawStretchGlyph(inward: Boolean) {
    val k = size.width / 24
    fun p(x: Float, y: Float) = Offset(x * k, y * k)
    fun line(a: Offset, b: Offset) = drawLine(Am.OnDark, a, b, k, StrokeCap.Round)
    line(p(12f, 1f), p(12f, 23f))
    if (inward) {
        line(p(21f, 12f), p(15f, 12f))
        line(p(15f, 12f), p(17f, 10f))
        line(p(15f, 12f), p(17f, 14f))
    } else {
        line(p(3f, 12f), p(9f, 12f))
        line(p(9f, 12f), p(7f, 10f))
        line(p(9f, 12f), p(7f, 14f))
    }
}
