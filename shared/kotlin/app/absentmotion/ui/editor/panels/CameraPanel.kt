package app.absentmotion.ui.editor.panels

import app.absentmotion.ui.editor.deskSp
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.ui.editor.deskVerticalScroll
import app.absentmotion.model.finiteFloat
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.KeyTarget
import app.absentmotion.editor.place
import app.absentmotion.editor.KeypadField
import app.absentmotion.editor.KeypadRequest
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.XmlNode
import app.absentmotion.editor.lookTarget
import app.absentmotion.editor.lookTargets
import app.absentmotion.editor.withOrbitFromHere
import app.absentmotion.editor.withOrbitTurning
import app.absentmotion.model.CameraOrbit
import app.absentmotion.model.formatFloats
import app.absentmotion.model.orbitPlace
import app.absentmotion.model.orbitTurns
import app.absentmotion.model.orbits
import app.absentmotion.model.withOrbit
import app.absentmotion.model.withSpot
import app.absentmotion.model.cameraFov
import app.absentmotion.model.cameraFovOf
import app.absentmotion.model.cameraFovScaled
import app.absentmotion.model.cameraFrame
import app.absentmotion.model.cameraZoomOf
import app.absentmotion.model.formatNumber
import app.absentmotion.model.parseColor
import app.absentmotion.model.valueAt
import app.absentmotion.model.withCameraFov
import app.absentmotion.model.withCameraFrameScaled
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Swap
import app.absentmotion.ui.theme.fadeBackground
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan
import androidx.compose.ui.res.stringResource
import app.absentmotion.R

internal class CameraField(@StringRes val label: Int, val path: String, val default: Float, val perDp: Float, val min: Float, val max: Float, val decimals: Int, val unit: String = "") {
    val ref = PropRef(PropRef.Kind.Child, path)
}

internal val CameraAngle = CameraField(R.string.camerapanel_view_angle, "fov", 60f, 0.2f, 0.1f, 179.9f, 1, "º")
internal val CameraZoom = CameraField(R.string.camerapanel_zoom, "fov", 60f, 0f, 0f, 0f, 0)
internal val CameraFocusDistance = CameraField(R.string.camerapanel_focus_distance, "focus-blur/distance", 500f, 5f, 0f, 100000f, 0)
internal val CameraDepthOfField = CameraField(R.string.camerapanel_depth_of_field, "focus-blur/depth-of-field", 100f, 2f, 0f, 100000f, 0)
internal val CameraBlurStrength = CameraField(R.string.camerapanel_blur_strength, "focus-blur/strength", 0.5f, 0.01f, 0f, 10f, 2)
internal val CameraFogColor = PropRef(PropRef.Kind.Child, "fog/color")
internal val CameraFogNear = CameraField(R.string.camerapanel_near, "fog/near-z", 0f, 5f, 0f, 100000f, 0)
internal val CameraFogFar = CameraField(R.string.camerapanel_far, "fog/far-z", 500f, 5f, 0f, 100000f, 0)

internal val CameraTabs = listOf(R.string.camerapanel_tab_camera_view, R.string.camerapanel_focus_blur, R.string.camerapanel_fog)
internal val CameraFogSwatches = listOf(0xFFFFFFFF, 0xFFC8CCD8, 0xFF8D90A0, 0xFF000000, 0xFF1E2239, 0xFFF5A623, 0xFFE2574C, 0xFF48C3F5)
private val RowHeight = 40.dp
private val BoxWidth = 76.dp

internal fun Layer.number(f: CameraField): Float = element(f.ref)?.valueAt(t)?.finiteFloat() ?: f.default

internal fun Layer.blockOn(name: String): Boolean = node.child(name)?.let { it["enabled"] != "false" } == true

internal fun Layer.withBlock(name: String, on: Boolean): Layer =
    copy(node = node.withChild(name, (node.child(name) ?: XmlNode(name)).with("enabled", if (on) null else "false")))

internal fun cameraRows(tab: Int): List<CameraField> = when (tab) { 0 -> listOf(CameraAngle, CameraZoom); 1 -> listOf(CameraFocusDistance, CameraDepthOfField, CameraBlurStrength); else -> listOf(CameraFogNear, CameraFogFar) }

