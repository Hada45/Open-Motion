package app.absentmotion.ui.editor.panels

import androidx.compose.foundation.interaction.MutableInteractionSource
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.ui.theme.pressShape
import app.absentmotion.ui.editor.deskSp
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.KeypadField
import app.absentmotion.editor.KeypadRequest
import app.absentmotion.engine.SnapGuide
import app.absentmotion.editor.chain
import app.absentmotion.editor.place
import app.absentmotion.editor.LayerPoints
import app.absentmotion.editor.setPivot
import app.absentmotion.editor.PIVOT_LIMIT
import app.absentmotion.editor.map
import app.absentmotion.model.Pt
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.orbits
import app.absentmotion.model.spot
import app.absentmotion.model.withSpot
import app.absentmotion.editor.steered
import app.absentmotion.model.isKeyframed
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.editor.rememberHaptic
import app.absentmotion.ui.editor.TransformTargets
import app.absentmotion.ui.theme.Am
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import app.absentmotion.ui.HoldName

internal enum class MovePadGroup { Position, Rotation }

internal data class MovePadState(
    val group: MovePadGroup = MovePadGroup.Position,
    val x: Boolean = true,
    val y: Boolean = true,
    val z: Boolean = false,
)

internal fun toggleMovePadAxis(current: MovePadState, group: MovePadGroup, axis: Int): MovePadState {
    if (group != current.group) return MovePadState(group, axis == 0, axis == 1, axis == 2)
    if (axis == 2) return MovePadState(group, false, false, true)
    val isX = axis == 0
    if (current.z) return MovePadState(group, isX, !isX, false)
    val nextX = if (isX) !current.x else current.x
    val nextY = if (isX) current.y else !current.y
    if (!nextX && !nextY) return current
    return MovePadState(group, nextX, nextY, false)
}

internal fun movePadRotationDelta(pad: MovePadState, dx: Float, dy: Float, canTilt: Boolean = true): FloatArray {
    if (pad.group != MovePadGroup.Rotation) return floatArrayOf(0f, 0f, 0f)
    val rx = if (canTilt && pad.x) -dy * TURN_PER_DP else 0f
    val ry = if (canTilt && pad.y) dx * TURN_PER_DP else 0f
    val rz = if (pad.z) dx * TURN_PER_DP else 0f
    return floatArrayOf(rx, ry, rz)
}

internal enum class MovePadAxisGuide { None, Horizontal, Vertical }

internal fun movePadAxisGuide(pad: MovePadState): MovePadAxisGuide = when {
    pad.group == MovePadGroup.Position && pad.z -> MovePadAxisGuide.Vertical
    pad.group == MovePadGroup.Position && pad.x && !pad.y -> MovePadAxisGuide.Horizontal
    pad.group == MovePadGroup.Position && pad.y && !pad.x -> MovePadAxisGuide.Vertical
    pad.group == MovePadGroup.Rotation && pad.z -> MovePadAxisGuide.Horizontal
    pad.group == MovePadGroup.Rotation && pad.x && !pad.y -> MovePadAxisGuide.Vertical
    pad.group == MovePadGroup.Rotation && pad.y && !pad.x -> MovePadAxisGuide.Horizontal
    else -> MovePadAxisGuide.None
}

internal fun movePadKeyTarget(pad: MovePadState, turn: Turn): app.absentmotion.editor.KeyTarget =
    if (pad.group == MovePadGroup.Rotation) {
        when {
            pad.z -> turn.target(2)
            turn.effect >= 0 -> turn.target(if (pad.y && !pad.x) 1 else 0)
            pad.x && !pad.y -> app.absentmotion.editor.KeyTarget(app.absentmotion.model.PropRef.TiltX, "0.000000")
            !pad.x && pad.y -> app.absentmotion.editor.KeyTarget(app.absentmotion.model.PropRef.TiltY, "0.000000")
            else -> TransformTargets[app.absentmotion.ui.editor.TILT_TAB]
        }
    } else {
        when {
            pad.z -> app.absentmotion.editor.KeyTarget(app.absentmotion.model.PropRef.LocationZ, "0.000000")
            pad.x && !pad.y -> app.absentmotion.editor.KeyTarget(app.absentmotion.model.PropRef.LocationX, "0.000000")
            !pad.x && pad.y -> app.absentmotion.editor.KeyTarget(app.absentmotion.model.PropRef.LocationY, "0.000000")
            else -> TransformTargets[0]
        }
    }

private fun writeLocation(
    layer: Layer,
    useX: Boolean,
    useY: Boolean,
    useZ: Boolean,
    x: Float,
    y: Float,
    z: Float,
): Layer {
    val active = (if (useX) 1 else 0) + (if (useY) 1 else 0) + (if (useZ) 1 else 0)
    if (active == 0) return layer
    if (layer.hasSplitLocation || (active == 1 && layer.element(app.absentmotion.model.PropRef.Location)?.isKeyframed == true)) {
        var next = layer
        if (useX) next = next.withLocationAxis(0, x)
        if (useY) next = next.withLocationAxis(1, y)
        if (useZ) next = next.withLocationAxis(2, z)
        return next
    }
    val cur = layer.location
    return layer.withTransform("location", if (useX) x else cur[0], if (useY) y else cur[1], if (useZ) z else cur[2])
}

@Composable
internal fun MoveTransformPanel(
    state: EditorState,
    layer: Layer,
    tab: Int,
    turn: Turn?,
    modifier: Modifier = Modifier,
    onFlip: (() -> Unit)? = null,
    moveTurn: Turn? = null,
    movePad: MovePadState = MovePadState(),
    onMovePad: (MovePadState) -> Unit = {},
) {
    Box(modifier) {
        when (tab) {
            0 -> PositionTab(state, layer, onFlip, moveTurn, movePad, onMovePad)
            1 -> when {
                turn == null -> RotationTab(state, layer)
                deskLayout || state.settings.rotateFree -> TurnTab(state, layer, turn)
                else -> AxesTab(state, layer, turn)
            }
            2 -> if (layer.kind == "camera") CameraSizeTab(state, layer) else SizeTab(state, layer)
            3 -> TiltTab(state, layer, turn)
            4 -> SkewTab(state, layer)
            else -> PivotTab(state, layer, onFlip)
        }
    }
}

