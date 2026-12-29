package app.absentmotion.ui.home

import app.absentmotion.ui.editor.panels.textScale
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.animation.AnimatedVisibility
import app.absentmotion.ui.AppDialog
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.composed
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import app.absentmotion.export.formatBytes
import app.absentmotion.platform.BitmapFactory
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.Uri
import app.absentmotion.platform.rememberLauncherForActivityResult
import app.absentmotion.platform.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import app.absentmotion.platform.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.absentmotion.ui.adaptive.AdaptiveWindow
import app.absentmotion.ui.adaptive.LocalAdaptiveSpace
import app.absentmotion.ui.adaptive.adaptiveWindowIsWide
import app.absentmotion.platform.sheetDialogProperties
import app.absentmotion.library.AppSettings
import app.absentmotion.library.CommunityInfo
import app.absentmotion.library.Folder
import app.absentmotion.library.Folders
import app.absentmotion.library.ImportReport
import app.absentmotion.library.ProjectInfo
import app.absentmotion.library.ProjectStore
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.editor.LocalTablet
import app.absentmotion.ui.editor.LocalWide
import app.absentmotion.ui.editor.NoMatches
import app.absentmotion.ui.editor.SearchField
import app.absentmotion.ui.editor.scrollShade
import app.absentmotion.ui.editor.TextIcons
import app.absentmotion.ui.editor.matchesSearch
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Motion
import app.absentmotion.ui.theme.Presence
import app.absentmotion.i18n.UiText
import app.absentmotion.ui.theme.animatedColor
import app.absentmotion.ui.theme.enterFade
import app.absentmotion.ui.theme.enterOnce
import app.absentmotion.ui.theme.presence
import app.absentmotion.ui.theme.pressScale
import app.absentmotion.ui.theme.pressShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import app.absentmotion.i18n.text
import app.absentmotion.ui.HoldName

private val Grey get() = Am.HomeDim
private val FactText get() = Am.HomeDim
private val MenuScrim get() = Am.MenuScrim
private val BarHeight = 72.dp
private val PlusOverhang = 16.dp
internal fun newProjectIsAsset(page: Int, tab: Int) = page == 0 && tab == 1
internal fun dateHeader(locale: Locale): DateTimeFormatter =
    if (locale.language == "en") DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
    else DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.LONG).withLocale(locale)

internal sealed interface ListRow {
    data class Date(val text: String) : ListRow
    data class Card(val info: ProjectInfo) : ListRow
    data class Dir(val folder: Folder, val items: List<ProjectInfo>) : ListRow
}

internal class HomeList(val shown: List<ProjectInfo>, val folders: List<ListRow.Dir>)

private class OpenMenu(val id: String, val bounds: Rect)

