package app.absentmotion.ui.home

import android.content.Desk
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.absentmotion.R
import app.absentmotion.export.MediaStoreExport
import app.absentmotion.export.formatBytes
import app.absentmotion.ios.IosAppState
import app.absentmotion.ios.screenScope
import app.absentmotion.platform.Toast
import app.absentmotion.tools.LinkInfo
import app.absentmotion.tools.LinkKind
import app.absentmotion.tools.MediaLink
import app.absentmotion.tools.Quality
import app.absentmotion.tools.SaveMode
import app.absentmotion.tools.SavedMedia
import app.absentmotion.tools.VideoDownloader
import app.absentmotion.tools.defaultQuality
import app.absentmotion.tools.findMediaLink
import app.absentmotion.tools.qualities
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object DownloaderAddOn {
    private val context get() = Desk.context
    private val scope = screenScope()
    var ready by mutableStateOf(VideoDownloader.installed(Desk.context))
        private set
    var getting by mutableIntStateOf(-1)
        private set
    var problem by mutableIntStateOf(0)
        private set
    var bytes by mutableStateOf(0L)
        private set
    val megabytes: Int get() = (VideoDownloader.downloadBytes / (1024f * 1024f)).roundToInt()
    val size: String get() = formatBytes(VideoDownloader.downloadBytes)
    val supported: String get() = SiteSupport.filter { it.second == null }.joinToString(", ") { it.first.title }
    val partly: List<PartlySupported> get() = SiteSupport.mapNotNull { (site, reason) -> reason?.let { PartlySupported(site.title, it) } }

    fun measure() {
        scope.launch { bytes = withContext(Dispatchers.IO) { VideoDownloader.storedBytes(context) } }
    }

    fun remove() {
        VideoDownloader.remove(context)
        ready = false
    }

    fun get(tell: Boolean) {
        if (getting >= 0) return
        getting = 0
        problem = 0
        scope.launch {
            try {
                VideoDownloader.install(context) { fraction -> getting = (fraction * 100).toInt().coerceIn(0, 100) }
                ready = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = problem(e).takeIf { it != R.string.downloader_error_unknown } ?: R.string.downloader_engine_failed
                if (tell) Toast.makeText(context, context.getString(problem), Toast.LENGTH_LONG).show()
            } finally {
                getting = -1
            }
        }
    }
}

class PartlySupported(val site: String, val reason: Int)

class DownloaderWork(private val app: IosAppState?) {
    private val context = Desk.context
    private val scope = screenScope()
    private var job: Job? = null
    private var checking: Job? = null
    private var info by mutableStateOf<LinkInfo?>(null)
    private var link by mutableStateOf<MediaLink?>(null)
    private var options by mutableStateOf<List<Quality>>(emptyList())
    private var saved by mutableStateOf<List<SavedMedia>>(emptyList())
    private var linkProblem by mutableIntStateOf(0)
    private var saveProblem by mutableIntStateOf(0)
    private var creating = false
    var text by mutableStateOf("")
        private set
    var pasteMissed by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set
    var save by mutableIntStateOf(0)
        private set
    var choice by mutableIntStateOf(-1)
        private set
    var percent by mutableIntStateOf(-1)
        private set

