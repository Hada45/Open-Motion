package app.absentmotion.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.engine.EngineThread
import app.absentmotion.export.formatBytes
import app.absentmotion.library.CommunityOrigin
import app.absentmotion.library.CommunityClient
import app.absentmotion.library.communityThemeText
import app.absentmotion.ui.theme.ThemeError
import app.absentmotion.library.CommunityDamagedException
import app.absentmotion.library.COMMUNITY_COUNTS_TTL_MS
import app.absentmotion.library.communityDownloadSource
import app.absentmotion.library.CommunityIndex
import app.absentmotion.library.CommunityItem
import app.absentmotion.library.installedIn
import app.absentmotion.library.coverContent
import androidx.compose.runtime.collectAsState
import app.absentmotion.library.CommunityItemUnavailable
import app.absentmotion.library.CommunityWriteException
import app.absentmotion.platform.MobileDataRefused
import app.absentmotion.library.CommunityKind
import app.absentmotion.ui.editor.effects.AddedEffectDialogs
import app.absentmotion.ui.editor.effects.AddedEffectImport
import app.absentmotion.library.CommunitySort
import app.absentmotion.library.MediaAccess
import app.absentmotion.library.PresetStore
import app.absentmotion.library.addCommunityPreset
import app.absentmotion.library.communityDays
import app.absentmotion.library.communityMatches
import app.absentmotion.media.pictureSample
import app.absentmotion.platform.BitmapFactory
import app.absentmotion.platform.EffectPicture
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.PlatformFeatures
import app.absentmotion.platform.Toast
import app.absentmotion.platform.asImageBitmap
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.editor.SearchField
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.ThemeFade
import java.io.File
import java.text.NumberFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

internal var sessionIndex: CommunityIndex? = null
internal val communityFiles = EffectCatalog(open = { File(it).inputStream() })
private var sessionAllowedState by mutableStateOf(false)
private var sessionExplicitlyCleared = false
internal var sessionAllowed: Boolean
    get() = sessionAllowedState
    set(value) {
        sessionAllowedState = value
        sessionExplicitlyCleared = !value
    }
private const val COMMUNITY_CONNECTED_AT_KEY = "communityConnectedAt"
private const val COMMUNITY_CONNECTED_TTL_MS = 24L * 60 * 60 * 1000L

internal fun communityConnectedAt(prefs: android.content.SharedPreferences): Long = prefs.getLong(COMMUNITY_CONNECTED_AT_KEY, 0L)

internal fun communityPersisted(connectedAt: Long): Boolean = connectedAt > 0L && System.currentTimeMillis() - connectedAt < COMMUNITY_CONNECTED_TTL_MS

internal fun communityRestore(persisted: Boolean) {
    if (persisted && !sessionExplicitlyCleared && !sessionAllowedState) sessionAllowedState = true
}

internal fun communityAllowed(persisted: Boolean): Boolean = sessionAllowed || (persisted && !sessionExplicitlyCleared)

internal fun communityConnect(prefs: android.content.SharedPreferences): Long {
    val now = System.currentTimeMillis()
    prefs.edit().putLong(COMMUNITY_CONNECTED_AT_KEY, now).apply()
    sessionAllowed = true
    return now
}

internal suspend fun downloadCommunityItem(context: app.absentmotion.platform.Context, item: CommunityItem, http: TrustedHttp, hasBundleHandler: Boolean): File =
    withContext(Dispatchers.IO) {
        val downloaded = runInterruptible { CommunityClient(context.cacheDir) { http }.download(item) }
        if (item.kind == CommunityKind.Preset) {
            if (downloaded.extension != "absproj") addCommunityPreset(downloaded, PresetStore(context), MediaAccess.forApp(context), runCatching { app.absentmotion.compat.EffectMigration.read(context) }.getOrNull())
            else if (!hasBundleHandler) app.absentmotion.library.addPresetBundle(context, downloaded)
        }
        downloaded
    }

internal fun deliverCommunityItem(
    context: app.absentmotion.platform.Context,
    item: CommunityItem,
    file: File,
    onImport: (File) -> Unit,
    onEffect: ((File) -> Unit)?,
    onPresetBundle: ((File) -> Unit)?,
    onTool: ((File) -> Unit)?,
    onTheme: ((File) -> Unit)?,
) {
    when (item.kind) {
        CommunityKind.Bundle -> onImport(file)
        CommunityKind.Effect -> onEffect?.invoke(file)
        CommunityKind.Preset -> {
            if (file.extension == "absproj" && onPresetBundle != null) onPresetBundle(file)
            else Toast.makeText(context, context.getString(R.string.community_added_preset), Toast.LENGTH_SHORT).show()
        }
        CommunityKind.Brush -> {}
        CommunityKind.Tool -> onTool?.invoke(file)
        CommunityKind.Theme -> onTheme?.invoke(file)
    }
}

internal fun communityFailure(context: app.absentmotion.platform.Context, e: Exception, fallback: Int) {
    val reason = when (e) {
        is CommunityDamagedException -> R.string.community_download_damaged
        is MobileDataRefused -> R.string.mobile_data_refused
        is CommunityItemUnavailable -> R.string.added_effect_community_unavailable
        is CommunityWriteException -> R.string.added_effect_save_failed
        else -> fallback
    }
    Toast.makeText(context, context.getString(reason), Toast.LENGTH_LONG).show()
}

internal suspend fun downloadCommunityPacks(
    context: app.absentmotion.platform.Context,
    targets: List<CommunityItem>,
    first: TrustedHttp,
    next: (TrustedHttp) -> Unit,
    cancelled: AtomicBoolean,
): List<Pair<CommunityItem, File>> = withContext(Dispatchers.IO) {
    targets.mapIndexed { idx, item ->
        val http = if (idx == 0) first else TrustedHttp(communityDownloadSource(item)).also(next)
        if (cancelled.get()) throw CancellationException()
        val downloaded = runInterruptible { CommunityClient(context.cacheDir) { http }.download(item) }
        item to downloaded
    }
}

internal class CommunityLoaded(val index: CommunityIndex?, val refused: Boolean)

internal suspend fun fetchCommunityIndex(client: CommunityClient, context: app.absentmotion.platform.Context): CommunityLoaded {
    var refused = false
    val fetched = withContext(Dispatchers.IO) {
        try {
            client.index()
        } catch (e: CancellationException) {
            throw e
        } catch (_: MobileDataRefused) {
            refused = true
            null
        } catch (_: Exception) {
            null
        }
    }
    if (fetched != null) {
        sessionIndex = fetched
        if (fetched.revokedTools.isNotEmpty()) {
            val revoked = withContext(Dispatchers.IO) { runCatching { app.absentmotion.tools.custom.ToolStore(context).revoke(fetched.revokedTools) }.getOrDefault(emptyList()) }
            if (revoked.isNotEmpty()) {
                revoked.forEach { app.absentmotion.tools.custom.ToolEffects.forget(context, it.key) }
                app.absentmotion.tools.custom.ToolsChanged.bump()
                Toast.makeText(context, context.getString(R.string.ctool_revoked_now, revoked.joinToString { it.manifest.name }), Toast.LENGTH_LONG).show()
            }
        }
    }
    return CommunityLoaded(fetched, refused)
}

