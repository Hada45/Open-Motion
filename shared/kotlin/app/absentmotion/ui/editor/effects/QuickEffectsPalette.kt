package app.absentmotion.ui.editor.effects

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.model.Layer
import app.absentmotion.ai.AiAction
import app.absentmotion.audio.AudioFx
import app.absentmotion.audio.FxKind
import app.absentmotion.audio.VoicePreset
import app.absentmotion.audio.VoicePresets
import app.absentmotion.audio.audioEffects
import app.absentmotion.audio.fits
import app.absentmotion.audio.withAudioEffects
import app.absentmotion.audio.withVoicePreset
import app.absentmotion.desk.DeskShortcuts
import app.absentmotion.desk.Shortcut
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.addEffectToChosen
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.effects.EffectDefinition
import app.absentmotion.model.withEffectAdded
import app.absentmotion.model.effects
import app.absentmotion.model.shownName
import app.absentmotion.platform.BackHandler
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.Toast
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.editor.DeskIcon
import app.absentmotion.ui.editor.NoMatches
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.editor.TextIcons
import app.absentmotion.ui.editor.deskScrollbar
import app.absentmotion.ui.editor.deskShortcut
import app.absentmotion.ui.editor.matchesSearch
import app.absentmotion.ui.home.DeskModals
import app.absentmotion.ui.home.handCursor
import app.absentmotion.ui.home.hoverFill
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Motion
import app.absentmotion.ui.theme.withUiFont

internal sealed interface QuickEntry {
    val key: String
    val name: String
    val categoryLabel: String
    val enabled: Boolean

    data class Visual(
        val effect: EffectDefinition,
        override val categoryLabel: String,
        val recent: Boolean,
        val favourite: Boolean,
    ) : QuickEntry {
        override val key: String get() = "v:${effect.shortcut ?: effect.id}"
        override val name: String get() = effect.name
        override val enabled: Boolean get() = true
    }

    data class AudioEffect(
        val kind: FxKind,
        override val name: String,
        override val categoryLabel: String,
        val seed: Int,
        override val enabled: Boolean,
    ) : QuickEntry {
        override val key: String get() = "a:${kind.name}"
    }

    data class VoiceEffect(
        val preset: VoicePreset,
        override val name: String,
        override val categoryLabel: String,
        val seed: Int,
        override val enabled: Boolean,
    ) : QuickEntry {
        override val key: String get() = "p:${preset.name}"
    }

    data class AiTool(
        val action: AiAction,
        override val name: String,
        override val categoryLabel: String,
        override val enabled: Boolean,
    ) : QuickEntry {
        override val key: String get() = "ai:${action.name}"
    }
}

internal object QuickAiRequest {
    var action: AiAction? = null
    var layerId: Long? = null
}

internal class QuickTexts(
    val audio: Map<FxKind, String>, val voice: Map<VoicePreset, String>, val ai: Map<AiAction, String>,
    val audioCategory: String, val voiceCategory: String, val addedCategory: String, val aiCategory: String, val otherCategory: String,
)