@Composable
private fun PositionTab(state: EditorState, layer: Layer, onFlip: (() -> Unit)?, moveTurn: Turn? = null, movePad: MovePadState = MovePadState(), onMovePad: (MovePadState) -> Unit = {}) {
    val at = layer.spot
    val sign = if (layer.orbits) "\u00BA" else ""
    var depth by remember(layer.id) { mutableStateOf(false) }
    val canTilt = layer.kind != "camera" || state.scene.depthOrder
    fun openKeypad(active: Int) {
        val fields = listOf(KeypadField("X", at[0], sign), KeypadField("Y", at[1], sign), KeypadField("Z", at[2]))
        state.keypad = KeypadRequest(fields, active) { v ->
            state.editSelected {
                if (it.orbits) {
                    it.withSpot(v[0], v[1], v[2])
                } else {
                    val cur = it.location
                    val cx = abs(v[0] - cur[0]) >= 1e-4f
                    val cy = abs(v[1] - cur[1]) >= 1e-4f
                    val cz = abs(v[2] - cur[2]) >= 1e-4f
                    writeLocation(it, cx, cy, cz, v[0], v[1], v[2])
                }
            }
        }
    }
    fun openRotKeypad(active: Int) {
        val t = moveTurn ?: return
        val rot = t.values(layer)
        if (canTilt) {
            val fields = listOf(KeypadField("ROT X", rot[0], "\u00B0"), KeypadField("ROT Y", rot[1], "\u00B0"), KeypadField("ROT Z", rot[2], "\u00B0"))
            state.keypad = KeypadRequest(fields, active) { v -> state.editSelected { t.withValues(it, v.toFloatArray()) } }
        } else {
            state.keypad = KeypadRequest(listOf(KeypadField("ROT Z", rot[2], "\u00B0")), 0) { v ->
                state.editSelected { l -> t.values(l).let { cur -> t.withValues(l, floatArrayOf(cur[0], cur[1], v[0])) } }
            }
        }
    }
    val tick = rememberHaptic(state)
    val context = androidx.compose.ui.platform.LocalContext.current
    val pad = remember(state) { MoveDrag(state, layer, tick) { rulerTip(context) } }
    SideEffect {
        pad.now = layer
        pad.padNow = movePad
        pad.turnNow = moveTurn
        pad.canTiltNow = canTilt
        pad.deep = depth
    }
    FollowSnaps(state, layer, pad)
    Box(
        Modifier.fillMaxSize().holdAndDoubleTap(pad.timing, FlipSlop, onFlip.takeIf { moveTurn == null || (movePad.group == MovePadGroup.Position && movePad.x && movePad.y) }).then(app.absentmotion.platform.dragPastEdge()).pointerInput(state) {
            with(pad) { drags() }
        },
    ) {
        TrackpadCorners()
        val hintBox = (if (deskLayout) Modifier.fillMaxWidth().height(app.absentmotion.ui.editor.PanelHeight) else Modifier.matchParentSize())
            .then(if (moveTurn != null) Modifier.padding(top = 200.px) else Modifier)
        Box(hintBox, Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val guide = if (moveTurn == null) MovePadAxisGuide.None else movePadAxisGuide(movePad)
                if (guide != MovePadAxisGuide.None) {
                    MovePadGuide(guide)
                    Spacer(Modifier.height(6.dp))
                }
                val hintId = if (moveTurn == null) {
                    if (depth) R.string.drag_to_move_along_z else R.string.drag_here_to_move_the_layer
                } else when {
                    movePad.group == MovePadGroup.Position && movePad.z -> R.string.drag_to_move_along_z
                    guide == MovePadAxisGuide.Horizontal -> R.string.drag_left_or_right
                    guide == MovePadAxisGuide.Vertical -> R.string.drag_up_or_down
                    movePad.group == MovePadGroup.Rotation -> R.string.drag_here_to_rotate_in_3d
                    else -> R.string.drag_here_to_move_the_layer
                }
                TrackpadHint(stringResource(hintId), Modifier)
                val showFlip = onFlip != null && (if (moveTurn == null) !depth else (movePad.group == MovePadGroup.Position && movePad.x && movePad.y))
                if (showFlip) FlipHint(stringResource(if (deskLayout) R.string.transform_double_click_pivot else R.string.transform_double_tap_pivot))
            }
        }
        if (moveTurn == null) {
            Column(Modifier.align(Alignment.TopCenter).padding(top = 17.px)) {
                Row {
                    Row(Modifier.width(354.px).height(70.px).clip(PanelShape).background(Am.Field)) {
                        ValueCell(formatFixed(at[0], 2) + sign, if (depth) Am.OnDark else Am.Accent, Modifier.weight(1f), "X", { depth = false }) { depth = false; openKeypad(0) }
                        ValueCell(formatFixed(at[1], 2) + sign, if (depth) Am.OnDark else Am.Accent, Modifier.weight(1f), "Y", { depth = false }) { depth = false; openKeypad(1) }
                    }
                    Spacer(Modifier.width(20.px))
                    NumberBox(formatFixed(at[2], 2), if (depth) Am.Accent else Am.OnDark, Modifier.width(177.px).height(70.px), fontSize = 10.5f, onSelect = { depth = true }) { depth = true; openKeypad(2) }
                }
                Row(Modifier.height(23.px)) {
                    Caption("X", Modifier.width(177.px).fillMaxHeight())
                    Caption("Y", Modifier.width(177.px).fillMaxHeight())
                    Spacer(Modifier.width(20.px))
                    Caption("Z", Modifier.width(177.px).fillMaxHeight())
                }
            }
        } else {
            val rot = moveTurn.values(layer)
            val rotXColor = if (canTilt && movePad.group == MovePadGroup.Rotation && movePad.x) Am.Accent else Am.OnDark
            val rotYColor = if (canTilt && movePad.group == MovePadGroup.Rotation && movePad.y) Am.Accent else Am.OnDark
            val rotZColor = if (movePad.group == MovePadGroup.Rotation && movePad.z) Am.Accent else Am.OnDark
            Column(Modifier.align(Alignment.TopCenter).padding(top = 14.px)) {
                Row {
                    Row(Modifier.width(354.px).height(64.px).clip(PanelShape).background(Am.Field)) {
                        ValueCell(formatFixed(at[0], 2) + sign, if (movePad.group == MovePadGroup.Position && movePad.x) Am.Accent else Am.OnDark, Modifier.weight(1f), "X", { onMovePad(toggleMovePadAxis(movePad, MovePadGroup.Position, 0)) }) { onMovePad(MovePadState(MovePadGroup.Position, true, false, false)); openKeypad(0) }
                        ValueCell(formatFixed(at[1], 2) + sign, if (movePad.group == MovePadGroup.Position && movePad.y) Am.Accent else Am.OnDark, Modifier.weight(1f), "Y", { onMovePad(toggleMovePadAxis(movePad, MovePadGroup.Position, 1)) }) { onMovePad(MovePadState(MovePadGroup.Position, false, true, false)); openKeypad(1) }
                    }
                    Spacer(Modifier.width(20.px))
                    NumberBox(formatFixed(at[2], 2), if (movePad.group == MovePadGroup.Position && movePad.z) Am.Accent else Am.OnDark, Modifier.width(177.px).height(64.px), fontSize = 10.5f, onSelect = { onMovePad(toggleMovePadAxis(movePad, MovePadGroup.Position, 2)) }) { onMovePad(MovePadState(MovePadGroup.Position, false, false, true)); openKeypad(2) }
                }
                Row(Modifier.height(20.px)) {
                    Caption("X", Modifier.width(177.px).fillMaxHeight())
                    Caption("Y", Modifier.width(177.px).fillMaxHeight())
                    Spacer(Modifier.width(20.px))
                    Caption("Z", Modifier.width(177.px).fillMaxHeight())
                }
                Spacer(Modifier.height(8.px))
                Row {
                    Row(Modifier.width(354.px).height(64.px).clip(PanelShape).background(Am.Field)) {
                        ValueCell(formatFixed(rot[0], 1) + "\u00BA", rotXColor, if (canTilt) Modifier.weight(1f) else Modifier.weight(1f).dimmed(), "ROT X", { if (canTilt) onMovePad(toggleMovePadAxis(movePad, MovePadGroup.Rotation, 0)) }, enabled = canTilt) { if (canTilt) { onMovePad(MovePadState(MovePadGroup.Rotation, true, false, false)); openRotKeypad(0) } }
                        ValueCell(formatFixed(rot[1], 1) + "\u00BA", rotYColor, if (canTilt) Modifier.weight(1f) else Modifier.weight(1f).dimmed(), "ROT Y", { if (canTilt) onMovePad(toggleMovePadAxis(movePad, MovePadGroup.Rotation, 1)) }, enabled = canTilt) { if (canTilt) { onMovePad(MovePadState(MovePadGroup.Rotation, false, true, false)); openRotKeypad(1) } }
                    }
                    Spacer(Modifier.width(20.px))
                    NumberBox(formatFixed(rot[2], 1) + "\u00BA", rotZColor, Modifier.width(177.px).height(64.px), fontSize = 10.5f, onSelect = { onMovePad(toggleMovePadAxis(movePad, MovePadGroup.Rotation, 2)) }) { onMovePad(MovePadState(MovePadGroup.Rotation, false, false, true)); openRotKeypad(2) }
                }
                Row(Modifier.height(20.px)) {
                    Caption("ROT X", Modifier.width(177.px).fillMaxHeight())
                    Caption("ROT Y", Modifier.width(177.px).fillMaxHeight())
                    Spacer(Modifier.width(20.px))
                    Caption("ROT Z", Modifier.width(177.px).fillMaxHeight())
                }
            }
        }
    }
}

