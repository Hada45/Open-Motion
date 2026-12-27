package app.absentmotion.ui.editor

import kotlin.math.roundToInt
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import app.absentmotion.ui.tutorial.tutorialGuard
import app.absentmotion.ui.AppDialog

import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Presence
import app.absentmotion.ui.theme.presence
import app.absentmotion.ui.theme.presenceScrim
import app.absentmotion.ui.theme.withUiFont
import app.absentmotion.platform.BackHandler
import app.absentmotion.platform.rememberLauncherForActivityResult
import app.absentmotion.platform.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import android.provider.OpenableColumns
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontFamily
import app.absentmotion.fonts.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import app.absentmotion.ui.HoldName
import app.absentmotion.ui.home.swipeOpens
import app.absentmotion.ui.home.DialogPill

private val BrowserBg get() = Am.PanelInset
private val DrawerBg get() = Am.Panel
private val BrowserLine get() = Am.Line

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun FontBrowser(library: FontLibrary, onSelect: (String) -> Unit, onClose: () -> Unit, googleList: (suspend () -> List<GoogleFamily>)? = null, deviceList: List<FontName>? = null, sample: String? = null,
    daFontPages: suspend (String?, Int) -> DaFontPage = ::daFontSearch) {
    val context = LocalContext.current
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var drawer by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf<String?>(null) }
    var categories by remember { mutableStateOf(library.browserCategories) }
    var sorting by remember { mutableStateOf(library.browserSorting) }
    var language by remember { mutableIntStateOf(library.browserLanguage) }
    var languageMenu by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<FontEntry?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val downloads by library.revision.collectAsState()
    var error by remember { mutableStateOf<FontError?>(null) }
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf(FontSource.All) }
    var google by remember { mutableStateOf(emptyList<GoogleFamily>()) }
    var downloading by remember { mutableStateOf<String?>(null) }
    var daFont by remember { mutableStateOf(false) }
    val searching = !search.isNullOrBlank()
    LaunchedEffect(searching) { if (searching && google.isEmpty()) google = (googleList ?: library::googleFonts)() }
    val device by produceState(emptyList<FontName>(), deviceList) { value = deviceList ?: withContext(Dispatchers.IO) { library.deviceFonts() } }
    LaunchedEffect(search != null) { if (search != null) { searchFocus.requestFocus(); keyboard?.show() } else keyboard?.hide() }
    suspend fun importFonts(uris: List<android.net.Uri>): List<FontName> {
        val (imported, problem) = importFontFiles(library, uris)
        if (problem != null) error = problem
        revision++
        return imported
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> scope.launch { importFonts(uris) } }
    val addDaFont: suspend (String) -> String? = { slug ->
        val fetched = fetchDaFont(library, java.io.File(context.cacheDir, "dafont"), slug)
        if (fetched.problem != null) error = fetched.problem
        if (fetched.changed) revision++
        fetched.name
    }
    val addFree: suspend (FreeFont) -> String? = { font ->
        val name = font.name.xml
        if (library.resolve(name, download = true) != null) {
            library.remember(name)
            revision++
            name
        } else {
            error = FontError(R.string.font_load_failed_title, R.string.font_load_failed_body)
            null
        }
    }
    val freeFonts: suspend (String) -> List<FreeFont> = { query ->
        val listed = (googleList ?: library::googleFonts)()
        withContext(Dispatchers.Default) { OpenFonts.free(library.openFonts, listed, query) }
    }
    val choose = { name: String ->
        if (!loading) scope.launch {
            loading = true
            val file = library.resolve(name, download = true)
            loading = false
            if (file != null || FontName.parse(name).source != "googlefonts") onSelect(name)
            else error = FontError(R.string.font_load_failed_title, R.string.font_load_failed_body)
        }
        Unit
    }
    LaunchedEffect(categories, sorting, language) { library.browserCategories = categories; library.browserSorting = sorting; library.browserLanguage = language }
    val title = when {
        source == FontSource.Recent -> stringResource(R.string.font_source_recent)
        categories.isEmpty() || categories.containsAll(AllCategories) ->
            LanguageLabels[language]?.takeIf { language in TitledLanguages }?.let { stringResource(R.string.font_title_language, stringResource(it)) } ?: stringResource(R.string.font_title_all)
        language == 0 && categories.size == 1 -> stringResource(R.string.font_title_category, stringResource(CategoryLabels.getValue(categories.single())))
        else -> stringResource(R.string.font_title_filtered)
    }
    val closeSearch = { search = null; source = FontSource.All }
    val example = remember(sample) { fontSample(sample) }
    val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    BackHandler { when { daFont -> daFont = false; drawer -> drawer = false; search != null || source != FontSource.All -> closeSearch(); else -> onClose() } }
    val favourites = remember(revision) { library.favourites.toSet() }
    val imported = remember(revision) { library.importedFonts() }
    val results = remember(revision, categories, sorting, language, search, source, google, device) { fontResults(library, imported, favourites, categories, sorting, language, search, source, google, device) }
    val entries = results.local
    val familyChosen = { family: GoogleFamily ->
        if (downloading == null) scope.launch {
            val name = family.regular.xml
            downloading = family.family
            val file = library.resolve(name, download = true)
            downloading = null
            if (file != null) onSelect(name) else error = FontError(R.string.font_load_failed_title, R.string.font_load_failed_body)
        }
        Unit
    }
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    val fontCell: @Composable (FontEntry) -> Unit = { entry ->
        val needsDownload by produceState(false, entry.name.xml, downloads) {
            value = !entry.bundled && entry.category != 100 && withContext(Dispatchers.IO) { library.localFile(entry.name.xml) == null }
        }
        Box(Modifier.fillMaxWidth().height(100.dp).border(.5.dp, BrowserLine).rightClick { if (entry.name.source == "imported") deleting = entry }.combinedClickable(onLongClick = { if (entry.name.source == "imported") deleting = entry }) { choose(entry.name.xml) }) {
            FontPreview(library, entry.name.xml, example, Modifier.align(Alignment.TopCenter).padding(top = 13.dp, start = 10.dp, end = 10.dp).fillMaxWidth().height(46.dp))
            Text(entry.name.label, Modifier.align(Alignment.BottomCenter).padding(start = 10.dp, end = 25.dp, bottom = 13.dp),
                color = Am.OnDark, fontSize = 12.sp, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (entry.category == 100) Icon(TextIcons.Import, stringResource(R.string.font_imported), Modifier.padding(8.dp).size(13.dp), tint = Am.OnDark.copy(alpha = .38f))
            if (needsDownload) Icon(TextIcons.Cloud, stringResource(R.string.font_downloads_when_chosen), Modifier.align(Alignment.TopEnd).padding(8.dp).size(15.dp), tint = Am.OnDark.copy(alpha = .38f))
            FavouriteStar(entry.name.xml in favourites, { library.favourite(entry.name.xml); revision++ }, stringResource(R.string.font_favorite), Modifier.align(Alignment.BottomEnd).size(34.dp),
                starSize = 20.dp, offTint = Am.OnDark.copy(alpha = .38f), holdName = entry.category != 100)
        }
    }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    Box(Modifier.fillMaxSize().background(BrowserBg).swipeOpens(!drawer && !loading && !daFont, rtl) { drawer = true }) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(42.dp).border(0.5.dp, BrowserLine), verticalAlignment = Alignment.CenterVertically) {
                FontIconButton(TextIcons.Menu, stringResource(R.string.font_menu)) { drawer = true }
                if (search == null) Text(title, Modifier.weight(1f), color = Am.OnDark, fontSize = 16.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                else BasicTextField(search.orEmpty(), { search = it }, Modifier.weight(1f).focusRequester(searchFocus), textStyle = TextStyle(color = Am.Gold, fontSize = 16.sp, textDirection = androidx.compose.ui.text.style.TextDirection.Content).withUiFont(),
                    singleLine = true, decorationBox = { inner -> if (search.isNullOrEmpty()) Text(stringResource(R.string.type_here_to_search), color = Am.OnDark.copy(alpha = .3f), fontSize = 16.sp); inner() })
                if (search == null) FontIconButton(TextIcons.Recent, stringResource(R.string.font_source_recent), tint = if (source == FontSource.Recent) Am.Accent else Am.OnDark) {
                    source = if (source == FontSource.Recent) FontSource.All else FontSource.Recent
                    grid.requestScrollToItem(0)
                }
                FontIconButton(if (search == null) TextIcons.Search else TextIcons.Tick, if (search == null) stringResource(R.string.font_search) else stringResource(R.string.done)) {
                    if (search == null) { search = ""; source = FontSource.All } else closeSearch()
                }
            }
            if (search != null) Row(Modifier.fillMaxWidth().height(44.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FontSource.entries.forEach { option ->
                    Box(Modifier.defaultMinSize(minHeight = 32.dp).clip(RoundedCornerShape(16.dp)).background(if (option == source) Am.Accent else Am.Field).clickable { if (option != source) { source = option; grid.requestScrollToItem(0) } }.padding(horizontal = 14.dp, vertical = 6.dp), Alignment.Center) {
                        Text(stringResource(SourceLabels.getValue(option)), color = if (option == source) Am.OnAccent else Am.OnDark, fontSize = 13.sp, maxLines = 1)
                    }
                }
            }
            Box(Modifier.weight(1f)) {
            LazyVerticalGrid(if (app.absentmotion.ui.adaptive.LocalAdaptiveSpace.current?.wide == true) GridCells.Adaptive(180.dp) else GridCells.Fixed(2), Modifier.fillMaxSize(), grid) {
                items(entries, key = { it.name.xml }) { fontCell(it) }
                if (results.google.isNotEmpty() && source == FontSource.All) item(key = "google-divider", span = { GridItemSpan(maxLineSpan) }) {
                    SectionDivider(stringResource(R.string.font_source_google))
                }
                items(results.google, key = { "google:" + it.family }, span = { GridItemSpan(maxLineSpan) }) { family ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).border(.5.dp, BrowserLine).clickable { familyChosen(family) }.padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(family.family, color = Am.OnDark, fontSize = 15.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = TextStyle().withUiFont())
                            CategoryLabels[family.category]?.let { Text(stringResource(it), color = Am.Caption, fontSize = 11.sp, maxLines = 1) }
                        }
                        Box(Modifier.size(34.dp), Alignment.Center) {
                            if (downloading == family.family) CircularProgressIndicator(Modifier.size(18.dp), color = Am.Gold, strokeWidth = 2.dp)
                            else Icon(app.absentmotion.ui.home.HomeIcons.Download, stringResource(R.string.font_downloads_when_chosen), Modifier.size(18.dp), tint = Am.OnDark.copy(alpha = .38f))
                        }
                    }
                }
                if (source == FontSource.Google && !searching) item(key = "google-hint", span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(R.string.font_google_hint), Modifier.fillMaxWidth().padding(16.dp), color = Am.Caption, fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
                item(key = "dafont", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().clickable { daFont = true }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(stringResource(R.string.dafont_find), color = Am.Gold, fontSize = 15.sp)
                        Text(stringResource(R.string.dafont_hint), Modifier.padding(top = 4.dp), color = Am.Caption, fontSize = 12.sp)
                    }
                }
                if (results.open.isNotEmpty()) {
                    item(key = "open-divider", span = { GridItemSpan(maxLineSpan) }) { SectionDivider(stringResource(R.string.open_fonts)) }
                    items(results.open, key = { "open:" + it.name.xml }) { fontCell(it) }
                }
                item(key = "online-fonts", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().clickable { runCatching { links.openUri(OnlineFontsUrl) } }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(stringResource(R.string.online_fonts_find), color = Am.Gold, fontSize = 15.sp)
                        Text(stringResource(R.string.online_fonts_hint), Modifier.padding(top = 4.dp), color = Am.Caption, fontSize = 12.sp)
                    }
                }
            }
            GridSlider(grid, Modifier.align(Alignment.CenterEnd))
            }
        }
        Presence(drawer) { Box(Modifier.fillMaxSize().swipeOpens(drawer, !rtl) { drawer = false }) {
            Box(Modifier.fillMaxSize().presenceScrim(Color.Black.copy(alpha = .6f)).clickable(interactionSource = null, indication = null) { drawer = false })
            Column(Modifier.presence(fade = false, slideX = -1f).width(280.dp).fillMaxHeight().background(DrawerBg).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
                listOf(2, 1, 3, 4, 5, 110, 100).forEach { category ->
                    Row(Modifier.fillMaxWidth().height(46.dp).clip(DrawerShape).clickable { categories = if (category in categories) categories - category else categories + category }.padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(category in categories, null, colors = CheckboxDefaults.colors(checkedColor = Am.Accent, uncheckedColor = Am.Caption, checkmarkColor = Am.OnAccent))
                        Text(stringResource(CategoryLabels.getValue(category)), Modifier.padding(start = 14.dp), color = Am.OnDark, fontSize = 15.sp, maxLines = 1)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 12.dp), color = BrowserLine)
                DrawerLabel(stringResource(R.string.sorting))
                Row(Modifier.fillMaxWidth().height(44.dp).background(Am.Field, DrawerShape).padding(3.dp)) {
                    SortingLabels.forEach { (option, label) ->
                        val chosen = option == (sorting.takeIf { it in SortingLabels } ?: "Popular")
                        Box(Modifier.weight(1f).fillMaxHeight().clip(DrawerShape).background(if (chosen) Am.Accent else Color.Transparent).clickable { sorting = option }.padding(horizontal = 6.dp), Alignment.Center) {
                            Text(stringResource(label), color = if (chosen) Am.OnAccent else Am.OnDark, fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                DrawerLabel(stringResource(R.string.languages))
                Box {
                    Row(Modifier.fillMaxWidth().height(44.dp).clip(DrawerShape).background(Am.Field).clickable { languageMenu = true }.padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(LanguageLabels[language] ?: R.string.all_languages), Modifier.weight(1f), color = Am.OnDark, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Icon(ChromeIcons.ChevronDown, null, Modifier.size(20.dp), tint = Am.OnDark)
                    }
                    Presence(languageMenu) {
                        MenuPopup(DropOrRise, { languageMenu = false }) {
                            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                                MenuRow(stringResource(R.string.all_languages), trailing = if (language == 0) PanelIcons.Check else null) { language = 0; languageMenu = false }
                                FontCatalog.languages.keys.map { it to stringResource(LanguageLabels.getValue(it)) }.sortedBy { it.second }.forEach { (id, label) ->
                                    MenuRow(label, trailing = if (language == id) PanelIcons.Check else null) { language = id; languageMenu = false }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 16.dp), color = BrowserLine)
                Row(Modifier.fillMaxWidth().height(44.dp).clip(DrawerShape).background(Am.Button).clickable { importer.launch(arrayOf("*/*")) }, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Icon(TextIcons.Import, null, Modifier.size(20.dp), tint = Am.OnDark)
                    Text(stringResource(R.string.import_fonts), Modifier.padding(start = 10.dp), color = Am.OnDark, fontSize = 14.sp, maxLines = 1)
                }
            }
        } }
        Presence(daFont) {
            Box(Modifier.presence(fade = false, slideX = 1f).fillMaxSize().background(BrowserBg).clickable(interactionSource = null, indication = null) {}) {
                DaFontPanel(search, daFontPages, addDaFont, freeFonts, addFree, choose) { daFont = false }
            }
        }
        if (loading) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f)).clickable(interactionSource = null, indication = null) {}, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator(color = Am.Gold); Text(stringResource(R.string.loading_font), color = Color.White, fontSize = 16.sp) }
        }
    }
    deleting?.let { entry -> AppDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.remove_this_imported_font)) }, text = { Text(entry.name.label) },
        confirmButton = { DialogPill(stringResource(R.string.delete_font)) { library.deleteImported(entry.name.xml); deleting = null; revision++ } },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true) { deleting = null } }, containerColor = Am.Field, titleContentColor = Am.OnDark, textContentColor = Am.OnDark) }
    error?.let { failure -> AppDialog(onDismissRequest = { error = null }, title = { Text(stringResource(failure.title)) }, text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(stringResource(failure.body, failure.detail)) } }, confirmButton = { DialogPill(stringResource(R.string.ok)) { error = null } }, containerColor = Am.Field, titleContentColor = Am.OnDark, textContentColor = Am.OnDark) }
}

