package app.absentmotion.ui.editor.panels

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.Icon
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import app.absentmotion.editor.SpriteKeyTag
import app.absentmotion.model.PropRef
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.editor.TimelineMath
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.absentmotion.R
import app.absentmotion.audio.soundCollator
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.Steer
import app.absentmotion.editor.SteerPoint
import app.absentmotion.editor.colliders
import app.absentmotion.editor.keepCopy
import app.absentmotion.editor.pick
import app.absentmotion.editor.place
import app.absentmotion.editor.step
import app.absentmotion.editor.stickDirection
import app.absentmotion.editor.withSteeredPath
import app.absentmotion.media.decodePicture
import app.absentmotion.media.imageDeclaration
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.SpriteFrame
import app.absentmotion.model.SpriteState
import app.absentmotion.model.SpriteTrigger
import app.absentmotion.model.canSpriteControl
import app.absentmotion.model.defaultSpriteStates
import app.absentmotion.model.sheetFrames
import app.absentmotion.model.spriteEffectIndex
import app.absentmotion.model.spriteOverrideAt
import app.absentmotion.model.spriteSpeeds
import app.absentmotion.model.spriteStates
import app.absentmotion.model.withoutSpriteState
import app.absentmotion.editor.screenStepToOwn
import app.absentmotion.model.withSpriteOverride
import app.absentmotion.model.withSpriteStates
import app.absentmotion.platform.asImageBitmap
import app.absentmotion.ui.editor.LocalEditorScope
import app.absentmotion.ui.editor.deskVerticalScroll
import app.absentmotion.ui.home.AccentPill
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

private val CardShape = RoundedCornerShape(10.dp)
private const val PadDefault = 160f
private const val PadLeast = 132f
private val ChipShape = RoundedCornerShape(8.dp)

internal object SpriteInput {
    var stickX = 0f
    var stickY = 0f
    var run = false
    var sprint = false
    var capturing = false
    var padHeight by mutableFloatStateOf(PadDefault)
    var padOpen = PadDefault
    private val held = HashSet<Key>()
    private val steering = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.W, Key.A, Key.S, Key.D, Key.ShiftLeft, Key.ShiftRight)

    fun key(event: KeyEvent): Boolean {
        if (!capturing || event.key !in steering) return false
        when (event.type) {
            KeyEventType.KeyDown -> held += event.key
            KeyEventType.KeyUp -> held -= event.key
            else -> {}
        }
        return true
    }

    fun direction(): Pair<Float, Float> {
        fun on(arrow: Key, letter: Key) = if (arrow in held || letter in held) 1f else 0f
        val dx = on(Key.DirectionRight, Key.D) - on(Key.DirectionLeft, Key.A)
        val dy = on(Key.DirectionDown, Key.S) - on(Key.DirectionUp, Key.W)
        return if (dx != 0f || dy != 0f) dx to dy else stickDirection(stickX, stickY)
    }

    val running: Boolean get() = run || Key.ShiftLeft in held || Key.ShiftRight in held

    fun clear() {
        held.clear()
        stickX = 0f
        stickY = 0f
        run = false
        sprint = false
    }
}

