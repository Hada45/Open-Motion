package app.absentmotion.ui.home

import app.absentmotion.ui.editor.panels.textScale
import app.absentmotion.ui.export.icon
import app.absentmotion.ui.export.title
import androidx.compose.animation.core.Animatable
import app.absentmotion.ui.AppDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.absentmotion.R
import app.absentmotion.library.AppSettings
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.export.ExportIcons
import app.absentmotion.ui.editor.effects.EffectIcons
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Motion
import app.absentmotion.ui.theme.animatedColor
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

internal class ToolSlide {
    var order: List<String> = emptyList()
    var at by mutableStateOf<Offset?>(null)
    var size = IntSize.Zero
    var from: Offset = Offset.Zero
    var pending by mutableStateOf(false)
    val progress = Animatable(1f)
    var job: Job? = null
}

internal class ToolBoard(var order: List<String>) {
    var coords: LayoutCoordinates? = null
    var viewport: LayoutCoordinates? = null
    val slides = HashMap<String, ToolSlide>()
    var dragging by mutableStateOf<String?>(null)
    var dragAt by mutableStateOf(Offset.Zero)
    var grab = Offset.Zero

    fun lifted(id: String): Offset = dragAt - grab - (slides[id]?.at ?: Offset.Zero)

    fun under(point: Offset): String? = order.firstOrNull { id ->
        val slide = slides[id]
        val at = slide?.at
        slide != null && at != null && point.x in at.x..at.x + slide.size.width && point.y in at.y..at.y + slide.size.height
    }

    fun target(): Int? {
        val id = dragging ?: return null
        val size = slides[id]?.size ?: return null
        val center = dragAt - grab + Offset(size.width / 2f, size.height / 2f)
        return order.indexOfFirst { other ->
            val slide = slides[other]
            val at = slide?.at
            other != id && slide != null && at != null && abs(center.x - at.x - slide.size.width / 2f) < slide.size.width / 4f &&
                abs(center.y - at.y - slide.size.height / 2f) < slide.size.height / 4f
        }.takeIf { it >= 0 }
    }

    fun drop(scope: kotlinx.coroutines.CoroutineScope) {
        val id = dragging ?: return
        slides[id]?.let { slide ->
            slide.from = lifted(id)
            slide.pending = true
            slide.job?.cancel()
            slide.job = scope.launch {
                slide.progress.snapTo(0f)
                slide.pending = false
                slide.progress.animateTo(1f, Motion.enter())
                slide.from = Offset.Zero
            }
        }
        dragging = null
    }
}

internal fun Modifier.animateToolPlace(board: ToolBoard, id: String, scope: kotlinx.coroutines.CoroutineScope): Modifier {
    val slide = board.slides.getOrPut(id) { ToolSlide().also { it.order = board.order } }
    return onPlaced { coords ->
        val host = board.coords
        if (host == null || !host.isAttached || !coords.isAttached) return@onPlaced
        val current = host.localPositionOf(coords, Offset.Zero)
        val prev = slide.at
        slide.at = current
        slide.size = coords.size
        if (slide.order != board.order) {
            slide.order = board.order
            if (prev != null) {
                val visual = if (slide.pending) slide.from else slide.from * (1f - slide.progress.value)
                val delta = (prev + visual) - current
                if (delta.getDistanceSquared() > 1f) {
                    slide.from = delta
                    slide.pending = true
                    slide.job?.cancel()
                    slide.job = scope.launch {
                        slide.progress.snapTo(0f)
                        slide.pending = false
                        slide.progress.animateTo(1f, Motion.enter())
                        slide.from = Offset.Zero
                    }
                }
            }
        }
    }.graphicsLayer {
        val lifted = board.dragging == id
        val d = if (lifted) board.lifted(id) else if (slide.pending) slide.from else slide.from * (1f - slide.progress.value)
        translationX = d.x
        translationY = d.y
        scaleX = if (lifted) 1.03f else 1f
        scaleY = scaleX
    }.zIndex(if (board.dragging == id) 1f else 0f)
}