@Composable
fun HomeScreen(
    store: ProjectStore,
    settings: AppSettings,
    onOpen: (String) -> Unit,
    onExport: (String) -> Unit = {},
    imported: List<ImportReport> = emptyList(),
    onImportShown: () -> Unit = {},
    onImportFile: (Uri) -> Unit = {},
    onHomeImport: suspend (List<Uri>, Boolean) -> List<UiText> = { uris, _ -> uris.forEach(onImportFile); emptyList() },
    onTemplate: (String) -> Unit = {},
    onTemplateProject: (app.absentmotion.model.Scene) -> Unit = {},
    onHistory: (ProjectInfo) -> Unit = {},
    onCollect: (String) -> Unit = {},
    changes: Int = 0,
    engine: (() -> app.absentmotion.engine.EngineThread)? = null,
    onImportLink: (() -> Unit)? = null,
    dropEnabled: Boolean = true,
) {
    var projects by remember { mutableStateOf<List<ProjectInfo>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableIntStateOf(lastTab) }
    var page by rememberSaveable { mutableIntStateOf(lastPage) }
    var customizingTools by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deletingMany by remember { mutableStateOf<List<ProjectInfo>?>(null) }
    val folders = store.folders
    val asks = remember { FolderAsks() }
    val openFolder = folders.opened(tab == 1)
    LaunchedEffect(page, tab, openFolder?.id) { chosen = emptySet() }
    DisposableEffect(Unit) { onDispose { lastTab = tab; lastPage = page } }
    var creating by remember { mutableStateOf(false) }
    var opening by remember { mutableIntStateOf(0) }
    var initialElement by remember { mutableStateOf(false) }
    val newProject = { initialElement = newProjectIsAsset(page, tab); opening++; creating = true }
    var duplicating by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf<String?>(null) }
    val query = app.absentmotion.ui.editor.debounced(search.orEmpty())
    val drawer = rememberDrawerState(DrawerValue.Closed)
    var settingsOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val wide = LocalWide.current || LocalTablet.current

    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val replayed = remember { booleanArrayOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    val projectStamp = remember { longArrayOf(store.folderStamp()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (replayed[0]) replayed[0] = false
        else {
            val now = store.folderStamp()
            if (now != projectStamp[0]) { projectStamp[0] = now; version++ }
        }
    }
    app.absentmotion.platform.BackHandler(openFolder != null && page == 0) { folders.open = null }
    app.absentmotion.platform.BackHandler(search != null) { search = null }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { store.purgeTrash(context.getExternalFilesDir(null)?.resolve("ai")) } } }
    var showTrash by remember { mutableStateOf(false) }
    val hasTrash by androidx.compose.runtime.produceState(false, version, changes) { value = withContext(Dispatchers.IO) { store.hasTrash } }
    if (showTrash) RecentlyDeletedDialog(store, { showTrash = false }) { version++ }
    LaunchedEffect(version, changes) { projects = withContext(Dispatchers.IO) { store.list(includeDamaged = true) }; projectStamp[0] = store.folderStamp(); loaded = true }
    val list = remember(projects, tab, query, folders.all, openFolder) { homeList(projects, tab == 1, query, folders.all, openFolder) }
    val shown = list.shown
    LaunchedEffect(shown) { if (chosen.isNotEmpty()) chosen = chosen.filterTo(LinkedHashSet()) { id -> shown.any { it.id == id } } }
    app.absentmotion.platform.BackHandler(chosen.isNotEmpty()) { chosen = emptySet() }
    fun duplicate(ids: List<String>) {
        if (duplicating || ids.isEmpty()) return
        duplicating = true
        app.absentmotion.platform.Toast.makeText(context, context.getString(R.string.home_duplicating), app.absentmotion.platform.Toast.LENGTH_SHORT).show()
        scope.launch { try {
            val failed = withContext(Dispatchers.IO) { ids.count { id -> runCatching { store.duplicate(id) }.onFailure { app.absentmotion.platform.Log.w("AMStore", "cannot duplicate $id", it) }.isFailure } }
            if (failed > 0) app.absentmotion.platform.Toast.makeText(context, context.getString(R.string.home_create_project_failed), app.absentmotion.platform.Toast.LENGTH_LONG).show()
            version++
        } finally { duplicating = false } }
    }
    fun delete(ids: Set<String>) {
        projects = projects.filter { it.id !in ids }
        scope.launch { discard(context, store, ids); version++ }
    }
    val pills = remember { HomeImportPills() }
    var pickerAssets by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val assets = pickerAssets
        if (uris.isNotEmpty()) {
            folders.open = null
            scope.launch { pills.receive(uris, assets, onHomeImport) }
        }
    }
    val toReport = imported.filter { it.sections.isNotEmpty() || it.community != null }
    LaunchedEffect(imported) {
        if (imported.isEmpty()) return@LaunchedEffect
        folders.open = null
        tab = if (imported.all { it.element }) 1 else 0
        if (page != 2) page = if (imported.all { it.template }) 1 else 0
        version++
        if (toReport.isEmpty()) onImportShown()
    }

    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl
    val picked = shown.filter { it.id in chosen }
    val hasFolders = page == 0 && tab < 2 && folders.all.any { it.assets == (tab == 1) }
    val movePill = page == 0 && tab < 2 && chosen.isNotEmpty()
    val goTab = { it: Int -> tab = it; folders.open = null }
    ModalNavigationDrawer(
        drawerContent = { SettingsDrawer(settings, drawer) { scope.launch { drawer.close() }; settingsOpen = true } },
        drawerState = drawer,
        scrimColor = Color.Black.copy(alpha = 0.94f),
        gesturesEnabled = drawer.isOpen || page != 3 && !creating && !settingsOpen,
    ) {
        Box(Modifier.fillMaxSize().background(Am.HomeBg).toolBackdrop().startHalfSwipes(rtl)) {
            HomePicture(settings)
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.captionBar))) {
                if (chosen.isNotEmpty() && page == 0) SelectionBar(
                    picked.size, picked.size == 1, picked.none { it.damaged },
                    onClose = { chosen = emptySet() },
                    onSelectAll = { chosen = shown.mapTo(LinkedHashSet()) { it.id } },
                    onExport = { picked.singleOrNull()?.let { chosen = emptySet(); onExport(it.id) } },
                    onDuplicate = { val ids = picked.map { it.id }; chosen = emptySet(); duplicate(ids) },
                    onSend = { picked.singleOrNull()?.let { chosen = emptySet(); DeviceSend.scan(context, it) } },
                    onDelete = { deletingMany = picked },
                ) else TopBar(onMenu = { scope.launch { drawer.open() } }, onSettings = { settingsOpen = true }, search, page, { search = it }, settings, onCustomizeTools = { customizingTools = true })
                val fill = Modifier.weight(1f)
                if (page == 3) CommunityTab(fill, engine, settings::importTheme) { onImportFile(Uri.fromFile(it)) }
                else if (page == 2) ToolsTab(fill, store, settings, customizingTools, { customizingTools = it }, onImportLink = { onImportLink?.invoke() }) { id -> version++; onOpen(id) }
                else if (page == 1) TemplatesTab(version + changes, onTemplate, onTemplateProject, fill, query, engine)
                else if (tab == 2) Column(fill) {
                    Spacer(Modifier.height(if (wide) 8.dp else 24.dp))
                    Chips(tab, goTab, wide, onImportLink)
                    TemplatesTab(version + changes, onTemplate, onTemplateProject, Modifier.weight(1f), query, engine, presetsOnly = true)
                } else {
                    val assets = tab == 1
                    val drop = homeFileDropArea(dropEnabled && !drawer.isOpen && !settingsOpen && !creating && deletingMany == null && toReport.isEmpty()) {
                        folders.open = null
                        pills.receive(it, assets, onHomeImport)
                    }
                    ProjectsPane(
                        fill.then(drop), list, folders, asks, openFolder, { id -> if (id != null) search = null; folders.open = id }, loaded, tab, goTab, settings, version + changes, onOpen, onExport, query,
                        onUpload = { pickerAssets = assets; picker.launch(HomeProjectFileTypes) },
                        onImportLink = onImportLink,
                        onDuplicate = { id -> duplicate(listOf(id)) },
                        onDelete = { id -> delete(setOf(id)) },
                        onHistory = onHistory,
                        onCollect = onCollect,
                        wide = wide,
                        usedBy = store::linkedBy,
                        chosen = chosen,
                        onChosen = { chosen = it },
                        onRecentlyDeleted = { showTrash = true },
                        hasTrash = hasTrash,
                        below = if (hasFolders || movePill) 72.dp else 28.dp,
                    )
                }
                Spacer(Modifier.height(if (HomeChrome.systemBar) navInset + 72.dp else BarHeight + navInset))
            }
            val goPage = { it: Int -> page = it; folders.open = null; if (it >= 2) search = null; if (it != 2) customizingTools = false }
            val covered = settingsOpen || creating || drawer.isOpen || drawer.targetValue == DrawerValue.Open || chosen.isNotEmpty() || deletingMany != null || toReport.isNotEmpty() || customizingTools || asks.busy
            DisposableEffect(covered) { HomeChrome.covered = covered; onDispose { HomeChrome.covered = false } }
            LaunchedEffect(HomeChrome.newAsked) { if (HomeChrome.newAsked) { HomeChrome.newAsked = false; newProject() } }
            LaunchedEffect(HomeChrome.settingsAsked) {
                if (HomeChrome.settingsAsked) {
                    HomeChrome.settingsAsked = false
                    creating = false
                    settingsOpen = true
                }
            }
            if (HomeChrome.systemBar) {
                LaunchedEffect(HomeChrome.page) { HomeChrome.page.takeIf { it >= 0 && it != page }?.let(goPage) }
                LaunchedEffect(page) { HomeChrome.onPage?.invoke(page) }
            } else BottomBar(onNew = newProject, page, goPage, Modifier.align(Alignment.BottomCenter), navInset, wide, settings.vibration)
            val aboveBar = if (HomeChrome.systemBar) navInset + 80.dp else BarHeight + PlusOverhang + navInset + 8.dp
            HomeImportPillHost(pills, Modifier.align(Alignment.BottomCenter).padding(bottom = if (movePill) aboveBar + 56.dp else aboveBar))
            Presence(movePill) { MovePill(Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = aboveBar)) { asks.moving = picked.takeIf { it.isNotEmpty() } } }
            FolderDialogs(folders, asks) { chosen = emptySet() }
            deletingMany?.let { targets ->
                val elements = targets.all { it.isElement }
                val users by produceState(emptyList<String>(), targets) { value = withContext(Dispatchers.IO) { store.linkedBy(targets.filter { it.isElement }.map { it.id }).toList() } }
                AppDialog(
                    onDismissRequest = { deletingMany = null },
                    title = { Text(pluralStringResource(if (elements) R.plurals.home_delete_assets_title else R.plurals.home_delete_projects_title, targets.size, targets.size), color = Am.Navy) },
                    text = { Text(deleteNote(users), color = Am.Navy) },
                    dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false) { deletingMany = null } },
                    confirmButton = { DialogPill(stringResource(R.string.delete)) { deletingMany = null; chosen = emptySet(); delete(targets.mapTo(HashSet()) { it.id }) } },
                    containerColor = Am.Card,
                )
            }
            if (toReport.isNotEmpty()) ImportDialog(toReport, onDismiss = onImportShown, onOpen = { onImportShown(); toReport.first().let { if (it.template) onTemplate(it.id) else onOpen(it.id) } })
            Presence(creating) {
                NewProjectSheet(
                    store, settings, projects.map { it.title }, initialElement, opening, onClose = { creating = false },
                    onOpen = { id -> lastScroll.fill(0); version++; onOpen(id) },
                )
            }
            if (drawer.isOpen || drawer.targetValue == DrawerValue.Open || drawer.isAnimationRunning) Box(Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    val up = waitForUpOrCancellation()
                    up?.consume()
                    if (up != null) scope.launch { drawer.close() }
                }
            })
            Presence(settingsOpen) { SettingsPage(settings, onRestored = { version++ }) { settingsOpen = false } }
        }
    }
}

private fun Modifier.startHalfSwipes(rtl: Boolean): Modifier = pointerInput(rtl) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (down.type != PointerType.Mouse && (down.position.x < size.width / 2f) != rtl) return@awaitEachGesture
        val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
        horizontalDrag(start.id) { it.consume() }
    }
}

internal fun Modifier.swipeOpens(enabled: Boolean, rtl: Boolean, onOpen: () -> Unit): Modifier = if (!enabled) this else pointerInput(rtl) {
    val needed = 48.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (down.type == PointerType.Mouse) return@awaitEachGesture
        var moved = 0f
        val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
            if ((over > 0f) != rtl) { change.consume(); moved = over }
        } ?: return@awaitEachGesture
        var opened = false
        horizontalDrag(start.id) { change ->
            moved += change.positionChange().x
            change.consume()
            if (!opened && (if (rtl) -moved else moved) > needed) { opened = true; onOpen() }
        }
    }
}

private var lastTab = 0
private var lastPage = 0

object HomeChrome {
    var systemBar by mutableStateOf(false)
    var page by mutableIntStateOf(-1)
    var newAsked by mutableStateOf(false)
    var settingsAsked by mutableStateOf(false)
    internal var settingsSection by mutableStateOf<SettingsSection?>(null)
    var covered by mutableStateOf(false)
    var onPage: ((Int) -> Unit)? = null
}
private val lastScroll = intArrayOf(0, 0)

private const val SearchAnimMs = 200