@Composable
private fun MovePadGuide(guide: MovePadAxisGuide) {
    if (guide == MovePadAxisGuide.None) return
    val modifier = if (guide == MovePadAxisGuide.Horizontal) Modifier.width(104.dp).height(16.dp) else Modifier.width(16.dp).height(44.dp)
    Canvas(modifier) { drawMovePadGuide(guide) }
}

@Composable
private fun ValueCell(text: String, color: Color, modifier: Modifier, label: String? = null, onSelect: (() -> Unit)? = null, enabled: Boolean = true, onType: () -> Unit) {
    Box(modifier.fillMaxHeight().then(if (enabled) Modifier.typeOnDoubleTap(onSelect = onSelect, onType = onType) else Modifier).semantics(mergeDescendants = true) { if (label != null) contentDescription = "$label, $text" }, contentAlignment = Alignment.Center) {
        Text(text, color = color, fontSize = deskSp(10.5f), maxLines = 1, softWrap = false)
    }
}

internal class SnapOther(val x: Float, val y: Float, val bounds: FloatArray?)

internal class Snap(val distance: Float, val guide: SnapGuide)

internal fun Scene.snapAxesFor(layer: Layer, timeMs: Int, mine: FloatArray?, others: List<SnapOther>): Pair<SnapAxis, SnapAxis> {
    val world = place(layer, timeMs)
    val parent = chain(layer).getOrNull(1)?.let { place(it, timeMs) }
    val tilted = chain(layer).drop(1).any { up -> up.at(timeMs, fps).tilt.any { it % 360f != 0f } }
    if (parent != null && (parent.rot % 360f != 0f || tilted)) return SnapAxis(emptyList()) to SnapAxis(emptyList())
    return snapAxes(width.toFloat(), height.toFloat(), floatArrayOf(world.x, world.y), mine, others, parent?.sx ?: 1f, parent?.sy ?: 1f)
}

internal class SnapScene(val id: Long, val mine: FloatArray?, val others: List<SnapOther>)

internal suspend fun EditorState.snapScene(id: Long): SnapScene {
    val ms = sampleMs
    val active = scene.layers.filter { it.id != id && it.kind != "audio" && it.activeAt(ms) }
    val bounds = engine.layerBounds(active.map { it.id }.toLongArray(), timeMs)
    val others = active.mapIndexed { i, o ->
        val at = scene.place(o, ms)
        SnapOther(at.x, at.y, bounds.getOrNull(i))
    }
    return SnapScene(id, engine.layerBounds(id, timeMs), others)
}

internal fun Scene.previewSnapAxes(layer: Layer, timeMs: Int, from: SnapScene, threshold: Float): Pair<SnapAxis, SnapAxis> {
    val world = place(layer, timeMs)
    return snapAxes(width.toFloat(), height.toFloat(), floatArrayOf(world.x, world.y), from.mine, from.others, 1f, 1f, threshold)
}

internal fun Scene.spaceSnapAxes(at: FloatArray, from: SnapScene, threshold: Float): Pair<SnapAxis, SnapAxis> =
    snapAxes(width.toFloat(), height.toFloat(), at, null, from.others.map { SnapOther(it.x, it.y, null) }, 1f, 1f, threshold)

internal fun snapAxes(width: Float, height: Float, at: FloatArray, mine: FloatArray?, others: List<SnapOther>, sx: Float, sy: Float, threshold: Float = 25f): Pair<SnapAxis, SnapAxis> {
    val xs = arrayListOf(Snap((width / 2 - at[0]) / sx, SnapGuide(true, width / 2, true)))
    val ys = arrayListOf(Snap((height / 2 - at[1]) / sy, SnapGuide(false, height / 2, true)))
    for (o in others) {
        xs += Snap((o.x - at[0]) / sx, SnapGuide(true, o.x, false))
        ys += Snap((o.y - at[1]) / sy, SnapGuide(false, o.y, false))
        val b = o.bounds ?: continue
        if (mine == null) continue
        for (axis in 0..1) for (theirs in intArrayOf(axis, axis + 2)) for (own in intArrayOf(axis, axis + 2)) {
            (if (axis == 0) xs else ys) += Snap((b[theirs] - mine[own]) / (if (axis == 0) sx else sy), SnapGuide(axis == 0, b[theirs], false))
        }
    }
    return SnapAxis(xs, threshold) to SnapAxis(ys, threshold)
}

internal class SnapAxis(snaps: List<Snap>, private val threshold: Float = 25f) {
    private val stops: List<Pair<Float, List<SnapGuide>>> = snaps.filter { it.distance.isFinite() }.sortedBy { it.distance }
        .fold(mutableListOf<Pair<Float, MutableList<SnapGuide>>>()) { out, snap ->
            val last = out.lastOrNull()
            if (last != null && snap.distance - last.first <= SAME) last.second += snap.guide else out += snap.distance to mutableListOf(snap.guide)
            out
        }

    fun map(travel: Float): Float {
        if (travel.isNaN()) return 0f
        val sign = if (travel < 0) -1f else 1f
        val far = abs(travel)
        var held = 0f
        stops.firstOrNull { abs(it.first) <= SAME }?.let { (at, _) ->
            if (far <= threshold / 2) return at
            held = threshold / 2
        }
        val ahead = stops.filter { it.first * sign > SAME }.map { it.first }.sortedBy { abs(it) }
        for (at in ahead) {
            val reached = abs(at) + held
            if (far < reached) break
            if (far <= reached + threshold) return at
            held += threshold
        }
        return sign * (far - held)
    }

    fun guidesAt(distance: Float): List<SnapGuide> = stops.firstOrNull { abs(it.first - distance) <= SAME }?.second ?: emptyList()

    private companion object {
        const val SAME = 0.01f
    }
}

@Composable
internal fun TrackpadCorners() {
    Canvas(Modifier.fillMaxSize()) { drawTrackpadCorners() }
}

private fun DrawScope.corner(xPx: Float, yPx: Float, dx: Float, dy: Float) {
    val x = xPx.px.toPx()
    val y = yPx.px.toPx()
    val length = 25.px.toPx()
    val radius = 9.px.toPx()
    val mark = Path().apply {
        moveTo(x, y + dy * length)
        lineTo(x, y + dy * radius)
        quadraticTo(x, y, x + dx * radius, y)
        lineTo(x + dx * length, y)
    }
    drawPath(mark, PanelCaption, style = Stroke(3.px.toPx(), cap = StrokeCap.Round))
}

