package app.absentmotion.ui.editor

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.offset
import app.absentmotion.editor.SpaceDrag
import app.absentmotion.editor.SpaceTool
import app.absentmotion.editor.draggedAlong
import app.absentmotion.editor.draggedAround
import app.absentmotion.editor.draggedWide
import app.absentmotion.editor.gizmo
import app.absentmotion.editor.gizmoShown
import app.absentmotion.editor.hasSpaceCamera
import app.absentmotion.editor.placeOnFloor
import app.absentmotion.editor.seeFromCamera
import app.absentmotion.editor.spaceDragText
import app.absentmotion.editor.standsInSpace
import app.absentmotion.editor.unplaced
import androidx.compose.foundation.gestures.detectDragGestures
import app.absentmotion.model.effectProperty
import app.absentmotion.model.valueAt
import app.absentmotion.model.withEffect
import app.absentmotion.model.withEffectProperty
import app.absentmotion.ui.adaptive.deskLayout
import androidx.compose.ui.semantics.semantics
import app.absentmotion.ui.theme.pressShape
import android.graphics.Rect
import android.os.Build
import app.absentmotion.platform.SystemClock
import app.absentmotion.platform.ViewConfiguration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import app.absentmotion.editor.PreviewCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.activeCropBox
import app.absentmotion.editor.cameraDragged
import app.absentmotion.editor.clearSelection
import app.absentmotion.editor.switchLayer
import app.absentmotion.editor.viewedCamera
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.place
import app.absentmotion.editor.colliderOutline
import app.absentmotion.model.effects
import app.absentmotion.editor.withWorldLocation
import app.absentmotion.editor.movedTogether
import app.absentmotion.editor.setCrop
import app.absentmotion.model.cropBox
import app.absentmotion.model.cropIndex
import app.absentmotion.model.cropRatio
import app.absentmotion.editor.inverseMap
import app.absentmotion.editor.LayerPoints
import app.absentmotion.editor.Place
import app.absentmotion.editor.middleOf
import app.absentmotion.editor.slidOnItsPlane
import app.absentmotion.editor.standing
import app.absentmotion.editor.steppedInSpace
import app.absentmotion.editor.steppedTogether
import app.absentmotion.editor.projected
import app.absentmotion.editor.unmapVector
import app.absentmotion.model.Pt
import app.absentmotion.platform.Matrix
import app.absentmotion.engine.PreviewView
import app.absentmotion.engine.SpaceEye
import app.absentmotion.engine.SpaceView
import app.absentmotion.model.withGradient
import app.absentmotion.model.gradient
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.formatFloats
import app.absentmotion.model.isKeyframed
import app.absentmotion.model.textAlign
import app.absentmotion.model.withResizedTextWrap
import app.absentmotion.model.wrapWidth
import app.absentmotion.model.onTextPath
import app.absentmotion.ui.editor.panels.EyedropperLoupe
import app.absentmotion.ui.editor.panels.SnapScene
import app.absentmotion.ui.editor.panels.pivotFrame
import app.absentmotion.ui.editor.panels.previewSnapAxes
import app.absentmotion.library.PreviewQuality
import app.absentmotion.ui.editor.panels.snapScene
import app.absentmotion.ui.editor.panels.spaceSnapAxes
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.presence
import app.absentmotion.ui.theme.Presence
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import app.absentmotion.ui.HoldName

internal val EditorState.livePanel: EditorPanel get() = if (selectedId == null) EditorPanel.Tools else panel

internal fun previewFrame(width: Float, height: Float, reserve: Float, sceneW: Float, sceneH: Float, zoom: Float, pan: Offset): Triple<Float, Float, Float> {
    val free = width - reserve.coerceAtMost(width / 2f)
    val fit = if (width <= 0f || height <= 0f || sceneW <= 0f || sceneH <= 0f) 1f else min(free / sceneW, height / sceneH).coerceAtLeast(1e-4f)
    val scale = (fit * zoom).coerceAtLeast(1e-4f)
    val dx = min(width / 2f, free - sceneW * fit / 2f) - (sceneW / 2 - pan.x) * scale
    val dy = height / 2 - (sceneH / 2 - pan.y) * scale
    return Triple(scale, dx, dy)
}

private val SameFloats = object : androidx.compose.runtime.SnapshotMutationPolicy<FloatArray?> {
    override fun equivalent(a: FloatArray?, b: FloatArray?) = a contentEquals b
}

internal class PreviewModel(val state: EditorState) {
    var size by mutableStateOf(IntSize.Zero)
    var reserve by mutableFloatStateOf(0f)
    var gesture by mutableIntStateOf(IDLE)
    var quad by mutableStateOf<FloatArray?>(null, SameFloats)
    var plane by mutableStateOf<FloatArray?>(null, SameFloats)
    var world by mutableStateOf<FloatArray?>(null, SameFloats)
    var body by mutableStateOf<FloatArray?>(null, SameFloats)
    var multiBox by mutableStateOf<FloatArray?>(null, SameFloats)
    var multiMoving by mutableStateOf(false)
    var snapScene by mutableStateOf<SnapScene?>(null)
    var hint by mutableStateOf(false)
    var hintLabel by mutableStateOf("")
    var tapGeneration = 0
    val fixedView: Boolean get() = state.drawing is app.absentmotion.editor.TrackMode || state.drawing is app.absentmotion.editor.FaceMode
    val viewZoom: Float get() = if (fixedView) 1f else state.canvasZoom
    private val placed by derivedStateOf {
        previewFrame(size.width.toFloat(), size.height.toFloat(), reserve, state.scene.width.toFloat(), state.scene.height.toFloat(), viewZoom, if (fixedView) Offset.Zero else state.canvasPan)
    }
    val scale: Float get() = placed.first
    val dx: Float get() = placed.second
    val dy: Float get() = placed.third
    val offset: Offset get() = Offset(dx, dy)
}

internal class PlayPace {
    var divisor by mutableIntStateOf(1)
        private set
    private var scene: Any? = null
    private var slow = 0
    private var easy = false

    fun start(scene: Any) {
        divisor = if (scene !== this.scene) 1 else if (easy) maxOf(1, divisor / 2) else divisor
        this.scene = scene
        slow = 0
        easy = false
    }

    fun drawn(ms: Double, fps: Int) {
        val budget = (2000.0 / fps.coerceAtLeast(1)).coerceAtMost(66.7)
        easy = ms * 4 < budget
        slow = if (ms > budget * 3) slow + 2 else if (ms > budget) slow + 1 else 0
        if (slow >= 4 && divisor < PreviewQuality.Quarter.divisor) { divisor *= 2; slow = 0 }
    }
}

internal class ScrubPace {
    var divisor by mutableIntStateOf(1)
        private set
    private var ready = 1
    private var steps = 0
    private var seen = Long.MIN_VALUE

    fun moved(renders: Long, ms: Double) {
        if (++steps < 3) return
        if (seen == Long.MIN_VALUE || renders >= seen + 2) {
            if (ms > 40 && ready < PreviewQuality.Quarter.divisor) ready *= 2 else if (steps == 3 && ms < 8 && ready > 1) ready /= 2
            seen = renders
        }
        divisor = ready
    }

    fun rested() {
        steps = 0
        divisor = 1
    }
}

internal class PreviewFacts(val divisor: Int, val cacheUsable: Boolean, val cachedPlaying: State<Boolean>, val live: LiveHandoff)