@Composable
internal fun CustomizeToolsSheet(settings: AppSettings, onClose: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val project = tab == 1
    var pageOrder by remember { mutableStateOf(settings.toolOrder) }
    var pageHidden by remember { mutableStateOf(settings.toolsHidden) }
    var projectOrder by remember { mutableStateOf(settings.projectToolOrder) }
    var projectHidden by remember { mutableStateOf(settings.projectToolsHidden) }
    val order = if (project) projectOrder else pageOrder
    val hidden = if (project) projectHidden else pageHidden
    val listed = order.filter { !project || it != "downloader" || app.absentmotion.platform.videoDownloader().available }
    val shown = listed.filterNot { it in hidden }
    val off = listed.filter { it in hidden }
    fun write(next: List<String>, nextHidden: Set<String>) {
        if (project) { projectOrder = next; projectHidden = nextHidden }
        else { pageOrder = next; pageHidden = nextHidden }
    }
    fun load() {
        pageOrder = settings.toolOrder; pageHidden = settings.toolsHidden
        projectOrder = settings.projectToolOrder; projectHidden = settings.projectToolsHidden
    }
    fun save() {
        settings.toolOrder = pageOrder; settings.toolsHidden = pageHidden
        settings.projectToolOrder = projectOrder; settings.projectToolsHidden = projectHidden
        load()
    }
    val changed = pageOrder != settings.toolOrder || pageHidden != settings.toolsHidden ||
        projectOrder != settings.projectToolOrder || projectHidden != settings.projectToolsHidden
    var asking by remember { mutableStateOf(false) }
    val board = remember(tab) { ToolBoard(shown) }
    board.order = shown
    val scope = rememberCoroutineScope()
    fun reorder() {
        val to = board.target() ?: return
        val next = movedToolOrder(board.order, board.order.indexOf(board.dragging), to)
        if (next != board.order) { board.order = next; write(next + order.filterNot { it in next }, hidden) }
    }
    val defaultHidden = if (project) emptySet() else DefaultHiddenTools
    val defaultOrder = toolOrder(emptyList(), project)
    val canReset = order != defaultOrder || hidden != defaultHidden
    ToolSheet(stringResource(R.string.tools_customize), { if (changed) asking = true else onClose() }, bottom = {
        Row(Modifier.fillMaxWidth().background(Am.Card).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            if (changed) {
                BigButton(stringResource(R.string.discard), Modifier.weight(1f), primary = false) { load() }
                BigButton(stringResource(R.string.tools_save), Modifier.weight(1f), onClick = ::save)
            } else {
                BigButton(stringResource(R.string.audiofx_reset), Modifier.weight(1f), primary = false, enabled = canReset) { write(defaultOrder, defaultHidden) }
                BigButton(stringResource(R.string.done), Modifier.weight(1f), onClick = onClose)
            }
        }
    }) {
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(22.dp)).background(Am.Card).padding(4.dp).selectableGroup()) {
            listOf(R.string.tools_customize_page, R.string.tools_customize_project).forEachIndexed { i, label ->
                val on = tab == i
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(animatedColor(if (on) Am.Navy else Color.Transparent))
                        .selectable(on, role = Role.Tab) { board.dragging = null; tab = i },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(label), color = animatedColor(if (on) Am.OnNavy else Am.Navy), fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (project) {
            ProjectToolsEditor(order, hidden, shown, off, settings.vibration, ::write)
        } else {
            Column(Modifier.fillMaxWidth().onPlaced { board.coords = it }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shown.forEach { id ->
                    key(id) {
                        CustomizeRow(id, true, Modifier.animateToolPlace(board, id, scope), { write(order, hidden + id) }) {
                            DragGrip(board, id, tab, settings.vibration, scope) { reorder() }
                        }
                    }
                }
            }
            if (off.isNotEmpty()) {
                Text(stringResource(R.string.tools_not_shown), Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp), color = Am.HomeDim, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    off.forEach { id -> key(id) { CustomizeRow(id, false, Modifier, { write(order, hidden - id) }) { Spacer(Modifier.size(44.dp)) } } }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    if (asking) AppDialog(
        onDismissRequest = { asking = false },
        title = { Text(stringResource(R.string.tools_unsaved_title), color = Am.Navy) },
        dismissButton = { DialogPill(stringResource(R.string.discard), primary = false) { asking = false; onClose() } },
        confirmButton = { DialogPill(stringResource(R.string.tools_save)) { asking = false; save(); onClose() } },
        containerColor = Am.Card,
    )
}

private const val DropSlot = ""
private val BlockHeight = 96.dp

private class BlockDrop(val board: ToolBoard) {
    var grid: LayoutCoordinates? = null
    var columns = 1
    var row = 1f
    var rtl = false
    var order: List<String> = emptyList()
    var hidden: Set<String> = emptySet()
    var shown: List<String> = emptyList()
    var change: (List<String>, Set<String>) -> Unit = { _, _ -> }
    var index by mutableStateOf<Int?>(null)
    var arrived by mutableStateOf<String?>(null)

    fun commit(next: List<String>, nextHidden: Set<String>) {
        shown = next
        hidden = nextHidden
        order = next + order.filterNot { it in next }
        change(order, nextHidden)
    }

    fun remove(id: String) {
        arrived = id
        hidden = hidden + id
        shown = shown - id
        change(order, hidden)
    }

    fun add(id: String) {
        arrived = id
        commit(shown + id, hidden - id)
    }

    private fun cell(): Int? {
        val id = board.dragging ?: return null
        val host = board.coords ?: return null
        val area = grid ?: return null
        val size = board.slides[id]?.size ?: return null
        if (!host.isAttached || !area.isAttached) return null
        val at = board.dragAt - board.grab + Offset(size.width / 2f, size.height / 2f) - host.localPositionOf(area, Offset.Zero)
        if (at.x < 0f || at.x > area.size.width || at.y < -row / 2f || at.y > area.size.height + row / 2f) return null
        val column = (at.x / (area.size.width / columns).coerceAtLeast(1)).toInt().coerceIn(0, columns - 1)
        return (at.y / row).toInt().coerceAtLeast(0) * columns + if (rtl) columns - 1 - column else column
    }

    fun move() {
        val id = board.dragging ?: return
        val at = cell()
        if (id in hidden) { index = at?.coerceIn(0, shown.size); return }
        val from = shown.indexOf(id)
        val to = (at ?: return).coerceIn(0, shown.size - 1)
        if (from >= 0 && from != to) commit(movedToolOrder(shown, from, to), hidden)
    }

    fun dropped() {
        val id = board.dragging ?: return
        val at = index
        index = null
        if (id !in hidden || at == null) return
        arrived = id
        commit(shown.toMutableList().apply { add(at.coerceIn(0, size), id) }, hidden - id)
    }
}

@Composable
private fun ProjectToolsEditor(order: List<String>, hidden: Set<String>, shown: List<String>, off: List<String>, vibrate: Boolean, onChange: (List<String>, Set<String>) -> Unit) {
    val board = remember { ToolBoard(emptyList()) }
    val drop = remember { BlockDrop(board) }
    val scope = rememberCoroutineScope()
    drop.order = order
    drop.hidden = hidden
    drop.shown = shown
    drop.change = onChange
    drop.rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    drop.row = with(LocalDensity.current) { BlockHeight.toPx() }
    val slot = drop.index?.takeIf { board.dragging in hidden }
    val top = if (slot != null) shown.toMutableList().apply { add(slot.coerceIn(0, size), DropSlot) } else shown
    board.order = top + "|" + off
    val userTools = rememberUserTools().filter { "editor" in it.manifest.where && it.usable }
    Column(Modifier.fillMaxWidth().onPlaced { board.coords = it }) {
        app.absentmotion.ui.editor.ProjectToolsPreview(Modifier.fillMaxWidth()) { columns ->
            drop.columns = columns
            BlockGrid(columns, 1, Modifier.fillMaxWidth().onPlaced { drop.grid = it }) {
                top.forEach { id ->
                    key(id) {
                        if (id == DropSlot) Box(Modifier.padding(6.dp).border(1.5.dp, Am.OnDark.copy(alpha = 0.35f), RoundedCornerShape(12.dp)))
                        else ToolBlock(id, true, drop, vibrate, scope)
                    }
                }
                userTools.forEach { tool ->
                    key(UserToolPrefix + tool.key) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(remember(tool.hash) { toolLogo(tool) } ?: HomeIcons.ToolsTab, null, Modifier.size(28.dp), tint = Am.OnDark)
                            Text(tool.manifest.name, Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp), color = Am.OnDark, fontSize = 12.sp, lineHeight = 14.sp, textAlign = TextAlign.Center, maxLines = 3)
                        }
                    }
                }
            }
        }
        if (off.isNotEmpty()) {
            Text(stringResource(R.string.tools_not_shown), Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp), color = Am.HomeDim, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            BoxWithConstraints(Modifier.fillMaxWidth().background(Am.Panel, RoundedCornerShape(16.dp)).padding(vertical = 4.dp)) {
                BlockGrid(maxOf(1, (maxWidth / 80.dp).toInt()), 0, Modifier.fillMaxWidth()) {
                    off.forEach { id -> key(id) { ToolBlock(id, false, drop, vibrate, scope) } }
                }
            }
        }
    }
}