internal fun cameraTarget(layer: Layer, tab: Int, active: Int, orbiting: Boolean): KeyTarget? {
    val rows = cameraRows(tab)
    val target = rows.getOrNull(active.coerceAtMost(rows.lastIndex))
    return if (tab == 0 && orbiting && layer.orbits) KeyTarget(CameraOrbit, formatFloats(layer.orbitPlace)) else target?.let { KeyTarget(it.ref, formatNumber(it.default)) }
}

internal fun cameraWrite(state: EditorState, f: CameraField, gesture: Boolean, value: (Float) -> Float) {
    state.editSelected(if (gesture) "camera-${f.path}" else null) { l -> l.withValue(f.ref, formatNumber(value(l.number(f)).coerceIn(f.min, f.max))) }
}

internal fun cameraWriteZoom(state: EditorState, size: Int, gesture: Boolean, zoom: (Float) -> Float) {
    val lo = cameraZoomOf(CameraAngle.max, size)
    val hi = cameraZoomOf(CameraAngle.min, size)
    cameraWrite(state, CameraAngle, gesture) { fov -> cameraFovOf(zoom(cameraZoomOf(fov, size)).coerceIn(lo, hi), size) }
}

@Composable
internal fun CameraPanel(state: EditorState, layer: Layer, modifier: Modifier = Modifier) {
    var tab by remember { mutableIntStateOf(0) }
    var active by remember { mutableIntStateOf(0) }
    var orbiting by remember { mutableStateOf(false) }
    val size = max(state.scene.width, state.scene.height)
    val perspective = layer.node["type"] != "orthographic"

    val rows = cameraRows(tab)
    SideEffect { state.keyTarget = cameraTarget(layer, tab, active, orbiting) }

    fun write(f: CameraField, gesture: Boolean, value: (Float) -> Float) = cameraWrite(state, f, gesture, value)
    fun writeZoom(gesture: Boolean, zoom: (Float) -> Float) = cameraWriteZoom(state, size, gesture, zoom)

    Column(modifier) {
        Row(Modifier.fillMaxWidth().height(34.dp)) {
            CameraTabs.forEachIndexed { i, name ->
                Box(
                    Modifier.weight(1f).fillMaxHeight().clickable { tab = i; active = 0 }.fadeBackground(tab == i, PanelDark),
                    contentAlignment = Alignment.Center,
                ) { Text(stringResource(name), Modifier.padding(horizontal = 3.dp), color = if (tab == i) Am.Accent else Am.OnDark, maxLines = 1, softWrap = false, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(8.sp, 13.sp, 0.5.sp)) }
            }
        }
        Swap(tab, Modifier.fillMaxSize(), rise = 0.dp) {
            Column(Modifier.fillMaxSize().deskVerticalScroll()) {
                when (tab) {
                    0 -> {
                        SwitchRow(stringResource(R.string.depth_order), state.scene.depthOrder) { on -> state.edit { it.withDepthOrder(on) } }
                        val desk = deskLayout
                        @Composable fun SortRow() {
                            if (state.scene.depthOrder) Row(Modifier.fillMaxWidth().height(RowHeight).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.depth_sort), Modifier.weight(1f), color = Am.OnDark, fontSize = 14.sp, maxLines = 1)
                                Choice(stringResource(R.string.depth_sort_layer), !state.scene.pieceOrder, Modifier.width(96.dp)) { state.edit { it.withPieceOrder(false) } }
                                Spacer(Modifier.width(6.dp))
                                Choice(stringResource(R.string.depth_sort_piece), state.scene.pieceOrder, Modifier.width(96.dp)) { state.edit { it.withPieceOrder(true) } }
                            }
                        }
                        if (!desk) SortRow()
                        val angle = layer.number(CameraAngle)
                        Row(Modifier.fillMaxWidth().height(RowHeight * 2).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            ViewCone(angle, perspective, Modifier.weight(1f).fillMaxHeight().padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp))
                            Column(Modifier.width(150.dp)) {
                                Choice(stringResource(R.string.camerapanel_perspective), perspective, Modifier.fillMaxWidth()) { state.editSelected { it.copy(node = it.node.with("type", "perspective")) } }
                                Spacer(Modifier.height(6.dp))
                                Choice(stringResource(R.string.camerapanel_orthographic), !perspective, Modifier.fillMaxWidth()) { state.editSelected { it.copy(node = it.node.with("type", "orthographic")) } }
                            }
                        }
                        val angleLabel = stringResource(CameraAngle.label)
                        val zoomLabel = stringResource(CameraZoom.label)
                        NumberRow(angleLabel, formatFixed(angle, 1) + "º", active == 0 && !orbiting, perspective, { d -> active = 0; orbiting = false; write(CameraAngle, true) { it + d * CameraAngle.perDp } }, { state.endGesture() }, { active = 0; orbiting = false },
                            { active = 0; orbiting = false; state.askNumber(angleLabel, angle, CameraAngle.unit, CameraAngle.min, CameraAngle.max) { v -> write(CameraAngle, false) { v } } })
                        val zoom = cameraZoomOf(angle, size)
                        NumberRow(zoomLabel, "${zoom.toInt()}", active == 1 && !orbiting, true, { d -> active = 1; orbiting = false; writeZoom(true) { it + d * size / 200f } }, { state.endGesture() }, { active = 1; orbiting = false },
                            { active = 1; orbiting = false; state.askNumber(zoomLabel, zoom, "", cameraZoomOf(CameraAngle.max, size), cameraZoomOf(CameraAngle.min, size)) { v -> if (v != zoom) writeZoom(false) { v } } })
                        if (desk) SortRow()
                        LookAtRows(state, layer, orbiting) { orbiting = it }
                        SwitchRow(stringResource(R.string.preview_3d_space), state.spaceView != null) { state.toggleSpaceView() }
                    }
                    1 -> {
                        SwitchRow(stringResource(R.string.camerapanel_focus_blur), layer.blockOn("focus-blur")) { on -> state.editSelected { it.withBlock("focus-blur", on) } }
                        val plane = state.scene.place(layer, state.sampleMs).z + layer.number(CameraFocusDistance)
                        FieldRows(state, layer, rows, active, layer.blockOn("focus-blur"), { active = it }, ::write,
                            note = { f -> if (f === CameraFocusDistance) stringResource(R.string.camerapanel_focus_plane, formatFixed(plane, 0)) else null })
                    }
                    else -> {
                        SwitchRow(stringResource(R.string.camerapanel_fog), layer.blockOn("fog")) { on -> state.editSelected { it.withBlock("fog", on) } }
                        val on = layer.blockOn("fog")
                        val colour = parseColor(layer.element(CameraFogColor)?.valueAt(layer.t)) ?: 0xFFFFFFFF.toInt()
                        Row(Modifier.fillMaxWidth().height(RowHeight).padding(horizontal = 8.dp).alpha(if (on) 1f else 0.35f), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.color), Modifier.width(96.dp), color = Am.OnDark, fontSize = 14.sp, maxLines = 1)
                            CameraFogSwatches.forEach { argb ->
                                val c = argb.toInt()
                                Box(
                                    Modifier.padding(end = 4.dp).size(22.dp).clip(PanelShape).background(Color(c)).buttonLabel(colourText(c))
                                        .clickable(enabled = on) { state.setColour(CameraFogColor, c) },
                                ) { if (c == colour) Box(Modifier.align(Alignment.Center).size(8.dp).clip(PanelShape).background(textOn(c))) }
                            }
                        }
                        FieldRows(state, layer, rows, active, on, { active = it }, ::write)
                    }
                }
            }
        }
    }
}

