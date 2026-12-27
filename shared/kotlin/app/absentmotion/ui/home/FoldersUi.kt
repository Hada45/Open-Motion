package app.absentmotion.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.library.Folder
import app.absentmotion.library.Folders
import app.absentmotion.library.ProjectInfo
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.Toast
import app.absentmotion.ui.AppDialog
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.enterFade
import app.absentmotion.ui.theme.presence
import app.absentmotion.ui.theme.withUiFont
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class FolderAsks {
    var moving by mutableStateOf<List<ProjectInfo>?>(null)
    var renaming by mutableStateOf<Folder?>(null)
    var deleting by mutableStateOf<Folder?>(null)
    val busy: Boolean get() = moving != null || renaming != null || deleting != null
}

@Composable
internal fun rememberFolderSave(): (() -> Boolean) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return { work ->
        scope.launch {
            val saved = withContext(Dispatchers.IO) { work() }
            if (!saved) Toast.makeText(context, context.getString(R.string.home_folder_failed), Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
internal fun FolderDialogs(folders: Folders, asks: FolderAsks, onMoved: () -> Unit) {
    val save = rememberFolderSave()
    asks.moving?.let { infos ->
        val assets = infos.first().isElement
        val ids = infos.map { it.id }
        val own = folders.all.filter { it.assets == assets }.byName(LocalConfiguration.current.locales[0])
        var naming by remember(infos) { mutableStateOf(own.isEmpty()) }
        val close = { asks.moving = null }
        fun move(work: () -> Boolean) {
            close()
            onMoved()
            save(work)
        }
        if (naming) FolderNameDialog(stringResource(R.string.home_new_folder), "", { if (own.isEmpty()) close() else naming = false }) { name -> move { folders.create(name, assets, ids) } }
        else AppDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.home_move_to_folder), color = Am.Navy) },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    for (folder in own) FolderLine(HomeIcons.Folder, folder.name, ids.all { it in folder.items }) { move { folders.move(ids, folder.id) } }
                    FolderLine(HomeIcons.ProjectsTabOff, stringResource(R.string.home_no_folder), infos.all { folders.of(it) == null }) { move { folders.move(ids, null) } }
                }
            },
            dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, onClick = close) },
            confirmButton = { DialogPill(stringResource(R.string.home_new_folder)) { naming = true } },
            containerColor = Am.Card,
        )
    }
    asks.renaming?.let { folder ->
        FolderNameDialog(stringResource(R.string.rename), folder.name, { asks.renaming = null }) { name ->
            asks.renaming = null
            save { folders.rename(folder.id, name) }
        }
    }
    asks.deleting?.let { folder ->
        val close = { asks.deleting = null }
        val delete = {
            close()
            save { folders.delete(folder.id) }
        }
        val title = stringResource(R.string.home_delete_folder_title)
        val body = stringResource(R.string.home_delete_folder_body)
        if (deskLayout) DeskConfirm(title, folder.name, body, stringResource(R.string.delete), danger = true, onCancel = close, onConfirm = delete)
        else AppDialog(
            onDismissRequest = close,
            title = { Text(title, color = Am.Navy) },
            text = { Text(body, color = Am.Navy) },
            dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, onClick = close) },
            confirmButton = { DialogPill(stringResource(R.string.delete), onClick = delete) },
            containerColor = Am.Card,
        )
    }
}

@Composable
private fun FolderLine(icon: ImageVector, name: String, current: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).selectable(current, role = Role.RadioButton, onClick = onClick).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = Am.Navy)
        Text(name, Modifier.weight(1f), color = Am.Navy, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (current) Icon(PanelIcons.Check, null, Modifier.size(20.dp), tint = Am.HomeAccent)
    }
}

@Composable
private fun FolderNameDialog(title: String, start: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
    val ready = Folders.cleanName(text.text).isNotEmpty()
    val done = { if (ready) onDone(text.text) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, color = Am.Navy) },
        text = {
            BasicTextField(
                text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus).clip(RoundedCornerShape(10.dp)).background(Am.HomeBg).padding(12.dp),
                textStyle = TextStyle(color = Am.Navy, fontSize = 16.sp, textDirection = TextDirection.Content).withUiFont(), singleLine = true, cursorBrush = SolidColor(Am.Navy),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { done() }),
                decorationBox = { inner ->
                    Box {
                        if (text.text.isEmpty()) Text(stringResource(R.string.home_folder_name), color = Am.HomeDim, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        inner()
                    }
                },
            )
        },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, onClick = onDismiss) },
        confirmButton = { DialogPill(stringResource(R.string.done), enabled = ready) { done() } },
        containerColor = Am.Card,
    )
}

