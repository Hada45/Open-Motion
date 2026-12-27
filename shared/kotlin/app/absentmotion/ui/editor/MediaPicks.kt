package app.absentmotion.ui.editor

import android.content.Intent
import app.absentmotion.globalState
import android.widget.Toast
import androidx.compose.runtime.mutableStateListOf
import app.absentmotion.R
import app.absentmotion.audio.TextBlips
import app.absentmotion.audio.audioDeclaration
import app.absentmotion.model.formatFloats
import app.absentmotion.model.effects
import app.absentmotion.model.withEffect
import app.absentmotion.model.withEffectProperty
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.addAudio
import app.absentmotion.editor.inARow
import app.absentmotion.model.tracksTimeline
import app.absentmotion.editor.keepCopy
import app.absentmotion.editor.copyLater
import app.absentmotion.i18n.AppText
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.platform.Context
import app.absentmotion.platform.Uri

internal object MediaPicks {
    val FileTypes = arrayOf("image/*", "video/*", "audio/*", "application/mxf", "image/vnd.adobe.photoshop", "image/x-photoshop", "application/json", "application/zip", "application/octet-stream")
    private const val FRESH_MS = 120_000L

    private var owner: Any? = null
    private var launchVisual: () -> Unit = {}
    private var launchFiles: () -> Unit = {}
    private var launchSounds: () -> Unit = {}
    private var currentProject: () -> String? = { null }
    private var target: String? = null

    fun install(owner: Any, visual: () -> Unit, files: () -> Unit, sounds: () -> Unit, project: () -> String?) {
        this.owner = owner
        launchVisual = visual
        launchFiles = files
        launchSounds = sounds
        currentProject = project
    }

    fun release(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        launchVisual = {}
        launchFiles = {}
        launchSounds = {}
        currentProject = { null }
    }

    fun openVisual() { target = currentProject(); launchVisual() }

    fun openFiles() { target = currentProject(); launchFiles() }

    fun openSounds() { target = currentProject(); launchSounds() }

    fun forgetTarget() { target = null }

    private val pictures = globalState { mutableStateListOf<Pair<Uri, Long>>() }
    private val sounds = globalState { mutableStateListOf<Pair<Uri, Long>>() }
    private val shared = globalState { mutableStateListOf<SharedPicks>() }

    private class SharedPicks(val project: String, val media: List<Pair<Uri, String>>)

    private class Drop(val project: String, val incoming: Incoming, val frame: Int?, val layer: Boolean, val slot: Int?, val at: Long = System.currentTimeMillis())

    private val pastes = globalState { mutableStateListOf<Pair<String, Long>>() }
    private val drops = globalState { mutableStateListOf<Drop>() }

    val waiting: Int get() = pictures.size + sounds.size + shared.size + pastes.size + drops.size

    fun waitingFor(projectId: String): Int {
        val picked = pictures.size + sounds.size
        val own = if (target == null || target == projectId) picked else 0
        return own + shared.count { it.project == projectId } + pastes.count { it.first == projectId } + drops.count { it.project == projectId }
    }

    fun paste(project: String) { pastes += project to System.currentTimeMillis() }

    fun drop(project: String, incoming: Incoming, frame: Int?, layer: Boolean, slot: Int? = null) { drops += Drop(project, incoming, frame, layer, slot) }

    var slot: Int? = null

    fun addPictures(uris: List<Uri>) { pictures += uris.map { it to System.currentTimeMillis() } }

    fun addSounds(uris: List<Uri>) { sounds += uris.map { it to System.currentTimeMillis() } }

    fun addShared(project: String, media: List<Pair<Uri, String>>) {
        shared += SharedPicks(project, media)
    }