internal fun quickResults(catalog: EffectCatalog, query: String, model: EffectBrowserModel, multi: Boolean, layer: Layer?, texts: QuickTexts): List<QuickEntry> {
    val recent = model.recent
    val favourites = model.favourites
    val audioOnly = !multi && layer?.kind == "audio"
    val hasSound = audioOnly || (!multi && layer?.mediaFill?.video == true)
    val blocked = if (multi) null else blockedCategory(layer)
    val categoryNames = catalog.categories.toMap()
    val audioCategoryName = texts.audioCategory
    val voiceCategoryName = texts.voiceCategory
    val addedCategoryName = texts.addedCategory
    val aiCategoryName = texts.aiCategory
    val otherCategoryName = texts.otherCategory
    val audioLabels = texts.audio
    val voiceLabels = texts.voice
    val aiLabels = texts.ai
    val layerAudio = layer?.audioEffects.orEmpty()
    val recentSet = recent.toSet()
    val out = ArrayList<QuickEntry>()
    if (!audioOnly) {
        fun labelFor(effect: EffectDefinition): String = when {
            effect.isAdded -> categoryNames[effect.category] ?: addedCategoryName
            else -> categoryNames[effect.category] ?: otherCategoryName
        }
        val defs = if (query.isBlank()) {
            val seen = HashSet<String>()
            val rec = recent.mapNotNull(catalog::find).filter { it.usable(blocked, layer?.kind) && seen.add(it.id) }
            val fav = favourites.mapNotNull(catalog::find).filter { it.usable(blocked, layer?.kind) && seen.add(it.id) }.sortedBy { it.name.lowercase() }
            val rest = catalog.definitions.filter { it.usable(blocked, layer?.kind) && seen.add(it.id) }.sortedBy { it.name.lowercase() }
            rec + fav + rest
        } else {
            catalog.search(query).filter { it.usable(blocked, layer?.kind) }
        }
        defs.forEach { effect ->
            out.add(QuickEntry.Visual(effect, labelFor(effect), recent = effect.id in recentSet, favourite = effect.id in favourites))
        }
    }
    if (audioOnly || (hasSound && query.isNotBlank())) {
        AudioOrder.forEachIndexed { i, kind ->
            val title = audioLabels[kind].orEmpty()
            if (query.isBlank() || matchesSearch(query, title, audioCategoryName)) {
                out.add(QuickEntry.AudioEffect(kind, title, audioCategoryName, i, layerAudio.fits(kind)))
            }
        }
        VoiceOrder.filterNot { it == FxKind.Voice }.forEachIndexed { i, kind ->
            val title = audioLabels[kind].orEmpty()
            if (query.isBlank() || matchesSearch(query, title, voiceCategoryName, audioCategoryName)) {
                out.add(QuickEntry.AudioEffect(kind, title, voiceCategoryName, i + 1, layerAudio.fits(kind)))
            }
        }
        VoicePresets.forEachIndexed { i, preset ->
            val title = voiceLabels[preset].orEmpty()
            if (query.isBlank() || matchesSearch(query, title, voiceCategoryName, audioCategoryName)) {
                val fits = layerAudio.any { it.kind == FxKind.Voice } || layerAudio.fits(FxKind.Voice)
                out.add(QuickEntry.VoiceEffect(preset, title, voiceCategoryName, i + 2, fits))
            }
        }
    }
    if (app.absentmotion.platform.PlatformFeatures.ai && !multi && query.isNotBlank()) {
        AiAction.entries.filter { it.offered && (!audioOnly || it.sound) }.forEach { action ->
            val title = aiLabels[action].orEmpty()
            if (matchesSearch(query, title, aiCategoryName, *action.aliases.toTypedArray())) {
                out.add(QuickEntry.AiTool(action, title, aiCategoryName, action.unavailable(layer) == null))
            }
        }
    }
    return out
}

internal fun applyQuick(entry: QuickEntry, state: EditorState, model: EffectBrowserModel, multi: Boolean, context: app.absentmotion.platform.Context, close: () -> Unit): Boolean {
    if (!entry.enabled) return false
    when (entry) {
        is QuickEntry.Visual -> {
            val effect = entry.effect
            app.absentmotion.library.CrashLogs.note("added effect ${effect.id}")
            if (multi) {
                val added = state.addEffectToChosen(MultiSelect.ids, skip = { !effect.usable(blockedCategory(it), it.kind) }) { target ->
                    effect.instance(null, target.endTime - target.startTime)
                }
                if (added == 0) {
                    Toast.makeText(context, context.getString(R.string.effects_paste_no_target), Toast.LENGTH_LONG).show()
                    return false
                }
            } else {
                if (state.selectedLayer == null) return false
                state.edit { s ->
                    val id = state.selectedId ?: return@edit s
                    val target = s.layer(id) ?: return@edit s
                    s.withEffectAdded(id, effect.instance(null, target.endTime - target.startTime))
                }
                state.easingOpen = false
                state.volumeOpen = false
                state.panel = EditorPanel.Effects
                state.effectIndex = (state.selected?.effects?.size ?: 0) - 1
                state.revealCount++
            }
            model.noteRecent(effect)
        }
        is QuickEntry.AudioEffect -> {
            val existing = state.selected?.audioEffects ?: return false
            if (!existing.fits(entry.kind)) return false
            state.editSelected { it.withAudioEffects(it.audioEffects + AudioFx.of(entry.kind)) }
            state.audioFxFocus = existing.size
            state.easingOpen = false
            state.panel = EditorPanel.Tools
            state.volumeOpen = true
            state.revealCount++
        }
        is QuickEntry.VoiceEffect -> {
            state.editSelected { it.withVoicePreset(entry.preset) }
            state.audioFxFocus = state.selected?.audioEffects?.indexOfFirst { it.kind == FxKind.Voice } ?: -1
            state.easingOpen = false
            state.panel = EditorPanel.Tools
            state.volumeOpen = true
            state.revealCount++
        }
        is QuickEntry.AiTool -> {
            val id = state.selectedId ?: return false
            if (entry.action == AiAction.Smooth) {
                state.playing = false
                state.smoothSlowmoLayer = id
                close()
                return false
            }
            if (entry.action == AiAction.Split) {
                state.playing = false
                state.splitLayer = id
                close()
                return false
            }
            QuickAiRequest.action = entry.action
            QuickAiRequest.layerId = id
            state.effectCategory = "ai"
            state.effectBrowserOpen = true
            close()
            return false
        }
    }
    return true
}

