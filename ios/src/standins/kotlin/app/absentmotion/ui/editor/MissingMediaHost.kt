package app.absentmotion.ui.editor

import android.Manifest
import android.content.Context
import android.content.Desk
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.absentmotion.editor.EditorState
import app.absentmotion.model.mediaUris
import app.absentmotion.model.replaceMedia
import app.absentmotion.ios.IosPick
import app.absentmotion.ios.Logic
import app.absentmotion.library.MediaRelink
import app.absentmotion.media.mediaDeclaration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MissingLook(val groups: List<MissingGroup>, val needed: List<String>)

class MissingMediaHost(private val state: EditorState, private val scope: CoroutineScope) {
    private val context = Desk.context
    var open by mutableStateOf(false)
        private set
    private var picking: MissingGroup? = null
    private var prompted = emptySet<String>()

    private val logic = Logic {
        val uris = remember(state.scene) { state.scene.node.mediaUris() }
        LaunchedEffect(state, uris) {
            val gone = withContext(Dispatchers.IO) {
                uris.filterTo(HashSet()) { uri ->
                    runCatching { context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.close() == null }.getOrDefault(true)
                }
            }
            state.missingMedia = gone
            val hidden = context.getSharedPreferences("missing_media_hidden", Context.MODE_PRIVATE).getStringSet(state.projectId, null).orEmpty()
            val fresh = gone - hidden - prompted
            if (fresh.isNotEmpty()) {
                prompted = prompted + fresh
                open = true
            } else if (gone.isEmpty()) {
                open = false
            }
        }
        val needed = remember(state.scene, state.missingMedia) {
            relinkPermissions(state.scene, state.missingMedia).filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        }
        val groups = remember(state.scene, state.missingMedia) { missingGroups(state.scene, state.missingMedia) }
        LaunchedEffect(groups.isEmpty()) { if (missingGroups(state.scene, state.missingMedia).isEmpty()) open = false }
        MissingLook(groups, needed)
    }

    val groups: List<MissingGroup> get() = logic.value?.groups.orEmpty()
    val needed: List<String> get() = logic.value?.needed.orEmpty()

    fun start() { logic.start() }

    fun stop() = logic.stop()

    fun close() { open = false }

    fun hide() {
        context.getSharedPreferences("missing_media_hidden", Context.MODE_PRIVATE).edit().putStringSet(state.projectId, state.missingMedia).apply()
        open = false
    }

    private fun chosen(uri: Uri?) {
        val group = picking
        picking = null
        if (uri != null && group != null) {
            if (!app.absentmotion.library.AppSettings(context).keepMediaCopies) runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            scope.launch { mediaDeclaration(context, uri)?.let { state.replaceMissing(context, group.uris, it) } }
        }
    }

    fun replace(group: MissingGroup) {
        picking = group
        when {
            group.type.startsWith("audio/") -> IosPick.files(listOf("audio/*"), false) { chosen(it.firstOrNull()) }
            group.type.startsWith("video/") -> pickVisual(ActivityResultContracts.PickVisualMedia.VideoOnly)
            group.type.startsWith("image/") -> pickVisual(ActivityResultContracts.PickVisualMedia.ImageOnly)
            else -> pickVisual(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
        }
    }

    fun replacePictures() {
        val pictures = groups.filter { it.type.startsWith("image/") }
        picking = MissingGroup("", pictures.flatMapTo(HashSet()) { it.uris }, "image/", pictures.sumOf { it.layers })
        pickVisual(ActivityResultContracts.PickVisualMedia.ImageOnly)
    }

    private fun pickVisual(type: ActivityResultContracts.PickVisualMedia.VisualMediaType) =
        ActivityResultContracts.PickVisualMedia().launch(PickVisualMediaRequest(type), ::chosen)

    fun find() {
        ActivityResultContracts.RequestMultiplePermissions().launch(needed.toTypedArray()) { result ->
            if (result.values.any { it }) scope.launch {
                val base = state.scene
                val updates = withContext(Dispatchers.IO) { MediaRelink.relinked(context, base) }
                if (updates.isNotEmpty()) state.edit { scene ->
                    updates.fold(scene) { acc, (old, fresh) -> if (acc.media(old) != null) acc.replaceMedia(old, fresh) else acc }
                }
            }
        }
    }
}
