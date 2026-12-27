package app.absentmotion.ui.editor

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.export.ExportKind
import app.absentmotion.i18n.Ltr
import app.absentmotion.media.DeviceMedia
import app.absentmotion.platform.BackHandler
import app.absentmotion.ui.HoldName
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Presence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class MediaShelf(val label: Int) { All(R.string.mediatab_all), Photos(R.string.media_photos), Videos(R.string.media_videos), Used(R.string.media_used) }

internal enum class MediaOrder(val label: Int) {
    Newest(R.string.sounds_order_newest), Oldest(R.string.sounds_order_oldest), Name(R.string.sounds_sort_name), Longest(R.string.media_longest),
}

internal fun List<DeviceMedia>.shelved(shelf: MediaShelf, order: MediaOrder, album: String?, query: String): List<DeviceMedia> {
    val kept = filter {
        (shelf != MediaShelf.Photos || !it.video) && (shelf != MediaShelf.Videos || it.video) &&
            (shelf == MediaShelf.Used || album == null || it.albumId == album) && matchesSearch(query, it.name, it.album)
    }
    return when (order) {
        MediaOrder.Newest -> kept
        MediaOrder.Oldest -> kept.asReversed()
        MediaOrder.Name -> kept.sortedBy { it.name.lowercase() }
        MediaOrder.Longest -> kept.sortedByDescending { it.durationMs }
    }
}

private inline fun <reified T : Enum<T>> named(name: String?, fallback: T): T = enumValues<T>().firstOrNull { it.name == name } ?: fallback

private fun clock(ms: Int): String = "%d:%02d.%d".format(java.util.Locale.ROOT, ms / 60000, ms / 1000 % 60, ms / 100 % 10)

private const val ShortestCut = 100

