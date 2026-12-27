package app.absentmotion.ui.editor

import androidx.compose.ui.graphics.drawscope.DrawScope
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.PointMode
import app.absentmotion.ui.editor.panels.Pad

class PointPad(val state: EditorState, val mode: PointMode, val density: Float) : Pad(density) {
    private val touch = PointTouch()
    var reserve = 0f

    private fun frame() = pointFrame(state, pointer.size, reserve * density)

    init {
        pointer.listen { canvasGestures(state, { frame() }, null) }
        pointer.listen { with(touch) { hovering() } }
        pointer.listen { pointGestures(state, mode, touch) { frame() } }
    }

    override fun draw(scope: DrawScope) {
        val view = frame()
        if (mode.previewScale != view.first) mode.previewScale = view.first
        scope.drawPoints(state, mode, touch, view)
    }
}

class TrackpadPad(val state: EditorState, val mode: PointMode, density: Float) : Pad(density) {
    init { pointer.listen { trackpadGestures(state, mode) } }

    override fun draw(scope: DrawScope) = scope.drawTrackpadGuides()
}
