package app.absentmotion.ui.editor

import app.absentmotion.platform.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import app.absentmotion.ui.tutorial.tutorialGuard
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import app.absentmotion.ui.editor.panels.ThinSlider
import app.absentmotion.ui.editor.panels.sliderSemantics
import app.absentmotion.ui.editor.panels.TypedValue
import app.absentmotion.editor.KeypadField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import app.absentmotion.platform.drawLiveStroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import app.absentmotion.editor.DrawingMode
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.FreehandMode
import app.absentmotion.editor.PointMode
import app.absentmotion.editor.TrackMode
import app.absentmotion.editor.FaceMode
import app.absentmotion.editor.leaveDrawing
import app.absentmotion.editor.openEasing
import app.absentmotion.editor.shapeKeyFrames
import app.absentmotion.editor.toggleShapeKey
import app.absentmotion.model.PathRef
import app.absentmotion.editor.screenMatrix
import app.absentmotion.editor.SmartStroke
import app.absentmotion.editor.edgePicture
import app.absentmotion.model.BrushLook
import app.absentmotion.model.BrushPreset
import app.absentmotion.model.DrawTool
import app.absentmotion.model.Stroke
import app.absentmotion.model.StrokePoint
import app.absentmotion.model.StrokeTarget
import app.absentmotion.model.brushMaskOn
import app.absentmotion.model.hasBrushMask
import app.absentmotion.model.strokesIn
import app.absentmotion.model.withBrushMask
import app.absentmotion.model.paintSpills
import app.absentmotion.model.withPaintSpill
import app.absentmotion.editor.cutBrushMask
import app.absentmotion.editor.switchBrushMask
import app.absentmotion.model.withStroke
import app.absentmotion.model.withBrushImages
import app.absentmotion.editor.toggleMaskBrush
import app.absentmotion.editor.drawOnLayer
import app.absentmotion.model.maskable
import app.absentmotion.ui.theme.presence
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.graphicsLayer
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.enterFade
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt
import app.absentmotion.ui.HoldName
import app.absentmotion.editor.BrushWidths
import app.absentmotion.editor.Pressure
import app.absentmotion.model.caughtUp
import app.absentmotion.model.smoothTo
import app.absentmotion.model.speedPressure
import app.absentmotion.model.touchedBy
import app.absentmotion.model.withoutStrokes
import app.absentmotion.platform.Hint
import app.absentmotion.platform.readPreviewPixel
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.ui.editor.panels.drawLoupe
import androidx.compose.foundation.gestures.drag
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import app.absentmotion.editor.EdgePicture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.math.abs
import kotlin.math.sqrt

private fun DrawTool.labelRes() = when (this) {
    DrawTool.Pen -> R.string.draw_tool_pen
    DrawTool.Brush -> R.string.draw_tool_brush
    DrawTool.Fill -> R.string.draw_tool_fill
    DrawTool.Eraser -> R.string.draw_tool_eraser
}

private val Bar get() = Am.Button

@Composable
internal fun DrawingEditor(state: EditorState) {
    val held = remember { arrayOf(state.drawing) }
    state.drawing?.let { held[0] = it }
    val mode = held[0] ?: return
    val slide = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { slide.animateTo(1f, app.absentmotion.ui.theme.Motion.enter()) }
    val scope = rememberCoroutineScope()
    val desk = deskLayout
    val close: () -> Unit = { if (desk) scope.launch { slide.animateTo(0f, app.absentmotion.ui.theme.Motion.exit()); state.leaveDrawing() } else state.leaveDrawing() }
    BackHandler(onBack = close)
    DrawingSession(state, mode)
    val brush = mode as? FreehandMode
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val wide = maxWidth >= 700.dp
    val low = wide && maxHeight < 480.dp
    val big = brush != null && state.settings.drawsBig(wide, low)
    Column(Modifier.fillMaxSize().background(Am.TopBar).systemBarsPadding()) {
        DrawingBar(state, mode, Modifier.fillMaxWidth().height(42.dp).enterFade(), big, { state.settings.toggleDrawsBig(wide, low) }, close)
        Row(Modifier.fillMaxWidth().weight(1f)) {
        if (brush != null && big && wide) Column(Modifier.width(56.dp).fillMaxHeight().background(Am.Panel).padding(top = 4.dp)) { ToolCells(brush, Modifier.fillMaxWidth().height(48.dp)) }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Preview(state, Modifier.fillMaxSize())
            when (mode) {
                is FreehandMode -> FreehandOverlay(state, mode, Modifier.fillMaxSize(), slim = big && !wide)
                is PointMode -> PointOverlay(state, mode, Modifier.fillMaxSize())
                is TrackMode -> TrackOverlay(state, mode, Modifier.fillMaxSize())
                is FaceMode -> if (mode.objects) ObjectOverlay(state, mode, Modifier.fillMaxSize()) else FaceOverlay(state, mode, Modifier.fillMaxSize())
            }
            if (mode is FreehandMode && deskLayout) ZoomGroup(state, Modifier.align(Alignment.BottomEnd).padding(12.dp))
            if (mode is FreehandMode && mode.eyedropper) Text(stringResource(R.string.draw_eyedropper_hint), Modifier.align(Alignment.TopCenter).padding(top = 10.dp)
                .clip(RoundedCornerShape(14.dp)).background(Am.Panel.copy(alpha = 0.92f)).padding(horizontal = 14.dp, vertical = 6.dp), color = Am.OnDark, fontSize = 13.sp, maxLines = 1)
            if (brush != null && big && !wide) {
                if (!brush.popoverOpen) SideSliders(brush, Modifier.align(Alignment.CenterStart).padding(start = 6.dp).width(38.dp).fillMaxHeight(0.7f).heightIn(max = 400.dp))
                app.absentmotion.ui.theme.Presence(brush.popoverOpen) { BrushPopover(state, brush, Modifier.align(Alignment.BottomCenter).padding(8.dp).widthIn(max = 420.dp).fillMaxWidth().height(224.dp)) }
            }
        }
        if (brush != null && big && wide) BrushDock(state, brush, Modifier.width(300.dp).fillMaxHeight().background(Am.Panel).pointerInput(Unit) {})
        }
        if (mode !is FreehandMode || mode.target != StrokeTarget.Drawing) DrawingTimeBar(state, mode, Modifier.fillMaxWidth().height(40.dp))
        if (!big || !wide) Box(Modifier.fillMaxWidth().height(if (big) 48.dp else if (mode is FreehandMode) FreehandPanelHeight else 200.dp)
            .graphicsLayer { translationY = (1f - slide.value) * size.height }.background(Am.Panel).pointerInput(Unit) {}) {
            when (mode) {
                is FreehandMode -> if (big) SlimBar(state, mode) else FreehandPanel(state, mode, wide)
                is PointMode -> PointPanel(state, mode)
                is TrackMode -> TrackPanel(state, mode)
                is FaceMode -> FacePanel(state, mode)
            }
        }
    }
    if (mode is FreehandMode) app.absentmotion.ui.theme.Presence(mode.brushesOpen) {
        Box(Modifier.fillMaxSize().presence(fade = false, slide = 1f).background(Am.PanelInset).systemBarsPadding()) { BrushBrowser(state.engine, mode) { mode.brushesOpen = false } }
    }
    }
}

internal val FreehandPanelHeight = 252.dp

@Composable
internal fun DrawingSession(state: EditorState, mode: DrawingMode) {
    LaunchedEffect(mode.layerId) { state.playing = false }
    val gone = state.scene.layer(mode.layerId) == null
    LaunchedEffect(gone) { if (gone) state.drawing = null }
    DisposableEffect(mode) { onDispose { state.endGesture() } }
    LaunchedEffect(mode, state.scene, state.cameraMode) { snapshotFlow { state.timeMs to state.spaceView }.collectLatest { (timeMs, space) -> mode.seen = state.engine.layerMatrix(mode.layerId, timeMs, space) } }
}