@Composable
private fun BlockGrid(columns: Int, minRows: Int, modifier: Modifier, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content, modifier) { items, constraints ->
        val width = constraints.maxWidth
        val cell = width / columns
        val row = BlockHeight.roundToPx()
        val placed = items.map { it.measure(androidx.compose.ui.unit.Constraints.fixed(cell, row)) }
        val rows = maxOf(minRows, (placed.size + columns - 1) / columns)
        layout(width, rows * row) {
            placed.forEachIndexed { i, item -> item.placeRelative((i % columns) * cell, (i / columns) * row) }
        }
    }
}

@Composable
private fun ToolBlock(id: String, shown: Boolean, drop: BlockDrop, vibrate: Boolean, scope: kotlinx.coroutines.CoroutineScope) {
    val board = drop.board
    val tool = toolInfo(id)
    val title = stringResource(tool.title)
    val fade = remember { Animatable(if (drop.arrived == id) 0f else 1f) }
    LaunchedEffect(Unit) { fade.animateTo(1f, androidx.compose.animation.core.tween(260, easing = Motion.EaseOut)) }
    val lifted = board.dragging == id
    DragHandle(
        board, id, Unit, vibrate, scope,
        Modifier.animateToolPlace(board, id, scope).graphicsLayer { alpha = fade.value }
            .background(if (lifted) Am.FieldHi else Color.Transparent, RoundedCornerShape(12.dp)),
        slop = true, onMove = drop::move, onDrop = drop::dropped,
    ) {
        Column(Modifier.fillMaxSize().graphicsLayer { alpha = if (shown || lifted) 1f else 0.6f }.clearAndSetSemantics { contentDescription = title }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(tool.icon, null, Modifier.size(28.dp), tint = Am.OnDark)
            Text(title, Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp), color = Am.OnDark, fontSize = 12.sp, lineHeight = 14.sp, textAlign = TextAlign.Center, maxLines = 3)
        }
        val action = stringResource(if (shown) R.string.added_effect_remove else R.string.palette_add)
        Box(
            Modifier.align(Alignment.TopEnd).padding(2.dp).size(32.dp).clip(CircleShape)
                .clickable(role = Role.Button) { if (shown) drop.remove(id) else drop.add(id) }
                .semantics { contentDescription = "$action $title" },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(20.dp).background(if (shown) Am.Warning else Am.Accent, CircleShape), contentAlignment = Alignment.Center) {
                Icon(if (shown) ChromeIcons.Close else ChromeIcons.Plus, null, Modifier.size(11.dp), tint = if (shown) Am.Card else Am.OnAccent)
            }
        }
    }
}

