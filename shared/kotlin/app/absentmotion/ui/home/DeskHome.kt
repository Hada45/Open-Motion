package app.absentmotion.ui.home

import android.net.Uri
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.i18n.text
import app.absentmotion.i18n.UiText
import app.absentmotion.library.AppSettings
import app.absentmotion.library.Folder
import app.absentmotion.library.Folders
import app.absentmotion.library.ImportReport
import app.absentmotion.library.PresetStore
import app.absentmotion.library.ProjectInfo
import app.absentmotion.library.ProjectStore
import app.absentmotion.library.SavedPreset
import app.absentmotion.library.SavedTemplate
import app.absentmotion.library.TemplateStore
import app.absentmotion.model.Scene
import app.absentmotion.platform.BitmapFactory
import app.absentmotion.platform.Hint
import app.absentmotion.platform.ActivityResultContracts
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.rememberLauncherForActivityResult
import app.absentmotion.platform.asImageBitmap
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.editor.NoMatches
import app.absentmotion.ui.editor.SearchField
import app.absentmotion.ui.editor.SizedBox
import app.absentmotion.ui.editor.TextIcons
import app.absentmotion.ui.editor.debounced
import app.absentmotion.ui.editor.matchesSearch
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.enterOnce
import app.absentmotion.ui.theme.withUiFont
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private val ContentMax = 1920.dp
private val CardMin = 240.dp
private val CardMax = 400.dp
private val TileGap = 16.dp
private val GridPad = 24.dp

internal fun deskKey(letter: String): String = app.absentmotion.desk.ShortcutPlatform.commandKey + letter

internal enum class DeskSection { Projects, Assets, Presets, Community, Templates, Tools }

@Composable
internal fun DeskHome(
    store: ProjectStore,
    settings: AppSettings,
    onOpen: (String) -> Unit,
    onExport: (String) -> Unit,
    imported: List<ImportReport>,
    onImportShown: () -> Unit,
    onImportFiles: (List<Uri>) -> Unit,
    onHomeImport: suspend (List<Uri>, Boolean) -> List<UiText>,
    onTemplate: (String) -> Unit,
    onTemplateProject: (Scene) -> Unit,
    onHistory: (ProjectInfo) -> Unit,
    onSettings: () -> Unit,
    changes: Int,
    newTick: Int,
    onCollect: ((String) -> Unit)? = null,
    engine: (() -> app.absentmotion.engine.EngineThread)? = null,
    onImportLink: () -> Unit = {},
    dropEnabled: Boolean = true,
) {
    var projects by remember { mutableStateOf<List<ProjectInfo>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    var section by remember { mutableStateOf(DeskSection.Projects) }
    var customizingTools by remember { mutableStateOf(false) }
    LaunchedEffect(section) { if (section != DeskSection.Tools) customizingTools = false }
    var search by remember { mutableStateOf("") }
    val query = debounced(search)
    var creating by remember { mutableStateOf(false) }
    var opening by remember { mutableIntStateOf(0) }
    var initialElement by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<ProjectInfo?>(null) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deletingMany by remember { mutableStateOf<List<ProjectInfo>?>(null) }
    var duplicating by remember { mutableStateOf(false) }
    val folders = store.folders
    val asks = remember { FolderAsks() }
    val openFolder = folders.opened(section == DeskSection.Assets)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val newProject = { initialElement = section == DeskSection.Assets; opening++; creating = true }
    val firstTick = remember { newTick }
    LaunchedEffect(newTick) { if (newTick != firstTick) newProject() }
    app.absentmotion.platform.BackHandler(openFolder != null && query.isBlank()) { selected = openFolder?.id; chosen = emptySet(); folders.open = null }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { store.purgeTrash(context.getExternalFilesDir(null)?.resolve("ai")) } } }
    var showTrash by remember { mutableStateOf(false) }
    val hasTrash by androidx.compose.runtime.produceState(false, version, changes) { value = withContext(Dispatchers.IO) { store.hasTrash } }
    if (showTrash) RecentlyDeletedDialog(store, { showTrash = false }) { version++ }
    LaunchedEffect(version, changes) { projects = withContext(Dispatchers.IO) { store.list(includeDamaged = true) }; loaded = true }
    val toReport = imported.filter { it.sections.isNotEmpty() || it.community != null }
    LaunchedEffect(imported) {
        if (imported.isEmpty()) return@LaunchedEffect
        folders.open = null
        section = when { imported.all { it.template } -> DeskSection.Templates; imported.all { it.element } -> DeskSection.Assets; else -> DeskSection.Projects }
        version++
        if (toReport.isEmpty()) onImportShown()
    }
    val list = remember(projects, section, query, folders.all, openFolder) { homeList(projects, section == DeskSection.Assets, query, folders.all, openFolder) }
    val pills = remember { HomeImportPills() }
    var pickerAssets by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val assets = pickerAssets
        if (uris.isNotEmpty()) {
            folders.open = null
            if (assets == null) onImportFiles(uris)
            else scope.launch { pills.receive(uris, assets, onHomeImport) }
        }
    }
    val import = { pickerAssets = null; picker.launch(HomeProjectFileTypes) }
    val assets = section == DeskSection.Assets
    val importToSection = { pickerAssets = assets; picker.launch(HomeProjectFileTypes) }
    val library = section == DeskSection.Projects || assets
    val drop = homeFileDropArea(library && dropEnabled && !creating && deleting == null && deletingMany == null && toReport.isEmpty()) {
        folders.open = null
        pills.receive(it, assets, onHomeImport)
    }
    val duplicate: (String) -> Unit = { id ->
        if (!duplicating) {
            duplicating = true
            app.absentmotion.platform.Toast.makeText(context, context.getString(R.string.home_duplicating), app.absentmotion.platform.Toast.LENGTH_SHORT).show()
            scope.launch {
                try {
                    val copied = withContext(Dispatchers.IO) { runCatching { store.duplicate(id) }.getOrNull() != null }
                    if (!copied) app.absentmotion.platform.Toast.makeText(context, context.getString(R.string.home_create_project_failed), app.absentmotion.platform.Toast.LENGTH_LONG).show()
                    version++
                } finally { duplicating = false }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Am.HomeBg).toolBackdrop()) {
        HomePicture(settings)
        Column(Modifier.fillMaxSize()) {
            DeskHeader(section, { section = it; folders.open = null; if (it == DeskSection.Templates) selected = null; if (it != DeskSection.Tools) customizingTools = false }, search, { search = it }, templates = section == DeskSection.Templates, newProject, import, onSettings, settings, onImportLink)
            Box(Modifier.weight(1f).fillMaxWidth().then(drop), Alignment.TopCenter) {
                Box(Modifier.widthIn(max = ContentMax).fillMaxSize()) {
                    when (section) {
                        DeskSection.Templates -> DeskTemplates(version + changes, query, onTemplate, onTemplateProject, engine)
                        DeskSection.Presets -> TemplatesTab(version + changes, onTemplate, onTemplateProject, Modifier.fillMaxSize(), query, engine, presetsOnly = true)
                        DeskSection.Tools -> ToolsTab(Modifier, store, settings, customizingTools, { customizingTools = it }, onImportLink = onImportLink) { id -> version++; onOpen(id) }
                        DeskSection.Community -> CommunityTab(Modifier.fillMaxSize(), engine, settings::importTheme) { onImportFiles(listOf(Uri.fromFile(it))) }
                        else -> Column(Modifier.fillMaxSize()) {
                            if (app.absentmotion.platform.PlatformFeatures.desktop || settings.xmlUpload) HomeImportRow(
                                assets, importToSection, Modifier.padding(start = GridPad, end = GridPad, top = 8.dp).then(WideCard), onImportLink, settings.vibration,
                            )
                            ProjectsPane(
                                Modifier.weight(1f), list, folders, asks, openFolder.takeIf { query.isBlank() }, { id ->
                                    selected = if (id == null) openFolder?.id else null
                                    chosen = emptySet()
                                    if (id != null) search = ""
                                    folders.open = id
                                }, loaded, assets, query, settings, version, selected, { selected = it; chosen = emptySet() }, chosen, { chosen = it }, { deletingMany = it },
                                onOpen = { info -> if (info.damaged) onHistory(info) else onOpen(info.id) },
                                onExport = onExport, onDuplicate = duplicate, onHistory = onHistory, onDelete = { deleting = it },
                                onNew = newProject, onImport = importToSection, onCollect = onCollect, onRecentlyDeleted = { showTrash = true }, hasTrash = hasTrash,
                            )
                        }
                    }
                }
            }
        }
        HomeImportPillHost(pills, Modifier.align(Alignment.BottomCenter).padding(bottom = 48.dp))
        if (creating) DeskNewProject(store, settings, projects.map { it.title }, initialElement, opening, onClose = { creating = false }, onOpen = { id -> version++; onOpen(id) })
        if (toReport.isNotEmpty()) DeskImportReport(toReport, onImportShown, onOpen = { onImportShown(); toReport.first().let { if (it.template) onTemplate(it.id) else onOpen(it.id) } })
        FolderDialogs(folders, asks) { selected = null; chosen = emptySet() }
        deletingMany?.let { targets ->
            val users by produceState(emptyList<String>(), targets) { value = withContext(Dispatchers.IO) { store.linkedBy(targets.filter { it.isElement }.map { it.id }).toList() } }
            val elements = targets.all { it.isElement }
            DeskConfirm(
                androidx.compose.ui.res.pluralStringResource(if (elements) R.plurals.home_delete_assets_title else R.plurals.home_delete_projects_title, targets.size, targets.size), null,
                deleteNote(users),
                stringResource(R.string.delete), danger = true, onCancel = { deletingMany = null },
            ) {
                deletingMany = null
                chosen = emptySet()
                selected = null
                scope.launch { discard(context, store, targets.mapTo(HashSet()) { it.id }); version++ }
            }
        }
        deleting?.let { target ->
            val users by produceState(emptyList<String>(), target.id) { if (target.isElement) value = withContext(Dispatchers.IO) { store.linkedBy(target.id) } }
            DeskConfirm(
                stringResource(if (target.isElement) R.string.home_delete_asset_title else R.string.home_delete_project_title), target.title.ifBlank { null },
                deleteNote(users),
                stringResource(R.string.delete), danger = true, onCancel = { deleting = null },
            ) {
                deleting = null
                if (selected == target.id) selected = null
                scope.launch { discard(context, store, setOf(target.id)); version++ }
            }
        }
    }
}

