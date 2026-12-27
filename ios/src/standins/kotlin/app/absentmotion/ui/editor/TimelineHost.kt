package app.absentmotion.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerSource
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.clearSelection
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.groupLayersCentred
import app.absentmotion.editor.removeBookmark
import app.absentmotion.editor.setBookmark
import app.absentmotion.editor.toggleHidden
import app.absentmotion.editor.toggleLock
import app.absentmotion.ios.Drawn
import app.absentmotion.ios.Logic
import app.absentmotion.ios.Reads
import app.absentmotion.ios.screenScope
import app.absentmotion.model.Layer
import app.absentmotion.model.shownName
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.ui.theme.Am
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class TimelineLook(val facts: TimelineFacts, val heads: Map<Long, ImageBitmap>)

@Composable
fun timelineLook(view: TimelineView): TimelineLook {
    val heads = buildMap {
        for (row in view.visibleRows()) {
            val layer = view.layerAt(row) ?: continue
            if (layerIcon(layer) == null) key(layer.id) { layerPicture(layer, view.state.engine)?.let { put(layer.id, it) } }
        }
    }
    return TimelineLook(timelineFacts(view), heads)
}

class TimelineSpot(val row: Int, val layer: Layer?, val rect: Rect, val name: String, val chosen: Boolean, val hidden: Boolean, val lock: String?)

private suspend fun PointerInputScope.rightClicks(view: TimelineView) = awaitPointerEventScope {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        if (event.type != PointerEventType.Press || !event.buttons.isSecondaryPressed || view.state.lookOnly) continue
        view.openMenu(event.changes.first().position)
        event.changes.forEach { it.consume() }
    }
}

class TimelineHost(val state: EditorState, val density: Float, dropFocus: () -> Unit) {
    private val scope = screenScope()
    val view = TimelineView(state, object : Density { override val density = this@TimelineHost.density }, scope)
    val pointer = PointerSource(density, scope)
    private val measurer = Drawn.measurer(density)
    private var styles = TimelineStyles(null)
    private var palette = Am.palette
    private val outline = Path()
    private val look = Logic { timelineLook(view) }
    private val focus = FocusManager(dropFocus)
    fun clearFocus() = focus.clearFocus()
    private val eye = Drawn.painter(TimelineIcons.Eye, density)
    private val eyeOff = Drawn.painter(TimelineIcons.EyeOff, density)
    private val locks = listOf(TimelineIcons.LockOpen, TimelineIcons.Lock, TimelineIcons.LockTiming).map { Drawn.painter(it, density) }
    private val locale = java.util.Locale.getDefault()

    init {
        view.onTick = { Drawn.buzz(state, HapticFeedbackType.SegmentFrequentTick) }
        pointer.listen { sideButtons(view) }
        if (deskLayout) pointer.listen { desktopTimelineGestures(view, focus) }
        else {
            pointer.listen { timelineGestures(view) { Drawn.buzz(state, HapticFeedbackType.LongPress) } }
            pointer.listen { rightClicks(view) }
        }
    }

    private var origin = Offset.Zero

    fun moved(x: Float, y: Float) { origin = Offset(x, y) }

    private val window = object : LayoutCoordinates {
        override val isAttached = true
        override val size get() = view.size
        override fun localPositionOf(sourceCoordinates: LayoutCoordinates, relativeToSource: Offset) = relativeToSource
        override fun windowToLocal(relativeToWindow: Offset) = relativeToWindow - origin
    }

    private val zoom: (Float) -> Unit = { view.zoomBy(it) }
    private val fit: () -> Unit = { view.fit() }

    private val frameAt: (Offset) -> Int? = view::frameAtWindow
    private val slotAt: (Offset) -> Int? = view::slotAtWindow

    private fun startDesk() {
        view.coordinates = window
        DeskDrop.frameAt = frameAt
        DeskDrop.slotAt = slotAt
        scope.launch { snapshotFlow { state.scene.layers.isEmpty() }.collect { if (!it) Reads.together { view.refit() } } }
        scope.launch { snapshotFlow { state.frame to state.playing }.collect { (_, playing) -> Reads.together { if (playing) view.pagePlayback() else view.revealPlayhead() } } }
    }

    fun start() {
        if (deskLayout) startDesk()
        look.start()
        DeskTimelineControls.zoom = zoom
        DeskTimelineControls.fit = fit
    }