@Composable
internal fun DragGrip(board: ToolBoard, id: String, page: Any, vibrate: Boolean, scope: kotlinx.coroutines.CoroutineScope, onMove: () -> Unit) {
    DragHandle(board, id, page, vibrate, scope, Modifier.size(44.dp).testTag("grip-" + id), slop = false, onMove = onMove) {
        Icon(EffectIcons.Grip, null, Modifier.size(20.dp), tint = Am.HomeMid)
    }
}

@Composable
private fun DragHandle(
    board: ToolBoard, id: String, page: Any, vibrate: Boolean, scope: kotlinx.coroutines.CoroutineScope, modifier: Modifier,
    slop: Boolean, onMove: () -> Unit, onDrop: () -> Unit = {}, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    var handle by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val haptic = LocalHapticFeedback.current
    val move by androidx.compose.runtime.rememberUpdatedState(onMove)
    val dropped by androidx.compose.runtime.rememberUpdatedState(onDrop)
    val buzz by androidx.compose.runtime.rememberUpdatedState(vibrate)
    Box(
        modifier.onPlaced { handle = it }.pointerInput(page, id) {
            fun at(local: Offset): Offset? {
                val host = board.coords ?: return null
                val own = handle ?: return null
                return if (host.isAttached && own.isAttached) host.localPositionOf(own, local) else null
            }
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val held = when {
                    down.type != androidx.compose.ui.input.pointer.PointerType.Mouse -> awaitLongPressOrCancellation(down.id)
                    slop -> awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                    else -> down
                } ?: return@awaitEachGesture
                val point = at(held.position) ?: return@awaitEachGesture
                held.consume()
                board.grab = point - (board.slides[id]?.at ?: Offset.Zero)
                board.dragAt = point
                board.dragging = id
                if (buzz) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                try {
                    drag(held.id) { change ->
                        change.consume()
                        at(change.position)?.let { board.dragAt = it; move() }
                    }
                } finally {
                    dropped()
                    board.drop(scope)
                }
            }
        },
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
internal fun CustomizeQuickSheet(settings: AppSettings, onClose: () -> Unit) {
    var draft by remember { mutableStateOf(settings.quickSettings) }
    var asking by remember { mutableStateOf(false) }
    fun save() { settings.quickSettings = draft; onClose() }
    ToolSheet(stringResource(R.string.settings_quick_customize), { if (draft != settings.quickSettings) asking = true else onClose() }, bottom = {
        Row(Modifier.fillMaxWidth().background(Am.Card).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            BigButton(stringResource(R.string.audiofx_reset), Modifier.weight(1f), primary = false, enabled = draft != QuickDefault) { draft = QuickDefault }
            BigButton(stringResource(R.string.tools_save), Modifier.weight(1f), onClick = ::save)
        }
    }) { QuickEditor(settings, draft) { draft = it } }
    if (asking) AppDialog(
        onDismissRequest = { asking = false },
        title = { Text(stringResource(R.string.quick_unsaved_title), color = Am.Navy) },
        dismissButton = { DialogPill(stringResource(R.string.discard), primary = false) { asking = false; onClose() } },
        confirmButton = { DialogPill(stringResource(R.string.tools_save)) { asking = false; save() } },
        containerColor = Am.Card,
    )
}

@Composable
internal fun CustomizeExportSheet(settings: AppSettings, onClose: () -> Unit) {
    val menu = settings.exportMenu
    val names = menu.map { it.first.name }
    val board = remember { ToolBoard(names) }
    board.order = names
    val scope = rememberCoroutineScope()
    ToolSheet(stringResource(R.string.export_customize), onClose, bottom = {
        Row(Modifier.fillMaxWidth().background(Am.Card).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            BigButton(stringResource(R.string.audiofx_reset), Modifier.weight(1f), primary = false, enabled = menu != app.absentmotion.export.ExportMenuDefault) { settings.exportMenu = app.absentmotion.export.ExportMenuDefault }
            BigButton(stringResource(R.string.done), Modifier.weight(1f), onClick = onClose)
        }
    }) {
        Column(Modifier.padding(16.dp).onPlaced { board.coords = it }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            menu.forEach { (kind, on) ->
                key(kind) {
                    Row(
                        Modifier.animateToolPlace(board, kind.name, scope).fillMaxWidth().height(52.dp).clip(RoundedCornerShape(12.dp)).background(Am.Card)
                            .toggleable(on, enabled = !on || menu.count { it.second } > 1, role = Role.Checkbox) { settings.exportMenu = menu.map { if (it.first == kind) kind to !on else it } }.padding(start = 14.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CheckMark(on)
                        Spacer(Modifier.width(14.dp))
                        kind.icon()?.let { Icon(it, null, Modifier.size(22.dp), tint = Am.Navy) } ?: app.absentmotion.ui.export.GifBadge()
                        Spacer(Modifier.width(12.dp))
                        Text(if (kind == app.absentmotion.export.ExportKind.FrameAs) app.absentmotion.export.frameTitle(app.absentmotion.export.ImageKind.Jpeg) else stringResource(kind.title()), Modifier.weight(1f), color = Am.Navy, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        DragGrip(board, kind.name, Unit, settings.vibration, scope) {
                            val to = board.target() ?: return@DragGrip
                            val next = movedToolOrder(board.order, board.order.indexOf(board.dragging), to)
                            if (next != board.order) { board.order = next; settings.exportMenu = next.map { name -> menu.first { it.first.name == name } } }
                        }
                    }
                }
            }
        }
    }
}

private val QuickSlot = 44.dp

@Composable
internal fun QuickEditor(settings: AppSettings, chosen: List<String> = settings.quickSettings, onChosen: (List<String>) -> Unit = { settings.quickSettings = it }) {
    val shown = chosen - "app"
    val off = QuickAll.filterNot { it in chosen }
    val board = remember { ToolBoard(shown) }
    board.order = shown
    val scope = rememberCoroutineScope()
    val frame = RoundedCornerShape(12.dp)
    Spacer(Modifier.height(12.dp))
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val width = minOf(DrawerWidth, maxWidth - QuickSlot * 2)
        Column {
            Box {
                Box(Modifier.matchParentSize().padding(horizontal = QuickSlot).clip(frame).background(Am.Card).border(1.dp, Am.HomeLine, frame))
                Column(Modifier.onPlaced { board.coords = it }) {
                    QuickLine(width, null) { DrawerTitle() }
                    QuickLine(width, false) { Inert(quickLabel("app")) { QuickItem("app", settings, {}, {}) } }
                    var last: String? = "app"
                    shown.forEach { id ->
                        if (quickGap(last, id)) Spacer(Modifier.height(CardGap))
                        last = id
                        key(id) {
                            Row(Modifier.animateToolPlace(board, id, scope), verticalAlignment = Alignment.CenterVertically) {
                                QuickToggle(false) { onChosen(chosen - id) }
                                Box(Modifier.width(width)) { Inert(quickLabel(id)) { QuickItem(id, settings, {}, {}) } }
                                DragGrip(board, id, Unit, settings.vibration, scope) {
                                    val to = board.target() ?: return@DragGrip
                                    val next = movedToolOrder(board.order, board.order.indexOf(board.dragging), to)
                                    if (next != board.order) { board.order = next; onChosen(listOf("app") + next) }
                                }
                            }
                        }
                    }
                    QuickLine(width, false) { Inert(stringResource(R.string.camera_open_settings)) { DrawerCog {} } }
                }
            }
            if (off.isNotEmpty()) {
                Text(stringResource(R.string.tools_not_shown), Modifier.padding(start = QuickSlot + 4.dp, top = 20.dp, bottom = 8.dp), color = Am.HomeDim, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    off.forEach { id ->
                        key(id) {
                            QuickLine(width, true, { onChosen(chosen + id) }) {
                                Box(Modifier.fillMaxWidth().clip(frame).background(Am.Card).padding(vertical = 6.dp)) { Inert(quickLabel(id)) { QuickItem(id, settings, {}, {}) } }
                            }
                        }
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun QuickLine(width: androidx.compose.ui.unit.Dp, add: Boolean?, onToggle: () -> Unit = {}, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        when (add) {
            null -> Spacer(Modifier.size(QuickSlot))
            false -> Box(Modifier.size(QuickSlot), contentAlignment = Alignment.Center) { Icon(ExportIcons.Lock, null, Modifier.size(18.dp), tint = Am.HomeMid) }
            true -> QuickToggle(true, onToggle)
        }
        Box(Modifier.width(width)) { content() }
        Spacer(Modifier.size(QuickSlot))
    }
}

@Composable
private fun QuickToggle(add: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(QuickSlot).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(24.dp).background(if (add) Am.Accent else Am.Warning, CircleShape), contentAlignment = Alignment.Center) {
            Icon(
                if (add) ChromeIcons.Plus else ChromeIcons.Minus, stringResource(if (add) R.string.palette_add else R.string.added_effect_remove),
                Modifier.size(14.dp), tint = if (add) Am.OnAccent else Am.Card,
            )
        }
    }
}

@Composable
private fun Inert(label: String, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = label }.focusProperties { canFocus = false }) {
        content()
        Box(Modifier.matchParentSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } })
    }
}

@Composable
private fun CheckMark(on: Boolean) {
    Box(
        Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(animatedColor(if (on) Am.Accent else Color.Transparent))
            .border(2.dp, animatedColor(if (on) Am.Accent else Am.HomeMid), RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (on) Icon(PanelIcons.Check, null, Modifier.size(16.dp), tint = Am.OnAccent)
    }
}

@Composable
internal fun CustomizeRow(id: String, on: Boolean, modifier: Modifier, onToggle: () -> Unit, end: @Composable () -> Unit) {
    val tool = toolInfo(id)
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(12.dp)).background(Am.Card)
            .toggleable(on, role = Role.Checkbox) { onToggle() }.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckMark(on)
        Spacer(Modifier.width(14.dp))
        Box(Modifier.size(40.dp).background(Am.Navy, CircleShape), contentAlignment = Alignment.Center) {
            Icon(tool.icon, null, Modifier.size(20.dp), tint = Am.OnNavy)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val roomy = textScale > 1f || androidx.compose.ui.text.intl.Locale.current.language != "en"
            Text(stringResource(tool.title), color = Am.Navy, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = if (roomy) 2 else 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(tool.about), color = Am.HomeDim, fontSize = 13.sp, lineHeight = 17.sp, maxLines = if (roomy) 4 else 1, overflow = TextOverflow.Ellipsis)
        }
        end()
    }
}