@Composable
internal fun previewFacts(model: PreviewModel, refPx: Float): PreviewFacts = with(model) {
    val scene = state.scene
    val editingText = state.livePanel == EditorPanel.EditText
    val mediaRevision by state.engine.mediaRevision.collectAsState()
    val pace = remember(state) { PlayPace() }
    LaunchedEffect(state.playing) {
        if (state.playing) pace.start(state.scene.node)
        var seen = state.engine.renders
        while (state.playing) {
            kotlinx.coroutines.delay(250)
            val now = state.engine.renders
            if (now == seen) continue
            seen = now
            pace.drawn(state.engine.lastRenderMs, state.scene.fps)
        }
    }
    val scrub = remember(state) { ScrubPace() }
    LaunchedEffect(state) {
        var before: Int? = null
        snapshotFlow { state.timeMs.takeUnless { state.playing } }.collectLatest { timeMs ->
            val moved = before != null && timeMs != null
            before = timeMs
            if (moved) {
                scrub.moved(state.engine.renders, state.engine.lastRenderMs)
                kotlinx.coroutines.delay(300)
            }
            scrub.rested()
        }
    }
    val auto = state.settings.previewQuality == PreviewQuality.Auto
    var autoDivisor by remember { mutableIntStateOf(1) }
    var autoSettled by remember { mutableStateOf(true) }
    LaunchedEffect(auto) {
        if (!auto) return@LaunchedEffect
        var slow = 0
        var quick = 0
        var seen = state.engine.renders
        while (true) {
            if (autoSettled) snapshotFlow { autoSettled }.first { !it }
            kotlinx.coroutines.delay(200)
            val now = state.engine.renders
            if (now == seen || autoSettled) continue
            seen = now
            val budget = (1000.0 / state.scene.fps.coerceAtLeast(1)).coerceAtMost(33.4) * (if (state.playing) 1.5 else 2.5)
            val last = state.engine.lastRenderMs
            if (last > budget) { slow++; quick = 0 } else if (last * 3 < budget) { quick++; slow = 0 } else { slow = 0; quick = 0 }
            if (slow >= 2 && autoDivisor < PreviewQuality.Quarter.divisor) { autoDivisor *= 2; slow = 0 }
            if (quick >= 6 && autoDivisor > 1) { autoDivisor /= 2; quick = 0 }
        }
    }
    LaunchedEffect(auto) {
        if (!auto) return@LaunchedEffect
        snapshotFlow { state.timeMs.takeUnless { state.playing } to gesture }.collectLatest { (timeMs, moving) ->
            autoSettled = false
            if (timeMs != null && moving == IDLE) { kotlinx.coroutines.delay(300); autoSettled = true }
        }
    }
    val spared by state.engine.memoryDivisor.collectAsState()
    val divisor = maxOf(spared, when {
        auto -> if (autoSettled) 1 else autoDivisor
        state.settings.quickerWhileMoving && (state.playing || gesture != IDLE) -> PreviewQuality.Quarter.divisor
        state.playing -> maxOf(state.settings.previewQuality.divisor, pace.divisor)
        else -> maxOf(state.settings.previewQuality.divisor, scrub.divisor)
    })
    val quality = 1f / divisor
    val selection = if (MultiSelect.ids.isNotEmpty()) MultiSelect.ids.toList() else listOfNotNull(state.selectedId)

    val handles = when {
        state.drawing != null -> state.drawing!!.handlesCode
        state.livePanel == EditorPanel.Crop -> HIDDEN
        gesture != IDLE -> gesture
        state.livePanel == EditorPanel.MoveTransform && state.keyTarget?.ref == PropRef.Location -> -2
        state.livePanel == EditorPanel.Effects -> 8
        state.livePanel != EditorPanel.Tools -> -1
        else -> 8
    }
    val shownId = state.selectedId?.takeIf { handles != HIDDEN && !editingText } ?: 0
    var settled by remember { mutableStateOf(false) }
    val blurred = remember(state.scene) { state.scene.node.hasMotionBlur() }
    LaunchedEffect(state.scene) {
        snapshotFlow { state.timeMs.takeUnless { state.playing } }.collectLatest { timeMs ->
            settled = false
            if (timeMs != null) { kotlinx.coroutines.delay(300); settled = true }
        }
    }
    val baseView = if (size.width > 0) PreviewView(
        0, scale * quality, dx * quality, dy * quality, shownId, handles,
        pixels = state.pixelMode, divisor = divisor, gridSpacing = if (state.gridMode) state.gridSpacing.toFloat() else 0f,
        solo = state.soloMode, soloIds = selection, camera = state.cameraMode, guides = if (state.spaceView == null) state.snapGuides else emptyList(), refPx = refPx * quality,
        accurateBlur = state.settings.fullMotionBlur || settled && blurred, surfaceWidth = size.width,
        space = state.spaceView, moving = !settled,
    ) else null
    val cacheMatch by remember(state, mediaRevision) { derivedStateOf { cacheMatches(state, mediaRevision) } }
    val cacheUsable = state.spaceView == null && cacheMatch && app.absentmotion.editor.cacheFrameSize(scene.width, scene.height, scale, divisor).first <= (PreviewCache.player?.width ?: 0) * 1.25f
    val usable = rememberUpdatedState(cacheUsable)
    val cachedPlaying = remember(state) { derivedStateOf { usable.value && state.playing && PreviewCache.covers(state.frame) } }
    val live = remember { LiveHandoff() }
    SideEffect {
        PreviewCache.fit = scale / viewZoom
        PreviewCache.checkerCell = 25f * (if (refPx > 0f) refPx * quality else size.width * quality / 1080f)
    }
    LaunchedEffect(baseView) {
        if (baseView != null) {
            snapshotFlow { Triple(state.timeMs, state.frame, cachedPlaying.value) }.collect { (timeMs, frame, cached) ->
                if (state.presetsOpen) state.previewView = baseView.copy(timeMs = timeMs)
                else if (cached) live.onCached(frame)
                else live.onLive(state.engine.setView(baseView.copy(timeMs = timeMs).also { state.previewView = it }))
            }
        }
    }

    var quadFor by remember { mutableStateOf<Any?>(null) }
    val hasCamera = remember(state.scene) { state.scene.layers.any { it.kind == "camera" } }
    LaunchedEffect(hasCamera) { state.cameraMode = hasCamera }
    val cropping = state.livePanel == EditorPanel.Crop
    val shownChange = state.previewChange
    val realCropping = cropping && state.cropPage == 1
    LaunchedEffect(state.selectedId, scene, mediaRevision, state.cameraMode, cropping, shownChange, realCropping) {
        if (quadFor != listOf(state.selectedId, cropping, shownChange, realCropping)) {
            quadFor = listOf(state.selectedId, cropping, shownChange, realCropping)
            quad = null
            plane = null
            world = null
            body = null
        }
        if (cropping && shownChange == null && !realCropping) return@LaunchedEffect
        snapshotFlow { state.timeMs.takeUnless { state.playing } to state.spaceView }.collectLatest { (timeMs, space) ->
            if (timeMs == null) return@collectLatest
            val id = state.selectedId
            val frame = id?.let { state.engine.layerQuad(it, timeMs, space) }
            val matrices = id?.let { state.engine.layerMatrix(it, timeMs, space) }
            val whole = id?.takeIf { space != null && state.selected?.kind in WholeBodies }?.let { state.engine.layerBounds(it, timeMs, space) }
            quad = frame
            plane = matrices?.copyOfRange(9, 18)
            world = matrices?.copyOfRange(0, 9)
            body = whole
        }
    }

    val multiIds = MultiSelect.ids
    LaunchedEffect(multiIds, scene, mediaRevision) {
        if (multiIds.isEmpty()) { multiBox = null; return@LaunchedEffect }
        snapshotFlow { state.timeMs.takeUnless { state.playing } to state.spaceView }.collectLatest { (timeMs, space) ->
            if (timeMs == null) return@collectLatest
            val boxes = multiIds.mapNotNull { state.engine.layerBounds(it, timeMs, space) }
            multiBox = if (boxes.isEmpty()) null else floatArrayOf(boxes.minOf { it[0] }, boxes.minOf { it[1] }, boxes.maxOf { it[2] }, boxes.maxOf { it[3] })
        }
    }

    val adjust = state.pointAdjust.takeIf { state.livePanel == EditorPanel.Effects }
    adjust?.let { hintLabel = it.label }
    LaunchedEffect(adjust) {
        hint = adjust != null
        if (adjust != null) { delay(2500); hint = false }
    }

    LaunchedEffect(state.selectedId, state.scene.layers, state.playing) {
        val id = state.selectedId ?: return@LaunchedEffect
        if (!state.playing) snapshotFlow { state.timeMs }.collectLatest { delay(120); snapScene = state.snapScene(id) }
    }
    PreviewFacts(divisor, cacheUsable, cachedPlaying, live)
}

@Composable
fun Preview(state: EditorState, modifier: Modifier = Modifier, reserveEnd: Dp = 0.dp) {
    val model = remember(state) { PreviewModel(state) }
    model.reserve = with(LocalDensity.current) { reserveEnd.toPx() }
    val refPx = if (LocalWide.current) LocalDensity.current.density * PhoneWidth.value / 1080f else 0f
    val facts = previewFacts(model, refPx)
    val scene = state.scene
    val editingText = state.livePanel == EditorPanel.EditText
    val size = model.size
    val scale = model.scale
    val dx = model.dx
    val dy = model.dy
    val quad = model.quad
    val scope = rememberCoroutineScope()
    val tick = rememberHaptic(state)

    val view = LocalView.current
    val screenDensity = LocalDensity.current.density
    val focusManager = LocalFocusManager.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    val edgeQuad = quad.takeUnless { state.playing }
    val edgePoints = if (edgeQuad == null || state.selectedId == null) emptyList() else {
        val corners = List(4) { Offset(edgeQuad[2 * it], edgeQuad[2 * it + 1]) * scale + Offset(dx, dy) }
        if (state.livePanel == EditorPanel.Crop) state.activeCropBox(state.selected)?.let { cropHandles(corners, it) }.orEmpty() else handlesOf(corners)
    }
    DisposableEffect(view, edgePoints, origin, state.drawing != null) {
        val installed = Build.VERSION.SDK_INT >= 29 && state.drawing == null
        if (installed) {
            view.systemGestureExclusionRects = GestureEdges.bands(edgePoints.map { it + origin }, view.width.toFloat(), screenDensity).map { Rect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt()) }
        }
        onDispose { if (installed) view.systemGestureExclusionRects = emptyList() }
    }

    var wheelEnd by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val glide = rememberZoomGlide(state) { Triple(scale, dx, dy) }
    val wheelView = if (!app.absentmotion.ui.adaptive.DeskLayout.pointer || model.fixedView) Modifier else app.absentmotion.platform.previewWheel { delta, at, zoom, alt, shift ->
        if (state.spaceView != null) {
            state.turnSpace { it.zoom(kotlin.math.exp(-delta.y * 0.1f)) }
        } else if (alt && !zoom && state.selectedId != null && !state.playing) {
            val amount = if (delta.y != 0f) delta.y else delta.x
            if (shift) state.editSelected(key = WHEEL_KEY) { it.withRotation(it.rotation + wheelTurn(amount)) }
            else wheelScaleLayer(state, at, wheelFactor(amount), model.plane, scale, Offset(dx, dy))
            wheelEnd?.cancel()
            val wheelNode = state.scene.node
            wheelEnd = scope.launch { delay(WHEEL_IDLE_MS); if (state.scene.node === wheelNode) state.endGesture() }
        } else if (zoom || alt) {
            glide(at, -delta.y * 0.1f)
        } else {
            state.canvasPan -= delta * (40f / scale)
            state.zoomShown++
        }
    }
    val panScale by rememberUpdatedState(scale)
    val middlePan = if (!app.absentmotion.ui.adaptive.DeskLayout.pointer || model.fixedView) Modifier else Modifier.pointerInput(state) {
        awaitPointerEventScope {
            var last: Offset? = null
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull() ?: continue
                val from = last
                if (from == null) {
                    if (event.type != PointerEventType.Press || !event.buttons.isTertiaryPressed) continue
                    app.absentmotion.platform.dragPastEdgeNow()
                    last = change.position
                    state.zoomShown++
                } else if (event.buttons.isTertiaryPressed) {
                    val d = change.position - from
                    if (state.spaceView != null) state.turnSpace { it.pan(d.x, d.y, panScale) } else state.canvasPan += d / panScale
                    last = change.position
                } else last = null
                event.changes.forEach { it.consume() }
            }
        }
    }
    var touching by remember { mutableStateOf(false) }
    val touchWatch = Modifier.pointerInput(Unit) {
        awaitPointerEventScope { while (true) touching = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed } }
    }
    Box(modifier.background(Am.PreviewBg).onSizeChanged { model.size = it }.onGloballyPositioned { origin = it.positionInRoot(); state.previewArea = androidx.compose.ui.geometry.Rect(origin, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }.then(wheelView).then(middlePan).then(touchWatch)) {
        app.absentmotion.platform.SceneSurface(state.engine, facts.divisor, size, Modifier.fillMaxSize(), stillKey = state) { state.previewSurface = it }
        CachedFrame(state, facts.cacheUsable, facts.live, dx, dy, scene.width * scale, scene.height * scale)
        if (state.countInRemaining > 0) Text(
            state.countInRemaining.toString(), Modifier.align(Alignment.Center), color = Color.White,
            fontSize = 96.sp, fontWeight = FontWeight.Bold, style = TextStyle(shadow = Shadow(Color.Black, Offset(2f, 2f), 8f)),
        )
        Box(
            Modifier.fillMaxSize().pointerInput(state) { previewGestures(model, scope, tick) { focusManager.clearFocus() } },
        )
        if (MultiSelect.ids.isNotEmpty() && state.selectedId == null && !model.multiMoving && !state.playing && state.drawing == null) model.multiBox?.let { b ->
            MultiSelectionBox(b, scale, Offset(dx, dy), if (refPx > 0f) refPx else size.width / 1080f)
        }
        Presence(model.hint) { SwipeHint(model.hintLabel, Modifier.align(Alignment.Center).presence()) }
        if (state.drawing == null) {
            if (state.spaceView != null) Column(Modifier.align(Alignment.TopStart)) {
                SpaceHud(state, Modifier)
                SpaceTools(state, scope)
            }
            else CanvasZoomHud(state, Modifier.align(Alignment.TopStart))
        }
        if (state.drawing == null && !editingText) {
            RenderPreviewNotes(state, Modifier.align(Alignment.TopCenter))
            PreRenderBadge(facts.cachedPlaying, Modifier.align(Alignment.TopEnd))
        }
        Presence(state.cameraTip && !LocalWide.current) { CameraTip(state, Modifier.align(Alignment.BottomEnd).presence()) }
        EyedropperLoupe(state, Modifier.fillMaxSize())
        val frame = quad.takeUnless { state.playing }?.takeIf { editingText || state.panel == EditorPanel.ColorFill }?.let { q -> state.selected?.let { uncroppedQuad(q, it) } ?: q }
        GradientHandles(state, frame, scale, Offset(dx, dy))
        CropOverlay(state, quad.takeUnless { state.playing }, scale, Offset(dx, dy))
        CropAutoView(state, quad.takeUnless { state.playing }, size, with(LocalDensity.current) { reserveEnd.toPx() }, touching)
        state.layerPoints?.let { points -> (model.world ?: FlatPlane.takeIf { points.scene })?.takeUnless { state.playing }?.let { LayerPointsOverlay(points, it, scale, Offset(dx, dy)) } }
        if (state.drawing == null && !editingText) ColliderOverlay(state, scale, Offset(dx, dy))
        if (!state.playing && state.drawing == null && !editingText && state.spaceView == null && state.selected != null) MotionPathOverlay(state, scale, Offset(dx, dy))
        if (state.settings.safeZones) SafeZoneOverlay(scene.width, scene.height, scale, Offset(dx, dy))
        if (state.gizmoShown) Canvas(Modifier.fillMaxSize()) { drawGizmo(state, scale, Offset(dx, dy)) }
        if (state.spaceView != null && state.snapGuides.isNotEmpty()) Canvas(Modifier.fillMaxSize()) { drawSpaceGuides(state, scale, Offset(dx, dy), if (refPx > 0f) refPx else size.width / 1080f) }
        if (editingText && frame != null) Canvas(Modifier.fillMaxSize()) { drawTextFrame(state.selected, frame, scale, Offset(dx, dy)) }
    }
}