@Composable
internal fun PointSession(state: EditorState) {
    val mode = state.drawing as? PointMode ?: return
    DrawingSession(state, mode)
    LaunchedEffect(mode, state.selectedId) { if (state.selectedId != mode.layerId) state.leaveDrawing() }
}

@Composable
internal fun PointTopBar(state: EditorState, mode: PointMode, modifier: Modifier) {
    val cell = Modifier.width(40.dp).fillMaxHeight()
    val layer = state.scene.layer(mode.layerId)
    val first = layer?.let { state.scene.firstShownFrame(it.startTime) } ?: 0
    val last = layer?.let { state.scene.lastShownFrame(it.endTime) } ?: 0
    val keys = state.shapeKeyFrames(mode)
    val on = state.frame in keys
    Row(modifier.background(Am.Button), verticalAlignment = Alignment.CenterVertically) {
        TopButton(ChromeIcons.Back, stringResource(R.string.draw_back), Am.Button, cell) { state.leaveDrawing() }
        Text(
            stringResource(if (mode.vector) R.string.add_quick_pen_tool else R.string.draw_title_edit_points),
            Modifier.weight(1f), color = Am.OnDark, fontSize = 15.sp, maxLines = 1,
        )
        BarButton(ChromeIcons.SkipBack, stringResource(R.string.draw_previous_shape_keyframe), cell, enabled = keys.any { it < state.frame }) {
            keys.lastOrNull { it < state.frame }?.let { if (first <= last) state.frame = it.coerceIn(first, last) }
        }
        BarButton(ChromeIcons.SkipForward, stringResource(R.string.draw_next_shape_keyframe), cell, enabled = keys.any { it > state.frame }) {
            keys.firstOrNull { it > state.frame }?.let { if (first <= last) state.frame = it.coerceIn(first, last) }
        }
        Box(cell.clickable { state.toggleShapeKey(mode) }, Alignment.Center) {
            Icon(if (on) PanelIcons.KeyframeRemove else PanelIcons.Keyframe, stringResource(if (on) R.string.draw_remove_shape_keyframe else R.string.draw_add_shape_keyframe),
                Modifier.size(26.dp), tint = if (keys.isNotEmpty()) Am.Accent else Am.OnDark)
            HoldName(stringResource(if (on) R.string.draw_remove_shape_keyframe else R.string.draw_add_shape_keyframe))
        }
        val easingDesc = stringResource(R.string.a11y_easing)
        Box(cell.clickable {
            if (state.easingOpen) state.easingOpen = false
            else state.selected?.let { state.openEasing(it, PathRef) }
        }, Alignment.Center) {
            Icon(PanelIcons.Easing, easingDesc, Modifier.size(22.dp), tint = if (state.easingOpen) Am.Accent else Am.OnDark)
            HoldName(easingDesc)
        }
    }
}

@Composable
private fun DrawingBar(state: EditorState, mode: DrawingMode, modifier: Modifier, big: Boolean, onBig: () -> Unit, onBack: () -> Unit) {
    val cell = Modifier.width(40.dp).fillMaxHeight()
    val catalog by state.engine.effects.collectAsState()
    Row(modifier.background(Bar), verticalAlignment = Alignment.CenterVertically) {
        TopButton(ChromeIcons.Back, stringResource(R.string.draw_back), Bar, cell, onClick = onBack)
        Text(
            if (mode is FaceMode) catalog.find(if (mode.objects) app.absentmotion.editor.OBJECT_EFFECT else app.absentmotion.editor.FACE_EFFECT)?.name.orEmpty() else stringResource(
                when {
                    mode is TrackMode -> R.string.draw_title_track_motion; mode is PointMode && mode.vector -> R.string.add_quick_pen_tool; mode is PointMode -> R.string.draw_title_edit_points
                    mode is FreehandMode && mode.target == StrokeTarget.Paint -> R.string.layer_tool_draw_on_layer
                    mode is FreehandMode && mode.target == StrokeTarget.Mask -> R.string.mask_brush
                    else -> R.string.add_quick_freehand_brush
                },
            ),
            Modifier.weight(1f), color = Am.OnDark, fontSize = 15.sp, maxLines = 1,
        )
        if (mode is FreehandMode) TopButton(ChromeIcons.Fullscreen, stringResource(R.string.draw_big_canvas), on = big) {
            mode.settingsOpen = false
            mode.colourOpen = false
            onBig()
        }
        val busy = (mode as? TrackMode)?.running == true || (mode as? FaceMode)?.running == true
        BarButton(ChromeIcons.Undo, stringResource(R.string.draw_undo), cell, enabled = state.canUndo && !busy) { state.undo() }
        BarButton(ChromeIcons.Redo, stringResource(R.string.draw_redo), cell, enabled = state.canRedo && !busy) { state.redo() }
    }
}

@Composable
private fun DrawingTimeBar(state: EditorState, mode: DrawingMode, modifier: Modifier) {
    val layer = state.scene.layer(mode.layerId)
    val locked = (mode as? TrackMode)?.let { it.running || it.lostFrame != null } == true || (mode as? FaceMode)?.running == true
    val first = layer?.let { state.scene.firstShownFrame(it.startTime) } ?: 0
    val last = layer?.let { state.scene.lastShownFrame(it.endTime) } ?: 0
    val cell = Modifier.width(48.dp).fillMaxHeight()
    val point = mode as? PointMode
    val keys = point?.let(state::shapeKeyFrames).orEmpty()
    Row(modifier.background(Am.PanelInset), verticalAlignment = Alignment.CenterVertically) {
        if (point != null) BarButton(ChromeIcons.SkipBack, stringResource(R.string.draw_previous_shape_keyframe), cell, enabled = keys.any { it < state.frame }) {
            keys.lastOrNull { it < state.frame }?.let { if (first <= last) state.frame = it.coerceIn(first, last) }
        }
        FrameStepButton(state, DrawingIcons.Prev, stringResource(R.string.draw_previous_frame), cell, !locked && state.frame > first, -1, first..last)
        Text(TimelineMath.timecode(state.frame, state.scene.fps), Modifier.weight(1f), color = Am.OnDark, fontSize = 13.sp, maxLines = 1, textAlign = TextAlign.Center)
        FrameStepButton(state, DrawingIcons.Next, stringResource(R.string.draw_next_frame), cell, !locked && state.frame < last, 1, first..last)
        if (point != null) {
            BarButton(ChromeIcons.SkipForward, stringResource(R.string.draw_next_shape_keyframe), cell, enabled = keys.any { it > state.frame }) {
                keys.firstOrNull { it > state.frame }?.let { if (first <= last) state.frame = it.coerceIn(first, last) }
            }
            val on = state.frame in keys
            Box(cell.clickable { state.toggleShapeKey(point) }, Alignment.Center) {
                Icon(if (on) PanelIcons.KeyframeRemove else PanelIcons.Keyframe, stringResource(if (on) R.string.draw_remove_shape_keyframe else R.string.draw_add_shape_keyframe),
                    Modifier.size(26.dp), tint = if (keys.isNotEmpty()) Am.Accent else Am.OnDark)
                HoldName(stringResource(if (on) R.string.draw_remove_shape_keyframe else R.string.draw_add_shape_keyframe))
            }
        }
    }
}

