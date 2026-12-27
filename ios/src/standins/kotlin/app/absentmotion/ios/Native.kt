package app.absentmotion.ios

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.io.File
import kotlinx.coroutines.launch

interface IosNative {
    fun pickMedia(kind: Int, limit: Int, inbox: String, done: (List<String>) -> Unit)
    fun pickFiles(types: List<String>, multiple: Boolean, inbox: String, done: (List<String>) -> Unit)
    fun pickFolder(done: (String?) -> Unit)
    fun camera(inbox: String, done: (String?, Int) -> Unit)
    fun pickMusic(inbox: String, done: (List<String>) -> Unit)
    fun micAccess(): Int
    fun askMic(done: () -> Unit)
    fun recordStart(path: String): Boolean
    fun recordPeak(): Float
    fun recordPause(on: Boolean)
    fun recordStop()
    fun openBookmark(bookmark: String): List<String>
    fun closeBookmark(path: String)
    fun photosAccess(): Int
    fun askPhotos(done: (Int) -> Unit)
    fun morePhotos(done: () -> Unit)
    fun galleryList(): List<String>
    fun galleryThumb(id: String, side: Int, path: String): Boolean
    fun galleryFile(id: String, dir: String): String?
    fun share(paths: List<String>)
    fun saveToPhotos(path: String, done: (String?) -> Unit)
    fun openSettings()
    fun exportStarted()
    fun exportGpuPaused(): Boolean
    fun speechVoices(): List<String>
    fun speak(text: String, voice: String, rate: Float, pitch: Float)
    fun speechToFile(text: String, voice: String, rate: Float, pitch: Float, path: String, done: (Boolean) -> Unit)
    fun stopSpeaking()
    fun qrCodes(path: String): List<String>
    fun aesGcm(seal: Boolean, key: platform.Foundation.NSData, nonce: platform.Foundation.NSData, extra: platform.Foundation.NSData, body: platform.Foundation.NSData): platform.Foundation.NSData?
    fun opensVideo(codec: Int): Boolean
    fun textHeight(font: String, index: Int, weight: Int, text: String, size: Float, wrap: Int): Float
}

object IosPick {
    private val native: IosNative? get() = IosHost.native

    private fun inbox(): File = File(IosOs.cacheDir, "picked/" + java.util.UUID.randomUUID()).also { it.mkdirs() }

    private fun deliver(done: (List<Uri>) -> Unit): (List<String>) -> Unit = { paths -> Main.post { app.absentmotion.ui.tutorial.Tutorial.pickerClosed(paths.isNotEmpty()); done(paths.map { Uri.fromFile(File(it)) }) } }

    fun media(kind: Int, multiple: Boolean, done: (List<Uri>) -> Unit) = media(kind, if (multiple) 0 else 1, done)

    fun media(kind: Int, limit: Int, done: (List<Uri>) -> Unit) {
        native?.pickMedia(kind, limit, inbox().path, deliver(done)) ?: done(emptyList())
    }

    fun music(done: (List<Uri>) -> Unit) {
        native?.pickMusic(inbox().path, deliver(done)) ?: done(emptyList())
    }

    fun camera(done: (File?, Int) -> Unit) {
        native?.camera(inbox().path) { path, kind -> Main.post { done(path?.let(::File), kind) } } ?: done(null, -1)
    }

    fun files(types: List<String>, multiple: Boolean, done: (List<Uri>) -> Unit) {
        native?.pickFiles(types, multiple, inbox().path, deliver(done)) ?: done(emptyList())
    }

    fun forgetOld() {
        val stale = System.currentTimeMillis() - 24 * 3_600_000L
        (listOf("picked", "gallery", "opened").map { File(IosOs.cacheDir, it) } + app.absentmotion.platform.mediaInbox(android.content.Desk.context))
            .forEach { folder -> folder.listFiles()?.filter { it.lastModified() < stale }?.forEach { it.deleteRecursively() } }
    }
}

object IosGalleryAccess {
    const val Full = 3
    const val Limited = 2

    fun level(): Int = IosHost.native?.photosAccess() ?: 0