internal fun DrawScope.drawTextFrame(layer: Layer?, q: FloatArray, scale: Float, offset: Offset) {
    val points = List(4) { Offset(q[2 * it], q[2 * it + 1]) * scale + offset }
    for (i in 0..3) drawLine(Am.Accent, points[i], points[(i + 1) % 4], 1.dp.toPx())
    if (layer?.onTextPath == true) return
    val handle = if (layer?.textAlign == "right") (points[0] + points[3]) / 2f else (points[1] + points[2]) / 2f
    drawCircle(Am.AccentDeep, 8.dp.toPx(), handle)
    drawCircle(Am.Accent, 7.dp.toPx(), handle)
}

internal suspend fun PointerInputScope.previewGestures(model: PreviewModel, scope: kotlinx.coroutines.CoroutineScope, tick: (HapticFeedbackType) -> Unit, clearFocus: () -> Unit) = with(model) {
    var lastTwoFingerTap = -1_000_000L
    awaitEachGesture {
        val down = awaitFirstDown()
        tapGeneration++
        if (deskLayout && state.livePanel != EditorPanel.EditText && app.absentmotion.platform.textFieldFocused()) clearFocus()
        val canvasGesture = (state.selectedId == null && MultiSelect.ids.isEmpty()) || state.panZoomMode || state.livePanel == EditorPanel.Crop
        val multi = MultiSelect.ids.takeIf { it.isNotEmpty() && state.selectedId == null && !canvasGesture && !state.playing && state.drawing == null }
        val multiFrom = multi?.let { state.scene }
        fun boxed(b: FloatArray) = listOf(Offset(b[0], b[1]), Offset(b[2], b[1]), Offset(b[2], b[3]), Offset(b[0], b[3])).map { it * scale + offset }
        val multiQuad = multi?.let { multiBox }?.let(::boxed)
        val multiCorner = multiQuad?.let { HandleHit.at(it, down.position, HandleHit.reach(it, density)) } ?: -1
        val multiGrab = if (multiCorner >= 0 && multiQuad != null) multiQuad[multiCorner] - down.position else Offset.Zero
        var multiShift = Offset.Zero
        var multiZoom = 1f
        var maxFingers = 1
        var fingers = 1
        var drifted = false
        val starts = HashMap<PointerId, Offset>()
        val startLayer = state.selected
        val shownQuad = quad
        val cropPage = state.cropPage
        val frameQuad = shownQuad?.let { q -> startLayer?.let { if (state.livePanel == EditorPanel.Crop && cropPage == 1) q else uncroppedQuad(q, it) } ?: q }
        val startQuad = (if (state.livePanel == EditorPanel.ColorFill || state.livePanel == EditorPanel.EditText) frameQuad else shownQuad)?.takeUnless { state.playing }
            ?.let { q -> List(4) { Offset(q[2 * it], q[2 * it + 1]) * scale + offset } }
        val planeView = plane?.let { v -> Matrix().apply { setValues(v) } }
        val adjusting = state.pointAdjust.takeIf { state.livePanel == EditorPanel.Effects }
        val cropFrom = if (state.livePanel == EditorPanel.Crop && startQuad != null) state.activeCropBox(startLayer) else null
        val cropGrab = if (cropFrom != null && startQuad != null) cropGrabAt(startQuad, cropFrom, down.position, density) else -1
        val cropLock = state.cropAspect?.let { r -> startQuad?.let { q -> cropRatio(r, (q[1] - q[0]).getDistance(), (q[3] - q[0]).getDistance()) } }
        val turning = state.turner
        val points = state.layerPoints.takeIf { startLayer != null && !state.playing && !state.panZoomMode }
        val worldView = world?.takeUnless { state.playing }?.let { v -> Matrix().apply { setValues(v) } }?.takeIf { it.invert(Matrix()) }
        fun onScreen(p: Pt): Offset? = if (points?.scene == true) Offset(p.x, p.y).takeIf { it.x.isFinite() && it.y.isFinite() }?.let { it * scale + offset }
            else world?.takeIf { worldView != null }?.projected(p)?.let { Offset(it.x, it.y) * scale + offset }
        fun inLayer(at: Offset): Pt? = worldView?.inverseMap(((at - offset) / scale).let { Pt(it.x, it.y) })
        val adjustBox = if (adjusting != null && worldView != null) world?.let { pivotFrame(it, frameQuad).box } else null
        val gradientMode = startLayer != null && startQuad != null && !state.panZoomMode && state.livePanel == EditorPanel.ColorFill && startLayer.fillType == "gradient"
        val pointGrab = if (gradientMode) -1 else points?.points?.indices?.mapNotNull { i -> onScreen(points.points[i])?.let { i to (it - down.position).getDistance() } }
            ?.filter { it.second < 24.dp.toPx() }?.minByOrNull { it.second }?.first ?: -1
        val grabOffset = if (pointGrab >= 0) (onScreen(points!!.points[pointGrab]) ?: down.position) - down.position else Offset.Zero
        if (pointGrab >= 0) points?.pick?.invoke(pointGrab)
        val handle = if (pointGrab >= 0) -1 else if (startLayer != null && startQuad != null && state.livePanel == EditorPanel.EditText && !startLayer.onTextPath) {
            val centre = if (startLayer.textAlign == "right") (startQuad[0] + startQuad[3]) / 2f else (startQuad[1] + startQuad[2]) / 2f
            if ((centre - down.position).getDistance() < 24.dp.toPx()) 9 else -1
        } else if (gradientMode) {
            nearestGradientHandle(startLayer, startQuad, down.position)
        } else if (startLayer != null && startQuad != null && startLayer.kind != "camera" && (state.livePanel == EditorPanel.Tools || (state.livePanel == EditorPanel.Effects && adjusting == null))) {
            HandleHit.at(handlesOf(startQuad), down.position, HandleHit.reach(startQuad, density))
        } else {
            -1
        }
        if (handle in 0..9) gesture = handle
        val handleGrab = if (handle in 0..7 && startQuad != null) handleGrab(handle, startQuad, down.position) else Offset.Zero
        val grab = if (handle >= 10 && startLayer != null && startQuad != null) startLayer.gradient.let { g ->
            boxPoint(startQuad, if (handle == 10) g.x0 else g.x1, if (handle == 10) g.y0 else g.y1) - down.position
        } else Offset.Zero
        val eye = state.spaceView?.takeIf { state.drawing == null }?.let { SpaceEye(it, state.scene.width, state.scene.height) }
        val startPivot = startLayer?.pivot?.let { Pt(it[0], it[1]) }?.let { p -> if (eye == null) onScreen(p) else world?.projected(p)?.let { Offset(it.x, it.y) * scale + offset } }
        val gizmo = if (eye == null || handle in 0..9 || pointGrab >= 0) null else state.gizmo(GizmoLength.toPx() / scale)
        val axis = gizmo?.let { g -> ((down.position - offset) / scale).let { g.grab(it.x, it.y, GizmoReach.toPx() / scale) } } ?: -1
        if (gizmo != null && axis >= 0 && startLayer != null) {
            gesture = HIDDEN
            gizmoDrag(state, gizmo, axis, startLayer, down, tick) { (it - offset) / scale }
            gesture = IDLE
            return@awaitEachGesture
        }
        val stuck = startQuad != null && handleStuck(
            handle, startQuad, startPivot?.takeUnless { startLayer.kind == "embedScene" || (frameQuad !== shownQuad && !inside(startQuad, it)) } ?: ((startQuad[0] + startQuad[2]) / 2f), 8.dp.toPx(),
        )
        val anchor = if (eye == null) null else startLayer?.let { state.scene.standing(it, state.sampleMs) } ?: multi?.let { state.scene.middleOf(it, state.sampleMs) }
        val face = if (eye == null || startLayer == null || startQuad == null || worldView == null) null
            else layerFace(worldView, state.scene.place(startLayer, state.sampleMs), startLayer.skew, startQuad.map { (it - offset) / scale })
        fun flat(at: Offset): Offset? = if (face == null) at else face((at - offset) / scale)
        fun stepTo(to: Offset, from: Offset = down.position): FloatArray? = anchor?.let { at ->
            val (x0, y0) = (from - offset) / scale
            val (x1, y1) = (to - offset) / scale
            eye?.step(at, x0, y0, x1, y1)
        }
        fun slid(layer: Layer, by: Offset, from: Offset): Layer {
            if (face != null) return state.scene.slidOnItsPlane(layer, state.sampleMs, by.x, by.y)
            if (eye != null) return stepTo(from + by, from)?.let { state.scene.steppedInSpace(layer, state.sampleMs, it) } ?: layer
            val shift = (by / scale).let { Pt(it.x, it.y) }.let { planeView?.unmapVector(it) ?: it }
            return state.scene.withWorldLocation(layer, state.sampleMs) { x, y -> x + shift.x to y + shift.y }
        }
        val panOnly = canvasGesture && deskLayout
        val onIt = eye != null && (handle in 0..9 && !(stuck && panOnly) || pointGrab >= 0 || cropGrab >= 0 || multiCorner >= 0 ||
            handle >= 10 && gradientHandleDistance(startLayer!!, startQuad!!, down.position) < 24.dp.toPx() ||
            !panOnly && !state.playing && state.livePanel != EditorPanel.Crop && listOfNotNull(startQuad.takeUnless { startLayer?.kind == "camera" }, body?.let(::boxed), multiQuad)
                .any { onFrame(it, down.position, HandleHit.reach(it, density)) })
        val snapAxes = snapScene?.takeIf { startLayer != null && it.id == startLayer.id && !state.playing && startLayer.kind != "camera" && turning == null }?.let { near ->
            if (eye == null) near.takeIf { plane.isFlat() }?.let { state.scene.previewSnapAxes(startLayer!!, state.sampleMs, it, SnapReach.toPx() / scale) }
            else if (!eye.straight || anchor == null) null
            else state.scene.spaceSnapAxes(anchor, near, SnapReach.toPx() / scale / eye.scaleAt(anchor))
        }
        var snapping = snapAxes != null
        var snapTravel = Offset.Zero
        var snapShown = Offset.Zero
        var spaceTravel = Offset.Zero
        var looking = false
        var moved = false
        var held = Offset.Zero
        var cancelled = false
        var finished = false
        try {
            do {
                val event = awaitPointerEvent()
                if (event.changes.none { it.pressed } && event.changes.any { it.isConsumed }) cancelled = true
                val pan = event.calculatePan()
                val zoom = event.calculateZoom()
                val position = (event.changes.firstOrNull { it.pressed } ?: event.changes.first()).position
                maxFingers = maxOf(maxFingers, event.changes.size)
                fingers = event.changes.count { it.pressed }
                if (!drifted) drifted = event.changes.any { (it.position - starts.getOrPut(it.id) { it.position }).getDistance() > viewConfiguration.touchSlop }
                if (!moved) {
                    moved = event.changes.size > 1 || (position - down.position).getDistance() > viewConfiguration.touchSlop
                    if (!moved) held += pan else looking = eye != null && (fingers > 1 || !onIt)
                }
                if (moved && startLayer != null && state.selectedId != startLayer.id) {
                    held = Offset.Zero
                } else if (moved && looking) {
                    gesture = HIDDEN
                    val by = pan + held
                    val slide = fingers > 1 || deskLayout && event.keyboardModifiers.isShiftPressed
                    state.turnSpace { if (slide) it.pan(by.x, by.y, scale).zoom(zoom) else it.orbit(by.x, by.y) }
                    held = Offset.Zero
                } else if (moved && multi != null && multiFrom != null) {
                    multiMoving = true
                    val ms = state.sampleMs
                    if (multiCorner >= 0 && multiQuad != null) {
                        val centre = (multiQuad[0] + multiQuad[2]) / 2f
                        val factor = if (fingers == 1) handleScale(multiCorner, multiQuad, centre, position + multiGrab, floatArrayOf(1f, 1f), 8.dp.toPx())?.get(0) else null
                        val middle = if (eye == null || anchor == null) null
                            else eye.seen(anchor)?.let { stepTo(centre, Offset(it[0], it[1]) * scale + offset) }?.let { by -> FloatArray(3) { anchor[it] + by[it] } }
                        if (factor != null && middle != null) state.edit(MULTI_KEY) { multiFrom.steppedTogether(multi, ms, middle, factor, FloatArray(3)) }
                        else if (factor != null && eye == null) {
                            val about = (centre - offset) / scale
                            state.edit(MULTI_KEY) { multiFrom.movedTogether(multi, ms, about.x, about.y, factor, 0f, 0f) }
                        }
                    } else if (eye != null && anchor != null) {
                        spaceTravel += pan + held
                        held = Offset.Zero
                        stepTo(down.position + spaceTravel)?.let { by -> state.edit(MULTI_KEY) { multiFrom.steppedTogether(multi, ms, anchor, 1f, by) } }
                    } else {
                        val centroid = event.calculateCentroid(useCurrent = false)
                        if (centroid.isSpecified && (zoom != 1f || pan + held != Offset.Zero)) {
                            val about = (centroid - offset) / scale
                            multiShift = about + (multiShift - about) * zoom + (pan + held) / scale
                            held = Offset.Zero
                            multiZoom *= zoom
                            state.edit(MULTI_KEY) { multiFrom.movedTogether(multi, ms, 0f, 0f, multiZoom, multiShift.x, multiShift.y) }
                        }
                    }
                } else if (moved && pointGrab >= 0 && points != null && fingers == 1) {
                    gesture = HIDDEN
                    inLayer(position + grabOffset)?.let { points.move(pointGrab, it) }
                } else if (moved && startLayer != null && handle >= 10 && startQuad != null) {
                    if (fingers == 1) {
                        val (u, v) = boxFraction(startQuad, position + grab)
                        state.editSelected("gradient-handle") { l ->
                            val g = l.gradient
                            l.withGradient(if (handle == 10) g.copy(x0 = u, y0 = v) else g.copy(x1 = u, y1 = v))
                        }
                    }
                } else if (moved && startLayer != null && handle == 9 && startQuad != null) {
                    val axis = startQuad[1] - startQuad[0]
                    val drag = position - down.position
                    val along = (drag.x * axis.x + drag.y * axis.y) / axis.getDistance().coerceAtLeast(1e-3f)
                    val localX = if (eye != null) (inLayer(position)?.x ?: continue) - (inLayer(down.position)?.x ?: continue)
                        else along / scale * (planeView?.unmapVector(Pt(1f, 0f))?.length ?: 1f) / abs(state.scene.place(startLayer, state.sampleMs).sx).coerceAtLeast(1e-3f)
                    val factor = when (startLayer.textAlign) { "center" -> 2f; "right" -> -1f; else -> 1f }
                    val width = (startLayer.wrapWidth + localX * factor).roundToInt().coerceAtLeast(50)
                    state.editSelected("text-wrap") { startLayer.withResizedTextWrap(width) }
                } else if (moved && startLayer != null && handle >= 0 && startQuad != null && (!stuck || deskLayout && event.keyboardModifiers.isAltPressed)) {
                    val from = startPivot ?: ((startQuad[0] + startQuad[2]) / 2f)
                    val pivot = flat(from) ?: continue
                    if (deskLayout && event.keyboardModifiers.isAltPressed) {
                        val turn = handleTurn((flat(down.position) ?: continue) - pivot, (flat(position) ?: continue) - pivot)
                        state.editSelected(key = "preview-handle") { it.withRotation(startLayer.rotation + turn) }
                        continue
                    }
                    val box = startQuad.mapNotNull(::flat)
                    val now = flat(position + handleGrab) ?: continue
                    val reach = if (face == null) 8.dp.toPx() else 1e-3f
                    if (startLayer.kind == "embedScene" || (frameQuad !== shownQuad && !inside(box, pivot))) {
                        val scaled = handleScale(handle, box, (box[0] + box[2]) / 2f, now, startLayer.scale, reach) ?: continue
                        val shift = centreKept(box, pivot, startLayer.scale, scaled)
                        state.editSelected(key = "preview-handle") { slid(startLayer, shift, from).withTransform("scale", scaled[0], scaled[1]) }
                        continue
                    }
                    val scaled = handleScale(handle, box, pivot, now, startLayer.scale, reach) ?: continue
                    val resized = if (handle >= 4) roundRectResized(startLayer, scaled, startLayer.scale) else null
                    if (resized != null) {
                        val shift = -centreKept(box, pivot, startLayer.scale, scaled)
                        state.editSelected(key = "preview-handle") {
                            val movedLayer = if (shift.x != 0f || shift.y != 0f) slid(startLayer, shift, from) else startLayer
                            roundRectResized(movedLayer, scaled, startLayer.scale) ?: it.withTransform("scale", scaled[0], scaled[1])
                        }
                        continue
                    }
                    state.editSelected(key = "preview-handle") { it.withTransform("scale", scaled[0], scaled[1]) }
                } else if (moved && adjusting != null) {
                    hint = false
                    val step = pan + held
                    held = Offset.Zero
                    if (step != Offset.Zero) {
                        val from = inLayer(position - step)
                        val to = inLayer(position)
                        val width = adjustBox?.let { it[2] - it[0] } ?: 0f
                        val height = adjustBox?.let { it[3] - it[1] } ?: 0f
                        if (!adjusting.scene && from != null && to != null && width > 0f && height > 0f) adjusting.move(to.x - from.x, to.y - from.y, width, height)
                        else (step / scale).let { adjusting.move(it.x, it.y, state.scene.width.toFloat(), state.scene.height.toFloat()) }
                    }
                } else if (moved && cropFrom != null && startQuad != null && cropGrab >= 0 && fingers == 1) {
                    val d = boxFraction(startQuad, position) - boxFraction(startQuad, down.position)
                    val next = if (cropGrab == CROP_INSIDE) cropFrom.moved(d.x, d.y) else cropFrom.dragged(cropGrab, d.x, d.y, cropLock)
                    if (cropPage == 1) state.realCropBox = next else state.setCrop(next, "crop-drag")
                } else if (moved && eye != null && startLayer != null && (turning == null || startLayer.kind == "camera") && state.livePanel != EditorPanel.Crop) {
                    gesture = HIDDEN
                    spaceTravel += pan + held
                    held = Offset.Zero
                    val mods = event.keyboardModifiers
                    val by = stepTo(down.position + spaceTravel)?.let { if (deskLayout && mods.isShiftPressed) lockedAxis(it) else it } ?: continue
                    if (snapAxes != null && !(deskLayout && mods.isAltPressed)) {
                        if (eye.facing != 0) by[0] = snapAxes.first.map(by[0])
                        if (eye.facing != 1) by[1] = snapAxes.second.map(by[1])
                        val guides = (if (eye.facing != 0) snapAxes.first.guidesAt(by[0]) else emptyList()) + (if (eye.facing != 1) snapAxes.second.guidesAt(by[1]) else emptyList())
                        if (guides.any { it !in state.snapGuides }) tick(HapticFeedbackType.SegmentTick)
                        state.snapGuides = guides
                    } else state.snapGuides = emptyList()
                    state.editSelected(key = "preview-gesture") { state.scene.steppedInSpace(startLayer, state.sampleMs, by) }
                } else if (moved && canvasGesture && (fingers > 1 || deskLayout)) {
                    val move = (pan + held) / scale
                    held = Offset.Zero
                    val next = (state.canvasZoom * zoom).coerceIn(0.01f, 64f)
                    val centroid = event.calculateCentroid(useCurrent = false)
                    val about = if (centroid.isSpecified) (centroid - offset) / scale - Offset(state.scene.width / 2f, state.scene.height / 2f) else Offset.Zero
                    state.canvasPan = pinchedPan(state.canvasPan + move, about, next / state.canvasZoom)
                    state.canvasZoom = next
                    state.zoomShown++
                } else if (moved && state.livePanel == EditorPanel.Crop) {
                    held = Offset.Zero
                } else if (moved && startLayer?.kind == "camera" && !(canvasGesture && fingers > 1)) {
                    gesture = HIDDEN
                    val move = (pan + held) / scale
                    held = Offset.Zero
                    val lens = state.cameraMode && state.scene.viewedCamera(state.sampleMs)?.id == startLayer.id
                    state.editSelected(key = "preview-gesture") { state.scene.cameraDragged(it, state.sampleMs, move.x, move.y, zoom, lens) }
                } else if (moved && turning != null && !(canvasGesture && fingers > 1)) {
                    gesture = HIDDEN
                    turning(if (fingers > 1) Offset.Zero else (pan + held) / density, if (fingers > 1) event.calculateRotation() else 0f)
                    held = Offset.Zero
                } else if (moved && state.selectedId != null && !(canvasGesture && fingers > 1)) {
                    gesture = HIDDEN
                    val s = scale
                    val move = ((pan + held) / s).let { Pt(it.x, it.y) }.let { planeView?.unmapVector(it) ?: it }
                    held = Offset.Zero
                    val centroid = event.calculateCentroid(useCurrent = false)
                    val about = if (centroid.isSpecified) ((centroid - offset) / s).let { Pt(it.x, it.y) }.let { planeView?.inverseMap(it) ?: it } else null
                    if (snapping && (fingers > 1 || zoom != 1f)) {
                        snapping = false
                        snapTravel = snapShown
                        state.snapGuides = emptyList()
                    }
                    val mods = event.keyboardModifiers
                    val axisLock = deskLayout && mods.isShiftPressed && fingers == 1 && zoom == 1f
                    val unsnapped = deskLayout && mods.isAltPressed
                    val axes = snapAxes?.takeIf { snapping }
                    if (axes != null || zoom == 1f || about == null) {
                        snapTravel += Offset(move.x, move.y)
                        val travel = if (axisLock) lockedAxis(snapTravel) else snapTravel
                        val snapped = if (axes == null || unsnapped) travel else Offset(axes.first.map(travel.x), axes.second.map(travel.y))
                        val step = snapped - snapShown
                        snapShown = snapped
                        if (axes != null) {
                            val guides = if (unsnapped) emptyList() else axes.first.guidesAt(snapped.x) + axes.second.guidesAt(snapped.y)
                            if (guides.any { it !in state.snapGuides }) tick(HapticFeedbackType.SegmentTick)
                            state.snapGuides = guides
                        }
                        if (step != Offset.Zero) state.editSelected(key = "preview-gesture") { layer ->
                            state.scene.withWorldLocation(layer, state.sampleMs) { x, y -> x + step.x to y + step.y }
                        }
                    } else {
                        snapTravel += Offset(move.x, move.y)
                        snapShown += Offset(move.x, move.y)
                        state.editSelected(key = "preview-gesture") { layer ->
                            state.scene.withWorldLocation(layer, state.sampleMs) { x, y -> about.x + (x - about.x) * zoom + move.x to about.y + (y - about.y) * zoom + move.y }
                                .withTransform("scale", grownScale(layer.scale[0], zoom), grownScale(layer.scale[1], zoom))
                        }
                    }
                }
                if (moved) event.changes.forEach { if (it.positionChanged()) it.consume() }
            } while (event.changes.any { it.pressed })
            finished = true
        } finally {
            if (snapAxes != null) state.snapGuides = emptyList()
            gesture = IDLE
            multiMoving = false
            if (!finished) {
                if (moved) GestureEditKeys.forEach { state.cancelGesture(it) }
                state.endGesture()
            }
        }
        val farFromDots = gradientMode && gradientHandleDistance(startLayer, startQuad, down.position) > 24.dp.toPx()
        if ((canvasGesture || state.spaceView != null) && maxFingers == 2 && !drifted) {
            if (down.uptimeMillis - lastTwoFingerTap < viewConfiguration.doubleTapTimeoutMillis) {
                if (state.spaceView != null) state.turnSpace { SpaceView() } else state.resetCanvasView()
                lastTwoFingerTap = -1_000_000L
            } else if (SystemClock.uptimeMillis() - down.uptimeMillis < viewConfiguration.doubleTapTimeoutMillis) {
                lastTwoFingerTap = SystemClock.uptimeMillis()
            }
        }
        val tapped = if (!moved && pointGrab < 0 && maxFingers == 1 && points?.tap != null && startQuad != null) {
            inLayer(down.position)?.takeIf { v -> points.source(v).let(::onScreen)?.let { inside(startQuad, it) } == true }
        } else null
        if (cancelled) {
            if (moved) {
                GestureEditKeys.forEach { state.cancelGesture(it) }
            }
            state.endGesture()
        } else if (moved) {
            state.endGesture()
        } else if (pointGrab >= 0) {
            state.endGesture()
        } else if (tapped != null) {
            points?.tap?.invoke(tapped)
        } else if ((handle < 0 || farFromDots) && state.livePanel != EditorPanel.EditText && state.livePanel != EditorPanel.Crop) {
            val point = (down.position - offset) / scale
            val generation = ++tapGeneration
            scope.launch {
                val hit = state.tapTarget(point.x, point.y)
                if (generation != tapGeneration) return@launch
                if (hit == 0L) {
                    state.clearSelection()
                } else if (MultiSelect.active) {
                    MultiSelect.toggle(hit)
                } else {
                    state.switchLayer(hit)
                }
            }
        }
    }
}