@Composable
internal fun MediaBrowser(state: EditorState, library: AddLibrary) {
    val context = LocalContext.current
    val scope = LocalEditorScope.current
    val prefs = remember { context.getSharedPreferences("media", android.content.Context.MODE_PRIVATE) }
    var shelf by remember { mutableStateOf(named(prefs.getString("shelf", null), MediaShelf.All)) }
    var order by remember { mutableStateOf(named(prefs.getString("order", null), MediaOrder.Newest)) }
    var album by remember { mutableStateOf(prefs.getString("album", null)) }
    var search by remember { mutableStateOf("") }
    val query = debounced(search)
    val chosen = remember { mutableStateListOf<DeviceMedia>() }
    val cuts = remember { mutableStateMapOf<Uri, IntRange>() }
    var shown by remember { mutableStateOf<DeviceMedia?>(null) }
    val used by produceState<List<DeviceMedia>?>(null, shelf == MediaShelf.Used) {
        if (shelf == MediaShelf.Used && value == null) value = withContext(Dispatchers.IO) { state.store.usedMedia(context) }
    }
    val source = if (shelf == MediaShelf.Used) used.orEmpty() else library.media
    val files = remember(source, shelf, order, album, query) { source.shelved(shelf, order, album, query) }
    val grid = rememberLazyGridState()
    LaunchedEffect(shelf, order, album) {
        prefs.edit().putString("shelf", shelf.name).putString("order", order.name).putString("album", album).apply()
    }
    fun close() { state.mediaBrowserOpen = false }
    fun add() {
        val picked = chosen.toList()
        close()
        state.addDeviceMedia(context, scope, picked, cuts.toMap())
    }
    fun tap(file: DeviceMedia) {
        val at = chosen.indexOfFirst { it.uri == file.uri }
        when {
            at < 0 -> { chosen += file; shown = file }
            shown?.uri != file.uri -> shown = file
            else -> { chosen.removeAt(at); shown = chosen.lastOrNull() }
        }
    }
    BackHandler { if (chosen.isNotEmpty()) { chosen.clear(); shown = null } else close() }
    BoxWithConstraints(Modifier.fillMaxSize().background(Am.TopBar).systemBarsPadding()) {
        val wide = maxWidth > maxHeight
        val tall = maxHeight
        val stage: @Composable (Modifier) -> Unit = { modifier ->
            shown?.let { file -> Stage(file, cuts[file.uri], modifier) { cuts[file.uri] = it } }
        }
        LaunchedEffect(shown?.uri, wide) {
            val at = files.indexOfFirst { it.uri == shown?.uri }
            if (wide || at < 0) return@LaunchedEffect
            withFrameNanos { }
            val layout = grid.layoutInfo
            if (layout.visibleItemsInfo.none { it.index == at && it.offset.y >= 0 && it.offset.y + it.size.height <= layout.viewportEndOffset }) grid.animateScrollToItem(at)
        }
        Column(Modifier.fillMaxSize()) {
            Header(
                albums = remember(library.media) { library.media.distinctBy { it.albumId }.map { it.albumId to it.album } },
                album = album.takeIf { shelf != MediaShelf.Used }, enabled = shelf != MediaShelf.Used, order = order, count = chosen.size, adding = state.addingMedia,
                onAlbum = { album = it }, onOrder = { order = it }, onClose = ::close, onAdd = ::add,
            )
            Row(Modifier.fillMaxWidth().weight(1f)) {
                if (wide && shown != null) stage(Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 6.dp)) {
                        MediaShelf.entries.forEach { entry ->
                            val active = entry == shelf
                            Box(Modifier.weight(1f).fillMaxHeight().clickable { shelf = entry }, Alignment.Center) {
                                Text(stringResource(entry.label), color = if (active) Am.Accent else Am.OnDarkDim, fontSize = 14.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    SearchField(search, { search = it }, Modifier.padding(horizontal = 10.dp).fillMaxWidth().height(38.dp), hint = stringResource(R.string.mediatab_search_hint))
                    LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.fillMaxWidth().weight(1f).padding(top = 6.dp), grid) {
                        items(files, key = { it.uri.toString() }) { file ->
                            MediaTile(file, chosen.indexOfFirst { it.uri == file.uri } + 1, library, Modifier.fillMaxWidth(), !state.addingMedia, state.settings.vibration) { tap(file) }
                        }
                    }
                    if (files.isEmpty() && query.isNotBlank()) NoMatches(query, R.string.search_no_photos_or_videos, Modifier.fillMaxWidth().height(96.dp))
                    if (!wide) stage(Modifier.fillMaxWidth().height(tall * 0.4f))
                }
            }
        }
    }
}

@Composable
private fun Header(
    albums: List<Pair<String, String>>, album: String?, enabled: Boolean, order: MediaOrder, count: Int, adding: Boolean,
    onAlbum: (String?) -> Unit, onOrder: (MediaOrder) -> Unit, onClose: () -> Unit, onAdd: () -> Unit,
) {
    var albumsOpen by remember { mutableStateOf(false) }
    var orderOpen by remember { mutableStateOf(false) }
    val all = stringResource(R.string.mediatab_all)
    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
        val closeName = stringResource(R.string.action_close)
        Box(Modifier.size(52.dp).clickable(onClick = onClose), Alignment.Center) {
            Icon(ChromeIcons.Close, closeName, Modifier.size(22.dp), tint = Am.OnDark)
            HoldName(closeName)
        }
        Box(Modifier.weight(1f)) {
            Drop(albums.firstOrNull { it.first == album }?.second ?: all, enabled) { albumsOpen = true }
            Presence(albumsOpen) {
                MenuPopup(DropOrRise, { albumsOpen = false }) {
                    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                        (listOf<Pair<String?, String>>(null to all) + albums).forEach { (id, name) ->
                            MenuRow(name, trailing = if (id == album) PanelIcons.Check else null) { onAlbum(id); albumsOpen = false }
                        }
                    }
                }
            }
        }
        Box {
            Drop(stringResource(order.label), true) { orderOpen = true }
            Presence(orderOpen) {
                MenuPopup(DropOrRise, { orderOpen = false }) {
                    MediaOrder.entries.forEach { MenuRow(stringResource(it.label), trailing = if (it == order) PanelIcons.Check else null) { onOrder(it); orderOpen = false } }
                }
            }
        }
        Box(Modifier.padding(horizontal = 8.dp).height(36.dp).clip(CircleShape).background(if (count > 0) Am.Accent else Am.Field)
            .clickable(enabled = count > 0 && !adding, onClick = onAdd).padding(horizontal = 16.dp), Alignment.Center) {
            Text(if (count > 0) stringResource(R.string.mediatab_add_picked, count) else stringResource(R.string.audiotab_add),
                color = if (count > 0) Am.OnAccent else Am.OnDarkDim, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun Drop(text: String, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(Am.Field).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f, fill = false), color = if (enabled) Am.OnDark else Am.OnDarkDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(ChromeIcons.ChevronDown, null, Modifier.padding(start = 4.dp).size(16.dp), tint = Am.OnDark)
    }
}

@Composable
private fun Stage(file: DeviceMedia, cut: IntRange?, modifier: Modifier, onCut: (IntRange) -> Unit) {
    val context = LocalContext.current
    Column(modifier.background(Am.TopBar)) {
        Box(Modifier.fillMaxWidth().weight(1f).background(androidx.compose.ui.graphics.Color.Black), Alignment.Center) {
            if (file.video) key(file.uri, cut) { app.absentmotion.platform.ExportMediaPreview(ExportKind.Video, listOf(file.uri), window = cut) }
            else {
                val picture by produceState(cachedMediaPicture(file), file.uri) { value = mediaPicture(context, file) ?: value }
                picture?.let { Image(it.asImageBitmap(), file.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            }
        }
        if (file.video && file.durationMs > ShortestCut) CutStrip(file.durationMs.toInt(), cut ?: 0..file.durationMs.toInt(), onCut)
    }
}

private fun cachedMediaPicture(file: DeviceMedia) = app.absentmotion.media.cachedMediaThumbnail(file.uri)

private suspend fun mediaPicture(context: android.content.Context, file: DeviceMedia): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
    if (file.svg) null else runCatching { app.absentmotion.media.uprightPicture(context, file.uri, 1280) }.getOrNull()
}

@Composable
private fun CutStrip(length: Int, cut: IntRange, onCut: (IntRange) -> Unit) = Ltr {
    var from by remember(cut) { mutableIntStateOf(cut.first) }
    var to by remember(cut) { mutableIntStateOf(cut.last) }
    val done by rememberUpdatedState(onCut)
    val description = stringResource(R.string.media_cut)
    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(clock(from), Modifier.width(56.dp), color = Am.OnDark, fontSize = 12.sp, maxLines = 1)
        Canvas(Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = description }.pointerInput(length, cut) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val pad = 12.dp.toPx()
                fun at(x: Float) = cutValue(x, size.width.toFloat(), pad, length)
                val start = at(down.position.x)
                val left = cutLeft(start, from, to)
                fun move(x: Float) = cutMoved(left, at(x), from, to, length).let { from = it.first; to = it.last }
                move(down.position.x)
                drag(down.id) { move(it.position.x); it.consume() }
                done(from..to)
            }
        }) { drawCutStrip(from, to, length) }
        Text(clock(to), Modifier.width(56.dp).padding(start = 8.dp), color = Am.OnDark, fontSize = 12.sp, maxLines = 1)
    }
}