internal suspend fun importFontFiles(library: FontLibrary, uris: List<android.net.Uri>): Pair<List<FontName>, FontError?> {
    val failures = mutableListOf<String>()
    val imported = mutableListOf<FontName>()
    uris.forEach { uri ->
        val result = try { library.importAll(uri) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { FontLibrary.Imported(emptyList(), listOf((uri.lastPathSegment ?: "") to FontProblem.Corrupted)) } catch (_: OutOfMemoryError) { FontLibrary.Imported(emptyList(), listOf((uri.lastPathSegment ?: "") to FontProblem.TooLarge)) }
        imported += result.fonts
        result.failures.forEach { (name, problem) -> failures += app.absentmotion.i18n.AppText.get(R.string.font_import_reason_line, name, app.absentmotion.i18n.AppText.get(FontReasons.getValue(problem))) }
    }
    return imported to if (failures.isNotEmpty()) FontError(if (imported.isEmpty()) R.string.font_import_failed_title else R.string.font_import_some_failed_title, R.string.font_import_reasons_body, failures.joinToString("\n")) else null
}

internal class DaFontFetch(val name: String?, val problem: FontError?, val changed: Boolean)

internal suspend fun fetchDaFont(library: FontLibrary, cache: java.io.File, slug: String): DaFontFetch {
    val zip = try { daFontDownload(slug, cache) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
    if (zip == null) return DaFontFetch(null, FontError(R.string.font_load_failed_title, R.string.font_load_failed_body), false)
    return try {
        val (imported, problem) = importFontFiles(library, listOf(android.net.Uri.fromFile(zip)))
        DaFontFetch(imported.firstOrNull()?.xml, problem, true)
    } finally { zip.delete() }
}

internal fun fontResults(
    library: FontLibrary, imported: List<FontName>, favourites: Set<String>, categories: Set<Int>, sorting: String, language: Int, search: String?, source: FontSource,
    google: List<GoogleFamily>, device: List<FontName>,
): FontResults {
    fun kept(all: List<FontEntry>) = all.filter { entry ->
        val matchesCategory = categories.isEmpty() || (entry.category in categories && (entry.category != 100 || entry.name.source == "imported")) || (110 in categories && entry.name.xml in favourites)
        matchesCategory && (language == 0 || language in entry.languages || entry.category == 100)
    }.let { filtered -> if (sorting == "Alphabetical") filtered.sortedBy { it.name.label.lowercase() } else filtered }
    val realCategories = categories.filter { it in 1..5 }
    if (source == FontSource.Recent) {
        val known = (imported.map { FontEntry(it, 100, emptySet()) } + FontCatalog.entries + device.map { FontEntry(it, 100, emptySet()) }).associateBy { it.name.xml }
        return app.absentmotion.fonts.FontResults(library.recent.map { known[it] ?: FontEntry(FontName.parse(it), 0, emptySet()) }.filter { matchesSearch(search.orEmpty(), it.name.label, it.name.family) }, emptyList())
    }
    return GoogleFonts.arrange(kept(imported.map { FontEntry(it, 100, emptySet()) }), kept(FontCatalog.entries),
        kept(device.map { FontEntry(it, 100, emptySet()) }),
        google.filter { realCategories.isEmpty() || it.category in realCategories }, search.orEmpty(), source,
        kept(library.openFonts.map { FontEntry(it.regular, it.category, it.languages) }))
}

internal fun fontSample(text: String?): String =
    text?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }?.let { if (it.length > 24) it.take(24).trimEnd() else it } ?: "Abcdefg"

@Composable
private fun GridSlider(grid: androidx.compose.foundation.lazy.grid.LazyGridState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val total by remember(grid) { androidx.compose.runtime.derivedStateOf { grid.layoutInfo.totalItemsCount } }
    val seen by remember(grid) { androidx.compose.runtime.derivedStateOf { grid.layoutInfo.visibleItemsInfo.size } }
    if (total <= seen * 3 || seen == 0) return
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxHeight().width(20.dp)) {
        val room = constraints.maxHeight.toFloat()
        val thumb = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.toPx() }
        val span = (total - seen).coerceAtLeast(1)
        val at by remember(grid) { androidx.compose.runtime.derivedStateOf { grid.firstVisibleItemIndex } }
        val y = (room - thumb).coerceAtLeast(0f) * (at.toFloat() / span).coerceIn(0f, 1f)
        val state by androidx.compose.runtime.rememberUpdatedState(y)
        Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(0, y.roundToInt()) }.size(20.dp, 48.dp).pointerInput(room, span) {
            var held = 0f
            detectVerticalDragGestures(onDragStart = { held = state }) { change, delta ->
                change.consume()
                held = (held + delta).coerceIn(0f, (room - thumb).coerceAtLeast(1f))
                scope.launch { grid.scrollToItem((held / (room - thumb).coerceAtLeast(1f) * span).roundToInt()) }
            }
        }, Alignment.CenterEnd) {
            Box(Modifier.padding(end = 3.dp).size(6.dp, 40.dp).background(Am.OnDark.copy(alpha = .45f), RoundedCornerShape(3.dp)))
        }
    }
}

