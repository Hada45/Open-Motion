@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.absentmotion.ui.editor

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerSource
import androidx.compose.ui.unit.IntSize
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.PreviewCache
import app.absentmotion.editor.activeCropBox
import app.absentmotion.ios.Drawn
import app.absentmotion.ios.Logic
import app.absentmotion.ios.Reads
import app.absentmotion.ios.screenScope
import app.absentmotion.model.gradient
import app.absentmotion.model.effects
import app.absentmotion.ui.editor.panels.PixelPicker
import app.absentmotion.ui.editor.panels.drawLoupe
import app.absentmotion.ui.editor.panels.eyedropperGestures
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import app.absentmotion.engine.RenderedView
import app.absentmotion.ios.picture
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import platform.UIKit.UIImage
import kotlin.math.roundToInt
import kotlinx.coroutines.cancel

class PreviewLook(val facts: PreviewFacts, val stale: MutableState<Boolean>, val rendered: State<RenderedView>?)

class CachedPicture(val image: UIImage, val x: Double, val y: Double, val width: Double, val height: Double)

private const val LOADING_AFTER_MS = 350L
private const val ARRIVES_AT_MOST_MS = 1500L
private const val LOADING_AT_MOST_MS = 30_000L

class PreviewHost(val state: EditorState, val density: Float, private val dropFocus: () -> Unit) {
    private val scope = screenScope()
    private val token = Any()
    val model = PreviewModel(state)
    val pointer = PointerSource(density, scope)
    val picker = PixelPicker(state)
    val pickerPointer = PointerSource(density, scope)
    private val glide = ZoomGlide(state, scope) { Triple(model.scale, model.dx, model.dy) }
    private var refPx by mutableFloatStateOf(0f)
    var touching by mutableStateOf(false)
    var loading by mutableStateOf(false)
        private set
    var arrived by mutableStateOf(false)
        private set
    private val still: FloatArray? get() = model.quad.takeUnless { state.playing }

    private val look = Logic {
        val facts = previewFacts(model, refPx)
        val size = model.size
        DisposableEffect(size) {
            if (size.width > 0 && size.height > 0) state.engine.attachDesktop(token, size)
            onDispose {}
        }
        val player = PreviewCache.player
        val rendered = if (facts.cacheUsable && player != null) {
            CacheFollower(state, player, facts.live)
            state.engine.rendered.collectAsState()
        } else null
        val first = state.engine.rendered.value.serial
        LaunchedEffect(state) {
            if (state.engine.output.shown) return@LaunchedEffect
            delay(LOADING_AFTER_MS)
            loading = true
            withTimeoutOrNull(LOADING_AT_MOST_MS) { state.engine.rendered.first { it.serial > first } }
            loading = false
        }
        LaunchedEffect(state) {
            withTimeoutOrNull(ARRIVES_AT_MOST_MS) { state.engine.rendered.first { it.serial > first } }
            arrived = true
        }
        CropAutoView(state, still, size, model.reserve, touching)
        PreviewLook(facts, previewNotes(state), rendered)
    }

    init {
        pointer.listen { previewGestures(model, scope, { Drawn.buzz(state, it) }, dropFocus) }
        pickerPointer.listen { eyedropperGestures(picker) }
    }

    private var layer = 0L

    fun start(layer: Long) {
        this.layer = layer
        shown.lastOrNull()?.look?.stop()
        shown += this
        lead()
    }

    fun stop() {
        val leads = shown.lastOrNull() === this
        shown -= this
        look.stop()
        state.engine.detachDesktop(token)
        if (state.engine.output.layer == layer) state.engine.output.close()
        scope.cancel()
        if (leads) shown.lastOrNull()?.lead()
    }

    private fun lead() {
        state.engine.output.layer = layer
        state.previewSurface = state.engine
        look.start()
    }

    private companion object { val shown = ArrayList<PreviewHost>() }

    fun resize(width: Double, height: Double, reserve: Double, wide: Boolean) = Reads.together {
        val size = IntSize((width * density).roundToInt(), (height * density).roundToInt())
        refPx = if (wide) density * PhoneWidth.value / 1080f else 0f
        model.reserve = (reserve * density).toFloat()
        model.size = size
        pointer.size = size
        pickerPointer.size = size
        picker.box = size
    }

