package app.absentmotion.ui.editor

import android.content.Desk
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import app.absentmotion.R
import app.absentmotion.ai.FixSpan
import app.absentmotion.ai.fixTarget
import app.absentmotion.editor.EditorState
import app.absentmotion.ios.screenScope
import app.absentmotion.ui.editor.panels.Pad
import kotlinx.coroutines.cancel
import kotlin.math.exp

class CutoutFixPad(val view: FixView, density: Float, fixer: CutoutFixer) : Pad(density) {
    init { pointer.listen { fixGestures(view, fixer::changed, fixer::tapped) } }

    override fun draw(scope: DrawScope) = scope.drawFix(view)

    fun wheel(x: Float, y: Float, by: Float) = view.zoomAt(Offset(x, y), exp(by * 0.004f), Offset.Zero, pointer.size.width.toFloat(), pointer.size.height.toFloat())

    fun pinch(x: Float, y: Float, scale: Float) = view.zoomAt(Offset(x, y), scale, Offset.Zero, pointer.size.width.toFloat(), pointer.size.height.toFloat())
}

class CutoutFixJob(state: EditorState, id: Long, close: () -> Unit) {
    private val scope = screenScope()
    val fixer = CutoutFixer(Desk.context, state, id, scope, close)
    val spans: List<FixSpan> get() = FixSpan.entries

    fun start() = fixer.open()

    fun stop() {
        fixer.stop()
        scope.cancel()
    }
}

fun canFixCutout(state: EditorState, id: Long): Boolean = state.scene.layer(id)?.fixTarget != null
