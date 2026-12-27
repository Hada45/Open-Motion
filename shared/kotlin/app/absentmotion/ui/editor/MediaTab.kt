package app.absentmotion.ui.editor

import app.absentmotion.model.tracksTimeline
import app.absentmotion.editor.keepCopy
import android.Manifest
import android.content.Context
import android.net.Uri
import app.absentmotion.ai.withVideoMatte
import app.absentmotion.audio.audioDeclaration
import app.absentmotion.audio.gain
import app.absentmotion.audio.soundUri
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.addAudio
import app.absentmotion.editor.audioLayer
import app.absentmotion.editor.focused
import app.absentmotion.editor.isEditableGroup
import app.absentmotion.editor.withFocused
import app.absentmotion.editor.videoLayer
import app.absentmotion.editor.imageLayer
import app.absentmotion.media.GifError
import app.absentmotion.media.GifProblem
import app.absentmotion.media.gifVideo
import app.absentmotion.media.isGif
import app.absentmotion.model.Layer
import app.absentmotion.model.isKeyframed
import app.absentmotion.model.nestedTime
import app.absentmotion.model.withKeyframes
import app.absentmotion.platform.readAtMost
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import app.absentmotion.media.DeviceMedia
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.addImage
import app.absentmotion.editor.addVideo
import app.absentmotion.media.mediaDeclaration
import app.absentmotion.media.mediaThumbnail
import app.absentmotion.media.cachedMediaThumbnail
import app.absentmotion.ui.camera.CameraIcons
import app.absentmotion.ui.camera.CameraScreen
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Presence
import app.absentmotion.ui.theme.TilePress
import app.absentmotion.ui.theme.pressScale
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import app.absentmotion.ui.theme.animatedBackground
import app.absentmotion.ui.theme.animatedColor
import app.absentmotion.ui.theme.presence
import app.absentmotion.platform.BackHandler
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.Icon
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import app.absentmotion.ui.HoldName

internal suspend fun mediaTroubleOf(context: android.content.Context, uri: Uri): String? =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.absentmotion.platform.mediaTrouble(context, uri) }

internal suspend fun unsupportedPick(context: android.content.Context, uri: Uri) {
    android.widget.Toast.makeText(context, mediaTroubleOf(context, uri) ?: context.getString(R.string.library_err_unsupported_type), android.widget.Toast.LENGTH_LONG).show()
}

private suspend fun troubledPick(context: android.content.Context, uri: Uri) {
    mediaTroubleOf(context, uri)?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show() }
}

private suspend fun looksLikeGif(context: Context, uri: Uri): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    runCatching { context.contentResolver.openInputStream(uri)?.use { isGif(it.readAtMost(6)) } }.getOrNull() == true
}

private val PsdMimes = setOf("image/vnd.adobe.photoshop", "image/x-photoshop", "application/x-photoshop")

private suspend fun EditorState.importPsdFile(context: Context, uri: Uri) {
    val host = scene
    val start = host.frameStart(frame)
    val end = host.endTimeFor(frame, settings.defaultLayerDuration * 1000)
    fun say(text: String) = android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
    val working = android.widget.Toast.makeText(context, context.getString(R.string.psd_importing), android.widget.Toast.LENGTH_LONG).also { it.show() }
    val dir = store.mediaDir(projectId)
    var temp: java.io.File? = null
    val outcome = try {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val rawName = app.absentmotion.library.importFileName(context, uri)
            val title = rawName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.').ifBlank { "PSD" }
            val input = context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("unreadable")
            temp = input.use { app.absentmotion.compat.copyToTempPsd(it, dir) }
            kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
            val result = app.absentmotion.compat.readPsd(temp, title, dir, fps = host.fps, durationMs = (end - start).coerceAtLeast(1))
            if (kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == false) {
                result.files.forEach { it.delete() }
                throw kotlinx.coroutines.CancellationException()
            }
            title to result
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: app.absentmotion.compat.PsdError) {
        say(e.text.resolve(context))
        return
    } catch (_: OutOfMemoryError) {
        say(context.getString(R.string.crash_reason_memory))
        return
    } catch (e: Exception) {
        app.absentmotion.platform.Log.w("AMPsd", "cannot import $uri", e)
        say(context.getString(R.string.psd_err_damaged))
        return
    } finally {
        temp?.delete()
        working.cancel()
    }
    val (title, result) = outcome
    if (result.media.isEmpty()) {
        result.files.forEach { it.delete() }
        say(context.getString(R.string.psd_empty))
        return
    }
    val group = app.absentmotion.compat.psdLayerGroup(result, title, host, start, end)
    edit { it.add(group, result.media) }
    if (scene.layer(group.id) == null) {
        result.files.forEach { it.delete() }
        return
    }
    selectedId = group.id
    panel = EditorPanel.Tools
    addOpen = false
    val skipped = result.counts.filter { it.value > 0 && !it.key.imported }.map { context.getString(it.key.label, it.value.toString()) }
    if (skipped.isNotEmpty()) say(context.getString(R.string.psd_imported_summary, skipped.joinToString(", ")))
}