@Composable
private fun DeskHeader(
    section: DeskSection, onSection: (DeskSection) -> Unit, search: String, onSearch: (String) -> Unit, templates: Boolean,
    onNew: () -> Unit, onImport: () -> Unit, onSettings: () -> Unit, settings: AppSettings, onImportLink: () -> Unit,
) = SizedBox(Modifier.fillMaxWidth()) { maxWidth, _ ->
    val context = LocalContext.current
    val notes = remember { WhatsNewNotes.currentName(context) != null }
    var changelog by remember { mutableStateOf(false) }
    val words = HeadLabels.map { stringResource(it) }
    val style = androidx.compose.material3.LocalTextStyle.current.merge(androidx.compose.ui.text.TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium))
    val measurer = androidx.compose.ui.text.rememberTextMeasurer(HeadLabels.size)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val fit = remember(words, style, density, maxWidth, notes) { density.headFit(maxWidth, notes, words.map { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width }) }
    val compact = fit.icons
    val iconNew = fit.iconNew
    val tight = maxWidth < 1000.dp
    val searchWidth = fit.search
    Box(Modifier.fillMaxWidth(), Alignment.TopCenter) {
        Row(Modifier.widthIn(max = ContentMax).fillMaxWidth().height(68.dp).padding(horizontal = if (tight) 16.dp else GridPad), Arrangement.spacedBy(if (tight) 6.dp else 8.dp), Alignment.CenterVertically) {
            DeskTab(stringResource(R.string.home_tab_projects), section == DeskSection.Projects, fit.close) { onSection(DeskSection.Projects) }
            DeskTab(stringResource(R.string.home_tab_assets), section == DeskSection.Assets, fit.close) { onSection(DeskSection.Assets) }
            DeskTab(stringResource(R.string.presets), section == DeskSection.Presets, fit.close) { onSection(DeskSection.Presets) }
            DeskTab(stringResource(R.string.home_tab_community), section == DeskSection.Community, fit.close) { onSection(DeskSection.Community) }
            DeskTab(stringResource(R.string.home_tab_templates), section == DeskSection.Templates, fit.close) { onSection(DeskSection.Templates) }
            DeskTab(stringResource(R.string.home_tab_tools), section == DeskSection.Tools, fit.close) { onSection(DeskSection.Tools) }
            Spacer(Modifier.weight(1f))
            if (notes) Hint(stringResource(R.string.update_changelog)) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).deskPress(10.dp).clickable(role = Role.Button) { changelog = true }, Alignment.Center) {
                    ChangelogIcon(WhatsNewNotes.unseen(context, settings))
                }
            }
            SearchField(
                search, onSearch, Modifier.width(searchWidth).height(36.dp),
                hint = stringResource(if (searchWidth < 210.dp) R.string.home_search else if (templates) R.string.home_search_templates_hint else R.string.home_search_hint),
                background = Am.Card, content = Am.Navy, faint = Am.HomeDim,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (compact) DeskIconButton(HomeIcons.Upload, stringResource(R.string.desk_import), onImport)
                else DeskButton(stringResource(R.string.desk_import), onImport, icon = HomeIcons.Upload)
                ImportMore(onImport, onImportLink)
            }
            Hint("${stringResource(R.string.home_new_project)} (${deskKey("N")})") {
                if (iconNew) DeskIconButton(HomeIcons.Plus, stringResource(R.string.home_new_project), onNew, tooltip = null, tint = Am.brandCtaInk, modifier = Modifier.background(Am.brandCtaBrush(), RoundedCornerShape(10.dp)))
                else DeskButton(stringResource(R.string.home_new_project), onNew, primary = true, icon = HomeIcons.Plus)
            }
            Hint("${stringResource(R.string.settings)} (${deskKey(",")})") {
                if (compact) DeskIconButton(ChromeIcons.Gear, stringResource(R.string.settings), onSettings, tooltip = null)
                else DeskButton(stringResource(R.string.settings), onSettings, icon = ChromeIcons.Gear)
            }
        }
    }
    if (changelog) CurrentWhatsNew(settings) { changelog = false }
}