@Composable
private fun FrameStepButton(state: EditorState, icon: ImageVector, description: String, modifier: Modifier, enabled: Boolean, step: Int, frames: IntRange) {
    val scope = rememberCoroutineScope()
    val on by rememberUpdatedState(enabled)
    val range by rememberUpdatedState(frames)
    fun go(frame: Int): Boolean {
        if (range.isEmpty()) return false
        state.frame = frame.coerceIn(range)
        return frame in range
    }
    Box(
        modifier.tutorialGuard().alpha(if (enabled) 1f else DimAlpha)
            .semantics { role = Role.Button; contentDescription = description; if (enabled) onClick { go(state.frame + step); true } }
            .pointerInput(step) {
                awaitEachGesture {
                    awaitFirstDown()
                    if (!on) return@awaitEachGesture
                    go(state.frame + step)
                    val from = state.frame
                    val play = scope.launch {
                        delay(HoldToPlayMs)
                        val start = withFrameNanos { it }
                        while (true) {
                            val passed = (withFrameNanos { it } - start) * state.scene.fps / 1_000_000_000L
                            if (!go(from + step * (passed.toInt() + 1))) break
                        }
                    }
                    try { waitForUpOrCancellation() } finally { play.cancel() }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (app.absentmotion.ui.adaptive.deskLayout) app.absentmotion.platform.Hint(description) { Icon(icon, null, Modifier.size(24.dp), tint = Am.OnDark) }
        else Icon(icon, null, Modifier.size(24.dp), tint = Am.OnDark)
    }
}

private const val HoldToPlayMs = 350L

private const val StraightenMs = 550L

private const val MaskTint = 0xFFFF3355.toInt()

private fun FreehandMode.layerUnit(toScene: app.absentmotion.platform.Matrix): Float {
    if (target == StrokeTarget.Drawing) return 1f
    val v = floatArrayOf(1f, 0f, 0f, 1f).also { toScene.mapVectors(it) }
    return sqrt(abs(v[0] * v[3] - v[1] * v[2])).takeIf { it.isFinite() && it > 1e-4f } ?: 1f
}

private fun softness(hardness: Float, width: Float) = (1f - hardness) * width.coerceAtLeast(0f) / 4f

internal class LiveStroke(
    val tool: DrawTool, val color: Int, val width: Float, val hardness: Float, val smoothing: Float,
    val toScreen: app.absentmotion.platform.Matrix, val opacity: Float, val existing: List<Stroke>, val look: BrushLook? = null,
    val shown: Int = color,
) {
    val raw = ArrayList<StrokePoint>()
    private val smooth = ArrayList<StrokePoint>()
    var points: List<StrokePoint> = raw
        private set
    var straight = false
        private set
    var doomed: Set<Int> = emptySet()
        private set
    var version by mutableIntStateOf(0)

    fun add(x: Float, y: Float, pressure: Float) {
        val last = raw.lastOrNull()
        if (last != null && hypot(last.x - x, last.y - y) < 0.3f) return
        raw += StrokePoint(x, y, pressure)
        refresh()
    }

    fun straighten() { straight = true; refresh() }

    fun shape(finish: Boolean): List<StrokePoint> = when {
        straight && raw.size > 1 -> listOf(raw.first(), raw.last())
        smoothing <= 0f || raw.size < 2 -> raw
        finish -> smooth.caughtUp(raw.last())
        else -> smooth
    }

    private fun refresh() {
        if (smoothing > 0f) smooth.smoothTo(raw, smoothing)
        points = shape(false)
        if (existing.isNotEmpty()) doomed = if (straight) existing.touchedBy(points, width / 2) else doomed + existing.touchedBy(points.takeLast(2), width / 2)
        version++
    }
}

@Composable
internal fun EdgeSwipesOff(size: IntSize, origin: Offset) {
    val view = LocalView.current
    val density = LocalDensity.current.density
    DisposableEffect(view, size, origin) {
        val on = android.os.Build.VERSION.SDK_INT >= 29 && size.width > 0 && size.height > 0 && view.width > 0
        val before = if (on) view.systemGestureExclusionRects else emptyList()
        if (on) {
            val zone = (GestureEdges.ZONE_DP * density).toInt()
            val limit = (GestureEdges.LIMIT_DP * density).toInt()
            val top = origin.y.toInt().coerceAtLeast(0)
            val height = minOf(size.height, limit)
            val bandTop = top + (size.height - height) / 2
            val bandBottom = bandTop + height
            view.systemGestureExclusionRects = listOf(
                android.graphics.Rect(0, bandTop, zone, bandBottom),
                android.graphics.Rect((view.width - zone).coerceAtLeast(0), bandTop, view.width, bandBottom),
            )
        }
        onDispose { if (on) view.systemGestureExclusionRects = before }
    }
}

@Composable
private fun FreehandOverlay(state: EditorState, mode: FreehandMode, modifier: Modifier, slim: Boolean) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val live = remember(state, mode) { FreehandLive(state, mode, scope, { size }) { if (state.settings.vibration) haptic.performHapticFeedback(HapticFeedbackType.LongPress) } }
    live.popover = slim
    FreehandSession(live)
    var origin by remember { mutableStateOf(Offset.Zero) }
    EdgeSwipesOff(size, origin)
    Canvas(
        modifier.onSizeChanged { size = it }.onGloballyPositioned { origin = it.positionInWindow() }
            .canvasNavigation(state, live::frame) { fingers -> if (fingers == 2 && state.canUndo) state.undo() else if (fingers == 3 && state.canRedo) state.redo() }
            .then(if (deskLayout) Modifier.pointerHoverIcon(if (DrawingKeys.space) PointerIcon.Hand else PointerIcon.Crosshair) else Modifier)
            .pointerInput(live) { with(live) { hovering() } }
            .pointerInput(state, mode) { with(live) { drawing() } },
    ) { with(live) { paint() } }
}

internal class FreehandLive(
    val state: EditorState, val mode: FreehandMode, val scope: CoroutineScope, private val area: () -> IntSize, private val straightened: () -> Unit,
) {
    val strokes = mutableStateListOf<LiveStroke>()
    val smartStrokes = mutableStateListOf<SmartStroke>()
    var cursor by mutableStateOf<Offset?>(null)
    var picking by mutableStateOf<Offset?>(null)
    var sizing by mutableStateOf(false)
    var popover = false
    var edges: Deferred<EdgePicture?>? = null
    private val highlight = Am.Accent.copy(alpha = 0.75f).toArgb()

    fun frame() = previewFrame(area().width.toFloat(), area().height.toFloat(), 0f, state.scene.width.toFloat(), state.scene.height.toFloat(), state.canvasZoom, state.canvasPan)

    suspend fun PointerInputScope.hovering() {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull() ?: continue
                cursor = if (event.type == PointerEventType.Exit || change.type != PointerType.Mouse) null else change.position
            }
        }
    }

    suspend fun PointerInputScope.drawing() {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (DrawingKeys.space || down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            val keys = currentEvent.keyboardModifiers
            down.consume()
            if (popover && mode.popoverOpen) {
                mode.settingsOpen = false
                mode.colourOpen = false
                return@awaitEachGesture
            }
            if (deskLayout && keys.isAltPressed || mode.eyedropper) {
                fun sample(at: Offset) {
                    if (area().width <= 0 || area().height <= 0) return
                    readPreviewPixel(state.previewSurface, at.x / area().width, at.y / area().height) { c -> if (c != null) mode.recolour((c and 0xFFFFFF) or (mode.color and 0xFF000000.toInt())) }
                }
                try {
                    picking = down.position
                    sample(down.position)
                    drag(down.id) { picking = it.position; sample(it.position); it.consume() }
                } finally {
                    picking = null
                    mode.eyedropper = false
                }
                return@awaitEachGesture
            }
            val layer = state.scene.layerAt(mode.layerId, state.timeMs) ?: return@awaitEachGesture
            val (s, ox, oy) = frame()
            val toScene = mode.screenMatrix(state.scene, state.timeMs) ?: return@awaitEachGesture
            val toLayer = app.absentmotion.platform.Matrix()
            if (!toScene.invert(toLayer)) return@awaitEachGesture
            val toScreen = app.absentmotion.platform.Matrix().apply { setTranslate(ox, oy); preScale(s, s); preConcat(toScene) }
            fun local(p: Offset): FloatArray = floatArrayOf((p.x - ox) / s, (p.y - oy) / s).also { toLayer.mapPoints(it) }
            val whole = mode.tool == DrawTool.Eraser && mode.wholeStrokes
            val own = layer.strokesIn(mode.target)
            val existing = if (whole) own else emptyList()
            val unit = mode.layerUnit(toScene)
            val width = mode.width / unit
            val look = mode.strokeLook?.let { it.copy(grainSize = it.grainSize / unit) }
            val masking = mode.target == StrokeTarget.Mask
            val shown = if (masking) (MaskTint and 0xFFFFFF) or ((app.absentmotion.platform.Color.alpha(mode.color) * 0.6f).roundToInt() shl 24) else mode.color
            fun begin(tool: DrawTool) = LiveStroke(tool, mode.color, width, mode.settings.hardness, mode.settings.smoothing, toScreen, if (masking) 1f else layer.opacity, existing, look.takeIf { tool == DrawTool.Brush }, shown).also { strokes += it }
            val images = mode.brushImages
            fun finish(live: LiveStroke, keep: Boolean) {
                val final = live.shape(true)
                if (keep && final.isNotEmpty()) {
                    if (whole) {
                        val drop = existing.touchedBy(final, live.width / 2)
                        if (drop.isNotEmpty()) state.edit { sc -> sc.update(mode.layerId) { it.withoutStrokes(drop, mode.target) } }
                    } else {
                        state.edit { sc ->
                            sc.update(mode.layerId) {
                                it.withStroke(Stroke(final, live.color, live.tool, live.width, live.hardness, live.look), mode.target).withBrushImages(images, mode.target)
                                    .let { l -> if (masking) l.withBrushMask(on = true) else l }
                            }
                        }
                    }
                }
                scope.launch { delay(90); strokes.remove(live) }
            }
            val picture = edges
            if (masking && mode.smartStroke && picture != null) {
                val restore = mode.tool == DrawTool.Eraser
                val smart = SmartStroke(scope, picture, toScene, mode.width / 2, restore, toScreen, shown, width, mode.settings.hardness).also { smartStrokes += it }
                fun add(p: Offset) = local(p).let { smart.add(it[0], it[1]) }
                add(down.position)
                var dropped = false
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) { dropped = true; break }
                        if (change.changedToUpIgnoreConsumed() || !change.pressed) break
                        change.historical.forEach { add(it.position) }
                        add(change.position)
                        change.consume()
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    dropped = true
                    throw e
                } finally {
                    scope.launch {
                        val areas = smart.finish()
                        val kind = if (restore) DrawTool.Eraser else DrawTool.Fill
                        val made = if (areas == null) listOf(Stroke(smart.raw, mode.color, if (restore) DrawTool.Eraser else DrawTool.Brush, width, mode.settings.hardness))
                            else areas.map { Stroke(it, mode.color, kind, width, mode.settings.hardness, area = restore) }
                        if (!dropped && made.isNotEmpty() && made.all { it.points.isNotEmpty() }) state.edit { sc ->
                            sc.update(mode.layerId) { l -> made.fold(l) { acc, stroke -> acc.withStroke(stroke, StrokeTarget.Mask) }.withBrushMask(on = true) }
                        }
                        delay(90)
                        smartStrokes.remove(smart)
                    }
                }
                return@awaitEachGesture
            }
            val anchor = own.lastOrNull()?.points?.lastOrNull()
            if (keys.isShiftPressed && anchor != null) {
                val live = begin(if (mode.savedTool == DrawTool.Fill) DrawTool.Pen else mode.savedTool)
                live.add(anchor.x, anchor.y, 1f)
                local(down.position).let { live.add(it[0], it[1], 1f) }
                live.straighten()
                finish(live, true)
                return@awaitEachGesture
            }
            val live = begin(mode.savedTool)
            val pressureMode = mode.pressure
            val dp = 1.dp.toPx()
            var speed = 1f
            var lastAt = down.position
            var lastTime = down.uptimeMillis
            fun pressure(raw: Float, at: Offset, time: Long): Float {
                val p = when {
                    pressureMode == Pressure.Speed -> speedPressure(speed, (at - lastAt).getDistance() / dp, time - lastTime).also { speed = it }
                    pressureMode == Pressure.Off && mode.tool == DrawTool.Brush -> 1f
                    else -> raw
                }
                lastAt = at
                lastTime = time
                return p
            }
            var rawPressure = down.pressure.coerceIn(0f, 1f)
            local(down.position).let { live.add(it[0], it[1], if (pressureMode == Pressure.Speed) 1f else pressure(rawPressure, down.position, down.uptimeMillis)) }
            val holds = down.type != PointerType.Mouse
            val still = 6.dp.toPx()
            val reach = 24.dp.toPx()
            var stillAt = down.position
            var stillSince = down.uptimeMillis
            var now = down.uptimeMillis
            var travelled = 0f
            var dropped = false
            try {
                while (true) {
                    val waiting = holds && !live.straight && travelled >= reach
                    val event = if (waiting) withTimeoutOrNull((StraightenMs - (now - stillSince)).coerceAtLeast(1L)) { awaitPointerEvent() } else awaitPointerEvent()
                    if (event == null) {
                        live.straighten()
                        straightened()
                        continue
                    }
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) { dropped = true; break }
                    if (change.changedToUpIgnoreConsumed() || !change.pressed) break
                    val next = change.pressure.coerceIn(0f, 1f)
                    val history = change.historical
                    history.forEachIndexed { i, h ->
                        local(h.position).let { live.add(it[0], it[1], pressure(rawPressure + (next - rawPressure) * (i + 1) / (history.size + 1), h.position, h.uptimeMillis)) }
                    }
                    local(change.position).let { live.add(it[0], it[1], pressure(next, change.position, change.uptimeMillis)) }
                    rawPressure = next
                    now = change.uptimeMillis
                    travelled = maxOf(travelled, (change.position - down.position).getDistance())
                    if ((change.position - stillAt).getDistance() > still) { stillAt = change.position; stillSince = now }
                    change.consume()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                dropped = true
                throw e
            } finally {
                finish(live, live.raw.isNotEmpty() && !dropped)
            }
        }
    }

    fun DrawScope.paint() {
        for (stroke in strokes) {
            stroke.version
            for (i in stroke.doomed) {
                val gone = stroke.existing.getOrNull(i) ?: continue
                val (path, filled) = strokeShape(gone.points, gone.tool, gone.width, gone.look)
                drawLiveStroke(path, filled, highlight, gone.width, 1f, stroke.toScreen, false)
            }
            val (path, filled) = strokeShape(stroke.points, stroke.tool, stroke.width, stroke.look)
            drawLiveStroke(path, filled, stroke.shown, stroke.width, stroke.opacity * (stroke.look?.coverage ?: 1f), stroke.toScreen, stroke.tool == DrawTool.Eraser, softness(stroke.hardness, stroke.width))
        }
        for (smart in smartStrokes) {
            val loops = smart.outline
            val path = app.absentmotion.platform.DrawPath()
            if (loops.isEmpty()) {
                val (trail, filled) = strokeShape(smart.trail, DrawTool.Pen, smart.width)
                drawLiveStroke(trail, filled, smart.shown, smart.width, 0.5f, smart.toScreen, smart.restore)
                continue
            }
            for (loop in loops) {
                path.moveTo(loop[0].x, loop[0].y)
                for (i in 1 until loop.size) path.lineTo(loop[i].x, loop[i].y)
                path.close()
            }
            drawLiveStroke(path, true, smart.shown, smart.width, 1f, smart.toScreen, smart.restore, softness(smart.hardness, smart.width))
        }
        picking?.let { drawLoupe(it) }
        val at = cursor ?: center.takeIf { sizing }
        if (at != null && picking == null && !DrawingKeys.space && mode.tool != DrawTool.Fill) {
            val m = mode.screenMatrix(state.scene, state.timeMs)
            val v = floatArrayOf(1f, 0f, 0f, 1f).also { m?.mapVectors(it) }
            val r = mode.width / (m?.let(mode::layerUnit) ?: 1f) / 2 * frame().first * sqrt(abs(v[0] * v[3] - v[1] * v[2]))
            drawCircle(Color.Black.copy(alpha = 0.55f), r, at, style = DrawStroke(2.5.dp.toPx()))
            drawCircle(Color.White, r, at, style = DrawStroke(1.dp.toPx()))
        }
    }
}