internal suspend fun loadCommunityThumb(item: CommunityItem, client: CommunityClient, engine: (() -> EngineThread)?, context: app.absentmotion.platform.Context): Result<Pair<ImageBitmap?, String?>> =
    withRetries(3, 2000) { withContext(Dispatchers.IO) {
        try {
            val first = item.coverContent()
            val packLogo = bundledPackLogoBytes(context, item)
            val own = if (packLogo != null) packLogo else if (item.kind == CommunityKind.Effect) client.thumbnail(item) else null
            val file = if (own == null) first?.let { client.effectPicture(item, it.thumbnail, hero = false) } else null
            val bytes = when (item.kind) {
                CommunityKind.Bundle -> client.thumbnail(item)
                CommunityKind.Preset -> engine?.let { client.presetPicture(item, it()) }
                CommunityKind.Effect -> own ?: file?.readBytes() ?: engine?.let {
                    client.renderedEffectPictures(item, it(), context).let { rendered -> rendered[first?.id] ?: rendered.values.firstOrNull() }
                }
                CommunityKind.Brush, CommunityKind.Tool, CommunityKind.Theme -> null
            }
            val still = decodeCommunityThumb(bytes)
            if (bytes != null && still == null) {
                file?.delete()
                client.invalidateThumbnail(item)
                throw java.io.IOException("Corrupt thumbnail")
            }
            Result.success(still to file?.path)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    } }

internal suspend fun communityHero(item: CommunityItem, client: CommunityClient, context: app.absentmotion.platform.Context): ImageBitmap? {
    val packLogo = bundledPackLogoBytes(context, item)
    if (packLogo != null) return withContext(Dispatchers.IO) { decodeCommunityThumb(packLogo) }
    val rel = item.coverContent()?.hero
    if (item.thumbnail == null && rel == null) return null
    return withContext(Dispatchers.IO) {
        runCatching {
            decodeCommunityThumb(if (item.thumbnail != null) client.thumbnail(item) else client.effectPicture(item, checkNotNull(rel), hero = true)?.readBytes(), 1600)
        }.getOrNull()
    }
}

internal suspend fun communityRendered(item: CommunityItem, client: CommunityClient, engine: (() -> EngineThread)?, context: app.absentmotion.platform.Context): Map<String, ImageBitmap?>? {
    if (item.contents.all { it.thumbnail != null }) return null
    return withContext(Dispatchers.IO) {
        runCatching { engine?.let { client.renderedEffectPictures(item, it(), context).mapValues { (_, bytes) -> decodeCommunityThumb(bytes) } } }.getOrNull().orEmpty()
    }
}

internal suspend fun effectPictureFile(client: CommunityClient, item: CommunityItem, relative: String): String? =
    withContext(Dispatchers.IO) { runCatching { requireNotNull(client.effectPicture(item, relative, hero = false)).path }.getOrNull() }

internal suspend fun communityPackLogo(context: app.absentmotion.platform.Context, name: String): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching { context.assets.open("effect-packs/$name.png").use { it.readBytes() } }.getOrNull()?.let { decodeCommunityThumb(it) }
}

internal suspend fun communityToolLogo(item: CommunityItem, context: app.absentmotion.platform.Context): androidx.compose.ui.graphics.vector.ImageVector? =
    withContext(Dispatchers.IO) { runCatching { CommunityClient(context.cacheDir).thumbnail(item)?.decodeToString()?.let(app.absentmotion.tools.custom.ToolLogo::parse) }.getOrNull() }

internal suspend fun communityThemePalette(item: CommunityItem, context: app.absentmotion.platform.Context): app.absentmotion.ui.theme.Palette? =
    withContext(Dispatchers.IO) { runCatching { CommunityClient(context.cacheDir).themePreview(item).paletteFor(app.absentmotion.ui.theme.Themes.device) }.getOrNull() }

