package app.absentmotion.ui.editor

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import android.net.Uri
import app.absentmotion.editor.EditorState
import app.absentmotion.ios.Drawn
import app.absentmotion.ios.Logic
import app.absentmotion.ios.screenScope
import app.absentmotion.platform.mediaInbox
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

private class EditorSessionLook(val levels: Levels, val library: AddLibrary)

class EditorHost(val state: EditorState) {
    val scope = screenScope()
    private val session = Logic {
        EditorSession(state, scope)
        PointSession(state)
        EditorUpkeep(state)
        PlaybackLoop(state)
        if (!state.lookOnly) ToolTicks(state)
        EditorSessionLook(masterLevels(state), rememberAddLibrary(state.settings.demoMode))
    }

    fun drawLevels(width: Double, height: Double) = Drawn.paint(width, height, 1f) { session.value?.let { drawLevels(it.levels, meterRamp(size.width)) } }

    var library = AddLibrary()
        private set

    fun start() { library = session.start().library }

    fun stop() {
        session.stop()
        scope.cancel()
    }

    fun dropFolder(): String = mediaInbox(android.content.Desk.context).apply { mkdirs() }.path

    fun dropped(paths: List<String>, link: String?) {
        scope.launch { state.receive(android.content.Desk.context, Incoming(paths.map { Uri.fromFile(File(it)) }, mediaLinks(null, link, link))) }
    }

    fun pause() {
        state.playing = false
        state.engine.audio?.stop()
        state.endGesture()
    }
}

class MasterMeterHost(private val state: EditorState) {
    private val levels = state.engine.audio?.mix?.let(::MasterLevels)
    private val logic = Logic {
        val playing = state.playing
        levels?.let { LaunchedEffect(playing) { it.follow(playing) } }
        Unit
    }
    val on: Boolean get() = levels != null
    val reading: String get() = MeterBallistics.decibels(levels?.highest ?: 0f, 0)

    fun left(width: Float, height: Float, reserve: Float): Float = meterStart(width.dp, height.dp, reserve.dp, state.scene.width, state.scene.height).value

    fun draw(scope: DrawScope, right: Boolean) = scope.run {
        levels?.let { drawMeterBar(if (right) it.right else it.left, meterBarRamp(size.height)) } ?: Unit
    }

    fun start() { logic.start() }
    fun stop() = logic.stop()
}