@Composable
internal fun SpriteControllerPanel(state: EditorState, layer: Layer, modifier: Modifier = Modifier) {
    if (layer.spriteEffectIndex < 0) {
        LaunchedEffect(Unit) { state.panel = EditorPanel.Effects }
        return
    }
    var recording by remember(layer.id) { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    RecordLoop(state, layer.id, recording) { recording = false }
    val panel = remember { arrayOfNulls<LayoutCoordinates>(1) }
    BoxWithConstraints(modifier.background(Am.Panel).onGloballyPositioned { panel[0] = it }) {
        val most = (maxHeight.value - 104f).coerceAtLeast(PadLeast)
        val pad = SpriteInput.padHeight.coerceIn(0f, most)
        val full = pad.coerceAtLeast(PadLeast)
        val stick = min(full - 16f, maxWidth.value * 0.55f)
        Column(Modifier.fillMaxSize()) {
            TimeBar(state, layer, recording)
            if (pad > 0f) Box(Modifier.fillMaxWidth().height(pad.dp).clipToBounds(), contentAlignment = Alignment.BottomCenter) {
                SteerPad(layer, recording, full.dp, stick.dp) { recording = !recording }
            }
            SizeHandle(
                panel, { pad },
                onResize = { next -> SpriteInput.padHeight = next.coerceIn(0f, most) },
                onRelease = {
                    val now = SpriteInput.padHeight
                    SpriteInput.padHeight = if (now < PadLeast * 0.5f) 0f else now.coerceIn(PadLeast, most)
                    if (SpriteInput.padHeight > 0f) SpriteInput.padOpen = SpriteInput.padHeight
                },
                onTap = { SpriteInput.padHeight = if (pad > 0f) 0f else SpriteInput.padOpen.coerceIn(PadLeast, most) },
            )
            Column(Modifier.weight(1f).fillMaxWidth().deskVerticalScroll()) {
                SpriteSetup(state, layer, advanced) { advanced = !advanced }
            }
        }
    }
}

@Composable
private fun SizeHandle(panel: Array<LayoutCoordinates?>, current: () -> Float, onResize: (Float) -> Unit, onRelease: () -> Unit, onTap: () -> Unit) {
    val density = LocalDensity.current.density
    val label = stringResource(R.string.drag_to_adjust)
    val own = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val height by rememberUpdatedState(current)
    val resize by rememberUpdatedState(onResize)
    val release by rememberUpdatedState(onRelease)
    val tap by rememberUpdatedState(onTap)
    fun inPanel(at: Offset): Float? {
        val p = panel[0] ?: return null
        val h = own[0] ?: return null
        if (!p.isAttached || !h.isAttached) return null
        return p.localPositionOf(h, at).y / density
    }
    Box(
        Modifier.fillMaxWidth().height(24.dp).semantics { contentDescription = label }.onGloballyPositioned { own[0] = it }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val from = inPanel(down.position) ?: return@awaitEachGesture
                    val start = height()
                    var moved = false
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        inPanel(change.position)?.let { y ->
                            if (kotlin.math.abs(y - from) > 6f) moved = true
                            if (moved) resize(start + y - from)
                        }
                        change.consume()
                    }
                    if (moved) release() else tap()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(width = 36.dp, height = 4.dp).clip(CircleShape).background(Am.Caption))
    }
}

@Composable
private fun TimeBar(state: EditorState, layer: Layer, recording: Boolean) {
    val scene = state.scene
    val fps = scene.fps
    val last = scene.lastFrame.coerceAtLeast(1)
    val frame = state.playheadFrame.coerceIn(0, last)
    val playing = state.playing || state.countInRemaining > 0
    val digits = TextStyle(color = Am.OnDark, fontSize = 13.sp, fontFeatureSettings = "tnum", textAlign = TextAlign.Center)
    Row(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(CircleShape).clickable(enabled = !recording) { state.togglePlayback() }, contentAlignment = Alignment.Center) {
            Icon(if (playing) ChromeIcons.Pause else ChromeIcons.Play, stringResource(if (playing) R.string.play_pause else R.string.play_play), Modifier.size(22.dp),
                tint = if (recording) Am.Caption else Am.OnDark)
        }
        Text(TimelineMath.timecode(frame, fps), Modifier.width(68.dp), style = digits, maxLines = 1)
        Canvas(Modifier.weight(1f).fillMaxHeight().pointerInput(recording, last) { seekGestures(state, recording, last) }) { drawSpriteTime(state, layer, recording) }
        Text(TimelineMath.timecode(last, fps), Modifier.width(68.dp), style = digits.copy(color = Am.Caption), maxLines = 1)
    }
}

internal suspend fun PointerInputScope.seekGestures(state: EditorState, recording: Boolean, last: Int) {
    if (recording) return
    fun seek(x: Float) {
        state.playing = false
        state.frame = ((x / size.width).coerceIn(0f, 1f) * last).roundToInt()
    }
    awaitEachGesture {
        val down = awaitFirstDown()
        seek(down.position.x)
        down.consume()
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            seek(change.position.x)
            change.consume()
        }
    }
}

