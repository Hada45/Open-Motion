package app.absentmotion.ui.editor

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.ai.AiTools
import app.absentmotion.ai.FixPiece
import app.absentmotion.ai.FixSession
import app.absentmotion.ai.FixSpan
import app.absentmotion.ai.FixTarget
import app.absentmotion.ai.FixWork
import app.absentmotion.ai.fixTarget
import app.absentmotion.ai.mixed
import app.absentmotion.ai.withoutFix
import app.absentmotion.desk.DeskShortcuts
import app.absentmotion.desk.Shortcut
import app.absentmotion.editor.EditorState
import app.absentmotion.i18n.AppText
import app.absentmotion.i18n.failureText
import app.absentmotion.platform.BackHandler
import app.absentmotion.platform.previewWheel
import app.absentmotion.ui.AppDialog
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.ui.editor.effects.AiProgressDialog
import app.absentmotion.ui.editor.panels.ThinSlider
import app.absentmotion.ui.editor.panels.ThinSwitch
import app.absentmotion.ui.home.DialogPill
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val TILE = 128
private const val SMALL_BRUSH = 4f
private const val LARGE_BRUSH = 160f
private const val MAX_FIX_ZOOM = 24f

private object LastFixBrush {
    var size = 34f
    var soft = 0.2f
    var cling = true
    var span = FixSpan.Onward
    var known = false
}

internal class FixView(val session: FixSession) {
    private val across = (session.width + TILE - 1) / TILE
    private val tiles = List(across * ((session.height + TILE - 1) / TILE)) { k ->
        Bitmap.createBitmap(min(TILE, session.width - k % across * TILE), min(TILE, session.height - k / across * TILE), Bitmap.Config.ARGB_8888)
    }
    private val images = arrayOfNulls<ImageBitmap>(tiles.size)
    private val pixels = IntArray(session.width * session.height)
    private val cell = max(8, min(session.width, session.height) / 48)
    var tick by mutableIntStateOf(0)
    var zoom by mutableFloatStateOf(1f)
        private set
    var pan by mutableStateOf(Offset.Zero)
        private set
    var cursor by mutableStateOf<Offset?>(null)
    var panning by mutableStateOf(false)
    var touching by mutableStateOf(false)
    var space by mutableStateOf(false)
    var locked by mutableStateOf(false)
    var add by mutableStateOf(true)
    var size by mutableFloatStateOf(LastFixBrush.size)
    private var softness by mutableFloatStateOf(LastFixBrush.soft)
    var soft: Float
        get() = softness
        set(value) { softness = value; tuning = true }
    var tuning by mutableStateOf(false)
        private set
    var cling by mutableStateOf(LastFixBrush.cling)
    var span by mutableStateOf(LastFixBrush.span)
    var result by mutableStateOf(false)
        private set
    var hint by mutableStateOf(!LastFixBrush.known)
        private set
    var next: () -> Long = { Long.MAX_VALUE }

    fun painted() {
        LastFixBrush.known = true
        hint = false
        keep()
    }

    fun keep() {
        tuning = false
        LastFixBrush.size = size
        LastFixBrush.soft = soft
        LastFixBrush.cling = cling
        LastFixBrush.span = span
    }

    fun showResult(on: Boolean) {
        result = on
        session.touchAll()
        tick++
    }

    var sizeShare: Float
        get() = ln(size / SMALL_BRUSH) / ln(LARGE_BRUSH / SMALL_BRUSH)
        set(value) { size = SMALL_BRUSH * exp(value.coerceIn(0f, 1f) * ln(LARGE_BRUSH / SMALL_BRUSH)); tuning = true }

    fun box(width: Float, height: Float): Rect {
        if (width <= 0f || height <= 0f) return Rect.Zero
        val fit = min(width / session.width, height / session.height) * zoom
        val w = session.width * fit
        val h = session.height * fit
        val left = width / 2 + pan.x - w / 2
        val top = height / 2 + pan.y - h / 2
        return Rect(left, top, left + w, top + h)
    }

    fun look(zoom: Float, pan: Offset) {
        this.zoom = zoom
        this.pan = pan
    }