@Composable
private fun RotationTab(state: EditorState, layer: Layer) {
    if (state.settings.legacyRotationDial) {
        LegacyRotationTab(state, layer)
        return
    }
    val angle = layer.rotation
    val turns = (angle / 360f).toInt()
    val rem = angle - turns * 360f
    val wrapped = if (abs(rem) < 0.05f) 0f else rem
    val timing = remember { LongArray(2) }
    val nowLayer by rememberUpdatedState(layer)
    val tick = rememberHaptic(state)
    val context = androidx.compose.ui.platform.LocalContext.current
    Box(
        Modifier.fillMaxSize().holdAndDoubleTap(timing) { state.editSelected { it.withRotation(0f) } }.pointerInput(state) {
            dialGestures(state, { nowLayer }, timing, snaps = true, tick) { rulerTip(context) }
        },
    ) {
        Canvas(Modifier.fillMaxSize()) { drawDial(angle, thick = true) }
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.height(48.px), contentAlignment = Alignment.BottomCenter) {
                if (turns != 0) {
                    Text(
                        "${turns}\u00D7",
                        Modifier.padding(bottom = 10.px),
                        color = Am.OnDarkDim,
                        fontSize = 15.sp,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Box(
                Modifier.height(140.px).widthIn(min = 267.px).clip(PanelShape).background(Am.Field).typeOnDoubleTap {
                    state.keypad = KeypadRequest(listOf(KeypadField(ROTATION_LABEL, angle, "\u00B0")), 0) { v ->
                        state.editSelected { it.withRotation(v[0]) }
                    }
                }.padding(horizontal = 24.px),
                contentAlignment = Alignment.Center,
            ) {
                Text(formatFixed(wrapped, 1).removeSuffix(".0") + "\u00B0", color = Am.Accent, fontSize = 32.5.sp, maxLines = 1, softWrap = false)
            }
            Spacer(Modifier.height(48.px))
        }
    }
}

@Composable
private fun LegacyRotationTab(state: EditorState, layer: Layer) {
    val angle = layer.rotation
    val timing = remember { LongArray(2) }
    val nowLayer by rememberUpdatedState(layer)
    val context = androidx.compose.ui.platform.LocalContext.current
    Box(
        Modifier.fillMaxSize().holdAndDoubleTap(timing) { state.editSelected { it.withRotation(0f) } }.pointerInput(state) {
            dialGestures(state, { nowLayer }, timing, snaps = false, {}) { rulerTip(context) }
        },
    ) {
        Canvas(Modifier.fillMaxSize()) { drawDial(angle, thick = false) }
        Box(
            Modifier.align(Alignment.Center).height(140.px).widthIn(min = 267.px).clip(PanelShape).background(Am.Field).typeOnDoubleTap {
                state.keypad = KeypadRequest(listOf(KeypadField(ROTATION_LABEL, angle, "\u00B0")), 0) { v ->
                    state.editSelected { it.withRotation(v[0]) }
                }
            }.padding(horizontal = 24.px),
            contentAlignment = Alignment.Center,
        ) {
            Text(formatFixed(angle, 1).removeSuffix(".0") + "º", color = Am.Accent, fontSize = 32.5.sp, maxLines = 1, softWrap = false)
        }
    }
}

private const val DIAL_SNAP_STEP = 45f
private const val DIAL_SNAP_HOLD = 3.2f
private const val DIAL_SNAP_BLEND = 7.2f

private fun dialNearestMajor(angle: Float): Float = (angle / DIAL_SNAP_STEP).roundToInt() * DIAL_SNAP_STEP

private fun snapDialStop(angle: Float): Float? {
    val nearest = dialNearestMajor(angle)
    return if (abs(angle - nearest) <= DIAL_SNAP_HOLD) nearest else null
}

private fun snapDialAngle(angle: Float): Float {
    val nearest = dialNearestMajor(angle)
    val diff = angle - nearest
    val dist = abs(diff)
    if (dist <= DIAL_SNAP_HOLD) return nearest
    if (dist < DIAL_SNAP_BLEND) {
        val t = (dist - DIAL_SNAP_HOLD) / (DIAL_SNAP_BLEND - DIAL_SNAP_HOLD)
        return nearest + sign(diff) * (t * DIAL_SNAP_BLEND)
    }
    return angle
}

private const val ROTATION_LABEL = ""

private fun dialAngle(fromCentre: Offset): Float = Math.toDegrees(atan2(-fromCentre.y, fromCentre.x).toDouble()).toFloat()

internal class Sides(val x: Float, val y: Float, val upright: Boolean)

internal fun sidesOf(q: FloatArray): Sides {
    val dx = q[2] - q[0]
    val dy = q[3] - q[1]
    return Sides(hypot(dx, dy), hypot(q[6] - q[0], q[7] - q[1]), abs(dy) > abs(dx) * 1.001f)
}

internal class BoxAt(val sides: Sides, val sx: Float, val sy: Float)

internal fun measureLayerBox(quad: FloatArray, scale: FloatArray): BoxAt = BoxAt(sidesOf(quad), scale[0], scale[1])

internal fun resolveLayerSize(measured: BoxAt, scale: FloatArray): Pair<Float, Float> {
    val x = measured.sides.x * if (measured.sx != 0f) abs(scale[0] / measured.sx) else 1f
    val y = measured.sides.y * if (measured.sy != 0f) abs(scale[1] / measured.sy) else 1f
    return if (measured.sides.upright) y to x else x to y
}

private const val NO_SIDE = 1e-3f

internal fun boxless(kind: String, sides: Sides?) = kind == "nullobj" || sides != null && sides.x < NO_SIDE && sides.y < NO_SIDE

internal fun percentText(scale: Float) = formatFixed(scale * 100f, 1) + "%"

internal fun typedScale(scale: FloatArray, x: Boolean, value: Float, linked: Boolean): FloatArray {
    val i = if (x) 0 else 1
    val other = when {
        !linked -> scale[1 - i]
        scale[i] != 0f -> scale[1 - i] * value / scale[i]
        else -> value
    }
    return if (x) floatArrayOf(value, other) else floatArrayOf(other, value)
}

@Composable
internal fun layerBox(state: EditorState, layer: Layer): Pair<BoxAt?, Pair<Float, Float>?> {
    var measured by remember(layer.id) { mutableStateOf<BoxAt?>(null) }
    LaunchedEffect(layer.id, layer.node) {
        snapshotFlow { state.sampleMs.takeUnless { state.playing } }.collectLatest { sampleMs ->
            if (sampleMs == null) return@collectLatest
            val sampled = state.scene.layerAt(layer.id, sampleMs, drawn = true) ?: return@collectLatest
            measured = state.engine.layerQuad(layer.id, sampleMs)?.let { q -> measureLayerBox(q, sampled.scale) }
        }
    }
    return measured to measured?.let { resolveLayerSize(it, layer.scale) }
}

@Composable
internal fun TransformSummary(state: EditorState, layer: Layer, modifier: Modifier) {
    val (measured, box) = if (layer.kind == "camera") null to null else layerBox(state, layer)
    val rows = transformSummary(layer, measured?.sides, box?.first, box?.second)
    Column(modifier.clipToBounds().padding(horizontal = 16.dp, vertical = 10.dp)) {
        for ((label, value) in rows) Row(Modifier.fillMaxWidth().height(26.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(label), color = Am.OnDarkDim, fontSize = 13.sp, maxLines = 1)
            Text(value, Modifier.weight(1f), color = Am.OnDark, fontSize = 13.sp, maxLines = 1, softWrap = false, textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
}

internal fun transformSummary(layer: Layer, sides: Sides?, width: Float?, height: Float?): List<Pair<Int, String>> {
    val at = layer.location
    val size = when {
        layer.kind == "camera" -> null
        boxless(layer.kind, sides) -> "X ${percentText(layer.scale[0])}   Y ${percentText(layer.scale[1])}"
        width != null && height != null -> "W ${formatFixed(width, 1)}   H ${formatFixed(height, 1)}"
        else -> null
    }
    return listOfNotNull(
        R.string.a11y_tab_move to "X ${formatFixed(at[0], 2)}   Y ${formatFixed(at[1], 2)}   Z ${formatFixed(at[2], 2)}",
        R.string.a11y_tab_rotate to formatFixed(layer.rotation, 1) + "º",
        size?.let { R.string.panel_size to it },
        R.string.a11y_tab_skew to "X ${formatFixed(layer.skew[0], 1)}º   Y ${formatFixed(layer.skew[1], 1)}º",
        if (layer.kind == "camera") null else R.string.a11y_tab_pivot to "X ${formatFixed(layer.pivot[0], 2)}   Y ${formatFixed(layer.pivot[1], 2)}",
    )
}

@Composable
private fun SizeTab(state: EditorState, layer: Layer) {
    val linked = layer.scaleLinked
    var active by remember { mutableIntStateOf(0) }
    val (measured, box) = layerBox(state, layer)
    val percent = boxless(layer.kind, measured?.sides)
    val upright = !percent && measured?.sides?.upright == true
    val (boxW, boxH) = box ?: (0f to 0f)

    fun stretch(factor: Float, isWidth: Boolean, key: Any? = null) = state.editSelected(key) { l ->
        val s = l.scale
        val first = isWidth != upright
        l.withTransform("scale", if (first || linked) s[0] * factor else s[0], if (!first || linked) s[1] * factor else s[1])
    }
    val drag = remember { SizeRuler() }
    fun resize(isWidth: Boolean, key: Any) = state.editSelected(key) { drag.resized(it, isWidth != upright, linked) }
    val widthLabel = stringResource(R.string.transform_width).takeUnless { percent } ?: "X"
    val heightLabel = stringResource(R.string.transform_height).takeUnless { percent } ?: "Y"
    fun openKeypad(isWidth: Boolean) {
        active = if (isWidth) 0 else 1
        if (percent) {
            val field = KeypadField(if (isWidth) widthLabel else heightLabel, layer.scale[if (isWidth) 0 else 1] * 100f, "%")
            state.keypad = KeypadRequest(listOf(field), 0) { v -> state.editSelected { l -> typedScale(l.scale, isWidth, v[0] / 100f, linked).let { l.withTransform("scale", it[0], it[1]) } } }
            return
        }
        val old = if (isWidth) boxW else boxH
        if (box == null || !(old > 0f)) return
        val field = KeypadField(if (isWidth) widthLabel else heightLabel, old)
        state.keypad = KeypadRequest(listOf(field), 0) { v -> if (v[0] > 0f) stretch(v[0] / old, isWidth) }
    }
    fun colour(which: Int) = if (linked || active == which) Am.Accent else Am.OnDark

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.TopCenter).padding(top = 42.px)) {
            Row {
                NumberBox(if (percent) percentText(layer.scale[0]) else formatFixed(boxW, 1), colour(0), Modifier.width(177.px).height(70.px), onSelect = { active = 0 }, once = true) { openKeypad(true) }
                Spacer(Modifier.width(14.px))
                Box(
                    Modifier.size(70.px).clip(PanelShape).background(Am.Inactive).clickable { state.editSelected { it.withScaleLinked(!it.scaleLinked) } },
                    contentAlignment = Alignment.Center,
                ) {
                    PanelIcon(if (linked) PanelIcons.Link else PanelIcons.Unlink, Am.OnDark, size = 58.px, description = stringResource(R.string.a11y_keep_proportions))
                    HoldName(stringResource(R.string.a11y_keep_proportions))
                }
                Spacer(Modifier.width(14.px))
                NumberBox(if (percent) percentText(layer.scale[1]) else formatFixed(boxH, 1), colour(1), Modifier.width(177.px).height(70.px), onSelect = { active = 1 }, once = true) { openKeypad(false) }
            }
            Row(Modifier.height(23.px)) {
                Caption(widthLabel, Modifier.width(177.px).fillMaxHeight())
                Spacer(Modifier.width(98.px))
                Caption(heightLabel, Modifier.width(177.px).fillMaxHeight())
            }
        }
        for (which in if (linked) 0..0 else 0..1) {
            key(linked, which) {
                RulerSpinner(
                    colour(which),
                    onDrag = { dx -> drag.travel += dx; resize(which == 0, "size-$which") },
                    onEnd = { state.endGesture() },
                    modifier = when {
                        linked -> Modifier.padding(top = 160.px).fillMaxWidth().height(378.px)
                        which == 0 -> Modifier.padding(top = 137.px).fillMaxWidth().height(194.px)
                        else -> Modifier.padding(top = 345.px).fillMaxWidth().height(193.px)
                    },
                    onStart = {
                        active = which
                        drag.begin(state.selected)
                    },
                    onReset = {
                        state.editSelected { l ->
                            val s = l.scale
                            l.withTransform("scale", if (linked || which == 0) 1f else s[0], if (linked || which == 1) 1f else s[1])
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SkewTab(state: EditorState, layer: Layer) {
    var active by remember { mutableIntStateOf(0) }
    val skew = layer.skew
    val xSkew = stringResource(R.string.transform_x_skew)
    val ySkew = stringResource(R.string.transform_y_skew)
    fun openKeypad(which: Int) {
        active = which
        val fields = listOf(KeypadField(xSkew, skew[0], "\u00B0"), KeypadField(ySkew, skew[1], "\u00B0"))
        state.keypad = KeypadRequest(fields, which) { v -> state.editSelected { it.withSkew(v[0], v[1]) } }
    }
    fun colour(which: Int) = if (active == which) Am.Accent else Am.OnDark

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.TopCenter).padding(top = 42.px)) {
            Row {
                NumberBox(formatFixed(skew[0], 1) + "º", colour(0), Modifier.width(177.px).height(70.px), onSelect = { active = 0 }) { openKeypad(0) }
                Spacer(Modifier.width(14.px))
                NumberBox(formatFixed(skew[1], 1) + "º", colour(1), Modifier.width(177.px).height(70.px), onSelect = { active = 1 }) { openKeypad(1) }
            }
            Row(Modifier.height(23.px)) {
                Caption(xSkew, Modifier.width(177.px).fillMaxHeight())
                Spacer(Modifier.width(14.px))
                Caption(ySkew, Modifier.width(177.px).fillMaxHeight())
            }
        }
        for (which in 0..1) {
            RulerSpinner(
                colour(which),
                onDrag = { dx ->
                    val d = dx * DEGREES_PER_DP
                    state.editSelected(key = "skew-$which") { l ->
                        val s = l.skew
                        l.withSkew(if (which == 0) s[0] + d else s[0], if (which == 1) s[1] + d else s[1])
                    }
                },
                onEnd = { state.endGesture() },
                modifier = Modifier.padding(top = (if (which == 0) 137 else 345).px).fillMaxWidth().height((if (which == 0) 194 else 193).px),
                onStart = { active = which },
                onReset = { state.editSelected { l -> l.skew.let { s -> l.withSkew(if (which == 0) 0f else s[0], if (which == 1) 0f else s[1]) } } },
            )
        }
    }
}

private const val DEGREES_PER_DP = 0.25f

@Composable
private fun TiltTab(state: EditorState, layer: Layer, turn: Turn?) {
    if (turn != null) TurnHook(state, turn)
    var active by remember { mutableIntStateOf(0) }
    val tilt = layer.tilt
    val labels = listOf(stringResource(R.string.tilt_x_rotation), stringResource(R.string.tilt_y_rotation))
    fun openKeypad(which: Int) {
        active = which
        state.keypad = KeypadRequest(labels.mapIndexed { i, label -> KeypadField(label, tilt[i], "\u00B0") }, which) { v -> state.editSelected { it.withTilt(v[0], v[1]) } }
    }
    fun colour(which: Int) = if (active == which) Am.Accent else Am.OnDark

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.TopCenter).padding(top = 42.px)) {
            Row {
                NumberBox(formatFixed(tilt[0], 1) + "º", colour(0), Modifier.width(177.px).height(70.px), onSelect = { active = 0 }) { openKeypad(0) }
                Spacer(Modifier.width(14.px))
                NumberBox(formatFixed(tilt[1], 1) + "º", colour(1), Modifier.width(177.px).height(70.px), onSelect = { active = 1 }) { openKeypad(1) }
            }
            Row(Modifier.height(23.px)) {
                Caption(labels[0], Modifier.width(177.px).fillMaxHeight())
                Spacer(Modifier.width(14.px))
                Caption(labels[1], Modifier.width(177.px).fillMaxHeight())
            }
        }
        for (which in 0..1) {
            RulerSpinner(
                colour(which),
                onDrag = { dx ->
                    val d = dx * TILT_PER_DP
                    state.editSelected(key = "tilt-$which") { l ->
                        val t = l.tilt
                        l.withTilt(if (which == 0) t[0] + d else t[0], if (which == 1) t[1] + d else t[1])
                    }
                },
                onEnd = { state.endGesture() },
                modifier = Modifier.padding(top = (if (which == 0) 137 else 345).px).fillMaxWidth().height((if (which == 0) 194 else 193).px),
                onStart = { active = which },
                onReset = { state.editSelected { l -> l.tilt.let { t -> l.withTilt(if (which == 0) 0f else t[0], if (which == 1) 0f else t[1]) } } },
            )
        }
    }
}

private const val TILT_PER_DP = 0.5f

internal class PivotFrame(val world: android.graphics.Matrix, val box: FloatArray?) {
    fun local(at: Pt, v: Pt): Pt? {
        val o = world.map(at)
        val a = world.map(Pt(at.x + 1f, at.y)) - o
        val b = world.map(Pt(at.x, at.y + 1f)) - o
        val det = a.x * b.y - a.y * b.x
        if (!(abs(det) > 1e-6f) || !det.isFinite()) return null
        return Pt((v.x * b.y - v.y * b.x) / det, (a.x * v.y - a.y * v.x) / det)
    }
}

internal fun pivotFrame(matrix: FloatArray, quad: FloatArray?): PivotFrame {
    val world = android.graphics.Matrix().apply { setValues(matrix.copyOfRange(0, 9)) }
    val inverse = android.graphics.Matrix()
    if (quad == null || !world.invert(inverse)) return PivotFrame(world, null)
    val local = quad.copyOf().also { inverse.mapPoints(it) }
    val xs = floatArrayOf(local[0], local[2], local[4], local[6])
    val ys = floatArrayOf(local[1], local[3], local[5], local[7])
    return PivotFrame(world, floatArrayOf(xs.min(), ys.min(), xs.max(), ys.max()))
}

@Composable
private fun PivotTab(state: EditorState, layer: Layer, onFlip: (() -> Unit)?) {
    val at = layer.pivot
    val frame = pivotHandle(state, layer)
    val now by rememberUpdatedState(layer)
    val seen by rememberUpdatedState(frame)
    fun openKeypad(active: Int) {
        val fields = listOf(KeypadField("X", at[0], min = -PIVOT_LIMIT, max = PIVOT_LIMIT), KeypadField("Y", at[1], min = -PIVOT_LIMIT, max = PIVOT_LIMIT))
        state.keypad = KeypadRequest(fields, active) { v -> state.setPivot(v[0], v[1]) }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val timing = remember { LongArray(2) }
    Box(
        Modifier.fillMaxSize().holdAndDoubleTap(timing, FlipSlop, onFlip).then(app.absentmotion.platform.dragPastEdge()).pointerInput(state) {
            pivotGestures(state, { now }, { seen }, timing) { rulerTip(context) }
        },
    ) {
        TrackpadCorners()
        Column(Modifier.align(Alignment.Center).padding(bottom = 150.px), horizontalAlignment = Alignment.CenterHorizontally) {
            TrackpadHint(stringResource(R.string.drag_here_to_move_the_pivot), Modifier)
            if (onFlip != null) FlipHint(stringResource(if (deskLayout) R.string.transform_double_click_layer else R.string.transform_double_tap_layer))
        }
        Column(Modifier.align(Alignment.TopCenter).padding(top = 17.px)) {
            Row(Modifier.width(354.px).height(70.px).clip(PanelShape).background(Am.Field)) {
                ValueCell(formatFixed(at[0], 2), Am.Accent, Modifier.weight(1f), "X") { openKeypad(0) }
                ValueCell(formatFixed(at[1], 2), Am.Accent, Modifier.weight(1f), "Y") { openKeypad(1) }
            }
            Row(Modifier.height(23.px)) {
                Caption("X", Modifier.width(177.px).fillMaxHeight())
                Caption("Y", Modifier.width(177.px).fillMaxHeight())
            }
        }
        val box = frame?.box
        val names = PivotCells.map { stringResource(it) }
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 40.px)) {
            for (row in 0..2) {
                Row {
                    for (col in 0..2) {
                        val x = box?.let { it[0] + (it[2] - it[0]) * col / 2f }
                        val y = box?.let { it[1] + (it[3] - it[1]) * row / 2f }
                        val here = x != null && y != null && abs(x - at[0]) < 0.01f && abs(y - at[1]) < 0.01f
                        val press = remember { MutableInteractionSource() }
                        Box(
                            Modifier.size(72.px).then(if (x != null && y != null) Modifier.clickable(press, null, role = Role.Button) { state.setPivot(x, y) } else Modifier.dimmed())
                                .semantics { contentDescription = names[row * 3 + col]; selected = here }.padding(5.px).pressShape(press, PanelShape).background(if (here) PanelDark else Am.Field),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.size(14.px).clip(androidx.compose.foundation.shape.CircleShape).background(if (here) Am.Accent else Am.OnDark))
                            if (x != null && y != null) HoldName(names[row * 3 + col])
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun pivotHandle(state: EditorState, layer: Layer): PivotFrame? {
    val at = layer.pivot
    var frame by remember { mutableStateOf<PivotFrame?>(null) }
    LaunchedEffect(layer.id, layer.node) {
        snapshotFlow { state.timeMs.takeUnless { state.playing } }.collectLatest { timeMs ->
            if (timeMs == null) return@collectLatest
            val m = state.engine.layerMatrix(layer.id, timeMs)
            frame = m?.let { pivotFrame(it, state.engine.layerQuad(layer.id, timeMs)) }
        }
    }
    SideEffect {
        state.layerPoints = if (!layer.activeAt(state.sampleMs)) null else LayerPoints(listOf(Pt(at[0], at[1])), 0, pivot = true) { _, p -> state.setPivot(p.x, p.y, "pivot-drag") }
    }
    DisposableEffect(Unit) { onDispose { state.layerPoints = null } }
    return frame
}

internal val PivotCells = listOf(
    R.string.a11y_pivot_top_left, R.string.a11y_pivot_top, R.string.a11y_pivot_top_right,
    R.string.a11y_pivot_left, R.string.a11y_pivot_center, R.string.a11y_pivot_right,
    R.string.a11y_pivot_bottom_left, R.string.a11y_pivot_bottom, R.string.a11y_pivot_bottom_right,
)

private val FlipSlop = 20.dp

@Composable
private fun FlipHint(text: String) {
    Text(text, Modifier.padding(top = 4.dp, start = 8.dp, end = 8.dp), color = PanelCaption.copy(alpha = 0.7f), maxLines = 1, textAlign = TextAlign.Center, fontSize = 11.sp)
}

@Composable
private fun AxesTab(state: EditorState, layer: Layer, turn: Turn) {
    var axis by remember(layer.id) { mutableIntStateOf(2) }
    SideEffect { state.keyTarget = turn.target(axis) }
    TurnHook(state, turn)
    val values = turn.values(layer)
    val labels = listOf(stringResource(R.string.tilt_x_rotation), stringResource(R.string.tilt_y_rotation), stringResource(R.string.tilt_z_rotation))
    fun openKeypad(which: Int) {
        axis = which
        state.keypad = KeypadRequest(labels.mapIndexed { i, label -> KeypadField(label, values[i], "\u00B0") }, which) { v ->
            state.editSelected { turn.withValues(it, v.toFloatArray()) }
        }
    }
    fun colour(which: Int) = if (turn.linked(which, axis)) Am.Accent else Am.OnDark
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.TopCenter).padding(top = 17.px)) {
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(20.px)) {
                for (i in 0..2) NumberBox(formatFixed(values[i], 1) + "º", colour(i), Modifier.width(177.px).height(70.px), fontSize = 13.5f, onSelect = { axis = i }) { openKeypad(i) }
            }
            Row(Modifier.height(23.px), androidx.compose.foundation.layout.Arrangement.spacedBy(20.px)) {
                for (label in labels) Caption(label, Modifier.width(177.px).fillMaxHeight())
            }
        }
        for (which in 0..2) {
            Box(Modifier.padding(top = (122 + which * 139).px).fillMaxWidth().height(137.px)) {
                RulerSpinner(
                    colour(which),
                    onDrag = { dx ->
                        state.editSelected(key = "axis-$which") { l ->
                            val v = turn.values(l)
                            v[which] += dx * TILT_PER_DP
                            turn.withValues(l, v)
                        }
                    },
                    onEnd = { state.endGesture() },
                    modifier = Modifier.fillMaxSize(),
                    onStart = { axis = which },
                    onReset = { state.editSelected { l -> turn.values(l).let { v -> v[which] = turn.default(which); turn.withValues(l, v) } } },
                )
                Text("XYZ"[which].toString(), Modifier.align(Alignment.CenterStart).padding(start = 22.px), color = if (turn.linked(which, axis)) Am.Accent else PanelCaption, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun TrackpadHint(text: String, modifier: Modifier) {
    Text(
        text, modifier.padding(horizontal = 8.dp), color = PanelCaption, maxLines = 2, textAlign = TextAlign.Center, lineHeight = 17.sp,
        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(9.sp, 15.sp, 0.5.sp),
    )
}

internal class MoveDrag(val state: EditorState, layer: Layer, private val tick: (HapticFeedbackType) -> Unit, val timing: LongArray = LongArray(2), private val ended: () -> Unit) {
    var now by mutableStateOf(layer)
    var padNow by mutableStateOf(MovePadState())
    var turnNow by mutableStateOf<Turn?>(null)
    var canTiltNow by mutableStateOf(true)
    var deep by mutableStateOf(false)
    var box: FloatArray? = null
    var others = emptyList<SnapOther>()

    private fun start() = state.scene.snapAxesFor(now, state.sampleMs, box, others)

    suspend fun PointerInputScope.drags() {
        var axes = SnapAxis(emptyList()) to SnapAxis(emptyList())
        var origin = now.spot
        var from = now
        var free = false
        var rotOrigin = FloatArray(3)
        var travel = Offset.Zero
        var shown = Offset.Zero
        var scale = 1f
        fun done() { state.snapGuides = emptyList(); state.endGesture(); ended() }
        detectDragGestures(
            onDragStart = {
                scale = 0f
                from = now
                origin = now.spot
                free = now.orbits || state.settings.moveOwnAxes
                rotOrigin = turnNow?.values(now) ?: FloatArray(3)
                travel = Offset.Zero
                shown = Offset.Zero
                val posXY = !free && if (turnNow == null) !deep else (padNow.group == MovePadGroup.Position && (padNow.x || padNow.y))
                axes = if (state.playing || !posXY) SnapAxis(emptyList()) to SnapAxis(emptyList()) else start()
                state.snapGuides = if (state.playing || !posXY) emptyList() else {
                    val useX = turnNow == null || padNow.x
                    val useY = turnNow == null || padNow.y
                    (if (useX) axes.first.guidesAt(0f) else emptyList()) + (if (useY) axes.second.guidesAt(0f) else emptyList())
                }
            },
            onDragEnd = ::done, onDragCancel = ::done,
        ) { change, drag ->
            change.consume()
            if (scale == 0f) scale = if (timing.heldBeforeMoving(change.uptimeMillis, viewConfiguration.longPressTimeoutMillis)) FINE_FACTOR else 1f
            val activeTurn = turnNow
            if (activeTurn != null && padNow.group == MovePadGroup.Rotation) {
                travel += drag / density * scale
                val delta = movePadRotationDelta(padNow, travel.x, travel.y, canTiltNow)
                val next = floatArrayOf(rotOrigin[0] + delta[0], rotOrigin[1] + delta[1], rotOrigin[2] + delta[2])
                state.editSelected(key = "move-rot") { l -> activeTurn.withValues(l, next) }
                return@detectDragGestures
            }
            if (if (activeTurn == null) deep else padNow.z) {
                travel += drag / density * scale
                val next = state.scene.steered(from, origin, 0f, 0f, -travel.y, free)
                state.editSelected(key = "move-z") { l ->
                    if (l.orbits) l.withSpot(next[0], next[1], next[2])
                    else writeLocation(l, free && abs(next[0] - l.location[0]) >= 1e-4f, free && abs(next[1] - l.location[1]) >= 1e-4f, true, next[0], next[1], next[2])
                }
                return@detectDragGestures
            }
            val useX = activeTurn == null || padNow.x
            val useY = activeTurn == null || padNow.y
            travel += drag / density * scale
            val dx = if (useX) travel.x else 0f
            val dy = if (useY) travel.y else 0f
            if (free) {
                val next = state.scene.steered(from, origin, dx, dy, 0f, true)
                state.editSelected(key = "move") { l ->
                    if (l.orbits) l.withSpot(next[0], next[1], next[2])
                    else writeLocation(l, useX, useY, false, next[0], next[1], next[2])
                }
                return@detectDragGestures
            }
            val snapped = if (state.playing) Offset(dx, dy) else Offset(if (useX) axes.first.map(dx) else 0f, if (useY) axes.second.map(dy) else 0f)
            val step = snapped - shown
            shown = snapped
            val guides = if (state.playing) emptyList() else (if (useX && step.x == 0f) axes.first.guidesAt(snapped.x) else emptyList()) +
                (if (useY && step.y == 0f) axes.second.guidesAt(snapped.y) else emptyList())
            if (guides.any { it !in state.snapGuides }) tick(HapticFeedbackType.SegmentTick)
            state.snapGuides = if (state.playing) emptyList() else guides
            if (step != Offset.Zero) state.editSelected(key = "move") { l ->
                writeLocation(
                    l,
                    useX,
                    useY,
                    false,
                    if (useX) origin[0] + snapped.x else l.location[0],
                    if (useY) origin[1] + snapped.y else l.location[1],
                    l.location[2],
                )
            }
        }
    }
}

@Composable
internal fun FollowSnaps(state: EditorState, layer: Layer, pad: MoveDrag) {
    LaunchedEffect(layer.id, state.scene.node) {
        snapshotFlow { state.timeMs.takeUnless { state.playing } }.collectLatest { timeMs ->
            if (timeMs == null) return@collectLatest
            kotlinx.coroutines.delay(120)
            val active = state.scene.layers.filter { it.id != layer.id && it.kind != "audio" && it.activeAt(state.sampleMs) }
            val bounds = state.engine.layerBounds(active.map { it.id }.toLongArray(), timeMs)
            pad.others = active.mapIndexed { i, o ->
                val at = state.scene.place(o, state.sampleMs)
                SnapOther(at.x, at.y, bounds.getOrNull(i))
            }
        }
    }
    LaunchedEffect(layer.node) { snapshotFlow { state.timeMs.takeUnless { state.playing } }.collectLatest { timeMs -> if (timeMs != null) pad.box = state.engine.layerBounds(layer.id, timeMs) } }
    DisposableEffect(Unit) { onDispose { state.snapGuides = emptyList() } }
}

internal fun DrawScope.drawMovePadGuide(guide: MovePadAxisGuide) {
    val color = Am.Accent.copy(alpha = 0.75f)
    val stroke = 1.75.dp.toPx()
    val arrow = 5.dp.toPx()
    val pad = stroke
    if (guide == MovePadAxisGuide.Horizontal) {
        val y = size.height / 2f
        val left = pad
        val right = size.width - pad
        drawLine(color, Offset(left, y), Offset(right, y), stroke, StrokeCap.Round)
        drawLine(color, Offset(left, y), Offset(left + arrow, y - arrow), stroke, StrokeCap.Round)
        drawLine(color, Offset(left, y), Offset(left + arrow, y + arrow), stroke, StrokeCap.Round)
        drawLine(color, Offset(right, y), Offset(right - arrow, y - arrow), stroke, StrokeCap.Round)
        drawLine(color, Offset(right, y), Offset(right - arrow, y + arrow), stroke, StrokeCap.Round)
    } else {
        val x = size.width / 2f
        val top = pad
        val bottom = size.height - pad
        drawLine(color, Offset(x, top), Offset(x, bottom), stroke, StrokeCap.Round)
        drawLine(color, Offset(x, top), Offset(x - arrow, top + arrow), stroke, StrokeCap.Round)
        drawLine(color, Offset(x, top), Offset(x + arrow, top + arrow), stroke, StrokeCap.Round)
        drawLine(color, Offset(x, bottom), Offset(x - arrow, bottom - arrow), stroke, StrokeCap.Round)
        drawLine(color, Offset(x, bottom), Offset(x + arrow, bottom - arrow), stroke, StrokeCap.Round)
    }
}

internal fun DrawScope.drawTrackpadCorners() {
    val far = 718.5f
    val near = 24.5f
    val bottom = 537.5f
    corner(near, near, 1f, 1f)
    corner(far, near, -1f, 1f)
    corner(near, bottom, 1f, -1f)
    corner(far, bottom, -1f, -1f)
}

internal suspend fun PointerInputScope.dialGestures(state: EditorState, layer: () -> Layer, timing: LongArray, snaps: Boolean, tick: (HapticFeedbackType) -> Unit, ended: () -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        val centre = Offset(size.width / 2f, size.height / 2f)
        var last = dialAngle(down.position - centre)
        var fine: Boolean? = null
        var rawAngle = layer().rotation
        var appliedAngle = rawAngle
        var lastStop = snapDialStop(rawAngle)
        drag(down.id) { change ->
            if (fine == null && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                fine = timing.heldBeforeMoving(change.uptimeMillis, viewConfiguration.longPressTimeoutMillis)
            }
            val now = dialAngle(change.position - centre)
            var delta = now - last
            if (delta > 180f) delta -= 360f else if (delta < -180f) delta += 360f
            last = now
            change.consume()
            if (fine == true) delta *= FINE_FACTOR
            if (delta != 0f) {
                rawAngle += delta
                val targetAngle = if (fine == true || !snaps) rawAngle else snapDialAngle(rawAngle)
                val stop = if (fine == true || !snaps) null else snapDialStop(rawAngle)
                if (stop != null && stop != lastStop) tick(HapticFeedbackType.SegmentTick)
                lastStop = stop
                val step = targetAngle - appliedAngle
                if (step != 0f) {
                    appliedAngle = targetAngle
                    state.editSelected(key = "rotate") { l -> l.withRotation(l.rotation + step) }
                }
            }
        }
        state.endGesture()
        if (fine != null) ended()
    }
}

internal fun DrawScope.drawDial(angle: Float, thick: Boolean) {
    val centre = Offset(size.width / 2f, size.height / 2f)
    val radius = 227.px.toPx()
    drawCircle(Am.Well, radius, centre, style = Stroke((if (thick) 16 else 7).px.toPx()))
    val sweep = if (abs(angle) >= 360f) 360f else -(angle % 360f)
    if (sweep != 0f) {
        drawArc(
            PanelGreen, startAngle = 0f, sweepAngle = sweep, useCenter = false,
            topLeft = centre - Offset(radius, radius), size = Size(radius * 2, radius * 2),
            style = if (thick) Stroke(16.px.toPx(), cap = StrokeCap.Round) else Stroke(6.px.toPx()),
        )
    }
    val radians = Math.toRadians(angle.toDouble())
    val knob = centre + Offset((radius * cos(radians)).toFloat(), (-radius * sin(radians)).toFloat())
    drawCircle(Color.Black.copy(alpha = 0.25f), 49.px.toPx(), knob + Offset(0f, 2.px.toPx()))
    drawCircle(Am.OnDark, 49.px.toPx(), knob)
}

internal suspend fun PointerInputScope.pivotGestures(state: EditorState, layer: () -> Layer, frame: () -> PivotFrame?, timing: LongArray, ended: () -> Unit) {
    var origin = Pt(0f, 0f)
    var travel = Offset.Zero
    var scale = 1f
    fun done() { state.endGesture(); ended() }
    detectDragGestures(
        onDragStart = {
            scale = 0f
            origin = layer().pivot.let { Pt(it[0], it[1]) }
            travel = Offset.Zero
        },
        onDragEnd = ::done, onDragCancel = ::done,
    ) { change, drag ->
        change.consume()
        if (scale == 0f) scale = if (timing.heldBeforeMoving(change.uptimeMillis, viewConfiguration.longPressTimeoutMillis)) FINE_FACTOR else 1f
        travel += drag / density * scale
        val local = frame()?.local(origin, Pt(travel.x, travel.y)) ?: return@detectDragGestures
        state.setPivot(origin.x + local.x, origin.y + local.y, "pivot-pad")
    }
}

internal class SizeRuler {
    private var x = 1f
    private var y = 1f
    var travel = 0f

    fun begin(layer: Layer?) {
        layer?.scale?.let { x = it[0]; y = it[1] }
        travel = 0f
    }

    fun resized(layer: Layer, first: Boolean, linked: Boolean): Layer {
        val ref = if (linked) maxOf(abs(x), abs(y)) else abs(if (first) x else y)
        val factor = RulerMath.scale(ref, travel) / ref.coerceAtLeast(1e-4f)
        val fromZero = if (ref < 1e-4f) (travel * 0.01f).coerceAtLeast(0f) else null
        val s = layer.scale
        return layer.withTransform("scale", if (first || linked) fromZero ?: (x * factor) else s[0], if (!first || linked) fromZero ?: (y * factor) else s[1])
    }
}