private suspend fun EditorState.importLottieFile(context: Context, uri: Uri) {
    val host = scene
    val start = host.frameStart(frame)
    fun say(text: String) = android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
    val working = android.widget.Toast.makeText(context, context.getString(R.string.lt_importing), android.widget.Toast.LENGTH_LONG).also { it.show() }
    val dir = store.mediaDir(projectId)
    val outcome = try {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val title = app.absentmotion.library.importFileName(context, uri).substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readAtMost(LottieMaxBytes + 1) } ?: throw java.io.IOException("unreadable")
            if (bytes.size > LottieMaxBytes) throw app.absentmotion.compat.LottieError(app.absentmotion.i18n.txt(R.string.lt_err_too_big))
            title to app.absentmotion.compat.readLottieBytes(bytes, title, dir)
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: app.absentmotion.compat.LottieError) {
        say(e.text.resolve(context))
        return
    } catch (e: Exception) {
        app.absentmotion.platform.Log.w("AMLottie", "cannot import $uri", e)
        say(context.getString(R.string.lt_err_damaged))
        return
    } finally {
        working.cancel()
    }
    val (title, result) = outcome
    val group = app.absentmotion.compat.lottieLayerGroup(result, title, host, start)
    edit { it.add(group, result.media) }
    if (scene.layer(group.id) == null) {
        result.files.forEach { it.delete() }
        return
    }
    selectedId = group.id
    panel = EditorPanel.Tools
    addOpen = false
    val skipped = result.counts.filter { it.value > 0 && !it.key.imported }.map { context.getString(it.key.label, it.value.toString()) }
    if (skipped.isNotEmpty()) say(context.getString(R.string.psd_imported_summary, skipped.joinToString(", ")))
}

private const val LottieMaxBytes = 64 shl 20

internal fun app.absentmotion.model.Layer.publicKind(): String = when {
    kind == "embedScene" -> "group"
    kind == "nullobj" -> "null"
    mediaFill?.video == true -> "video"
    mediaFill != null -> "image"
    else -> kind
}

internal fun app.absentmotion.model.Scene.frameSize(): Pair<Int, Int> {
    val fit = minOf(1f, 4096f / maxOf(width, height, 1))
    return maxOf(1, (width * fit).toInt()) to maxOf(1, (height * fit).toInt())
}

