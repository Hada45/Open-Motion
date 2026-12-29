package app.absentmotion.ui.editor.panels

import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.ui.tutorial.tutorialTarget

import androidx.compose.foundation.interaction.MutableInteractionSource
import app.absentmotion.ui.theme.pressShape
import app.absentmotion.ui.editor.deskSp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.absentmotion.R
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import app.absentmotion.library.SavedCurve
import app.absentmotion.library.SavedCurves
import app.absentmotion.ui.editor.rightClick
import app.absentmotion.ui.home.SizeNameDialog
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.keyLayer
import app.absentmotion.editor.canPasteCurve
import app.absentmotion.editor.copyCurve
import app.absentmotion.editor.easing
import app.absentmotion.editor.gotoStretch
import app.absentmotion.editor.hasStretch
import app.absentmotion.editor.pasteCurve
import app.absentmotion.editor.pasteCurveToAll
import app.absentmotion.editor.setEasing
import app.absentmotion.engine.NativeEngine
import app.absentmotion.model.Easing
import app.absentmotion.model.EasingCatalog
import app.absentmotion.model.EasingHandle
import app.absentmotion.model.handles
import app.absentmotion.model.reversed
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Presence
import app.absentmotion.ui.theme.presence
import androidx.compose.ui.graphics.TransformOrigin
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt
import app.absentmotion.ui.HoldName

internal val GraphBg get() = Am.Chosen
private val PresetTile get() = Am.Button
private val NavButton get() = Am.Field
private val CaptionColour get() = Am.Caption
private val Yellow get() = Am.Gold
private val TileShape = RoundedCornerShape(6.dp)
internal const val HANDLE_KEY = "easing-handle"
internal const val SAMPLES = 201
private const val DIM = 0.35f
internal const val MAX_PAUSE = 0.85f

@Composable
internal fun EasingPanel(state: EditorState, modifier: Modifier = Modifier) {
    val easing = state.easing
    if (easing == null) {
        LaunchedEffect(Unit) { state.easingOpen = false }
        Box(modifier)
        return
    }
    val family = EasingCatalog.familyOf(easing)
    val basic = easing.type == "linear" || easing.type == "cubicBezier"
    var lockOvershoot by remember { mutableStateOf(false) }
    var disableOvershoot by remember(easing.type) { mutableStateOf(false) }
    var loopControls by remember(easing.type) { mutableStateOf(false) }
    val requiresOvershoot = easing.type == "cubicBezier" && easing.p.any { it < 0f || it > 1f }
    val overshoot = state.panel != EditorPanel.Speed && basic && !disableOvershoot && (state.overshoot || requiresOvershoot || lockOvershoot)
    LaunchedEffect(overshoot) { lockOvershoot = overshoot }
    Row(modifier.background(Am.Field)) {
        LeftColumn(state, easing, basic, overshoot, loopControls, { loopControls = !loopControls }, {
            state.overshoot = !overshoot
            disableOvershoot = overshoot
            lockOvershoot = !overshoot
        }, Modifier.weight(168f).fillMaxHeight())
        Graph(state, easing, overshoot, loopControls, { loopControls = true }, Modifier.weight(575f).fillMaxHeight().tutorialTarget("easing_graph".takeIf { deskLayout }))
        Presets(state, easing, family, Modifier.weight(169f).fillMaxHeight())
        Families(state, family, Modifier.weight(168f).fillMaxHeight())
    }
}

@Composable
private fun ColumnScope.Cell(enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit = {}, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier.weight(1f).fillMaxWidth().then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
        Alignment.Center, content = content,
    )
}