@Composable
internal fun FreehandSession(live: FreehandLive) = with(live) {
    LaunchedEffect(mode) { snapshotFlow { mode.width }.drop(1).collectLatest { sizing = true; delay(700); sizing = false } }
    val edgeKey = if (mode.target == StrokeTarget.Mask && mode.smart) state.scene.layer(mode.layerId)?.let { l -> Triple(l.node.copy(children = l.node.children.filter { it.name != "brushMask" }), state.timeMs, state.scene.width to state.scene.height) } else null
    val picture = remember(edgeKey) { edgeKey?.let { key -> scope.async { state.edgePicture(mode.layerId, key.second) } } }
    DisposableEffect(picture) { onDispose { picture?.cancel() } }
    SideEffect { edges = picture }
    DisposableEffect(Unit) { onDispose { DrawingKeys.space = false } }
}

internal fun strokeShape(points: List<StrokePoint>, tool: DrawTool, width: Float, look: BrushLook? = null): Pair<app.absentmotion.platform.DrawPath, Boolean> {
    val path = app.absentmotion.platform.DrawPath()
    if (points.isEmpty()) return path to false
    when {
        tool == DrawTool.Fill -> {
            path.moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size) path.lineTo(points[i].x, points[i].y)
            path.close()
            return path to true
        }
        tool == DrawTool.Brush -> {
            band(path, points, FloatArray(points.size) { maxOf(0.01f, (look?.size(points[it].pressure) ?: points[it].pressure) * width / 2) })
            return path to true
        }
        points.size == 1 -> {
            path.addCircle(points[0].x, points[0].y, maxOf(0.01f, width / 2), true)
            return path to true
        }
        else -> {
            path.moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size) path.lineTo(points[i].x, points[i].y)
            return path to false
        }
    }
}

