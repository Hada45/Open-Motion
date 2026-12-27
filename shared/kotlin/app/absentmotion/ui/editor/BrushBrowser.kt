package app.absentmotion.ui.editor

import androidx.compose.foundation.ExperimentalFoundationApi
import app.absentmotion.ui.AppDialog
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.brushes.BrushLibrary
import app.absentmotion.brushes.BrushProblem
import app.absentmotion.brushes.CustomBrush
import app.absentmotion.editor.FreehandMode
import app.absentmotion.engine.EngineThread
import app.absentmotion.i18n.AppText
import app.absentmotion.library.CommunityClient
import app.absentmotion.library.CommunityItem
import app.absentmotion.library.CommunityKind
import app.absentmotion.model.BrushLook
import app.absentmotion.model.BrushPreset
import app.absentmotion.model.DrawTool
import app.absentmotion.model.Layer
import app.absentmotion.model.Stroke
import app.absentmotion.model.StrokePoint
import app.absentmotion.model.XmlNode
import app.absentmotion.model.withBrushImages
import app.absentmotion.model.withStroke
import app.absentmotion.platform.ActivityResultContracts
import app.absentmotion.platform.BackHandler
import app.absentmotion.platform.asImageBitmap
import app.absentmotion.platform.rememberLauncherForActivityResult
import app.absentmotion.ui.home.DialogPill
import app.absentmotion.ui.home.sessionAllowed
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin

internal enum class BrushSource(val label: Int) { All(R.string.font_source_all), BuiltIn(R.string.brushes_builtin), Installed(R.string.brushes_installed), Community(R.string.home_tab_community) }

internal sealed class BrushEntry(val key: String) {
    class BuiltIn(val preset: BrushPreset) : BrushEntry("preset:${preset.name}")
    class Installed(val brush: CustomBrush) : BrushEntry("brush:${brush.id}")
    class Shared(val item: CommunityItem) : BrushEntry("community:${item.name}")
}

private val Reasons = mapOf(
    BrushProblem.NotBrush to R.string.brush_reason_not_brush, BrushProblem.Unsupported to R.string.brush_reason_unsupported,
    BrushProblem.NoTip to R.string.brush_reason_no_tip, BrushProblem.Damaged to R.string.brush_reason_damaged,
    BrushProblem.TooLarge to R.string.brush_reason_too_large, BrushProblem.Duplicate to R.string.brush_reason_duplicate,
    BrushProblem.Unreadable to R.string.brush_reason_unreadable, BrushProblem.Empty to R.string.brush_reason_empty,
)

internal fun brushFailureLines(failures: List<Pair<String, BrushProblem>>): String =
    failures.joinToString("\n") { (name, problem) -> AppText.get(R.string.font_import_reason_line, name, AppText.get(Reasons.getValue(problem))) }

internal class Failure(val title: Int, val lines: String)

private val previewLock = Mutex()
private val previews = HashMap<Any, ImageBitmap>()

internal fun dropBrushPreviews() = synchronized(previews) { previews.clear() }

internal suspend fun brushPreview(engine: EngineThread, key: String, look: BrushLook?, hardness: Float, images: Map<String, String>, color: Int): ImageBitmap? = previewLock.withLock {
    val cacheKey: Any = listOf(key, color, hardness, look, images)
    synchronized(previews) { previews[cacheKey] }?.let { return it }
    val points = List(48) { i ->
        val t = i / 47f
        StrokePoint(-150f + 300f * t, 34f * sin(t * 2 * PI).toFloat(), 0.25f + 0.75f * sin(t * PI).toFloat())
    }
    val layer = Layer(XmlNode("drawing", mapOf("id" to "1", "fillType" to "none"), listOf(XmlNode("transform"))))
        .withStroke(Stroke(points, color, DrawTool.Brush, 40f, hardness, look)).withBrushImages(images)
    val scene = XmlNode("scene", mapOf("width" to "1", "height" to "1"), listOf(layer.node))
    val side = 300
    val bitmap = runCatching { engine.shapeIcon(scene, side, color) }.getOrNull() ?: return null
    val cropped = android.graphics.Bitmap.createBitmap(bitmap, 0, side / 3, side, side / 3).asImageBitmap()
    synchronized(previews) {
        if (previews.size > 300) previews.clear()
        previews[cacheKey] = cropped
    }
    cropped
}

internal suspend fun communityBrushItems(client: CommunityClient): List<CommunityItem>? =
    runCatching { runInterruptible(Dispatchers.IO) { client.index().items.filter { it.kind == CommunityKind.Brush } } }.getOrNull()

internal suspend fun communityBrush(client: CommunityClient, item: CommunityItem): CustomBrush? =
    runCatching { runInterruptible(Dispatchers.IO) { CustomBrush.decode(client.download(item).readBytes()) } }.getOrNull()

internal suspend fun importBrushes(library: BrushLibrary, uris: List<android.net.Uri>): Pair<List<CustomBrush>, Failure?> {
    val results = uris.map { library.import(it) }
    val added = results.flatMap { it.brushes }
    val failures = results.flatMap { it.failures }
    return added to if (failures.isNotEmpty()) Failure(if (added.isEmpty()) R.string.brushes_import_failed_title else R.string.brushes_import_some_failed_title, brushFailureLines(failures)) else null
}