@Composable
private fun SpaceHud(state: EditorState, modifier: Modifier) {
    Row(
        modifier.padding(8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xCC1C2030)).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(
            R.string.preview_3d_front to SpaceView(0f, 0f), R.string.preview_3d_top to SpaceView(0f, 84f, 1.85f),
            R.string.preview_3d_side to SpaceView(90f, 0f), R.string.crop_reset to SpaceView(),
        ).forEach { (label, view) ->
            Box(Modifier.height(32.dp).clickable { state.turnSpace { view } }.padding(horizontal = 8.dp), Alignment.Center) {
                Text(stringResource(label), color = if (state.spaceView == view) Am.Accent else Color.White, fontSize = 12.sp, maxLines = 1)
            }
        }
        Box(Modifier.size(32.dp).clickable { state.toggleSpaceView() }, Alignment.Center) {
            Icon(ChromeIcons.Close, stringResource(R.string.action_close), Modifier.size(18.dp), tint = Color.White)
        }
    }
}

@Composable
private fun SpaceTools(state: EditorState, scope: kotlinx.coroutines.CoroutineScope) {
    Row(
        Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xCC1C2030)).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((tool, icon, name) in listOf(
            Triple(SpaceTool.Move, PanelIcons.TabMove, R.string.a11y_tab_move), Triple(SpaceTool.Turn, PanelIcons.TabRotate, R.string.a11y_tab_rotate),
            Triple(SpaceTool.Size, PanelIcons.TabSize, R.string.panel_size),
        )) SpaceToolButton(icon, stringResource(name), state.spaceTool == tool) { state.spaceTool = tool }
        SpaceToolButton(PanelIcons.Magnet, stringResource(R.string.preview_3d_snap), state.settings.spaceSnap) { state.settings.spaceSnap = !state.settings.spaceSnap }
        SpaceToolButton(PanelIcons.Floor, stringResource(R.string.preview_3d_floor), false, state.standsInSpace) { scope.launch { state.placeOnFloor() } }
        SpaceToolButton(PanelIcons.Camera, stringResource(R.string.preview_3d_from_camera), false, state.hasSpaceCamera) { state.seeFromCamera() }
        Box(Modifier.width(64.dp), Alignment.Center) { Text(state.spaceDragText.orEmpty(), color = Color.White, fontSize = 12.sp, maxLines = 1) }
    }
}

