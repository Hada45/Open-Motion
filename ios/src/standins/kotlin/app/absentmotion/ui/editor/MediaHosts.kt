package app.absentmotion.ui.editor

import android.Manifest
import android.content.Context
import android.content.Desk
import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.engine.EngineThread
import app.absentmotion.ios.IosGalleryAccess
import app.absentmotion.ios.IosHost
import app.absentmotion.ios.IosPick
import app.absentmotion.ios.Logic
import app.absentmotion.media.mediaDeclaration
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.ShapeDef
import app.absentmotion.audio.DeviceAudio
import app.absentmotion.media.DeviceMedia
import app.absentmotion.audio.SoundShelf
import app.absentmotion.audio.SoundView
import app.absentmotion.audio.shelves
import app.absentmotion.audio.sortedSounds
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

object MediaPerms {
    private val prefs get() = Desk.context.getSharedPreferences("media", Context.MODE_PRIVATE)

    var album: String?
        get() = prefs.getString("album", null)
        set(value) { prefs.edit().putString("album", value).apply() }

    var shelf: MediaShelf
        get() = MediaShelf.entries.firstOrNull { it.name == prefs.getString("shelf", null) } ?: MediaShelf.All
        set(value) { prefs.edit().putString("shelf", value.name).apply() }

    var order: MediaOrder
        get() = MediaOrder.entries.firstOrNull { it.name == prefs.getString("order", null) } ?: MediaOrder.Newest
        set(value) { prefs.edit().putString("order", value.name).apply() }

    val full: Boolean get() = IosGalleryAccess.level() == IosGalleryAccess.Full
    val some: Boolean get() = IosGalleryAccess.level() >= IosGalleryAccess.Limited
    val blocked: Boolean get() = IosGalleryAccess.level() == 1

    fun ask(state: EditorState, library: AddLibrary, done: () -> Unit) {
        if (blocked) return openSettings()
        IosGalleryAccess.ask(arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) {
            library.mediaRevision++
            state.engine.refreshMedia()
            done()
        }
    }

    fun first(state: EditorState, library: AddLibrary, done: () -> Unit) {
        library.mediaRevision++
        if (!prefs.getBoolean("asked", false) && !full && !some) {
            prefs.edit().putBoolean("asked", true).apply()
            ask(state, library, done)
        }
    }

    fun openSettings() { IosHost.native?.openSettings() }

    fun picked(library: AddLibrary): List<DeviceMedia> = library.picks.toList()

    fun pick(library: AddLibrary, file: DeviceMedia) { if (library.picks.none { it.uri == file.uri }) library.picks += file }

    fun toggle(library: AddLibrary, file: DeviceMedia) { if (!library.picks.removeAll { it.uri == file.uri }) library.picks += file }

    fun clear(library: AddLibrary) { library.picks.clear() }

    fun shown(media: List<DeviceMedia>, album: String?, query: String) = media.filter { (album == null || it.albumId == album) && matchesSearch(query, it.name, it.album) }

    fun sorted(all: List<DeviceAudio>, view: SoundView): List<DeviceAudio> = all.sortedSounds(view)

    fun found(all: List<DeviceAudio>, view: SoundView, query: String): Pair<List<DeviceAudio>, List<SoundShelf>> {
        val matching = all.filter { matchesSearch(query, it.title, it.artist, it.name, it.album) }
        return if (view.group == app.absentmotion.audio.SoundGroup.Songs) matching.sortedSounds(view) to emptyList() else emptyList<DeviceAudio>() to matching.shelves(view)
    }
}

class ShapeIcons(private val engine: EngineThread) {
    var wanted by mutableStateOf(emptyList<ShapeDef>())
    private val look = Logic { wanted.mapNotNull { def -> key(def) { rememberShapePicture(def.iconNode(), Am.Caption.toArgb(), engine) }?.let { def to it } }.toMap() }

    val pictures: Map<ShapeDef, ImageBitmap> get() = look.value.orEmpty()

    fun start() { look.start() }

    fun stop() = look.stop()
}

object EditorCameraHost {
    fun take(state: EditorState, scope: CoroutineScope) {
        val context = Desk.context
        state.playing = false
        IosPick.camera { file, kind ->
            scope.launch {
                try {
                    when {
                        file != null -> state.addCaptured(context, Uri.fromFile(file), kind == 2)
                        kind == -2 -> android.widget.Toast.makeText(context, context.getString(R.string.camera_permission_blocked), android.widget.Toast.LENGTH_LONG).show()
                        kind != 0 -> android.widget.Toast.makeText(context, context.getString(R.string.mediatab_capture_failed), android.widget.Toast.LENGTH_LONG).show()
                    }
                } finally {
                    state.cameraOpen = false
                }
            }
        }
    }
}

object MediaReplace {
    fun pick(state: EditorState, scope: CoroutineScope, record: MediaDeclaration, video: Boolean) {
        val context = Desk.context
        val type = if (video) ActivityResultContracts.PickVisualMedia.VideoOnly else ActivityResultContracts.PickVisualMedia.SingleMimeType(record.type.substringBefore('/', "image") + "/*")
        ActivityResultContracts.PickVisualMedia().launch(PickVisualMediaRequest(type)) { uri ->
            if (uri != null) scope.launch { mediaDeclaration(context, uri)?.let { state.replaceMissing(context, sameNameMissing(state.scene, state.missingMedia, record.uri), it) } }
        }
    }
}
