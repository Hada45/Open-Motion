package app.absentmotion.ui.home

import app.absentmotion.ios.fromSwift
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.absentmotion.R
import app.absentmotion.engine.EngineThread
import app.absentmotion.export.formatBytes
import app.absentmotion.ios.IosAppState
import app.absentmotion.ios.IosMenu
import app.absentmotion.ios.IosPick
import app.absentmotion.ios.picture
import app.absentmotion.ios.screenScope
import app.absentmotion.library.CommunityInfo
import app.absentmotion.library.Folder
import app.absentmotion.library.ImportReport
import app.absentmotion.library.ProjectInfo
import app.absentmotion.library.ProjectQrMaxPictures
import app.absentmotion.library.ProjectStore
import app.absentmotion.library.ProjectVersions
import app.absentmotion.library.alightLinkIn
import app.absentmotion.platform.Uri
import app.absentmotion.platform.clipboardPicture
import app.absentmotion.platform.takeQrPhoto
import app.absentmotion.ui.editor.StartMedia
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.UIKit.UIImage

class HomeRow(val id: String, val date: String?, val info: ProjectInfo?, val folder: Folder? = null, val items: List<ProjectInfo> = emptyList())

class QrPicturePickers(onPictures: (List<Uri>) -> Unit) {
    val gallery = { IosPick.media(2, ProjectQrMaxPictures) { if (it.isNotEmpty()) onPictures(it.take(ProjectQrMaxPictures)) } }
    val files = { IosPick.files(listOf("public.image"), true) { if (it.isNotEmpty()) onPictures(it.take(ProjectQrMaxPictures)) } }
}

class HomeHost(val app: IosAppState) {
    private val scope = screenScope()
    private val store get() = app.store
    private val context = app.context
    private var stamp = 0L
    private var duplicating = false
    val menu = IosMenu(app, ::upload)
    private val thumbs = LinkedHashMap<String, Pair<Long, UIImage>>()

    private var pageShown by mutableIntStateOf(0)
    private var tabShown by mutableIntStateOf(0)
    var page: Int
        get() = pageShown
        set(value) { pageShown = value; folders.open = null }
    var tab: Int
        get() = tabShown
        set(value) { tabShown = value; folders.open = null }
    val folders get() = store.folders
    val asks = FolderAsks()
    var folder: Folder?
        get() = if (page == 0) folders.opened(tab == 1) else null
        set(value) { folders.open = value?.id }
    var projects by mutableStateOf<List<ProjectInfo>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set
    var hasTrash by mutableStateOf(false)
        private set
    var version by mutableIntStateOf(0)
        private set
    var chosen by mutableStateOf<Set<String>>(emptySet())
    val pills = HomeImportPills()

    init { scope.launch { withContext(Dispatchers.IO) { runCatching { store.purgeTrash(ai()) } } } }

    private fun ai(): File? = context.getExternalFilesDir(null)?.resolve("ai")

    fun reload() {
        version++
        scope.launch {
            projects = withContext(Dispatchers.IO) { store.list(includeDamaged = true) }
            stamp = store.folderStamp()
            loaded = true
            hasTrash = withContext(Dispatchers.IO) { store.hasTrash }
        }
    }

    fun resumed() { if (loaded && store.folderStamp() != stamp) reload() }

    private fun list(query: String): HomeList = homeList(projects, tab == 1, query, folders.all, folder)

    fun shown(query: String): List<ProjectInfo> = list(query).shown

    fun rows(query: String): List<HomeRow> {
        val home = list(query)
        return listRows(home.shown, app.settings.sortBy == "name", dateHeader(locale), app.settings.pinned, home.folders).map {
            when (it) {
                is ListRow.Date -> HomeRow(it.key, it.text, null)
                is ListRow.Card -> HomeRow(it.key, null, it.info)
                is ListRow.Dir -> HomeRow(it.key, null, null, it.folder, it.items)
            }
        }
    }

    private val locale get() = android.content.res.Configuration().locales[0]

    fun inside(query: String): Folder? = folder.takeIf { query.isBlank() }

    val canMove: Boolean get() = page == 0 && tab < 2
    val hasFolders: Boolean get() = page == 0 && tab < 2 && folders.all.any { it.assets == (tab == 1) }

    fun targets(infos: List<ProjectInfo>): List<Folder> = folders.all.filter { it.assets == infos.first().isElement }.byName(locale)