internal suspend fun reviewCommunityTool(context: app.absentmotion.platform.Context, file: File, item: CommunityItem): app.absentmotion.tools.custom.Review? {
    try {
        return withContext(Dispatchers.IO) { app.absentmotion.tools.custom.ToolStore(context).review(file, "community:" + item.name) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: app.absentmotion.tools.custom.ToolProblem) {
        Toast.makeText(context, e.text.resolve(context), Toast.LENGTH_LONG).show()
    } catch (_: OutOfMemoryError) {
        Toast.makeText(context, context.getString(R.string.ctool_too_big), Toast.LENGTH_LONG).show()
    } catch (_: Exception) {
        Toast.makeText(context, context.getString(R.string.community_download_failed), Toast.LENGTH_LONG).show()
    }
    return null
}

internal suspend fun applyCommunityTheme(context: app.absentmotion.platform.Context, file: File, apply: (String) -> Unit) {
    try {
        apply(withContext(Dispatchers.IO) { communityThemeText(file) })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Toast.makeText(context, (e as? ThemeError)?.text?.resolve(context) ?: context.getString(R.string.settings_theme_read_failed), Toast.LENGTH_LONG).show()
    }
}

internal suspend fun addCommunityPresetFile(context: app.absentmotion.platform.Context, file: File, importer: AddedEffectImport) {
    try {
        app.absentmotion.library.addPresetBundle(context, file, importer::confirmImported)
        Toast.makeText(context, context.getString(R.string.community_added_preset), Toast.LENGTH_SHORT).show()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        Toast.makeText(context, context.getString(R.string.community_download_failed), Toast.LENGTH_LONG).show()
    }
}

private fun bundledPackLogoBytes(context: android.content.Context, item: CommunityItem): ByteArray? {
    if (item.kind != CommunityKind.Effect) return null
    val name = item.name.takeIf { it == "toji-motion" || it == "ultra-motion" } ?: return null
    return runCatching { context.assets.open("effect-packs/$name.png").use { it.readBytes() } }.getOrNull()
}

internal class CommunityBrowseState {
    var query by mutableStateOf("")
    var sort by mutableStateOf(CommunitySort.Newest)
    var include by mutableStateOf(emptySet<String>())
    var exclude by mutableStateOf(emptySet<String>())
    fun clear() { query = ""; include = emptySet(); exclude = emptySet() }
    val filtered: Boolean get() = query.isNotBlank() || include.isNotEmpty() || exclude.isNotEmpty()
    fun cycle(tag: String) {
        when (tag) {
            in include -> { include -= tag; exclude += tag }
            in exclude -> exclude -= tag
            else -> include += tag
        }
    }
}

internal val sessionBrowse = CommunityBrowseState()

@Composable
internal fun CommunityBrowseControls(state: CommunityBrowseState, items: List<CommunityItem>, modifier: Modifier = Modifier, sortable: Boolean = true) {
    var sorting by remember { mutableStateOf(false) }
    var tagsOpen by remember { mutableStateOf(false) }
    val tags = remember(items) { items.flatMap { it.tags.distinct() }.groupingBy { it }.eachCount().toSortedMap(java.text.Collator.getInstance()) }
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SearchField(state.query, { state.query = it }, Modifier.weight(1f).heightIn(min = 48.dp),
                hint = stringResource(R.string.community_search), background = Am.Card, content = Am.Navy, faint = Am.HomeDim)
            Box {
                Box(Modifier.size(48.dp).alpha(if (sortable) 1f else 0.4f).clip(RoundedCornerShape(8.dp)).background(Am.Card).clickable(enabled = sortable) { sorting = true }, Alignment.Center) {
                    Icon(HomeIcons.ArrowDown, stringResource(R.string.sounds_sort), Modifier.size(22.dp), tint = Am.Navy)
                }
                DropdownMenu(sorting, { sorting = false }, containerColor = Am.Card) {
                    CommunitySort.entries.forEach { sort ->
                        DropdownMenuItem(
                            text = { Text(stringResource(if (sort == CommunitySort.Newest) R.string.sounds_order_newest else R.string.sounds_order_az), color = Am.Navy) },
                            leadingIcon = { Box(Modifier.size(24.dp)) { if (state.sort == sort) Icon(PanelIcons.Check, null, tint = Am.HomeAccent) } },
                            modifier = Modifier.semantics { selected = state.sort == sort },
                            onClick = { state.sort = sort; sorting = false }
                        )
                    }
                }
            }
            Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(Am.Card).clickable { tagsOpen = true }.padding(horizontal = 10.dp, vertical = 8.dp), Alignment.Center) {
                Text(stringResource(R.string.community_tags), color = Am.Navy, fontSize = 14.sp)
            }
        }
        if (state.include.isNotEmpty() || state.exclude.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (state.include + state.exclude).forEach { tag ->
                    val included = tag in state.include
                    val colour = if (included) Am.HomeAccent else Am.Warning
                    val remove = stringResource(R.string.community_remove_filter, tag)
                    Row(Modifier.clip(RoundedCornerShape(16.dp)).background(Am.Card)
                        .semantics { contentDescription = remove }
                        .clickable { state.include -= tag; state.exclude -= tag }.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(if (included) PanelIcons.Check else ChromeIcons.Minus, null, Modifier.size(14.dp), tint = colour)
                        Text(tag, color = colour, fontSize = 12.sp)
                        Icon(HomeIcons.Close, null, Modifier.size(12.dp), tint = colour)
                    }
                }
                Text(stringResource(R.string.community_clear), Modifier.clip(RoundedCornerShape(6.dp))
                    .clickable { state.include = emptySet(); state.exclude = emptySet() }.padding(10.dp), color = Am.Navy, fontSize = 13.sp)
            }
        }
    }
    if (tagsOpen) ToolSheet(stringResource(R.string.community_tags), { tagsOpen = false }, closeButton = true) {
        tags.forEach { (tag, count) ->
            val included = tag in state.include
            val excluded = tag in state.exclude
            val colour = if (included) Am.HomeAccent else if (excluded) Am.Warning else Am.Navy
            val status = if (included) stringResource(R.string.community_include_tag, tag) else if (excluded) stringResource(R.string.community_exclude_tag, tag) else tag
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                .semantics { stateDescription = status }.clickable { state.cycle(tag) }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(24.dp), Alignment.Center) {
                    if (included || excluded) Icon(if (included) PanelIcons.Check else ChromeIcons.Minus, null, tint = colour)
                }
                Text(tag, Modifier.weight(1f), color = colour, fontSize = 15.sp)
                Text(count.toString(), color = Am.HomeDim, fontSize = 14.sp)
            }
        }
    }
}

private val NewNeon = Brush.linearGradient(listOf(Color(0xFFFF7A1A), Color(0xFFFF2D95), Color(0xFFB84DFF)))

internal enum class CommunityCategory(val labelRes: Int, val kind: CommunityKind?) {
    New(R.string.community_filter_new, null),
    Projects(R.string.community_filter_projects, CommunityKind.Bundle),
    Presets(R.string.community_filter_presets, CommunityKind.Preset),
    Effects(R.string.community_filter_effects, CommunityKind.Effect),
    Tools(R.string.community_filter_tools, CommunityKind.Tool),
    Themes(R.string.community_filter_themes, CommunityKind.Theme)
}

internal class ActiveDownload(
    val http: TrustedHttp,
    val job: Job,
    val cancelled: AtomicBoolean
)

internal const val COMMUNITY_FORM = "https://submit.openmotionapp.my.id"

private enum class CommunityOriginFilter(val label: String) {
    All("Semua"),
    OpenMotion("Open Motion"),
    AbsentMotion("AbsentMotion"),
}

@Composable
private fun CommunityOriginFilterRow(selected: CommunityOriginFilter, onSelect: (CommunityOriginFilter) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        for (option in CommunityOriginFilter.entries) {
            val active = option == selected
            val shape = RoundedCornerShape(999.dp)
            Box(
                Modifier
                    .clip(shape)
                    .background(if (active) Am.AccentDeep else Am.Card)
                    .border(1.dp, if (active) Am.Accent else Am.HomeLine, shape)
                    .clickable(role = Role.RadioButton) { onSelect(option) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    option.label,
                    color = if (active) Am.Accent else Am.HomeMid,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CommunityShareCard(modifier: Modifier) {
    val links = LocalUriHandler.current
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE) }
    var hidden by remember { mutableStateOf(prefs.getBoolean(SHARE_CARD_HIDDEN, false)) }
    if (hidden) return
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(Am.Card).clickable { runCatching { links.openUri(COMMUNITY_FORM) } }
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.community_share_title), Modifier.weight(1f), color = Am.Navy, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(12.dp))
            Box(Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(14.dp)).background(Am.Navy).padding(horizontal = 14.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.community_share_button), color = Am.OnNavy, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.Bottom) {
            Text(stringResource(R.string.community_share_hint), Modifier.weight(1f), color = Am.HomeDim, fontSize = 12.sp, lineHeight = 16.sp)
            Text(
                stringResource(R.string.community_share_hide),
                Modifier.padding(start = 12.dp).clip(RoundedCornerShape(8.dp)).clickable {
                    hidden = true
                    prefs.edit().putBoolean(SHARE_CARD_HIDDEN, true).apply()
                }.padding(horizontal = 6.dp, vertical = 4.dp),
                color = Am.Navy, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            )
        }
    }
}

internal const val SHARE_CARD_HIDDEN = "communityShareHidden"

@Composable
private fun CommunityFormLine(modifier: Modifier = Modifier) {
    val links = LocalUriHandler.current
    Text(
        stringResource(R.string.community_form_line),
        modifier.clip(RoundedCornerShape(8.dp)).clickable { runCatching { links.openUri(COMMUNITY_FORM) } }.padding(horizontal = 8.dp, vertical = 6.dp),
        color = Am.Navy, fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
    )
}

