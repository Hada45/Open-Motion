package app.absentmotion.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.FaceMode
import app.absentmotion.editor.FacePick
import app.absentmotion.editor.ObjectPick
import app.absentmotion.editor.leaveDrawing
import app.absentmotion.editor.lookForFaces
import app.absentmotion.editor.runFaceTracking
import app.absentmotion.editor.runObjectTracking
import app.absentmotion.editor.videoToScene
import app.absentmotion.model.Pt
import app.absentmotion.platform.LocalContext
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.min

@Composable
internal fun FaceOverlay(state: EditorState, mode: FaceMode, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var size by remember { mutableStateOf(IntSize.Zero) }
    FaceLooking(state, mode)
    Canvas(
        modifier.onSizeChanged { size = it }.pointerInput(mode) { detectTapGestures { tap -> faceTapped(state, mode, trackView(state, mode, size), tap, context, scope) } },
    ) { drawFaces(state, mode, trackView(state, mode, size)) }
}

@Composable
internal fun FaceLooking(state: EditorState, mode: FaceMode) {
    val context = LocalContext.current
    LaunchedEffect(mode, state.frame, mode.running) {
        if (mode.running || mode.again != null) return@LaunchedEffect
        delay(150)
        state.lookForFaces(context, mode, state.frame)
    }
}

internal fun faceTapped(state: EditorState, mode: FaceMode, look: TrackView, tap: Offset, context: android.content.Context, scope: CoroutineScope) {
    val inverse = look.toScene?.inverse() ?: return
    if (mode.running || mode.facesFrame != state.frame) return
    val at = inverse.map(Pt((tap.x - look.dx) / look.scale, (tap.y - look.dy) / look.scale))
    val face = mode.faces.orEmpty().filter { abs(it.x - at.x) <= it.size * 0.7f && abs(it.y - at.y) <= it.size * 0.7f }
        .minByOrNull { abs(it.x - at.x) + abs(it.y - at.y) } ?: return
    state.runFaceTracking(context, mode, FacePick(mode.facesPts, face), scope)
}

internal fun DrawScope.drawFaces(state: EditorState, mode: FaceMode, look: TrackView) {
    val m = look.toScene ?: return
    if (mode.facesFrame != state.frame) return
    fun screen(p: Pt) = m.map(p).let { Offset(it.x * look.scale + look.dx, it.y * look.scale + look.dy) }
    for (face in mode.faces.orEmpty()) {
        val half = face.size * 0.6f
        val corners = listOf(Pt(face.x - half, face.y - half), Pt(face.x + half, face.y - half), Pt(face.x + half, face.y + half), Pt(face.x - half, face.y + half)).map(::screen)
        for (k in 0..3) {
            drawLine(Color.Black, corners[k], corners[(k + 1) % 4], 4.dp.toPx())
            drawLine(Am.Accent, corners[k], corners[(k + 1) % 4], 2.dp.toPx())
        }
    }
}

internal class ObjectBox {
    var box by mutableStateOf<Pair<Offset, Offset>?>(null)
    var frame = -1
    fun shown(now: Int) = box?.takeIf { frame == now }
}

@Composable
internal fun ObjectOverlay(state: EditorState, mode: FaceMode, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var size by remember { mutableStateOf(IntSize.Zero) }
    val touch = remember(mode) { ObjectBox() }
    Canvas(
        modifier.onSizeChanged { size = it }.pointerInput(mode) { objectGestures(state, mode, touch, { trackView(state, mode, size) }, context, scope) },
    ) { drawObjectBox(state, touch) }
}

internal suspend fun PointerInputScope.objectGestures(state: EditorState, mode: FaceMode, touch: ObjectBox, look: () -> TrackView, context: android.content.Context, scope: CoroutineScope) {
    detectDragGestures(
        onDragStart = { at -> if (!mode.running) { touch.frame = state.frame; touch.box = at to at } },
        onDragCancel = { if (!mode.running) touch.box = null },
        onDrag = { change, _ -> if (!mode.running) touch.box = touch.shown(state.frame)?.let { it.first to change.position } },
        onDragEnd = {
            val (a, b) = touch.shown(state.frame) ?: return@detectDragGestures
            val view = look()
            val inverse = view.toScene?.inverse() ?: return@detectDragGestures
            if (mode.running) return@detectDragGestures
            val corners = listOf(a, b, Offset(a.x, b.y), Offset(b.x, a.y)).map { inverse.map(Pt((it.x - view.dx) / view.scale, (it.y - view.dy) / view.scale)) }
            val left = corners.minOf { it.x }
            val top = corners.minOf { it.y }
            val width = corners.maxOf { it.x } - left
            val height = corners.maxOf { it.y } - top
            if (width < 4 || height < 4) {
                touch.box = null
                return@detectDragGestures
            }
            state.runObjectTracking(context, mode, ObjectPick(state.frame, left + width / 2, top + height / 2, width, height), scope)
        },
    )
}

internal fun DrawScope.drawObjectBox(state: EditorState, touch: ObjectBox) {
    val (a, b) = touch.shown(state.frame) ?: return
    val corners = listOf(a, Offset(b.x, a.y), b, Offset(a.x, b.y))
    for (k in 0..3) {
        drawLine(Color.Black, corners[k], corners[(k + 1) % 4], 4.dp.toPx())
        drawLine(Am.Accent, corners[k], corners[(k + 1) % 4], 2.dp.toPx())
    }
}

@Composable
internal fun FacePanel(state: EditorState, mode: FaceMode) {
    app.absentmotion.ui.theme.ThemeFade.Hold(mode.running)
    FaceSession(state, mode)
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).fillMaxHeight(), Alignment.CenterStart) {
                if (mode.running) {
                    Column {
                        Text(stringResource(R.string.track_tracking, (mode.progress * 100).toInt().toString()), color = Am.OnDark, fontSize = 12.sp, maxLines = 1)
                        LinearProgressIndicator(progress = { mode.progress }, Modifier.fillMaxWidth().padding(top = 6.dp), color = Am.Accent)
                    }
                } else {
                    Text(if (mode.looking) stringResource(R.string.face_tracking_looking) else mode.message, color = Am.Caption, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 4)
                }
            }
            ActionChip(stringResource(R.string.cancel), mode.running) { mode.job?.cancel() }
            ActionChip(stringResource(R.string.done), !mode.running) { state.leaveDrawing() }
        }
    }
}

@Composable
internal fun FaceSession(state: EditorState, mode: FaceMode) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    DisposableEffect(mode) { onDispose { mode.job?.cancel() } }
    LaunchedEffect(mode) {
        val again = mode.again ?: return@LaunchedEffect
        mode.again = null
        state.runFaceTracking(context, mode, again, scope)
    }
}
