package app.absentmotion.desk

import app.absentmotion.ui.home.DeviceSend
import app.absentmotion.ui.home.ToolHost
import app.absentmotion.ui.home.DeviceSendHost
import android.content.Desk
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import android.content.mime
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Color
import app.absentmotion.ui.home.DeskModals
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.compat.EffectMigration
import app.absentmotion.compat.oldAlightImport
import app.absentmotion.compat.withReimportTipShown
import app.absentmotion.effects.readAddedEffectUri
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.ElementNav
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.PreviewCache
import app.absentmotion.engine.EngineThread
import app.absentmotion.i18n.Ltr
import app.absentmotion.i18n.UiText
import app.absentmotion.export.DeskExports
import app.absentmotion.export.ExportRun
import app.absentmotion.library.AppSettings
import app.absentmotion.library.CrashLogs
import app.absentmotion.library.MediaKeeper
import app.absentmotion.library.RecoveryHandler
import app.absentmotion.library.RecoveryOffer
import app.absentmotion.library.sweepStaleTemps
import app.absentmotion.library.sweepStorageDaily
import app.absentmotion.ui.home.autoBackupIfDue
import app.absentmotion.library.DiskThread
import app.absentmotion.library.HomeImportBatch
import app.absentmotion.library.ImportReport
import app.absentmotion.library.Importer
import app.absentmotion.library.MediaRelink
import app.absentmotion.library.ProjectSaver
import app.absentmotion.library.ProjectStore
import app.absentmotion.library.ProjectVersions
import app.absentmotion.library.Recovery
import app.absentmotion.library.TemplateStore
import app.absentmotion.model.Scene
import app.absentmotion.model.ShapeCatalog
import app.absentmotion.ui.editor.DeskTopBar
import app.absentmotion.ui.editor.effects.AddedEffectDialogs
import app.absentmotion.ui.editor.effects.AddedEffectImport
import app.absentmotion.ui.editor.EditorScreen
import app.absentmotion.ui.editor.LocalWide
import app.absentmotion.ui.editor.MediaPicks
import app.absentmotion.ui.editor.DeskDrop as DropZone
import androidx.compose.ui.geometry.Offset
import app.absentmotion.platform.mediaInbox
import app.absentmotion.ui.editor.wideEditor
import app.absentmotion.ui.export.ExportScreen
import app.absentmotion.ui.export.PresetShareScreen
import app.absentmotion.ui.export.PresetSharing
import app.absentmotion.ui.home.DeskButton
import app.absentmotion.ui.onboarding.DeskOnboarding
import app.absentmotion.ui.onboarding.FirstRun
import app.absentmotion.ui.tutorial.Tutorial
import app.absentmotion.ui.tutorial.TutorialHost
import app.absentmotion.ui.tutorial.tutorialPointer
import app.absentmotion.ui.home.DeskHome
import app.absentmotion.ui.home.ToastPill
import app.absentmotion.ui.home.droppedFiles
import app.absentmotion.ui.home.fileTransfer
import app.absentmotion.ui.home.dropPosition
import app.absentmotion.ui.home.DeskModal
import app.absentmotion.ui.home.DeskMessage
import app.absentmotion.ui.home.DeskSettings
import app.absentmotion.ui.home.SettingsPage
import app.absentmotion.ui.home.UpdateDialog
import app.absentmotion.ui.home.PackUpdateAlert
import app.absentmotion.ui.home.OpeningOverlay
import app.absentmotion.library.ProjectLinkImportFailure
import app.absentmotion.ui.home.LocalImportLink
import app.absentmotion.library.stoppableImport
import app.absentmotion.ui.home.ProjectLinkDialog
import app.absentmotion.ui.home.Updates
import app.absentmotion.ui.home.OpenFailedDialog
import app.absentmotion.ui.home.TemplateEditor
import app.absentmotion.ui.home.VersionHistory
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Presence
import app.absentmotion.ui.theme.PressIndication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import app.absentmotion.ui.home.WhatsNewDialog
import app.absentmotion.ui.home.WhatsNewNotes
import app.absentmotion.ui.home.DeskStep
import app.absentmotion.ui.home.Updater
import app.absentmotion.platform.LocalContext
import app.absentmotion.ui.theme.enterZoom
import app.absentmotion.ui.theme.presence

private val PaletteFiles = setOf("gpl", "ase", "act", "pal")

class DeskAppState {
    val context = Desk.context
    val store = ProjectStore(context)
    init { app.absentmotion.ui.theme.Themes.device = "computer" }
    val settings = AppSettings(context)
    val templates = TemplateStore(context)
    val recovery = Recovery(File(context.filesDir, "recovery"))
    val engine by lazy { EngineThread(background = Am.PreviewBg.toArgb(), context = context) { false } }
    internal val addedEffects = AddedEffectImport(context) { engine }
    var editor by mutableStateOf<EditorState?>(null)
    var exportingFromList by mutableStateOf<Scene?>(null)
    var imported by mutableStateOf<List<ImportReport>>(emptyList())
    var editingTemplate by mutableStateOf<String?>(null)
    var opening by mutableStateOf(false)
    var openFailed by mutableStateOf<String?>(null)
    var importFailed by mutableStateOf<String?>(null)
    var importLinkOpen by mutableStateOf(false)
    var historyFor by mutableStateOf<Triple<String, String, Boolean>?>(null)
    var projectsChanged by mutableIntStateOf(0)
    var recovered by mutableStateOf<RecoveryOffer?>(null)
    var startupChecked by mutableStateOf(false)
    var recovering by mutableStateOf(false)
    var openingFiles by mutableStateOf(false)
    var settingsOpen by mutableStateOf(false)
    var settingsPage by mutableStateOf(SettingsPage.Editor)
    var newProjectTick by mutableIntStateOf(0)
    val canStartProject: Boolean get() = editor == null && editingTemplate == null && exportingFromList == null && DeskModals.open == 0
    var saveFailed by mutableStateOf(false)
    var afterClose: (() -> Unit)? = null
    var hidden by mutableStateOf(false)
    var quitAsk by mutableStateOf(false)
    var quitNow: (() -> Unit)? = null
    var job: Job? = null
    private var closeAnyway = false
    private val closeLock = Mutex()
    private val openLock = Mutex()
    private val background = MainScope()
    val migration by lazy { EffectMigration.read(context) }

