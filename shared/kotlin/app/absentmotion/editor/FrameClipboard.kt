package app.absentmotion.editor

import app.absentmotion.R
import app.absentmotion.export.stillFits
import app.absentmotion.platform.Toast
import app.absentmotion.platform.canCopyPicture
import app.absentmotion.platform.copyPictureToClipboard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

fun EditorState.copyFrame(): Boolean {
    val scope = copyScope ?: return false
    if (!canCopyPicture()) return false
    val context = settings.context
    val document = scene
    val at = sampleMs
    scope.launch {
        var w = document.width.coerceAtLeast(1)
        var h = document.height.coerceAtLeast(1)
        while (!stillFits(w, h) && w > 1 && h > 1) { w = (w / 2).coerceAtLeast(1); h = (h / 2).coerceAtLeast(1) }
        val png = File.createTempFile("frame", ".png")
        val copied = try {
            engine.stillPng(document, at, w, h, png) && withContext(Dispatchers.IO) { copyPictureToClipboard(png) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { false } finally { png.delete() }
        Toast.makeText(context, context.getString(if (copied) R.string.desk_frame_copied else R.string.desk_frame_copy_failed), Toast.LENGTH_SHORT).show()
    }
    return true
}