    fun zoomAt(at: Offset, by: Float, moved: Offset, width: Float, height: Float) {
        if (width <= 0f || height <= 0f || !by.isFinite()) return
        val next = (zoom * by).coerceIn(1f, MAX_FIX_ZOOM)
        val middle = Offset(width / 2, height / 2)
        val to = (pan - (at - middle)) * (next / zoom) + (at - middle) + moved
        zoom = next
        val box = box(width, height)
        val x = max(0f, (box.width - width) / 2) + width * 0.2f
        val y = max(0f, (box.height - height) / 2) + height * 0.2f
        pan = if (next <= 1.001f) Offset.Zero else Offset(to.x.coerceIn(-x, x), to.y.coerceIn(-y, y))
    }

    fun refresh() {
        val d = session.dirty
        var left = Int.MAX_VALUE
        var right = -1
        for (y in d.y0..d.y1) {
            val from = d.from[y]
            val to = d.to[y]
            val row = y * session.width
            if (result) for (x in from..to) pixels[row + x] = seen(row + x, x, y)
            else for (x in from..to) pixels[row + x] = tinted(row + x)
            left = min(left, from)
            right = max(right, to)
        }
        if (right >= left) for (ty in d.y0 / TILE..d.y1 / TILE) for (tx in left / TILE..right / TILE) {
            val x0 = max(left, tx * TILE)
            val y0 = max(d.y0, ty * TILE)
            val x1 = min(right, tx * TILE + TILE - 1)
            val y1 = min(d.y1, ty * TILE + TILE - 1)
            val k = ty * across + tx
            tiles[k].setPixels(pixels, y0 * session.width + x0, session.width, x0 - tx * TILE, y0 - ty * TILE, x1 - x0 + 1, y1 - y0 + 1)
            images[k] = tiles[k].asImageBitmap()
        }
        d.clear()
    }

    private fun tinted(i: Int): Int {
        val p = session.frame.picture[i]
        val a = session.shown(i)
        if (a == 255) return p or (0xFF shl 24)
        fun part(shift: Int, tint: Int): Int {
            val v = (p shr shift) and 255
            return (v * a + (v * 84 / 256 + tint * 84 / 256) * (255 - a)) / 255 shl shift
        }
        return (0xFF shl 24) or part(16, 0xFF) or part(8, 0x33) or part(0, 0x55)
    }

    private fun seen(i: Int, x: Int, y: Int): Int {
        val a = session.shown(i)
        val under = if ((x / cell + y / cell) and 1 == 0) 0x5A else 0x48
        if (a == 0) return (0xFF shl 24) or (under shl 16) or (under shl 8) or under
        val p = session.frame.picture[i]
        val c = session.frame.cut?.get(i)?.let { mixed(it, p, session.brought(i), 0) } ?: p
        fun part(shift: Int) = (((c shr shift) and 255) * a + under * (255 - a)) / 255 shl shift
        return (0xFF shl 24) or part(16) or part(8) or part(0)
    }

    fun draw(scope: DrawScope, box: Rect, seen: Rect) = with(scope) {
        val k = box.width / session.width
        fun x(px: Int) = (box.left + px * k).roundToInt()
        fun y(px: Int) = (box.top + px * k).roundToInt()
        for (i in tiles.indices) {
            val image = images[i] ?: continue
            val left = i % across * TILE
            val top = i / across * TILE
            val at = IntOffset(x(left), y(top))
            val to = IntOffset(x(left + image.width), y(top + image.height))
            if (at.x >= seen.right || at.y >= seen.bottom || to.x <= seen.left || to.y <= seen.top) continue
            drawImage(image, dstOffset = at, dstSize = IntSize((to.x - at.x).coerceAtLeast(1), (to.y - at.y).coerceAtLeast(1)))
        }
    }
}

private val PointerEvent.fingers: Int get() = changes.count { it.pressed && it.type == PointerType.Touch }

private fun pressed(change: PointerInputChange): Float = if (change.type == PointerType.Stylus || change.type == PointerType.Eraser) 0.25f + 0.75f * change.pressure.coerceIn(0f, 1f) else 1f