@Composable
private fun SpaceToolButton(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, on: Boolean, enabled: Boolean = true, action: () -> Unit) {
    Box(Modifier.size(32.dp).alpha(if (enabled) 1f else 0.4f).clickable(enabled = enabled, onClick = action), Alignment.Center) {
        Icon(icon, name, Modifier.size(18.dp), tint = if (on) Am.Accent else Color.White)
        HoldName(name)
    }
}

@Composable
private fun CanvasZoomHud(state: EditorState, modifier: Modifier) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(state.zoomShown) {
        if (state.zoomShown == 0) return@LaunchedEffect
        shown.snapTo(1f)
        delay(100)
        shown.animateTo(0f, tween(2000))
    }
    val selected = state.selectedId != null || MultiSelect.ids.isNotEmpty()
    Column(modifier.padding(start = 10.dp, top = 10.dp).width(50.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        val zoomLabel = stringResource(R.string.camerapanel_zoom)
        Box(
            Modifier.size(40.dp).alpha(if (selected) 1f else shown.value)
                .then(if (selected) Modifier.semantics { contentDescription = zoomLabel }.clickable(press, null, role = androidx.compose.ui.semantics.Role.Button) { state.panZoomMode = !state.panZoomMode } else Modifier),
            Alignment.Center,
        ) {
            Box(Modifier.pressShape(press, RoundedCornerShape(3.dp))) { CanvasZoomIcon(on = state.panZoomMode, guide = !selected) }
            if (selected) HoldName(zoomLabel)
        }
        Text(
            "${(state.canvasZoom * 100).toInt()}%", Modifier.alpha(shown.value), color = Am.Caption.copy(alpha = 0.6f), fontSize = 12.sp,
            fontWeight = FontWeight.Bold, maxLines = 1,
            style = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.5f), blurRadius = 3f), fontFamily = androidx.compose.material3.LocalTextStyle.current.fontFamily),
        )
    }
}