internal fun cutValue(x: Float, width: Float, pad: Float, length: Int): Int = (((x - pad) / (width - 2 * pad)).coerceIn(0f, 1f) * length).toInt()

internal fun cutLeft(start: Int, from: Int, to: Int): Boolean = kotlin.math.abs(start - from) < kotlin.math.abs(start - to) || from == to && start < from

internal fun cutMoved(left: Boolean, value: Int, from: Int, to: Int, length: Int): IntRange =
    if (left) value.coerceIn(0, to - ShortestCut)..to else from..value.coerceIn(from + ShortestCut, length)

internal fun DrawScope.drawCutStrip(from: Int, to: Int, length: Int) {
    val pad = 12.dp.toPx()
    val room = size.width - 2 * pad
    val top = size.height / 2 - 14.dp.toPx()
    val tall = 28.dp.toPx()
    val a = pad + room * from / length
    val b = pad + room * to / length
    val round = CornerRadius(5.dp.toPx())
    drawRoundRect(Am.Field, Offset(pad, top), Size(room, tall), round)
    drawRoundRect(Am.Accent.copy(alpha = 0.3f), Offset(a, top), Size(b - a, tall))
    for (x in floatArrayOf(a - 10.dp.toPx(), b)) drawRoundRect(Am.Accent, Offset(x, top), Size(10.dp.toPx(), tall), round)
}
