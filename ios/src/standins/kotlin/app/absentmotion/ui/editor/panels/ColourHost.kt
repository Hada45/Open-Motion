package app.absentmotion.ui.editor.panels

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.IntSize
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.keyLayer
import app.absentmotion.engine.NativeEngine
import app.absentmotion.ios.IosPick
import app.absentmotion.ios.screenScope
import app.absentmotion.library.ColourPalette
import app.absentmotion.library.PaletteLibrary
import app.absentmotion.model.Easing
import app.absentmotion.model.handles
import app.absentmotion.model.Layer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private fun ended() = rulerTip(android.content.Desk.context)

class OpacityPad(val state: EditorState, density: Float) : Pad(density) {
    init {
        onTwice { state.setNumber(OpacityRef, 1f); state.endGesture() }
        pointer.listen { opacityGestures(state, timing, ::ended) }
    }

    override fun draw(scope: DrawScope) = scope.drawOpacityTrack(state.selected?.opacity ?: 1f)
}

class EasingGraphPad(val state: EditorState, density: Float) : Pad(density) {
    var easing by mutableStateOf<Easing?>(null)
    var overshoot by mutableStateOf(false)

    private fun geo() = easing?.let { geoOf(pointer.size, it, overshoot) }

    init { pointer.listen { easingGraphGestures(state, ::geo, { easing?.handles() ?: emptyList() }, { overshoot }) } }

    override fun draw(scope: DrawScope) {
        val current = easing ?: return
        val geo = geoOf(IntSize(scope.size.width.roundToInt(), scope.size.height.roundToInt()), current, overshoot) ?: return
        val samples = NativeEngine.ease(current.toString(), FloatArray(SAMPLES) { it / (SAMPLES - 1f) })
        val progress = state.keyTarget?.ref?.let { state.keyLayer?.stretchProgress(it) }
        with(scope) { scale(geo.k, geo.k, Offset.Zero) { drawGraph(geo, samples, current.handles(), progress, current.type == "random" && "reverse" !in current.prefixes) } }
    }
}

fun pausePick(x: Float, width: Float, pad: Float): Float {
    val f = ((x - pad) / (width - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
    return ((f * MAX_PAUSE * 100f).roundToInt() / 100f).coerceIn(0f, MAX_PAUSE)
}

fun DrawScope.drawColourCardHere(start: Int, now: Int) = drawColourCard(start, now, 1.px.toPx())

fun DrawScope.drawSliderRowHere(value: Float, track: IntArray, checkered: Boolean) = drawSliderRow(value, track.map { Color(it) }, checkered, 1.px.toPx())

fun DrawScope.drawCurveThumbOf(easing: Easing, tint: Int) =
    drawCurveThumb(easing, Color(tint), if (easing.type == "bounce") NativeEngine.ease(easing.toString(), FloatArray(60) { it / 59f }) else null)


fun DrawScope.drawEndGlyph(style: String, tint: Int) = drawEnd(style, Color(tint))

fun DrawScope.drawLoopStepOf(showing: Boolean, tint: Int) = drawLoopStep(showing, Color(tint))

fun DrawScope.drawReverseOf(tint: Int) = drawReverse(Color(tint))

fun DrawScope.drawChevronOf(next: Boolean, tint: Int) = drawChevron(next, Color(tint))

object ColourHost {
    fun library(): PaletteLibrary = PaletteLibrary.at(android.content.Desk.context.filesDir)

    fun pickFill(state: EditorState, layer: Layer) {
        val scope = screenScope()
        IosPick.media(if (layer.kind == "embedScene" || layer.kind == "light") 2 else 0, false) { uris -> uris.firstOrNull()?.let { state.fillFromPick(android.content.Desk.context, it, layer.id, scope) } }
    }

    fun importPalette(picture: Boolean, pictureName: String, library: PaletteLibrary, done: (ColourPalette?) -> Unit) {
        val scope = screenScope()
        val read: (List<android.net.Uri>) -> Unit = { uris ->
            val uri = uris.firstOrNull()
            if (uri != null) scope.launch {
                val found = withContext(Dispatchers.IO) { readPaletteFile(android.content.Desk.context, uri, picture) }?.let { if (picture) pictureName to it.second else it }
                done(found?.let { library.create(it.first, it.second) })
            }
        }
        if (picture) IosPick.media(2, false, read) else IosPick.files(listOf("*/*"), false, read)
    }

    fun export(name: String, colors: List<Int>, kind: PaletteExport, done: (String?) -> Unit) {
        val scope = screenScope()
        scope.launch { done(withContext(Dispatchers.IO) { runCatching { exportPalette(android.content.Desk.context, name, colors, kind) }.getOrNull() }) }
    }

    fun exports(): List<PaletteExport> = PaletteExport.entries
}