@Composable
private fun LeftColumn(state: EditorState, easing: Easing, basic: Boolean, overshoot: Boolean, loopControls: Boolean, toggleLoopControls: () -> Unit, toggleOvershoot: () -> Unit, modifier: Modifier) {
    var menu by remember { mutableStateOf(false) }
    Column(modifier) {
        Cell(modifier = Modifier.tutorialTarget("back".takeIf { deskLayout }), onClick = { state.easingOpen = false }) { PanelIcon(PanelIcons.Back, Am.OnDark, size = 26.dp, description = stringResource(R.string.topbar_back)); HoldName(stringResource(R.string.topbar_back)) }
        if (easing.type == "cyclic") {
            val label = stringResource(R.string.easing_loop_controls)
            Cell(onClick = toggleLoopControls) {
                LoopStepIcon(loopControls, if (loopControls) Am.Accent else Am.OnDark, Modifier.semantics { contentDescription = label })
                HoldName(label)
            }
        } else {
            Cell(onClick = { state.saveCurve() }) {
                val label = stringResource(R.string.easing_save_curve)
                PanelIcon(PanelIcons.Star, Am.OnDark, size = 26.dp, description = label)
                HoldName(label)
            }
        }
        val reversed = easing.reversed()
        Cell(enabled = reversed != null, onClick = { reversed?.let { state.setEasing(it) } }) {
            val reverse = stringResource(R.string.a11y_reverse_curve)
            ReverseIcon(Am.OnDark, (if (reversed != null) Modifier else Modifier.dimmed()).semantics { contentDescription = reverse })
            HoldName(reverse)
        }
        Cell(onClick = { menu = true }) {
            PanelIcon(PanelIcons.More, Am.OnDark, size = 26.dp, description = stringResource(R.string.effects_more))
            HoldName(stringResource(R.string.effects_more))
            Presence(menu) { OverflowMenu(state, basic, overshoot, toggleOvershoot) { menu = false } }
        }
    }
}

internal class Geo(val k: Float, val h: Float, val s: Float, val c: Float, val vMin: Float, val vMax: Float) {
    fun x(u: Float) = 42f + 491f * u
    fun y(v: Float) = h / 2f - (v - c) * s
    fun u(x: Float) = (x - 42f) / 491f
    fun v(y: Float) = c + (h / 2f - y) / s
}

internal fun geoOf(size: IntSize, easing: Easing, overshoot: Boolean): Geo? {
    if (size.width == 0 || size.height == 0) return null
    val k = size.width / 575f
    val h = size.height / k
    if (h <= 84f) return null
    val reverseCount = easing.prefixes.count { it == "reverse" }
    var lo = when (easing.type) { "elastic" -> -0.3f; "cyclic" -> -0.5f; else -> -0.25f }
    var hi = when (easing.type) { "elastic" -> 2.05f; "cyclic" -> 1.5f; else -> 1.25f }
    repeat(reverseCount) { i ->
        val origin = if (easing.type == "elastic" && i == 0) 0.6f else 1f
        val bottom = origin - hi
        hi = origin - lo
        lo = bottom
    }
    if (overshoot) { lo = -2f; hi = 3f }
    return Geo(k, h, (h - 84f) / (hi - lo), (lo + hi) / 2f, lo, hi)
}

internal fun Easing.withCyclic(crest: Float? = null, pause: Float? = null, alt: Boolean? = null): Easing {
    val a = p.getOrNull(0) ?: 0.2857143f
    val b = p.getOrNull(1) ?: 0f
    val c = crest ?: (p.getOrNull(2) ?: 0.5f)
    val d = p.getOrNull(3) ?: 0f
    val unused = p.getOrNull(4)?.takeIf { it.isFinite() } ?: 0f
    val hold = (pause ?: (p.getOrNull(5) ?: 0f)).coerceIn(0f, MAX_PAUSE)
    val inv = alt ?: ((p.getOrNull(6) ?: 0f) >= 0.5f)
    return copy(p = when {
        inv -> listOf(a, b, c, d, unused, hold, 1f)
        hold > 0f -> listOf(a, b, c, d, unused, hold)
        else -> listOf(a, b, c, d, unused)
    })
}

@Composable
private fun Graph(state: EditorState, easing: Easing, overshoot: Boolean, loopControls: Boolean, openLoopControls: () -> Unit, modifier: Modifier) {
    val samples = remember(easing) { NativeEngine.ease(easing.toString(), FloatArray(SAMPLES) { it / (SAMPLES - 1f) }) }
    val handles = remember(easing) { easing.handles() }
    val progress = state.keyTarget?.ref?.let { state.keyLayer?.stretchProgress(it) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val geo = geoOf(size, easing, overshoot)

    val liveGeo by rememberUpdatedState(geo)
    val liveHandles by rememberUpdatedState(handles)
    val liveOvershoot by rememberUpdatedState(overshoot)

    Column(modifier.background(GraphBg)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Canvas(
                Modifier.fillMaxSize().clipToBounds().onSizeChanged { size = it }
                    .then(app.absentmotion.platform.dragPastEdge())
                    .pointerInput(Unit) { easingGraphGestures(state, { liveGeo }, { liveHandles }, { liveOvershoot }) },
            ) {
                if (geo != null) scale(geo.k, geo.k, Offset.Zero) { drawGraph(geo, samples, handles, progress, easing.type == "random" && "reverse" !in easing.prefixes) }
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(98.px), verticalAlignment = Alignment.CenterVertically) {
                StretchButton(state, -1)
                Box(Modifier.weight(1f), Alignment.Center) {
                    Text(stringResource(EasingCatalog.presetOf(easing).label), color = CaptionColour, fontSize = deskSp(9f), maxLines = 1, softWrap = false)
                }
                StretchButton(state, 1)
            }
        }
        if (easing.type == "cyclic") {
            if (loopControls) CyclicBar(state, easing) else CyclicRow(easing, openLoopControls)
        }
        MyCurves(state)
    }
}