private val DrawerShape = RoundedCornerShape(8.dp)

private const val OnlineFontsUrl = "https://online-fonts.com/"

@Composable
private fun DrawerLabel(text: String) {
    Text(text, Modifier.padding(start = 2.dp, bottom = 8.dp), color = Am.Caption, fontSize = 12.sp, maxLines = 1)
}

internal class FontError(@StringRes val title: Int, @StringRes val body: Int, val detail: String = "")

internal val FontReasons = mapOf(
    FontProblem.NotFont to R.string.font_reason_not_font, FontProblem.Unsupported to R.string.font_reason_unsupported,
    FontProblem.TooLarge to R.string.font_reason_too_large, FontProblem.AlreadyImported to R.string.font_reason_duplicate,
    FontProblem.Corrupted to R.string.font_reason_corrupted, FontProblem.Unreadable to R.string.font_reason_unreadable,
    FontProblem.NoFonts to R.string.font_reason_zip_empty, FontProblem.ZipTooBig to R.string.font_reason_zip_too_big,
)

internal val AllCategories = setOf(1, 2, 3, 4, 5, 100, 110)
internal val TitledLanguages = setOf(22, 12, 16, 7, 1, 31, 20, 17)

internal val CategoryLabels = mapOf(
    1 to R.string.font_category_sans_serif, 2 to R.string.font_category_serif, 3 to R.string.font_category_display,
    4 to R.string.font_category_handwriting, 5 to R.string.font_category_monospace, 110 to R.string.font_favorite, 100 to R.string.font_imported,
)