private fun band(path: app.absentmotion.platform.DrawPath, pts: List<StrokePoint>, radius: FloatArray) {
    for (i in pts.indices) path.addCircle(pts[i].x, pts[i].y, radius[i], true)
    for (i in 0 until pts.size - 1) {
        val a = pts[i]
        val c = pts[i + 1]
        val r0 = radius[i]
        val r1 = radius[i + 1]
        val d = hypot(c.x - a.x, c.y - a.y)
        if (d <= Math.abs(r0 - r1) + 1e-4f) continue
        val ux = (c.x - a.x) / d
        val uy = (c.y - a.y) / d
        val nx = -uy
        val ny = ux
        val k = (r0 - r1) / d
        val h = Math.sqrt(maxOf(0f, 1 - k * k).toDouble()).toFloat()
        val m1x = k * ux + h * nx
        val m1y = k * uy + h * ny
        val m2x = k * ux - h * nx
        val m2y = k * uy - h * ny
        val q = floatArrayOf(
            a.x + r0 * m1x, a.y + r0 * m1y, c.x + r1 * m1x, c.y + r1 * m1y,
            c.x + r1 * m2x, c.y + r1 * m2y, a.x + r0 * m2x, a.y + r0 * m2y,
        )
        var area = 0f
        for (j in 0 until 4) area += q[2 * j] * q[2 * ((j + 1) % 4) + 1] - q[2 * ((j + 1) % 4)] * q[2 * j + 1]
        val order = if (area < 0) intArrayOf(3, 2, 1, 0) else intArrayOf(0, 1, 2, 3)
        path.moveTo(q[2 * order[0]], q[2 * order[0] + 1])
        for (j in 1 until 4) path.lineTo(q[2 * order[j]], q[2 * order[j] + 1])
        path.close()
    }
}

@Composable
private fun MaskControls(state: EditorState, mode: FreehandMode, modifier: Modifier) {
    val layer = state.scene.layer(mode.layerId)
    Column(modifier.padding(horizontal = 8.dp).padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Choices(stringResource(R.string.mask_brush), listOf(stringResource(R.string.audio_choice_on) to true, stringResource(R.string.audio_choice_off) to false),
            layer?.brushMaskOn != false, layer != null) { state.switchBrushMask(mode.layerId) }
        app.absentmotion.ui.home.DialogPill(stringResource(R.string.mask_cut_to_layer), Modifier.fillMaxWidth(), primary = false, enabled = layer?.hasBrushMask == true, editor = true) {
            state.cutBrushMask(mode.layerId)
        }
    }
}

@Composable
internal fun TopButton(icon: ImageVector, label: String, on: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val content = @Composable {
        Box(Modifier.width(44.dp).fillMaxHeight().alpha(if (enabled) 1f else DimAlpha).then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier), Alignment.Center) {
            if (on) Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(Am.Accent.copy(alpha = 0.18f)))
            Icon(icon, label, Modifier.size(22.dp), tint = app.absentmotion.ui.theme.animatedColor(if (on) Am.Accent else Am.OnDark))
            HoldName(label)
        }
    }
    if (deskLayout) Hint(label) { content() } else content()
}

@Composable
private fun DrawingTopRow(state: EditorState, mode: FreehandMode, modifier: Modifier) {
    val layer = state.scene.layer(mode.layerId)
    val masking = mode.target == StrokeTarget.Mask
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        TopButton(ChromeIcons.Undo, stringResource(R.string.draw_undo), enabled = state.canUndo) { state.undo() }
        TopButton(ChromeIcons.Redo, stringResource(R.string.draw_redo), enabled = state.canRedo) { state.redo() }
        Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(22.dp).background(Am.PreviewBg))
        TopButton(PanelIcons.Eyedropper, stringResource(R.string.a11y_eyedropper), on = mode.eyedropper, enabled = !masking) { mode.eyedropper = !mode.eyedropper }
        Box {
            TopButton(DrawingIcons.Layers, stringResource(R.string.desk_layers), on = mode.layersOpen) { mode.layersOpen = !mode.layersOpen }
            app.absentmotion.ui.theme.Presence(mode.layersOpen) { LayersPopup(state, mode) { mode.layersOpen = false } }
        }
        TopButton(SelectionIcons.Mask, stringResource(R.string.mask_brush), on = masking, enabled = layer?.maskable == true) { state.toggleMaskBrush() }
        TopButton(DrawingIcons.CutOut, stringResource(R.string.mask_cut_to_layer), enabled = layer?.hasBrushMask == true) { state.cutBrushMask(mode.layerId) }
    }
}