private val HeadLabels = listOf(
    R.string.home_tab_projects, R.string.home_tab_assets, R.string.presets, R.string.home_tab_community, R.string.home_tab_templates, R.string.home_tab_tools,
    R.string.desk_import, R.string.settings, R.string.home_new_project,
)

internal data class HeadFit(val search: Dp, val close: Boolean, val icons: Boolean, val iconNew: Boolean)

internal fun androidx.compose.ui.unit.Density.headFit(width: Dp, notes: Boolean, words: List<Int>): HeadFit {
    val tight = width < 1000.dp
    val tabs = words.take(6)
    val button = 2 * 14.dp.roundToPx() + 18.dp.roundToPx() + 8.dp.roundToPx()
    val room = minOf(width, ContentMax).roundToPx() - 2 * (if (tight) 16.dp else GridPad).roundToPx() - (if (notes) 11 else 10) * (if (tight) 6.dp else 8.dp).roundToPx() -
        (if (notes) 36.dp.roundToPx() else 0) - 28.dp.roundToPx()
    fun left(close: Boolean, icons: Boolean, iconNew: Boolean) = room - tabs.sumOf { it + 2 * (if (close) 8.dp else 16.dp).roundToPx() } -
        (if (icons) 2 * 36.dp.roundToPx() else words[6] + words[7] + 2 * button) - (if (iconNew) 36.dp.roundToPx() else words[8] + button)
    val icons = width < 1240.dp
    val iconNew = width < 1100.dp
    val steps = listOf(HeadFit(0.dp, tight, icons, iconNew), HeadFit(0.dp, true, icons, iconNew), HeadFit(0.dp, true, true, iconNew), HeadFit(0.dp, true, true, true))
    val fit = steps.firstOrNull { left(it.close, it.icons, it.iconNew) >= 110.dp.roundToPx() } ?: steps.last()
    val fixed = (if (tight) 680.dp else 662.dp + (if (fit.icons) 72.dp else 216.dp) + (if (fit.iconNew) 36.dp else 150.dp) + 32.dp) + (if (notes) 44.dp else 0.dp) + 30.dp
    val wish = (width - fixed).coerceIn(if (tight) 110.dp else 140.dp, 300.dp)
    val left = left(fit.close, fit.icons, fit.iconNew).coerceAtLeast(0)
    return fit.copy(search = if (wish.roundToPx() <= left) wish else left.toDp())
}

@Composable
private fun ImportMore(onImport: () -> Unit, onImportLink: () -> Unit) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Box {
        DeskIconButton(HomeIcons.ChevronDown, stringResource(R.string.desk_import), { open = true }, size = 28.dp)
        if (open) DeskPopupMenu(BelowAnchor(true), { open = false }, width = 250.dp) {
            DeskMenuItem(stringResource(R.string.import_a_project_file), { open = false; onImport() }, HomeIcons.Upload)
            DeskMenuItem(stringResource(R.string.project_link_import), { open = false; onImportLink() }, HomeIcons.Link)
            DeskMenuItem(stringResource(R.string.send_receive_from_phone), { open = false; DeviceSend.showCode(context, null) }, HomeIcons.Devices)
        }
    }
}

@Composable
private fun DeskTab(label: String, selected: Boolean, tight: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier.height(36.dp).clip(shape).then(if (selected) Modifier else Modifier.deskPress(10.dp)).clickable(onClick = onClick).padding(horizontal = if (tight) 8.dp else 14.dp),
        Alignment.Center,
    ) {
        Text(label, color = if (selected) Am.HomeInk else Am.HomeDim, fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
        if (selected) Box(Modifier.align(Alignment.BottomCenter).width(24.dp).height(2.5.dp).clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)).background(Am.brandCtaBrush()))
    }
}