    var helpPage = "index.html"

    fun openSettings(page: SettingsPage = SettingsPage.Editor, help: String = "index.html") { settingsPage = page; helpPage = help; settingsOpen = true }

    suspend fun startup() {
        try {
            RecoveryHandler.install(recovery) { editor?.let { it.projectId to it.project } }
            runCatching { CrashLogs.install(context) }
            CrashLogs.project = { editor?.project }
            CrashLogs.display = runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.joinToString(" + ") { "${it.displayMode.width}x${it.displayMode.height}" } }.getOrDefault("")
            CrashLogs.onScreen("home")
            ElementNav.open = { id ->
                editor?.let { it.playing = false; it.commitTyping(); it.endGesture(); it.saver.snapshot(it.project) }
                MultiSelect.clear()
                background.launch { openNow(id) }
            }
            recovered = withContext(DiskThread.dispatcher) { runCatching { recovery.pending(store) }.getOrNull() }
        } finally {
            startupChecked = true
        }
    }

    suspend fun answerRecovery(offer: RecoveryOffer, restore: Boolean) {
        recovering = true
        recovered = null
        try {
            val done = withContext(DiskThread.dispatcher) { runCatching { if (restore) recovery.restore(store, offer) else recovery.discard(store, offer) }.isSuccess }
            projectsChanged++
            when {
                !done -> toast(R.string.home_restore_edits_failed)
                restore -> openNow(offer.id)
                else -> recovered = withContext(DiskThread.dispatcher) { runCatching { recovery.pending(store) }.getOrNull() }
            }
        } finally {
            recovering = false
        }
    }

    suspend fun maintainNow() {
        autoBackupIfDue(context, settings)
        sweepStorageDaily(context)
        withContext(Dispatchers.IO) { runCatching { sweepStaleTemps(context.filesDir, context.cacheDir) }; runCatching { trimDeskCache(context.cacheDir) }; runCatching { app.absentmotion.export.MediaStoreExport(context).discardAbandoned() }; runCatching { app.absentmotion.ai.AiModel.dropReplaced(context) }; runCatching { DeskLibrary.forgetProjects(store.list(includeDamaged = true).mapTo(HashSet()) { it.id }) } }
    }

    suspend fun maintain() {
        delay(15_000)
        while (true) {
            while (editor != null || opening || editingTemplate != null || exportingFromList != null) delay(30_000)
            maintainNow()
            delay(60 * 60 * 1000L)
        }
    }

    suspend fun collectMedia(id: String) {
        if (opening) return
        opening = true
        val result = try {
            withContext(Dispatchers.IO) {
                runCatching {
                    store.load(id)?.let { scene ->
                        MediaKeeper(store, { uri -> context.contentResolver.openInputStream(Uri.parse(uri)) }).collect(id, MediaRelink.relink(context, scene)).also {
                            if (it.copied > 0) {
                                store.snapshot(id)
                                store.save(id, it.scene)
                            }
                        }
                    }
                }.getOrNull()
            }
        } finally { opening = false }
        projectsChanged++
        val message = when {
            result == null -> context.getString(R.string.home_collect_unreadable_project)
            result.copied == 0 && result.unreadable == 0 && !result.noSpace && result.scene.media.any { result.scene.isMissing(it.uri) } -> context.getString(R.string.home_collect_missing)
            result.copied == 0 && result.unreadable == 0 && !result.noSpace -> context.getString(R.string.home_collect_already_kept)
            else -> listOfNotNull(
                result.copied.takeIf { it > 0 }?.let { context.resources.getQuantityString(R.plurals.home_collect_copied, it, it.toString()) },
                result.unreadable.takeIf { it > 0 }?.let { context.resources.getQuantityString(R.plurals.home_collect_could_not_read, it, it.toString()) },
                context.getString(R.string.home_collect_storage_full).takeIf { result.noSpace },
            ).joinToString(" ")
        }
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    private fun toast(id: Int) = Toast.makeText(context, context.getString(id), Toast.LENGTH_LONG).show()

    suspend fun saveThumbnail(scene: Scene, timeMs: Int, id: String): Boolean {
        val longSide = maxOf(scene.width, scene.height, 1)
        return engine.stillPng(scene, scene.thumbnailTime(timeMs), (256 * scene.width / longSide).coerceAtLeast(1), (256 * scene.height / longSide).coerceAtLeast(1), store.thumbnailFile(id))
    }

    suspend fun load(id: String): Scene? {
        opening = true
        var tip = false
        val scene = try {
            withContext(DiskThread.dispatcher) {
                runCatching { store.snapshot(id) }
                store.load(id)
            }?.let { scene ->
                withContext(Dispatchers.IO) {
                    ShapeCatalog.load(context)
                    migration.migrate(MediaRelink.relink(context, scene)).scene
                        .let { if (it.oldAlightImport()) it.withReimportTipShown().also { tip = true } else it }
                        .also { if (it != scene) runCatching { store.save(id, it) } }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Throwable) { android.util.Log.e("AMStore", "cannot open project $id", e); null }
        finally { opening = false }
        if (scene == null) openFailed = id
        if (tip) toast(R.string.alight_reimport_tip)
        return scene
    }

    suspend fun openNow(id: String): EditorState? {
        val scene = load(id) ?: return null
        addedEffects.confirmMissing(scene, id)
        return prepareOpenedProject(id, scene, emptyList()).also { editor = it }
    }

    private fun prepareOpenedProject(id: String, scene: app.absentmotion.model.Scene, path: List<Long>): EditorState {
        val saver = ProjectSaver(id, store, recovery, failed = { javax.swing.SwingUtilities.invokeLater { toast(R.string.home_save_project_failed) } })
        return EditorState(id, scene, store, engine, settings, saver).also { next -> path.forEach(next::enterGroup); DeskLibrary.open(id, next.scene.media.map { m -> m.uri }); installFonts(next); CrashLogs.opened(scene); CrashLogs.onScreen("editing a project") }
    }

    private fun installFonts(state: EditorState) {
        val library = engine.fonts ?: return
        if (System.getProperty("am.fontOffer") == "off") return
        background.launch { library.fetchMissing(state.project) { delay(60_000); editor === state } }
    }

    fun closeAnyway() { saveFailed = false; closeAnyway = true; closeSoon() }

    fun retryClose() { saveFailed = false; closeSoon() }

    suspend fun closeEditor(): Boolean {
        val closed = closeLock.withLock { closeNow() }
        if (closed) afterClose?.let { afterClose = null; it() }
        return closed
    }

    private suspend fun closeNow(save: Boolean = true): Boolean {
        val state = editor ?: return true
        state.playing = false
        PreviewCache.remove()
        if (save) {
            state.commitTyping()
            state.endGesture()
            state.leaveGroups()
            val scene = state.scene
            val saved = withContext(Dispatchers.IO) {
                try {
                    state.saver.flush().get(30, java.util.concurrent.TimeUnit.SECONDS)
                    true
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
            }
            if ((!saved || state.saver.failing) && !closeAnyway) {
                saveFailed = true
                return false
            }
            closeAnyway = false
            CrashLogs.closed(scene)
        } else {
            closeAnyway = false
            CrashLogs.closed(state.scene)
        }
        try {
            if (save) state.saver.snapshot(state.scene)
            engine.audio?.release()
            if (save) withTimeoutOrNull(5000) { saveThumbnail(state.scene, state.timeMs, state.projectId) }
        } finally {
            withContext(NonCancellable) { withTimeoutOrNull(5000) { runCatching { engine.forgetMedia() } } }
            engine.trimMemory(all = true)
            MultiSelect.clear()
            DeskLibrary.close()
            editor = null
            CrashLogs.onScreen("home")
            projectsChanged++
        }
        return true
    }

    fun closeSoon() { background.launch { closeEditor() } }

    fun requestQuit() {
        if (ExportRun.running) { hidden = false; quitAsk = true; return }
        background.launch { if (shutdown()) quitNow?.invoke() else afterClose = quitNow }
    }

    fun keepExporting() {
        quitAsk = false
        app.absentmotion.ui.home.UpdateInstall.disarm()
        background.launch {
            exportingFromList = null
            if (shutdown()) hidden = true
        }
    }

    fun stopAndQuit() {
        quitAsk = false
        background.launch {
            ExportRun.cancel()
            withTimeoutOrNull(5000) { while (ExportRun.running) delay(50) }
            if (shutdown()) quitNow?.invoke() else afterClose = quitNow
        }
    }

    suspend fun shutdown(timeoutMs: Long = 4000): Boolean {
        val closing = background.launch { closeEditor() }
        val finished = withTimeoutOrNull(timeoutMs) { closing.join(); true } ?: false
        return finished && !saveFailed
    }

    fun takePalettes(files: List<File>): List<File> = files.filterNot { file ->
        val colors = if (file.extension.lowercase() in PaletteFiles && file.length() <= app.absentmotion.ui.editor.panels.MaxPaletteBytes) runCatching { app.absentmotion.effects.Palettes.fromFile(file.name, file.readBytes()) }.getOrNull() else null
        if (colors != null) app.absentmotion.library.PaletteLibrary.at(context.filesDir).let { it.choose(it.create(file.nameWithoutExtension, colors).id) }
        colors != null
    }

    fun queueMedia(uris: List<Uri>) {
        MediaPicks.forgetTarget()
        val sounds = uris.filter { android.content.Desk.mime(it.toString())?.startsWith("audio/") == true }
        val pictures = uris - sounds.toSet()
        if (pictures.isNotEmpty()) MediaPicks.addPictures(pictures)
        if (sounds.isNotEmpty()) MediaPicks.addSounds(sounds)
    }

    fun openLater(files: List<File>) {
        openingFiles = true
        job = background.launch { try { openLock.withLock { openFiles(files) } } finally { openingFiles = false } }
    }

    suspend fun openFiles(files: List<File>) {
        DeskLibrary.remember(files)
        val projects = files.filter { DeskOpen.isProject(it) && !(editor != null && DeskOpen.isLayerImport(it)) }
        val media = files - projects.toSet()
        if (projects.isNotEmpty()) {
            val reports = importFiles(projects.map(Uri::fromFile))
            val single = reports.singleOrNull()?.takeIf { !it.template }
            if (single != null && editor == null && single.sections.isEmpty() && single.community == null) { imported = emptyList(); openNow(single.id) }
        }
        if (media.isEmpty()) return
        val uris = media.map(Uri::fromFile)
        if (editor != null) return queueMedia(uris)
        if (media.none { it.extension.lowercase() in DeskFiles.mediaExtensions || context.contentResolver.getType(Uri.fromFile(it))?.substringBefore('/') in setOf("image", "video", "audio") }) {
            return toast(R.string.library_err_unsupported_type)
        }
        val title = media.first().nameWithoutExtension.ifBlank { context.getString(R.string.home_new_project) }
        val scene = newProjectFor(media, title)
        val id = try { withContext(Dispatchers.IO) { store.create(scene) } }
        catch (e: java.io.IOException) { toast(R.string.home_create_project_failed); return }
        projectsChanged++
        queueMedia(uris)
        openNow(id)
    }

    internal suspend fun newProjectFor(media: List<File>, title: String): Scene {
        val visual = media.firstNotNullOfOrNull { f -> context.contentResolver.getType(Uri.fromFile(f))?.takeIf { it.startsWith("video/") || it.startsWith("image/") && it != "image/svg+xml" }?.let { f to it } }
        val fitted = visual?.let { (f, type) -> app.absentmotion.media.mediaDeclaration(context, Uri.fromFile(f), type) }
            ?.takeIf { it.width > 0 && it.height > 0 && (!it.type.startsWith("video/") || it.duration > 0) }
            ?.let { runCatching { app.absentmotion.ui.home.mediaProject(title, it) }.getOrNull() }
        return fitted ?: app.absentmotion.ui.home.Form(settings.newProject, emptyList(), app.absentmotion.ui.home.DefaultNames(context), false).apply { name = title }.scene()
    }

    internal suspend fun importHomeFiles(uris: List<Uri>, assets: Boolean): List<UiText> {
        val batch = HomeImportBatch(assets, context)
        importFiles(uris, homeBatch = batch)
        return batch.messages()
    }

    internal suspend fun importFiles(
        uris: List<Uri>, asProjects: Boolean = false, fromLink: Boolean = false, quiet: Boolean = false, homeBatch: HomeImportBatch? = null,
    ): List<ImportReport> {
        val projects = if (quiet || homeBatch != null) uris else takeEffectFiles(uris)
        if (projects.isEmpty()) return emptyList()
        val progress = currentCoroutineContext()[app.absentmotion.library.LinkProgressReporter]
        val reports = ArrayList<ImportReport>()
        var presetsAdded = 0
        var failure: String? = null
        val overlay = !quiet && !fromLink && homeBatch == null
        if (overlay) opening = true
        try {
            withContext(Dispatchers.IO) {
                val job = coroutineContext.job
                val importer = Importer.forApp(context, store, asElement = homeBatch?.assets)
                val presets = app.absentmotion.library.PresetStore(context)
                for (uri in projects) try {
                    val xfl = DeskOpen.xflZip(uri)
                    try {
                        val items = importer.import(
                            onProgress = { fraction ->
                                progress?.report(app.absentmotion.library.LinkImportUpdate(fraction = fraction * 0.88f))
                            },
                            fileName = app.absentmotion.library.importFileName(context, uri),
                        ) { (xfl?.inputStream() ?: context.contentResolver.openInputStream(uri))?.stoppableImport(job) }
                        withContext(Dispatchers.Main) { addedEffects.confirmImported(items, store) }
                        reports += items.map { it.copy(bundledEffects = emptyMap()) }.mapNotNull {
                            if (homeBatch != null) it
                            else if (it.community?.preset == true && presets.adopt(store, it.id, templates::localize) != null) null.also { presetsAdded++ }
                            else if (!it.template) it else if (asProjects) it.copy(template = false) else templates.adopt(store, it.id, engine)?.let { id -> it.copy(id = id) } ?: it.copy(template = false)
                        }
                        if (fromLink) {
                            reports.lastOrNull()?.let { report ->
                                progress?.report(
                                    app.absentmotion.library.LinkImportUpdate(
                                        fraction = 0.92f,
                                        title = report.title,
                                        detail = report.community?.creator?.takeIf { it.isNotBlank() },
                                        template = report.template,
                                        report = report,
                                    ),
                                )
                            }
                        }
                        homeBatch?.success(uri)
                    } finally {
                        xfl?.delete()
                    }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) {
                    val reason = (e as? app.absentmotion.library.ImportFailed)?.text?.resolve(context) ?: e.message ?: context.getString(R.string.library_err_unsupported_type)
                    if (homeBatch != null) homeBatch.failure(uri, reason)
                    else if (fromLink || quiet) failure = failure ?: reason else importFailed = reason
                }
            }
        } finally { if (overlay) opening = false; projectsChanged++ }
        if (presetsAdded > 0) Toast.makeText(context, context.getString(R.string.community_added_preset), Toast.LENGTH_SHORT).show()
        if (reports.isNotEmpty() && !fromLink && !quiet && homeBatch == null) imported = reports
        for (report in reports) if (!report.template) {
            val scene = withContext(Dispatchers.IO) { store.load(report.id)?.also { engine.fonts?.fetchMissing(it) } } ?: continue
            if (fromLink) {
                val sizeBytes = withContext(Dispatchers.IO) { projects.firstOrNull()?.toFile()?.length() ?: 0L }
                progress?.report(
                    app.absentmotion.library.LinkImportUpdate(
                        fraction = 0.95f,
                        title = scene.title,
                        detail = app.absentmotion.ui.home.linkSceneDetails(scene, sizeBytes, report.community?.creator),
                    ),
                )
            }
            saveThumbnail(scene, scene.totalTime / 2, report.id)
            if (fromLink) {
                progress?.report(
                    app.absentmotion.library.LinkImportUpdate(
                        fraction = 0.99f,
                        thumbnail = store.thumbnailFile(report.id).takeIf { it.exists() },
                    ),
                )
            }
        } else if (fromLink) {
            val scene = withContext(Dispatchers.IO) { templates.load(report.id) }
            if (scene != null) {
                val sizeBytes = withContext(Dispatchers.IO) { projects.firstOrNull()?.toFile()?.length() ?: 0L }
                progress?.report(
                    app.absentmotion.library.LinkImportUpdate(
                        fraction = 0.96f,
                        title = scene.title,
                        detail = app.absentmotion.ui.home.linkSceneDetails(scene, sizeBytes, report.community?.creator),
                        thumbnail = withContext(Dispatchers.IO) { templates.list().firstOrNull { it.id == report.id }?.thumbnail },
                    ),
                )
            }
        }
        projectsChanged++
        failure?.let { throw ProjectLinkImportFailure(it) }
        return reports
    }

    internal suspend fun takeEffectFiles(uris: List<Uri>): List<Uri> {
        val (effects, remaining) = withContext(Dispatchers.IO) {
            uris.map { uri -> uri to readAddedEffectUri(context, uri) }.partition { it.second != null }
        }
        addedEffects.present(effects.mapNotNull { it.second })
        return remaining.map { it.first }
    }

    suspend fun projectFromTemplate(scene: Scene) {
        val project = try { withContext(Dispatchers.IO) { templates.createProject(scene, store) } }
        catch (e: java.io.IOException) { toast(R.string.home_create_project_failed); return }
        editingTemplate = null
        openNow(project)
    }

    suspend fun restoreVersion(id: String, version: ProjectVersions.Version) {
        val state = editor?.takeIf { it.projectId == id }
        val wasOpening = opening
        var reopened = false
        if (state != null) opening = true
        try {
            state?.let {
                it.playing = false
                it.commitTyping()
                it.endGesture()
                it.historyOpen = false
                withContext(Dispatchers.IO) { runCatching { it.saver.flush().get(30, java.util.concurrent.TimeUnit.SECONDS) } }
            }
            historyFor = null
            val failure = withContext(DiskThread.dispatcher) { runCatching { store.restore(id, version) }.exceptionOrNull() }
            projectsChanged++
            when {
                failure != null -> toast(if (failure is ProjectStore.DamagedVersion) R.string.home_restore_version_damaged else R.string.home_restore_version_failed)
                state != null && editor === state -> {
                    state.saver.cancel()
                    closeLock.withLock { closeNow(save = false) }
                    reopened = true
                    openNow(id)
                }
                else -> toast(R.string.home_version_restored)
            }
        } finally {
            if (state != null && !reopened) opening = wasOpening
        }
    }
}

@Composable
fun DeskApp(app: DeskAppState) {
    remember { DeskShortcuts.publish() }
    val base = LocalDensity.current
    val scale = DeskScale.percent / 100f
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) { if (!focused) DeskKeys.releaseAll() }
    val clicks = LocalViewConfiguration.current
    val system = remember(clicks) { systemClicks(clicks) }
    CompositionLocalProvider(
        LocalDensity provides Density(base.density * scale, base.fontScale), LocalViewConfiguration provides system,
        LocalLayoutDirection provides if (Strings.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
    ) { DeskTyping.Track { DeskContent(app, scale) } }
}

internal fun systemClicks(base: ViewConfiguration): ViewConfiguration {
    val interval = runCatching { java.awt.Toolkit.getDefaultToolkit().getDesktopProperty("awt.multiClickInterval") as? Int }.getOrNull() ?: 500
    return object : ViewConfiguration by base {
        override val doubleTapTimeoutMillis = interval.toLong().coerceAtLeast(base.doubleTapTimeoutMillis)
        override val doubleTapMinTimeMillis = 0L
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DeskContent(app: DeskAppState, scale: Float) {
    val scope = rememberCoroutineScope()
    val drops = remember(app) { Mutex() }
    fun run(block: suspend () -> Unit) {
        if (app.opening) return
        app.job = scope.launch { block() }
    }
    fun runDropped(block: suspend () -> Unit) {
        scope.launch {
            drops.withLock {
                if (app.opening) snapshotFlow { !app.opening }.first { it }
                app.job = coroutineContext.job
                block()
            }
        }
    }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { ShapeCatalog.load(app.context) } }
        fun picked() = DeskFiles.chooseFiles(media = true, multiple = true).map(Uri::fromFile).also { Tutorial.pickerClosed(it.isNotEmpty()) }.takeIf { it.isNotEmpty() }
        MediaPicks.install(app,
            { picked()?.let { MediaPicks.addPictures(it) } },
            { picked()?.let { MediaPicks.addPictures(it) } },
            { picked()?.let { MediaPicks.addSounds(it) } },
        ) { app.editor?.projectId }
    }
    LaunchedEffect(Unit) { if (app.settings.autoUpdateCheck) Updates.atStart(app.context, app.settings) }
    LaunchedEffect(Unit) { app.startup() }
    LaunchedEffect(Unit) {
        DeviceSend.importer = { file -> app.importFiles(listOf(Uri.fromFile(file)), quiet = true) }
        DeviceSend.opener = { id -> scope.launch { if (app.closeEditor()) app.openNow(id) } }
        DeviceSend.changed = { app.projectsChanged++ }
    }
    LaunchedEffect(Unit) { DeskPreload.run(app) }
    LaunchedEffect(Unit) { app.maintain() }
    LaunchedEffect(DeskOpen.arrived.intValue) {
        val files = DeskOpen.take()
        if (files.isNotEmpty()) app.openLater(files)
    }
    LaunchedEffect(app.editor) {
        val state = app.editor ?: return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { MediaPicks.waitingFor(state.projectId) }.collect { while (MediaPicks.waitingFor(state.projectId) > 0) MediaPicks.deliver(state, app.context) }
    }
    val open = app.editor
    var firstRun by remember { mutableStateOf(FirstRun.of(app.settings, System.getProperty("am.onboarding"))) }
    val firstPage = remember { firstRun }
    val context = LocalContext.current
    var whatsNew by remember { mutableStateOf(if (System.getProperty("am.whatsNew") == "off") null else WhatsNewNotes.pending(context, app.settings)) }
    val density = LocalDensity.current
    val homePress = remember(Am.PressHome) { PressIndication(Am.PressHome) }
    val editorPress = remember(Am.PressEditor) { PressIndication(Am.PressEditor) }
    val drop = remember(app) { DeskDrop(app) { block -> runDropped(block) } }
    val titleBar = (DeskWindow.chrome.strip / scale).dp
    val barColor = if (open == null && app.editingTemplate == null) Am.HomeBg else Am.TopBar
    BoxWithConstraints(Modifier.fillMaxSize().background(barColor).tutorialPointer()) {
    val config = remember(maxWidth, maxHeight) {
        android.content.res.Configuration().apply {
            screenWidthDp = maxWidth.value.toInt(); screenHeightDp = maxHeight.value.toInt()
            smallestScreenWidthDp = minOf(screenWidthDp, screenHeightDp)
        }
    }
    Column(Modifier.fillMaxSize().padding(top = titleBar)) {
    CompositionLocalProvider(LocalIndication provides if (open == null) homePress else editorPress) {
        DeskWindowBar(app, barColor) { menu ->
            if (open != null) DeskTopBar(open, { scope.launch { app.closeEditor() } }, menu)
            else {
                menu()
                Text("Open Motion Native", Modifier.padding(start = 8.dp), color = if (barColor.luminance() > .5f) Am.Navy else Am.OnDark, fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1, softWrap = false)
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).dragAndDropTarget(shouldStartDragAndDrop = { true }, target = drop)) {
        val config = remember(maxWidth, maxHeight) {
            android.content.res.Configuration().apply {
                screenWidthDp = maxWidth.value.toInt(); screenHeightDp = maxHeight.value.toInt()
                smallestScreenWidthDp = minOf(screenWidthDp, screenHeightDp)
            }
        }
        CompositionLocalProvider(
            LocalConfiguration provides config,
            LocalIndication provides if (open == null) homePress else editorPress,
            LocalWide provides wideEditor(config.smallestScreenWidthDp, config.screenWidthDp),
        ) {
            val first = firstRun
            if (open == null && first == null) {
                Box(Modifier.fillMaxSize()) {
                    DeskHome(
                        app.store, app.settings, onOpen = { id -> run { app.openNow(id) } }, onExport = { id -> run { app.exportingFromList = app.load(id) } },
                        imported = if (app.importLinkOpen) emptyList() else app.imported, onImportShown = { app.imported = emptyList() },
                        onImportFiles = { uris -> run { app.importFiles(uris) } }, onHomeImport = app::importHomeFiles,
                        onTemplate = { id -> app.editingTemplate = id }, onTemplateProject = { scene -> run { app.projectFromTemplate(scene) } },
                        onHistory = { app.historyFor = Triple(it.id, it.title, it.damaged) }, onSettings = { app.openSettings() }, changes = app.projectsChanged,
                        newTick = app.newProjectTick, onCollect = { id -> scope.launch { app.collectMedia(id) } }, engine = { app.engine },
                        onImportLink = { if (!app.opening) app.importLinkOpen = true },
                        dropEnabled = !app.importLinkOpen && app.editingTemplate == null && app.exportingFromList == null && !app.opening && !app.settingsOpen,
                    )
                    app.editingTemplate?.let { id ->
                        TemplateEditor(id, app.engine, app.settings, onClose = { app.editingTemplate = null }, onContinue = { scene -> run { app.projectFromTemplate(scene) } })
                    }
                    app.exportingFromList?.let { ExportScreen(it, 0, app.engine, app.settings, fromProjectList = true, null) { app.exportingFromList = null } }
                    PresetSharing.preset?.let { PresetShareScreen(it, app.engine, app.settings) { PresetSharing.preset = null } }
                }
            } else if (open != null) {
                Box(Modifier.fillMaxSize().enterZoom()) {
                    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))) {
                        key(open) { Ltr { CompositionLocalProvider(LocalImportLink provides { if (!app.opening) app.importLinkOpen = true }) { EditorScreen(open, onExit = { scope.launch { app.closeEditor() } }) } } }
                    }
                    if (open.exportOpen) ExportScreen(open.exportScene, open.exportFrame, app.engine, app.settings, fromProjectList = false, null, group = open.inGroup) { open.exportOpen = false }
                }
            }
            firstPage?.let { page ->
                Presence(open == null && first != null) {
                    Box(Modifier.presence()) {
                        DeskOnboarding(app.settings, page) {
                            firstRun = null
                            Tutorial.firstRunFinished(app.settings)
                            if (System.getProperty("am.whatsNew") != "off" && whatsNew == null) {
                                whatsNew = WhatsNewNotes.pending(context, app.settings)
                            }
                        }
                    }
                }
            }
            if (app.opening && !app.addedEffects.handlingProject) OpeningOverlay { app.job?.cancel() }
            AddedEffectDialogs(app.addedEffects)
            if (app.importLinkOpen) {
                ProjectLinkDialog(
                    onDismiss = { app.importLinkOpen = false },
                    onOpen = { id, template ->
                        scope.launch {
                            if (app.closeEditor()) {
                                if (template) app.editingTemplate = id else app.openNow(id)
                            }
                        }
                    },
                ) { uri, alightShare ->
                    app.job = currentCoroutineContext().job
                    app.importFiles(listOf(uri), asProjects = alightShare, fromLink = true).firstOrNull()?.id
                }
            }
            DeviceSendHost()
            ToolHost()
            app.openFailed?.let { id -> OpenFailedDialog({ app.openFailed = null; app.historyFor = Triple(id, "", false) }, null) { app.openFailed = null } }
            app.importFailed?.let { reason -> DeskMessage(stringResource(R.string.home_import_failed, reason)) { app.importFailed = null } }
            if (open?.historyOpen == true) VersionHistory(app.store, open.projectId, open.project.title, app.engine, onRestore = { v -> scope.launch { app.restoreVersion(open.projectId, v) } }, editor = true) { open.historyOpen = false }
            app.historyFor?.let { (id, title, damaged) ->
                VersionHistory(app.store, id, title, app.engine, onRestore = { v -> scope.launch { app.restoreVersion(id, v) } }, damaged = damaged) { app.historyFor = null }
            }
            if (app.settingsOpen) DeskSettings(app.settings, app.settingsPage, onClose = { app.settingsOpen = false }, onRestored = { app.projectsChanged++ }, help = app.helpPage) { app.engine.useGraphicsCard(it) }
            app.recovered?.takeIf { open == null }?.let { offer -> DeskRecovery(offer, { scope.launch { app.answerRecovery(offer, it) } }) { app.recovered = null } }
            val calm = open == null && first == null && app.startupChecked && !app.opening && !app.openingFiles && !app.recovering &&
                app.editingTemplate == null && app.exportingFromList == null && PresetSharing.preset == null &&
                app.recovered == null && app.imported.isEmpty() && !app.settingsOpen &&
                app.openFailed == null && app.importFailed == null && app.historyFor == null &&
                !app.importLinkOpen && !app.quitAsk && !app.saveFailed && app.addedEffects.idle &&
                (Updater.step == DeskStep.Idle || Updater.hidden)
            whatsNew?.takeIf { calm }?.let { notes ->
                WhatsNewDialog(notes) { whatsNew = null; WhatsNewNotes.seen(context, app.settings) }
            }
            if (app.saveFailed && open != null) DeskSaveFailed(app)
            if (app.quitAsk) DeskQuitAsk(app)
            if (first == null && whatsNew == null) PackUpdateAlert(app.settings) { app.engine }
            if (first == null && whatsNew == null || Updater.step != DeskStep.Idle && !Updater.hidden) UpdateDialog(app::requestQuit)
            ToastHost(Modifier.align(Alignment.BottomCenter))
            if (open?.exportOpen != true && app.exportingFromList == null && PresetSharing.preset == null) DeskExportPill(Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 20.dp))
        }
    }
    }
    if (DeskModals.open > 0 && titleBar > 0.dp) Box(Modifier.fillMaxWidth().height(titleBar).background(Color.Black.copy(alpha = DeskModals.ScrimAlpha * DeskModals.fade)))
    CompositionLocalProvider(
        LocalConfiguration provides config,
        LocalIndication provides if (open == null) homePress else editorPress,
        LocalWide provides wideEditor(config.smallestScreenWidthDp, config.screenWidthDp),
    ) {
        TutorialHost(
            open, app.store, app.settings,
            homeFree = open == null && firstRun == null && app.startupChecked && !app.opening && !app.openingFiles && !app.recovering && app.editingTemplate == null && app.exportingFromList == null && PresetSharing.preset == null && app.recovered == null && app.imported.isEmpty() && !app.settingsOpen && Updates.answer == null && Updater.report == null && whatsNew == null,
            onOpen = { id -> run { app.openNow(id) } }, onCloseEditor = { scope.launch { app.closeEditor() } }, onChanged = { app.projectsChanged++ },
        )
    }
    }
}