    fun pan(dx: Double, dy: Double) = Reads.together {
        if (model.fixedView) return@together
        val by = Offset((dx * density).toFloat(), (dy * density).toFloat())
        if (state.spaceView != null) state.turnSpace { it.pan(by.x, by.y, model.scale) } else state.canvasPan += by / model.scale
        state.zoomShown++
    }

    fun zoom(factor: Double, x: Double, y: Double) = Reads.together {
        if (model.fixedView) return@together
        if (state.spaceView != null) state.turnSpace { it.zoom(factor.toFloat()) }
        else state.zoomCanvasAbout(Offset((x * density).toFloat(), (y * density).toFloat()), factor.toFloat(), Offset.Zero, model.scale, model.offset)
    }

    fun glideZoom(amount: Double, x: Double, y: Double) = Reads.together { if (!model.fixedView) glide(Offset((x * density).toFloat(), (y * density).toFloat()), amount.toFloat()) }

    val stale: Boolean get() = look.value?.stale?.value == true
    fun hideStale() { look.value?.stale?.value = false }
    val cachedPlaying: Boolean get() = look.value?.facts?.cachedPlaying?.value == true && !PreviewCache.automatic
    fun preRender() = PreviewCache.render(state, android.content.Desk.context, scope)

    private var showing: Pair<ImageBitmap, UIImage>? = null

    fun cached(): CachedPicture? {
        val now = look.value
        val frame = now?.rendered?.let { cachedFrame(state, now.facts.live, it.value) }
        if (showing?.first !== frame) showing = frame?.let { it.picture()?.let { made -> it to made } }
        val image = showing?.second ?: return null
        val k = model.scale / density.toDouble()
        return CachedPicture(image, model.dx / density.toDouble(), model.dy / density.toDouble(), state.scene.width * k, state.scene.height * k)
    }

    fun draw(width: Double, height: Double) = Drawn.paint(width, height, density) {
        val facts = look.value?.facts ?: return@paint
        val scene = state.scene
        val scale = model.scale
        val offset = model.offset
        val editingText = state.livePanel == EditorPanel.EditText
        if (MultiSelect.ids.isNotEmpty() && state.selectedId == null && !model.multiMoving && !state.playing && state.drawing == null)
            model.multiBox?.let { drawMultiBox(it, scale, offset, if (refPx > 0f) refPx else size.width / 1080f) }
        val layer = state.selected
        val quad = still
        val frame = quad?.takeIf { editingText || state.panel == EditorPanel.ColorFill }?.let { q -> layer?.let { uncroppedQuad(q, it) } ?: q }
        fun corners(q: FloatArray) = List(4) { Offset(q[2 * it], q[2 * it + 1]) * scale + offset }
        if (state.panel == EditorPanel.ColorFill && frame != null && layer != null && layer.fillType == "gradient") drawGradientHandles(layer.gradient, corners(frame))
        if (state.panel == EditorPanel.Crop && quad != null) state.activeCropBox(layer)?.let { drawCropFrame(corners(quad), it) }
        state.layerPoints?.let { points -> (model.world ?: FlatPlane.takeIf { points.scene })?.takeUnless { state.playing }?.let { drawLayerPoints(points, it, scale, offset) } }
        if (state.drawing == null && !editingText) drawColliders(colliderOutlines(state), scale, offset)
        if (state.settings.safeZones) drawSafeZones(scene.width, scene.height, scale, offset)
        drawGizmo(state, scale, offset)
        drawSpaceGuides(state, scale, offset, if (refPx > 0f) refPx else size.width / 1080f)
        if (editingText && frame != null) drawTextFrame(layer, frame, scale, offset)
    }

    fun drawPicker(scope: DrawScope) = scope.drawLoupe(picker.at)

    fun colliders(): List<Int> = if (state.drawing == null && state.livePanel != EditorPanel.EditText) shownColliders(state) else emptyList()
    fun corners(index: Int): List<Offset> = state.selected?.let { colliderCorners(state, it, index, model.scale, model.offset) }.orEmpty()
    fun drag(index: Int, corner: Int, x: Double, y: Double) = Reads.together {
        state.selected?.let { dragCollider(state, it, index, corner, Offset((x * density).toFloat(), (y * density).toFloat()), model.scale, model.offset) }
    }
    fun dropped() = Reads.together { state.endGesture() }
}
