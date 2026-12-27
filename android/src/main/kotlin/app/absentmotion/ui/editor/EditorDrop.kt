package app.absentmotion.ui.editor

import android.app.Activity
import android.content.ContextWrapper
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalContext
import app.absentmotion.editor.EditorState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Modifier.editorDrop(state: EditorState): Modifier {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val activity = remember(context) { generateSequence(context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull() }
    var hover by remember { mutableStateOf(false) }
    val target = remember(state, activity) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { hover = true }
            override fun onExited(event: DragAndDropEvent) { hover = false }
            override fun onEnded(event: DragAndDropEvent) { hover = false }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                hover = false
                val drag = event.toAndroidDragEvent()
                val incoming = app.absentmotion.platform.clipIncoming(drag.clipData)?.takeIf { !it.empty } ?: return false
                val permissions = activity?.requestDragAndDropPermissions(drag)
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    try { state.receive(context, incoming) } finally { permissions?.release() }
                }
                return true
            }
        }
    }
    return dragAndDropTarget(
        shouldStartDragAndDrop = { event ->
            val description = event.toAndroidDragEvent().clipDescription
            !state.exportOpen && !state.lookOnly && description != null && listOf("image/*", "video/*", "text/*").any(description::hasMimeType)
        },
        target = target,
    ).drawWithContent { drawContent(); if (hover) dropOutline() }
}