@Composable
private fun TopBar(onMenu: () -> Unit, onSettings: () -> Unit, search: String?, page: Int, onSearch: (String?) -> Unit, settings: AppSettings, onCustomizeTools: () -> Unit) {
    val searching = search != null
    var shownText by remember { mutableStateOf(search.orEmpty()) }
    if (search != null) shownText = search
    val focus = LocalFocusManager.current
    var wasSearching by remember { mutableStateOf(searching) }
    LaunchedEffect(searching) {
        if (wasSearching && !searching) focus.clearFocus()
        wasSearching = searching
    }
    val fade = remember { tween<Float>(SearchAnimMs, easing = FastOutSlowInEasing) }
    val size = remember { tween<IntSize>(SearchAnimMs, easing = FastOutSlowInEasing) }
    Box(Modifier.fillMaxWidth().height(57.dp).drawBehind {
        drawLine(Am.HomeLine, Offset(0f, this.size.height), Offset(this.size.width, this.size.height), 1.dp.toPx())
    }) {
        Box(Modifier.align(Alignment.CenterStart).size(50.dp).clickable(onClick = onMenu), contentAlignment = Alignment.Center) {
            Icon(HomeIcons.Menu, stringResource(R.string.settings), Modifier.size(24.dp), tint = Am.Navy)
            HoldName(stringResource(R.string.settings))
        }
        AnimatedVisibility(
            !searching,
            Modifier.align(Alignment.CenterStart).padding(start = 50.dp),
            enter = fadeIn(fade),
            exit = fadeOut(fade),
        ) {
            ChangelogButton(settings)
        }
        AnimatedVisibility(
            !searching,
            Modifier.align(Alignment.Center),
            enter = fadeIn(fade),
            exit = fadeOut(fade),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                app.absentmotion.ui.adaptive.AppLogo(26.dp)
                HomeTitle()
            }
        }
        AnimatedVisibility(
            !searching,
            Modifier.align(Alignment.CenterEnd).padding(end = 50.dp),
            enter = fadeIn(fade),
            exit = fadeOut(fade),
        ) {
            Box(Modifier.size(50.dp).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onSettings), contentAlignment = Alignment.Center) {
                Icon(app.absentmotion.ui.editor.ChromeIcons.Gear, stringResource(R.string.settings_advanced_open), Modifier.size(24.dp), tint = Am.Navy)
                HoldName(stringResource(R.string.settings_advanced_open))
            }
        }
        Box(Modifier.matchParentSize().padding(horizontal = 56.dp), contentAlignment = Alignment.CenterEnd) {
            AnimatedVisibility(
                searching,
                enter = expandHorizontally(size, expandFrom = Alignment.End) + fadeIn(fade),
                exit = shrinkHorizontally(size, shrinkTowards = Alignment.End) + fadeOut(fade),
            ) {
                val ready = transition.currentState == EnterExitState.Visible && transition.targetState == EnterExitState.Visible
                HomeSearchField(shownText, page == 1, { if (searching) onSearch(it) }, Modifier.fillMaxWidth(), autoFocus = ready)
            }
        }
        if (page < 2) SearchButton(search, onSearch, Modifier.align(Alignment.CenterEnd))
        else if (page == 2) ToolsCustomizeButton(onCustomizeTools, Modifier.align(Alignment.CenterEnd))
    }
}

@Composable
private fun SelectionBar(
    count: Int, single: Boolean, healthy: Boolean, onClose: () -> Unit, onSelectAll: () -> Unit,
    onExport: () -> Unit, onDuplicate: () -> Unit, onSend: () -> Unit, onDelete: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(57.dp), verticalAlignment = Alignment.CenterVertically) {
        BarButton(HomeIcons.Close, stringResource(R.string.action_close), Modifier.size(50.dp), onClick = onClose)
        Text(
            pluralStringResource(R.plurals.home_selected, count, count), Modifier.weight(1f), color = Am.Navy, fontWeight = FontWeight.Medium, maxLines = 1,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(12.sp, 18.sp, 1.sp),
        )
        BarButton(app.absentmotion.ui.editor.ChromeIcons.SelectAll, stringResource(R.string.home_select_all), onClick = onSelectAll)
        BarButton(HomeIcons.Export, stringResource(R.string.export), enabled = single && healthy, onClick = onExport)
        BarButton(HomeIcons.Duplicate, stringResource(R.string.home_duplicate), enabled = healthy, onClick = onDuplicate)
        if (app.absentmotion.platform.PlatformFeatures.deviceSend) BarButton(HomeIcons.Devices, stringResource(R.string.send_to_device), enabled = single && healthy, onClick = onSend)
        BarButton(HomeIcons.Delete, stringResource(R.string.delete), onClick = onDelete)
        Spacer(Modifier.width(4.dp))
    }
}

@Composable
private fun BarButton(icon: ImageVector, label: String, modifier: Modifier = Modifier.size(42.dp, 50.dp), enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier.alpha(if (enabled) 1f else 0.35f).clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(24.dp), tint = Am.Navy)
        HoldName(label)
    }
}

@Composable
internal fun HomeSearchField(search: String, templates: Boolean, onSearch: (String?) -> Unit, modifier: Modifier, autoFocus: Boolean = true) = SearchField(
    search, { onSearch(it) }, modifier.height(40.dp),
    hint = stringResource(if (templates) R.string.home_search_templates_hint else R.string.home_search_hint), background = Am.Card, content = Am.Navy, faint = Am.HomeDim, autoFocus = autoFocus,
)

@Composable
internal fun SearchButton(search: String?, onSearch: (String?) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.size(50.dp).clickable { onSearch(if (search == null) "" else null) }, contentAlignment = Alignment.Center) {
        Crossfade(
            search != null,
            animationSpec = tween(SearchAnimMs, easing = FastOutSlowInEasing),
            label = "searchIcon",
        ) { open ->
            Icon(if (!open) TextIcons.Search else HomeIcons.Close, stringResource(if (!open) R.string.home_search else R.string.home_close_search), Modifier.size(24.dp), tint = Am.Navy)
        }
        HoldName(stringResource(if (search == null) R.string.home_search else R.string.home_close_search))
    }
}