@Composable
private fun DeskRecovery(offer: RecoveryOffer, answer: (restore: Boolean) -> Unit, later: () -> Unit) {
    DeskModal(later, 480.dp, dismissOnScrim = false) {
        Text(stringResource(R.string.absentmotion_closed_unexpectedly), Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 24.dp), color = Am.Navy, fontSize = 18.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        Text(
            stringResource(R.string.safety_recovery_body, offer.title.ifBlank { stringResource(R.string.recovery_your_project) }),
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 8.dp), color = Am.HomeInk, fontSize = 14.sp, lineHeight = 20.sp,
        )
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(20.dp), androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp, Alignment.End)) {
            DeskButton(stringResource(R.string.discard), { answer(false) })
            DeskButton(stringResource(R.string.restore), { answer(true) }, primary = true, minWidth = 92.dp)
        }
    }
}

private class CopyDropTarget(component: java.awt.Component, inner: java.awt.dnd.DropTarget) :
    java.awt.dnd.DropTarget(component, inner.defaultActions, CopyDrop(inner), true)

private class CopyDrop(private val inner: java.awt.dnd.DropTarget) : java.awt.dnd.DropTargetListener {
    private fun action(drop: Int, source: Int) = if (source and java.awt.dnd.DnDConstants.ACTION_COPY != 0) java.awt.dnd.DnDConstants.ACTION_COPY else drop
    private fun copy(e: java.awt.dnd.DropTargetDragEvent) = java.awt.dnd.DropTargetDragEvent(e.dropTargetContext, e.location, action(e.dropAction, e.sourceActions), e.sourceActions)
    override fun dragEnter(e: java.awt.dnd.DropTargetDragEvent) = inner.dragEnter(copy(e))
    override fun dragOver(e: java.awt.dnd.DropTargetDragEvent) = inner.dragOver(copy(e))
    override fun dropActionChanged(e: java.awt.dnd.DropTargetDragEvent) = inner.dropActionChanged(copy(e))
    override fun dragExit(e: java.awt.dnd.DropTargetEvent) = inner.dragExit(e)
    override fun drop(e: java.awt.dnd.DropTargetDropEvent) =
        inner.drop(java.awt.dnd.DropTargetDropEvent(e.dropTargetContext, e.location, action(e.dropAction, e.sourceActions), e.sourceActions, e.isLocalTransfer))
}

