package app.absentmotion.ui.home

import app.absentmotion.ios.fromSwift
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import app.absentmotion.R
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.engine.EngineThread
import app.absentmotion.ios.IosAppState
import app.absentmotion.ios.picture
import app.absentmotion.ios.screenScope
import app.absentmotion.library.COMMUNITY_COUNTS_TTL_MS
import app.absentmotion.library.CommunityClient
import app.absentmotion.library.CommunityEffectContent
import app.absentmotion.library.CommunityIndex
import app.absentmotion.library.CommunityItem
import app.absentmotion.library.CommunityKind
import app.absentmotion.library.CommunitySort
import app.absentmotion.library.communityDays
import app.absentmotion.library.communityMatches
import app.absentmotion.library.installedIn
import app.absentmotion.tools.custom.Review
import java.io.File
import java.text.Collator
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import platform.UIKit.UIImage

class CardThumb(val still: UIImage?, val file: String?)

class TagCount(val tag: String, val count: Int)

class DayGroup(val label: String, val items: List<CommunityItem>)

class ThemeColours(val previewBg: Int, val topBar: Int, val accent: Int, val timelineBg: Int, val layerBar: Int, val textBar: Int, val audioBar: Int)

class RenderedTiles(val pictures: Map<String, UIImage>)

class CommunityHost(private val app: IosAppState) {
    private val scope = screenScope()
    private val context = app.context
    private val prefs = context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
    private val browse = sessionBrowse
    private val thumbs = HashMap<String, ImageBitmap?>()
    private val files = HashMap<String, String>()
    private val keeper = ThumbKeeper(thumbs, files)
    private var connectedAt by mutableLongStateOf(communityConnectedAt(prefs))
    val client = CommunityClient(context.cacheDir)

    var index by mutableStateOf(sessionIndex)
        private set
    var loading by mutableStateOf(sessionIndex == null)
        private set
    var failed by mutableStateOf(false)
        private set
    var refused by mutableStateOf(false)
        private set
    var attempt by mutableIntStateOf(0)
        private set
    var counts by mutableStateOf(emptyMap<String, Long>())
        private set
    var toolReview by mutableStateOf<Review?>(null)
    var shareHidden by mutableStateOf(prefs.getBoolean(SHARE_CARD_HIDDEN, false))
        private set
    val form: String = COMMUNITY_FORM

    var query: String
        get() = browse.query
        set(value) { browse.query = value }
    val newest: Boolean get() = browse.sort == CommunitySort.Newest
    val include: Set<String> get() = browse.include
    val exclude: Set<String> get() = browse.exclude
    val filtered: Boolean get() = browse.filtered
    val categoryCount: Int = CommunityCategory.entries.size
    val allowed: Boolean get() = communityAllowed(communityPersisted(connectedAt))
    val tooNew: Boolean get() = index?.tooNew == true
    val polling: Boolean get() = allowed && index?.let { !it.tooNew && it.items.any { item -> item.asset != null } } == true

    init { communityRestore(communityPersisted(connectedAt)) }

    fun stop() = scope.cancel()

    fun hideShare() {
        shareHidden = true
        prefs.edit().putBoolean(SHARE_CARD_HIDDEN, true).apply()
    }

    fun sortBy(newest: Boolean) { browse.sort = if (newest) CommunitySort.Newest else CommunitySort.Title }

    fun clear() = browse.clear()

    fun cycle(tag: String) = browse.cycle(tag)

    fun dropTag(tag: String) {
        browse.include -= tag
        browse.exclude -= tag
    }

    fun categoryLabel(page: Int): Int = CommunityCategory.entries[page].labelRes

    fun sortable(page: Int): Boolean = CommunityCategory.entries[page].kind != null

    fun byDay(page: Int): Boolean = CommunityCategory.entries[page].kind == null

    fun items(page: Int): List<CommunityItem> {
        val current = index ?: return emptyList()
        val kind = CommunityCategory.entries[page].kind
        return if (kind == null) current.items.filter { it.kind != CommunityKind.Brush } else current.items.filter { it.kind == kind }
    }

    fun matches(page: Int): List<CommunityItem> = communityMatches(items(page), browse.query, browse.sort, browse.include, browse.exclude)

    fun tags(page: Int): List<TagCount> {
        val sorted = items(page).flatMap { it.tags.distinct() }.groupingBy { it }.eachCount().toSortedMap(Collator.getInstance())
        return sorted.map { (tag, count) -> TagCount(tag, count) }
    }

    fun days(items: List<CommunityItem>): List<DayGroup> {
        val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(Locale.getDefault())
        return communityDays(items, ZoneId.systemDefault()).map { (day, list) -> DayGroup(day.format(format), list) }
    }

    fun key(item: CommunityItem): String = "${item.kind.id}/${item.name}"