@Composable
private fun ProjectsPane(
    modifier: Modifier,
    list: HomeList,
    folders: Folders,
    asks: FolderAsks,
    openFolder: Folder?,
    onFolder: (String?) -> Unit,
    loaded: Boolean,
    tab: Int,
    onTab: (Int) -> Unit,
    settings: AppSettings,
    version: Int,
    onOpen: (String) -> Unit,
    onExport: (String) -> Unit,
    query: String,
    onUpload: () -> Unit,
    onImportLink: (() -> Unit)?,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onHistory: (ProjectInfo) -> Unit,
    onCollect: (String) -> Unit,
    wide: Boolean = false,
    usedBy: (String) -> List<String> = { emptyList() },
    chosen: Set<String> = emptySet(),
    onChosen: (Set<String>) -> Unit = {},
    onRecentlyDeleted: () -> Unit = {},
    hasTrash: Boolean = false,
    below: Dp = 28.dp,
) {
    val shown = list.shown
    val inside = openFolder?.takeIf { query.isBlank() }
    val thumbs = remember {
        object : LinkedHashMap<String, Thumb>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Thumb>?) = size > 64
        }
    }
    val seen = remember { HashSet<Any>() }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState(lastScroll[0], lastScroll[1])
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState(lastScroll[0], lastScroll[1])
    androidx.compose.runtime.DisposableEffect(wide) {
        onDispose {
            lastScroll[0] = if (wide) gridState.firstVisibleItemIndex else listState.firstVisibleItemIndex
            lastScroll[1] = if (wide) gridState.firstVisibleItemScrollOffset else listState.firstVisibleItemScrollOffset
        }
    }
    val context = LocalContext.current
    var menu by remember { mutableStateOf<OpenMenu?>(null) }
    var deleting by remember { mutableStateOf<ProjectInfo?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val byName = settings.sortBy == "name"
    val cards = settings.homeCards
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val pinned = settings.pinned
    val listed = remember { arrayOf(tab to inside?.id) }
    val left = remember { intArrayOf(0, 0) }
    val rows = remember(list, byName, locale, pinned, tab, inside?.id) {
        val place = tab to inside?.id
        val other = listed[0] != place
        val back = other && listed[0].first == tab && inside == null && query.isBlank()
        listed[0] = place
        val index = if (back) left[0] else 0
        val offset = if (back) left[1] else 0
        if (other || listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) listState.requestScrollToItem(index, offset)
        if (other || gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0) gridState.requestScrollToItem(index, offset)
        listRows(shown, byName, dateHeader(locale), pinned, list.folders)
    }
    val card: @Composable (ProjectInfo, Int, Modifier) -> Unit = { info, i, itemModifier ->
        ProjectCard(
            info, version, thumbs, itemModifier.enterOnce(seen, info.id, i), menuOpen = menu?.id == info.id,
            onMenu = { menu = OpenMenu(info.id, it) },
            onDismissMenu = { menu = null },
            onOpen = { if (info.damaged) onHistory(info) else onOpen(info.id) },
            onExport = { menu = null; onExport(info.id) },
            onDuplicate = { menu = null; onDuplicate(info.id) },
            onDelete = { menu = null; deleting = info },
            pinned = info.id in pinned,
            onPin = { menu = null; settings.togglePin(info.id) },
            onHistory = { menu = null; onHistory(info) },
            onCollect = { menu = null; onCollect(info.id) },
            onSend = { menu = null; DeviceSend.scan(context, info) },
            vibrate = settings.vibration,
            selecting = chosen.isNotEmpty(),
            selected = info.id in chosen,
            onChoose = { menu = null; onChosen(if (info.id in chosen) chosen - info.id else chosen + info.id) },
            onMove = { menu = null; asks.moving = listOf(info) },
            place = if (query.isBlank()) null else folders.of(info)?.name,
            square = cards,
        )
    }
    val folderCard: @Composable (ListRow.Dir, Int, Modifier) -> Unit = { row, i, itemModifier ->
        val folder = row.folder
        FolderCard(
            row, itemModifier.enterOnce(seen, folder.id, i), enabled = chosen.isEmpty(), vibrate = settings.vibration, menuOpen = menu?.id == folder.id,
            onMenu = { menu = OpenMenu(folder.id, it) },
            onDismissMenu = { menu = null },
            onOpen = {
                left[0] = if (query.isNotBlank()) 0 else if (wide) gridState.firstVisibleItemIndex else listState.firstVisibleItemIndex
                left[1] = if (query.isNotBlank()) 0 else if (wide) gridState.firstVisibleItemScrollOffset else listState.firstVisibleItemScrollOffset
                onFolder(folder.id)
            },
            onRename = { menu = null; asks.renaming = folder },
            onDelete = { menu = null; asks.deleting = folder },
            square = cards,
        ) { rememberThumb(it, version, thumbs) }
    }
    val cell: @Composable (ListRow, Int, Modifier) -> Unit = { row, i, itemModifier ->
        if (row is ListRow.Card) card(row.info, i, itemModifier) else if (row is ListRow.Dir) folderCard(row, i, itemModifier)
    }
    val columns = if (cards) ((androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 20) / 172).coerceAtLeast(2) else 1
    val lines = remember(rows, columns) { listLines(rows, columns) }

    Box(modifier.fillMaxWidth().onGloballyPositioned { origin = it.positionInRoot() }) {
        val low = !wide && androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 480
        val head: @Composable () -> Unit = {
            Spacer(Modifier.height(if (wide) 8.dp else if (low) 4.dp else 24.dp))
            Chips(tab, onTab, wide, onImportLink)
            if (rows.isNotEmpty() || inside != null) {
                Spacer(Modifier.height(13.dp))
                val title = if (inside != null) inside.name else if (tab == 0) stringResource(R.string.home_your_projects) else null
                ListHeader(title, byName, cards, { settings.homeCards = !cards }, onRecentlyDeleted, if (inside == null) null else { { onFolder(null) } }) { settings.sortBy = if (it) "name" else "date" }
            }
            if (settings.xmlUpload || (tab == 0 && onImportLink != null)) HomeImportRow(
                tab == 1, onUpload.takeIf { settings.xmlUpload }, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp).then(if (wide) WideCard else Modifier), onImportLink, settings.vibration,
            )
        }
        val inset = if (low) Modifier.padding(horizontal = 16.dp) else Modifier
        Column(Modifier.fillMaxSize()) {
            if (!low || rows.isEmpty()) head()
            if (loaded && inside != null && rows.isEmpty()) EmptyFolder(Modifier.weight(1f).fillMaxWidth()) { onFolder(null) }
            if (rows.isNotEmpty()) {
                val shade = if (settings.homePicture != null) androidx.compose.ui.graphics.Color.Transparent else Am.HomeBg
                if (wide) ProjectGrid(rows, gridState, shade, below, card, folderCard, cards) else LazyColumn(
                    Modifier.fillMaxSize().scrollShade(listState.canScrollBackward, listState.canScrollForward, depth = 36.dp, color = shade), listState,
                    contentPadding = if (low) PaddingValues(bottom = below) else PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = below),
                ) {
                    if (low) item(key = "head") { Column(Modifier.padding(bottom = 12.dp)) { head() } }
                    itemsIndexed(lines, key = { _, line -> line[0].key }) { i, line ->
                        val item = inset.animateItem(fadeInSpec = Motion.fast(), placementSpec = Motion.enter(), fadeOutSpec = Motion.exit())
                        val row = line[0]
                        if (row is ListRow.Date) DateLabel(row.text, first = i == 0, item)
                        else if (!cards) cell(row, i, item)
                        else Row(item, Arrangement.spacedBy(12.dp)) {
                            for (one in line) androidx.compose.runtime.key(one.key) { cell(one, i, Modifier.weight(1f)) }
                            repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
        if (loaded && rows.isEmpty() && query.isNotBlank()) NoMatches(query, if (tab == 1) R.string.search_no_assets else R.string.search_no_projects, Modifier.fillMaxWidth().padding(top = 120.dp), Am.Navy, 17.sp)
        else if (loaded && rows.isEmpty() && inside == null) EmptyState(element = tab == 1, onRecentlyDeleted.takeIf { hasTrash })
        menu?.let { open ->
            Box(
                Modifier.fillMaxSize().enterFade()
                    .drawBehind {
                        val hole = Path().apply {
                            fillType = PathFillType.EvenOdd
                            addRect(Rect(Offset.Zero, size))
                            addRoundRect(RoundRect(open.bounds.translate(-origin), CornerRadius(12.dp.toPx())))
                        }
                        drawPath(hole, MenuScrim)
                    }
                    .pointerInput(Unit) { detectTapGestures { menu = null } },
            )
        }
    }
    deleting?.let { target ->
        val users by produceState(emptyList<String>(), target.id) { if (target.isElement) value = withContext(Dispatchers.IO) { usedBy(target.id) } }
        AppDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(if (target.isElement) R.string.home_delete_asset_title else R.string.home_delete_project_title), color = Am.Navy) },
            text = { Text(deleteNote(users), color = Am.Navy) },
            dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false) { deleting = null } },
            confirmButton = { DialogPill(stringResource(R.string.delete)) { deleting = null; onDelete(target.id) } },
            containerColor = Am.Card,
        )
    }
}

@Composable
internal fun ImportDialog(reports: List<ImportReport>, onDismiss: () -> Unit, onOpen: () -> Unit) {
    if (adaptiveWindowIsWide()) {
        Dialog(onDismiss, sheetDialogProperties()) {
            AdaptiveWindow(1000.dp, 620.dp, onDismiss = onDismiss) {
                Column(Modifier.fillMaxSize().background(Am.Card).padding(24.dp)) {
                    Text(stringResource(R.string.import_complete), color = Am.Navy, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
                        ImportReports(reports)
                    }
                    ImportButtons(onDismiss, onOpen)
                }
            }
        }
        return
    }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_complete), color = Am.Navy) },
        text = {
            Column {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    ImportReports(reports)
                }
                ImportButtons(onDismiss, onOpen)
            }
        },
        confirmButton = {},
        containerColor = Am.Card,
    )
}

@Composable
private fun ImportButtons(onDismiss: () -> Unit, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp).height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        BigButton(stringResource(R.string.ok), Modifier.weight(1f).fillMaxHeight(), primary = false, onClick = onDismiss)
        BigButton(stringResource(R.string.open), Modifier.weight(1f).fillMaxHeight(), onClick = onOpen)
    }
}