fun copyDrops(window: java.awt.Window) {
    fun all(c: java.awt.Component): Sequence<java.awt.Component> = sequenceOf(c) + ((c as? java.awt.Container)?.components.orEmpty().asSequence().flatMap(::all))
    for (c in all(window).toList()) {
        val target = c.dropTarget ?: continue
        if (target !is CopyDropTarget) CopyDropTarget(c, target)
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private class DeskDrop(private val app: DeskAppState, private val run: (suspend () -> Unit) -> Unit) : androidx.compose.ui.draganddrop.DragAndDropTarget {
    private val zone = DropZone

    private val androidx.compose.ui.draganddrop.DragAndDropEvent.at: Offset get() = dropPosition

    override fun onMoved(event: androidx.compose.ui.draganddrop.DragAndDropEvent) {
        if (app.editor == null) return
        zone.outside = true
        zone.at = event.at
    }

    override fun onExited(event: androidx.compose.ui.draganddrop.DragAndDropEvent) = leave()

    override fun onEnded(event: androidx.compose.ui.draganddrop.DragAndDropEvent) = leave()

    private fun leave() {
        if (!zone.outside) return
        zone.outside = false
        zone.at = androidx.compose.ui.geometry.Offset.Unspecified
    }

    override fun onDrop(event: androidx.compose.ui.draganddrop.DragAndDropEvent): Boolean {
        leave()
        val at = event.at
        val toLibrary = zone.library.contains(at)
        val frame = if (toLibrary) null else zone.frameAt(at)
        val slot = if (frame == null) null else zone.slotAt(at)
        val dropped = event.droppedFiles()
        if (dropped.isEmpty()) {
            val editor = app.editor ?: return false
            val incoming = DeskTransfer.read(event.fileTransfer(), mediaInbox(app.context))?.takeIf { !it.empty } ?: return false
            MediaPicks.drop(editor.projectId, incoming, frame, !toLibrary, slot)
            return true
        }
        val files = app.takePalettes(dropped)
        if (files.isEmpty()) return true
        run {
            val remaining = app.takeEffectFiles(files.map(Uri::fromFile)).toSet()
            val regular = files.filter { Uri.fromFile(it) in remaining }
            if (regular.isEmpty()) return@run
            DeskLibrary.remember(regular)
            if (app.editor == null) {
                if (regular.all(DeskOpen::isProject)) app.importFiles(regular.map(Uri::fromFile)) else app.openFiles(regular)
            } else {
                val (projects, media) = regular.partition { DeskOpen.isProject(it) && !DeskOpen.isLayerImport(it) }
                if (projects.isNotEmpty()) app.importFiles(projects.map(Uri::fromFile))
                if (media.isNotEmpty() && !toLibrary) {
                    frame?.let { f -> app.editor?.frame = f }
                    app.queueMedia(media.map(Uri::fromFile))
                    MediaPicks.slot = slot
                }
            }
        }
        return true
    }
}

@Composable
private fun ToastHost(modifier: Modifier) {
    val toast = Toast.current.value ?: return
    LaunchedEffect(toast) {
        delay(if (toast.duration == Toast.LENGTH_LONG) 3500 else 2000)
        Toast.done(toast)
    }
    ToastPill(toast.text.toString(), modifier.padding(bottom = 48.dp))
}

private const val CacheKeepMs = 30L * 24 * 60 * 60 * 1000

internal fun trimDeskCache(cache: File, now: Long = System.currentTimeMillis()): Int {
    val root = cache.toPath()
    val proxies = root.resolve("proxies")
    fun old(path: java.nio.file.Path) = runCatching { now - java.nio.file.Files.getLastModifiedTime(path, java.nio.file.LinkOption.NOFOLLOW_LINKS).toMillis() > CacheKeepMs }.getOrDefault(false)
    val stale = ArrayList<java.nio.file.Path>()
    java.nio.file.Files.walkFileTree(root, object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
        override fun preVisitDirectory(dir: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes) =
            if (dir != root && (attrs.isOther || attrs.isSymbolicLink || dir.startsWith(proxies))) java.nio.file.FileVisitResult.SKIP_SUBTREE
            else java.nio.file.FileVisitResult.CONTINUE
        override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
            if (attrs.isRegularFile && !attrs.isOther && !attrs.isSymbolicLink && old(file)) stale.add(file)
            return java.nio.file.FileVisitResult.CONTINUE
        }
        override fun visitFileFailed(file: java.nio.file.Path, exc: java.io.IOException) = java.nio.file.FileVisitResult.CONTINUE
    })
    return stale.count { runCatching { java.nio.file.Files.deleteIfExists(it) }.getOrDefault(false) }
}