@Composable
private fun LayersPopup(state: EditorState, mode: FreehandMode, onDismiss: () -> Unit) {
    val layers = state.scene.layers
    MenuPopup(DropOrRise, onDismiss, origin = androidx.compose.ui.graphics.TransformOrigin(0f, 1f)) {
        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
            for (index in layers.indices.reversed()) {
                val layer = layers[index]
                val current = layer.id == mode.layerId
                val usable = layer.maskable
                Row(Modifier.fillMaxWidth().height(40.dp).then(if (usable && !current) Modifier.clickable { onDismiss(); state.drawOnLayer(layer.id) } else Modifier), verticalAlignment = Alignment.CenterVertically) {
                    Text(layer.label, Modifier.weight(1f).padding(start = 14.dp).alpha(if (usable) 1f else DimAlpha), color = if (current) Am.Accent else Am.OnDark,
                        fontSize = if (deskLayout) 14.sp else 15.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    BarButton(app.absentmotion.ui.home.HomeIcons.ChevronUp, stringResource(R.string.timeline_bring_forward), Modifier.size(40.dp), enabled = index < layers.lastIndex, iconSize = androidx.compose.ui.unit.DpSize(20.dp, 20.dp)) {
                        state.edit { it.reorder(layer.id, index + 1) }
                    }
                    BarButton(app.absentmotion.ui.home.HomeIcons.ChevronDown, stringResource(R.string.timeline_send_backward), Modifier.size(40.dp), enabled = index > 0, iconSize = androidx.compose.ui.unit.DpSize(20.dp, 20.dp)) {
                        state.edit { it.reorder(layer.id, index - 1) }
                    }
                }
            }
        }
    }
}

private val FreehandMode.popoverOpen get() = settingsOpen || colourOpen

@Composable
private fun SizeRow(mode: FreehandMode) {
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(DrawingIcons.SizeDot, null, Modifier.padding(start = 8.dp).size(22.dp), tint = Am.OnDark)
        val index = BrushWidths.indexOfLast { it <= mode.width }.coerceAtLeast(0)
        ThinSlider(
            index.toFloat(), { mode.resize(BrushWidths[it.roundToInt().coerceIn(0, BrushWidths.lastIndex)].toFloat()) },
            Modifier.weight(1f).padding(horizontal = 6.dp), valueRange = 0f..BrushWidths.lastIndex.toFloat(),
            active = Am.Accent, inactive = Am.FieldHi, thumb = Am.OnDark,
        )
        TypedValue(KeypadField(stringResource(R.string.panel_size), mode.width.roundToInt().toFloat(), "", BrushWidths.first().toFloat(), BrushWidths.last().toFloat()),
            Modifier.padding(end = 8.dp).size(35.dp, 22.dp).clip(RoundedCornerShape(4.dp)).background(Am.Field), onDone = { mode.resize(it.roundToInt().toFloat()) }) {
            Text("${mode.width.roundToInt()}", color = Am.Accent, fontSize = 12.sp, maxLines = 1)
        }
    }
}

@Composable
private fun ToolCells(mode: FreehandMode, modifier: Modifier) {
    val masking = mode.target == StrokeTarget.Mask
    for ((tool, icon) in listOf(DrawTool.Pen to DrawingIcons.Pen, DrawTool.Brush to DrawingIcons.Brush, DrawTool.Fill to DrawingIcons.Fill, DrawTool.Eraser to DrawingIcons.Eraser)) {
        Box(modifier.clickable { mode.pick(tool); mode.settingsOpen = false }, Alignment.Center) {
            val label = if (masking && tool == DrawTool.Eraser) R.string.restore else tool.labelRes()
            Icon(icon, stringResource(label), Modifier.size(26.dp), tint = app.absentmotion.ui.theme.animatedColor(if (mode.tool == tool) Am.Accent else Am.OnDark))
            HoldName(if (deskLayout) deskShortcut(label, tool.key) else stringResource(label))
        }
    }
}

@Composable
private fun SlimBar(state: EditorState, mode: FreehandMode) {
    val layer = state.scene.layer(mode.layerId)
    val masking = mode.target == StrokeTarget.Mask
    Row(Modifier.fillMaxSize().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        val cell = Modifier.weight(1f).fillMaxHeight()
        ToolCells(mode, cell)
        Box(Modifier.width(1.dp).height(22.dp).background(Am.PreviewBg))
        Box(cell, Alignment.Center) {
            TopButton(DrawingIcons.Layers, stringResource(R.string.desk_layers), on = mode.layersOpen) { mode.layersOpen = !mode.layersOpen }
            app.absentmotion.ui.theme.Presence(mode.layersOpen) { LayersPopup(state, mode) { mode.layersOpen = false } }
        }
        Box(cell, Alignment.Center) { TopButton(SelectionIcons.Mask, stringResource(R.string.mask_brush), on = masking, enabled = layer?.maskable == true) { state.toggleMaskBrush() } }
        if (masking) Box(cell, Alignment.Center) {
            TopButton(DrawingIcons.CutOut, stringResource(R.string.mask_cut_to_layer), on = mode.colourOpen) { mode.settingsOpen = false; mode.colourOpen = !mode.colourOpen }
        } else {
            Box(cell, Alignment.Center) { TopButton(PanelIcons.Eyedropper, stringResource(R.string.a11y_eyedropper), on = mode.eyedropper) { mode.eyedropper = !mode.eyedropper } }
            Box(cell, Alignment.Center) { app.absentmotion.ui.editor.panels.ColourSwatch(mode.color, 26.dp, round = true) { mode.settingsOpen = false; mode.colourOpen = !mode.colourOpen } }
        }
        Box(cell, Alignment.Center) { TopButton(DrawingIcons.Tune, stringResource(R.string.draw_brush_settings), on = mode.settingsOpen) { mode.colourOpen = false; mode.settingsOpen = !mode.settingsOpen } }
    }
}

@Composable
private fun BrushPopover(state: EditorState, mode: FreehandMode, modifier: Modifier) {
    var last by remember { mutableStateOf(mode.settingsOpen) }
    SideEffect { if (mode.popoverOpen) last = mode.settingsOpen }
    Box(modifier.presence(origin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)).clip(RoundedCornerShape(12.dp)).background(Am.Panel).pointerInput(Unit) {}.padding(vertical = 8.dp)) {
        when {
            if (mode.popoverOpen) mode.settingsOpen else last -> BrushSettings(state, mode, Modifier.fillMaxSize())
            mode.target == StrokeTarget.Mask -> MaskControls(state, mode, Modifier.fillMaxSize())
            else -> DrawColorPicker(mode.color, mode::recolour, Modifier.fillMaxSize().padding(horizontal = 8.dp))
        }
    }
}

@Composable
private fun BrushDock(state: EditorState, mode: FreehandMode, modifier: Modifier) {
    Column(modifier) {
        DrawingTopRow(state, mode, Modifier.fillMaxWidth().height(44.dp))
        SizeRow(mode)
        if (mode.target == StrokeTarget.Mask) MaskControls(state, mode, Modifier.fillMaxWidth())
        else DrawColorPicker(mode.color, mode::recolour, Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 240.dp).padding(horizontal = 8.dp))
        Box(Modifier.padding(8.dp).fillMaxWidth().height(1.dp).background(Am.PreviewBg))
        BrushSettings(state, mode, Modifier.fillMaxWidth().weight(1f))
    }
}