@Composable
internal fun ImportReports(reports: List<ImportReport>) {
    var activeFont by remember { mutableStateOf<String?>(null) }
    var installedFonts by remember { mutableStateOf(emptySet<String>()) }
    val missingFontsHeading = app.absentmotion.i18n.txt(R.string.library_report_fonts)
    for (report in reports) {
        report.community?.let { CommunityCard(it) }
        if (reports.size > 1 && report.community == null) Text(report.title, Modifier.padding(top = 8.dp), color = Am.Navy, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        for ((heading, lines) in report.sections) {
            Text(heading.text(), Modifier.padding(top = 8.dp), color = Am.Navy, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (heading == missingFontsHeading) {
                for (line in lines) {
                    val fontName = line.text()
                    val done = fontName in installedFonts
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !done) { activeFont = fontName }
                            .padding(vertical = 4.dp, horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("\u2022 $fontName", Modifier.weight(1f), color = Am.Navy, fontSize = 14.sp, lineHeight = 19.sp)
                        Text(
                            stringResource(if (done) R.string.missing_font_installed else R.string.missing_font_tap_action),
                            color = if (done) Color(0xFF22C55E) else Am.Accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background((if (done) Color(0xFF22C55E) else Am.Accent).copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            } else {
                for (line in lines) Text("\u2022 ${line.text()}", color = Am.Navy, fontSize = 14.sp, lineHeight = 19.sp)
            }
        }
    }
    activeFont?.let { target ->
        MissingFontActionDialog(
            fontName = target,
            onInstalled = { installedFonts = installedFonts + target },
            onDismiss = { activeFont = null },
        )
    }
}

@Composable
internal fun MissingFontActionDialog(fontName: String, onInstalled: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library = remember(context) { app.absentmotion.fonts.FontLibrary(context) }
    var query by remember(fontName) { mutableStateOf(app.absentmotion.fonts.daFontQueries(fontName).firstOrNull() ?: fontName.substringBeforeLast('.')) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var installing by remember { mutableStateOf<String?>(null) }
    var items by remember { mutableStateOf<List<app.absentmotion.fonts.DaFontItem>>(emptyList()) }
    var statusError by remember { mutableStateOf<String?>(null) }

    fun search(q: String) {
        scope.launch {
            loading = true
            failed = false
            statusError = null
            runCatching { app.absentmotion.fonts.daFontSearch(q.trim().ifEmpty { null }, 1) }
                .onSuccess { items = it.items }
                .onFailure { failed = true; items = emptyList() }
            loading = false
        }
    }

    LaunchedEffect(fontName) { search(query) }

    val picker = app.absentmotion.platform.rememberDocumentPicker { uri ->
        if (uri == null) return@rememberDocumentPicker
        scope.launch {
            installing = "__file__"
            statusError = null
            val (imported, problem) = app.absentmotion.ui.editor.importFontFiles(library, listOf(uri))
            installing = null
            if (imported.isNotEmpty()) {
                onInstalled()
                onDismiss()
            } else {
                statusError = problem?.let { context.getString(it.body, it.detail) }
                    ?: context.getString(R.string.font_load_failed_body)
            }
        }
    }

    app.absentmotion.ui.AppDialog(
        onDismissRequest = onDismiss,
        containerColor = Am.Card,
        titleContentColor = Am.Navy,
        textContentColor = Am.Navy,
        title = { Text(stringResource(R.string.missing_font_dialog_title, fontName), fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.missing_font_search_hint), fontSize = 13.sp) },
                        modifier = Modifier.weight(1f),
                    )
                    BigButton(stringResource(R.string.home_search), Modifier.heightIn(min = 44.dp), primary = false) { search(query) }
                }
                BigButton(stringResource(R.string.missing_font_import_file), Modifier.fillMaxWidth(), primary = false) { picker.launch() }
                statusError?.let { Text(it, color = Color(0xFFEF4444), fontSize = 12.sp) }
                Box(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                    when {
                        loading -> Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), Alignment.Center) {
                            androidx.compose.material3.CircularProgressIndicator(Modifier.size(28.dp), color = Am.Accent)
                        }
                        failed || items.isEmpty() -> Text(
                            stringResource(R.string.missing_font_no_results),
                            Modifier.padding(vertical = 12.dp),
                            color = Am.Navy.copy(alpha = 0.7f),
                            fontSize = 13.sp,
                        )
                        else -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (item in items.take(12)) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Am.SheetBg)
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(item.name, color = Am.Navy, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                        val meta = listOf(item.author, item.licence).filter { it.isNotBlank() }.joinToString(" · ")
                                        if (meta.isNotEmpty()) Text(meta, color = Am.Navy.copy(alpha = 0.65f), fontSize = 12.sp)
                                    }
                                    val busy = installing == item.slug
                                    BigButton(
                                        if (busy) "..." else stringResource(R.string.missing_font_install),
                                        Modifier.heightIn(min = 36.dp),
                                        primary = true,
                                        enabled = installing == null,
                                    ) {
                                        scope.launch {
                                            installing = item.slug
                                            statusError = null
                                            val fetched = app.absentmotion.ui.editor.fetchDaFont(library, java.io.File(context.cacheDir, "dafont"), item.slug)
                                            installing = null
                                            if (fetched.name != null) {
                                                onInstalled()
                                                onDismiss()
                                            } else {
                                                statusError = fetched.problem?.let { context.getString(it.body, it.detail) }
                                                    ?: context.getString(R.string.font_load_failed_body)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { BigButton(stringResource(R.string.action_close), Modifier, primary = false, onClick = onDismiss) },
    )
}

@Composable
internal fun CommunityCard(info: CommunityInfo) {
    val picture = remember(info) {
        info.thumbnail?.let { bytes ->
            runCatching {
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val sampled = android.graphics.BitmapFactory.Options().apply { inSampleSize = app.absentmotion.media.pictureSample(maxOf(bounds.outWidth, bounds.outHeight), 1024) }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, sampled)?.asImageBitmap()
            }.getOrNull()
        }
    }
    val details: @Composable () -> Unit = {
        Text(info.title, Modifier.padding(top = 4.dp), color = Am.Navy, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        if (info.creator.isNotEmpty()) Text(stringResource(R.string.community_by, info.creator), color = Am.Navy.copy(alpha = 0.7f), fontSize = 14.sp)
        if (info.description.isNotEmpty()) Text(info.description, color = Am.Navy, fontSize = 14.sp, lineHeight = 19.sp)
        if (info.tags.isNotEmpty()) Text(info.tags.joinToString("  \u00B7  "), color = Am.Navy.copy(alpha = 0.7f), fontSize = 13.sp)
    }
    if (LocalAdaptiveSpace.current?.wide == true && picture != null) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Image(picture, null, Modifier.weight(0.4f).heightIn(max = 300.dp).aspectRatio((picture.width.toFloat() / picture.height).coerceIn(0.2f, 5f)).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Fit)
            Column(Modifier.weight(0.6f), verticalArrangement = Arrangement.spacedBy(4.dp)) { details() }
        }
    } else Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        picture?.let { Image(it, null, Modifier.fillMaxWidth().aspectRatio((it.width.toFloat() / it.height).coerceIn(0.2f, 5f)).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Fit) }
        details()
    }
}

@Composable
internal fun DateLabel(text: String, first: Boolean, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(top = if (first) 0.dp else 12.dp, bottom = 12.dp), color = Am.Navy, fontSize = 15.sp, lineHeight = 19.sp)
}

internal val ListRow.key: String get() = when (this) {
    is ListRow.Card -> "p-" + info.id
    is ListRow.Dir -> "f-" + folder.id
    is ListRow.Date -> "date-$text"
}

internal fun List<Folder>.byName(locale: Locale): List<Folder> = sortedWith(compareBy(java.text.Collator.getInstance(locale)) { it.name })

internal fun homeList(projects: List<ProjectInfo>, assets: Boolean, query: String, all: List<Folder>, open: Folder?): HomeList {
    val mine = projects.filter { it.isElement == assets }
    val own = all.filter { it.assets == assets }
    val everywhere = query.isNotBlank()
    val shown = when {
        everywhere -> mine.filter { matchesSearch(query, it.title) }
        open != null -> mine.filter { it.id in open.items }
        else -> mine.filter { info -> own.none { info.id in it.items } }
    }
    val dirs = if (open != null && !everywhere) emptyList() else own.filter { matchesSearch(query, it.name) }
    return HomeList(shown, dirs.map { folder -> ListRow.Dir(folder, mine.filter { it.id in folder.items }.sortedByDescending { it.modified }) })
}

internal fun listLines(rows: List<ListRow>, columns: Int): List<List<ListRow>> {
    val lines = ArrayList<MutableList<ListRow>>()
    for (row in rows) {
        val last = lines.lastOrNull()
        if (row !is ListRow.Date && last != null && last.size < columns && last[0] !is ListRow.Date) last += row else lines += mutableListOf(row)
    }
    return lines
}

internal fun listRows(list: List<ProjectInfo>, byName: Boolean, dates: DateTimeFormatter, pinned: Set<String> = emptySet(), folders: List<ListRow.Dir> = emptyList()): List<ListRow> {
    val (top, rest) = list.partition { it.id in pinned }
    fun order(items: List<ProjectInfo>) = if (byName) items.sortedWith(compareBy(java.text.Collator.getInstance(dates.locale)) { it.title }) else items.sortedByDescending { it.modified }
    val dirs = folders.sortedWith(compareBy(java.text.Collator.getInstance(dates.locale)) { it.folder.name })
    val first: List<ListRow> = order(top).map { ListRow.Card(it) } + dirs
    return first + if (byName) order(rest).map { ListRow.Card(it) } else order(rest)
        .groupBy { Instant.ofEpochMilli(it.modified).atZone(ZoneId.systemDefault()).format(dates) }
        .flatMap { (date, items) -> listOf<ListRow>(ListRow.Date(date)) + items.map { ListRow.Card(it) } }
}

@Composable
private fun Chips(tab: Int, onTab: (Int) -> Unit, crisp: Boolean, onImportLink: (() -> Unit)?) {
    val labels = listOf(R.string.home_tab_projects, R.string.home_tab_assets, R.string.presets).map { stringResource(it) }
    val gap = if (crisp) 8.dp else 12.dp
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp).drawBehind {
        drawLine(Am.HomeLine, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
    }) {
        val most = chipSize(labels, if (crisp) 15f else 18f, maxWidth - gap * 2 - 32.dp * 3)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
            labels.forEachIndexed { i, label -> Chip(label, tab == i, crisp, most) { onTab(i) } }
        }
    }
}