    val running: Boolean get() = percent >= 0
    val known: Boolean get() = link != null
    val pictures: Boolean get() = info?.pictures ?: (link?.kind?.pictures == true)
    private val single: Boolean get() = info?.items?.size == 1
    val oneItem: Boolean get() = info == null || single
    val canStart: Boolean get() = DownloaderAddOn.ready && info != null && (pictures || !single || options.isNotEmpty())
    val qualityNames: List<String> get() = if (single) options.map { it.label(context) } else emptyList()
    val qualityHint: Int get() = if (info != null && !single) R.string.downloader_quality_each else if (info != null || linkProblem != 0) R.string.downloader_quality_none else R.string.downloader_quality_later
    val warns: Boolean get() = linkProblem != 0
    val title: String get() = info?.title?.takeIf { it.isNotBlank() } ?: link?.site?.title ?: ""
    val status: String
        get() {
            val link = link ?: return context.getString(if (text.isBlank()) R.string.downloader_waiting else R.string.downloader_unknown)
            val info = info
            return when {
                linkProblem != 0 -> context.getString(linkProblem)
                busy -> context.getString(R.string.downloader_checking)
                !DownloaderAddOn.ready -> context.getString(R.string.downloader_get_engine_first)
                info != null -> listOfNotNull(
                    link.site.title,
                    if (info.items.size > 1) context.getString(R.string.downloader_items, info.items.size) else context.getString(link.kind.label),
                    duration(info.first?.durationSeconds ?: 0.0).takeIf { info.items.size == 1 },
                ).joinToString(" · ")
                else -> context.getString(link.kind.label)
            }
        }
    val finished: Boolean get() = saved.isNotEmpty()
    val savedAny: Uri? get() = saved.firstOrNull()?.uri
    val savedPicture: Uri? get() = saved.firstOrNull { !it.mime.startsWith("audio/") }?.uri
    val failed: String? get() = if (saveProblem == 0) null else context.getString(saveProblem)
    val savedText: String
        get() {
            val store = MediaStoreExport(context)
            val folders = saved.map { folderOf(store, it) }.distinct().joinToString(" · ")
            return if (saved.size == 1) context.getString(R.string.compress_saved_to, folders) else context.getString(R.string.downloader_saved_many, saved.size, folders)
        }

    fun type(next: String) {
        if (running || next == text) return
        text = next
        pasteMissed = false
        val found = findMediaLink(next)
        if (found?.url == link?.url) return
        link = found
        look()
    }

    fun paste(copied: String) {
        val found = findMediaLink(copied)
        if (found != null) type(found.url)
        pasteMissed = found == null
    }

    fun look() {
        checking?.cancel()
        info = null
        picture = null
        linkProblem = 0
        busy = false
        forgetResult()
        choose()
        val link = link ?: return
        if (!DownloaderAddOn.ready) return
        if (link.kind == LinkKind.Playlist) {
            linkProblem = R.string.downloader_error_playlist
            return
        }
        checking = scope.launch {
            delay(350)
            busy = true
            try {
                val found = VideoDownloader.check(context, link.url)
                info = found
                busy = false
                choose()
                picture = VideoDownloader.thumbnail(found.thumbnails)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                linkProblem = problem(e)
                busy = false
            }
        }
    }

    fun warmUp() {
        if (!DownloaderAddOn.ready) return
        scope.launch {
            VideoDownloader.warmUp(context)
            VideoDownloader.updateIfDue(context)
        }
    }

    private fun choose() {
        val mode = SaveMode.entries[save]
        options = info?.takeIf { single }?.let { qualities(it.items.first(), mode, VideoDownloader.av1Hardware) }.orEmpty()
        choice = defaultQuality(options, mode)
    }

    private fun forgetResult() {
        saved = emptyList()
        saveProblem = 0
    }

    fun saveAs(index: Int) {
        if (running) return
        save = index
        forgetResult()
        choose()
    }

    fun pick(index: Int) {
        if (running) return
        choice = index
        forgetResult()
    }

    fun start() {
        val info = info ?: return
        val url = link?.url ?: return
        if (running) return
        percent = 0
        forgetResult()
        job = scope.launch {
            try {
                saved = VideoDownloader.download(context, url, info, SaveMode.entries[save], choice) { fraction -> percent = (fraction * 100).toInt().coerceIn(0, 100) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                saveProblem = problem(e)
            } finally {
                percent = -1
            }
        }
    }

    fun cancel() { job?.cancel() }

    fun newProject(open: (String) -> Unit) {
        val app = app ?: return
        val media = saved.firstOrNull { !it.mime.startsWith("audio/") } ?: return
        if (creating) return
        creating = true
        scope.launch {
            try {
                val id = try { projectFrom(context, app.store, app.settings, media) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                if (id == null) Toast.makeText(context, context.getString(R.string.home_create_project_failed), Toast.LENGTH_LONG).show() else open(id)
            } finally {
                creating = false
            }
        }
    }

    fun close() = scope.cancel()
}