@Composable
private fun LookAtRows(state: EditorState, layer: Layer, active: Boolean, choose: (Boolean) -> Unit) {
    val target = state.scene.lookTarget(layer)
    var open by remember(layer.id) { mutableStateOf(false) }
    val none = stringResource(R.string.none)
    Row(Modifier.fillMaxWidth().height(RowHeight).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.camera_look_at), Modifier.width(96.dp), color = Am.OnDark, fontSize = 14.sp, maxLines = 1)
        Choice(target?.label ?: none, target != null, Modifier.weight(1f)) { open = !open }
    }
    if (open) (listOf(null) + state.scene.lookTargets(layer)).forEach { choice ->
        Row(
            Modifier.fillMaxWidth().height(36.dp).clickable {
                open = false
                state.edit { scene -> scene.update(layer.id) { it.copy(node = it.node.with("lookAt", choice?.id?.toString())) } }
            }.padding(start = 112.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { Text(choice?.label ?: none, color = if (choice?.id == target?.id) Am.Accent else Am.OnDark, fontSize = 14.sp, maxLines = 1) }
    }
    if (target == null) return
    SwitchRow(stringResource(R.string.camera_orbit), layer.orbits) { on ->
        choose(on)
        state.edit { scene -> if (on) scene.withOrbitFromHere(layer.id, state.sampleMs) else scene.update(layer.id) { it.withOrbit(false) } }
    }
    if (!layer.orbits) return
    val at = layer.orbitPlace
    fun write(gesture: Boolean, part: Int, change: (Float) -> Float) = state.editSelected(if (gesture) "camera-orbit" else null) { l ->
        l.orbitPlace.also { it[part] = change(it[part]) }.let { l.withSpot(it[0], it[1], it[2]) }
    }
    listOf(R.string.camera_orbit_angle to "º", R.string.camera_orbit_height to "º", R.string.camera_orbit_distance to "").forEachIndexed { part, (label, unit) ->
        val name = stringResource(label)
        NumberRow(name, formatFixed(at[part], if (part == 2) 0 else 1) + unit, active, true,
            { d -> choose(true); write(true, part) { if (part == 2) (it * kotlin.math.exp(d * 0.004f)).coerceIn(1f, 100000f) else it + d * 0.5f } }, { state.endGesture() }, { choose(true) },
            { choose(true); state.askNumber(name, at[part], unit, if (part == 2) 1f else -36000f, if (part == 2) 100000f else 36000f) { v -> write(false, part) { v } } })
    }
    SwitchRow(stringResource(R.string.camera_orbit_turn), layer.orbitTurns) { on -> state.edit { scene -> scene.withOrbitTurning(layer.id, on, state.sampleMs) } }
}

@Composable
private fun ViewCone(angle: Float, perspective: Boolean, modifier: Modifier) {
    Canvas(modifier) { drawViewCone(angle, perspective) }
}

internal fun DrawScope.drawViewCone(angle: Float, perspective: Boolean) {
    val line = Am.OnDark
    val accent = Am.Accent
    val h = size.height
    val mid = h / 2
    val body = Size(h * 0.42f, h * 0.3f)
    val bodyTop = mid - body.height / 2
    drawRoundRect(line, Offset(0f, bodyTop), body, CornerRadius(body.height * 0.2f))
    val tip = body.width + body.height * 0.55f
    drawPath(Path().apply {
        moveTo(body.width - 1f, mid)
        lineTo(tip, bodyTop)
        lineTo(tip, bodyTop + body.height)
        close()
    }, line)
    val room = size.width - tip
    val stroke = 1.4.dp.toPx()
    if (perspective) {
        val slope = tan(Math.toRadians(min(angle, 179f) / 2.0)).toFloat()
        val length = min(room, (mid - stroke) / slope)
        val spread = length * slope
        val end = tip + length
        drawLine(accent, Offset(tip, mid), Offset(end, mid - spread), stroke, StrokeCap.Round)
        drawLine(accent, Offset(tip, mid), Offset(end, mid + spread), stroke, StrokeCap.Round)
        drawLine(line.copy(alpha = 0.6f), Offset(end, mid - spread), Offset(end, mid + spread), stroke, StrokeCap.Round)
    } else {
        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
        val spread = body.height / 2
        drawLine(accent, Offset(tip, mid - spread), Offset(size.width, mid - spread), stroke, StrokeCap.Round, dash)
        drawLine(accent, Offset(tip, mid + spread), Offset(size.width, mid + spread), stroke, StrokeCap.Round, dash)
    }
}

@Composable
internal fun CameraSizeTab(state: EditorState, layer: Layer) {
    val (frameW, frameH) = layer.cameraFrame(state.scene.width, state.scene.height)
    val size = max(state.scene.width, state.scene.height)
    val fov = layer.cameraFov
    val drag = remember { floatArrayOf(60f, 0f) }
    val widthLabel = stringResource(R.string.transform_width)
    val heightLabel = stringResource(R.string.transform_height)
    fun openKeypad(isWidth: Boolean) {
        val old = if (isWidth) frameW else frameH
        if (!(old > 0f)) return
        state.keypad = KeypadRequest(listOf(KeypadField(if (isWidth) widthLabel else heightLabel, old)), 0) { v ->
            if (v[0] > 0f) state.editSelected { it.withCameraFrameScaled(v[0] / old) }
        }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.TopCenter).padding(top = 42.px), horizontalAlignment = Alignment.CenterHorizontally) {
            Row {
                NumberBox(formatFixed(frameW, 1), Am.Accent, Modifier.width(177.px).height(70.px)) { openKeypad(true) }
                Spacer(Modifier.width(14.px))
                Box(Modifier.size(70.px).clip(PanelShape).background(Am.Inactive), contentAlignment = Alignment.Center) {
                    PanelIcon(PanelIcons.Link, Am.OnDark, size = 58.px, description = stringResource(R.string.a11y_keep_proportions))
                }
                Spacer(Modifier.width(14.px))
                NumberBox(formatFixed(frameH, 1), Am.Accent, Modifier.width(177.px).height(70.px)) { openKeypad(false) }
            }
            Row(Modifier.height(23.px)) {
                Caption(widthLabel, Modifier.width(177.px).fillMaxHeight())
                Spacer(Modifier.width(98.px))
                Caption(heightLabel, Modifier.width(177.px).fillMaxHeight())
            }
            Text(stringResource(R.string.camera_frame_caption, formatFixed(cameraZoomOf(fov, size), 1), formatFixed(fov, 1) + "º"),
                Modifier.padding(top = 8.px), color = PanelCaption, fontSize = deskSp(11f), maxLines = 1, softWrap = false)
        }
        RulerSpinner(
            Am.Accent,
            onDrag = { dx ->
                drag[1] += dx
                state.editSelected(key = "camera-frame") { it.withCameraFov(cameraFovScaled(drag[0], RulerMath.scale(1f, drag[1]))) }
            },
            onEnd = { state.endGesture() },
            modifier = Modifier.padding(top = 215.px).fillMaxWidth().height(323.px),
            onStart = { drag[0] = state.selected?.cameraFov ?: fov; drag[1] = 0f },
            fling = false,
        )
    }
}