internal fun DrawScope.drawSpriteTime(state: EditorState, layer: Layer, recording: Boolean) {
    val scene = state.scene
    val last = scene.lastFrame.coerceAtLeast(1)
    val frame = state.playheadFrame.coerceIn(0, last)
    val total = scene.frameStart(last).coerceAtLeast(1).toFloat()
    val span = (layer.endTime - layer.startTime).coerceAtLeast(1)
    val keys = layer.keyframes(PropRef.Location)
    val takes = keys.zipWithNext().filter { (a, b) -> a.gen == SpriteKeyTag && b.gen == SpriteKeyTag }
        .map { (a, b) -> (layer.startTime + a.t * span) / total to (layer.startTime + b.t * span) / total }
    val well = Am.Well
    val lit = Am.Button
    val took = Am.Accent
    val head = if (recording) Am.Warning else Am.OnDark
    val h = 6.dp.toPx()
    val y = size.height / 2f - h / 2f
    val w = size.width
    drawRoundRect(well, Offset(0f, y), Size(w, h), CornerRadius(h / 2f))
    val from = (layer.startTime / total).coerceIn(0f, 1f) * w
    val to = (layer.endTime / total).coerceIn(0f, 1f) * w
    drawRoundRect(lit, Offset(from, y), Size((to - from).coerceAtLeast(h), h), CornerRadius(h / 2f))
    for ((a, b) in takes) {
        val x0 = a.coerceIn(0f, 1f) * w
        val x1 = b.coerceIn(0f, 1f) * w
        drawRect(took, Offset(x0, y), Size((x1 - x0).coerceAtLeast(1f), h))
    }
    val x = frame / last.toFloat() * w
    drawLine(head, Offset(x, size.height / 2f - 11.dp.toPx()), Offset(x, size.height / 2f + 11.dp.toPx()), 2.dp.toPx())
    drawCircle(head, 4.dp.toPx(), Offset(x, size.height / 2f - 11.dp.toPx()))
}

@Composable
private fun RecordLoop(state: EditorState, id: Long, recording: Boolean, done: () -> Unit) {
    LaunchedEffect(recording) {
        if (!recording) return@LaunchedEffect
        try { recordSprite(state, id) } finally { done() }
    }
}

internal suspend fun recordSprite(state: EditorState, id: Long) {
    val points = ArrayList<SteerPoint>()
    SpriteInput.capturing = true
    try {
        if (!state.playing) state.playing = true
        while (state.countInRemaining > 0) withFrameNanos {}
        if (!state.playing) return
        val scene = state.scene
        val first = state.frame
        val startMs = scene.frameTime(first)
        val layer = scene.layer(id)?.at(startMs, scene.fps) ?: return
        val speeds = layer.spriteSpeeds ?: return
        val world = scene.place(layer, startMs)
        val own = layer.location
        val toOwn = scene.layer(id)?.let { scene.screenStepToOwn(it, startMs) } ?: { x: Float, y: Float -> x to y }
        val box = state.engine.layerBounds(id, startMs)
        val centreX = box?.let { (it[0] + it[2]) / 2 } ?: world.x
        val centreY = box?.let { (it[1] + it[3]) / 2 } ?: world.y
        val radius = (box?.let { min(it[2] - it[0], it[3] - it[1]) / 2 } ?: 50f) * speeds.hitSize
        var steer = Steer(centreX, centreY)
        fun point(frame: Int) = toOwn(steer.x - centreX, steer.y - centreY).let { (dx, dy) -> SteerPoint(frame, own[0] + dx, own[1] + dy) }
        points += point(first)
        var last = first
        while (state.playing) {
            withFrameNanos {}
            val now = state.frame
            if (now < last) break
            for (frame in last + 1..now) {
                val ms = scene.frameTime(frame)
                val (dx, dy) = SpriteInput.direction()
                steer = steer.step(dx, dy, speeds.pick(SpriteInput.running, SpriteInput.sprint), 1f / scene.fps, scene.colliders(ms, id), radius)
                points += point(frame)
            }
            last = now
            val shown = points.toList()
            state.previewChange = { s -> s.update(id) { it.withSteeredPath(shown, s, -1f, live = true) } }
            if (scene.frameTime(now) > layer.endTime) break
        }
    } finally {
        SpriteInput.capturing = false
        SpriteInput.clear()
        state.playing = false
        state.previewChange = null
        if (points.size > 1) state.edit { s -> s.update(id) { it.withSteeredPath(points, s, 0.35f) } }
    }
}