@Composable
internal fun folderCount(row: ListRow.Dir): String = pluralStringResource(R.plurals.home_folder_items, row.items.size, row.items.size)

@Composable
internal fun FolderPictures(row: ListRow.Dir, modifier: Modifier, gap: Dp, corner: Dp, picture: @Composable (ProjectInfo) -> ImageBitmap?) {
    val first = row.items.filter { it.thumbnail != null }.take(4)
    if (first.isEmpty()) Box(modifier, Alignment.Center) { Icon(HomeIcons.Folder, null, Modifier.size(32.dp), tint = Am.HomeDim) }
    else Column(modifier, Arrangement.spacedBy(gap)) {
        for (line in 0..1) Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(gap)) {
            for (i in line * 2..line * 2 + 1) Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(corner)).background(Am.HomeLine)) {
                first.getOrNull(i)?.let { info -> key(info.id) { picture(info)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } } }
            }
        }
    }
}

@Composable
internal fun FolderCard(
    row: ListRow.Dir, modifier: Modifier, enabled: Boolean, vibrate: Boolean, menuOpen: Boolean, onMenu: (Rect) -> Unit, onDismissMenu: () -> Unit,
    onOpen: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit, square: Boolean = false, picture: @Composable (ProjectInfo) -> ImageBitmap?,
) {
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val pick = remember { HoldPick() }
    val menu = { coords[0]?.let { onMenu(it.boundsInRoot()) } ?: Unit }
    Box(
        modifier.padding(bottom = 12.dp).fillMaxWidth().then(if (square) Modifier.aspectRatio(1f) else Modifier.heightIn(min = 96.dp)).alpha(if (enabled) 1f else 0.4f)
            .onGloballyPositioned { coords[0] = it }
            .clip(RoundedCornerShape(12.dp)).background(Am.Card)
            .combinedClickable(enabled = enabled, onLongClick = menu, onClick = onOpen),
    ) {
        if (square) {
            FolderPictures(row, Modifier.fillMaxSize().background(Am.HomePanel).padding(5.dp), 4.dp, 8.dp, picture)
            SquareCaption(row.folder.name, false) { FolderFact(folderCount(row), Color.White) }
        } else {
            FolderPictures(row, Modifier.padding(8.dp).size(80.dp).clip(RoundedCornerShape(8.dp)).background(Am.HomePanel).padding(5.dp), 4.dp, 5.dp, picture)
            Column(Modifier.align(Alignment.CenterStart).padding(start = 104.dp, end = 52.dp), Arrangement.spacedBy(8.dp)) {
                Text(row.folder.name, color = Am.Navy, fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                FolderFact(folderCount(row), Am.HomeDim)
            }
        }
        Box(
            Modifier.align(if (square) Alignment.TopEnd else Alignment.CenterEnd).size(48.dp).clickable(enabled = enabled, onClick = menu).then(if (enabled) Modifier.holdToPick(pick, vibrate, menu) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (square) Box(Modifier.size(32.dp).background(PictureShade, CircleShape))
            Icon(HomeIcons.More, stringResource(R.string.home_more), Modifier.size(24.dp), tint = if (square) Color.White else Am.HomeDim)
        }
        Box(Modifier.align(Alignment.BottomEnd).offset(y = 8.dp)) {
            RefMenu(menuOpen, onDismissMenu, Am.Card, RoundedCornerShape(14.dp), Modifier.width(270.dp)) {
                MenuRow(stringResource(R.string.rename), HomeIcons.Pencil, onRename, pick)
                MenuRow(stringResource(R.string.home_delete_folder), HomeIcons.Delete, onDelete, pick)
            }
        }
    }
}

@Composable
internal fun FolderFact(text: String, color: Color, modifier: Modifier = Modifier) {
    Row(modifier.heightIn(min = 16.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Icon(HomeIcons.Folder, stringResource(R.string.home_folder), Modifier.size(16.dp), tint = color)
        Text(text, color = color, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun EmptyFolder(modifier: Modifier, onBack: () -> Unit) {
    Column(modifier.enterFade().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 16.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Box(Modifier.size(88.dp).background(Am.HomePanel, CircleShape), Alignment.Center) { Icon(HomeIcons.Folder, null, Modifier.size(40.dp), tint = Am.HomeMid) }
        Text(stringResource(R.string.home_folder_empty), Modifier.padding(top = 18.dp), color = Am.Navy, fontSize = 24.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(stringResource(R.string.home_folder_empty_body), Modifier.padding(top = 6.dp).widthIn(max = 340.dp), color = Am.HomeMid, fontSize = 16.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
        DialogPill(stringResource(R.string.home_back), Modifier.padding(top = 20.dp), primary = false, onClick = onBack)
    }
}

@Composable
internal fun MovePill(modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.presence(rise = 12.dp).heightIn(min = 48.dp).shadow(8.dp, CircleShape).clip(CircleShape).background(Am.Navy).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Icon(HomeIcons.Folder, null, Modifier.size(20.dp), tint = Am.OnNavy)
        Text(stringResource(R.string.home_move_to_folder), color = Am.OnNavy, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

internal class FolderDrag {
    var held: List<ProjectInfo>? = null
    val spots = HashMap<String, LayoutCoordinates>()
    var items by mutableStateOf<List<ProjectInfo>?>(null)
    var at by mutableStateOf(Offset.Zero)
    var over by mutableStateOf<String?>(null)
    var edge by mutableIntStateOf(0)

    fun spot(id: String): Modifier = Modifier.onGloballyPositioned { spots[id] = it }

    fun end() {
        held = null
        items = null
        over = null
        edge = 0
    }
}

@Composable
internal fun Modifier.dragsToFolders(drag: FolderDrag, onDrag: (List<ProjectInfo>) -> Unit, onDrop: (List<ProjectInfo>, String) -> Unit): Modifier {
    val pane = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val dragged by rememberUpdatedState(onDrag)
    val dropped by rememberUpdatedState(onDrop)
    return onGloballyPositioned { pane[0] = it }.pointerInput(drag) {
        val slop = 8.dp.toPx()
        val margin = 48.dp.toPx()
        fun under(at: Offset): String? = drag.spots.entries.firstOrNull { (_, spot) -> spot.isAttached && pane[0]?.localBoundingBoxOf(spot)?.contains(at) == true }?.key
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            drag.held = null
            val down = awaitPointerEvent().changes.first()
            val items = drag.held
            if (items == null || down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        if (drag.items != null) under(change.position)?.let { dropped(items, it) }
                        break
                    }
                    if (drag.items == null) {
                        if (change.isConsumed) break
                        if ((change.position - down.position).getDistance() < slop) continue
                        drag.items = items
                        dragged(items)
                    }
                    change.consume()
                    drag.at = change.position
                    drag.over = under(change.position)
                    drag.edge = if (change.position.y < margin) -1 else if (change.position.y > size.height - margin) 1 else 0
                }
            } finally {
                drag.end()
            }
        }
    }
}

@Composable
internal fun BoxScope.FolderDragGhost(drag: FolderDrag, grid: LazyGridState) {
    val speed = with(LocalDensity.current) { 700.dp.toPx() }
    LaunchedEffect(drag.edge) {
        val way = drag.edge
        if (way == 0) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (if (way < 0) grid.canScrollBackward else grid.canScrollForward) {
            val now = withFrameNanos { it }
            grid.scrollBy(way * speed * (now - last) / 1e9f)
            last = now
        }
    }
    val items = drag.items ?: return
    Row(
        Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset { IntOffset(drag.at.x.toInt() + 14.dp.roundToPx(), drag.at.y.toInt() + 10.dp.roundToPx()) }
            .widthIn(max = 260.dp).shadow(12.dp, RoundedCornerShape(10.dp)).background(Am.Card, RoundedCornerShape(10.dp)).border(1.dp, Am.HomeAccent, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Icon(HomeIcons.ProjectsTabOff, null, Modifier.size(18.dp), tint = Am.Navy)
        Text(
            if (items.size == 1) items[0].title else pluralStringResource(R.plurals.home_selected, items.size, items.size),
            color = Am.Navy, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