@Composable
private fun FieldRows(
    state: EditorState, layer: Layer, rows: List<CameraField>, active: Int, on: Boolean, select: (Int) -> Unit, write: (CameraField, Boolean, (Float) -> Float) -> Unit,
    note: @Composable (CameraField) -> String? = { null },
) {
    rows.forEachIndexed { i, f ->
        val v = layer.number(f)
        val label = stringResource(f.label)
        NumberRow(label, formatFixed(v, f.decimals), active == i, on, { d -> select(i); write(f, true) { it + d * f.perDp } }, { state.endGesture() }, { select(i) },
            { select(i); state.askNumber(label, v, f.unit, f.min, f.max) { typed -> write(f, false) { typed } } }, note(f))
    }
}

@Composable
private fun NumberRow(
    label: String, text: String, active: Boolean, enabled: Boolean, onDrag: (Float) -> Unit, onEnd: () -> Unit, onSelect: () -> Unit, onType: () -> Unit, note: String? = null,
) {
    Row(Modifier.fillMaxWidth().height(RowHeight).padding(horizontal = 8.dp).alpha(if (enabled) 1f else 0.35f), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(96.dp)) {
            Text(label, color = Am.OnDark, lineHeight = 16.sp, maxLines = 1, softWrap = false, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(9.sp, 14.sp, 0.5.sp))
            if (note != null) Text(note, color = Am.OnDarkDim, fontSize = deskSp(10f), lineHeight = 12.sp, maxLines = 1, softWrap = false)
        }
        NumberBox(text, if (active) Am.Accent else Am.OnDark, Modifier.width(BoxWidth).height(32.dp), onSelect = onSelect, onType = if (enabled) onType else null)
        Box(Modifier.weight(1f).fillMaxHeight().padding(start = 8.dp)) {
            if (enabled) RulerSpinner(if (active) Am.Accent else Am.OnDarkDim, onDrag, onEnd, Modifier.fillMaxSize(), tickInset = 6.dp)
        }
    }
}

@Composable
internal fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().height(RowHeight).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Am.OnDark, fontSize = 14.sp, maxLines = 1)
        PanelSwitch(on, onChange = onChange)
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(32.dp).clip(PanelShape).background(if (selected) PanelDark else Am.Field).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (selected) Am.Accent else Am.OnDark, fontSize = 13.sp, maxLines = 1, softWrap = false) }
}
