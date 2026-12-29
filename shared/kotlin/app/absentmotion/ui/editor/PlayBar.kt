package app.absentmotion.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.skipBack
import app.absentmotion.editor.skipForward
import app.absentmotion.editor.skipToEnd
import app.absentmotion.editor.skipToStart
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Presence
import app.absentmotion.ui.tutorial.tutorialTarget

@Composable
fun PlayBar(state: EditorState, modifier: Modifier = Modifier, transportOnly: Boolean = false) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(modifier.background(Am.TopBar).drawBehind {
        val stroke = 1.dp.toPx()
        drawLine(Am.Line, Offset.Zero, Offset(size.width, 0f), stroke)
        drawLine(Am.Line, Offset(0f, size.height), Offset(size.width, size.height), stroke)
    }) {
        val cell = Modifier.weight(1f).fillMaxHeight()
        if (!transportOnly) {
            BarButton(ChromeIcons.Undo, stringResource(R.string.play_undo), cell.tutorialTarget("undo"), enabled = state.canUndo) { state.undo() }
            BarButton(ChromeIcons.Redo, stringResource(R.string.play_redo), cell.tutorialTarget("redo"), enabled = state.canRedo) { state.redo() }
        }
        BarButton(ChromeIcons.SkipBack, stringResource(R.string.play_skip_back), cell.tutorialTarget("skip_back"), onLongClick = { state.skipToStart() }) { state.skipBack() }
        PlaybackControl(state, cell.tutorialTarget("play"))
        BarButton(ChromeIcons.SkipForward, stringResource(R.string.play_skip_forward), cell.tutorialTarget("skip_forward"), onLongClick = { state.skipToEnd() }) { state.skipForward() }
        BarButton(ChromeIcons.CopyPaste, stringResource(R.string.play_copy_paste), cell) { menuOpen = true }
        if (!transportOnly) Box(cell) {
            BarButton(
                if (state.previewPanelOpen) ChromeIcons.PreviewModeOpen else ChromeIcons.PreviewMode, stringResource(R.string.play_preview_mode), Modifier.fillMaxSize(),
                iconSize = DpSize(24.dp, 36.dp),
            ) { state.previewPanelOpen = !state.previewPanelOpen }
            if (!state.previewPanelOpen) when {
                state.spaceView != null -> Text("3D", Modifier.align(Alignment.Center), color = Am.Accent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                state.cameraMode -> Icon(ChromeIcons.PreviewCamera, null, Modifier.align(Alignment.Center).size(20.dp, 37.dp), tint = Am.Accent)
            }
        }
        Presence(menuOpen) { CopyPasteMenu(state) { menuOpen = false } }
    }
}