internal fun EditorState.toolProject(context: Context): app.absentmotion.tools.custom.ToolProject = object : app.absentmotion.tools.custom.ToolProject {
    override suspend fun frame(ms: Int?, out: java.io.File): Boolean {
        val s = scene
        val (w, h) = s.frameSize()
        return engine.stillPng(s, (ms ?: timeMs).coerceIn(0, maxOf(s.totalTime - 1, 0)), w, h, out)
    }

    override fun media(): List<app.absentmotion.tools.custom.ProjectMedia> = scene.let { s ->
        s.media.filter { it.uri.isNotEmpty() && listOf("video/", "image/", "audio/").any(it.type::startsWith) }.map { m ->
            val users = s.layers.filter { it.node["src"] == m.uri || it.mediaFill?.uri == m.uri }.map { it.id }
            app.absentmotion.tools.custom.ProjectMedia(Uri.parse(app.absentmotion.library.openableUri(m.uri)), m.title.ifEmpty { m.filename }, m.type, users)
        }
    }

    override fun info(): Map<String, Any?> = scene.let { s ->
        mapOf("id" to projectId, "name" to project.title, "width" to s.width, "height" to s.height, "fps" to s.fps, "durationMs" to s.totalTime, "timeMs" to timeMs)
    }

    override fun effect(id: String) = kotlinx.coroutines.runBlocking {
        withTimeoutOrNull(20_000) { engine.effects.first { it.definitions.isNotEmpty() } }?.let { it.find("absent.$id") ?: it.find(id) }
    }

    override fun layers(groups: Boolean): List<Map<String, Any?>> {
        var measured = 0
        fun list(s: app.absentmotion.model.Scene, now: Int, inside: String): List<Map<String, Any?>> = s.layers.take(500).flatMap { layer ->
            val at = layer.at(now, s.fps)
            val bounds = if (inside.isEmpty() && layer.activeAt(now) && measured++ < 64) runCatching { kotlinx.coroutines.runBlocking { engine.layerBounds(layer.id, now) } }.getOrNull() else null
            val gain = layer.element(app.absentmotion.audio.GainRef)
            val own = mapOf(
                "id" to inside + layer.id, "kind" to layer.publicKind(), "name" to layer.label, "text" to if (layer.kind == "text") layer.node.child("content")?.text else null,
                "startMs" to layer.startTime, "endMs" to layer.endTime, "x" to at.location[0], "y" to at.location[1], "rotation" to at.rotation,
                "scaleX" to at.scale[0], "scaleY" to at.scale.getOrElse(1) { at.scale[0] }, "opacity" to at.opacity, "locked" to layer.locked,
                "bounds" to bounds?.toList(), "volume" to if (layer.soundUri == null || gain?.isKeyframed == true) null else layer.gain,
            )
            val inner = if (groups && layer.isEditableGroup) layer.nested else null
            if (inner == null) listOf(own) else listOf(own) + list(inner, layer.nestedTime(now.toDouble(), s.fps).ms.toInt(), "$inside${layer.id}/")
        }
        return list(scene, timeMs, "").take(2000)
    }

    override suspend fun commit(adds: List<Pair<java.io.File, Long>>, keys: List<app.absentmotion.tools.custom.KeyChange>, changes: List<app.absentmotion.tools.custom.LayerChange>) = oneStep {
        val made = adds.mapNotNull { (file, atMs) ->
            val uri = Uri.fromFile(file)
            val ext = file.extension.lowercase()
            val image = ext in setOf("png", "jpg", "jpeg", "webp")
            val sound = ext in setOf("mp3", "wav", "ogg", "m4a", "flac", "opus")
            val media = when {
                image -> app.absentmotion.media.imageDeclaration(context, uri)
                sound -> app.absentmotion.audio.audioDeclaration(context, uri)
                else -> app.absentmotion.media.videoDeclaration(context, uri)
            } ?: return@mapNotNull null
            val kept = keepCopy(context, media, always = true).takeIf { store.inMediaFolder(it.uri) } ?: return@mapNotNull null
            val frame = scene.frameAt(atMs.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
            when {
                image -> scene.imageLayer(kept, frame, settings.defaultLayerDuration)
                sound -> scene.audioLayer(kept, frame)
                else -> scene.videoLayer(kept, frame)
            }?.let { it to kept }
        }
        if (made.isNotEmpty()) edit { s -> made.fold(s) { acc, (layer, media) -> acc.add(layer, listOf(media)) } }
        if (keys.isNotEmpty()) edit { s -> keys.fold(s) { acc, change -> acc.withToolKeys(change) } }
        if (changes.isNotEmpty()) edit { s -> changes.groupBy { it.path }.entries.fold(s) { acc, (path, list) -> acc.withToolChanges(path, list) } }
    }
}

private fun app.absentmotion.model.Scene.withToolChanges(path: List<Long>, changes: List<app.absentmotion.tools.custom.LayerChange>): app.absentmotion.model.Scene {
    val groups = path.dropLast(1)
    if (groups.indices.any { i -> focused(groups.take(i))?.layer(groups[i])?.locked != false }) return this
    val inner = focused(groups) ?: return this
    if (inner.layer(path.last())?.locked != false) return this
    return withFocused(groups, inner.update(path.last()) { layer -> changes.fold(layer) { l, c -> c.change(l) } })
}

private fun app.absentmotion.model.Scene.withToolKeys(change: app.absentmotion.tools.custom.KeyChange): app.absentmotion.model.Scene {
    val layer = layer(change.layerId)?.takeIf { !it.locked } ?: return this
    val length = (layer.endTime - layer.startTime).coerceAtLeast(1).toFloat()
    val ref = app.absentmotion.model.PropRef(app.absentmotion.model.PropRef.Kind.Transform, change.property)
    val z = layer.location.getOrElse(2) { 0f }
    val keys = change.keys.map { (ms, v) ->
        val value = when (change.property) {
            "location" -> floatArrayOf(v[0], v[1], z)
            "rotation" -> floatArrayOf(-v[0])
            "opacity" -> floatArrayOf(v[0].coerceIn(0f, 1f))
            else -> v
        }
        app.absentmotion.model.Keyframe(((ms.coerceIn(layer.startTime, layer.endTime) - layer.startTime) / length), app.absentmotion.model.formatFloats(value))
    }.distinctBy { it.t }
    return update(change.layerId) { it.withElement(ref, (it.element(ref) ?: app.absentmotion.model.XmlNode(change.property)).withKeyframes(keys)) }
}

internal suspend fun EditorState.addToolResult(context: Context, uri: Uri) {
    if (uri.scheme != "file") return addPicked(context, uri)
    val ext = uri.lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase()
    val audio = ext in setOf("m4a", "mp3", "wav", "aac", "ogg", "opus", "flac")
    val image = ext in setOf("jpg", "jpeg", "png", "webp")
    if (ext == "gif" && looksLikeGif(context, uri) && addGif(context, uri)) return
    val media = when {
        audio -> audioDeclaration(context, uri)?.takeIf { it.duration > 0 }
        image || ext == "gif" -> app.absentmotion.media.imageDeclaration(context, uri)
        else -> app.absentmotion.media.videoDeclaration(context, uri)
    } ?: return unsupportedPick(context, uri)
    val kept = keepCopy(context, media, always = true).takeIf { store.inMediaFolder(it.uri) } ?: return
    when {
        audio -> addAudio(kept)
        image || ext == "gif" -> addImage(kept)
        else -> { addVideo(kept); troubledPick(context, uri) }
    }
}

object StartMedia {
    @Volatile var uri: Uri? = null
}

internal suspend fun EditorState.addPicked(context: Context, uri: Uri, video: Boolean? = null, svg: Boolean = false, alwaysCopy: Boolean = false, mime: String? = null, cut: IntRange? = null) {
    try {
        val name = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.absentmotion.library.importFileName(context, uri) }
        val reported = mime ?: runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
        val known = mime ?: app.absentmotion.library.MediaFiles.mime(name)?.takeIf { listOf("image/", "video/", "audio/").none(reported::startsWith) }
        val type = known ?: reported
        when {
            svg || type == "image/svg+xml" || name.endsWith(".svg", ignoreCase = true) -> importSvgFile(context, uri)
            type in PsdMimes || name.endsWith(".psd", ignoreCase = true) || name.endsWith(".psb", ignoreCase = true) -> importPsdFile(context, uri)
            type == "application/json" || name.endsWith(".json", ignoreCase = true) || name.endsWith(".lottie", ignoreCase = true) -> importLottieFile(context, uri)
            video == null && (type.startsWith("audio/") || type == "application/ogg" || type == "application/x-flac") -> {
                val media = audioDeclaration(context, uri, known) ?: return unsupportedPick(context, uri)
                val kept = keepPickedCopy(context, media, alwaysCopy) ?: return
                if (kept.duration > 0) addAudio(kept) else unsupportedPick(context, uri)
            }
            video != true && !type.startsWith("video/") && looksLikeGif(context, uri) && addGif(context, uri, alwaysCopy) -> Unit
            else -> {
                val media = mediaDeclaration(context, uri, known) ?: return unsupportedPick(context, uri)
                val kept = keepPickedCopy(context, media, alwaysCopy) ?: return
                if (kept.type.startsWith("video/")) { addVideo(kept, cut); troubledPick(context, uri) } else addImage(kept)
            }
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: OutOfMemoryError) {
        unsupportedPick(context, uri)
    } catch (e: Exception) {
        app.absentmotion.platform.Log.w("AMMedia", "cannot add $uri", e)
        unsupportedPick(context, uri)
    }
}

private suspend fun EditorState.addGif(context: Context, uri: Uri, alwaysCopy: Boolean = false): Boolean {
    val preparing = android.widget.Toast.makeText(context, context.getString(R.string.import_gif_converting), android.widget.Toast.LENGTH_SHORT).also { it.show() }
    fun fail(message: Int): Boolean {
        preparing.cancel()
        android.widget.Toast.makeText(context, context.getString(message), android.widget.Toast.LENGTH_LONG).show()
        return true
    }
    val gif = try {
        kotlinx.coroutines.coroutineScope {
            val reminder = launch { while (true) { kotlinx.coroutines.delay(4_000); preparing.show() } }
            try { gifVideo(context, uri) } finally { reminder.cancel() }
        }
    } catch (e: GifError) {
        return fail(if (e.problem == GifProblem.TooLarge) R.string.import_gif_too_large else R.string.import_gif_damaged)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: OutOfMemoryError) {
        return fail(R.string.import_gif_too_large)
    } catch (_: Exception) {
        return fail(R.string.import_gif_failed)
    } catch (_: LinkageError) {
        return fail(R.string.import_gif_failed)
    }
    if (gif == null) { preparing.cancel(); return false }
    val media = keepPickedCopy(context, gif.media, alwaysCopy)
    val matte = gif.matte?.let { keepPickedCopy(context, it, alwaysCopy) }
    if (alwaysCopy || media?.uri != gif.media.uri) gif.files.firstOrNull()?.delete()
    if (alwaysCopy || matte != null && matte.uri != gif.matte.uri) gif.files.getOrNull(1)?.delete()
    if (media == null || gif.matte != null && matte == null) { preparing.cancel(); return true }
    val placed = scene.videoLayer(media, frame) ?: return fail(R.string.import_gif_failed)
    val length = maxOf(media.duration / 1000, settings.defaultLayerDuration * 1000L).toInt()
    val layer = placed.copy(node = placed.node.with("loop", "true").with("endTime", "${scene.endTimeFor(frame, length)}"))
    val groupId = Layer.newId()
    edit { current ->
        val added = current.add(layer, listOf(media))
        matte?.let { added.withVideoMatte(layer, it, gif.width, gif.height, Layer.newId(), groupId)?.update(groupId) { g -> g.copy(node = g.node.with("label", media.title)) } } ?: added
    }
    selectedId = if (matte != null && scene.layer(groupId) != null) groupId else layer.id
    panel = EditorPanel.Tools
    addOpen = false
    return true
}

private object MediaSpot {
    var album: String? = null
    var index = 0
    var offset = 0
}

@Composable
internal fun MediaTab(state: EditorState, modifier: Modifier, library: AddLibrary) {
    val context = LocalContext.current
    val scope = LocalEditorScope.current
    val prefs = remember { context.getSharedPreferences("media", android.content.Context.MODE_PRIVATE) }
    var album by remember { mutableStateOf(MediaSpot.album ?: prefs.getString("album", null)) }
    LaunchedEffect(album) { prefs.edit().putString("album", album).apply() }
    var albumsOpen by remember { mutableStateOf(false) }
    val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState(MediaSpot.index, MediaSpot.offset)
    DisposableEffect(Unit) { onDispose { MediaSpot.album = album; MediaSpot.index = grid.firstVisibleItemIndex; MediaSpot.offset = grid.firstVisibleItemScrollOffset } }
    var search by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val picks = library.picks
    DisposableEffect(Unit) { onDispose { picks.clear() } }
    BackHandler(picks.isNotEmpty()) { picks.clear() }
    BackHandler(searching) { focus.clearFocus(); searching = false }
    val query = debounced(search)
    val media = library.media
    LaunchedEffect(media) { if (album != null && media.isNotEmpty() && media.none { it.albumId == album }) album = null }
    val activity = androidx.activity.compose.LocalActivity.current
    val partial = android.os.Build.VERSION.SDK_INT >= 34
    val wanted = remember {
        if (android.os.Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else listOfNotNull(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE.takeIf { android.os.Build.VERSION.SDK_INT < 29 })
    }
    fun granted(name: String) = context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
    fun fullAccess() = wanted.all(::granted)
    fun someAccess() = partial && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    var full by remember { mutableStateOf(fullAccess()) }
    var some by remember { mutableStateOf(someAccess()) }
    var answers by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { full = fullAccess(); some = someAccess() }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        full = fullAccess()
        some = someAccess()
        if (!full && !some) prefs.edit().putBoolean("mediaRefused", true).apply()
        answers++
        library.mediaRevision++
        state.engine.refreshMedia()
    }
    val request = (wanted + listOfNotNull(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED.takeIf { partial })).toTypedArray()
    val blocked = remember(answers, full, some) { !full && !some && prefs.getBoolean("mediaRefused", false) && wanted.none { activity?.shouldShowRequestPermissionRationale(it) == true } }
    fun ask() {
        if (blocked) context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        else permission.launch(request)
    }
    LaunchedEffect(Unit) {
        library.mediaRevision++
        if (!prefs.getBoolean("asked", false) && !full && !some) {
            prefs.edit().putBoolean("asked", true).apply()
            permission.launch(request)
        }
    }
    val viewAll = stringResource(R.string.view_all)
    val allLabel = stringResource(R.string.mediatab_all)
    val shown = remember(media, album, query) { media.filter { (album == null || it.albumId == album) && matchesSearch(query, it.name, it.album) } }
    Box(modifier.clipToBounds()) {
        val tall = LocalSideLibrary.current
        val cell = if (tall) Modifier.fillMaxWidth().height(96.dp) else Modifier.width(97.dp)
        val access: androidx.compose.foundation.lazy.grid.LazyGridScope.() -> Unit = {
            if (!full) item(key = "access", span = { GridItemSpan(maxLineSpan) }) {
                AccessNotice((if (tall) Modifier.fillMaxWidth().height(120.dp) else Modifier.width(168.dp).fillMaxHeight()).padding(6.dp), blocked, ::ask,
                    body = if (some) R.string.media_permission_partial else R.string.media_permission_body,
                    allow = if (some) R.string.media_permission_more else R.string.sounds_permission_allow)
            }
        }
        val cells: androidx.compose.foundation.lazy.grid.LazyGridScope.() -> Unit = {
            item(key = "albums") {
                Column(cell.padding(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    val press = remember { MutableInteractionSource() }
                    Box(Modifier.fillMaxWidth().weight(1f).pressScale(press, TilePress).background(Am.Well).semantics { contentDescription = viewAll }.clickable(press, LocalIndication.current) {
                        MediaPicks.openVisual()
                    }, Alignment.Center) { MediaGridIcon(Modifier.size(24.dp)); HoldName(viewAll) }
                    Box(Modifier.fillMaxWidth().weight(1f).background(Am.Well).clickable { albumsOpen = true }, Alignment.Center) {
                        Text(media.firstOrNull { it.albumId == album }?.album ?: allLabel, color = Am.OnDark, fontSize = 16.sp, maxLines = 1)
                        MediaAlbumArrow(Modifier.align(Alignment.TopEnd).padding(3.dp).size(6.dp))
                        val cell = remember { CellDrop() }
                        Presence(albumsOpen) {
                            Popup(cell, onDismissRequest = { albumsOpen = false }, properties = PopupProperties(focusable = true)) {
                                Column(Modifier.presence(scaleFrom = 0.85f, origin = cell.origin).width(220.dp).heightIn(max = 300.dp).background(Am.Field).verticalScroll(rememberScrollState())) {
                                    val albums = listOf(null to allLabel) + media.distinctBy { it.albumId }.map { it.albumId to it.album }
                                    albums.forEach { (id, name) ->
                                        Box(Modifier.fillMaxWidth().height(44.dp).clickable { album = id; albumsOpen = false }.padding(horizontal = 16.dp), Alignment.CenterStart) {
                                            Text(name, color = Am.OnDark, fontSize = 15.sp, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item(key = "camera") {
                Column(cell.padding(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (app.absentmotion.platform.PlatformFeatures.camera) MediaSquare(CameraIcons.Camera, stringResource(R.string.camera), false) { state.playing = false; state.cameraOpen = true }
                    MediaSquare(TextIcons.Search, stringResource(R.string.search_hint), searching || search.isNotEmpty()) { searching = true }
                }
            }
            item(key = "files") {
                Column(cell.padding(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    MediaSquare(TextIcons.Import, stringResource(R.string.sounds_from_files), false) { MediaPicks.openFiles() }
                    if (app.absentmotion.platform.PlatformFeatures.linkFolders) MediaSquare(app.absentmotion.ui.home.HomeIcons.Folder, app.absentmotion.platform.linkFolderLabel(), false) { app.absentmotion.platform.linkMediaFolder() }
                }
            }
            item(key = "paste") {
                Column(cell.padding(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    MediaSquare(ChromeIcons.Paste, stringResource(R.string.downloader_paste), false) { MediaPicks.paste(state.projectId) }
                    MediaSquare(TextIcons.ViewAll, stringResource(R.string.media_browse), false) { if (full || some) { state.playing = false; state.mediaBrowserOpen = true } else ask() }
                }
            }
            if (shown.isEmpty()) access()
            if (shown.isEmpty() && query.isNotBlank()) item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
                NoMatches(query, R.string.search_no_photos_or_videos, if (tall) Modifier.fillMaxWidth().height(96.dp) else Modifier.width(200.dp).fillMaxHeight())
            }
            items(shown, key = { it.uri.toString() }) { file ->
                val order = picks.indexOfFirst { it.uri == file.uri } + 1
                MediaTile(file, order, library, if (tall) Modifier.fillMaxWidth() else Modifier.fillMaxHeight(), !state.addingMedia, state.settings.vibration,
                    onLongClick = { if (picks.none { it.uri == file.uri }) picks += file }) {
                    when {
                        picks.isEmpty() -> state.addDeviceMedia(context, scope, listOf(file))
                        !picks.removeAll { it.uri == file.uri } -> picks += file
                    }
                }
            }
            if (shown.isNotEmpty()) access()
        }
        if (tall) androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Adaptive(96.dp), Modifier.fillMaxSize(), grid, content = cells)
        else LazyHorizontalGrid(AtLeastTwo(96.dp), Modifier.fillMaxSize(), grid, horizontalArrangement = Arrangement.spacedBy(0.dp), content = cells)
        Presence(searching) {
            Box(Modifier.align(Alignment.TopCenter).presence(slide = -1f).fillMaxWidth().background(Am.Panel).padding(6.dp)) {
                SearchField(search, { search = it }, Modifier.fillMaxWidth().height(36.dp), hint = stringResource(R.string.mediatab_search_hint), autoFocus = true,
                    onClose = { focus.clearFocus(); searching = false })
            }
        }
    }
}

@Composable
internal fun MediaTile(file: DeviceMedia, order: Int, library: AddLibrary, modifier: Modifier, enabled: Boolean, vibration: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val context = LocalContext.current
    val bitmap by produceState<android.graphics.Bitmap?>(cachedMediaThumbnail(file.uri), file.uri, file.modified, library.mediaRevision) { value = mediaThumbnail(context, file.uri, file.video) }
    val press = remember { MutableInteractionSource() }
    Box(modifier.aspectRatio(1f).pressScale(press, TilePress).background(Color.Black)
        .semantics { contentDescription = file.name; if (order > 0) selected = true }
        .combinedClickable(press, LocalIndication.current, enabled = enabled, hapticFeedbackEnabled = vibration, onLongClick = onLongClick, onClick = onClick)) {
        bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (file.svg && bitmap == null) Text(file.name, Modifier.align(Alignment.Center).padding(6.dp), color = Am.OnDarkDim, fontSize = 11.sp, maxLines = 3,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (file.video) {
            MediaPlayIcon(Modifier.align(Alignment.BottomStart).padding(5.dp).size(12.dp))
            val seconds = file.durationMs / 1000
            Text("${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}",
                Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color(0x66000000)), color = Color.White, fontSize = 10.sp)
        }
        if (order > 0) {
            Box(Modifier.matchParentSize().border(2.dp, Am.Accent))
            Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(22.dp).background(Am.Accent, CircleShape), Alignment.Center) {
                Text("$order", color = Am.OnAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

internal fun EditorState.addDeviceMedia(context: Context, scope: kotlinx.coroutines.CoroutineScope, files: List<DeviceMedia>, cuts: Map<Uri, IntRange> = emptyMap()) {
    scope.launch {
        addEach(files) { file -> addPicked(context, file.uri, video = file.video, svg = file.svg, alwaysCopy = store.inMediaFolder(file.uri.toString()), cut = cuts[file.uri]) }
    }
}

@Composable
internal fun BoxScope.MediaPickBar(state: EditorState, library: AddLibrary) {
    val context = LocalContext.current
    val scope = LocalEditorScope.current
    val picks = library.picks
    val count = remember { intArrayOf(0) }.also { if (picks.isNotEmpty()) it[0] = picks.size }[0]
    Presence(picks.isNotEmpty()) {
        Row(Modifier.matchParentSize().presence().background(Am.Button).pointerInput(Unit) {}.padding(horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clickable { picks.clear() }, Alignment.Center) {
                Icon(ChromeIcons.CloseThick, stringResource(R.string.structure_cancel_selection), Modifier.size(18.dp), tint = Am.OnDark)
            }
            Box(Modifier.height(36.dp).background(Am.Accent, CircleShape).clickable(enabled = !state.addingMedia) { state.addDeviceMedia(context, scope, picks.toList()); picks.clear() }
                .padding(horizontal = 20.dp), Alignment.Center) {
                Text(stringResource(R.string.mediatab_add_picked, count), color = Am.OnAccent, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

internal class CellDrop : PopupPositionProvider {
    var origin by mutableStateOf(TransformOrigin(0f, 0f))
        private set

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val rtl = layoutDirection == LayoutDirection.Rtl
        val up = anchorBounds.top + popupContentSize.height > windowSize.height
        origin = TransformOrigin(if (rtl) 1f else 0f, if (up) 1f else 0f)
        return IntOffset(
            (if (rtl) anchorBounds.right - popupContentSize.width else anchorBounds.left).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            if (up) (anchorBounds.bottom - popupContentSize.height).coerceAtLeast(0) else anchorBounds.top,
        )
    }
}

@Composable
private fun ColumnScope.MediaSquare(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    val tint = animatedColor(if (active) Am.Accent else Am.OnDark)
    val press = remember { MutableInteractionSource() }
    Column(
        Modifier.fillMaxWidth().weight(1f).pressScale(press, TilePress).animatedBackground(if (active) Am.Accent.copy(alpha = 0.16f) else Am.Well)
            .clickable(press, LocalIndication.current, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = tint)
        Text(label, Modifier.padding(horizontal = 4.dp), color = tint, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(8.sp, 11.sp), lineHeight = 1.18.em, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
internal fun EditorCamera(state: EditorState, scope: kotlinx.coroutines.CoroutineScope) {
    val context = LocalContext.current
    CameraScreen(state.scene.width.toFloat() / state.scene.height, onClose = { state.cameraOpen = false }) { uri, video ->
        scope.launch {
            try {
                state.addCaptured(context, uri, video)
            } finally {
                state.cameraOpen = false
            }
        }
    }
}

internal suspend fun EditorState.addCaptured(context: Context, uri: Uri, video: Boolean) {
    val media = mediaDeclaration(context, uri)?.let { keepCopy(context, it) }
    when {
        media == null -> android.widget.Toast.makeText(context, context.getString(R.string.mediatab_capture_failed), android.widget.Toast.LENGTH_LONG).show()
        app.absentmotion.editor.inCache(context, media.uri) -> Unit
        video -> addVideo(media)
        else -> addImage(media)
    }
}