internal suspend fun takeSharedBrush(client: CommunityClient, library: BrushLibrary, item: CommunityItem): Pair<CustomBrush?, Failure?> {
    val brush = runCatching {
        runInterruptible(Dispatchers.IO) { CustomBrush.decode(client.download(item).readBytes()).copy(name = item.title.ifEmpty { item.name }, creator = item.creator) }
    }.getOrNull() ?: return null to Failure(R.string.brushes_import_failed_title, AppText.get(R.string.font_import_reason_line, item.title, AppText.get(R.string.brush_reason_unreadable)))
    val problems = withContext(Dispatchers.IO) { if (library.has(brush)) emptyList() else library.add(listOf(brush)) }
    return if (problems.isNotEmpty()) null to Failure(R.string.brushes_import_failed_title, brushFailureLines(problems)) else brush to null
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun BrushBrowser(engine: EngineThread, mode: FreehandMode, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library = remember(context) { BrushLibrary(context) }
    val revision by library.revision.collectAsState()
    var source by remember { mutableStateOf(BrushSource.All) }
    var deleting by remember { mutableStateOf<CustomBrush?>(null) }
    var failure by remember { mutableStateOf<Failure?>(null) }
    var importing by remember { mutableStateOf(false) }
    var allowed by remember { mutableStateOf(sessionAllowed) }
    var community by remember { mutableStateOf<List<CommunityItem>?>(null) }
    var communityFailed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var adding by remember { mutableStateOf<String?>(null) }
    val client = remember(context) { CommunityClient(context.cacheDir) }
    val installed by produceState(emptyList<CustomBrush>(), revision) { value = withContext(Dispatchers.IO) { library.installed() } }
    BackHandler { onClose() }
    val wantsCommunity = source == BrushSource.Community || source == BrushSource.All
    LaunchedEffect(allowed, wantsCommunity, attempt) {
        if (!allowed || !wantsCommunity || community != null) return@LaunchedEffect
        communityFailed = false
        community = communityBrushItems(client)
        communityFailed = community == null
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            importing = true
            val (added, problem) = importBrushes(library, uris)
            importing = false
            if (problem != null) failure = problem
            added.firstOrNull()?.let { mode.choose(it) }
            if (added.isNotEmpty()) source = BrushSource.Installed
        }
    }
    val entries = buildList {
        if (source == BrushSource.All || source == BrushSource.BuiltIn) BrushPreset.entries.forEach { add(BrushEntry.BuiltIn(it)) }
        if (source == BrushSource.All || source == BrushSource.Installed) installed.forEach { add(BrushEntry.Installed(it)) }
        if (source == BrushSource.All || source == BrushSource.Community) community.orEmpty().filter { item -> installed.none { it.name == item.title } }.forEach { add(BrushEntry.Shared(it)) }
    }
    val ink = Am.OnDark.toArgb()
    fun pickShared(item: CommunityItem) {
        if (adding != null) return
        adding = item.name
        scope.launch {
            val (brush, problem) = takeSharedBrush(client, library, item)
            adding = null
            if (problem != null) failure = problem
            else if (brush != null) { mode.choose(brush); onClose() }
        }
    }
    Box(Modifier.fillMaxSize().background(Am.PanelInset)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(42.dp).border(0.5.dp, Am.Line), verticalAlignment = Alignment.CenterVertically) {
                FontIconButton(ChromeIcons.Back, stringResource(R.string.draw_back)) { onClose() }
                Text(stringResource(R.string.brushes_title), Modifier.weight(1f), color = Am.OnDark, fontSize = 16.sp, textAlign = TextAlign.Center)
                FontIconButton(TextIcons.Import, stringResource(R.string.brushes_import)) { importer.launch(arrayOf("*/*")) }
            }
            Row(Modifier.fillMaxWidth().height(44.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                BrushSource.entries.forEach { option ->
                    Box(Modifier.defaultMinSize(minHeight = 32.dp).clip(RoundedCornerShape(16.dp)).background(if (option == source) Am.Accent else Am.Field).clickable { source = option }.padding(horizontal = 14.dp, vertical = 6.dp), Alignment.Center) {
                        Text(stringResource(option.label), color = if (option == source) Am.OnAccent else Am.OnDark, fontSize = 13.sp, maxLines = 1)
                    }
                }
            }
            LazyVerticalGrid(if (app.absentmotion.ui.adaptive.LocalAdaptiveSpace.current?.wide == true || deskLayout) GridCells.Adaptive(180.dp) else GridCells.Fixed(2), Modifier.weight(1f)) {
                items(entries, key = { it.key }) { entry ->
                    val chosen = when (entry) {
                        is BrushEntry.BuiltIn -> mode.custom == null && !mode.smart && mode.preset == entry.preset
                        is BrushEntry.Installed -> mode.custom?.id == entry.brush.id
                        is BrushEntry.Shared -> false
                    }
                    val shared = entry as? BrushEntry.Shared
                    val brush by produceState<CustomBrush?>((entry as? BrushEntry.Installed)?.brush, entry.key) {
                        if (shared != null) value = communityBrush(client, shared.item)
                    }
                    val preview by produceState<ImageBitmap?>(null, entry.key, brush, ink) {
                        value = when (entry) {
                            is BrushEntry.BuiltIn -> brushPreview(engine, entry.key, entry.preset.look, entry.preset.hardness, emptyMap(), ink)
                            else -> brush?.let { brushPreview(engine, entry.key, it.look, it.hardness, it.images, ink) }
                        }
                    }
                    val label = when (entry) {
                        is BrushEntry.BuiltIn -> stringResource(entry.preset.labelRes())
                        is BrushEntry.Installed -> entry.brush.name
                        is BrushEntry.Shared -> entry.item.title.ifEmpty { entry.item.name }
                    }
                    Box(Modifier.fillMaxWidth().height(104.dp).border(if (chosen) 2.dp else .5.dp, if (chosen) Am.Accent else Am.Line)
                        .rightClick { (entry as? BrushEntry.Installed)?.let { deleting = it.brush } }
                        .combinedClickable(onLongClick = { (entry as? BrushEntry.Installed)?.let { deleting = it.brush } }) {
                            when (entry) {
                                is BrushEntry.BuiltIn -> { mode.choose(entry.preset); onClose() }
                                is BrushEntry.Installed -> { mode.choose(entry.brush); onClose() }
                                is BrushEntry.Shared -> pickShared(entry.item)
                            }
                        }) {
                        preview?.let { Image(it, label, Modifier.align(Alignment.TopCenter).padding(top = 10.dp, start = 8.dp, end = 8.dp).fillMaxWidth().height(52.dp), contentScale = ContentScale.Fit) }
                        Text(label, Modifier.align(Alignment.BottomCenter).padding(start = 22.dp, end = 22.dp, bottom = 10.dp), color = Am.OnDark, fontSize = 12.sp, maxLines = 1, textAlign = TextAlign.Center)
                        if (entry is BrushEntry.Installed) Icon(TextIcons.Import, stringResource(R.string.brushes_installed), Modifier.padding(8.dp).size(13.dp), tint = Am.OnDark.copy(alpha = .38f))
                        if (shared != null) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp), Alignment.Center) {
                            if (adding == shared.item.name) CircularProgressIndicator(Modifier.size(14.dp), color = Am.Gold, strokeWidth = 2.dp)
                            else Icon(TextIcons.Cloud, stringResource(R.string.home_tab_community), Modifier.size(15.dp), tint = Am.OnDark.copy(alpha = .38f))
                        }
                    }
                }
                if (source == BrushSource.Installed && installed.isEmpty()) item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(R.string.brushes_none_installed), Modifier.fillMaxWidth().padding(16.dp), color = Am.Caption, fontSize = 13.sp, textAlign = TextAlign.Center)
                }
                if (wantsCommunity) item(key = "community", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        when {
                            !allowed -> {
                                Text(stringResource(R.string.brushes_community_note), color = Am.Caption, fontSize = 13.sp, textAlign = TextAlign.Center)
                                DialogPill(stringResource(R.string.community_ask_button)) { sessionAllowed = true; allowed = true }
                            }
                            communityFailed -> {
                                Text(stringResource(R.string.brushes_community_failed), color = Am.Caption, fontSize = 13.sp, textAlign = TextAlign.Center)
                                DialogPill(stringResource(R.string.brushes_retry), primary = false, editor = true) { attempt++ }
                            }
                            community == null -> CircularProgressIndicator(Modifier.size(22.dp), color = Am.Gold, strokeWidth = 2.dp)
                            community.orEmpty().isEmpty() -> Text(stringResource(R.string.brushes_community_empty), color = Am.Caption, fontSize = 13.sp, textAlign = TextAlign.Center)
                        }
                    }
                }
                item(key = "formats", span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(R.string.brushes_formats), Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), color = Am.Caption, fontSize = 12.sp)
                }
            }
        }
        if (importing) Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = .5f)).clickable(interactionSource = null, indication = null) {}, contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Am.Gold)
        }
    }
    deleting?.let { brush ->
        AppDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.brushes_remove_title)) }, text = { Text(brush.name) },
            confirmButton = { DialogPill(stringResource(R.string.delete)) { library.delete(brush); if (mode.custom?.id == brush.id) mode.choose(BrushPreset.Classic); deleting = null } },
            dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true) { deleting = null } }, containerColor = Am.Field, titleContentColor = Am.OnDark, textContentColor = Am.OnDark)
    }
    failure?.let { f ->
        AppDialog(onDismissRequest = { failure = null }, title = { Text(stringResource(f.title)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) { Text(f.lines); Text(stringResource(R.string.brushes_formats), color = Am.Caption, fontSize = 12.sp) } },
            confirmButton = { DialogPill(stringResource(R.string.ok)) { failure = null } }, containerColor = Am.Field, titleContentColor = Am.OnDark, textContentColor = Am.OnDark)
    }
}