@Composable
private fun SteerPad(layer: Layer, recording: Boolean, height: Dp, stick: Dp, onRecord: () -> Unit) {
    val speeds = layer.spriteSpeeds
    Row(Modifier.fillMaxWidth().height(height).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Joystick(recording, Modifier.size(stick))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RecordButton(recording, Modifier.fillMaxWidth(), onRecord)
            if (speeds?.run != null || speeds?.sprint != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (speeds.run != null) HoldButton(stringResource(R.string.sprite_run), Modifier.weight(1f)) { SpriteInput.run = it }
                if (speeds.sprint != null) HoldButton(stringResource(R.string.sprite_sprint), Modifier.weight(1f)) { SpriteInput.sprint = it }
            }
        }
    }
}

@Composable
private fun Joystick(live: Boolean, modifier: Modifier) {
    var knobX by remember { mutableFloatStateOf(0f) }
    var knobY by remember { mutableFloatStateOf(0f) }
    Canvas(modifier.pointerInput(Unit) { joystickGestures { x, y -> knobX = x; knobY = y } }) { drawJoystick(live, knobX, knobY) }
}

internal suspend fun PointerInputScope.joystickGestures(put: (Float, Float) -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        val reach = size.width / 2f * 0.58f
        fun move(at: Offset) {
            var x = (at.x - size.width / 2f) / reach
            var y = (at.y - size.height / 2f) / reach
            val length = hypot(x, y)
            if (length > 1f) { x /= length; y /= length }
            put(x, y)
            SpriteInput.stickX = x
            SpriteInput.stickY = y
        }
        move(down.position)
        down.consume()
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            move(change.position)
            change.consume()
        }
        put(0f, 0f)
        SpriteInput.stickX = 0f
        SpriteInput.stickY = 0f
    }
}

internal fun DrawScope.drawJoystick(live: Boolean, knobX: Float, knobY: Float) {
    val held = knobX != 0f || knobY != 0f
    val cells = 32
    val cell = floor(size.minDimension / cells).coerceAtLeast(1f)
    val left = floor((size.width - cell * cells) / 2f)
    val top = floor((size.height - cell * cells) / 2f)
    val ink = if (live) Color(0xFFFFE14D) else Color.White
    fun dot(cx: Int, cy: Int, color: Color) = drawRect(color, Offset(left + cx * cell, top + cy * cell), Size(cell, cell))
    val mid = cells / 2f
    for (cy in 0 until cells) for (cx in 0 until cells) {
        val d = hypot(cx + 0.5f - mid, cy + 0.5f - mid)
        when {
            d < mid - 2.5f -> dot(cx, cy, Color.Black.copy(alpha = 0.55f))
            d < mid - 0.5f -> dot(cx, cy, ink.copy(alpha = if (held) 1f else 0.85f))
            d < mid -> dot(cx, cy, Color.Black)
        }
    }
    val arrow = ink.copy(alpha = 0.7f)
    for (row in 0..2) for (k in 15 - row..16 + row) {
        dot(k, 4 + row, arrow)
        dot(k, cells - 5 - row, arrow)
        dot(4 + row, k, arrow)
        dot(cells - 5 - row, k, arrow)
    }
    val r = 6.5f
    val kx = mid + knobX * mid * 0.58f
    val ky = mid + knobY * mid * 0.58f
    for (cy in 0 until cells) for (cx in 0 until cells) {
        val d = hypot(cx + 0.5f - kx, cy + 0.5f - ky)
        when {
            d < r - 1f -> dot(cx, cy, if (cx + 0.5f - kx + (cy + 0.5f - ky) > r * 0.6f) Color(0xFFBDBDBD) else ink)
            d < r -> dot(cx, cy, Color.Black)
        }
    }
}