@Composable
private fun ListHeader(title: String?, byName: Boolean, cards: Boolean, onView: () -> Unit, onRecentlyDeleted: () -> Unit, onBack: (() -> Unit)?, onSort: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = if (onBack == null) 16.dp else 4.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) BarButton(app.absentmotion.ui.export.ExportIcons.Back, stringResource(R.string.home_back), Modifier.size(48.dp), onClick = onBack)
        Text(
            title.orEmpty(), Modifier.weight(1f), color = Am.Navy, fontSize = 19.sp, fontWeight = FontWeight.Bold,
            maxLines = if (onBack == null) 2 else 1, overflow = if (onBack == null) TextOverflow.Clip else TextOverflow.Ellipsis,
            autoSize = if (onBack == null) androidx.compose.foundation.text.TextAutoSize.StepBased(12.sp, 19.sp) else null,
        )
        val press = remember { MutableInteractionSource() }
        Box(Modifier.size(48.dp).clickable(press, null, role = androidx.compose.ui.semantics.Role.Button, onClick = onView), contentAlignment = Alignment.Center) {
            Box(Modifier.size(40.dp).pressShape(press, CircleShape))
            val name = stringResource(if (cards) R.string.home_view_list else R.string.home_view_cards)
            Icon(if (cards) HomeIcons.Rows else HomeIcons.Squares, name, Modifier.size(24.dp), tint = Am.Navy)
            HoldName(name)
        }
        Box {
            Row(Modifier.height(48.dp).clickable { open = true }, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (byName) R.string.home_sort_by_name else R.string.home_sort_by_date), color = Am.Navy, fontSize = 15.sp)
                Icon(HomeIcons.ChevronDown, null, Modifier.size(24.dp), tint = Am.Navy)
            }
            RefMenu(open, { open = false }, Am.Card, RoundedCornerShape(14.dp), Modifier.width(211.dp)) {
                SortRow(stringResource(R.string.home_sort_name), byName) { open = false; onSort(true) }
                SortRow(stringResource(R.string.home_sort_date), !byName) { open = false; onSort(false) }
                MenuRow(stringResource(R.string.home_recently_deleted), HomeIcons.Delete, { open = false; onRecentlyDeleted() })
            }
        }
    }
}

@Composable
internal fun SortRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp * textScale).clickable(onClick = onClick).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Am.HomeInk, fontSize = 16.sp)
        RadioButton(
            selected, onClick,
            colors = RadioButtonDefaults.colors(selectedColor = Am.Navy, unselectedColor = Am.HomeDim),
        )
    }
}