@Composable
private fun SideSliders(mode: FreehandMode, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(10.dp)).background(Am.Panel.copy(alpha = 0.8f)).pointerInput(Unit) {}.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val size = stringResource(R.string.panel_size)
        TypedValue(KeypadField(size, mode.width.roundToInt().toFloat(), "", BrushWidths.first().toFloat(), BrushWidths.last().toFloat()), Modifier.fillMaxWidth().height(24.dp), onDone = { mode.resize(it.roundToInt().toFloat()) }) {
            Text("${mode.width.roundToInt()}", color = Am.Accent, fontSize = 12.sp, maxLines = 1)
        }
        val index = BrushWidths.indexOfLast { it <= mode.width }.coerceAtLeast(0)
        UprightSlider(size, index.toFloat() / BrushWidths.lastIndex, Modifier.weight(1f).fillMaxWidth()) { mode.resize(BrushWidths[(it * BrushWidths.lastIndex).roundToInt()].toFloat()) }
        if (mode.tool == DrawTool.Eraser) return@Column
        Box(Modifier.padding(vertical = 5.dp).width(18.dp).height(1.dp).background(Am.Caption.copy(alpha = 0.5f)))
        val opacity = stringResource(R.string.draw_opacity)
        val alpha = app.absentmotion.platform.Color.alpha(mode.color) / 255f
        UprightSlider(opacity, alpha, Modifier.weight(1f).fillMaxWidth()) { mode.opacity((it * 100).roundToInt() / 100f) }
        TypedValue(KeypadField(opacity, (alpha * 100).roundToInt().toFloat(), "%", 0f, 100f), Modifier.fillMaxWidth().height(24.dp), onDone = { mode.opacity(it.roundToInt() / 100f) }) {
            Text("${(alpha * 100).roundToInt()}%", color = Am.Accent, fontSize = 12.sp, maxLines = 1)
        }
    }
}

@Composable
private fun UprightSlider(label: String, value: Float, modifier: Modifier, onChange: (Float) -> Unit) {
    val change by rememberUpdatedState(onChange)
    val active = Am.Accent
    val inactive = Am.FieldHi
    val knob = Am.OnDark
    Canvas(modifier.semantics { contentDescription = label }.sliderSemantics(value, 0f..1f) { change(it) }.dragPoint { p, s ->
        val r = 8.dp.toPx()
        change((1f - (p.y - r) / (s.height - 2 * r).coerceAtLeast(1f)).coerceIn(0f, 1f))
    }) {
        val r = 8.dp.toPx()
        val x = size.width / 2
        val y = r + (1f - value.coerceIn(0f, 1f)) * (size.height - 2 * r)
        drawLine(inactive, Offset(x, r), Offset(x, size.height - r), 3.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(active, Offset(x, size.height - r), Offset(x, y), 3.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
        drawCircle(knob, r, Offset(x, y))
    }
}

@Composable
private fun FreehandPanel(state: EditorState, mode: FreehandMode, wide: Boolean) {
    val masking = mode.target == StrokeTarget.Mask
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            DrawingTopRow(state, mode, Modifier.fillMaxWidth().height(44.dp).padding(start = 2.dp))
            SizeRow(mode)
            val picker = Modifier.padding(start = 8.dp, bottom = 8.dp, end = if (wide) 0.dp else 8.dp)
            when {
                wide -> Row(Modifier.fillMaxWidth().weight(1f)) {
                    if (masking) MaskControls(state, mode, Modifier.weight(1f).fillMaxHeight())
                    else DrawColorPicker(mode.color, mode::recolour, picker.weight(1f).fillMaxHeight())
                    Box(Modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp).width(1.dp).fillMaxHeight().background(Am.PreviewBg))
                    BrushSettings(state, mode, Modifier.width(320.dp).fillMaxHeight())
                }
                mode.settingsOpen -> BrushSettings(state, mode, Modifier.fillMaxWidth().weight(1f))
                masking -> MaskControls(state, mode, Modifier.fillMaxWidth().weight(1f))
                else -> DrawColorPicker(mode.color, mode::recolour, picker.fillMaxWidth().weight(1f))
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(Am.PreviewBg))
        Column(Modifier.width(59.dp).fillMaxHeight()) {
            ToolCells(mode, Modifier.weight(1f).fillMaxWidth())
            if (!wide) Box(Modifier.weight(1f).fillMaxWidth().clickable { mode.settingsOpen = !mode.settingsOpen }, Alignment.Center) {
                Icon(DrawingIcons.Tune, stringResource(R.string.draw_brush_settings), Modifier.size(24.dp), tint = Am.OnDark)
                HoldName(stringResource(R.string.draw_brush_settings))
            }
        }
    }
}

private val DrawTool.key get() = when (this) { DrawTool.Pen -> "P"; DrawTool.Brush -> "B"; DrawTool.Fill -> "F"; DrawTool.Eraser -> "E" }

private fun Pressure.labelRes() = when (this) {
    Pressure.Off -> R.string.draw_pressure_off
    Pressure.Stylus -> R.string.draw_pressure_stylus
    Pressure.Speed -> R.string.draw_pressure_speed
}

internal fun BrushPreset.labelRes() = when (this) {
    BrushPreset.Classic -> R.string.draw_brush_classic
    BrushPreset.DigitalPen -> R.string.draw_brush_digital_pen
    BrushPreset.Hard -> R.string.draw_brush_hard
    BrushPreset.Soft -> R.string.draw_brush_soft
    BrushPreset.Airbrush -> R.string.draw_brush_airbrush
    BrushPreset.DipPen -> R.string.draw_brush_dip_pen
    BrushPreset.FeltTip -> R.string.draw_brush_felt_tip
    BrushPreset.Pencil -> R.string.draw_brush_pencil
    BrushPreset.Chalk -> R.string.draw_brush_chalk
}

@Composable
private fun BrushLookRows(mode: FreehandMode) {
    var open by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.draw_brush_type), Modifier.width(72.dp).padding(end = 4.dp), color = Am.Caption, maxLines = 1, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(8.sp, 12.sp, 0.5.sp))
        Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(6.dp)).background(Am.PanelInset).clickable { open = true }.padding(horizontal = 10.dp), Alignment.CenterStart) {
            Text(mode.custom?.name?.takeUnless { mode.smart } ?: stringResource(if (mode.smart) R.string.draw_brush_smart else mode.preset.labelRes()), Modifier.padding(end = 18.dp), color = Am.Accent, fontSize = 12.sp, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Icon(ChromeIcons.ChevronDown, null, Modifier.align(Alignment.CenterEnd).size(16.dp), tint = Am.OnDark)
            app.absentmotion.ui.theme.Presence(open) {
                MenuPopup(DropOrRise, { open = false }) {
                    for (preset in BrushPreset.entries) MenuRow(stringResource(preset.labelRes())) { mode.choose(preset); open = false }
                    if (mode.target == StrokeTarget.Mask) MenuRow(stringResource(R.string.draw_brush_smart)) { mode.smart = true; open = false }
                    MenuRow(stringResource(R.string.draw_more_brushes), divider = true) { open = false; mode.brushesOpen = true }
                }
            }
        }
    }
    val look = mode.look?.takeUnless { mode.smart } ?: return
    Row(Modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(6.dp)).clickable { advanced = !advanced }, verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.shape_param_advanced), Modifier.weight(1f), color = Am.Caption, fontSize = 12.sp, maxLines = 1)
        Icon(if (advanced) ChromeIcons.ChevronDown else ChromeIcons.ChevronRight, null, Modifier.padding(end = 10.dp).size(16.dp), tint = Am.OnDark)
    }
    if (advanced) {
        PercentRow(stringResource(R.string.shape_param_spacing), look.spacing.coerceAtMost(1f)) { mode.look = look.copy(spacing = it) }
        PercentRow(stringResource(R.string.draw_flow), look.flow) { mode.look = look.copy(flow = it.coerceAtLeast(0.01f)) }
        PercentRow(stringResource(R.string.draw_grain), look.grain) { mode.look = look.copy(grain = it) }
    }
}