    fun granted(permission: String): Boolean = when (permission) {
        android.Manifest.permission.READ_MEDIA_IMAGES, android.Manifest.permission.READ_MEDIA_VIDEO, android.Manifest.permission.READ_EXTERNAL_STORAGE -> level() == Full
        android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED -> level() >= Limited
        android.Manifest.permission.RECORD_AUDIO -> IosHost.native?.micAccess() == 2
        android.Manifest.permission.READ_MEDIA_AUDIO -> true
        else -> false
    }

    fun ask(permissions: Array<String>, done: (Map<String, Boolean>) -> Unit) {
        val photos = permissions.any { it.startsWith("android.permission.READ_MEDIA_") || it == android.Manifest.permission.READ_EXTERNAL_STORAGE }
        val answer = { done(permissions.associateWith(::granted)) }
        val native = IosHost.native
        if (native == null) { answer(); return }
        val askPhotosNext = {
            when {
                !photos -> Main.post(answer)
                level() == Limited -> native.morePhotos { Main.post(answer) }
                else -> native.askPhotos { Main.post(answer) }
            }
        }
        if (android.Manifest.permission.RECORD_AUDIO in permissions) native.askMic { askPhotosNext() }
        else askPhotosNext()
    }
}

private data class SoundFacts(val duration: Long, val title: String, val artist: String, val album: String)

private fun soundFacts(file: File): SoundFacts {
    val reader = android.media.MediaMetadataRetriever()
    return try {
        reader.setDataSource(file.path)
        fun text(key: Int) = reader.extractMetadata(key).orEmpty().trim()
        SoundFacts(text(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION).toLongOrNull() ?: 0, text(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE), text(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST), text(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM))
    } catch (_: Exception) { SoundFacts(0, "", "", "") } finally { runCatching { reader.release() } }
}

object IosFolders {
    private val prefs get() = android.content.Desk.context.getSharedPreferences("folders", 0)
    private val open = LinkedHashMap<String, String>()
    private val visual = app.absentmotion.library.MediaFiles.galleryVideos + setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "svg")
    private val sounds = app.absentmotion.library.MediaFiles.sounds.keys
    private val facts = HashMap<String, SoundFacts>()
    private val videos = app.absentmotion.library.MediaFiles.galleryVideos

    private fun bookmarks(): Set<String> = prefs.getStringSet("bookmarks", emptySet()).orEmpty()

    var changes by app.absentmotion.globalState { androidx.compose.runtime.mutableIntStateOf(0) }
        private set

    private fun changed() {
        changes++
        app.absentmotion.media.MediaLibrarySource.revision.value++
    }

    fun start() {
        val native = IosHost.native ?: return
        app.absentmotion.media.MediaLibrarySource.linkedMedia = { listVisual() }
        val saved = bookmarks()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            val opened = saved.mapNotNull { b -> native.openBookmark(b).takeIf { it.isNotEmpty() }?.let { b to it } }
            synchronized(open) { opened.forEach { (b, found) -> open[found.getOrElse(1) { b }] = found[0] } }
            val stale = opened.filter { it.second.size > 1 }
            if (stale.isNotEmpty()) prefs.edit().putStringSet("bookmarks", bookmarks() - stale.map { it.first }.toSet() + stale.map { it.second[1] }).apply()
            if (opened.isNotEmpty()) Main.post { changed() }
        }
    }

    fun link() {
        IosHost.native?.pickFolder { bookmark ->
            val path = bookmark?.let { IosHost.native?.openBookmark(it)?.firstOrNull() } ?: return@pickFolder
            synchronized(open) { open[bookmark] = path }
            prefs.edit().putStringSet("bookmarks", bookmarks() + bookmark).apply()
            Main.post { changed() }
        }
    }

    fun folders(): List<String> = synchronized(open) { open.values.toList() }

    fun unlink(path: String) {
        val gone = synchronized(open) { open.filterValues { it == path }.keys.toList().onEach { open.remove(it) } }
        prefs.edit().putStringSet("bookmarks", bookmarks() - gone.toSet()).apply()
        if (gone.isNotEmpty()) IosHost.native?.closeBookmark(path)
        changed()
    }

    fun folderOf(uri: Uri): String? = uri.takeIf { it.scheme == "file" }?.path?.let { path -> folders().firstOrNull { path.startsWith("$it/") } }

    private fun files(folder: String, kinds: Set<String>) = File(folder).walkTopDown().maxDepth(4).filter { it.isFile && it.extension.lowercase() in kinds }

    fun listSounds(): List<app.absentmotion.audio.DeviceAudio> = folders().flatMap { folder ->
        files(folder, sounds).mapNotNull { file ->
            val (duration, title, artist, album) = synchronized(facts) { facts["${file.path}:${file.lastModified()}"] } ?: soundFacts(file).also { synchronized(facts) { facts["${file.path}:${file.lastModified()}"] = it } }
            if (duration <= 0) null else app.absentmotion.audio.DeviceAudio(Uri.fromFile(file).toString(), title.ifBlank { file.nameWithoutExtension }, duration, file.lastModified() / 1000, file.name, album, artist, File(folder).name)
        }.toList()
    }

    private fun listVisual(): List<app.absentmotion.media.DeviceMedia> = folders().flatMap { folder ->
        files(folder, visual).map {
            val ext = it.extension.lowercase()
            app.absentmotion.media.DeviceMedia(Uri.fromFile(it), it.name, folder, File(folder).name, ext in videos, 0L, it.lastModified() / 1000, it.lastModified() / 1000, svg = ext == "svg")
        }.toList()
    }
}