@Composable
private fun ProjectCard(
    info: ProjectInfo,
    version: Int,
    thumbs: MutableMap<String, Thumb>,
    modifier: Modifier,
    menuOpen: Boolean,
    onMenu: (Rect) -> Unit,
    onDismissMenu: () -> Unit,
    onOpen: () -> Unit,
    onExport: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    pinned: Boolean,
    onPin: () -> Unit,
    onHistory: () -> Unit,
    onCollect: () -> Unit,
    onSend: () -> Unit,
    vibrate: Boolean,
    selecting: Boolean = false,
    selected: Boolean = false,
    onChoose: () -> Unit = {},
    onMove: () -> Unit = {},
    place: String? = null,
    square: Boolean = false,
) {
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val pick = remember { HoldPick() }
    val corner = if (square) Alignment.TopEnd else Alignment.CenterEnd
    Box(
        modifier.padding(bottom = 12.dp).fillMaxWidth().then(if (square) Modifier.aspectRatio(1f) else Modifier.heightIn(min = 96.dp))
            .onGloballyPositioned { coords[0] = it }
            .clip(RoundedCornerShape(14.dp)).background(Am.Card)
            .border(if (selected) 2.dp else 1.dp, animatedColor(if (selected) Am.Accent else Am.HomeLine), RoundedCornerShape(14.dp))
            .combinedClickable(onLongClick = onChoose, onClick = if (selecting) onChoose else onOpen),
    ) {
        if (square) SquareProject(info, version, thumbs, pinned, place)
        else {
            Thumbnail(info, version, thumbs, Modifier.padding(8.dp))
            Column(Modifier.padding(start = 104.dp, top = 16.dp, end = 52.dp, bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (pinned) Icon(HomeIcons.Pin, stringResource(R.string.home_pinned), Modifier.padding(end = 4.dp).size(16.dp), tint = Am.Accent)
                    Text(
                        info.title, color = Am.Navy, fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(8.dp))
                if (info.damaged) Text(stringResource(R.string.damaged_restore_a_version), color = Am.Accent, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2)
                else facts(info).forEachIndexed { i, row ->
                    if (i > 0) Spacer(Modifier.height(4.dp))
                    Row { row.forEach { (icon, text) -> Fact(icon, text) } }
                }
                if (place != null) FolderFact(place, Am.HomeAccent, Modifier.padding(top = 4.dp))
            }
        }
        if (selecting) Box(Modifier.align(corner).size(48.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(24.dp).clip(CircleShape).background(animatedColor(if (selected) Am.Accent else if (square) PictureShade else Color.Transparent))
                    .border(2.dp, animatedColor(if (selected) Am.Accent else if (square) Color.White else Grey), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Icon(app.absentmotion.ui.editor.PanelIcons.Check, null, Modifier.size(16.dp), tint = Am.OnAccent)
            }
        } else Box(
            Modifier.align(corner).size(48.dp).clickable { coords[0]?.let { onMenu(it.boundsInRoot()) } }
                .holdToPick(pick, vibrate) { coords[0]?.let { onMenu(it.boundsInRoot()) } },
            contentAlignment = Alignment.Center,
        ) {
            if (square) Box(Modifier.size(32.dp).background(PictureShade, CircleShape))
            Icon(HomeIcons.More, stringResource(R.string.home_more), Modifier.size(24.dp), tint = if (square) Color.White else Grey)
        }
        Box(Modifier.align(Alignment.BottomEnd).offset(y = 8.dp)) {
            RefMenu(menuOpen, onDismissMenu, Am.Card, RoundedCornerShape(14.dp), Modifier.width(270.dp)) {
                if (!info.damaged) {
                    MenuRow(stringResource(R.string.export), HomeIcons.Export, onExport, pick)
                    MenuRow(stringResource(if (info.isElement) R.string.home_duplicate_asset else R.string.home_duplicate), HomeIcons.Duplicate, onDuplicate, pick)
                    MenuRow(stringResource(R.string.home_collect_media), HomeIcons.Folder, onCollect, pick)
                }
                MenuRow(stringResource(R.string.version_history), ChromeIcons.Undo, onHistory, pick)
                if (!info.damaged && app.absentmotion.platform.PlatformFeatures.deviceSend) MenuRow(stringResource(R.string.send_to_device), HomeIcons.Devices, onSend, pick)
                MenuRow(stringResource(if (info.isElement) R.string.home_delete_asset else R.string.delete), HomeIcons.Delete, onDelete, pick)
                MenuRow(stringResource(R.string.home_select), HomeIcons.Select, onChoose, pick)
                MenuRow(stringResource(if (pinned) R.string.home_unpin else R.string.home_pin), HomeIcons.Pin, onPin, pick)
                MenuRow(stringResource(R.string.home_move_to_folder), HomeIcons.Folder, onMove, pick)
            }
        }
    }
}

internal val PictureShade = Color.Black.copy(alpha = 0.55f)

@Composable
private fun BoxScope.SquareProject(info: ProjectInfo, version: Int, thumbs: MutableMap<String, Thumb>, pinned: Boolean, place: String?) {
    rememberThumb(info, version, thumbs)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    if (!info.damaged) Text(
        duration(info.durationMs),
        Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 8.dp, end = 48.dp)
            .background(Color(0xCC07080B), RoundedCornerShape(6.dp))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        color = Color.White, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1,
        autoSize = if (textScale > 1.3f) androidx.compose.foundation.text.TextAutoSize.StepBased(8.sp, 11.sp) else null,
    )
    SquareCaption(info.title, pinned) {
        if (info.damaged) Text(stringResource(R.string.damaged_restore_a_version), color = Color.White, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        else {
            if (place != null) FolderFact(place, Color.White)
            if (textScale <= 1.3f) Text(
                facts(info).flatten().joinToString(" · ") { "\u2068${it.second}\u2069" },
                color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun BoxScope.SquareCaption(title: String, pinned: Boolean, below: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.align(Alignment.BottomStart).fillMaxWidth()
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.4f to Color.Black.copy(alpha = 0.65f), 1f to Color.Black.copy(alpha = 0.85f)))
            .padding(start = 10.dp, end = 10.dp, top = 24.dp, bottom = 8.dp),
        Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (pinned) Icon(HomeIcons.Pin, stringResource(R.string.home_pinned), Modifier.padding(end = 4.dp).size(14.dp), tint = Color.White)
            Text(title, color = Color.White, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        below()
    }
}

@Composable
internal fun MenuRow(label: String, icon: ImageVector, onClick: () -> Unit, pick: HoldPick? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp * textScale).then(pick?.row(label, onClick) ?: Modifier).clickable(onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), color = Am.HomeInk, fontSize = 16.sp)
        Icon(icon, null, Modifier.size(24.dp), tint = Am.HomeInk)
    }
}

internal class HoldPick {
    var hovered by mutableStateOf<String?>(null)
    private val rows = HashMap<String, Pair<LayoutCoordinates, () -> Unit>>()

    fun row(key: String, action: () -> Unit): Modifier = Modifier
        .onGloballyPositioned { rows[key] = it to action }
        .drawBehind { if (hovered == key) drawRect(Am.Navy.copy(alpha = 0.1f)) }

    fun at(screen: Offset): String? = rows.entries.firstOrNull { (_, row) ->
        row.first.isAttached && Rect(row.first.localToScreen(Offset.Zero), row.first.size.toSize()).contains(screen)
    }?.key

    fun run(key: String) = rows[key]?.second?.invoke()
}

private const val HoldMs = 300L

internal fun Modifier.holdToPick(pick: HoldPick, vibrate: Boolean, open: () -> Unit): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val buzz by androidx.compose.runtime.rememberUpdatedState(vibrate)
    val where = remember { arrayOfNulls<LayoutCoordinates>(1) }
    onGloballyPositioned { where[0] = it }.pointerInput(pick) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var ended = false
            withTimeoutOrNull(HoldMs) { waitForUpOrCancellation().also { ended = true } }
            if (ended) return@awaitEachGesture
            open()
            if (buzz) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                change.consume()
                val screen = where[0]?.takeIf { it.isAttached }?.localToScreen(change.position)
                val over = screen?.let(pick::at)
                if (!change.pressed) {
                    pick.hovered = null
                    over?.let(pick::run)
                    break
                }
                if (buzz && over != null && over != pick.hovered) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                pick.hovered = over
            }
        }
    }
}

@Composable
private fun Fact(icon: ImageVector, text: String) {
    Row(Modifier.widthIn(min = 85.dp).heightIn(min = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(16.dp), tint = Grey)
        Spacer(Modifier.width(6.dp))
        Text(text, color = FactText, fontSize = 12.sp, maxLines = 1)
    }
}

internal fun facts(p: ProjectInfo): List<List<Pair<ImageVector, String>>> {
    val ratio = aspectName(p.width, p.height)
    val first = if (ratio != null) {
        listOf(HomeIcons.Aspect to ratio, HomeIcons.Resolution to "${minOf(p.width, p.height)}p")
    } else {
        listOf(HomeIcons.Resolution to "${p.width}x${p.height}")
    }
    return listOf(first, listOf(HomeIcons.Folder to formatBytes(p.sizeBytes), HomeIcons.FrameRate to "${p.fps}fps"))
}

internal fun duration(ms: Int): String {
    val s = (ms + 500) / 1000
    return String.format(Locale.ROOT, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
}

internal class Thumb(val stamp: Long, val image: ImageBitmap)

@Composable
internal fun rememberThumb(info: ProjectInfo, version: Int, cache: MutableMap<String, Thumb>): ImageBitmap? {
    val bitmap by produceState<ImageBitmap?>(cache[info.id]?.image, info.id, info.modified, info.thumbnail, version) {
        val file = info.thumbnail
        if (file == null) {
            value = null
            return@produceState
        }
        val stamp = withContext(Dispatchers.IO) { file.lastModified() }
        cache[info.id]?.takeIf { it.stamp == stamp }?.let { value = it.image; return@produceState }
        val decoded = withContext(Dispatchers.IO) { decodeThumbnail(file) }
        if (decoded != null) {
            cache[info.id] = Thumb(stamp, decoded)
            value = decoded
        } else {
            cache.remove(info.id)
            value = null
        }
    }
    return bitmap
}

@Composable
private fun Thumbnail(info: ProjectInfo, version: Int, cache: MutableMap<String, Thumb>, modifier: Modifier) {
    val bitmap = rememberThumb(info, version, cache)
    Box(modifier.size(80.dp).clip(RoundedCornerShape(8.dp)).background(Am.HomePanel)) {
        bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        if (!info.damaged) Text(
            duration(info.durationMs),
            Modifier.align(Alignment.BottomStart).padding(4.dp).background(Am.Navy, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
            color = Am.OnNavy, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(8.sp, 13.sp),
        )
    }
}

internal fun Modifier.checkerboard(cell: Dp): Modifier = drawWithCache {
    val c = cell.toPx()
    val dark = Path()
    for (row in 0 until (size.height / c).toInt() + 1) {
        for (col in 0 until (size.width / c).toInt() + 1) {
            if ((row + col) % 2 == 0) dark.addRect(Rect(col * c, row * c, (col + 1) * c, (row + 1) * c))
        }
    }
    onDrawBehind {
        drawRect(Color(0xFFE5E5E5))
        drawPath(dark, Color(0xFFCCCCCC))
    }
}

@Composable
private fun EmptyState(element: Boolean, onRecentlyDeleted: (() -> Unit)?) {
    if (!element) {
        Box(Modifier.fillMaxSize().enterFade().padding(top = 174.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                EmptyProjectsArt()
                Spacer(Modifier.height(18.dp))
                Text(stringResource(R.string.home_empty_projects), color = Am.Navy, fontSize = 24.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text(stringResource(R.string.home_empty_projects_body), Modifier.padding(top = 6.dp).widthIn(max = 320.dp), color = Am.HomeMid, fontSize = 16.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(22.dp))
                BigButton(stringResource(R.string.home_create_project), Modifier.widthIn(min = 220.dp), icon = HomeIcons.Plus) { HomeChrome.newAsked = true }
                if (onRecentlyDeleted != null) androidx.compose.material3.TextButton(onRecentlyDeleted, Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.home_recently_deleted), color = Am.HomeMid, fontSize = 16.sp) }
            }
        }
        return
    }
    Box(Modifier.fillMaxSize().enterFade()) {
        Column(Modifier.fillMaxWidth().padding(top = 243.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(if (element) R.string.home_empty_assets else R.string.home_empty_projects),
                Modifier.padding(horizontal = 8.dp), color = Am.Navy, fontSize = 24.sp, lineHeight = 33.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            )
            if (element) {
                Spacer(Modifier.height(8.dp))
                Text(promptText(), color = Am.Navy, fontSize = 17.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
            }
            if (onRecentlyDeleted != null) androidx.compose.material3.TextButton(onRecentlyDeleted, Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.home_recently_deleted), color = Am.HomeMid, fontSize = 16.sp) }
        }
        Icon(HomeIcons.ArrowDown, null, Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp).size(56.dp), tint = Am.HomeInk)
    }
}