internal suspend fun PointerInputScope.easingGraphGestures(state: EditorState, liveGeo: () -> Geo?, liveHandles: () -> List<EasingHandle>, liveOvershoot: () -> Boolean) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val g = liveGeo() ?: return@awaitEachGesture
        val hs = liveHandles()
        val grabbed = hs.indices.minByOrNull { hypot(down.position.x - g.x(hs[it].x) * g.k, down.position.y - g.y(hs[it].y) * g.k) }
            ?.takeIf { (Offset(g.x(hs[it].x) * g.k, g.y(hs[it].y) * g.k) - down.position).getDistance() <= 22.dp.toPx() }
            ?: hs.indices.minByOrNull { abs(down.position.x - g.x(hs[it].x) * g.k) }
            ?: return@awaitEachGesture
        down.consume()
        val position = Offset(hs[grabbed].x, hs[grabbed].y)
        val damping = hs[grabbed].dampingFactor
        val handleOvershoot = liveOvershoot() || hs[grabbed].allowOvershoot
        drag(down.id) { change ->
            val now = liveGeo() ?: return@drag
            val live = liveHandles()
            if (grabbed >= live.size) return@drag
            change.consume()
            val delta = (change.position - down.position) * damping
            val u = (position.x + delta.x / (491f * now.k)).coerceIn(0f, 1f)
            val v = (position.y - delta.y / (now.s * now.k)).let {
                if (handleOvershoot) it.coerceIn(now.vMin, now.vMax) else it.coerceIn(0f, 1f)
            }
            state.setEasing(live[grabbed].moved(u, v), HANDLE_KEY)
        }
        state.endGesture()
    }
}