internal fun DrawScope.drawSwipeArrows() {
    val length = 21.dp.toPx()
    val head = 6.dp.toPx()
    val width = 1.2.dp.toPx()
    val tips = listOf(
        Offset(0f, -1f) to Offset(size.width / 2, 10.dp.toPx()), Offset(0f, 1f) to Offset(size.width / 2, size.height - 10.dp.toPx()),
        Offset(-1f, 0f) to Offset(15.dp.toPx(), size.height / 2), Offset(1f, 0f) to Offset(size.width - 15.dp.toPx(), size.height / 2),
    )
    for ((dir, tip) in tips) {
        val side = Offset(dir.y, dir.x)
        drawLine(Color.White, tip, tip - dir * length, width, StrokeCap.Round)
        drawLine(Color.White, tip, tip - dir * head + side * head, width, StrokeCap.Round)
        drawLine(Color.White, tip, tip - dir * head - side * head, width, StrokeCap.Round)
    }
}

@Composable
private fun SwipeHint(label: String, modifier: Modifier) {
    val shape = RoundedCornerShape(8.dp)
    Box(modifier.size(175.dp, 110.dp).clip(shape).background(Color(0xB3222222)).border(0.7.dp, Am.PreviewBg.copy(alpha = 0.8f), shape), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) { drawSwipeArrows() }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.drag_to_adjust), color = Color.White, fontSize = deskSp(11f), lineHeight = 14.sp, maxLines = 1)
            Text(label, color = Am.Accent, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

private val SnapReach = 16.dp
internal val FlatPlane = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

internal fun FloatArray?.isFlat(): Boolean = this == null || size == 9 && indices.all { abs(this[it] - FlatPlane[it]) < 1e-3f }
private const val IDLE = -10
private const val HIDDEN = -11

private fun handlesOf(corners: List<Offset>): List<Offset> = corners + List(4) { (corners[it] + corners[(it + 1) % 4]) / 2f }

internal fun handleGrab(handle: Int, corners: List<Offset>, down: Offset): Offset = handlesOf(corners)[handle] - down

internal fun handleScale(handle: Int, corners: List<Offset>, pivot: Offset, now: Offset, start: FloatArray, reach: Float): FloatArray? {
    val grabbed = handlesOf(corners)[handle] - pivot
    if (handle < 4) {
        if (grabbed.getDistance() < reach) return null
        val factor = ((now - pivot).getDistance() / grabbed.getDistance()).coerceAtLeast(0.01f)
        return floatArrayOf(start[0] * factor, start[1] * factor)
    }
    val axis = handlesOf(corners)[handle] - (corners[0] + corners[2]) / 2f
    val length = axis.getDistance()
    if (length < 1e-3f) return null
    val along = (grabbed.x * axis.x + grabbed.y * axis.y) / length
    if (abs(along) < reach) return null
    val factor = (((now - pivot).x * axis.x + (now - pivot).y * axis.y) / length / along).coerceAtLeast(0.01f)
    return if (handle % 2 == 0) floatArrayOf(start[0], start[1] * factor) else floatArrayOf(start[0] * factor, start[1])
}

internal fun handleStuck(handle: Int, corners: List<Offset>, pivot: Offset, reach: Float) = handle in 0..7 && handleScale(handle, corners, pivot, pivot, floatArrayOf(1f, 1f), reach) == null

internal fun layerFace(world: Matrix, place: Place, skew: FloatArray, quad: List<Offset>): ((Offset) -> Offset?)? {
    val inverse = Matrix()
    if (!world.invert(inverse)) return null
    val back = FloatArray(9).also { inverse.getValues(it) }
    val leanX = kotlin.math.tan(Math.toRadians(skew[0].toDouble())).toFloat()
    val leanY = kotlin.math.tan(Math.toRadians(skew[1].toDouble())).toFloat()
    val face = { at: Offset ->
        back.projected(Pt(at.x, at.y))?.let {
            val x = (it.x - place.px) * place.sx
            val y = (it.y - place.py) * place.sy
            Offset(x + leanX * y, y + leanY * x)
        }
    }
    if (quad.any { face(it) == null }) return null
    val middle = (quad[0] + quad[2]) / 2f
    val o = face(middle) ?: return null
    val a = (face(middle + Offset(1f, 0f)) ?: return null) - o
    val b = (face(middle + Offset(0f, 1f)) ?: return null) - o
    return face.takeIf { 2 * abs(a.x * b.y - a.y * b.x) > SEEN_FROM_THE_SIDE * (a.getDistanceSquared() + b.getDistanceSquared()) }
}

private const val SEEN_FROM_THE_SIDE = 0.4f
private val GizmoLength = 84.dp
private val GizmoReach = 20.dp
private val GizmoColors = listOf(Color(0xFFFF5A5F), Color(0xFF4CD07D), Color(0xFF4D96FF))
private const val GIZMO_KEY = "preview-gizmo"

private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.gizmoDrag(
    state: EditorState, gizmo: app.absentmotion.editor.SpaceGizmo, axis: Int, layer: Layer, down: androidx.compose.ui.input.pointer.PointerInputChange,
    tick: (HapticFeedbackType) -> Unit, point: (Offset) -> Offset,
) {
    val from = point(down.position)
    val ms = state.sampleMs
    var finished = false
    var last: Float? = null
    down.consume()
    try {
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) { finished = true; break }
            if (change.isConsumed) break
            val to = point(change.position)
            val snap = state.settings.spaceSnap != event.keyboardModifiers.isShiftPressed
            val (next, value) = when (gizmo.tool) {
                SpaceTool.Move -> gizmo.moved(axis, from.x, from.y, to.x, to.y)?.let { state.scene.draggedAlong(layer, ms, axis, it, snap) }
                SpaceTool.Turn -> gizmo.turned(axis, from.x, from.y, to.x, to.y)?.let { state.scene.draggedAround(layer, ms, axis, it, snap) }
                SpaceTool.Size -> gizmo.sized(axis, from.x, from.y, to.x, to.y)?.let { layer.draggedWide(axis, it, snap) }
            } ?: continue
            if (snap && last != null && last != value) tick(HapticFeedbackType.SegmentTick)
            last = value
            state.spaceDrag = SpaceDrag(axis, value)
            state.editSelected(GIZMO_KEY) { next }
            change.consume()
        }
    } finally {
        if (!finished) state.cancelGesture(GIZMO_KEY)
        state.endGesture()
        state.spaceDrag = null
    }
}

internal fun DrawScope.drawGizmo(state: EditorState, scale: Float, offset: Offset) {
    val gizmo = state.gizmo(GizmoLength.toPx() / scale) ?: return
    val held = state.spaceDrag?.axis
    fun FloatArray.at() = Offset(this[0], this[1]) * scale + offset
    val middle = gizmo.middle?.at() ?: return
    for (axis in gizmo.axes) {
        val color = GizmoColors[axis].copy(alpha = if (held == null || held == axis) 1f else 0.35f)
        val wide = if (held == axis) 4.dp.toPx() else 2.5.dp.toPx()
        if (gizmo.tool == SpaceTool.Turn) {
            val ring = Path().apply { gizmo.ring(axis).forEachIndexed { i, p -> p.at().let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } } }
            drawPath(ring, Color.Black.copy(alpha = 0.45f * color.alpha), style = Stroke(wide + 2.dp.toPx()))
            drawPath(ring, color, style = Stroke(wide))
            continue
        }
        val tip = gizmo.tip(axis)?.at() ?: continue
        drawLine(Color.Black.copy(alpha = 0.45f * color.alpha), middle, tip, wide + 2.dp.toPx(), StrokeCap.Round)
        drawLine(color, middle, tip, wide, StrokeCap.Round)
        val way = (tip - middle).let { it / it.getDistance().coerceAtLeast(1f) }
        val side = Offset(way.y, -way.x)
        val head = Path()
        if (gizmo.tool == SpaceTool.Move) {
            val end = tip + way * 9.dp.toPx()
            val back = tip - way * 6.dp.toPx()
            head.moveTo(end.x, end.y)
            (back + side * 7.dp.toPx()).let { head.lineTo(it.x, it.y) }
            (back - side * 7.dp.toPx()).let { head.lineTo(it.x, it.y) }
        } else listOf(way + side, way - side, -way - side, side - way).forEachIndexed { i, v ->
            (tip + v * 6.dp.toPx()).let { if (i == 0) head.moveTo(it.x, it.y) else head.lineTo(it.x, it.y) }
        }
        head.close()
        drawPath(head, Color.Black.copy(alpha = 0.45f * color.alpha), style = Stroke(2.dp.toPx()))
        drawPath(head, color)
    }
    if (gizmo.tool != SpaceTool.Turn) {
        drawCircle(Color.Black.copy(alpha = 0.45f), 5.dp.toPx(), middle)
        drawCircle(Color.White, 4.dp.toPx(), middle)
    }
}

private val WholeBodies = setOf("model", "camera")