@Composable
private fun promptText(): AnnotatedString {
    val first = stringResource(R.string.home_asset_prompt_first)
    val bold = stringResource(R.string.home_asset_prompt_bold)
    return buildAnnotatedString {
        append(first + "\n")
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold) }
    }
}

internal object BarSlide {
    fun tab(x: Float, width: Float, gap: Float, tools: Boolean, rtl: Boolean): Int? {
        val side = (width - gap) / 2f
        if (side <= 0f) return null
        val at = (if (rtl) width - x else x).coerceIn(0f, width)
        return when {
            at < side / 2f -> 0
            at < side -> 3
            at <= side + gap -> null
            at < side + gap + side / 2f -> 1
            tools -> 2
            else -> null
        }
    }
}

@Composable
private fun BottomBar(onNew: () -> Unit, page: Int, onPage: (Int) -> Unit, modifier: Modifier, navInset: Dp, wide: Boolean, vibrate: Boolean) {
    val haptics = LocalHapticFeedback.current
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl
    val gap = with(LocalDensity.current) { 56.dp.toPx() }
    val tools = app.absentmotion.platform.PlatformFeatures.tools
    var held by remember { mutableStateOf(false) }
    val current by androidx.compose.runtime.rememberUpdatedState(page)
    val go by androidx.compose.runtime.rememberUpdatedState(onPage)
    val buzz by androidx.compose.runtime.rememberUpdatedState(vibrate)
    Box(modifier.fillMaxWidth().height(BarHeight + PlusOverhang + navInset)) {
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(BarHeight + navInset).background(Am.HomeDrawer).drawBehind {
            drawLine(Am.HomeLine, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
        })
        Row(
            Modifier.align(Alignment.BottomCenter).then(if (wide) Modifier.widthIn(max = 600.dp) else Modifier).fillMaxWidth().height(BarHeight + navInset)
                .pointerInput(rtl, gap, tools) {
                    awaitEachGesture {
                        val initial = androidx.compose.ui.input.pointer.PointerEventPass.Initial
                        val down = awaitFirstDown(requireUnconsumed = false, pass = initial)
                        val early = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            var done = false
                            while (!done) {
                                val change = awaitPointerEvent(initial).changes.firstOrNull { it.id == down.id }
                                done = change == null || !change.pressed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                            }
                        }
                        if (early != null) return@awaitEachGesture
                        var at = current
                        fun slide(x: Float): Boolean {
                            val next = BarSlide.tab(x, size.width.toFloat(), gap, tools, rtl) ?: return false
                            if (next == at) return false
                            at = next
                            go(next)
                            return true
                        }
                        held = true
                        if (buzz) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        slide(down.position.x)
                        try {
                            while (true) {
                                val change = awaitPointerEvent(initial).changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed) break
                                if (slide(change.position.x) && buzz) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            }
                        } finally { held = false }
                    }
                }.padding(top = 12.dp),
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                BarItem(stringResource(R.string.home_tab_projects), if (page == 0) HomeIcons.ProjectsTab else HomeIcons.ProjectsTabOff, page == 0, held && page == 0) { onPage(0) }
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                BarItem(stringResource(R.string.home_tab_community), if (page == 3) HomeIcons.CommunityTabOn else HomeIcons.CommunityTab, page == 3, held && page == 3) { onPage(3) }
            }
            Spacer(Modifier.width(56.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                BarItem(stringResource(R.string.home_tab_templates), if (page == 1) HomeIcons.TemplatesTabOn else HomeIcons.TemplatesTab, page == 1, held && page == 1) { onPage(1) }
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                if (tools) BarItem(stringResource(R.string.home_tab_tools), if (page == 2) HomeIcons.ToolsTabOn else HomeIcons.ToolsTab, page == 2, held && page == 2) { onPage(2) }
            }
        }
        val press = remember { MutableInteractionSource() }
        val fabShape = RoundedCornerShape(16.dp)
        Box(
            Modifier.align(Alignment.TopCenter).size(54.dp).pressScale(press)
                .clip(fabShape).background(Am.brandCtaBrush())
                .border(1.dp, Color.White.copy(alpha = 0.18f), fabShape)
                .clickable(interactionSource = press, indication = null, onClick = onNew),
            contentAlignment = Alignment.Center,
        ) {
            Icon(HomeIcons.Plus, stringResource(R.string.home_new_project), Modifier.size(24.dp), tint = Am.brandCtaInk)
            HoldName(stringResource(R.string.home_new_project))
        }
    }
}

@Composable
private fun BarItem(label: String, icon: ImageVector, active: Boolean, lit: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val glow by androidx.compose.animation.core.animateFloatAsState(if (pressed || lit) 1f else 0f, androidx.compose.animation.core.tween(140), label = "bar")
    val ink = if (active) Am.HomeAccent else Am.HomeDim
    Column(
        Modifier.widthIn(min = 78.dp).heightIn(min = 48.dp).drawBehind {
            if (glow > 0f) {
                val w = 64.dp.toPx()
                val h = 32.dp.toPx()
                drawRoundRect(ink, Offset((size.width - w) / 2f, 12.dp.toPx() - h / 2f), Size(w, h), CornerRadius(h / 2f), alpha = 0.1f * glow)
            }
        }.clickable(interactionSource = source, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(24.dp).graphicsLayer { val s = 1f - 0.1f * glow; scaleX = s; scaleY = s }, tint = ink)
        Spacer(Modifier.height(8.dp))
        Text(label, Modifier.padding(horizontal = 2.dp), color = ink, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, style = androidx.compose.ui.text.TextStyle(lineHeight = 16.sp, fontFamily = androidx.compose.material3.LocalTextStyle.current.fontFamily),
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(9.sp, 12.sp))
    }
}

@Composable
internal fun RefMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    color: Color,
    shape: Shape,
    modifier: Modifier = Modifier,
    maxHeight: Dp = Dp.Unspecified,
    scroll: androidx.compose.foundation.ScrollState? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val originX = if (androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl) 0f else 1f
    Presence(expanded) {
        Popup(popupPositionProvider = MenuPosition, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
            app.absentmotion.ui.editor.panels.NativeOverlayLayer {
                Surface(Modifier.presence(scaleFrom = 0.94f, origin = TransformOrigin(originX, 0f)), color = color, shape = shape, shadowElevation = 8.dp) {
                    Column(modifier.heightIn(max = maxHeight).verticalScroll(scroll ?: rememberScrollState()), content = content)
                }
            }
        }
    }
}

private object MenuPosition : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val preferredX = if (layoutDirection == LayoutDirection.Rtl) anchorBounds.left else anchorBounds.right - popupContentSize.width
        val x = preferredX.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        val fitsBelow = anchorBounds.bottom + popupContentSize.height <= windowSize.height
        val y = if (fitsBelow) anchorBounds.bottom else (anchorBounds.top - popupContentSize.height).coerceAtLeast(0)
        return IntOffset(x, y)
    }
}