    suspend fun deliver(state: EditorState, context: Context) {
        val now = System.currentTimeMillis()
        val match = target == null || target == state.projectId
        val pickedPictures = if (match) take(pictures, now) else emptyList()
        val pickedSounds = if (match) take(sounds, now) else emptyList()
        val pickedSlot = if (match) slot.also { slot = null } else null
        if (match) {
            if (pickedPictures.size + pickedSounds.size > 0) state.landNext(pickedSlot, pickedPictures.size + pickedSounds.size)
            if (pickedPictures.isNotEmpty()) state.addPictures(context, pickedPictures)
            if (pickedSounds.isNotEmpty()) state.addSounds(context, pickedSounds)
        }
        val ownShared = shared.filter { it.project == state.projectId }.also { shared.removeAll(it) }
        for (pick in ownShared) {
            state.addingMedia = true
            try {
                for ((uri, mime) in pick.media) state.addPicked(context, uri, alwaysCopy = true, mime = mime)
            } finally { state.addingMedia = false }
        }
        pastes.removeAll { now - it.second > FRESH_MS }
        val pasted = pastes.filter { it.first == state.projectId }.also { pastes.removeAll(it) }.size
        repeat(pasted) { state.pasteClipboard(context) }
        drops.removeAll { now - it.at > FRESH_MS }
        val ownDrops = drops.filter { it.project == state.projectId }.also { drops.removeAll(it) }
        for (drop in ownDrops) {
            if (drop.layer) state.landNext(drop.slot, drop.incoming.files.size + drop.incoming.links.size + (if (drop.incoming.picture != null) 1 else 0))
            state.receive(context, drop.incoming, drop.frame, drop.layer)
        }
    }

    private fun take(list: MutableList<Pair<Uri, Long>>, now: Long): List<Uri> =
        list.toList().also { list.clear() }.filter { now - it.second <= FRESH_MS }.map { it.first }
}

internal suspend fun EditorState.addPictures(context: Context, uris: List<Uri>) {
    keepAccess(context, uris)
    addEach(uris) { addPicked(context, it) }
}

internal suspend fun <T> EditorState.addEach(items: List<T>, add: suspend (T) -> Unit) {
    val fresh = ArrayList<Long>()
    addingMedia = true
    try {
        for (item in items) {
            val before = scene.layers.mapTo(HashSet()) { it.id }
            add(item)
            scene.layers.mapNotNullTo(fresh) { layer -> layer.id.takeIf { it !in before } }
        }
    } finally { addingMedia = false }
    if (items.size > 1 && project.tracksTimeline) edit { it.inARow(fresh) }
}

internal suspend fun EditorState.addSounds(context: Context, uris: List<Uri>) {
    keepAccess(context, uris)
    addingMedia = true
    try {
        for (uri in uris) {
            val declared = audioDeclaration(context, uri)
            val media = if (declared == null) null else keepCopy(context, declared)
            if (media != null && app.absentmotion.editor.inCache(context, media.uri)) continue
            if (media == null || media.duration <= 0) Toast.makeText(context, mediaTroubleOf(context, uri) ?: AppText.get(R.string.library_err_unsupported_type), Toast.LENGTH_LONG).show()
            else addAudio(media)
        }
    } finally { addingMedia = false }
}

internal suspend fun EditorState.keepPickedCopy(context: Context, media: MediaDeclaration, alwaysCopy: Boolean): MediaDeclaration? =
    if (!alwaysCopy && copyLater(context, media)) media else keepCopy(context, media, always = alwaysCopy).takeIf { (!alwaysCopy || store.inMediaFolder(it.uri)) && !app.absentmotion.editor.inCache(context, it.uri) }

internal suspend fun EditorState.pickBlipSound(context: Context, uri: Uri, layerId: Long, effect: Int) {
    keepAccess(context, listOf(uri))
    val media = audioDeclaration(context, uri)?.let { keepCopy(context, it) }?.takeIf { it.duration > 0 }
    if (media != null && app.absentmotion.editor.inCache(context, media.uri)) return
    if (media == null) {
        Toast.makeText(context, mediaTroubleOf(context, uri) ?: AppText.get(R.string.library_err_unsupported_type), Toast.LENGTH_LONG).show()
        return
    }
    if (scene.layer(layerId)?.effects?.getOrNull(effect)?.get("id") != "absent.textblips") return
    edit { scene ->
        scene.withMedia(media).update(layerId, sampleMs) { layer ->
            layer.withEffect(effect) { it.with("src", media.uri).withEffectProperty("voice", "float", formatFloats(floatArrayOf(TextBlips.CUSTOM.toFloat())), layer.t, layer.snap) }
        }
    }
}

private fun EditorState.keepAccess(context: Context, uris: List<Uri>) {
    if (!settings.keepMediaCopies) uris.forEach { runCatching { context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
}