@Composable
private fun ProjectsPane(
    modifier: Modifier, list: HomeList, folders: Folders, asks: FolderAsks, inside: Folder?, onFolder: (String?) -> Unit, loaded: Boolean, assets: Boolean, query: String, settings: AppSettings, version: Int,
    selected: String?, onSelect: (String?) -> Unit, chosen: Set<String>, onChosen: (Set<String>) -> Unit, onDeleteMany: (List<ProjectInfo>) -> Unit,
    onOpen: (ProjectInfo) -> Unit, onExport: (String) -> Unit, onDuplicate: (String) -> Unit, onHistory: (ProjectInfo) -> Unit, onDelete: (ProjectInfo) -> Unit,
    onNew: () -> Unit, onImport: () -> Unit, onCollect: ((String) -> Unit)?, onRecentlyDeleted: () -> Unit, hasTrash: Boolean,
) {
    val context = LocalContext.current
    val byName = settings.sortBy == "name"
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val pinned = settings.pinned
    val shown = list.shown
    val grid = rememberLazyGridState()
    val place = remember { arrayOf(inside?.id) }
    val rows = remember(list, byName, locale, pinned, inside?.id) {
        if (place[0] != inside?.id || grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset == 0) grid.requestScrollToItem(0)
        place[0] = inside?.id
        listRows(shown, byName, dateHeader(locale), pinned, list.folders)
    }
    val cards = remember(rows) { rows.filterIsInstance<ListRow.Card>().map { it.info } }
    val cells = remember(rows) { rows.mapNotNull { it.cell } }
    val drag = remember { FolderDrag() }
    val save = rememberFolderSave()
    val thumbs = remember { object : LinkedHashMap<String, Thumb>(16, 0.75f, true) { override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Thumb>?) = size > 96 } }
    val seen = remember { HashSet<Any>() }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { runCatching { focus.requestFocus() } }
    val ids = remember(cells) { cells.toSet() }

    var columns by remember { mutableIntStateOf(1) }
    val ahead = if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) -1 else 1

    val group = remember(cards, chosen) { cards.filter { it.id in chosen }.takeIf { it.size > 1 } }
    fun pick(id: String, ctrl: Boolean) {
        if (ctrl) {
            val base = chosen.ifEmpty { setOfNotNull(selected) }
            onSelect(id)
            onChosen(if (id in base) base - id else base + id)
        } else {
            val a = cards.indexOfFirst { it.id == selected }.takeIf { it >= 0 } ?: cards.indexOfFirst { it.id == id }
            val b = cards.indexOfFirst { it.id == id }
            onChosen(cards.subList(minOf(a, b), maxOf(a, b) + 1).mapTo(LinkedHashSet()) { it.id })
        }
    }
    fun move(dx: Int, dy: Int) {
        val current = selected
        if (current == null || current !in ids) { onSelect(cells.firstOrNull()); return }
        val index = cells.indexOf(current)
        if (dy == 0) {
            cells.getOrNull(index + dx)?.let(onSelect)
            return
        }
        val items = grid.layoutInfo.visibleItemsInfo
        val me = items.firstOrNull { it.key == current }
        val above = if (me == null) emptyList() else items.filter { it.key in ids && (if (dy < 0) it.offset.y < me.offset.y else it.offset.y > me.offset.y) }
        val rowY = (if (dy < 0) above.maxOfOrNull { it.offset.y } else above.minOfOrNull { it.offset.y })
        val near = if (me == null || rowY == null) null else above.filter { it.offset.y == rowY }.minByOrNull { kotlin.math.abs(it.offset.x - me.offset.x) }
        if (near != null) { onSelect(near.key as String); return }
        val step = columns.coerceAtLeast(1)
        val target = index + dy * step
        val last = cells.lastIndex
        val picked = when {
            target in 0..last -> target
            dy > 0 && index / step < last / step -> last
            else -> null
        }
        picked?.let { onSelect(cells[it]) }
    }
    LaunchedEffect(selected) {
        val id = selected ?: return@LaunchedEffect
        val index = rows.indexOfFirst { it.cell == id }.takeIf { it >= 0 } ?: return@LaunchedEffect
        val info = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
        val view = grid.layoutInfo
        if (info == null || info.offset.y < view.viewportStartOffset || info.offset.y + info.size.height > view.viewportEndOffset) grid.animateScrollToItem(index)
    }

    Box(
        modifier.fillMaxSize().focusRequester(focus).focusable().onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
            val info = cards.firstOrNull { it.id == selected }
            val folder = list.folders.firstOrNull { it.folder.id == selected }?.folder
            when (event.key) {
                Key.Enter, Key.NumPadEnter -> if (folder != null) { onFolder(folder.id); true } else info?.let { onOpen(it); true } ?: false
                Key.Delete, Key.Backspace -> when {
                    group != null -> { onDeleteMany(group); true }
                    info != null -> { onDelete(info); true }
                    folder != null -> { asks.deleting = folder; true }
                    inside != null && event.key == Key.Backspace -> { onFolder(null); true }
                    else -> false
                }
                Key.DirectionLeft -> { move(-ahead, 0); true }
                Key.DirectionRight -> { move(ahead, 0); true }
                Key.DirectionUp -> { move(0, -1); true }
                Key.DirectionDown -> { move(0, 1); true }
                else -> false
            }
        }.then(if (list.folders.isEmpty()) Modifier else Modifier.dragsToFolders(drag, { items -> if (items.size > 1) onChosen(items.mapTo(LinkedHashSet()) { it.id }) }) { items, folder ->
            onSelect(null)
            save { folders.move(items.map { it.id }, folder) }
        }),
    ) {
        if (rows.isNotEmpty() || inside != null) SizedBox(Modifier.fillMaxSize()) { maxWidth, _ ->
            val room = maxWidth - GridPad * 2 + TileGap
            val most = (room / (CardMin + TileGap)).toInt().coerceAtLeast(1)
            val fewest = kotlin.math.ceil(room / (CardMax + TileGap)).toInt().coerceIn(1, most)
            val across = cells.size.coerceIn(fewest, most)
            SideEffect { columns = across }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = GridPad), verticalAlignment = Alignment.CenterVertically) {
                    if (inside != null) DeskIconButton(app.absentmotion.ui.export.ExportIcons.Back, stringResource(R.string.home_back), { onFolder(null) }, Modifier.padding(end = 4.dp))
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        val title = if (inside != null) inside.name else stringResource(if (assets) R.string.home_tab_assets else R.string.home_your_projects)
                        Text(title, Modifier.weight(1f, fill = false), color = Am.Navy, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${shown.size}", Modifier.padding(start = 10.dp), color = Am.HomeDim, fontSize = 14.sp)
                    }
                    DeskButton(stringResource(R.string.home_recently_deleted), onRecentlyDeleted, Modifier.padding(end = 8.dp), height = 34.dp)
                    DeskDropdown(
                        stringResource(if (byName) R.string.home_sort_by_name else R.string.home_sort_by_date), listOf(false, true),
                        { stringResource(if (it) R.string.home_sort_name else R.string.home_sort_date) }, byName, { settings.sortBy = if (it) "name" else "date" },
                        Modifier.widthIn(min = 170.dp).width(androidx.compose.foundation.layout.IntrinsicSize.Max), menuWidth = 170.dp, fill = Am.Card,
                    )
                }
                if (loaded && rows.isEmpty()) EmptyFolder(Modifier.weight(1f).fillMaxWidth()) { onFolder(null) }
                else LazyVerticalGrid(
                    GridCells.Fixed(across), Modifier.fillMaxSize(), grid,
                    contentPadding = PaddingValues(start = GridPad, end = GridPad, top = 8.dp, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(TileGap), verticalArrangement = Arrangement.spacedBy(TileGap),
                ) {
                    itemsIndexed(
                        rows, key = { _, r -> r.cell ?: r.key },
                        span = { _, r -> GridItemSpan(if (r is ListRow.Date) maxLineSpan else 1) },
                    ) { i, row ->
                        when (row) {
                            is ListRow.Date -> Text(row.text, Modifier.padding(top = if (i == 0) 0.dp else 12.dp), color = Am.HomeMid, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            is ListRow.Dir -> {
                                val folder = row.folder
                                DeskCard(
                                    folder.name, folderCount(row), null, null, null, selected == folder.id || drag.over == folder.id,
                                    { onSelect(folder.id); runCatching { focus.requestFocus() } }, { onFolder(folder.id) }, Modifier.enterOnce(seen, folder.id, i).then(drag.spot(folder.id)),
                                    picture = { FolderPictures(row, Modifier.fillMaxSize().padding(12.dp), 6.dp, 6.dp) { rememberProjectThumb(it, version, thumbs) } },
                                ) { close ->
                                    DeskMenuItem(stringResource(R.string.open), { close(); onFolder(folder.id) }, HomeIcons.Folder, hint = "↵")
                                    DeskMenuItem(stringResource(R.string.rename), { close(); asks.renaming = folder }, HomeIcons.Pencil)
                                    DeskMenuDivider()
                                    DeskMenuItem(stringResource(R.string.home_delete_folder), { close(); asks.deleting = folder }, HomeIcons.Delete, danger = true, hint = "⌫")
                                }
                            }
                            is ListRow.Card -> {
                                val info = row.info
                                val picture = rememberProjectThumb(info, version, thumbs)
                                DeskCard(
                                    info.title, if (info.damaged) null else factLine(info), picture, if (info.damaged) null else duration(info.durationMs),
                                    if (info.damaged) stringResource(R.string.damaged_restore_a_version) else null,
                                    selected == info.id || group != null && info.id in chosen, {
                                        drag.held = if (group != null && info.id in chosen) group else listOf(info)
                                        onSelect(info.id)
                                        runCatching { focus.requestFocus() }
                                    }, { onOpen(info) },
                                    Modifier.enterOnce(seen, info.id, i), pinned = info.id in pinned,
                                    onModified = { ctrl -> pick(info.id, ctrl); runCatching { focus.requestFocus() } }, keepGroup = group != null && info.id in chosen,
                                    place = if (query.isBlank()) null else folders.of(info)?.name,
                                ) { close ->
                                    if (group != null && info.id in chosen) {
                                        DeskMenuItem(stringResource(R.string.home_delete_chosen, group.size), { close(); onDeleteMany(group) }, HomeIcons.Delete, danger = true, hint = "⌫")
                                        DeskMenuItem(stringResource(R.string.home_move_to_folder), { close(); asks.moving = group }, HomeIcons.Folder)
                                        return@DeskCard
                                    }
                                    if (!info.damaged) {
                                        DeskMenuItem(stringResource(R.string.open), { close(); onOpen(info) }, HomeIcons.ProjectsTabOff, hint = "↵")
                                        DeskMenuItem(stringResource(R.string.export), { close(); onExport(info.id) }, HomeIcons.Export)
                                        DeskMenuItem(stringResource(if (info.isElement) R.string.home_duplicate_asset else R.string.home_duplicate), { close(); onDuplicate(info.id) }, HomeIcons.Duplicate)
                                        if (onCollect != null) DeskMenuItem(stringResource(R.string.home_collect_media), { close(); onCollect(info.id) }, HomeIcons.Folder)
                                    }
                                    DeskMenuItem(stringResource(R.string.version_history), { close(); onHistory(info) }, ChromeIcons.Undo)
                                    if (!info.damaged) DeskMenuItem(stringResource(R.string.send_to_phone), { close(); DeviceSend.showCode(context, info) }, HomeIcons.Devices)
                                    DeskMenuDivider()
                                    DeskMenuItem(stringResource(if (info.isElement) R.string.home_delete_asset else R.string.delete), { close(); onDelete(info) }, HomeIcons.Delete, danger = true, hint = "⌫")
                                    DeskMenuDivider()
                                    DeskMenuItem(stringResource(if (info.id in pinned) R.string.home_unpin else R.string.home_pin), { close(); settings.togglePin(info.id) }, HomeIcons.Pin)
                                    DeskMenuItem(stringResource(R.string.home_move_to_folder), { close(); asks.moving = listOf(info) }, HomeIcons.Folder)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (loaded && rows.isEmpty() && query.isNotBlank()) NoMatches(query, if (assets) R.string.search_no_assets else R.string.search_no_projects, Modifier.fillMaxWidth().padding(top = 160.dp), Am.Navy, 17.sp)
        else if (loaded && rows.isEmpty() && inside == null) DeskEmpty(assets, onNew, onImport, onRecentlyDeleted.takeIf { hasTrash })
        if (list.folders.isNotEmpty()) FolderDragGhost(drag, grid)
    }
}

private val ListRow.cell: String? get() = when (this) {
    is ListRow.Card -> info.id
    is ListRow.Dir -> folder.id
    is ListRow.Date -> null
}

internal fun factLine(info: ProjectInfo): String = facts(info).flatten().joinToString("  ·  ") { it.second }

@Composable
private fun rememberProjectThumb(info: ProjectInfo, version: Int, cache: MutableMap<String, Thumb>): ImageBitmap? {
    val bitmap by produceState<ImageBitmap?>(cache[info.id]?.image, info.id, info.modified, info.thumbnail, version) {
        val file = info.thumbnail
        if (file == null) { value = null; return@produceState }
        val stamp = withContext(Dispatchers.IO) { file.lastModified() }
        cache[info.id]?.takeIf { it.stamp == stamp }?.let { value = it.image; return@produceState }
        val decoded = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }
        if (decoded != null) { cache[info.id] = Thumb(stamp, decoded); value = decoded }
        else { cache.remove(info.id); value = null }
    }
    return bitmap
}

@Composable
internal fun DeskCard(
    title: String, facts: String?, thumbnail: ImageBitmap?, badge: String?, note: String?,
    selected: Boolean, onSelect: () -> Unit, onOpen: () -> Unit, modifier: Modifier = Modifier, pinned: Boolean = false,
    onModified: ((ctrl: Boolean) -> Unit)? = null, keepGroup: Boolean = false, place: String? = null, picture: (@Composable () -> Unit)? = null,
    menu: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var menuAt by remember { mutableStateOf<IntOffset?>(null) }
    var buttonMenu by remember { mutableStateOf(false) }
    val lift = if (hovered || selected) 4.dp else 0.dp
    val shape = RoundedCornerShape(12.dp)
    val modified = remember { booleanArrayOf(false) }
    val touchedAgain = remember { booleanArrayOf(false) }
    val chosen by androidx.compose.runtime.rememberUpdatedState(selected)
    val edge = when { selected -> Am.HomeAccent; hovered -> Am.HomeAccent.copy(alpha = 0.5f); else -> Am.HomeLine }
    Column(
        modifier.fillMaxWidth().hoverable(source).shadow(lift, shape, ambientColor = Color(0x33000000), spotColor = Color(0x33000000)).clip(shape).background(Am.Card)
            .border(if (selected) 2.dp else 1.dp, edge, shape)
            .handCursor().pointerInput(onSelect, onModified, keepGroup) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val keys = currentEvent.keyboardModifiers
                    val second = currentEvent.buttons.isSecondaryPressed
                    val ctrl = keys.isCtrlPressed || keys.isMetaPressed
                    touchedAgain[0] = chosen && down.type != androidx.compose.ui.input.pointer.PointerType.Mouse
                    modified[0] = onModified != null && !second && (ctrl || keys.isShiftPressed)
                    if (modified[0]) onModified?.invoke(ctrl) else if (!(keepGroup && second)) onSelect()
                }
            }.onSecondaryPress { menuAt = IntOffset(it.x.toInt(), it.y.toInt()); if (!keepGroup) onSelect() }
            .combinedClickable(onDoubleClick = onOpen, onClick = { if (modified[0] || keepGroup) Unit else if (touchedAgain[0]) onOpen() else onSelect() }),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.6f).background(Am.HomePanel)) {
            if (picture != null) picture()
            else if (thumbnail == null) Icon(HomeIcons.ProjectsTabOff, null, Modifier.align(Alignment.Center).size(32.dp), tint = Am.HomeFaint)
            else BoxWithConstraints(Modifier.fillMaxSize().padding(12.dp), Alignment.Center) {
                val ratio = (thumbnail.width.toFloat() / thumbnail.height.coerceAtLeast(1)).coerceIn(0.2f, 5f)
                val frame = if (ratio < maxWidth / maxHeight) Modifier.fillMaxHeight().aspectRatio(ratio) else Modifier.fillMaxWidth().aspectRatio(ratio)
                Box(Modifier.align(Alignment.Center).then(frame).clip(RoundedCornerShape(6.dp)).checkerboard(6.dp)) {
                    Image(thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                }
            }
            if (badge != null) Text(
                badge, Modifier.align(Alignment.BottomStart).padding(8.dp).background(Am.Navy, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                color = Am.OnNavy, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            )
            if (hovered || selected || buttonMenu) Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                Box(
                    Modifier.size(30.dp).background(Am.Card.copy(alpha = 0.92f), CircleShape).clip(CircleShape).deskPress(15.dp).clickable { onSelect(); buttonMenu = true },
                    Alignment.Center,
                ) { Icon(HomeIcons.More, stringResource(R.string.home_more), Modifier.size(20.dp), tint = Am.Navy) }
                if (buttonMenu) DeskPopupMenu(BelowAnchor(true), { buttonMenu = false }) { menu { buttonMenu = false } }
            }
        }
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 11.dp, bottom = 13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (pinned) Icon(HomeIcons.Pin, stringResource(R.string.home_pinned), Modifier.padding(end = 4.dp).size(14.dp), tint = Am.HomeAccent)
                Text(title, color = Am.Navy, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (facts != null) Text(facts, Modifier.padding(top = 3.dp), color = Am.HomeDim, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note != null) Text(note, Modifier.padding(top = 3.dp), color = Am.HomeAccent, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (place != null) FolderFact(place, Am.HomeAccent, Modifier.padding(top = 3.dp))
        }
        menuAt?.let { at -> DeskPopupMenu(AtPosition(at), { menuAt = null }) { menu { menuAt = null } } }
    }
}

@Composable
private fun DeskEmpty(assets: Boolean, onNew: () -> Unit, onImport: () -> Unit, onRecentlyDeleted: (() -> Unit)?) {
    Column(
        Modifier.fillMaxSize().padding(top = if (assets) 96.dp else 0.dp, start = 32.dp, end = 32.dp),
        if (assets) Arrangement.Top else Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        if (assets) Box(Modifier.size(88.dp).background(Am.HomePanel, CircleShape), Alignment.Center) {
            Icon(HomeIcons.Duplicate, null, Modifier.size(40.dp), tint = Am.HomeMid)
        } else EmptyProjectsArt()
        Spacer(Modifier.height(20.dp))
        Text(stringResource(if (assets) R.string.home_empty_assets else R.string.home_empty_projects), color = Am.Navy, fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(
            if (assets) stringResource(R.string.home_asset_prompt_first) + " " + stringResource(R.string.home_asset_prompt_bold) else stringResource(R.string.home_empty_projects_body),
            Modifier.padding(top = 8.dp), color = Am.HomeMid, fontSize = 15.sp, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DeskButton(stringResource(if (assets) R.string.home_new_project else R.string.home_create_project), onNew, primary = true, icon = HomeIcons.Plus, height = 40.dp)
            DeskButton(stringResource(R.string.desk_import), onImport, icon = HomeIcons.Upload, height = 40.dp)
            if (onRecentlyDeleted != null) DeskButton(stringResource(R.string.home_recently_deleted), onRecentlyDeleted, icon = HomeIcons.Delete, height = 40.dp)
        }
        Text(stringResource(R.string.desk_drop_hint), Modifier.padding(top = 16.dp), color = Am.HomeDim, fontSize = 13.sp)
    }
}

@Composable
internal fun DeskConfirm(title: String, name: String?, body: String?, confirm: String, danger: Boolean, onCancel: () -> Unit, onConfirm: () -> Unit) {
    DeskModal(onCancel, 440.dp, onEnter = onConfirm) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 8.dp)) {
            Text(title, color = Am.Navy, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (name != null) Text(name, Modifier.padding(top = 8.dp), color = Am.HomeInk, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (body != null) Text(body, Modifier.padding(top = 8.dp), color = Am.HomeMid, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Row(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(10.dp, Alignment.End)) {
            DeskButton(stringResource(R.string.cancel), onCancel, minWidth = 92.dp)
            DeskButton(confirm, onConfirm, primary = !danger, danger = danger, minWidth = 92.dp)
        }
    }
}

@Composable
private fun DeskImportReport(reports: List<ImportReport>, onDismiss: () -> Unit, onOpen: () -> Unit) {
    var activeFont by remember { mutableStateOf<String?>(null) }
    var installedFonts by remember { mutableStateOf(emptySet<String>()) }
    val missingFontsHeading = app.absentmotion.i18n.txt(R.string.library_report_fonts)
    DeskModal(onDismiss, onEnter = onOpen) {
        DeskDialogHeader(stringResource(R.string.import_complete), onDismiss)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp)) {
            for (report in reports) {
                report.community?.let { CommunityCard(it) }
                if (reports.size > 1 && report.community == null) Text(report.title, Modifier.padding(top = 8.dp), color = Am.Navy, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                for ((heading, lines) in report.sections) {
                    Text(heading.text(), Modifier.padding(top = 10.dp), color = Am.Navy, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    if (heading == missingFontsHeading) {
                        for (line in lines) {
                            val fontName = line.text()
                            val done = fontName in installedFonts
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(enabled = !done) { activeFont = fontName }
                                    .padding(vertical = 3.dp, horizontal = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("• $fontName", Modifier.weight(1f), color = Am.HomeInk, fontSize = 13.sp, lineHeight = 18.sp)
                                Text(
                                    stringResource(if (done) R.string.missing_font_installed else R.string.missing_font_tap_action),
                                    color = if (done) Color(0xFF22C55E) else Am.Accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    } else {
                        for (line in lines) Text("• ${line.text()}", color = Am.HomeInk, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                }
            }
        }
        DeskDivider()
        Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(10.dp, Alignment.End)) {
            DeskButton(stringResource(R.string.ok), onDismiss, minWidth = 92.dp)
            DeskButton(stringResource(R.string.open), onOpen, primary = true, minWidth = 92.dp)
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
private fun DeskTemplates(version: Int, query: String, onTemplate: (String) -> Unit, onProject: (Scene) -> Unit, engine: (() -> app.absentmotion.engine.EngineThread)?) {
    val context = LocalContext.current
    val templates = remember { TemplateStore(context) }
    val presets = remember { PresetStore(context) }
    val scope = rememberCoroutineScope()
    var sub by remember { mutableIntStateOf(0) }
    var rev by remember { mutableIntStateOf(0) }
    var renaming by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirm by remember { mutableStateOf<Pair<Int, () -> Unit>?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    val savedTemplates by produceState(emptyList<SavedTemplate>(), version, rev) { value = withContext(Dispatchers.IO) { templates.list() } }
    val savedPresets by produceState(emptyList<SavedPreset>(), version, rev, app.absentmotion.ui.export.PresetSharing.revision) { value = withContext(Dispatchers.IO) { presets.list() } }
    val shownTemplates = remember(savedTemplates, query) { savedTemplates.filter { matchesSearch(query, it.title) } }
    val shownPresets = remember(savedPresets, query) { savedPresets.filter { matchesSearch(query, it.title) } }
    val seen = remember { HashSet<Any>() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = GridPad), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            DeskTab(stringResource(R.string.template_my_templates), sub == 0) { sub = 0; selected = null }
            DeskTab(stringResource(R.string.template_my_presets), sub == 1) { sub = 1; selected = null }
            Spacer(Modifier.weight(1f))
            if (sub == 1 && savedPresets.isNotEmpty()) DeskButton(stringResource(R.string.delete_all), {
                confirm = R.string.template_delete_all_presets to { scope.launch { withContext(Dispatchers.IO) { presets.deleteAll() }; rev++ } }
            })
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val list = if (sub == 0) shownTemplates.size else shownPresets.size
            val total = if (sub == 0) savedTemplates.size else savedPresets.size
            if (total == 0) Column(Modifier.fillMaxSize().padding(top = 72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(88.dp).background(Am.HomePanel, CircleShape), Alignment.Center) { Icon(HomeIcons.TemplatesTab, null, Modifier.size(40.dp), tint = Am.HomeMid) }
                Spacer(Modifier.height(20.dp))
                Text(stringResource(if (sub == 0) R.string.template_none else R.string.template_no_presets), color = Am.Navy, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            } else if (list == 0) NoMatches(query, if (sub == 0) R.string.search_no_templates else R.string.search_no_presets, Modifier.fillMaxWidth().padding(top = 160.dp), Am.Navy, 17.sp)
            else BoxWithConstraints(Modifier.fillMaxSize()) {
                val columns = (((maxWidth - GridPad * 2 + TileGap) / (CardMin + TileGap)).toInt()).coerceAtLeast(1)
                LazyVerticalGrid(
                    GridCells.Fixed(columns), Modifier.fillMaxSize(), rememberLazyGridState(),
                    contentPadding = PaddingValues(start = GridPad, end = GridPad, top = 8.dp, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(TileGap), verticalArrangement = Arrangement.spacedBy(TileGap),
                ) {
                    if (sub == 0) itemsIndexed(shownTemplates, key = { _, t -> t.id }) { i, t ->
                        val scene = t.scene
                        val ratio = aspectName(scene.width, scene.height)
                        val facts = listOfNotNull(ratio ?: "${scene.width}x${scene.height}", ratio?.let { "${minOf(scene.width, scene.height)}p" }, "${scene.fps}fps").joinToString("  ·  ")
                        DeskCard(
                            t.title, facts, rememberFileBitmap(t.thumbnail, t.modified), duration(scene.totalTime), null,
                            selected == t.id, { selected = t.id }, { onTemplate(t.id) }, Modifier.enterOnce(seen, t.id, i),
                        ) { close ->
                            DeskMenuItem(stringResource(R.string.template_open_as_project), { close(); onProject(t.scene) }, HomeIcons.Select)
                            DeskMenuItem(stringResource(R.string.rename), { close(); renaming = t.id to t.title }, HomeIcons.Pencil)
                            DeskMenuDivider()
                            DeskMenuItem(stringResource(R.string.delete), {
                                close(); confirm = R.string.template_delete_template to { scope.launch { withContext(Dispatchers.IO) { templates.delete(t.id) }; rev++ } }
                            }, HomeIcons.Delete, danger = true)
                        }
                    } else itemsIndexed(shownPresets, key = { _, p -> p.id }) { i, p ->
                        DeskCard(p.title, null, rememberPresetPicture(p, engine), null, null, selected == p.id, { selected = p.id }, {}, Modifier.enterOnce(seen, p.id, i)) { close ->
                            DeskMenuItem(stringResource(R.string.rename), { close(); renaming = p.id to p.title }, HomeIcons.Pencil)
                            DeskMenuDivider()
                            DeskMenuItem(stringResource(R.string.delete), {
                                close(); confirm = R.string.template_delete_preset to { scope.launch { withContext(Dispatchers.IO) { presets.delete(p.id) }; rev++ } }
                            }, HomeIcons.Delete, danger = true)
                            DeskMenuDivider()
                            DeskMenuItem(stringResource(R.string.preset_share), { close(); app.absentmotion.ui.export.PresetSharing.preset = p }, HomeIcons.Export)
                        }
                    }
                }
            }
        }
    }
    renaming?.let { (id, title) ->
        DeskRename(title, onDone = { name ->
            val template = sub == 0
            scope.launch {
                val renamed = withContext(Dispatchers.IO) { runCatching { if (template) templates.rename(id, name) else presets.rename(id, name) }.isSuccess }
                if (!renamed) app.absentmotion.platform.Toast.makeText(context, context.getString(R.string.template_rename_failed), app.absentmotion.platform.Toast.LENGTH_SHORT).show()
                rev++
            }
            renaming = null
        }, onDismiss = { renaming = null })
    }
    confirm?.let { (title, action) ->
        DeskConfirm(stringResource(title), null, null, stringResource(R.string.delete), danger = true, onCancel = { confirm = null }) { confirm = null; action() }
    }
}

@Composable
private fun DeskRename(title: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(title) }
    val done = { onDone(text.ifBlank { title }) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    DeskModal(onDismiss, 440.dp, onEnter = done) {
        Text(stringResource(R.string.rename), Modifier.padding(start = 24.dp, end = 24.dp, top = 22.dp), color = Am.Navy, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        BasicTextField(
            text, { text = it }, Modifier.padding(horizontal = 24.dp, vertical = 16.dp).fillMaxWidth().focusRequester(focus).clip(RoundedCornerShape(10.dp)).background(Am.HomeBg)
                .border(1.dp, Am.HomeLine, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
            textStyle = TextStyle(color = Am.Navy, fontSize = 14.sp).withUiFont(), singleLine = true, cursorBrush = SolidColor(Am.Navy),
        )
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 20.dp), Arrangement.spacedBy(10.dp, Alignment.End)) {
            DeskButton(stringResource(R.string.cancel), onDismiss, minWidth = 92.dp)
            DeskButton(stringResource(R.string.done), done, primary = true, minWidth = 92.dp)
        }
    }
}

private var homePictureCache: Pair<java.io.File, ImageBitmap>? = null

@Composable
internal fun rememberHomePicture(settings: AppSettings): ImageBitmap? {
    val file = settings.homePicture
    val resolver = LocalContext.current.contentResolver
    val picture = remember(file) { mutableStateOf(homePictureCache?.takeIf { it.first == file }?.second) }
    LaunchedEffect(file) {
        if (file == null) homePictureCache = null
        if (file == null || picture.value != null) return@LaunchedEffect
        picture.value = withContext(Dispatchers.IO) { app.absentmotion.media.decodePicture(resolver, android.net.Uri.fromFile(file), 2560)?.asImageBitmap() }
            ?.also { homePictureCache = file to it }
    }
    return picture.value
}

@Composable
internal fun Modifier.timelineBack(settings: AppSettings): Modifier {
    val picture = if (settings.timelinePicture) rememberHomePicture(settings) else null
    val alpha = settings.homePictureOpacity / 100f
    val plain = background(Am.TimelineBg)
    return if (picture == null) plain else plain.drawBehind {
        val scale = maxOf(size.width / picture.width, size.height / picture.height)
        val w = (size.width / scale).toInt().coerceIn(1, picture.width)
        val h = (size.height / scale).toInt().coerceIn(1, picture.height)
        drawImage(picture, androidx.compose.ui.unit.IntOffset((picture.width - w) / 2, (picture.height - h) / 2), androidx.compose.ui.unit.IntSize(w, h),
            androidx.compose.ui.unit.IntOffset.Zero, androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()), alpha, filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium)
    }
}

@Composable
internal fun HomePicture(settings: AppSettings) {
    val picture = rememberHomePicture(settings) ?: return
    Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = settings.homePictureOpacity / 100f, filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium)
}