@Composable
private fun CyclicBar(state: EditorState, easing: Easing) {
    val crest = easing.p.getOrNull(2) ?: 0.5f
    val pause = (easing.p.getOrNull(5) ?: 0f).coerceIn(0f, MAX_PAUSE)
    val alt = (easing.p.getOrNull(6) ?: 0f) >= 0.5f
    val latest by rememberUpdatedState(easing)
    Column(Modifier.fillMaxWidth().background(Am.Field).padding(horizontal = 6.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().height(24.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            CyclicModeChip(stringResource(R.string.loop_repeat), !alt && crest >= 0.9f, Modifier.weight(1f).fillMaxHeight()) {
                state.setEasing(latest.withCyclic(crest = 1f, alt = false))
            }
            CyclicModeChip(stringResource(R.string.loop_ping_pong), !alt && crest < 0.9f, Modifier.weight(1f).fillMaxHeight()) {
                state.setEasing(latest.withCyclic(crest = 0.5f, alt = false))
            }
            CyclicModeChip(stringResource(R.string.loop_alternating), alt, Modifier.weight(1f).fillMaxHeight()) {
                state.setEasing(latest.withCyclic(crest = 1f, alt = true))
            }
        }
        Row(Modifier.fillMaxWidth().height(22.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.loop_pause), color = Am.OnDarkDim, fontSize = 10.sp, maxLines = 1, softWrap = false)
            Canvas(
                Modifier.weight(1f).fillMaxHeight().pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun apply(x: Float) {
                            val pad = 6.dp.toPx()
                            val f = ((x - pad) / (size.width - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
                            val p = ((f * MAX_PAUSE * 100f).roundToInt() / 100f).coerceIn(0f, MAX_PAUSE)
                            state.setEasing(latest.withCyclic(pause = p), HANDLE_KEY)
                        }
                        down.consume()
                        apply(down.position.x)
                        drag(down.id) { change -> change.consume(); apply(change.position.x) }
                        state.endGesture()
                    }
                },
            ) {
                val pad = 6.dp.toPx()
                val cy = size.height / 2f
                val fillX = pad + (size.width - 2 * pad) * (pause / MAX_PAUSE).coerceIn(0f, 1f)
                val thick = 2.5.dp.toPx()
                drawLine(Am.Well, Offset(pad, cy), Offset(size.width - pad, cy), thick, StrokeCap.Round)
                drawLine(Am.Accent, Offset(pad, cy), Offset(fillX, cy), thick, StrokeCap.Round)
                drawCircle(Am.Accent, 4.5.dp.toPx(), Offset(fillX, cy))
            }
            Text("${(pause * 100f).roundToInt()}%", color = Am.OnDark, fontSize = 10.sp, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun CyclicRow(easing: Easing, onOpen: () -> Unit) {
    val crest = easing.p.getOrNull(2) ?: 0.5f
    val pause = (easing.p.getOrNull(5) ?: 0f).coerceIn(0f, MAX_PAUSE)
    val mode = when {
        (easing.p.getOrNull(6) ?: 0f) >= 0.5f -> R.string.loop_alternating
        crest >= 0.9f -> R.string.loop_repeat
        else -> R.string.loop_ping_pong
    }
    Row(
        Modifier.fillMaxWidth().height(22.dp).background(Am.Field).clickable(onClick = onOpen).padding(horizontal = 8.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        Text(stringResource(mode), Modifier.weight(1f), color = Am.Accent, fontSize = 10.sp, maxLines = 1, softWrap = false)
        Text("${stringResource(R.string.loop_pause)} ${(pause * 100f).roundToInt()}%", color = Am.OnDarkDim, fontSize = 10.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun CyclicModeChip(label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(4.dp)).background(if (active) Am.Accent else Am.Button).clickable(onClick = onClick).padding(horizontal = 4.dp),
        Alignment.Center,
    ) {
        Text(label, color = if (active) Am.OnAccent else Am.OnDark, fontSize = 10.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun StretchButton(state: EditorState, direction: Int) {
    val enabled = state.hasStretch(direction)
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(98.px).buttonLabel(stringResource(if (direction > 0) R.string.export_next else R.string.export_previous)).then(if (enabled) Modifier.clickable(press, null) { state.gotoStretch(direction) } else Modifier),
        Alignment.Center,
    ) {
        Box(Modifier.size(70.px).pressShape(press, RoundedCornerShape(14.px)).background(NavButton), Alignment.Center) {
            ChevronIcon(next = direction > 0, tint = Am.OnDark.copy(alpha = if (enabled) 0.6f else 0.1f))
        }
        HoldName(stringResource(if (direction > 0) R.string.export_next else R.string.export_previous))
    }
}

internal fun DrawScope.drawGraph(g: Geo, samples: FloatArray, handles: List<EasingHandle>, progress: Float?, random: Boolean) {
    val left = g.x(0f)
    val right = g.x(1f)
    val top = g.y(1f)
    val bottom = g.y(0f)

    val step = (right - left) / 32f
    for (i in 0..32) {
        val x = left + i * step
        val inside = if (i % 8 == 0) 0.13f else 0.07f
        drawLine(Am.OnDark.copy(alpha = 0.035f), Offset(x, 0f), Offset(x, g.h), 2f)
        drawLine(Am.OnDark.copy(alpha = inside), Offset(x, top), Offset(x, bottom), 2f)
    }
    var y = bottom - ceil(bottom / step) * step
    while (y <= g.h) {
        if (y >= 0f) {
            drawLine(Am.OnDark.copy(alpha = 0.035f), Offset(left, y), Offset(right, y), 2f)
            if (y >= top - 1f && y <= bottom + 1f) drawLine(Am.OnDark.copy(alpha = 0.07f), Offset(left, y), Offset(right, y), 2f)
        }
        y += step
    }

    val dashes = PathEffect.dashPathEffect(floatArrayOf(8f, 4f))
    for (edge in listOf(top, bottom)) drawLine(Am.OnDark.copy(alpha = 0.45f), Offset(left, edge), Offset(right, edge), 3.5f, pathEffect = dashes)
    if (progress != null) {
        val x = g.x(progress.coerceIn(0f, 1f))
        drawLine(Am.OnDark, Offset(x, top), Offset(x, bottom), 4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 5f)))
    }

    for (h in handles) {
        val from = Offset(g.x(h.fromX ?: continue), g.y(h.fromY ?: continue))
        val colour = when { h.lineAccent -> Am.Accent; h.lineParam -> Yellow; else -> Am.OnDark }
        if (!h.dashed) drawLine(colour, from, Offset(g.x(h.x), g.y(h.y)), 8f, StrokeCap.Round)
        else if (random) drawLine(colour, from, Offset(g.x(h.x), g.y(0f)), 3.5f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 7f)))
    }
    val path = Path()
    for (i in samples.indices) {
        val p = Offset(g.x(i / (samples.size - 1f)), g.y(samples[i]))
        if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
    }
    drawPath(path, Am.Accent, style = Stroke(8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawCircle(Am.Accent, 8f, Offset(left, bottom))
    drawCircle(Am.Accent, 8f, Offset(right, top))
    val handleRadius = minOf(19f, 6.5.dp.toPx() / g.k)
    for (h in handles) drawCircle(if (h.param) Yellow else Am.OnDark, handleRadius, Offset(g.x(h.x), g.y(h.y)))
}

@Composable
private fun Presets(state: EditorState, easing: Easing, family: Int, modifier: Modifier) {
    Column(modifier.background(Am.Field)) {
        EasingCatalog.families[family].forEachIndexed { i, preset ->
            val lit = EasingCatalog.matches(preset.easing, easing.copy(prefixes = emptyList())) ||
                (easing.type != "cubicBezier" && preset.easing.type == easing.type)
            val press = remember { MutableInteractionSource() }
            val name = stringResource(if (family == 0) CurveNames[i] else preset.label)
            Box(
                Modifier.weight(1f).fillMaxWidth().buttonLabel(name).clickable(press, null) { state.setEasing(preset.easing) }
                    .padding(start = 22.px, end = 22.px, top = 11.px, bottom = 12.px)
                    .pressShape(press, TileShape).then(if (lit) Modifier.background(PresetTile) else Modifier),
                Alignment.Center,
            ) {
                val icon = if (preset.easing.type == "linear") Easing("cubicBezier", listOf(0.25f, 0.25f, 0.75f, 0.75f)) else preset.easing
                CurveThumb(icon, if (lit) Am.Accent else Am.OnDark)
                HoldName(name)
            }
        }
    }
}

internal val CurveNames = listOf(R.string.easing_linear, R.string.easing_ease_in, R.string.easing_ease_out, R.string.easing_ease_in_out)
internal val FamilyNames = listOf(R.string.easing_family_curves, R.string.easing_family_bounce, R.string.easing_family_steps)

internal fun DrawScope.drawFamilyArrow(family: Int) {
    val k = size.width / 168f
    val cy = (family + 0.5f) * size.height / 3f
    drawPath(
        Path().apply { moveTo(0f, cy - 17f * k); lineTo(0f, cy + 17f * k); lineTo(18f * k, cy); close() },
        Am.Field,
    )
}

@Composable
private fun Families(state: EditorState, family: Int, modifier: Modifier) {
    Column(
        modifier.background(Am.Panel).drawBehind { drawFamilyArrow(family) },
        verticalArrangement = Arrangement.Top,
    ) {
        for (i in 0..2) {
            val chosen = i == family
            val press = remember { MutableInteractionSource() }
            val name = stringResource(FamilyNames[i])
            Box(
                Modifier.weight(1f).fillMaxWidth().buttonLabel(name).alpha(if (state.panel == EditorPanel.Speed && i != 0) 0.35f else 1f).clickable(press, null, enabled = state.panel != EditorPanel.Speed || i == 0) { if (!chosen) state.setEasing(EasingCatalog.families[i][0].easing) }
                    .padding(start = 22.px, end = 22.px, top = 11.px, bottom = 12.px)
                    .pressShape(press, TileShape).then(if (chosen) Modifier.background(PanelDark) else Modifier),
                Alignment.Center,
            ) {
                val icon = EasingCatalog.families[i].let { it[if (i == 0) 3 else 0] }.easing
                CurveThumb(icon, if (chosen) Am.Accent else Am.OnDark)
                HoldName(name)
            }
        }
    }
}

private val MenuBg get() = Am.Field
private val MenuLine get() = Am.MenuLine

private object AboveAnchor : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
        IntOffset(anchorBounds.left, anchorBounds.top - popupContentSize.height)
}

@Composable
private fun OverflowMenu(state: EditorState, bezier: Boolean, overshoot: Boolean, toggleOvershoot: () -> Unit, onDismiss: () -> Unit) {
    Popup(AboveAnchor, onDismiss, PopupProperties(focusable = true)) {
        NativeOverlayLayer {
            Column(Modifier.presence(scaleFrom = 0.92f, origin = TransformOrigin(0f, 1f)).width(250.dp).clip(RoundedCornerShape(8.dp)).background(MenuBg)) {
                MenuRow(stringResource(R.string.easing_copy_curve), true, false) { state.copyCurve(); onDismiss() }
                MenuRow(stringResource(R.string.easing_paste_curve), state.canPasteCurve, true) { state.pasteCurve(); onDismiss() }
                MenuRow(stringResource(R.string.easing_apply_to_all), state.canPasteCurve, true) { state.pasteCurveToAll(); onDismiss() }
                MenuRow(stringResource(R.string.curve_editor_title), true, true) { state.easingOpen = false; state.valueCurveOpen = true; onDismiss() }
                MenuRow(stringResource(R.string.expr_button), state.keyTarget != null, true) {
                    val ref = state.keyTarget?.ref
                    if (ref != null) {
                        state.easingOpen = false
                        state.expressionRef = ref
                    }
                    onDismiss()
                }
                if (bezier && state.panel != EditorPanel.Speed) MenuRow(stringResource(if (overshoot) R.string.easing_disable_overshoot else R.string.easing_enable_overshoot), true, true) {
                    toggleOvershoot()
                    onDismiss()
                }
                if (state.easing?.type == "cyclic") MenuRow(stringResource(R.string.easing_save_curve), true, true) { state.saveCurve(); onDismiss() }
            }
        }
    }
}

@Composable
private fun MenuRow(text: String, enabled: Boolean, divider: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(40.dp)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .drawBehind { if (divider) drawRect(MenuLine, size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx())) },
    ) {
        Text(
            text, color = Am.OnDark, fontSize = 15.sp, maxLines = 1,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 14.dp).alpha(if (enabled) 1f else DIM),
        )
    }
}

internal fun EditorState.saveCurve() {
    val current = easing ?: return
    settings.savedCurves = SavedCurves.with(settings.savedCurves, current.toString())
}

@Composable
private fun MyCurves(state: EditorState) {
    val speed = state.panel == EditorPanel.Speed
    val curves = state.settings.savedCurves.filter { !speed || Easing.parse(it.easing).type.let { type -> type == "linear" || type == "cubicBezier" } }
    if (curves.isEmpty()) return
    var renaming by remember { mutableStateOf<SavedCurve?>(null) }
    Row(Modifier.fillMaxWidth().height(28.dp).background(Am.Field).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 3.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        for (curve in curves) {
            var menu by remember { mutableStateOf(false) }
            val chosen = state.easing?.toString() == curve.easing
            Box(
                Modifier.fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(if (chosen) Am.Accent else Am.Button)
                    .pointerInput(curve) { detectTapGestures(onLongPress = { menu = true }) { state.setEasing(Easing.parse(curve.easing)) } }
                    .rightClick { menu = true }.padding(horizontal = 10.dp),
                Alignment.Center,
            ) {
                Text(curve.name, color = if (chosen) Am.OnAccent else Am.OnDark, fontSize = 11.sp, maxLines = 1, softWrap = false)
                if (menu) Popup(AboveAnchor, { menu = false }, PopupProperties(focusable = true)) {
                    NativeOverlayLayer {
                        Column(Modifier.width(200.dp).clip(RoundedCornerShape(8.dp)).background(MenuBg)) {
                            MenuRow(stringResource(R.string.rename), true, true) { menu = false; renaming = curve }
                            MenuRow(stringResource(R.string.delete), true, false) { menu = false; state.settings.savedCurves = SavedCurves.without(state.settings.savedCurves, curve) }
                        }
                    }
                }
            }
        }
    }
    renaming?.let { target ->
        SizeNameDialog(stringResource(R.string.rename), target.name, dark = true, onDismiss = { renaming = null }) { name ->
            renaming = null
            state.settings.savedCurves = SavedCurves.renamed(state.settings.savedCurves, target, name)
        }
    }
}