    fun move(infos: List<ProjectInfo>, folder: Folder?) = save { folders.move(infos.map { it.id }, folder?.id) }

    fun makeFolder(name: String, infos: List<ProjectInfo>) = save { folders.create(name, infos.first().isElement, infos.map { it.id }) }

    fun rename(folder: Folder, name: String) = save { folders.rename(folder.id, name) }

    fun remove(folder: Folder) = save { folders.delete(folder.id) }

    fun made(id: String) { folder?.let { open -> save { folders.move(listOf(id), open.id) } } }

    private fun save(work: () -> Boolean) {
        chosen = emptySet()
        scope.launch { if (!withContext(Dispatchers.IO) { work() }) toast(R.string.home_folder_failed, true) }
    }

    fun choose(id: String) { chosen = if (id in chosen) chosen - id else chosen + id }

    fun duplicate(ids: List<String>) {
        if (duplicating || ids.isEmpty()) return
        duplicating = true
        toast(R.string.home_duplicating, false)
        scope.launch {
            try {
                val failed = withContext(Dispatchers.IO) { ids.count { id -> runCatching { store.duplicate(id) }.onFailure { android.util.Log.w("AMStore", "cannot duplicate $id", it) }.isFailure } }
                if (failed > 0) toast(R.string.home_create_project_failed, true)
                reload()
            } finally { duplicating = false }
        }
    }

    fun delete(ids: Set<String>) {
        projects = projects.filter { it.id !in ids }
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { store.delete(ids, ai(), keep = true) } }.onFailure { failed ->
                android.widget.Toast.makeText(context, context.getString(R.string.backup_error_generic, failed.message.orEmpty().take(80)), android.widget.Toast.LENGTH_LONG).show()
            }
            reload()
        }
    }

    @Throws(Exception::class)
    suspend fun users(ids: List<String>): String = fromSwift(Dispatchers.IO) {
        val users = store.linkedBy(ids).toList()
        users.take(6).joinToString(", ") + if (users.size > 6) ", …" else ""
    }

    fun upload() {
        val assets = tab == 1
        IosPick.files(HomeProjectFileTypes.toList(), true) { receive(it, assets) }
    }

    fun dropped(paths: List<String>) = receive(paths.map { Uri.fromFile(File(it)) }, tab == 1)

    private fun receive(uris: List<Uri>, assets: Boolean) {
        if (uris.isEmpty()) return
        folders.open = null
        scope.launch { pills.receive(uris, assets, app::importHomeFiles) }
    }

    fun importsArrived() {
        val imported = app.imported
        if (imported.isEmpty()) return
        tab = if (imported.all { it.element }) 1 else 0
        if (page != 2) page = if (imported.all { it.template }) 1 else 0
        reload()
        if (reports().isEmpty()) app.imported = emptyList()
    }

    fun reports(): List<ImportReport> = app.imported.filter { it.sections.isNotEmpty() || it.community != null }

    fun openReported() {
        val first = reports().firstOrNull()
        app.imported = emptyList()
        if (first != null) if (first.template) app.openTemplate(first.id) else scope.launch { app.open(first.id) }
    }

    private fun link(start: () -> Unit) {
        start()
        if (!app.opening) app.projectLinkInput = ""
    }

    val qr = QrPicturePickers { uris -> link { ProjectLinkStart.pictures = uris } }

    fun pasteLink(text: String) {
        val picture = clipboardPicture(context)
        link { if (picture != null) ProjectLinkStart.pictures = listOf(picture) else ProjectLinkStart.text = alightLinkIn(text) }
    }

    fun scanLink() { takeQrPhoto { uri -> link { ProjectLinkStart.pictures = listOf(uri) } } }

    @Throws(Exception::class)
    suspend fun thumb(info: ProjectInfo): UIImage? = fromSwift {
        val file = info.thumbnail ?: return@fromSwift null
        val changed = withContext(Dispatchers.IO) { file.lastModified() }
        thumbs.remove(info.id)?.let { kept -> if (kept.first == changed) return@fromSwift kept.second.also { thumbs[info.id] = kept } }
        val made = withContext(Dispatchers.IO) { decodeThumbnail(file)?.picture() } ?: return@fromSwift null
        thumbs[info.id] = changed to made
        if (thumbs.size > 64) thumbs.remove(thumbs.keys.first())
        made
    }

    fun keptThumb(info: ProjectInfo): UIImage? = thumbs[info.id]?.second

    private fun toast(text: Int, long: Boolean) = android.widget.Toast.makeText(context, context.getString(text), if (long) android.widget.Toast.LENGTH_LONG else android.widget.Toast.LENGTH_SHORT).show()
}