private fun onFrame(quad: List<Offset>, at: Offset, reach: Float): Boolean = quad[0] != quad[2] && inside(quad, at) || (0..3).any { i ->
    val side = quad[(i + 1) % 4] - quad[i]
    val to = at - quad[i]
    val u = if (side == Offset.Zero) 0f else ((to.x * side.x + to.y * side.y) / side.getDistanceSquared()).coerceIn(0f, 1f)
    (to - side * u).getDistance() < reach
}

internal fun DrawScope.drawSpaceGuides(state: EditorState, scale: Float, offset: Offset, px: Float) {
    val space = state.spaceView ?: return
    val layer = state.selected?.takeIf { state.snapGuides.isNotEmpty() } ?: return
    val eye = SpaceEye(space, state.scene.width, state.scene.height)
    val at = state.scene.standing(layer, state.sampleMs)
    val reach = maxOf(state.scene.width, state.scene.height) * 2f
    for (guide in state.snapGuides) {
        val axis = if (guide.vertical) 0 else 1
        val along = (0..2).first { it != axis && it != eye.facing }
        fun end(side: Float) = at.copyOf().also { it[axis] = guide.at; it[along] += side }
        val (x0, y0, x1, y1) = eye.line(end(-reach), end(reach)) ?: continue
        drawLine(Color(0xFFFF3B30), Offset(x0, y0) * scale + offset, Offset(x1, y1) * scale + offset, (if (guide.wide) 3f else 1.5f) * px)
    }
}

internal fun centreKept(corners: List<Offset>, pivot: Offset, start: FloatArray, scaled: FloatArray): Offset {
    val centre = (corners[0] + corners[2]) / 2f
    val handles = handlesOf(corners)
    val ex = handles[5] - centre
    val ey = handles[6] - centre
    val det = ex.x * ey.y - ex.y * ey.x
    if (abs(det) < 1e-6f) return Offset.Zero
    val d = centre - pivot
    val u = (d.x * ey.y - d.y * ey.x) / det
    val v = (ex.x * d.y - ex.y * d.x) / det
    val kx = if (start[0] != 0f) scaled[0] / start[0] else 1f
    val ky = if (start[1] != 0f) scaled[1] / start[1] else 1f
    return d - ex * (u * kx) - ey * (v * ky)
}

internal fun grownScale(scale: Float, zoom: Float) = if (scale == 0f && zoom > 1f) 0.01f * zoom else scale * zoom

internal const val MULTI_KEY = "preview-multi"
private val GestureEditKeys = listOf<Any>("preview-gesture", "preview-handle", "gradient-handle", "text-wrap", "crop-drag", "turn", MULTI_KEY, GIZMO_KEY)

internal fun roundRectResized(layer: Layer, scaled: FloatArray, startScale: FloatArray): Layer? {
    if (layer.kind != "shape" || layer.shape != ".roundrect") return null
    if (layer.node.child("transform")?.child("scale")?.isKeyframed == true) return null
    val sx0 = abs(startScale[0])
    val sy0 = abs(startScale[1])
    if (sx0 < 1e-4f || sy0 < 1e-4f) return null
    val size = layer.prop("size")?.takeIf { it.size >= 2 } ?: floatArrayOf(100f, 100f)
    val w = (abs(size[0]) * abs(scaled[0]) / sx0).coerceAtLeast(1f)
    val h = (abs(size[1]) * abs(scaled[1]) / sy0).coerceAtLeast(1f)
    return layer.withProp("size", "vec2", formatFloats(floatArrayOf(w, h)))
}

@Composable
private fun MultiSelectionBox(box: FloatArray, scale: Float, offset: Offset, px: Float) = Canvas(Modifier.fillMaxSize().clipToBounds()) { drawMultiBox(box, scale, offset, px) }

internal fun DrawScope.drawMultiBox(box: FloatArray, scale: Float, offset: Offset, px: Float) {
    val corners = listOf(Offset(box[0], box[1]), Offset(box[2], box[1]), Offset(box[2], box[3]), Offset(box[0], box[3])).map { it * scale + offset }
    val shortSide = minOf((corners[1] - corners[0]).getDistance(), (corners[2] - corners[1]).getDistance())
    val hScale = if (px > 0f) (shortSide / (120f * px)).coerceIn(0.45f, 1f) else 1f
    val outline = Path().apply { moveTo(corners[0].x, corners[0].y); corners.drop(1).forEach { lineTo(it.x, it.y) }; close() }
    drawPath(outline, Color.Black, style = Stroke(7.3f * px * hScale))
    drawPath(outline, Color.White, style = Stroke(5.3f * px * hScale))
    for (corner in corners) {
        drawCircle(Color.Black, 15.5f * px * hScale, corner)
        drawCircle(Color.White, 12.5f * px * hScale, corner)
    }
}

internal const val WHEEL_KEY = "preview-wheel"

internal fun lockedAxis(travel: Offset): Offset = if (abs(travel.x) >= abs(travel.y)) Offset(travel.x, 0f) else Offset(0f, travel.y)

internal fun lockedAxis(travel: FloatArray): FloatArray = (0..2).maxBy { abs(travel[it]) }.let { most -> FloatArray(3) { if (it == most) travel[it] else 0f } }
internal const val WHEEL_IDLE_MS = 500L

internal fun wheelFactor(amount: Float): Float = kotlin.math.exp(-amount * 0.06f).coerceIn(0.5f, 2f)

internal fun wheelTurn(amount: Float): Float = (-amount * 5f).coerceIn(-45f, 45f)

internal fun handleTurn(from: Offset, to: Offset): Float {
    if (from.getDistance() < 1f || to.getDistance() < 1f) return 0f
    var turn = Math.toDegrees((kotlin.math.atan2(-to.y, to.x) - kotlin.math.atan2(-from.y, from.x)).toDouble()).toFloat()
    if (turn > 180f) turn -= 360f else if (turn < -180f) turn += 360f
    return turn
}

private fun wheelScaleLayer(state: EditorState, at: Offset, factor: Float, plane: FloatArray?, scale: Float, offset: Offset) {
    val planeView = plane?.let { v -> Matrix().apply { setValues(v) } }
    val about = ((at - offset) / scale).let { Pt(it.x, it.y) }.let { planeView?.inverseMap(it) ?: it }
    state.editSelected(key = WHEEL_KEY) { layer ->
        state.scene.withWorldLocation(layer, state.sampleMs) { x, y -> about.x + (x - about.x) * factor to about.y + (y - about.y) * factor }
            .withTransform("scale", layer.scale[0] * factor, layer.scale[1] * factor)
    }
}

internal fun pinchedPan(pan: Offset, about: Offset, factor: Float): Offset = pan / factor + about * (1 / factor - 1)

internal fun EditorState.zoomCanvasAbout(at: Offset, factor: Float, move: Offset, scale: Float, offset: Offset) {
    val next = (canvasZoom * factor).coerceIn(0.01f, 64f)
    val about = (at - offset) / scale - Offset(scene.width / 2f, scene.height / 2f)
    canvasPan = pinchedPan(canvasPan + move / scale, about, next / canvasZoom)
    canvasZoom = next
    zoomShown++
}

private const val ZOOM_GLIDE_MS = 45f

@Composable
internal fun rememberZoomGlide(state: EditorState, frame: () -> Triple<Float, Float, Float>): (Offset, Float) -> Unit {
    val view by rememberUpdatedState(frame)
    val scope = rememberCoroutineScope()
    return remember(state) { ZoomGlide(state, scope) { view() }::invoke }
}

internal class ZoomGlide(private val state: EditorState, private val scope: kotlinx.coroutines.CoroutineScope, private val frame: () -> Triple<Float, Float, Float>) {
    private var left = 0f
    private var spot = Offset.Zero
    private var job: kotlinx.coroutines.Job? = null

    private fun zoom(by: Float) {
        val (s, ox, oy) = frame()
        state.zoomCanvasAbout(spot, kotlin.math.exp(by), Offset.Zero, s, Offset(ox, oy))
    }

    operator fun invoke(at: Offset, amount: Float) {
        spot = at
        if (abs(amount) < 0.08f && job?.isActive != true) return zoom(amount)
        left += amount
        if (job?.isActive != true) job = scope.launch {
            var last = androidx.compose.runtime.withFrameNanos { it }
            while (left != 0f) {
                val now = androidx.compose.runtime.withFrameNanos { it }
                val step = if (abs(left) < 0.002f) left else left * (1f - kotlin.math.exp(-(now - last) / 1e6f / ZOOM_GLIDE_MS))
                last = now
                left -= step
                zoom(step)
            }
        }
    }
}

internal fun Modifier.canvasNavigation(state: EditorState, frame: () -> Triple<Float, Float, Float>, onTap: ((Int) -> Unit)? = null): Modifier = composed {
    val view by rememberUpdatedState(frame)
    val tap by rememberUpdatedState(onTap)
    val glide = rememberZoomGlide(state, frame)
    (if (deskLayout) app.absentmotion.platform.previewWheel { delta, at, zoom, alt, _ ->
        if (zoom || alt) glide(at, -delta.y * 0.1f)
        else { state.canvasPan -= delta * (40f / view().first); state.zoomShown++ }
    } else Modifier).pointerInput(state) { canvasGestures(state, { view() }, if (onTap == null) null else { fingers -> tap?.invoke(fingers) }) }
}

internal suspend fun PointerInputScope.canvasGestures(state: EditorState, view: () -> Triple<Float, Float, Float>, onTap: ((Int) -> Unit)?) {
    awaitEachGesture {
        var first = awaitPointerEvent(PointerEventPass.Initial)
        while (first.type != PointerEventType.Press) first = awaitPointerEvent(PointerEventPass.Initial)
        var navigating = first.buttons.isTertiaryPressed || DrawingKeys.space && first.buttons.isPrimaryPressed
        if (navigating) first.changes.forEach { it.consume() }
        val began = first.changes.first().uptimeMillis
        val origins = HashMap<PointerId, Offset>()
        first.changes.forEach { origins[it.id] = it.position }
        var before: Pair<Float, Offset>? = null
        var fingers = 0
        var moved = false
        var ended = began
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = event.changes.filter { it.pressed }
            val was = navigating
            navigating = navigating || event.buttons.isTertiaryPressed ||
                pressed.none { it.type == PointerType.Stylus } && pressed.count { it.type == PointerType.Touch } > 1
            if (navigating && !was) before = state.canvasZoom to state.canvasPan
            fingers = maxOf(fingers, pressed.count { it.type == PointerType.Touch })
            event.changes.forEach { c -> if ((c.position - origins.getOrPut(c.id) { c.position }).getDistance() > viewConfiguration.touchSlop) moved = true }
            ended = event.changes.maxOf { it.uptimeMillis }
            if (navigating) {
                val (s, ox, oy) = view()
                val centroid = event.calculateCentroid(useCurrent = false)
                if (centroid.isSpecified) state.zoomCanvasAbout(centroid, event.calculateZoom(), event.calculatePan(), s, Offset(ox, oy))
                event.changes.forEach { it.consume() }
            }
        } while (pressed.isNotEmpty())
        if (onTap != null && fingers >= 2 && !moved && ended - began < 350) {
            before?.let { (zoom, pan) -> state.canvasZoom = zoom; state.canvasPan = pan }
            onTap(fingers)
        }
    }
}