    fun stop() {
        if (DeskTimelineControls.zoom === zoom) DeskTimelineControls.zoom = null
        if (DeskTimelineControls.fit === fit) DeskTimelineControls.fit = null
        if (DeskTimelineControls.slide === view.slider) DeskTimelineControls.slide = null
        if (DeskDrop.frameAt === frameAt) { DeskDrop.frameAt = { null }; DeskDrop.slotAt = { null } }
        look.stop()
        scope.cancel()
    }

    fun resize(width: Double, height: Double, wide: Boolean, rail: Boolean) = Reads.together {
        view.wide = wide
        view.rail = rail
        val size = IntSize((width * density).roundToInt(), (height * density).roundToInt())
        pointer.size = size
        view.resizeViewport(size)
        if (revealDue) reveal()
    }

    fun group() { scope.launch { state.groupLayersCentred(MultiSelect.ids) } }

    fun raise(id: Long, by: Int) = Reads.together { state.edit { scene -> scene.reorder(id, (scene.layers.indexOfFirst { it.id == id } + by).coerceIn(0, scene.layers.lastIndex)) } }

    private var revealDue = false

    fun reveal() {
        revealDue = view.size == IntSize.Zero
        if (!revealDue) { if (deskLayout) view.revealRow() else view.revealSelected() }
    }
    fun fontChanged() = measurer.forget()

    fun escape(): Boolean {
        if (!deskLayout) return false
        var taken = false
        Reads.together {
            taken = view.cancelDesktopDrag()
            if (!taken && state.drawing == null && (state.selectedId != null || MultiSelect.active)) { state.clearSelection(); taken = true }
        }
        return taken
    }

    fun hover(at: Offset?) = Reads.together { if (deskLayout && !view.desktopDragging) view.hover(at) }

    fun pinch(by: Float, x: Float) = Reads.together { if (deskLayout) view.zoomBy(by, x) else view.zoomBy(by) }

    fun wheel(dx: Float, dy: Float, x: Float, y: Float, zoom: Boolean, shift: Boolean) = Reads.together {
        if (deskLayout) view.wheel(if (zoom) Offset(dx, dy) else Offset(dx * 18f / 48f, dy * 18f / if (shift) 48f else 32f) / density, Offset(x, y), zoom, shift)
        else if (zoom) view.zoomBy(1.1f.pow(-dy))
        else {
            view.startWheelScrub()
            state.playing = false
            val horizontal = abs(dx) > abs(dy) || y < view.rulerH
            view.dragBy(if (horizontal) Drag.Scrub else Drag.Scroll, if (horizontal) Offset(-(if (dx != 0f) dx else dy) * 18f, 0f) else Offset(0f, -dy * 18f), Offset(x, y))
            view.finishWheelScrub()
        }
    }

    fun draw(width: Double, height: Double) = Drawn.paint(width, height, density) {
        if (palette != Am.palette) {
            palette = Am.palette
            styles = TimelineStyles(null)
        }
        val now = look.value ?: return@paint
        val facts = now.facts
        drawTimeline(view, measurer, styles, eye, eyeOff, locks, outline, facts.pictures, facts.proxies.value, facts.proxied, facts.appear.value, view.keyNote(locale))
        clipRect(top = view.rulerH) {
            for (row in view.visibleRows()) view.layerAt(row)?.takeIf { it.id != view.liftId || view.tracks != null }?.let { head(row, it, now, false) }
            val lifted = view.liftId?.takeIf { view.tracks == null } ?: return@clipRect
            translate(top = view.rulerH) { drawLifted(view, measurer, styles, eye, eyeOff, locks, outline, facts.pictures, facts.appear.value) }
            view.rowOf(lifted)?.let { row -> view.layerAt(row)?.let { head(row, it, now, true) } }
        }
    }