private var homePicture: Pair<File, UIImage>? = null

@Throws(Exception::class)
suspend fun homePicture(file: File?): UIImage? = fromSwift {
    if (file == null) { homePicture = null; return@fromSwift null }
    homePicture?.takeIf { it.first == file }?.let { return@fromSwift it.second }
    val made = withContext(Dispatchers.IO) { app.absentmotion.media.decodePicture(android.content.Desk.context.contentResolver, Uri.fromFile(file), 2560)?.picture() } ?: return@fromSwift null
    homePicture = file to made
    made
}

@Throws(Exception::class)
suspend fun communityPicture(info: CommunityInfo): UIImage? = fromSwift {
    val bytes = info.thumbnail ?: return@fromSwift null
    withContext(Dispatchers.IO) {
        runCatching {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = app.absentmotion.media.pictureSample(maxOf(bounds.outWidth, bounds.outHeight), 1024) })?.picture()
        }.getOrNull()
    }
}

@Throws(Exception::class)
suspend fun trashed(store: ProjectStore): List<ProjectStore.Trashed> = fromSwift(Dispatchers.IO) { store.trashed() }

@Throws(Exception::class)
suspend fun answerTrash(store: ProjectStore, id: String, restore: Boolean): String? = fromSwift(Dispatchers.IO) {
    runCatching { if (restore) store.restoreTrashed(id) else store.deleteNow(id, android.content.Desk.context.getExternalFilesDir(null)?.resolve("ai")) }
        .exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
}

class VersionEntry(val version: ProjectVersions.Version, val label: String, val question: String, val size: String)

@Throws(Exception::class)
suspend fun versionEntries(store: ProjectStore, id: String): List<VersionEntry> = fromSwift(Dispatchers.IO) {
    val context = android.content.Desk.context
    val locale = android.content.res.Configuration().locales[0]
    store.versions.list(id).map { VersionEntry(it, versionLabel(it.time, locale = locale).resolve(context), versionRestoreText(it.time, locale = locale).resolve(context), formatBytes(it.file.length())) }
}

@Throws(Exception::class)
suspend fun versionPicture(version: ProjectVersions.Version, engine: EngineThread): UIImage? = fromSwift { versionThumbnail(version, engine)?.picture() }

fun newerVersion(answer: Any?): String? = (answer as? UpdateAnswer.Available)?.release?.version

fun projectForm(app: IosAppState, titles: List<String>, element: Boolean): Form = Form(app.settings.newProject, titles, DefaultNames(app.context), element)

@Throws(Exception::class)
suspend fun createProject(app: IosAppState, form: Form): String? = fromSwift {
    app.settings.newProject = form.choice()
    val scene = form.scene()
    val start = form.image?.takeIf { form.addImage && !form.element && form.aspect == CUSTOM }
    val id = try { withContext(Dispatchers.IO) { app.store.create(scene) } } catch (e: java.io.IOException) {
        android.widget.Toast.makeText(app.context, app.context.getString(R.string.home_create_project_failed), android.widget.Toast.LENGTH_LONG).show()
        return@fromSwift null
    }
    StartMedia.uri = start
    id
}

fun pickFormImage(form: Form) = IosPick.files(listOf("public.image"), false) { uris ->
    val uri = uris.firstOrNull() ?: return@files
    kotlinx.coroutines.MainScope().launch {
        val context = android.content.Desk.context
        val size = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeStream(input, null, bounds)
                    (bounds.outWidth to bounds.outHeight).takeIf { it.first > 0 && it.second > 0 }
                }
            }.getOrNull()
        }
        if (size == null) android.widget.Toast.makeText(context, context.getString(R.string.newproject_image_unreadable), android.widget.Toast.LENGTH_LONG).show()
        else form.fromImage(uri, size.first, size.second)
    }
}

@Throws(Exception::class)
suspend fun freshLinks(): ReportLinks = fromSwift(Dispatchers.IO) { ReportLinks.refresh(android.content.Desk.context) }