internal suspend fun PointerInputScope.fixGestures(view: FixView, onDone: () -> Unit, onTap: (Int) -> Unit = {}) {
    val session = view.session
    awaitEachGesture {
        var event = awaitPointerEvent(PointerEventPass.Initial)
        while (event.type != PointerEventType.Press) {
            val hover = event.changes.firstOrNull()
            view.cursor = if (event.type == PointerEventType.Exit || hover == null || hover.type == PointerType.Touch) null else hover.position
            event = awaitPointerEvent(PointerEventPass.Initial)
        }
        val width = size.width.toFloat()
        val height = size.height.toFloat()
        fun moves(e: PointerEvent) = e.buttons.isTertiaryPressed || view.space && e.buttons.isPrimaryPressed || e.changes.none { it.pressed && it.type == PointerType.Stylus } && e.fingers > 1
        var navigating = moves(event)
        var id: PointerId? = null
        var last = Offset.Zero
        var lastRadius = 0f
        var begun = false
        var painted = 0f
        val density = this@fixGestures.density
        fun radius(change: PointerInputChange) = view.size / 2 * density * pressed(change)
        fun leg(to: Offset, r: Float) {
            val box = view.box(width, height)
            if (box.width <= 0f) return
            val k = session.width / box.width
            session.leg((last.x - box.left) * k, (last.y - box.top) * k, lastRadius * k, (to.x - box.left) * k, (to.y - box.top) * k, r * k)
            painted += (to - last).getDistance()
            last = to
            lastRadius = r
            view.tick++
        }
        fun begin(change: PointerInputChange) {
            id = change.id
            last = change.position
            lastRadius = radius(change)
            begun = false
            painted = 0f
            view.touching = change.type == PointerType.Touch
            view.cursor = change.position
        }
        fun paint() {
            if (begun) return
            begun = true
            val eraser = event.changes.firstOrNull { it.id == id }?.type == PointerType.Eraser
            session.begin(view.add && !eraser, view.soft, view.cling)
            leg(last, lastRadius)
        }
        fun drop() {
            if (begun) { session.abort(); view.tick++ }
            begun = false
            id = null
            view.touching = false
        }
        val first = event.changes.first { it.pressed }
        if (!navigating && !view.locked && (first.type != PointerType.Mouse || event.buttons.isPrimaryPressed)) {
            begin(first)
            if (first.type != PointerType.Touch) paint()
        }
        view.panning = navigating
        event.changes.forEach { it.consume() }
        val origins = event.changes.associate { it.id to it.position }.toMutableMap()
        val was = view.zoom to view.pan
        var fingers = event.fingers
        var moved = false
        try {
            while (true) {
                event = awaitPointerEvent(PointerEventPass.Initial)
                fingers = max(fingers, event.fingers)
                for (c in event.changes) if ((c.position - origins.getOrPut(c.id) { c.position }).getDistance() > viewConfiguration.touchSlop) moved = true
                if (!navigating && moves(event) && painted < 40.dp.toPx()) {
                    navigating = true
                    view.panning = true
                    drop()
                }
                if (navigating) {
                    val middle = event.calculateCentroid(useCurrent = false)
                    if (middle.isSpecified) view.zoomAt(middle, event.calculateZoom(), event.calculatePan(), width, height)
                } else {
                    val pen = event.changes.firstOrNull { it.pressed && it.type == PointerType.Stylus && it.id != id }
                    if (pen != null && view.touching) { drop(); begin(pen); paint() }
                    val change = event.changes.firstOrNull { it.id == id }
                    if (change != null && change.isConsumed) drop()
                    else if (change != null) {
                        val r = radius(change)
                        val far = (change.position - last).getDistance()
                        if (change.pressed && !begun && far > 2.dp.toPx()) paint()
                        if (begun) {
                            for (h in change.historical) if (hypot(h.position.x - last.x, h.position.y - last.y) >= max(1.5f, r * 0.15f)) leg(h.position, r)
                            if (!change.pressed || (change.position - last).getDistance() >= max(1.5f, r * 0.15f)) leg(change.position, if (change.pressed) r else lastRadius)
                        }
                        view.cursor = change.position
                        if (!change.pressed) {
                            paint()
                            session.end(view.span, view.next())
                            view.tick++
                            view.painted()
                            onDone()
                            begun = false
                            id = null
                            view.touching = false
                        }
                    }
                }
                event.changes.forEach { it.consume() }
                if (event.changes.none { it.pressed }) break
            }
            if (fingers > 1 && !moved && event.changes.maxOf { it.uptimeMillis } - first.uptimeMillis < 350) {
                view.look(was.first, was.second)
                onTap(fingers)
            }
        } finally {
            drop()
            view.panning = false
            if (first.type != PointerType.Mouse) view.cursor = null
        }
    }
}