internal val SourceLabels = mapOf(FontSource.All to R.string.font_source_all, FontSource.Imported to R.string.font_imported, FontSource.App to R.string.font_source_app,
    FontSource.Device to R.string.font_source_device, FontSource.Google to R.string.font_source_google, FontSource.Recent to R.string.font_source_recent)

internal val SortingLabels = linkedMapOf("Popular" to R.string.font_sort_popular, "Alphabetical" to R.string.font_sort_alphabetical)

internal val LanguageLabels = mapOf(
    1 to R.string.font_language_arabic, 3 to R.string.font_language_bengali, 5 to R.string.font_language_chinese_simplified,
    6 to R.string.font_language_chinese_traditional, 7 to R.string.font_language_cyrillic, 8 to R.string.font_language_cyrillic_extended,
    9 to R.string.font_language_devanagari, 12 to R.string.font_language_greek, 13 to R.string.font_language_greek_extended,
    16 to R.string.font_language_hebrew, 17 to R.string.font_language_japanese, 20 to R.string.font_language_korean,
    22 to R.string.font_language_latin, 23 to R.string.font_language_latin_extended, 31 to R.string.font_language_thai,
    33 to R.string.font_language_vietnamese,
)

@Composable
internal fun FontIconButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier = Modifier, tint: Color = Am.OnDark, onClick: () -> Unit) {
    Box(modifier.size(42.dp).tutorialGuard().clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(24.dp), tint = tint)
        HoldName(label)
    }
}