@Composable
private fun RecordButton(recording: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(52.dp).clip(CircleShape).background(if (recording) Am.Warning else Am.Accent).clickable(onClick = onClick).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(14.dp).clip(if (recording) RoundedCornerShape(2.dp) else CircleShape).background(if (recording) Color.White else Color(0xFFE53935)))
        Text(stringResource(if (recording) R.string.stop else R.string.sprite_record), Modifier.padding(start = 10.dp), color = if (recording) Color.White else Am.OnAccent,
            fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun HoldButton(label: String, modifier: Modifier, onHold: (Boolean) -> Unit) {
    var held by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { onHold(false) } }
    Box(
        modifier.height(48.dp).clip(CircleShape).background(if (held) Am.Accent else Am.Button).pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown().consume()
                held = true
                onHold(true)
                waitForUpOrCancellation()
                held = false
                onHold(false)
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (held) Am.OnAccent else Am.OnDark, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun SpriteSetup(state: EditorState, layer: Layer, advanced: Boolean, onAdvanced: () -> Unit) {
    if (!layer.canSpriteControl) {
        Text(stringResource(R.string.sprite_needs_picture), Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = Am.Caption, fontSize = 14.sp)
        return
    }
    val context = LocalContext.current
    val scope = LocalEditorScope.current
    val defaults = defaultSpriteStates(layer.mediaFill?.uri, stringResource(R.string.sprite_state_idle), stringResource(R.string.sprite_state_down),
        stringResource(R.string.sprite_state_up), stringResource(R.string.sprite_state_left), stringResource(R.string.sprite_state_right))
    val states = layer.spriteStates.ifEmpty { defaults }
    var chosenId by remember(layer.id) { mutableStateOf(states.first().id) }
    val chosen = states.firstOrNull { it.id == chosenId } ?: states.first()
    var frameAt by remember(layer.id, chosen.id) { mutableIntStateOf(-1) }
    var renaming by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<MediaDeclaration?>(null) }
    val failed = stringResource(R.string.sprite_import_failed)
    val actionLabel = stringResource(R.string.sprite_state_action)

    fun Layer.edited(change: (List<SpriteState>) -> List<SpriteState>) = withSpriteStates(change(spriteStates.ifEmpty { defaults }))
    fun editStates(change: (List<SpriteState>) -> List<SpriteState>) = state.editSelected { it.edited(change) }
    fun editChosen(change: (SpriteState) -> SpriteState) = editStates { list -> list.map { if (it.id == chosen.id) change(it) else it } }
    fun addFrames(media: List<MediaDeclaration>, frames: List<SpriteFrame>) {
        val target = chosen.id
        state.edit { scene ->
            media.fold(scene) { acc, m -> acc.withMedia(m) }.update(layer.id, state.sampleMs) { l ->
                l.edited { list -> list.map { if (it.id == target) it.copy(frames = it.frames + frames) else it } }
            }
        }
    }

    val pickFrames = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val kept = uris.mapNotNull { uri -> imageDeclaration(context, uri)?.let { state.keepCopy(context, it) } }
            if (kept.isEmpty()) Toast.makeText(context, failed, Toast.LENGTH_SHORT).show()
            else {
                val names = soundCollator()
                val sorted = kept.sortedWith { a, b -> names.compare(a.filename.ifEmpty { a.uri }, b.filename.ifEmpty { b.uri }) }
                addFrames(sorted, sorted.map { SpriteFrame(it.uri) })
            }
        }
    }
    val pickSheet = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val declared = imageDeclaration(context, uri)
            if (declared == null) Toast.makeText(context, failed, Toast.LENGTH_SHORT).show()
            else sheet = declared
        }
    }
    sheet?.let { media ->
        SpriteSheetDialog(media, onDismiss = { sheet = null }) { frames ->
            sheet = null
            if (frames.isNotEmpty()) scope.launch {
                val kept = state.keepCopy(context, media)
                addFrames(listOf(kept), frames)
            }
        }
    }
    if (renaming) RenameStateDialog(chosen.name, onDismiss = { renaming = false }) { name ->
        renaming = false
        name.trim().takeIf { it.isNotEmpty() }?.let { trimmed -> editChosen { it.copy(name = trimmed) } }
    }

    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (st in states) StateTile(st, st.id == chosen.id) { chosenId = st.id }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        chosen.frames.forEachIndexed { i, frame ->
            val picked = i == frameAt
            Box(
                Modifier.size(56.dp).clip(ChipShape).background(Am.PanelInset).border(if (picked) 2.dp else 1.dp, if (picked) Am.Accent else Am.Button, ChipShape)
                    .clickable { frameAt = if (picked) -1 else i },
            ) {
                SpriteThumb(frame, Modifier.fillMaxSize().padding(5.dp))
                Text("${i + 1}", Modifier.align(Alignment.BottomEnd).padding(3.dp).clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 4.dp),
                    color = Color.White, fontSize = 11.sp)
            }
        }
    }
    if (frameAt in chosen.frames.indices) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        fun move(to: Int) {
            val from = frameAt
            editChosen { st -> st.copy(frames = st.frames.toMutableList().also { it.add(to, it.removeAt(from)) }) }
            frameAt = to
        }
        Chip("←", frameAt > 0, Modifier.weight(1f)) { move(frameAt - 1) }
        Chip("→", frameAt < chosen.frames.lastIndex, Modifier.weight(1f)) { move(frameAt + 1) }
        Chip("+1", true, Modifier.weight(1f)) {
            val at = frameAt
            editChosen { st -> st.copy(frames = st.frames.toMutableList().also { it.add(at + 1, it[at]) }) }
            frameAt = at + 1
        }
        Chip("×", true, Modifier.weight(1f)) {
            val at = frameAt
            editChosen { st -> st.copy(frames = st.frames.filterIndexed { i, _ -> i != at }) }
            frameAt = -1
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AccentPill(stringResource(R.string.sprite_add_frames), Modifier.weight(1f)) { pickFrames.launch(arrayOf("image/*")) }
        AccentPill(stringResource(R.string.sprite_slice_sheet), Modifier.weight(1f), primary = false) { pickSheet.launch(arrayOf("image/*")) }
    }
    SectionBar(stringResource(R.string.shape_param_advanced), advanced, null, true, {}, onAdvanced)
    if (!advanced) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val fpsLabel = stringResource(R.string.sprite_fps)
        SettingRow(fpsLabel) {
            Chip("−", chosen.fps > 1f, Modifier.width(48.dp)) { editChosen { it.copy(fps = (it.fps - 1f).coerceAtLeast(1f)) } }
            Text(String.format(Locale.US, if (chosen.fps % 1f == 0f) "%.0f" else "%.1f", chosen.fps), Modifier.width(56.dp).clickable { state.askNumber(fpsLabel, chosen.fps, fpsLabel, 0.5f, 60f) { v -> editChosen { it.copy(fps = v.coerceIn(0.5f, 60f)) } } }.padding(vertical = 12.dp),
                color = Am.OnDark, fontSize = 15.sp, textAlign = TextAlign.Center)
            Chip("+", chosen.fps < 60f, Modifier.width(48.dp)) { editChosen { it.copy(fps = (it.fps + 1f).coerceAtMost(60f)) } }
        }
        SettingRow(stringResource(R.string.sprite_loop)) { PanelSwitch(chosen.loop) { on -> editChosen { it.copy(loop = on) } } }
        SettingRow(stringResource(R.string.sprite_flip_h)) { PanelSwitch(chosen.flipX) { on -> editChosen { it.copy(flipX = on) } } }
        Text(stringResource(R.string.sprite_trigger), Modifier.padding(top = 6.dp), color = Am.Caption, fontSize = 13.sp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((trigger, label) in listOf(SpriteTrigger.Idle to R.string.sprite_state_idle, SpriteTrigger.Up to R.string.sprite_trigger_up, SpriteTrigger.Down to R.string.sprite_trigger_down,
                SpriteTrigger.Left to R.string.sprite_trigger_left, SpriteTrigger.Right to R.string.sprite_trigger_right, SpriteTrigger.None to R.string.sprite_trigger_none)) {
                Choice(stringResource(label), chosen.trigger == trigger) { editChosen { it.copy(trigger = trigger) } }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(stringResource(R.string.rename), true, Modifier.weight(1f)) { renaming = true }
            Chip(stringResource(R.string.delete), states.size > 1, Modifier.weight(1f)) {
                val gone = chosen.id
                val position = states.indexOfFirst { it.id == gone }
                state.editSelected { if (it.spriteStates.isEmpty()) it.edited { list -> list.filterNot { s -> s.id == gone } } else it.withoutSpriteState(position) }
                chosenId = states.firstOrNull { it.id != gone }?.id ?: ""
            }
            Chip(stringResource(R.string.sprite_add_state), true, Modifier.weight(1f)) {
                val created = SpriteState("state_${System.currentTimeMillis() % 100000}_${states.size + 1}", "$actionLabel ${states.size + 1}")
                editStates { it + created }
                chosenId = created.id
            }
        }
        val forced = layer.spriteOverrideAt(state.sampleMs.toDouble())
        Text(stringResource(R.string.sprite_override_label), Modifier.padding(top = 10.dp), color = Am.Caption, fontSize = 13.sp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice(stringResource(R.string.sprite_auto), forced <= 0) { state.editSelected { it.withSpriteOverride(0) } }
            states.forEachIndexed { i, st -> Choice(st.name, forced == i + 1) { state.editSelected { it.withSpriteOverride(i + 1) } } }
        }
    }
}