@Composable
fun CommunityTab(modifier: Modifier, engine: (() -> EngineThread)? = null, onTheme: ((String) -> Unit)? = null, onImport: (File) -> Unit) {
    val browse = sessionBrowse
    val context = LocalContext.current
    val isDesktop = PlatformFeatures.desktop
    val scope = rememberCoroutineScope()
    val effectImport = remember(context, engine != null) { engine?.let { AddedEffectImport(context, it) } }
    val pager = rememberPagerState { CommunityCategory.entries.size }
    val client = remember(context) { CommunityClient(context.cacheDir) }
    var index by remember { mutableStateOf(sessionIndex) }
    var loading by remember { mutableStateOf(sessionIndex == null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<CommunityItem?>(null) }
    var originFilter by remember { mutableStateOf(CommunityOriginFilter.All) }
    var toolReview by remember { mutableStateOf<app.absentmotion.tools.custom.Review?>(null) }
    val thumbs = remember { mutableStateMapOf<String, ImageBitmap?>() }
    val files = remember { mutableStateMapOf<String, String>() }
    val keeper = remember { ThumbKeeper(thumbs, files) }
    val prefs = remember { context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE) }
    var connectedAt by remember { androidx.compose.runtime.mutableLongStateOf(communityConnectedAt(prefs)) }
    val persistedAllowed = communityPersisted(connectedAt)
    LaunchedEffect(persistedAllowed) { communityRestore(persistedAllowed) }
    val allowed = communityAllowed(persistedAllowed)
    var refused by remember { mutableStateOf(false) }

    LaunchedEffect(attempt, allowed) {
        if (!allowed) return@LaunchedEffect
        val cached = sessionIndex
        if (cached != null) {
            index = cached
            loading = false
            failed = false
            return@LaunchedEffect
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

    val current = index
    val pad = if (isDesktop) 24.dp else 16.dp
    val header: @Composable (List<CommunityItem>, Boolean) -> Unit = { items, sortable ->
        Spacer(Modifier.height(if (isDesktop) 16.dp else 8.dp))
        CommunityShareCard(Modifier.padding(horizontal = pad).fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        CommunityOriginFilterRow(originFilter, { originFilter = it }, Modifier.padding(horizontal = pad).fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        CommunityBrowseControls(browse, items, Modifier.padding(horizontal = pad).fillMaxWidth(), sortable)
        Spacer(Modifier.height(8.dp))
        CommunityCategoryBar(
            categories = CommunityCategory.entries,
            currentPage = pager.currentPage,
            pageOffset = { pager.currentPage + pager.currentPageOffsetFraction },
            onSelect = { category -> scope.launch { pager.animateScrollToPage(category.ordinal) } },
            modifier = Modifier.padding(horizontal = pad).widthIn(max = if (isDesktop) 640.dp else 420.dp).fillMaxWidth()
        )
        Spacer(Modifier.height(4.dp))
    }
    var counts by remember(client) { mutableStateOf(emptyMap<String, Long>()) }
    val loadCounts = allowed && current?.tooNew == false && current.items.any { it.asset != null }
    LaunchedEffect(client, loadCounts) {
        if (!loadCounts) return@LaunchedEffect
        while (true) {
            counts = runInterruptible(Dispatchers.IO) { client.downloadCounts() }
            delay(COMMUNITY_COUNTS_TTL_MS)
        }
    }
    when {
        !allowed -> CommunityErrorState(modifier, R.string.community_ask_title, R.string.community_ask_note, R.string.community_ask_button) {
            connectedAt = communityConnect(prefs)
        }

        loading -> Column(modifier.fillMaxSize()) {
            header(emptyList(), CommunityCategory.entries[pager.currentPage].kind != null)
            CommunitySkeletonGrid(pad)
        }

        failed && refused -> CommunityErrorState(modifier, R.string.community_ask_title, R.string.mobile_data_refused, R.string.community_ask_button) {
            failed = false
            loading = true
            attempt++
        }

        failed || current == null -> CommunityErrorState(modifier) {
            sessionIndex = null
            failed = false
            loading = true
            attempt++
        }

        current.tooNew -> CommunityMessageState(
            modifier = modifier,
            title = stringResource(R.string.community_too_new)
        )

        else -> {
            val visibleItems = remember(current.items, originFilter) {
                when (originFilter) {
                    CommunityOriginFilter.All -> current.items
                    CommunityOriginFilter.OpenMotion -> current.items.filter { it.origin == CommunityOrigin.OpenMotion }
                    CommunityOriginFilter.AbsentMotion -> current.items.filter { it.origin == CommunityOrigin.AbsentMotion }
                }
            }
            val itemsByKind = remember(visibleItems) { visibleItems.groupBy { it.kind } }
            fun itemsOf(category: CommunityCategory) = category.kind?.let { itemsByKind[it].orEmpty() } ?: visibleItems.filter { it.kind != CommunityKind.Brush }
            Column(modifier.fillMaxSize()) {
                header(itemsOf(CommunityCategory.entries[pager.currentPage]), CommunityCategory.entries[pager.currentPage].kind != null)
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    beyondViewportPageCount = 1,
                    verticalAlignment = Alignment.Top
                ) { page ->
                    val category = CommunityCategory.entries[page]
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val offset = (pager.currentPage - page) + pager.currentPageOffsetFraction
                                alpha = (1f - 0.6f * abs(offset)).coerceIn(0.4f, 1f)
                            }
                    ) {
                        CommunityItemsPage(
                            items = communityMatches(itemsOf(category), browse.query, browse.sort, browse.include, browse.exclude),
                            byDay = category.kind == null,
                            onClear = browse::clear.takeIf { browse.filtered },
                            pad = pad,
                            client = client,
                            engine = engine,
                            thumbs = thumbs,
                            files = files,
                            keeper = keeper,
                            counts = counts,
                            onSelect = { selected = it }
                        )
                    }
                }
            }
        }
    }

    selected?.let { item ->
        CommunityItemSheet(
            item = item,
            thumb = thumbs[item.thumbKey],
            client = client,
            engine = engine,
            count = item.asset?.let(counts::get),
            onDismiss = { selected = null },
            onImport = onImport,
            onEffect = effectImport?.let { importer ->
                { file -> scope.launch { importer.pickCommunity(file, item) } }
            },
            onTool = { file -> scope.launch { reviewCommunityTool(context, file, item)?.let { toolReview = it } } },
            onTheme = onTheme?.let { apply -> { file -> scope.launch { applyCommunityTheme(context, file, apply) } } },
            onPresetBundle = effectImport?.let { importer -> { file -> scope.launch { addCommunityPresetFile(context, file, importer) } } },
        )
    }
    effectImport?.let { AddedEffectDialogs(it) }
    toolReview?.let { review -> ToolReviewDialog(review) { toolReview = null } }
}

@Composable
internal fun ToolCommunityLogo(item: CommunityItem, modifier: Modifier, tint: androidx.compose.ui.graphics.Color = Am.Navy) {
    val context = LocalContext.current
    val logo by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.vector.ImageVector?>(null, item.thumbnail) {
        value = communityToolLogo(item, context)
    }
    Icon(logo ?: HomeIcons.ToolsTab, null, modifier, tint = tint)
}

@Composable
private fun ThemeCommunityPreview(item: CommunityItem, modifier: Modifier) {
    val context = LocalContext.current
    val palette by produceState<app.absentmotion.ui.theme.Palette?>(null, item.sha256) {
        value = communityThemePalette(item, context)
    }
    val p = palette ?: return
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(p.PreviewBg)
        drawRect(p.TopBar, size = Size(w, h * .14f))
        drawCircle(p.Accent, h * .1f, Offset(w * .5f, h * .33f))
        drawRect(p.TimelineBg, Offset(0f, h * .52f), Size(w, h * .48f))
        listOf(p.LayerBar to .78f, p.TextBar to .6f, p.AudioBar to .7f).forEachIndexed { i, (colour, length) ->
            drawRoundRect(colour, Offset(w * .08f, h * (.59f + i * .12f)), Size(w * length, h * .08f), CornerRadius(h * .02f, h * .02f))
        }
        drawRect(p.Accent, Offset(w * .45f, h * .54f), Size(h * .012f, h * .44f))
    }
}