internal fun DrawScope.drawFix(view: FixView) {
    view.tick
    view.refresh()
    val whole = Rect(0f, 0f, size.width, size.height)
    val box = view.box(size.width, size.height)
    if (box.width < 1f || box.height < 1f) return
    view.draw(this, box, whole)
    val r = view.size / 2 * density
    if (view.tuning && view.cursor == null) {
        ring(whole.center, r)
        if (view.soft > 0.05f) drawCircle(Color.White.copy(alpha = 0.6f), r * (1 - view.soft), whole.center, style = Stroke(1.dp.toPx()))
        return
    }
    val at = view.cursor ?: return
    if (view.panning || view.space) return
    if (view.touching) {
        val side = 118.dp.toPx()
        val gap = 10.dp.toPx()
        val left = if (at.x < side * 1.6f && at.y < side * 1.6f) size.width - side - gap else gap
        val glass = Rect(left, gap, left + side, gap + side)
        val k = max(1.6f, 60.dp.toPx() / max(r, 1f)).coerceAtMost(3f)
        val middle = Offset(glass.left + side / 2, glass.top + side / 2)
        val near = Rect(middle.x - (at.x - box.left) * k, middle.y - (at.y - box.top) * k, middle.x + (box.right - at.x) * k, middle.y + (box.bottom - at.y) * k)
        val shape = Path().apply { addRoundRect(RoundRect(glass, CornerRadius(14.dp.toPx()))) }
        clipPath(shape) {
            drawRect(Am.PreviewBg, Offset(glass.left, glass.top), glass.size)
            view.draw(this, near, glass)
            ring(middle, r * k)
        }
        drawPath(shape, Color.White.copy(alpha = 0.85f), style = Stroke(1.5.dp.toPx()))
    }
    clipRect { ring(at, r) }
}

private fun DrawScope.ring(at: Offset, r: Float) {
    drawCircle(Color.Black.copy(alpha = 0.55f), r + 1.dp.toPx(), at, style = Stroke(2.dp.toPx()))
    drawCircle(Color.White.copy(alpha = 0.95f), r, at, style = Stroke(1.5.dp.toPx()))
}

internal class CutoutFixer(private val context: Context, private val state: EditorState, private val id: Long, private val scope: CoroutineScope, private val close: () -> Unit) {
    val tools = AiTools(context, state, scope)
    private var work: FixWork? = null
    private var job: Job? = null
    private var started: List<FixPiece> = emptyList()
    var view by mutableStateOf<FixView?>(null)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var moving by mutableStateOf(false)
        private set
    var slow by mutableStateOf(false)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var index by mutableIntStateOf(0)
        private set
    var count by mutableIntStateOf(1)
        private set
    var still by mutableStateOf(true)
        private set
    private var changes by mutableIntStateOf(0)
    var asking by mutableStateOf(false)

    val canUndo: Boolean get() = changes >= 0 && view?.session?.canUndo == true
    val canRedo: Boolean get() = changes >= 0 && view?.session?.canRedo == true
    val canClear: Boolean get() = changes >= 0 && view?.session?.pieces?.isNotEmpty() == true

    fun open() {
        if (job != null || view != null) return
        FixKeys.owner = this
        state.playing = false
        val target = state.scene.layer(id)?.fixTarget ?: return close()
        val time = state.timeMs
        val scene = state.scene
        job = scope.launch {
            try {
                val opened = FixWork.open(context, scene, target, time)
                work = opened
                started = opened.session.pieces
                still = opened.still
                count = opened.count
                index = opened.index - opened.range.first
                view = FixView(opened.session).also { it.next = opened::next }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = failureText(AppText.get(R.string.ai_unable_to_process), e)
            } catch (_: OutOfMemoryError) {
                failure = AppText.get(R.string.ai_out_of_memory_media)
            } finally {
                job = null
            }
        }
    }

    fun changed() { changes++ }