@Composable
private fun StateTile(st: SpriteState, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(86.dp).clip(CardShape).background(if (selected) Am.Field else Am.Button).border(if (selected) 2.dp else 0.dp, if (selected) Am.Accent else Color.Transparent, CardShape)
            .clickable(onClick = onClick).padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(52.dp).clip(ChipShape).background(Am.PanelInset), contentAlignment = Alignment.Center) {
            val first = st.frames.firstOrNull()
            if (first != null) SpriteThumb(first, Modifier.fillMaxSize().padding(4.dp))
            else Text("+", color = Am.Caption, fontSize = 22.sp)
        }
        Text(st.name, color = if (selected) Am.Accent else Am.OnDark, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SettingRow(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Am.OnDark, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        content()
    }
}

@Composable
private fun Chip(label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(44.dp).clip(ChipShape).background(Am.Button).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (enabled) Am.OnDark else Am.Caption, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Choice(label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(40.dp).clip(CircleShape).background(if (on) Am.Field else Am.Button).border(if (on) 1.5.dp else 0.dp, if (on) Am.Accent else Color.Transparent, CircleShape)
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (on) Am.Accent else Am.OnDark, fontSize = 14.sp, maxLines = 1)
    }
}

internal const val SpriteThumbSide = 256
private val spriteThumbs = android.util.LruCache<String, ImageBitmap>(48)
private val spriteDecoding = kotlinx.coroutines.sync.Mutex()