@Composable
internal fun rememberFontFamily(library: FontLibrary, name: String, download: Boolean = true): FontFamily? {
    val downloads by library.revision.collectAsState()
    return produceState(library.cachedTypeface(name)?.let { FontFamily(it) }, name, downloads) {
        if (download) library.resolve(name)
        value = withContext(Dispatchers.IO) { if (library.renderFile(name) != null) app.absentmotion.platform.fontFamily(library, name) else null }
    }.value
}

@Composable
internal fun FontPreview(library: FontLibrary, name: String, content: String, modifier: Modifier = Modifier) {
    val shown by produceState(content, name, content) {
        value = withContext(Dispatchers.IO) { if (library.renderFile(name)?.let { app.absentmotion.fonts.uppercaseOnly(it, library.fontIndex(name)) } == true) content.uppercase() else content }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(shown, fontFamily = rememberFontFamily(library, name, download = false), color = Am.OnDark, fontSize = 20.sp, maxLines = 1, softWrap = false,
            style = TextStyle(platformStyle = app.absentmotion.platform.fontPreviewStyle(), textDirection = androidx.compose.ui.text.style.TextDirection.Content))
    }
}

@Composable
private fun SectionDivider(title: String) {
    Row(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        HorizontalDivider(Modifier.weight(1f), thickness = 1.dp, color = Am.Caption.copy(alpha = .4f))
        Text(title, Modifier.padding(horizontal = 10.dp), color = Am.Caption, fontSize = 12.sp, maxLines = 1)
        HorizontalDivider(Modifier.weight(1f), thickness = 1.dp, color = Am.Caption.copy(alpha = .4f))
    }
}