    private fun DrawScope.head(row: Int, layer: Layer, now: TimelineLook, lifted: Boolean) {
        val side = ThumbSize.toPx()
        val top = (if (view.tracks == null) view.shownTop(row, layer.id) else view.rowTop(row)) + (TrackHeight - ThumbSize).toPx() / 2
        val left = ThumbLeft.toPx().roundToInt().toFloat()
        val alpha = if (view.layersAt(row).all { it.hidden }) HIDDEN_ALPHA else 1f
        val grow = if (lifted && !deskLayout) 1 + (CLIP_LIFT - 1) * view.liftAmount else 1f
        scale(grow, grow, Offset(size.width / 2, top + side / 2)) {
            translate(left, top.roundToInt().toFloat()) {
                val icon = layerIcon(layer)
                if (icon != null) with(Drawn.painter(icon, Size(side, side))) { draw(Size(side, side), alpha, ColorFilter.tint(Am.OnDark.copy(alpha = 0.8f))) }
                else now.heads[layer.id]?.let { picture ->
                    val fit = side / maxOf(picture.width, picture.height)
                    val w = (picture.width * fit).roundToInt()
                    val h = (picture.height * fit).roundToInt()
                    drawImage(picture, dstOffset = IntOffset(((side - w) / 2).roundToInt(), ((side - h) / 2).roundToInt()), dstSize = IntSize(w, h), alpha = alpha)
                }
                if (layer.usesMissing(state.missingMedia)) {
                    drawRect(Color.Black, Offset.Zero, Size(side, side), alpha = 0.5f * alpha)
                    drawNoEntry(Offset(side / 2, side / 2), side * 0.28f)
                }
            }
        }
    }

    fun spots(): List<TimelineSpot> = view.visibleRows().flatMap { row ->
        if (view.tracks == null) view.layerAt(row)?.let { listOf(TimelineSpot(row, it, Rect(0f, view.rowTop(row), view.size.width.toFloat(), view.rowTop(row) + view.rowH), it.shownName(), it.id == state.selectedId || it.id in MultiSelect.ids, it.hidden, it.node["lock"])) }.orEmpty()
        else {
            val layers = view.layersAt(row)
            val track = layers.firstOrNull()?.let { TimelineSpot(row, null, Rect(0f, view.rowTop(row), view.headerWidth, view.rowTop(row) + view.rowH), view.trackName(row), view.trackChosen(row), layers.all { it.hidden }, if (layers.all { it.node["lock"] != null }) "all" else null) }
            listOfNotNull(track) + buildList { view.eachClip(row, ThinClip) { add(TimelineSpot(row, it, view.clipRect(row, it), it.shownName(), view.chosen(it.id), it.hidden, it.node["lock"])) } }
        }
    }

    fun choose(spot: TimelineSpot) = Reads.together { view.tap(spot.layer.let { if (it == null) Hit.Track(spot.row) else if (view.tracks == null) Hit.Header(it.id) else Hit.Bar(it.id) }) }
    fun hide(spot: TimelineSpot) = Reads.together { if (spot.layer != null) state.toggleHidden(spot.layer.id) else view.layersAt(spot.row).firstOrNull()?.let { view.toggleHidden(it.id) } }
    fun lock(spot: TimelineSpot) = Reads.together { if (spot.layer != null) state.toggleLock(spot.layer.id) else view.layersAt(spot.row).firstOrNull()?.let { view.toggleLock(it.id) } }

    fun timing(): List<Pair<String, String>> = timingCells(view, android.content.Desk.context)

    fun pickLock(lock: String?) = Reads.together {
        val ids = view.lockMenu?.first ?: return@together
        view.lockMenu = null
        view.setLock(ids, lock)
    }

    fun mark(t: Int) = state.scene.bookmarkMarks.firstOrNull { it.t == t }
    fun colours(): List<String> = MarkColours
    fun markColour(colour: String?): Int = colour?.let { app.absentmotion.model.parseColor(it) ?: 0 } ?: BookmarkColor.copy(alpha = BOOKMARK_ALPHA).argb
    fun saveMark(t: Int, name: String, colour: String?) = Reads.together { state.setBookmark(t, name, colour); view.markEdit = null }
    fun dropMark(t: Int) = Reads.together { state.removeBookmark(t); view.markEdit = null }
}

object DeskLanding {
    fun start(label: String, add: () -> Unit) = Reads.together { DeskDrop.item = DropItem(label, add) }

    fun move(x: Float, y: Float): Boolean {
        Reads.together { DeskDrop.at = Offset(x, y) }
        return DeskDrop.frameAt(DeskDrop.at) != null
    }

    fun leave() = Reads.together { DeskDrop.at = Offset.Unspecified }

    fun drop(state: EditorState, stage: Boolean) = Reads.together {
        val add = DeskDrop.item?.add
        val frame = DeskDrop.frameAt(DeskDrop.at)
        if (frame != null) {
            state.frame = frame.coerceAtLeast(0)
            state.landNext(DeskDrop.slotAt(DeskDrop.at), 1)
        }
        if (frame != null || stage) add?.invoke()
        DeskDrop.clear()
    }
}