internal fun cachedSpriteImage(uri: String): ImageBitmap? = spriteThumbs.get(uri)

internal suspend fun spriteImage(context: android.content.Context, uri: String, maxSide: Int): ImageBitmap? {
    fun decode() = runCatching { decodePicture(context.contentResolver, Uri.parse(uri), maxSide)?.asImageBitmap() }.getOrNull()
    return if (maxSide != SpriteThumbSide) withContext(Dispatchers.IO) { decode() }
    else spriteThumbs.get(uri) ?: withContext(Dispatchers.IO) {
        spriteDecoding.withLock { spriteThumbs.get(uri) ?: decode()?.also { spriteThumbs.put(uri, it) } }
    }
}

@Composable
private fun rememberSpriteImage(uri: String, maxSide: Int = SpriteThumbSide): ImageBitmap? {
    val context = LocalContext.current
    val image by produceState(if (maxSide == SpriteThumbSide) cachedSpriteImage(uri) else null, uri, maxSide) {
        value = spriteImage(context, uri, maxSide)
    }
    return image
}

@Composable
private fun SpriteThumb(frame: SpriteFrame, modifier: Modifier) {
    val img = rememberSpriteImage(frame.uri) ?: return
    Canvas(modifier) {
        val iw = img.width
        val ih = img.height
        if (iw <= 0 || ih <= 0) return@Canvas
        val crop = frame.crop
        val sx = if (crop != null) (crop.left * iw).roundToInt().coerceIn(0, iw - 1) else 0
        val sy = if (crop != null) (crop.top * ih).roundToInt().coerceIn(0, ih - 1) else 0
        val sw = if (crop != null) ((crop.right - crop.left) * iw).roundToInt().coerceIn(1, iw - sx) else iw
        val sh = if (crop != null) ((crop.bottom - crop.top) * ih).roundToInt().coerceIn(1, ih - sy) else ih
        val scale = min(size.width / sw.toFloat(), size.height / sh.toFloat())
        val dw = (sw * scale).roundToInt().coerceAtLeast(1)
        val dh = (sh * scale).roundToInt().coerceAtLeast(1)
        drawImage(img, IntOffset(sx, sy), IntSize(sw, sh), IntOffset(((size.width - dw) * 0.5f).roundToInt(), ((size.height - dh) * 0.5f).roundToInt()), IntSize(dw, dh),
            filterQuality = FilterQuality.None)
    }
}