    fun tapped(fingers: Int) { if (fingers == 2) undo() else if (fingers == 3) redo() }

    fun leave() { if (view != null && view?.session?.pieces !== started) asking = true else close() }

    fun undo() { if (view?.session?.undo() == true) redraw() }

    fun redo() { if (view?.session?.redo() == true) redraw() }

    fun clear() {
        view?.session?.clear()
        redraw()
    }

    private fun redraw() {
        view?.let { it.tick++ }
        changes++
        if (view?.session?.loose == true) go(index)
    }

    private var wanted = -1
    private var finishing = false

    fun go(to: Int) {
        val opened = work ?: return
        val shown = view ?: return
        if (still) return
        index = to.coerceIn(0, count - 1)
        wanted = index
        if (job != null) return
        shown.session.abort()
        shown.locked = true
        moving = true
        failure = null
        progress = 0f
        val patience = scope.launch { delay(300); slow = true }
        job = scope.launch {
            try {
                while (wanted >= 0) {
                    val next = wanted
                    wanted = -1
                    opened.go(opened.range.first + next) { progress = it }
                    shown.tick++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = failureText(AppText.get(R.string.ai_unable_to_process), e)
            } catch (_: OutOfMemoryError) {
                failure = AppText.get(R.string.ai_out_of_memory_media)
            } finally {
                patience.cancel()
                slow = false
                shown.locked = false
                moving = false
                job = null
            }
            if (finishing) done()
        }
    }

    fun done() {
        val opened = work ?: return close()
        finishing = moving
        if (moving) return
        val pieces = opened.session.pieces
        if (pieces === started) return close()
        if (pieces.isEmpty()) {
            if (opened.target.mark != null) state.edit { it.withoutFix(opened.target) }
            return close()
        }
        tools.fix(opened, close)
    }

    fun key(event: KeyEvent): Boolean {
        val shown = view ?: return false
        if (tools.message.isNotEmpty()) return false
        if (event.key == Key.Spacebar) {
            shown.space = event.type == KeyEventType.KeyDown
            return true
        }
        if (event.type != KeyEventType.KeyDown) return false
        when (DeskShortcuts.find(DeskShortcuts.chord(event)) { it == Shortcut.Undo || it == Shortcut.Redo }) {
            Shortcut.Undo -> undo()
            Shortcut.Redo -> redo()
            else -> when (event.key) {
                Key.LeftBracket, Key.RightBracket -> {
                    shown.sizeShare += if (event.key == Key.LeftBracket) -0.05f else 0.05f
                    shown.keep()
                }
                Key.X -> shown.add = !shown.add
                Key.DirectionLeft -> go(index - 1)
                Key.DirectionRight -> go(index + 1)
                else -> return false
            }
        }
        return true
    }

    fun stop() {
        if (FixKeys.owner === this) FixKeys.owner = null
        job?.cancel()
        work?.close()
        work = null
    }
}

internal object FixKeys { var owner: CutoutFixer? = null }

@Composable
internal fun CutoutFixScreen(state: EditorState, id: Long, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fixer = remember(id) { CutoutFixer(context.applicationContext, state, id, scope, onClose) }
    LaunchedEffect(fixer) { fixer.open() }
    DisposableEffect(fixer) { onDispose { fixer.stop() } }
    BackHandler(onBack = fixer::leave)
    CutoutFixContent(fixer)
    AiProgressDialog(fixer.tools)
    if (fixer.asking) AppDialog(onDismissRequest = { fixer.asking = false },
        title = { Text(stringResource(R.string.cutout_fix_discard), color = Am.OnDark) },
        dismissButton = { DialogPill(stringResource(R.string.discard), primary = false, editor = true, onClick = onClose) },
        confirmButton = { DialogPill(stringResource(R.string.template_keep_editing), editor = true) { fixer.asking = false } },
        containerColor = Am.Field)
}

@Composable
internal fun CutoutFixContent(fixer: CutoutFixer) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Am.TopBar).pointerInput(Unit) {}.systemBarsPadding()) {
        val beside = maxWidth >= 560.dp && maxWidth > maxHeight
        Column(Modifier.fillMaxSize()) {
            FixBar(fixer)
            if (beside) Row(Modifier.weight(1f).fillMaxWidth()) {
                FixCanvas(fixer, Modifier.weight(1f).fillMaxHeight())
                FixControls(fixer, Modifier.width(300.dp).fillMaxHeight().background(Am.Panel).verticalScroll(rememberScrollState()))
            } else {
                FixCanvas(fixer, Modifier.weight(1f).fillMaxWidth())
                FixControls(fixer, Modifier.fillMaxWidth().background(Am.Panel))
            }
        }
    }
}