internal suspend fun EditorState.tapTarget(x: Float, y: Float): Long {
    val time = timeMs
    val hit = engine.hitTest(x, y, time, spaceView)
    val list = scene.layers
    val index = list.indexOfFirst { it.id == hit }
    if (index < 0 || !list[index].locked) return hit
    for (layer in list.subList(0, index).asReversed()) {
        if (layer.locked || !layer.activeAt(time) || layer.kind in setOf("nullobj", "camera", "light", "audio")) continue
        val quad = engine.layerQuad(layer.id, time, spaceView) ?: continue
        if (inside(List(4) { Offset(quad[2 * it], quad[2 * it + 1]) }, Offset(x, y))) return layer.id
    }
    return 0L
}

private fun inside(quad: List<Offset>, at: Offset): Boolean {
    var sign = 0
    for (i in 0..3) {
        val a = quad[i]
        val b = quad[(i + 1) % 4]
        val cross = (b.x - a.x) * (at.y - a.y) - (b.y - a.y) * (at.x - a.x)
        val s = if (cross > 0) 1 else if (cross < 0) -1 else 0
        if (s != 0) { if (sign != 0 && s != sign) return false; sign = s }
    }
    return true
}

private fun colliders(state: EditorState) = state.scene.layers.filter { state.panel == EditorPanel.SpriteController || it.id == state.selectedId }
    .map { layer -> layer to layer.effects.filter { it["id"] == app.absentmotion.model.COLLIDER_EFFECT && it["hidden"] != "true" } }.filter { it.second.isNotEmpty() }

internal fun colliderOutlines(state: EditorState): List<FloatArray> {
    val scene = state.scene
    val colliders = colliders(state).ifEmpty { return emptyList() }
    val ms = state.sampleMs
    return colliders.filter { it.first.activeAt(ms) }.flatMap { (layer, effects) -> effects.map { scene.colliderOutline(layer, it, ms) } }
}

internal fun shownColliders(state: EditorState): List<Int> {
    if (state.panel != EditorPanel.Effects && state.panel != EditorPanel.SpriteController) return emptyList()
    val layer = state.selected?.takeIf { !state.playing && it.activeAt(state.sampleMs) } ?: return emptyList()
    return layer.effects.indices.filter { index ->
        val effect = layer.effects[index]
        effect["id"] == app.absentmotion.model.COLLIDER_EFFECT && effect["hidden"] != "true" && effect.effectProperty("fit")?.valueAt(layer.t) != "true"
    }
}

internal fun DrawScope.drawColliders(outlines: List<FloatArray>, scale: Float, offset: Offset) {
    for (outline in outlines) {
        val path = androidx.compose.ui.graphics.Path()
        for (i in 0 until outline.size / 2) {
            val x = outline[2 * i] * scale + offset.x
            val y = outline[2 * i + 1] * scale + offset.y
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path, Color.Black.copy(alpha = 0.45f), style = Stroke(3.dp.toPx()))
        drawPath(path, Am.Gold, style = Stroke(1.5.dp.toPx()))
    }
}

@Composable
private fun ColliderOverlay(state: EditorState, scale: Float, offset: Offset) {
    val chosen = state.selectedId
    if (remember(state.scene, state.panel, chosen) { colliders(state).isEmpty() }) return
    val ms = state.sampleMs
    val outlines = remember(state.scene, ms, state.panel, chosen) { colliderOutlines(state) }
    if (outlines.isEmpty()) return
    Canvas(Modifier.fillMaxSize()) { drawColliders(outlines, scale, offset) }
    val layer = state.selected ?: return
    for (index in shownColliders(state)) androidx.compose.runtime.key(layer.id, index) { ColliderDots(state, layer, index, scale, offset) }
}

internal fun colliderCorners(state: EditorState, layer: Layer, index: Int, scale: Float, offset: Offset): List<Offset> {
    val p = state.scene.place(layer, state.sampleMs)
    val effect = layer.effects.getOrNull(index) ?: return emptyList()
    fun number(name: String) = (effect.effectProperty(name)?.valueAt(layer.t)?.toFloatOrNull() ?: 200f).coerceAtLeast(1f) / 2f
    val w = number("width")
    val h = number("height")
    val turn = Math.toRadians(p.rot.toDouble())
    val c = kotlin.math.cos(turn).toFloat()
    val s = kotlin.math.sin(turn).toFloat()
    if (p.sx == 0f || p.sy == 0f || scale <= 0f) return emptyList()
    return ColliderCorners.map { (ax, ay) ->
        val lx = (ax * w - p.px) * p.sx
        val ly = (ay * h - p.py) * p.sy
        Offset((p.x + lx * c - ly * s) * scale, (p.y + lx * s + ly * c) * scale) + offset
    }
}

internal fun dragCollider(state: EditorState, layer: Layer, index: Int, corner: Int, finger: Offset, scale: Float, offset: Offset) {
    val (ax, ay) = ColliderCorners[corner]
    val local = state.scene.place(layer, state.sampleMs).unplaced((finger.x - offset.x) / scale, (finger.y - offset.y) / scale)
    state.editSelected("collider-$index") { l ->
        l.withEffect(index) { e ->
            fun sized(node: app.absentmotion.model.XmlNode, name: String, half: Float) =
                node.withEffectProperty(name, "float", formatFloats(floatArrayOf((kotlin.math.abs(half) * 2).coerceIn(1f, 20000f))), l.t, l.snap)
            (if (ax != 0) sized(e, "width", local.first) else e).let { if (ay != 0) sized(it, "height", local.second) else it }
        }
    }
}

@Composable
private fun ColliderDots(state: EditorState, layer: Layer, index: Int, scale: Float, offset: Offset) {
    val reach = 14.dp
    colliderCorners(state, layer, index, scale, offset).forEachIndexed { corner, at ->
        val now by rememberUpdatedState(at)
        val held by rememberUpdatedState(layer)
        val zoom by rememberUpdatedState(scale)
        val shift by rememberUpdatedState(offset)
        Box(
            Modifier.placedAt { androidx.compose.ui.unit.IntOffset((at.x - reach.toPx()).roundToInt(), (at.y - reach.toPx()).roundToInt()) }.size(reach * 2)
                .pointerInput(index) {
                    var finger = Offset.Zero
                    detectDragGestures(onDragStart = { finger = now }, onDragEnd = { state.endGesture() }, onDragCancel = { state.endGesture() }) { change, delta ->
                        change.consume()
                        finger += delta
                        dragCollider(state, held, index, corner, finger, zoom, shift)
                    }
                },
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.size(11.dp).background(Color.Black.copy(alpha = 0.55f), androidx.compose.foundation.shape.CircleShape).padding(1.5.dp).background(Am.Gold, androidx.compose.foundation.shape.CircleShape)) }
    }
}

private val ColliderCorners = listOf(-1 to -1, 0 to -1, 1 to -1, 1 to 0, 1 to 1, 0 to 1, -1 to 1, -1 to 0)

@Composable
private fun LayerPointsOverlay(points: LayerPoints, world: FloatArray, scale: Float, offset: Offset) = Canvas(Modifier.fillMaxSize()) { drawLayerPoints(points, world, scale, offset) }

internal fun DrawScope.drawLayerPoints(points: LayerPoints, world: FloatArray, scale: Float, offset: Offset) {
    val shown = points.points.map { p -> (if (points.scene) Offset(p.x, p.y).takeIf { it.x.isFinite() && it.y.isFinite() } else world.projected(p)?.let { Offset(it.x, it.y) })?.let { it * scale + offset } }
    val line = 1.2.dp.toPx()
    val guide = points.guide.map { p -> world.projected(p)?.let { Offset(it.x, it.y) * scale + offset } }
    for (i in 1 until guide.size) {
        val from = guide[i - 1] ?: continue
        val to = guide[i] ?: continue
        drawLine(Color.Black.copy(alpha = 0.35f), from, to, line * 2.5f)
        drawLine(Color.White.copy(alpha = 0.8f), from, to, line)
    }
    for ((a, b) in points.lines) {
        val from = shown.getOrNull(a) ?: continue
        val to = shown.getOrNull(b) ?: continue
        drawLine(Color.Black.copy(alpha = 0.5f), from, to, line * 2.5f)
        drawLine(Am.Accent, from, to, line)
    }
    shown.forEachIndexed { i, at ->
        if (at == null) return@forEachIndexed
        val chosen = i == points.selected
        if (points.pivot) {
            val r = 9.dp.toPx()
            drawCircle(Color.Black.copy(alpha = 0.5f), r + line, at, style = androidx.compose.ui.graphics.drawscope.Stroke(line * 3))
            drawCircle(Color.White, r, at, style = androidx.compose.ui.graphics.drawscope.Stroke(line * 1.5f))
            for (d in listOf(Offset(1f, 0f), Offset(-1f, 0f), Offset(0f, 1f), Offset(0f, -1f))) drawLine(Color.White, at + d * (r * 0.45f), at + d * (r * 1.6f), line * 1.5f)
            drawCircle(Am.Accent, 2.5.dp.toPx(), at)
        } else {
            val r = (if (chosen) 8 else 6).dp.toPx()
            drawCircle(Color.Black.copy(alpha = 0.55f), r + 1.5.dp.toPx(), at)
            drawCircle(if (chosen) Am.Accent else Am.Gold, r, at)
            drawCircle(Color.White, r * 0.35f, at)
        }
    }
}

private fun app.absentmotion.model.XmlNode.hasMotionBlur(): Boolean = editFlags() and app.absentmotion.model.EDIT_FLAG_MOTION_BLUR != 0