@Composable
private fun AddButton(added: Boolean, busy: Boolean, onClick: () -> Unit) {
    Box(Modifier.padding(start = 10.dp).widthIn(min = 84.dp).height(34.dp).clip(RoundedCornerShape(17.dp)).background(if (added) Am.Field else Am.Accent)
        .clickable(enabled = !busy, onClick = onClick).padding(horizontal = 14.dp), Alignment.Center) {
        val hidden = Modifier.alpha(0f).clearAndSetSemantics {}
        Text(stringResource(R.string.dafont_add), if (!added && !busy) Modifier else hidden, color = Am.OnAccent, fontSize = 13.sp, maxLines = 1)
        Text(stringResource(R.string.dafont_added), if (added) Modifier else hidden, color = Am.OnDark, fontSize = 13.sp, maxLines = 1)
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Am.OnAccent, strokeWidth = 2.dp)
    }
}

@Composable
private fun DaFontPanel(initial: String?, pages: suspend (String?, Int) -> DaFontPage, add: suspend (String) -> String?, others: suspend (String) -> List<FreeFont>, addOther: suspend (FreeFont) -> String?,
    use: (String) -> Unit, onClose: () -> Unit) {
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(initial.orEmpty()) }
    LaunchedEffect(Unit) { focus.clearFocus() }
    var found by remember { mutableStateOf(emptyList<DaFontItem>()) }
    var page by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    val adding = remember { mutableStateListOf<String>() }
    val added = remember { mutableStateMapOf<String, String>() }
    val previews = remember {
        object : LinkedHashMap<String, androidx.compose.ui.graphics.ImageBitmap>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, androidx.compose.ui.graphics.ImageBitmap>) = size > 128
        }
    }
    suspend fun load(next: Int) {
        val asked = query
        if (next == 1) busy = true
        val result = try { pages(asked, next) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        if (asked != query) return
        if (result != null) { found = if (next == 1) result.items else (found + result.items).distinctBy { it.slug }; page = next }
        more = result?.more == true
        failed = result == null
        busy = false
    }
    LaunchedEffect(query) { busy = true; failed = false; more = false; found = emptyList(); kotlinx.coroutines.delay(400); load(1) }
    var free by remember { mutableStateOf(emptyList<FreeFont>()) }
    val missing = !busy && (failed || found.isEmpty())
    LaunchedEffect(missing, query) { free = emptyList(); if (missing) free = others(query) }
    val site = { runCatching { links.openUri(daFontUrl(query)) }; Unit }
    val span: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(42.dp).border(0.5.dp, BrowserLine), verticalAlignment = Alignment.CenterVertically) {
            FontIconButton(ChromeIcons.Back, stringResource(R.string.topbar_back), onClick = onClose)
            BasicTextField(query, { query = it }, Modifier.weight(1f), textStyle = TextStyle(color = Am.Gold, fontSize = 16.sp, textDirection = androidx.compose.ui.text.style.TextDirection.Content).withUiFont(),
                singleLine = true, decorationBox = { inner -> if (query.isEmpty()) Text(stringResource(R.string.type_here_to_search), color = Am.OnDark.copy(alpha = .3f), fontSize = 16.sp); inner() })
            Box(Modifier.size(42.dp), Alignment.Center) { if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Am.Gold, strokeWidth = 2.dp) }
        }
        LazyVerticalGrid(if (app.absentmotion.ui.adaptive.LocalAdaptiveSpace.current?.wide == true) GridCells.Adaptive(300.dp) else GridCells.Fixed(1), Modifier.weight(1f)) {
            item(key = "hint", span = span) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.dafont_hint), Modifier.weight(1f), color = Am.Caption, fontSize = 12.sp)
                    Text(stringResource(R.string.dafont_open_site), Modifier.padding(start = 8.dp).clip(DrawerShape).clickable(onClick = site).padding(8.dp), color = Am.Gold, fontSize = 12.sp, maxLines = 1)
                }
            }
            items(found, key = { it.slug }) { item ->
                val preview by produceState(item.preview?.let(previews::get), item.preview) {
                    val url = item.preview
                    if (value == null && url != null) value = daFontPreview(url)?.let { withContext(Dispatchers.Default) { app.absentmotion.ui.home.decodeCommunityThumb(it, 1024) } }?.also { previews[url] = it }
                }
                val font = added[item.slug]
                Column(Modifier.fillMaxWidth().border(.5.dp, BrowserLine).padding(12.dp)) {
                    Box(Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(6.dp)).background(Color.White).padding(horizontal = 6.dp)) {
                        preview?.let { androidx.compose.foundation.Image(it, item.name, Modifier.fillMaxSize(), alignment = Alignment.CenterStart, contentScale = androidx.compose.ui.layout.ContentScale.Fit) }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, color = Am.OnDark, fontSize = 15.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = TextStyle().withUiFont())
                            if (item.author.isNotEmpty()) Text(stringResource(R.string.dafont_by, item.author), color = Am.Caption, fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text(item.licence.ifEmpty { stringResource(R.string.dafont_licence_unknown) }, color = Am.Gold, fontSize = 12.sp, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        AddButton(font != null, item.slug in adding) {
                            if (font != null) use(font)
                            else scope.launch { adding += item.slug; add(item.slug)?.let { added[item.slug] = it }; adding -= item.slug }
                        }
                    }
                }
            }
            if (more) item(key = "more-$page", span = span) {
                LaunchedEffect(Unit) { load(page + 1) }
                Box(Modifier.fillMaxWidth().height(56.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), color = Am.Gold, strokeWidth = 2.dp) }
            }
            if (missing) item(key = "empty", span = span) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(if (failed) R.string.dafont_failed else R.string.dafont_no_results), color = Am.OnDark, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Text(stringResource(R.string.dafont_open_site), Modifier.padding(top = 10.dp).clip(DrawerShape).clickable(onClick = site).padding(8.dp), color = Am.Gold, fontSize = 14.sp)
                    Text(stringResource(R.string.online_fonts_find), Modifier.clip(DrawerShape).clickable { runCatching { links.openUri(OnlineFontsUrl) } }.padding(8.dp), color = Am.Gold, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
            if (missing && free.isNotEmpty()) {
                item(key = "free-title", span = span) { SectionDivider(stringResource(R.string.dafont_free_fonts)) }
                items(free, key = { "free:" + it.family }) { other ->
                    val key = "free:" + other.family
                    val font = added[key]
                    Row(Modifier.fillMaxWidth().border(.5.dp, BrowserLine).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(other.family, color = Am.OnDark, fontSize = 15.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = TextStyle().withUiFont())
                            if (other.author.isNotEmpty()) Text(stringResource(R.string.dafont_by, other.author), color = Am.Caption, fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            val detail = other.licence.ifEmpty { CategoryLabels[other.category]?.let { stringResource(it) }.orEmpty() }
                            if (detail.isNotEmpty()) Text(detail, color = Am.Gold, fontSize = 12.sp, maxLines = 1)
                        }
                        AddButton(font != null, key in adding) {
                            if (font != null) use(font)
                            else scope.launch { adding += key; addOther(other)?.let { added[key] = it }; adding -= key }
                        }
                    }
                }
            }
        }
    }
}