@Composable
private fun RenameStateDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember(initial) { mutableStateOf(initial) }
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Panel).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.sprite_rename_state), color = Am.OnDark, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = Am.Caption, fontSize = 15.sp) }
                TextButton(onClick = { onSave(text) }) { Text(stringResource(R.string.ok), color = Am.Accent, fontSize = 15.sp) }
            }
        }
    }
}

@Composable
private fun SpriteSheetDialog(media: MediaDeclaration, onDismiss: () -> Unit, onAdd: (List<SpriteFrame>) -> Unit) {
    val img = rememberSpriteImage(media.uri, 1024)
    var cols by remember { mutableIntStateOf(4) }
    var rows by remember { mutableIntStateOf(4) }
    val picked = remember { mutableStateListOf<Pair<Int, Int>>() }
    val accent = Am.Accent
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Panel).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.sprite_slice_sheet), color = Am.OnDark, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.sprite_sheet_hint), color = Am.Caption, fontSize = 14.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GridStepper(stringResource(R.string.sprite_sheet_cols), cols, Modifier.weight(1f)) { next ->
                    cols = next.coerceIn(1, 32)
                    picked.removeAll { it.first >= cols }
                }
                GridStepper(stringResource(R.string.sprite_sheet_rows), rows, Modifier.weight(1f)) { next ->
                    rows = next.coerceIn(1, 32)
                    picked.removeAll { it.second >= rows }
                }
            }
            if (img != null) {
                Box(
                    Modifier.fillMaxWidth().aspectRatio((img.width.toFloat() / img.height.coerceAtLeast(1)).coerceIn(0.4f, 2.5f)).clip(CardShape).background(Am.Well)
                        .pointerInput(cols, rows) {
                            detectTapGestures { pos ->
                                val cell = ((pos.x / size.width) * cols).toInt().coerceIn(0, cols - 1) to ((pos.y / size.height) * rows).toInt().coerceIn(0, rows - 1)
                                if (cell in picked) picked.remove(cell) else picked.add(cell)
                            }
                        },
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawImage(img, dstSize = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1)), filterQuality = FilterQuality.None)
                        val cw = size.width / cols
                        val ch = size.height / rows
                        for (c in 1 until cols) drawLine(Color.White.copy(alpha = 0.45f), Offset(c * cw, 0f), Offset(c * cw, size.height), strokeWidth = 1f)
                        for (r in 1 until rows) drawLine(Color.White.copy(alpha = 0.45f), Offset(0f, r * ch), Offset(size.width, r * ch), strokeWidth = 1f)
                        for ((c, r) in picked) {
                            drawRect(accent.copy(alpha = 0.28f), topLeft = Offset(c * cw, r * ch), size = Size(cw, ch))
                            drawRect(accent, topLeft = Offset(c * cw, r * ch), size = Size(cw, ch), style = Stroke(width = 2.5f))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (r in 0 until rows) Choice(stringResource(R.string.sprite_sheet_row, "${r + 1}"), false) {
                        picked.clear()
                        for (c in 0 until cols) picked.add(c to r)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { picked.clear() }, enabled = picked.isNotEmpty()) { Text(stringResource(R.string.sprite_sheet_clear), color = Am.Caption, fontSize = 15.sp) }
                Row {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = Am.Caption, fontSize = 15.sp) }
                    TextButton(onClick = { onAdd(sheetFrames(media.uri, cols, rows, picked.toList())) }, enabled = picked.isNotEmpty()) {
                        Text(stringResource(R.string.sprite_sheet_add, "${picked.size}"), color = if (picked.isNotEmpty()) Am.Accent else Am.Caption, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun GridStepper(label: String, value: Int, modifier: Modifier, onChange: (Int) -> Unit) {
    Column(modifier.clip(ChipShape).background(Am.Well).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Am.Caption, fontSize = 13.sp, maxLines = 1)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("−", value > 1, Modifier.width(44.dp)) { onChange(value - 1) }
            Text("$value", Modifier.width(28.dp), color = Am.OnDark, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Chip("+", value < 32, Modifier.width(44.dp)) { onChange(value + 1) }
        }
    }
}