    fun count(item: CommunityItem): Long? = item.asset?.let(counts::get)

    @Throws(Exception::class)
    suspend fun load(): Unit = fromSwift {
        if (!allowed) return@fromSwift
        val cached = sessionIndex
        if (cached != null) {
            index = cached
            loading = false
            failed = false
            return@fromSwift
        }
        loading = true
        failed = false
        refused = false
        val loaded = fetchCommunityIndex(client, context)
        refused = loaded.refused
        val fetched = loaded.index
        if (fetched != null) {
            index = fetched
            failed = false
        } else {
            failed = true
        }
        loading = false
    }

    @Throws(Exception::class)
    suspend fun poll(): Unit = fromSwift {
        while (true) {
            try {
                counts = runInterruptible(Dispatchers.IO) { client.downloadCounts() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            delay(COMMUNITY_COUNTS_TTL_MS)
        }
    }

    fun connect() { connectedAt = communityConnect(prefs) }

    fun again() {
        failed = false
        loading = true
        attempt++
    }

    fun retry() {
        sessionIndex = null
        again()
    }

    fun shown(item: CommunityItem) = keeper.shown(item.thumbKey)

    fun hidden(item: CommunityItem) = keeper.hidden(item.thumbKey)

    @Throws(Exception::class)
    suspend fun thumb(item: CommunityItem): CardThumb = fromSwift {
        val key = item.thumbKey
        if (!thumbs.containsKey(key)) {
            loadCommunityThumb(item, client, { app.engine }, context).onSuccess { (still, file) ->
                file?.let { files[key] = it }
                thumbs[key] = still
            }.onFailure { thumbs[key] = null }
        }
        CardThumb(thumbs[key]?.picture(), files[key])
    }

    @Throws(Exception::class)
    suspend fun toolLogo(item: CommunityItem): ImageVector? = fromSwift { communityToolLogo(item, context) }

    @Throws(Exception::class)
    suspend fun theme(item: CommunityItem): ThemeColours? = fromSwift {
        communityThemePalette(item, context)?.let {
            ThemeColours(it.PreviewBg.toArgb(), it.TopBar.toArgb(), it.Accent.toArgb(), it.TimelineBg.toArgb(), it.LayerBar.toArgb(), it.TextBar.toArgb(), it.AudioBar.toArgb())
        }
    }

    @Throws(Exception::class)
    suspend fun effectFile(item: CommunityItem, relative: String): String? = fromSwift { effectPictureFile(client, item, relative) }

    fun reviewed(file: File, item: CommunityItem) {
        scope.launch { reviewCommunityTool(context, file, item)?.let { toolReview = it } }
    }

    fun importFile(file: File) {
        scope.launch { app.importFiles(listOf(android.net.Uri.fromFile(file))) }
    }

    fun effect(file: File, item: CommunityItem) {
        scope.launch { app.addedEffects.pickCommunity(file, item) }
    }

    fun presetBundle(file: File) {
        scope.launch { addCommunityPresetFile(context, file, app.addedEffects) }
    }

    fun applyTheme(file: File) {
        scope.launch { applyCommunityTheme(context, file) { app.settings.importTheme(it) } }
    }
}

class CommunityItemHost(
    private val context: android.content.Context,
    val item: CommunityItem,
    private val client: CommunityClient,
    private val engine: EngineThread,
    private val onDismiss: () -> Unit,
    private val onImport: ((File) -> Unit)?,
    private val onEffect: ((File) -> Unit)?,
    private val onPresetBundle: ((File) -> Unit)?,
    private val onTool: ((File) -> Unit)?,
    private val onTheme: ((File) -> Unit)?,
) {
    private val scope = screenScope()
    private var active by mutableStateOf<ActiveDownload?>(null)

    val downloading: Boolean get() = active != null
    val canAdd: Boolean get() = (item.kind != CommunityKind.Effect || onEffect != null) && (item.kind != CommunityKind.Theme || onTheme != null)
    val addLabel: Int get() = when (item.kind) {
        CommunityKind.Preset -> R.string.community_add_preset
        CommunityKind.Theme -> R.string.apply
        else -> R.string.community_add
    }

    fun installed(catalog: EffectCatalog?): Boolean = catalog != null && item.installedIn(catalog)

    fun stop() {
        val current = active ?: return
        current.cancelled.set(true)
        current.http.abort()
        current.job.cancel()
        active = null
    }

    fun close() {
        stop()
        onDismiss()
    }

    fun dispose() {
        stop()
        scope.cancel()
    }

    fun start() {
        if (active != null || !canAdd) return
        val http = TrustedHttp(app.absentmotion.library.communityDownloadSource(item))
        val cancelled = AtomicBoolean(false)
        val job = scope.launch {
            val me = coroutineContext.job
            try {
                val file = downloadCommunityItem(context, item, http, onPresetBundle != null)
                if (cancelled.get()) return@launch
                if (active?.job === me) active = null
                onDismiss()
                deliverCommunityItem(context, item, file, { onImport?.invoke(it) }, onEffect, onPresetBundle, onTool, onTheme)
            } catch (e: CancellationException) {
                if (active?.job === me) active = null
                throw e
            } catch (e: Exception) {
                if (active?.job === me) active = null
                if (!cancelled.get()) communityFailure(context, e, if (item.kind == CommunityKind.Effect) R.string.added_effect_community_unreachable else R.string.community_download_failed)
            }
        }
        if (!job.isCompleted) active = ActiveDownload(http, job, cancelled)
    }

    @Throws(Exception::class)
    suspend fun hero(): UIImage? = fromSwift { communityHero(item, client, context)?.picture() }

    @Throws(Exception::class)
    suspend fun toolLogo(): ImageVector? = fromSwift { communityToolLogo(item, context) }

    @Throws(Exception::class)
    suspend fun theme(): ThemeColours? = fromSwift {
        communityThemePalette(item, context)?.let {
            ThemeColours(it.PreviewBg.toArgb(), it.TopBar.toArgb(), it.Accent.toArgb(), it.TimelineBg.toArgb(), it.LayerBar.toArgb(), it.TextBar.toArgb(), it.AudioBar.toArgb())
        }
    }

    @Throws(Exception::class)
    suspend fun rendered(): RenderedTiles? = fromSwift {
        communityRendered(item, client, { engine }, context)?.let { map -> RenderedTiles(map.mapNotNull { (id, bitmap) -> bitmap?.picture()?.let { id to it } }.toMap()) }
    }

    @Throws(Exception::class)
    suspend fun effectFile(relative: String): String? = fromSwift { effectPictureFile(client, item, relative) }

    val hasPackLogo: Boolean get() = item.kind == CommunityKind.Effect && (item.name == "toji-motion" || item.name == "ultra-motion")
}

class CommunityPackHost(
    private val context: android.content.Context,
    val name: String,
    val title: String,
    val packs: List<CommunityItem>,
    private val client: CommunityClient,
    private val onDismiss: () -> Unit,
    private val onBundle: ((List<Pair<CommunityItem, File>>) -> Unit)?,
) {
    private val scope = screenScope()
    private var active by mutableStateOf<ActiveDownload?>(null)
    private var activeHttp: TrustedHttp? = null

    val downloading: Boolean get() = active != null
    val canAdd: Boolean get() = onBundle != null
    val totalBytes: Long = packs.sumOf { it.bytes }
    val tags: List<String> = packs.flatMap { it.tags }.distinct()
    val effects: List<Pair<CommunityItem, CommunityEffectContent>> = packs.flatMap { pack -> pack.contents.map { pack to it } }
    val total: Int = packs.sumOf { it.contents.size }
    val parts: String = packs.joinToString(", ") { "${it.title.ifEmpty { it.name }} (${it.contents.size})" }

    fun installed(catalog: EffectCatalog?): Boolean = catalog != null && packs.all { it.installedIn(catalog) }

    fun stop() {
        val current = active ?: return
        current.cancelled.set(true)
        activeHttp?.abort()
        current.http.abort()
        current.job.cancel()
        active = null
        activeHttp = null
    }

    fun close() {
        stop()
        onDismiss()
    }

    fun dispose() {
        stop()
        scope.cancel()
    }

    fun start(catalog: EffectCatalog?) {
        val missing = if (catalog == null) packs else packs.filterNot { it.installedIn(catalog) }
        val targets = if (missing.isNotEmpty()) missing else packs
        val deliver = onBundle
        if (active != null || deliver == null || targets.isEmpty()) return
        val cancelled = AtomicBoolean(false)
        val initial = TrustedHttp(app.absentmotion.library.communityDownloadSource(targets.first()))
        activeHttp = initial
        val job = scope.launch {
            val me = coroutineContext.job
            try {
                val downloaded = downloadCommunityPacks(context, targets, initial, { activeHttp = it }, cancelled)
                if (cancelled.get()) return@launch
                if (active?.job === me) active = null
                onDismiss()
                deliver(downloaded)
            } catch (e: CancellationException) {
                if (active?.job === me) active = null
                throw e
            } catch (e: Exception) {
                if (active?.job === me) active = null
                if (!cancelled.get()) communityFailure(context, e, R.string.added_effect_community_unreachable)
            }
        }
        if (!job.isCompleted) active = ActiveDownload(initial, job, cancelled)
    }

    @Throws(Exception::class)
    suspend fun hero(): UIImage? = fromSwift { communityPackLogo(context, name)?.picture() }

    @Throws(Exception::class)
    suspend fun effectFile(item: CommunityItem, relative: String): String? = fromSwift { effectPictureFile(client, item, relative) }
}
