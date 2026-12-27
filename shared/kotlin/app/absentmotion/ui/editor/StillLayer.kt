package app.absentmotion.ui.editor

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import app.absentmotion.editor.EditorState
import app.absentmotion.platform.PlatformFeatures

private val EditorState.covered: Boolean get() = effectBrowserOpen || presetsOpen || mediaBrowserOpen || toolOpen != 0

internal fun Modifier.stillLayer(state: EditorState, movesInPlayback: Boolean = false): Modifier = graphicsLayer {
    if (PlatformFeatures.stillLayers && (state.covered || (state.playing && !movesInPlayback))) compositingStrategy = CompositingStrategy.Offscreen
}
