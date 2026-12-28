package app.absentmotion.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.platform.LocalContext
import app.absentmotion.tools.Compressed
import app.absentmotion.tools.clock
import app.absentmotion.ui.editor.frameSize
import app.absentmotion.ui.editor.toolProject
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val UnsafeName = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

internal fun frameGrabName(projectTitle: String, atMs: Int): String {
    val title = projectTitle.replace(UnsafeName, "").trim().take(60).ifEmpty { "Open Motion Native" }
    return "$title ${clock(atMs * 1000L).replace(':', '.')}.png"
}

internal suspend fun grabFrameFile(context: android.content.Context, state: EditorState, atMs: Int, file: File): Boolean = withContext(Dispatchers.IO) {
    file.parentFile?.listFiles()?.forEach { it.delete() }
    file.parentFile?.mkdirs()
    runCatching { state.toolProject(context).frame(atMs, file) }.getOrDefault(false) && file.isFile
}

@Composable
internal fun FrameGrabScreen(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val atMs = remember { state.timeMs }
    val (width, height) = remember { state.scene.frameSize() }
    val name = remember { frameGrabName(state.project.title, atMs) }
    val file = remember { File(context.cacheDir, "frame-grab/$name") }
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val ok = grabFrameFile(context, state, atMs, file)
        if (ok) picture = withContext(Dispatchers.IO) { decodeThumbnail(file, 1280) }
        ready = ok
        failed = !ok
    }
    fun act(work: suspend () -> String) {
        if (!ready || busy) return
        busy = true
        scope.launch {
            note = try { work() } finally { busy = false }
        }
    }
    ToolSheet(stringResource(R.string.tools_frame_grab), onClose, bottom = {
        Row(Modifier.fillMaxWidth().background(Am.Card).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            BigButton(stringResource(R.string.desk_export_copy), Modifier.weight(1f), app.absentmotion.ui.editor.ChromeIcons.Copy, primary = false, enabled = ready && !busy) {
                act {
                    if (app.absentmotion.platform.copyPictureToClipboard(context, file)) context.getString(R.string.frame_grab_copied)
                    else context.getString(R.string.frame_grab_copy_failed)
                }
            }
            BigButton(stringResource(R.string.tools_save), Modifier.weight(1f), HomeIcons.Download, enabled = ready && !busy) {
                act {
                    runCatching { app.absentmotion.tools.saveToGallery(context, Compressed(file, "image/png", false)) }
                        .fold({ context.getString(R.string.compress_saved_to, it) }, { context.getString(R.string.frame_grab_save_failed) })
                }
            }
        }
    }) {
        Spacer(Modifier.height(20.dp))
        val ratio = (width.toFloat() / height.coerceAtLeast(1)).coerceIn(0.4f, 3f)
        Box(Modifier.fillMaxWidth().heightIn(max = 460.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 1f).clip(RoundedCornerShape(12.dp)).background(Am.Scrim),
                contentAlignment = Alignment.Center,
            ) {
                val shown = picture
                when {
                    shown != null -> Image(shown, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    failed -> Text(stringResource(R.string.frame_grab_failed), Modifier.padding(16.dp), color = Am.OnScrim, fontSize = 15.sp)
                    else -> CircularProgressIndicator(color = Am.OnScrim)
                }
            }
        }
        Text("$width × $height · ${clock(atMs * 1000L)}", Modifier.padding(top = 10.dp), color = Am.HomeDim, fontSize = 14.sp)
        Text(note, Modifier.padding(top = 6.dp), color = Am.Navy, fontSize = 15.sp, minLines = 2, maxLines = 2)
        Spacer(Modifier.height(24.dp))
    }
}
