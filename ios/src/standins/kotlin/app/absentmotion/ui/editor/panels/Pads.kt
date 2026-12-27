package app.absentmotion.ui.editor.panels

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerSource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.absentmotion.editor.EditorState
import app.absentmotion.ios.Drawn
import app.absentmotion.ios.Logic
import app.absentmotion.ios.screenScope
import app.absentmotion.model.Layer
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel

abstract class Pad(density: Float) {
    protected val scope = screenScope()
    val pointer = PointerSource(density, scope)
    val timing = LongArray(2)
    private var tapping: Job? = null
    private var twice: (() -> Unit)? = null
    protected open val slop: Dp? = null
    protected open val logic: Logic<*>? = null

    fun onTwice(action: (() -> Unit)?) {
        val same = (action == null) == (twice == null)
        twice = action
        if (same && tapping != null) return
        tapping?.cancel()
        tapping = pointer.listen { doubleTapGestures(timing, slop, if (action == null) null else { { twice?.invoke() } }) }
    }

    open fun draw(scope: DrawScope) {}

    fun start() { logic?.start() }

    fun close() {
        logic?.stop()
        scope.cancel()
    }
}

private val PadSlop = 20.dp
private fun ended() = rulerTip(android.content.Desk.context)

class PositionPad(val state: EditorState, layer: Layer, density: Float) : Pad(density) {
    val drag = MoveDrag(state, layer, { Drawn.buzz(state, it) }, timing, ::ended)
    override val slop = PadSlop
    override val logic = Logic { state.selected?.let { drag.now = it; FollowSnaps(state, it, drag) } ?: Unit }

    init { onTwice(null); pointer.listen { with(drag) { drags() } } }

    override fun draw(scope: DrawScope) = scope.drawTrackpadCorners()
}

class DialPad(val state: EditorState, layer: Layer, density: Float) : Pad(density) {
    private var last = layer
    private val thick = !state.settings.legacyRotationDial

    init {
        onTwice { state.editSelected { it.withRotation(0f) } }
        pointer.listen { dialGestures(state, { state.selected?.also { last = it } ?: last }, timing, thick, { Drawn.buzz(state, it) }, ::ended) }
    }

    override fun draw(scope: DrawScope) = scope.drawDial((state.selected ?: last).rotation, thick)
}

class PivotPad(val state: EditorState, layer: Layer, density: Float) : Pad(density) {
    private var last = layer
    var frame by mutableStateOf<PivotFrame?>(null)
        private set
    override val slop = PadSlop
    override val logic = Logic { state.selected?.let { last = it; frame = pivotHandle(state, it) } ?: Unit }

    init { onTwice(null); pointer.listen { pivotGestures(state, { last }, { frame }, timing, ::ended) } }

    override fun draw(scope: DrawScope) = scope.drawTrackpadCorners()
}

class TurnPad(val state: EditorState, density: Float) : Pad(density) {
    init { pointer.listen { turnGestures(state) } }

    override fun draw(scope: DrawScope) = scope.drawTrackpadCorners()
}

class LayerBoxHost(val state: EditorState) {
    var measured by mutableStateOf<BoxAt?>(null)
        private set
    var width by mutableStateOf<Float?>(null)
        private set
    var height by mutableStateOf<Float?>(null)
        private set
    private val logic = Logic {
        state.selected?.let {
            val (at, size) = layerBox(state, it)
            measured = at
            width = size?.first
            height = size?.second
        } ?: Unit
    }

    fun start() { logic.start() }
    fun stop() = logic.stop()
}

class TurnHookHost(val state: EditorState, turn: Turn) {
    var turn by mutableStateOf(turn)
    private val logic = Logic { TurnHook(state, this.turn) }

    fun start() { logic.start() }
    fun stop() = logic.stop()
}