@Composable
private fun CommunityErrorState(
    modifier: Modifier,
    title: Int = R.string.community_error_title,
    note: Int = R.string.community_error_note,
    button: Int = R.string.community_try_again,
    onRetry: () -> Unit,
) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 32.dp),
        Arrangement.Center,
        Alignment.CenterHorizontally
    ) {
        Icon(HomeIcons.CommunityTab, null, Modifier.size(40.dp), tint = Am.HomeMid)
        Text(
            text = stringResource(title),
            modifier = Modifier.padding(top = 14.dp),
            color = Am.Navy,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Text(
            text = stringResource(note),
            modifier = Modifier.padding(top = 8.dp),
            color = Am.HomeMid,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(18.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(Am.Navy)
                .deskPress(8.dp)
                .clickable(onClick = onRetry)
                .padding(horizontal = 20.dp, vertical = 10.dp),
            Alignment.Center
        ) {
            Text(
                text = stringResource(button),
                color = Am.OnNavy,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun CommunityMessageState(modifier: Modifier, title: String, note: String? = null) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 32.dp),
        Arrangement.Center,
        Alignment.CenterHorizontally
    ) {
        Icon(HomeIcons.CommunityTab, null, Modifier.size(40.dp), tint = Am.HomeMid)
        Text(
            text = title,
            modifier = Modifier.padding(top = 14.dp),
            color = Am.Navy,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
        if (note != null) {
            Text(
                text = note,
                modifier = Modifier.padding(top = 8.dp),
                color = Am.HomeMid,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun CommunityCategoryBar(
    categories: List<CommunityCategory>,
    currentPage: Int,
    pageOffset: () -> Float,
    onSelect: (CommunityCategory) -> Unit,
    modifier: Modifier = Modifier
) {
    val barShape = RoundedCornerShape(8.dp)
    val segShape = RoundedCornerShape(6.dp)
    val gap = 3.dp
    val highlightColor = Am.Navy
    val onHighlightColor = Am.OnNavy
    val idleColor = Am.HomeMid
    val count = categories.size
    val pos by remember { derivedStateOf { (pageOffset().coerceIn(0f, (count - 1).toFloat()) * 12f).roundToInt() / 12f } }
    BoxWithConstraints(modifier.background(Am.Card, barShape).border(1.dp, Am.HomeLine, barShape).padding(3.dp)) {
        val columns = if (maxWidth / count >= 84.dp) count else (count + 1) / 2
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            categories.withIndex().chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth().height(34.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { (index, category) ->
                        val weight = (1f - abs(pos - index)).coerceIn(0f, 1f)
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(segShape)
                                .background(highlightColor.copy(alpha = highlightColor.alpha * weight))
                                .deskPress(6.dp)
                                .semantics { selected = currentPage == index }
                                .clickable(role = Role.Tab) { onSelect(category) },
                            Alignment.Center
                        ) {
                            val neon = category == CommunityCategory.New && weight < 0.5f
                            Text(
                                text = stringResource(category.labelRes),
                                modifier = Modifier.padding(horizontal = 4.dp),
                                color = lerp(idleColor, onHighlightColor, weight),
                                style = if (neon) TextStyle(brush = NewNeon, shadow = Shadow(Color(0xAAFF2D95), blurRadius = 10f)) else TextStyle.Default,
                                fontWeight = if (neon) FontWeight.Bold else FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                autoSize = TextAutoSize.StepBased(10.sp, 14.sp, 0.5.sp)
                            )
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun CommunityItemsPage(
    items: List<CommunityItem>,
    byDay: Boolean,
    onClear: (() -> Unit)?,
    pad: Dp,
    client: CommunityClient,
    engine: (() -> EngineThread)?,
    thumbs: MutableMap<String, ImageBitmap?>,
    files: MutableMap<String, String>,
    keeper: ThumbKeeper,
    counts: Map<String, Long>,
    onSelect: (CommunityItem) -> Unit
) {
    val context = LocalContext.current
    if (items.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text(
                text = stringResource(if (onClear == null) R.string.community_empty else R.string.community_no_matches),
                color = Am.HomeMid,
                fontSize = 15.sp,
                textAlign = TextAlign.Center
            )
            if (onClear != null) {
                Spacer(Modifier.height(12.dp))
                BigButton(stringResource(R.string.community_clear_search_filters), primary = false, onClick = onClear)
            } else {
                Spacer(Modifier.height(8.dp))
                CommunityFormLine()
            }
        }
    } else {
        LazyVerticalGrid(
            columns = communityCells(),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = pad, end = pad, top = 12.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val card: @Composable (CommunityItem) -> Unit = { item ->
                val key = item.thumbKey
                DisposableEffect(key) {
                    keeper.shown(key)
                    onDispose { keeper.hidden(key) }
                }
                LaunchedEffect(key) {
                    if (!thumbs.containsKey(key)) {
                        loadCommunityThumb(item, client, engine, context).onSuccess { (still, file) ->
                            file?.let { files[key] = it }
                            thumbs[key] = still
                        }.onFailure { thumbs[key] = null }
                    }
                }
                CommunityGridCard(
                    item = item,
                    thumb = thumbs[key],
                    file = files[key],
                    loading = !thumbs.containsKey(key),
                    count = item.asset?.let(counts::get),
                    onClick = { onSelect(item) }
                )
            }
            if (byDay) {
                for ((day, dayItems) in communityDays(items, ZoneId.systemDefault())) {
                    item(key = "day/$day", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { CommunityDayHeader(day) }
                    items(dayItems, key = { "${it.kind.id}/${it.name}" }) { card(it) }
                }
            } else {
                items(items, key = { "${it.kind.id}/${it.name}" }) { card(it) }
            }
            item(key = "form", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) { CommunityFormLine() }
            }
        }
    }
}

@Composable
private fun CommunityDayHeader(day: LocalDate) {
    val locale = LocalConfiguration.current.locales[0]
    val label = remember(day, locale) { day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale)) }
    Text(label, Modifier.fillMaxWidth().padding(top = 4.dp), color = Am.Navy, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun CommunityGridCard(
    item: CommunityItem,
    thumb: ImageBitmap?,
    file: String?,
    loading: Boolean,
    count: Long?,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Am.Card)
            .border(1.dp, Am.HomeLine, shape)
            .deskPress(12.dp)
            .clickable(onClick = onClick)
            .padding(8.dp)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(10.dp))
                .then(when {
                    thumb != null && item.kind != CommunityKind.Bundle -> Modifier.checkerboard(5.dp)
                    thumb == null && loading -> Modifier.shimmer(RoundedCornerShape(10.dp))
                    else -> Modifier.background(Am.HomePanel)
                }),
            Alignment.Center
        ) {
            if (item.kind == CommunityKind.Tool) ToolCommunityLogo(item, Modifier.fillMaxSize(0.5f))
            else if (item.kind == CommunityKind.Theme) ThemeCommunityPreview(item, Modifier.fillMaxSize())
            else androidx.compose.animation.Crossfade(thumb, animationSpec = androidx.compose.animation.core.tween(180), label = "thumb") { shown ->
                if (file != null) {
                    EffectPicture(communityFiles, file, ContentScale.Fit)
                } else if (shown != null) {
                    Image(shown, null, Modifier.fillMaxSize(), contentScale = if (item.kind == CommunityKind.Bundle) ContentScale.Crop else ContentScale.Fit)
                } else if (!loading) {
                    Box(Modifier.fillMaxSize(), Alignment.Center) { Icon(HomeIcons.CommunityTab, null, Modifier.size(36.dp), tint = Am.HomeMid) }
                }
            }
            count?.let { CommunityDownloadBadge(it, Modifier.align(Alignment.BottomEnd).padding(4.dp)) }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = item.title.ifEmpty { item.name },
            color = Am.Navy,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (item.creator.isNotEmpty()) {
            Text(
                text = stringResource(R.string.community_by, item.creator),
                modifier = Modifier.padding(top = 2.dp),
                color = Am.HomeMid,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun CommunityItemSheet(
    item: CommunityItem,
    thumb: ImageBitmap?,
    client: CommunityClient,
    engine: (() -> EngineThread)?,
    count: Long?,
    onDismiss: () -> Unit,
    onImport: (File) -> Unit,
    onEffect: ((File) -> Unit)?,
    onPresetBundle: ((File) -> Unit)?,
    onTool: ((File) -> Unit)? = null,
    onTheme: ((File) -> Unit)? = null,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val installed = engine?.let { e -> item.installedIn(e().effects.collectAsState().value) } == true
    val scope = rememberCoroutineScope()
    var activeDownload by remember(item) { mutableStateOf<ActiveDownload?>(null) }
    val downloading = activeDownload != null
    val addLabel = stringResource(
        if (item.kind == CommunityKind.Preset) R.string.community_add_preset
        else if (item.kind == CommunityKind.Theme) R.string.apply
        else R.string.community_add
    )

    fun stopDownload() {
        val active = activeDownload ?: return
        active.cancelled.set(true)
        active.http.abort()
        active.job.cancel()
        activeDownload = null
    }

    val closeSheet: () -> Unit = {
        stopDownload()
        onDismiss()
    }

    fun startDownload() {
        if (activeDownload != null || (item.kind == CommunityKind.Effect && onEffect == null) || (item.kind == CommunityKind.Theme && onTheme == null)) return
        val http = TrustedHttp(communityDownloadSource(item))
        val cancelled = AtomicBoolean(false)
        val job = scope.launch {
            val me = coroutineContext.job
            try {
                val file = downloadCommunityItem(context, item, http, onPresetBundle != null)
                if (cancelled.get()) return@launch
                if (activeDownload?.job === me) {
                    activeDownload = null
                }
                onDismiss()
                deliverCommunityItem(context, item, file, onImport, onEffect, onPresetBundle, onTool, onTheme)
            } catch (e: CancellationException) {
                if (activeDownload?.job === me) {
                    activeDownload = null
                }
                throw e
            } catch (e: Exception) {
                if (activeDownload?.job === me) {
                    activeDownload = null
                }
                if (!cancelled.get()) communityFailure(context, e, if (item.kind == CommunityKind.Effect) R.string.added_effect_community_unreachable else R.string.community_download_failed)
            }
        }
        if (!job.isCompleted) {
            activeDownload = ActiveDownload(http, job, cancelled)
        }
    }

    ThemeFade.Hold(downloading)
    DisposableEffect(downloading) {
        view.keepScreenOn = downloading
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(item) {
        onDispose { stopDownload() }
    }

    ToolSheet(
        title = item.title.ifEmpty { item.name },
        onBack = closeSheet,
        bottom = {
            Column(Modifier.fillMaxWidth().background(Am.Card).padding(16.dp)) {
                Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.CenterStart) {
                    if (downloading) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(
                                text = stringResource(R.string.community_adding),
                                color = Am.Navy,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = Am.Accent,
                                trackColor = Am.Navy.copy(alpha = 0.12f)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    BigButton(
                        label = stringResource(R.string.cancel),
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        primary = false
                    ) {
                        if (downloading) stopDownload() else closeSheet()
                    }
                    BigButton(
                        label = if (installed) stringResource(R.string.community_downloaded) else addLabel,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        icon = if (installed) null else HomeIcons.Plus,
                        enabled = !installed && !downloading && (item.kind != CommunityKind.Effect || onEffect != null) && (item.kind != CommunityKind.Theme || onTheme != null)
                    ) {
                        startDownload()
                    }
                }
            }
        },
        side = { CommunityItemDetails(item, count, client, engine) }
    ) {
        Spacer(Modifier.height(16.dp))
        val hero by produceState<ImageBitmap?>(null, item) { value = communityHero(item, client, context) }
        val picture = hero ?: thumb
        val hasPackLogo = remember(item) { item.kind == CommunityKind.Effect && (item.name == "toji-motion" || item.name == "ultra-motion") }
        val thumbRatio = if (picture != null && picture.width > 0 && picture.height > 0) {
            (picture.width.toFloat() / picture.height.toFloat()).coerceIn(0.2f, 5f)
        } else {
            1.5f
        }
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(thumbRatio.coerceAtLeast(1f))
                .clip(RoundedCornerShape(12.dp))
                .then(if (picture != null && item.kind != CommunityKind.Bundle && !hasPackLogo) Modifier.checkerboard(8.dp) else Modifier.background(if (hasPackLogo) Am.HomePanel else Am.Scrim)),
            Alignment.Center
        ) {
            if (item.kind == CommunityKind.Tool) {
                ToolCommunityLogo(item, Modifier.size(72.dp), Am.OnScrim)
            } else if (item.kind == CommunityKind.Theme) {
                ThemeCommunityPreview(item, Modifier.fillMaxSize())
            } else if (picture != null) {
                Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            } else {
                Icon(
                    HomeIcons.CommunityTab,
                    null,
                    Modifier.size(48.dp),
                    tint = Am.OnScrim.copy(alpha = 0.7f)
                )
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun CommunityEffectTotal(count: Int) {
    Text(pluralStringResource(R.plurals.effects_count, count, count), color = Am.Navy, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(2.dp))
}

@Composable
private fun CommunityItemDetails(item: CommunityItem, count: Long?, client: CommunityClient, engine: (() -> EngineThread)?) {
    Column(Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(16.dp))
        if (item.kind == CommunityKind.Effect && item.contents.size > 1) CommunityEffectTotal(item.contents.size)
        if (item.creator.isNotEmpty()) {
            Text(
                text = stringResource(R.string.community_by, item.creator),
                color = Am.Navy,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(2.dp))
        }
        Text(
            text = formatBytes(item.bytes) + " · " + if (item.origin == CommunityOrigin.OpenMotion) "Open Motion" else "AbsentMotion",
            color = Am.HomeDim,
            fontSize = 13.sp
        )
        if (item.description.isNotEmpty()) {
            var expanded by remember(item) { mutableStateOf(false) }
            var overflowed by remember(item) { mutableStateOf(false) }
            Spacer(Modifier.height(14.dp))
            Text(
                text = item.description,
                color = Am.Navy,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                maxLines = if (expanded) Int.MAX_VALUE else 4,
                overflow = if (expanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                onTextLayout = {
                    if (!expanded) {
                        overflowed = it.hasVisualOverflow
                    }
                }
            )
            if (overflowed || expanded) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        if (expanded) R.string.community_show_less else R.string.community_read_more
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .deskPress(6.dp)
                        .clickable(role = Role.Button) { expanded = !expanded }
                        .padding(vertical = 4.dp, horizontal = 2.dp),
                    color = Am.HomeAccent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        if (item.tags.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text(
                text = item.tags.joinToString("  \u00B7  "),
                color = Am.HomeDim,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
        }
        if (item.kind == CommunityKind.Effect && item.contents.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text(stringResource(R.string.community_effects_included), color = Am.Navy, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            CommunityEffectTiles(item, client, engine)
        }
        count?.let {
            Text(communityDownloadLabel(it), Modifier.padding(top = 14.dp), color = Am.HomeMid, fontSize = 13.sp)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun CommunityEffectTiles(item: CommunityItem, client: CommunityClient, engine: (() -> EngineThread)?) {
    val context = LocalContext.current
    val rendered by produceState<Map<String, ImageBitmap?>?>(null, item) { value = communityRendered(item, client, engine, context) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 8.dp
        val columns = ((maxWidth + gap) / ((if (PlatformFeatures.desktop) 96.dp else 76.dp) + gap)).toInt().coerceAtLeast(3)
        val tile = with(LocalDensity.current) { ((constraints.maxWidth - gap.roundToPx() * (columns - 1)) / columns).toDp() }
        val shape = RoundedCornerShape(8.dp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (effect in item.contents) {
                val label = if (effect.version == 1L) effect.name else stringResource(R.string.community_effect_version, effect.name, effect.version)
                Column(Modifier.width(tile), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(tile).clip(shape).background(Am.HomePanel)) {
                        val still = rendered?.get(effect.id)
                        when {
                            effect.thumbnail != null -> CommunityEffectThumb(client, item, effect.thumbnail, shape)
                            still != null -> Image(still, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            rendered == null && engine != null -> Box(Modifier.fillMaxSize().shimmer(shape))
                        }
                    }
                    Text(label, Modifier.fillMaxWidth().padding(top = 4.dp), color = Am.Navy, fontSize = 12.sp, lineHeight = 15.sp,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
internal fun CommunityPackBundleSheet(
    name: String,
    title: String,
    packs: List<CommunityItem>,
    client: CommunityClient,
    engine: (() -> EngineThread)?,
    onDismiss: () -> Unit,
    onBundle: ((List<Pair<CommunityItem, File>>) -> Unit)?,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val catalog = engine?.let { it().effects.collectAsState().value }
    val missing = remember(packs, catalog) { if (catalog == null) packs else packs.filterNot { it.installedIn(catalog) } }
    val installed = catalog != null && missing.isEmpty()
    val scope = rememberCoroutineScope()
    var activeDownload by remember(name, packs) { mutableStateOf<ActiveDownload?>(null) }
    val activeHttp = remember(name, packs) { arrayOfNulls<TrustedHttp>(1) }
    val downloading = activeDownload != null
    val addLabel = stringResource(R.string.community_add)

    fun stopDownload() {
        val active = activeDownload ?: return
        active.cancelled.set(true)
        activeHttp[0]?.abort()
        active.http.abort()
        active.job.cancel()
        activeDownload = null
        activeHttp[0] = null
    }

    val closeSheet: () -> Unit = {
        stopDownload()
        onDismiss()
    }

    fun startDownload() {
        val targets = if (missing.isNotEmpty()) missing else packs
        if (activeDownload != null || onBundle == null || targets.isEmpty()) return
        val cancelled = AtomicBoolean(false)
        val initialHttp = TrustedHttp(communityDownloadSource(targets.first()))
        activeHttp[0] = initialHttp
        val job = scope.launch {
            val me = coroutineContext.job
            try {
                val files = downloadCommunityPacks(context, targets, initialHttp, { activeHttp[0] = it }, cancelled)
                if (cancelled.get()) return@launch
                if (activeDownload?.job === me) activeDownload = null
                onDismiss()
                onBundle(files)
            } catch (e: CancellationException) {
                if (activeDownload?.job === me) activeDownload = null
                throw e
            } catch (e: Exception) {
                if (activeDownload?.job === me) activeDownload = null
                if (!cancelled.get()) communityFailure(context, e, R.string.added_effect_community_unreachable)
            }
        }
        if (!job.isCompleted) {
            activeDownload = ActiveDownload(initialHttp, job, cancelled)
        }
    }

    ThemeFade.Hold(downloading)
    DisposableEffect(downloading) {
        view.keepScreenOn = downloading
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(name, packs) {
        onDispose { stopDownload() }
    }

    val totalBytes = remember(packs) { packs.sumOf { it.bytes } }
    val allTags = remember(packs) { packs.flatMap { it.tags }.distinct() }
    val allEffects = remember(packs) { packs.flatMap { pack -> pack.contents.map { pack to it } } }
    val total = remember(packs) { packs.sumOf { it.contents.size } }
    val parts = remember(packs) { packs.joinToString(", ") { "${it.title.ifEmpty { it.name }} (${it.contents.size})" } }

    ToolSheet(
        title = title,
        onBack = closeSheet,
        bottom = {
            Column(Modifier.fillMaxWidth().background(Am.Card).padding(16.dp)) {
                Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.CenterStart) {
                    if (downloading) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(
                                text = stringResource(R.string.community_adding),
                                color = Am.Navy,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = Am.Accent,
                                trackColor = Am.Navy.copy(alpha = 0.12f)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    BigButton(
                        label = stringResource(R.string.cancel),
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        primary = false
                    ) {
                        if (downloading) stopDownload() else closeSheet()
                    }
                    BigButton(
                        label = if (installed) stringResource(R.string.community_downloaded) else addLabel,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        icon = if (installed) null else HomeIcons.Plus,
                        enabled = !installed && !downloading && onBundle != null
                    ) {
                        startDownload()
                    }
                }
            }
        },
        side = {
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(16.dp))
                CommunityEffectTotal(total)
                Text(
                    text = formatBytes(totalBytes),
                    color = Am.HomeDim,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    text = parts,
                    color = Am.Navy,
                    fontSize = 15.sp,
                    lineHeight = 22.sp
                )
                if (allTags.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = allTags.joinToString("  \u00B7  "),
                        color = Am.HomeDim,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }
                if (allEffects.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Text(stringResource(R.string.community_effects_included), color = Am.Navy, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    CommunityBundleEffectTiles(allEffects, client)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    ) {
        Spacer(Modifier.height(16.dp))
        val hero by produceState<ImageBitmap?>(null, name) { value = communityPackLogo(context, name) }
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(Am.HomePanel),
            Alignment.Center
        ) {
            if (hero != null) {
                Image(hero!!, title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            } else {
                Icon(HomeIcons.CommunityTab, null, Modifier.size(48.dp), tint = Am.OnScrim.copy(alpha = 0.7f))
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun CommunityBundleEffectTiles(effects: List<Pair<CommunityItem, app.absentmotion.library.CommunityEffectContent>>, client: CommunityClient) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 8.dp
        val columns = ((maxWidth + gap) / ((if (PlatformFeatures.desktop) 96.dp else 76.dp) + gap)).toInt().coerceAtLeast(3)
        val tile = with(LocalDensity.current) { ((constraints.maxWidth - gap.roundToPx() * (columns - 1)) / columns).toDp() }
        val shape = RoundedCornerShape(8.dp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((pack, effect) in effects) {
                val label = if (effect.version == 1L) effect.name else stringResource(R.string.community_effect_version, effect.name, effect.version)
                Column(Modifier.width(tile), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(tile).clip(shape).background(Am.HomePanel)) {
                        if (effect.thumbnail != null) {
                            CommunityEffectThumb(client, pack, effect.thumbnail, shape)
                        }
                    }
                    Text(label, Modifier.fillMaxWidth().padding(top = 4.dp), color = Am.Navy, fontSize = 12.sp, lineHeight = 15.sp,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun CommunityEffectThumb(client: CommunityClient, item: CommunityItem, rel: String, shape: RoundedCornerShape) {
    val file by produceState<Result<String>?>(null, item.sha256, rel) {
        value = withContext(Dispatchers.IO) { runCatching { requireNotNull(client.effectPicture(item, rel, hero = false)).path } }
    }
    var onScreen by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { onScreen = !it.boundsInWindow().isEmpty }) {
        when (val shown = file) {
            null -> Box(Modifier.fillMaxSize().shimmer(shape))
            else -> if (onScreen) shown.getOrNull()?.let { EffectPicture(communityFiles, it, ContentScale.Crop) }
        }
    }
}

@Composable
private fun communityDownloadLabel(count: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    val number = remember(count, locale) { NumberFormat.getIntegerInstance(locale).format(count) }
    return pluralStringResource(R.plurals.community_download_count, count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), number)
}

@Composable
private fun CommunityDownloadBadge(count: Long, modifier: Modifier) {
    val label = communityDownloadLabel(count)
    val style = TextStyle(fontSize = 10.sp)
    val measure = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val available = with(LocalDensity.current) { (maxWidth - 12.dp).toPx() }
        if (measure.measure(label, style, maxLines = 1).size.width <= available) {
            Text(
                label, Modifier.background(Am.Card, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                color = Am.HomeMid, style = style, maxLines = 1,
            )
        }
    }
}

internal val CommunityItem.thumbKey: String get() = "${kind.id}/$name/$sha256"

internal class ThumbKeeper(private val thumbs: MutableMap<String, ImageBitmap?>, private val files: MutableMap<String, String>, private val keep: Int = 60) {
    private val live = HashMap<String, Int>()
    private val idle = LinkedHashSet<String>()

    fun shown(key: String) {
        live[key] = (live[key] ?: 0) + 1
        idle -= key
    }

    fun hidden(key: String) {
        val left = (live[key] ?: 1) - 1
        if (left > 0) { live[key] = left; return }
        live -= key
        idle += key
        while (idle.size > keep) idle.first().let { idle -= it; thumbs -= it; files -= it }
    }
}

internal suspend fun <T> withRetries(tries: Int, pause: Long, load: suspend () -> Result<T>): Result<T> {
    var result = load()
    for (n in 1 until tries) {
        if (result.isSuccess) break
        delay(pause * n)
        result = load()
    }
    return result
}

internal fun decodeCommunityThumb(bytes: ByteArray?, limit: Int = 512): ImageBitmap? {
    if (bytes == null || bytes.isEmpty()) return null
    return try {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sampled = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = pictureSample(maxOf(bounds.outWidth, bounds.outHeight), limit)
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, sampled)?.asImageBitmap()
    } catch (_: Throwable) {
        null
    }
}

@Composable
private fun CommunitySkeletonGrid(pad: Dp) {
    LazyVerticalGrid(
        columns = communityCells(),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = pad, end = pad, top = 12.dp, bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        userScrollEnabled = false
    ) {
        items(6) {
            val shape = RoundedCornerShape(12.dp)
            Column(Modifier.fillMaxWidth().clip(shape).background(Am.Card).border(1.dp, Am.HomeLine, shape).padding(8.dp)) {
                Box(Modifier.fillMaxWidth().aspectRatio(1f).shimmer(RoundedCornerShape(10.dp)))
                Spacer(Modifier.height(8.dp))
                Box(Modifier.height(20.dp), Alignment.CenterStart) { Box(Modifier.fillMaxWidth(0.62f).height(12.dp).shimmer(RoundedCornerShape(6.dp))) }
                Box(Modifier.padding(top = 2.dp).height(16.dp), Alignment.CenterStart) { Box(Modifier.fillMaxWidth(0.4f).height(10.dp).shimmer(RoundedCornerShape(5.dp))) }
            }
        }
    }
}

@Composable
private fun communityCells(): GridCells = GridCells.Adaptive(if (LocalConfiguration.current.screenWidthDp >= 900) 220.dp else 160.dp)