@Composable
private fun BrushSettings(state: EditorState, mode: FreehandMode, modifier: Modifier) {
    val settings = mode.settings
    Column(modifier.deskVerticalScroll().padding(horizontal = 8.dp).padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (mode.tool == DrawTool.Eraser) {
            Choices(stringResource(R.string.draw_erase), listOf(stringResource(R.string.draw_erase_pixels) to false, stringResource(R.string.draw_erase_strokes) to true), mode.wholeStrokes, true) { mode.wholeStrokes = it }
            if (mode.target == StrokeTarget.Mask && !mode.wholeStrokes) {
                Choices(stringResource(R.string.draw_brush_smart), listOf(stringResource(R.string.audio_choice_on) to true, stringResource(R.string.audio_choice_off) to false), mode.smart, true) { mode.smart = it }
            }
        } else {
            PercentRow(stringResource(R.string.draw_opacity), app.absentmotion.platform.Color.alpha(mode.color) / 255f) { mode.opacity(it) }
        }
        PercentRow(stringResource(R.string.draw_hardness), settings.hardness) { settings.hardness = it }
        PercentRow(stringResource(R.string.draw_smoothing), settings.smoothing) { settings.smoothing = it }
        if (mode.tool == DrawTool.Pen || mode.tool == DrawTool.Brush) {
            Choices(stringResource(R.string.draw_pressure), Pressure.entries.map { stringResource(it.labelRes()) to it }, mode.pressure, true) { mode.pressure = it }
        }
        if (mode.tool == DrawTool.Brush) BrushLookRows(mode)
        if (mode.target == StrokeTarget.Paint) {
            val layer = state.scene.layer(mode.layerId)
            Choices(stringResource(R.string.draw_past_edges), listOf(stringResource(R.string.audio_choice_on) to true, stringResource(R.string.audio_choice_off) to false), layer?.paintSpills == true, layer != null) { on ->
                state.edit { it.update(mode.layerId) { l -> l.withPaintSpill(on) } }
            }
        }
    }
}

@Composable
private fun PercentRow(label: String, value: Float, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(72.dp).padding(end = 4.dp), color = Am.Caption, maxLines = 1, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(8.sp, 12.sp, 0.5.sp))
        ThinSlider(value, { onChange((it * 100).roundToInt() / 100f) }, Modifier.weight(1f).padding(horizontal = 6.dp), active = Am.Accent, inactive = Am.FieldHi, thumb = Am.OnDark)
        TypedValue(KeypadField(label, (value * 100).roundToInt().toFloat(), "%", 0f, 100f), Modifier.size(40.dp, 22.dp).clip(RoundedCornerShape(4.dp)).background(Am.Field), onDone = { onChange(it.roundToInt() / 100f) }) {
            Text("${(value * 100).roundToInt()}%", color = Am.Accent, fontSize = 12.sp, maxLines = 1)
        }
    }
}

@Composable
private fun ZoomGroup(state: EditorState, modifier: Modifier) {
    Row(modifier.clip(RoundedCornerShape(6.dp)).background(Am.Panel.copy(alpha = 0.92f)), verticalAlignment = Alignment.CenterVertically) {
        DeskIcon(ChromeIcons.Minus, deskShortcut(R.string.a11y_zoom_out, DeskAlt + "-"), size = 32.dp) { state.zoomStep(false) }
        Hint(deskShortcut(R.string.desk_fit, DeskAlt + "0")) {
            Box(Modifier.height(32.dp).widthIn(min = 48.dp).clip(RoundedCornerShape(6.dp)).clickable { state.resetCanvasView() }.padding(horizontal = 6.dp), Alignment.Center) {
                Text("${(state.canvasZoom * 100).toInt()}%", color = Am.OnDark, fontSize = 12.sp, maxLines = 1)
            }
        }
        DeskIcon(ChromeIcons.Plus, deskShortcut(R.string.a11y_zoom_in, DeskAlt + "="), size = 32.dp) { state.zoomStep(true) }
    }
}

@Composable
private fun DrawColorPicker(argb: Int, onChange: (Int) -> Unit, modifier: Modifier) {
    val start = remember { FloatArray(3).also { app.absentmotion.platform.Color.colorToHSV(argb, it) } }
    var hue by remember { mutableFloatStateOf(start[0]) }
    var sat by remember { mutableFloatStateOf(start[1]) }
    var bright by remember { mutableFloatStateOf(start[2]) }
    var opacity by remember { mutableFloatStateOf(app.absentmotion.platform.Color.alpha(argb) / 255f) }
    LaunchedEffect(argb) {
        opacity = app.absentmotion.platform.Color.alpha(argb) / 255f
        if (app.absentmotion.platform.Color.HSVToColor(floatArrayOf(hue, sat, bright)) != (argb or 0xFF000000.toInt())) {
            app.absentmotion.platform.Color.colorToHSV(argb, start)
            hue = start[0]; sat = start[1]; bright = start[2]
        }
    }
    fun emit() = onChange(app.absentmotion.platform.Color.HSVToColor((opacity * 255).roundToInt(), floatArrayOf(hue, sat, bright)))
    val hueColor = Color(app.absentmotion.platform.Color.HSVToColor(floatArrayOf(hue, 1f, 1f)))
    val opaque = Color(app.absentmotion.platform.Color.HSVToColor(floatArrayOf(hue, sat, bright)))
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(4.dp)).dragPoint { p, s ->
            sat = (p.x / s.width).coerceIn(0f, 1f); bright = 1f - (p.y / s.height).coerceIn(0f, 1f); emit()
        }) {
            drawRect(Brush.horizontalGradient(listOf(Color.White, hueColor)))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
            knob(Offset(sat * size.width, (1f - bright) * size.height), opaque)
        }
        Canvas(Modifier.width(28.dp).fillMaxHeight().clip(RoundedCornerShape(4.dp)).dragPoint { p, s -> hue = (p.y / s.height).coerceIn(0f, 1f) * 359.9f; emit() }) {
            drawRect(Brush.verticalGradient(List(7) { Color(app.absentmotion.platform.Color.HSVToColor(floatArrayOf(it * 60f % 360f, 1f, 1f))) }))
            knob(Offset(size.width / 2, hue / 359.9f * size.height), hueColor)
        }
        Canvas(Modifier.width(28.dp).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(Color(0xFFB0B0B0)).dragPoint { p, s -> opacity = 1f - (p.y / s.height).coerceIn(0f, 1f); emit() }) {
            drawRect(Brush.verticalGradient(listOf(opaque, opaque.copy(alpha = 0f))))
            knob(Offset(size.width / 2, (1f - opacity) * size.height), opaque.copy(alpha = opacity))
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.knob(at: Offset, fill: Color) {
    drawCircle(Color.Black, 9.dp.toPx(), at)
    drawCircle(Color.White, 8.dp.toPx(), at)
    drawCircle(fill, 6.dp.toPx(), at)
}

@Composable
private fun Modifier.dragPoint(onPoint: androidx.compose.ui.unit.Density.(Offset, IntSize) -> Unit): Modifier {
    val point by rememberUpdatedState(onPoint)
    return pointerInput(Unit) { followPoint { p, s -> point(p, s) } }
}

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.followPoint(onPoint: androidx.compose.ui.unit.Density.(Offset, IntSize) -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        onPoint(down.position, size)
        down.consume()
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            if (change.positionChange() != Offset.Zero) onPoint(change.position, size)
            change.consume()
        }
    }
}