object IosExportFolders {
    private val prefs get() = android.content.Desk.context.getSharedPreferences("exportFolders", 0)
    private val open = HashMap<String, String>()

    fun pick(done: (String) -> Unit) {
        val native = IosHost.native ?: return
        native.pickFolder { bookmark ->
            val path = bookmark?.let { native.openBookmark(it).firstOrNull() } ?: return@pickFolder
            synchronized(open) { open.put(path, path)?.let(native::closeBookmark) }
            prefs.edit().putString(path, bookmark).apply()
            Main.post { done(path) }
        }
    }

    fun path(folder: String): String? = synchronized(open) {
        open[folder]?.let { if (File(it).isDirectory) return it else close(folder) }
        val found = prefs.getString(folder, null)?.let { IosHost.native?.openBookmark(it) }.orEmpty()
        found.getOrNull(1)?.let { prefs.edit().putString(folder, it).apply() }
        found.firstOrNull()?.also { open[folder] = it }
    }

    fun forget(folder: String) {
        synchronized(open) { close(folder) }
        prefs.edit().remove(folder).apply()
    }

    fun holds(file: File): Boolean = synchronized(open) { open.values.any { file.path.startsWith("$it/") } }

    private fun close(folder: String) { open.remove(folder)?.let { IosHost.native?.closeBookmark(it) } }
}

object IosExports {
    private fun files(result: app.absentmotion.export.ExportResult) = result.uris.mapNotNull { it.toFile()?.takeIf(File::isFile) }

    private fun tell(text: String) = Main.post { android.widget.Toast.makeText(android.content.Desk.context, text, android.widget.Toast.LENGTH_LONG).show() }

    fun share(result: app.absentmotion.export.ExportResult) {
        val native = IosHost.native ?: return
        val context = android.content.Desk.context
        if (result.uris.size > app.absentmotion.platform.MAX_SHARED_PICTURES) return tell(context.getString(app.absentmotion.R.string.export_share_too_many, result.where))
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            val paths = files(result).map { it.path }
            if (paths.isEmpty()) tell(context.getString(app.absentmotion.R.string.editor_missing_media, result.uris.mapNotNull { it.lastPathSegment }.joinToString("\n")))
            else native.share(paths)
        }
    }

    fun toPhotos(result: app.absentmotion.export.ExportResult) {
        if (result.uris.size != 1 || !result.mime.startsWith("video/") && !result.mime.startsWith("image/")) return
        val native = IosHost.native ?: return
        for (file in files(result).filterNot(IosExportFolders::holds)) native.saveToPhotos(file.path) { problem ->
            android.util.Log.i("AMExport", "Photos: ${problem ?: "saved"} ${file.name}")
            val where = if (problem == null) "Photos" else "AbsentMotion/Exports"
            Main.post { android.widget.Toast.makeText(android.content.Desk.context, android.content.Desk.context.getString(app.absentmotion.R.string.compress_saved_to, where), android.widget.Toast.LENGTH_SHORT).show() }
        }
    }
}