@Composable
internal fun QuickEffectsPalette(state: EditorState, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val searchFocus = remember { FocusRequester() }
    val catalog by state.engine.effects.collectAsState()
    val model = remember(state, context) { EffectBrowserModel(state, context) }
    var query by remember { mutableStateOf("") }
    var keepOpen by remember { mutableStateOf(false) }
    var activeIndex by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    val multi = MultiSelect.active && MultiSelect.ids.isNotEmpty()
    val layer = if (multi) null else state.selectedLayer
    val audioOnly = !multi && layer?.kind == "audio"
    val hasSound = audioOnly || (!multi && layer?.mediaFill?.video == true)
    val blocked = if (multi) null else blockedCategory(layer)
    val categoryNames = remember(catalog) { catalog.categories.toMap() }
    val audioCategoryName = stringResource(R.string.effects_category_audio)
    val voiceCategoryName = stringResource(R.string.layer_tool_voice_filters)
    val addedCategoryName = stringResource(R.string.added_effect_category)
    val aiCategoryName = categoryNames["ai"] ?: stringResource(R.string.ai)
    val otherCategoryName = categoryNames["other"] ?: stringResource(R.string.sounds_unknown_folder)
    val aiLabels = AiAction.entries.filter { it.offered }.associateWith { stringResource(it.title) }
    val audioLabels = AudioOrder.associateWith { stringResource(it.label) } +
        VoiceOrder.filterNot { it == FxKind.Voice }.associateWith { stringResource(it.label) }
    val voiceLabels = VoicePresets.associateWith { stringResource(it.name) }
    val layerAudio = layer?.audioEffects.orEmpty()
    val texts = QuickTexts(audioLabels, voiceLabels, aiLabels, audioCategoryName, voiceCategoryName, addedCategoryName, aiCategoryName, otherCategoryName)
    val results = remember(catalog, query, model.recent, model.favourites, blocked, audioOnly, hasSound, layerAudio, audioLabels, voiceLabels, aiLabels, layer) {
        quickResults(catalog, query, model, multi, layer, texts)
    }

    fun close() {
        focus.clearFocus()
        onDismiss()
    }

    fun apply(entry: QuickEntry) {
        if (!applyQuick(entry, state, model, multi, context, ::close)) return
        if (keepOpen) {
            query = ""
            activeIndex = 0
            runCatching { searchFocus.requestFocus() }
        } else close()
    }

    LaunchedEffect(query) { activeIndex = 0 }
    LaunchedEffect(results.size) {
        if (results.isEmpty()) activeIndex = 0
        else if (activeIndex > results.lastIndex) activeIndex = results.lastIndex
    }
    LaunchedEffect(activeIndex, results.size) {
        if (activeIndex !in results.indices) return@LaunchedEffect
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == activeIndex }
        if (item == null || item.offset < info.viewportStartOffset || item.offset + item.size > info.viewportEndOffset) {
            listState.animateScrollToItem(activeIndex)
        }
    }
    LaunchedEffect(Unit) { runCatching { searchFocus.requestFocus() } }

    fun handleKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val chord = DeskShortcuts.chord(event)
        if (event.key == Key.Escape || chord in DeskShortcuts.keys(Shortcut.QuickEffects)) {
            close()
            return true
        }
        return when (event.key) {
            Key.DirectionDown -> {
                if (results.isNotEmpty()) activeIndex = (activeIndex + 1) % results.size
                true
            }
            Key.DirectionUp -> {
                if (results.isNotEmpty()) activeIndex = (activeIndex - 1 + results.size) % results.size
                true
            }
            Key.Enter, Key.NumPadEnter -> {
                results.getOrNull(activeIndex)?.let(::apply)
                true
            }
            else -> false
        }
    }

    val latestKey by rememberUpdatedState<(KeyEvent) -> Boolean> { handleKey(it) }
    DisposableEffect(Unit) {
        DeskModals.open++
        val before = DeskShortcuts.viewer
        val mine: (KeyEvent) -> Boolean = { latestKey(it) }
        DeskShortcuts.viewer = mine
        onDispose {
            if (DeskShortcuts.viewer === mine) DeskShortcuts.viewer = before
            DeskModals.open--
            if (DeskModals.open == 0) DeskModals.fade = 0f
            focus.clearFocus()
        }
    }
    BackHandler(true) { close() }

    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val fade by animateFloatAsState(if (shown) 1f else 0f, Motion.fast(), label = "quick-fx-scrim")
    val targetLabel = when {
        multi -> pluralStringResource(R.plurals.structure_layers_selected, MultiSelect.ids.size, MultiSelect.ids.size.toString())
        layer != null -> layer.shownName()
        else -> ""
    }
    val shortcutBadge = DeskShortcuts.text(Shortcut.QuickEffects)
    val cardShape = RoundedCornerShape(14.dp)

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f * fade))
            .pointerInput(Unit) { detectTapGestures { close() } },
        contentAlignment = Alignment.TopCenter,
    ) {
        val topGap = minOf(72.dp, (maxHeight * 0.1f).coerceAtLeast(16.dp))
        val panelMaxH = (maxHeight - topGap - 24.dp).coerceIn(240.dp, 480.dp)
        Column(
            Modifier.padding(top = topGap, start = 16.dp, end = 16.dp, bottom = 24.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .heightIn(max = panelMaxH)
                .testTag("quick-effects-palette")
                .shadow(24.dp, cardShape)
                .clip(cardShape)
                .background(Am.Panel)
                .border(1.dp, Am.Line, cardShape)
                .pointerInput(Unit) { detectTapGestures { } }
                .onPreviewKeyEvent(::handleKey),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(PanelIcons.Effects, null, Modifier.size(16.dp), tint = Am.Accent)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.quick_effects_title),
                    color = Am.OnDark,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                if (targetLabel.isNotEmpty()) {
                    Text(
                        " · $targetLabel",
                        Modifier.weight(1f).padding(end = 8.dp),
                        color = Am.OnDarkDim,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else Spacer(Modifier.weight(1f))
                if (shortcutBadge.isNotEmpty()) {
                    val badgeShape = RoundedCornerShape(6.dp)
                    Box(
                        Modifier.clip(badgeShape)
                            .background(Am.PanelInset)
                            .border(1.dp, Am.Line, badgeShape)
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        Alignment.Center,
                    ) {
                        Text(shortcutBadge, color = Am.OnDarkDim, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    }
                    Spacer(Modifier.width(4.dp))
                }
                DeskIcon(ChromeIcons.Close, deskShortcut(R.string.action_close, "Esc"), size = 30.dp) { close() }
            }

            val inputShape = RoundedCornerShape(10.dp)
            Row(
                Modifier.fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 10.dp)
                    .height(42.dp)
                    .clip(inputShape)
                    .background(Am.PanelInset)
                    .border(1.dp, Am.Accent.copy(alpha = 0.65f), inputShape)
                    .padding(start = 12.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(TextIcons.Search, null, Modifier.size(16.dp), tint = Am.OnDarkDim)
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f).focusRequester(searchFocus).testTag("quick-effects-input"),
                    singleLine = true,
                    textStyle = TextStyle(color = Am.OnDark, fontSize = 15.sp, textDirection = TextDirection.Content).withUiFont(),
                    cursorBrush = SolidColor(Am.Accent),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    stringResource(R.string.quick_effects_search),
                                    color = Am.OnDarkDim,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                )
                if (query.isNotEmpty()) {
                    Box(
                        Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)).handCursor().clickable { query = "" },
                        Alignment.Center,
                    ) {
                        Icon(ChromeIcons.CloseThick, stringResource(R.string.search_clear), Modifier.size(14.dp), tint = Am.OnDarkDim)
                    }
                }
            }

            Box(Modifier.fillMaxWidth().height(1.dp).background(Am.Line))

            Box(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 120.dp)) {
                if (results.isEmpty()) {
                    NoMatches(query, R.string.quick_effects_no_matches, Modifier.fillMaxWidth().height(140.dp))
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxWidth().testTag("quick-effects-list").deskScrollbar(listState),
                        contentPadding = PaddingValues(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        itemsIndexed(results, key = { _, item -> item.key }) { index, entry ->
                            QuickEffectRow(
                                catalog = catalog,
                                entry = entry,
                                highlighted = index == activeIndex,
                                showRecentBadge = query.isBlank() && entry is QuickEntry.Visual && entry.recent,
                                onClick = { apply(entry) },
                            )
                        }
                    }
                }
            }

            Box(Modifier.fillMaxWidth().height(1.dp).background(Am.Line))

            Row(
                Modifier.fillMaxWidth()
                    .background(Am.PanelInset)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.quick_effects_hint),
                    Modifier.weight(1f),
                    color = Am.OnDarkDim,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                val keepShape = RoundedCornerShape(6.dp)
                Row(
                    Modifier.clip(keepShape)
                        .hoverFill(6.dp, Am.Field)
                        .handCursor()
                        .testTag("quick-effects-keep-open")
                        .clickable(role = Role.Checkbox) { keepOpen = !keepOpen; runCatching { searchFocus.requestFocus() } }
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val boxShape = RoundedCornerShape(4.dp)
                    Box(
                        Modifier.size(15.dp)
                            .clip(boxShape)
                            .background(if (keepOpen) Am.Accent else Color.Transparent)
                            .border(1.5.dp, if (keepOpen) Am.Accent else Am.OnDarkDim, boxShape),
                        Alignment.Center,
                    ) {
                        if (keepOpen) Icon(PanelIcons.Check, null, Modifier.size(11.dp), tint = Am.OnAccent)
                    }
                    Text(
                        stringResource(R.string.quick_effects_keep_open),
                        color = if (keepOpen) Am.OnDark else Am.OnDarkDim,
                        fontSize = 12.sp,
                        fontWeight = if (keepOpen) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickEffectRow(
    catalog: EffectCatalog,
    entry: QuickEntry,
    highlighted: Boolean,
    showRecentBadge: Boolean,
    onClick: () -> Unit,
) {
    val rowShape = RoundedCornerShape(8.dp)
    Row(
        Modifier.fillMaxWidth()
            .height(48.dp)
            .clip(rowShape)
            .alpha(if (entry.enabled) 1f else 0.4f)
            .background(if (highlighted) Am.Accent.copy(alpha = 0.18f) else Color.Transparent)
            .then(if (highlighted) Modifier.border(1.dp, Am.Accent.copy(alpha = 0.45f), rowShape) else Modifier)
            .hoverFill(8.dp, Am.Field)
            .handCursor()
            .semantics { selected = highlighted }
            .clickable(enabled = entry.enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val thumbMod = Modifier.size(34.dp).clip(RoundedCornerShape(6.dp))
        when (entry) {
            is QuickEntry.Visual -> Thumbnail(catalog, entry.effect.thumbnail, thumbMod)
            is QuickEntry.AudioEffect -> AudioBackdrop(thumbMod, entry.seed)
            is QuickEntry.VoiceEffect -> AudioBackdrop(thumbMod, entry.seed)
            is QuickEntry.AiTool -> AiBackdrop(thumbMod, entry.action)
        }
        Spacer(Modifier.width(12.dp))
        Row(
            Modifier.weight(1f).padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                entry.name,
                Modifier.weight(1f, fill = false),
                color = Am.OnDark,
                fontSize = 14.sp,
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry is QuickEntry.Visual && entry.favourite) {
                Icon(PanelIcons.StarFilled, null, Modifier.size(12.dp), tint = Am.Favorite)
            }
            if (entry is QuickEntry.Visual && entry.effect.isAdded) {
                AddedEffectBadge(Modifier.size(14.dp))
            }
        }
        if (showRecentBadge) {
            val recentShape = RoundedCornerShape(5.dp)
            Box(
                Modifier.clip(recentShape)
                    .background(Am.Accent.copy(alpha = 0.16f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.effectbrowser_recent),
                    color = Am.Accent,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(6.dp))
        }
        val catShape = RoundedCornerShape(6.dp)
        Box(
            Modifier.clip(catShape)
                .background(Am.PanelInset)
                .border(1.dp, Am.Line, catShape)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            Alignment.Center,
        ) {
            Text(
                entry.categoryLabel,
                color = Am.OnDarkDim,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