@Composable
private fun FixBar(fixer: CutoutFixer) {
    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        BarPill(stringResource(R.string.cancel), false, true, fixer::leave)
        Text(stringResource(R.string.cutout_fix), Modifier.weight(1f).padding(horizontal = 8.dp), color = Am.OnDark, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 1, autoSize = TextAutoSize.StepBased(9.sp, 15.sp, 0.5.sp))
        BarPill(stringResource(R.string.done), true, fixer.view != null) { fixer.done() }
    }
}

@Composable
private fun BarPill(text: String, primary: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxHeight().widthIn(min = 72.dp).alpha(if (enabled) 1f else DimAlpha).clip(RoundedCornerShape(10.dp)).background(if (primary) Am.Accent else Am.FieldHi)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp), Alignment.Center) {
        Text(text, color = if (primary) Am.OnAccent else Am.OnDark, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun FixCanvas(fixer: CutoutFixer, modifier: Modifier) {
    val view = fixer.view
    var size by remember { mutableStateOf(IntSize.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    EdgeSwipesOff(size, origin)
    Box(modifier.clipToBounds().background(Am.PreviewBg).onSizeChanged { size = it }.onGloballyPositioned { origin = it.positionInWindow() }.testTag("cutout-fix"), Alignment.Center) {
        if (view != null) Canvas(
            Modifier.fillMaxSize().named(stringResource(R.string.cutout_fix))
                .then(if (deskLayout) previewWheel { delta, at, _, _, _ -> view.zoomAt(at, exp(-delta.y * 0.12f), Offset.Zero, size.width.toFloat(), size.height.toFloat()) } else Modifier)
                .then(if (deskLayout) Modifier.pointerHoverIcon(if (view.space) PointerIcon.Hand else PointerIcon.Crosshair) else Modifier)
                .pointerInput(view) { fixGestures(view, fixer::changed, fixer::tapped) },
        ) { drawFix(view) }
        if (view?.hint == true) Text(stringResource(if (deskLayout) R.string.cutout_fix_hint_desk else R.string.cutout_fix_hint), Modifier.align(Alignment.TopCenter).padding(10.dp)
            .clip(RoundedCornerShape(12.dp)).background(Am.Panel.copy(alpha = 0.92f)).padding(horizontal = 14.dp, vertical = 7.dp), color = Am.OnDark, fontSize = 13.sp, lineHeight = 17.sp, textAlign = TextAlign.Center)
        val failure = fixer.failure
        if (failure != null) Text(failure, Modifier.padding(24.dp), color = Am.Warning, fontSize = 14.sp, textAlign = TextAlign.Center)
        else if (view == null || fixer.slow) Column(Modifier.clip(RoundedCornerShape(14.dp)).background(Am.Panel.copy(alpha = if (view == null) 0f else 0.9f)).padding(16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
            CircularProgressIndicator(Modifier.size(34.dp), color = Am.Accent, strokeWidth = 3.dp)
            if (fixer.slow) Text(stringResource(R.string.cutout_fix_following) + " ${(fixer.progress * 100).roundToInt()}%", color = Am.OnDark, fontSize = 13.sp, maxLines = 1)
        }
    }
}

@Composable
private fun FixControls(fixer: CutoutFixer, modifier: Modifier) {
    val view = fixer.view
    val on = view != null
    Column(modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
            TopButton(ChromeIcons.Undo, stringResource(R.string.draw_undo), enabled = fixer.canUndo) { fixer.undo() }
            TopButton(ChromeIcons.Redo, stringResource(R.string.draw_redo), enabled = fixer.canRedo) { fixer.redo() }
            TopButton(TimelineIcons.Eye, stringResource(R.string.cutout_fix_result), on = view?.result == true, enabled = on) { view?.let { it.showResult(!it.result) } }
            Spacer(Modifier.weight(1f))
            Box(Modifier.height(36.dp).alpha(if (fixer.canClear) 1f else DimAlpha).clip(RoundedCornerShape(8.dp)).clickable(enabled = fixer.canClear, role = Role.Button) { fixer.clear() }.padding(horizontal = 10.dp), Alignment.Center) {
                Text(stringResource(R.string.cutout_fix_clear), color = Am.OnDark, maxLines = 1, autoSize = TextAutoSize.StepBased(8.sp, 13.sp, 0.5.sp))
            }
        }
        FixChoices(listOf(stringResource(R.string.cutout_fix_back) to true, stringResource(R.string.cutout_fix_away) to false), view?.add ?: true, on, true) { view?.add = it }
        Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
            FixLabel(stringResource(R.string.panel_size), 52)
            ThinSlider(view?.sizeShare ?: 0.5f, { view?.sizeShare = it }, Modifier.weight(1f).named(stringResource(R.string.panel_size)), enabled = on, onValueChangeFinished = { view?.keep() })
            Spacer(Modifier.width(8.dp))
            FixLabel(stringResource(R.string.cutout_fix_soft), 64)
            ThinSlider(view?.soft ?: 0.2f, { view?.soft = it }, Modifier.weight(1f).named(stringResource(R.string.cutout_fix_soft)), enabled = on, onValueChangeFinished = { view?.keep() })
        }
        Row(Modifier.fillMaxWidth().height(34.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.cutout_fix_cling), Modifier.weight(1f), color = Am.OnDark, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ThinSwitch(view?.cling ?: true, enabled = on) { view?.cling = it; view?.keep() }
        }
        if (!fixer.still) {
            FixChoices(FixSpan.entries.map { stringResource(it.title) to it }, view?.span ?: FixSpan.Onward, on, false) { view?.span = it; view?.keep() }
            Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                BarButton(DrawingIcons.Prev, stringResource(R.string.draw_previous_frame), Modifier.width(40.dp).fillMaxHeight(), enabled = on && fixer.index > 0) { fixer.go(fixer.index - 1) }
                ThinSlider(fixer.index.toFloat(), { fixer.go(it.roundToInt()) }, Modifier.weight(1f), enabled = on && fixer.count > 1, valueRange = 0f..(fixer.count - 1).coerceAtLeast(1).toFloat())
                BarButton(DrawingIcons.Next, stringResource(R.string.draw_next_frame), Modifier.width(40.dp).fillMaxHeight(), enabled = on && fixer.index < fixer.count - 1) { fixer.go(fixer.index + 1) }
                Text("${fixer.index + 1} / ${fixer.count}", Modifier.width(76.dp), color = Am.Caption, fontSize = 12.sp, textAlign = TextAlign.End, maxLines = 1)
            }
        }
    }
}

private fun String.lines() = if (' ' in this) 2 else 1

private fun Modifier.named(text: String) = semantics { contentDescription = text }

@Composable
private fun <T> FixChoices(options: List<Pair<String, T>>, chosen: T, on: Boolean, main: Boolean, onPick: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().height(if (main) 42.dp else 36.dp).clip(RoundedCornerShape(10.dp)).background(Am.PanelInset).padding(3.dp)) {
        for ((text, value) in options) {
            val picked = value == chosen
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(if (!picked) Color.Transparent else if (main) Am.Accent else Am.FieldHi)
                .selectable(picked, enabled = on, role = Role.RadioButton) { onPick(value) }.padding(horizontal = 4.dp), Alignment.Center) {
                Text(text, color = if (!picked) Am.OnDark else if (main) Am.OnAccent else Am.Accent, fontWeight = if (main) FontWeight.SemiBold else FontWeight.Medium, textAlign = TextAlign.Center, lineHeight = 1.05.em, maxLines = text.lines(),
                    autoSize = TextAutoSize.StepBased(8.sp, if (main) 14.sp else 13.sp, 0.5.sp))
            }
        }
    }
}

@Composable
private fun FixLabel(text: String, width: Int) =
    Text(text, Modifier.width(width.dp).padding(end = 4.dp), color = Am.Caption, lineHeight = 1.05.em, maxLines = text.lines(), autoSize = TextAutoSize.StepBased(8.sp, 12.sp, 0.5.sp))
