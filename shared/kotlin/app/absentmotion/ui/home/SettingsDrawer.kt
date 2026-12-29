package app.absentmotion.ui.home

import app.absentmotion.media.MODEL_HIGH_DETAIL_BUDGET
import app.absentmotion.ui.AppDialog
import app.absentmotion.media.MODEL_TRIANGLE_BUDGET
import app.absentmotion.media.triangles
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import app.absentmotion.platform.readAtMost
import app.absentmotion.export.formatBytes
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.absentmotion.ui.editor.ChromeIcons
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.style.TextOverflow
import app.absentmotion.platform.Context
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.Toast
import app.absentmotion.platform.Uri
import app.absentmotion.platform.rememberDocumentPicker
import app.absentmotion.ui.theme.ThemeError
import app.absentmotion.ui.theme.Themes
import app.absentmotion.i18n.text
import app.absentmotion.i18n.txt
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.ai.CaptionModel
import app.absentmotion.media.ProxyRules
import app.absentmotion.media.VideoProxies
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import app.absentmotion.library.AppSettings
import app.absentmotion.library.PreviewQuality
import app.absentmotion.ui.theme.Accents
import app.absentmotion.ui.theme.Am
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import app.absentmotion.ui.editor.panels.ThinSwitch
import app.absentmotion.R
import app.absentmotion.i18n.currentLanguage
import app.absentmotion.ui.onboarding.LanguageDialog
import androidx.compose.ui.res.stringResource

internal val LocalSettingsBubble = androidx.compose.runtime.compositionLocalOf { false }
internal val PanelColor get() = Am.HomePanel
private val PanelShape = RoundedCornerShape(7.dp)
private val DividerColor get() = Am.HomeLine
private val ListLineColor get() = Am.NavyLine
private val ChosenRow get() = Am.NavyHi
internal val CardGap = 10.dp
private const val DESK = app.absentmotion.platform.PlatformFeatures.desktop

@Composable
fun SettingsDrawer(settings: AppSettings, drawer: androidx.compose.material3.DrawerState, onAdvanced: () -> Unit) {
    var open by remember { mutableStateOf<String?>(null) }
    ModalDrawerSheet(
        drawer, Modifier.width(DrawerWidth), drawerShape = RectangleShape, drawerContainerColor = Am.HomeDrawer,
        windowInsets = WindowInsets(0),
    ) {
        Column(Modifier.fillMaxSize().background(Am.Card).windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.captionBar)).navigationBarsPadding()) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                DrawerTitle()
                var last: String? = null
                for (id in settings.quickSettings) {
                    if (quickGap(last, id)) Spacer(Modifier.height(CardGap))
                    last = id
                    androidx.compose.runtime.key(id) { QuickItem(id, settings, onAdvanced) { open = it } }
                }
            }
            DrawerCog(onAdvanced)
        }
    }
    when (open) {
        "language" -> LanguageDialog { open = null }
        "help" -> HelpScreen { open = null }
        "shortcuts" -> HelpScreen("keyboard-shortcuts.html") { open = null }
        "about" -> AboutScreen(settings) { open = null }
        "crash" -> CrashLogsScreen { open = null }
        "whatsNew" -> CurrentWhatsNew(settings) { open = null }
    }
}

internal val DrawerWidth = 280.dp

internal fun quickGap(last: String?, id: String): Boolean = last != null && id != "discord" && last != "discord"

@Composable
internal fun DrawerTitle() = Text(
    stringResource(R.string.settings), Modifier.fillMaxWidth().heightIn(min = 50.dp).wrapContentHeight(Alignment.CenterVertically).padding(start = 11.dp),
    color = Am.HomeInk, fontSize = 18.sp, fontWeight = FontWeight.Bold,
)

@Composable
internal fun DrawerCog(onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(50)).background(PanelColor).deskPress(28.dp)
                .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(ChromeIcons.Gear, stringResource(R.string.camera_open_settings), Modifier.size(26.dp), tint = Am.HomeInk) }
    }
}

@Composable
internal fun QuickItem(id: String, settings: AppSettings, onAdvanced: () -> Unit, onOpen: (String) -> Unit) {
    when (id) {
        "app" -> AppCard(settings) { onOpen("whatsNew") }
        "advanced" -> LinkRow(stringResource(R.string.settings_advanced_open), onClick = onAdvanced)
        "language" -> LinkRow(stringResource(R.string.settings_language), currentLanguage(LocalContext.current).nativeName) { onOpen(id) }
        "help" -> Column(verticalArrangement = Arrangement.spacedBy(CardGap)) {
            LinkRow(stringResource(R.string.settings_help)) { onOpen(id) }
            if (app.absentmotion.ui.adaptive.DeskLayout.keyboard) LinkRow(stringResource(R.string.desk_shortcuts)) { onOpen("shortcuts") }
        }
        "tutorial" -> app.absentmotion.ui.tutorial.TutorialRows(settings)
        "about" -> LinkRow(stringResource(R.string.settings_about)) { onOpen(id) }
        "report" -> {
            val links = LocalUriHandler.current
            val found = rememberReportLinks()
            Row(Modifier.padding(horizontal = 6.dp).fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(stringResource(R.string.settings_report_issue), PanelColor, Am.HomeInk, Modifier.weight(1f).fillMaxHeight(), pad = 8.dp) { runCatching { links.openUri(found.form) } }
                Pill(stringResource(R.string.settings_suggest_feature), PanelColor, Am.HomeInk, Modifier.weight(1f).fillMaxHeight(), pad = 8.dp) { runCatching { links.openUri(found.feature) } }
            }
        }
        "discord" -> {
            val links = LocalUriHandler.current
            val found = rememberReportLinks()
            Text(
                stringResource(R.string.join_discord),
                Modifier.padding(horizontal = 6.dp).clickable { runCatching { links.openUri(found.discord) } }.padding(horizontal = 15.dp, vertical = 10.dp),
                color = Am.HomeInk, fontSize = 13.sp, textDecoration = TextDecoration.Underline,
            )
        }
        "crash" -> LinkRow(stringResource(R.string.crash_logs)) { onOpen(id) }
        "theme" -> QuickCard { ThemeRow(settings) }
        "accent" -> QuickCard { AccentRow(settings) }
        "font" -> QuickCard { FontRow(settings) }
        "duration" -> QuickCard { DurationRow(settings) }
        "vibration" -> QuickCard { SwitchRow(stringResource(R.string.settings_vibration), settings.vibration, enabled = true) { settings.vibration = it } }
        "transition" -> QuickCard { SwitchRow(stringResource(R.string.settings_transition_in_preview), settings.transitionInPreview, enabled = true) { settings.transitionInPreview = it } }
    }
}

internal val QuickDefault = listOf("app", "advanced", "theme", "language", "help", "tutorial", "about", "report", "discord", "crash")
internal val QuickAll = QuickDefault + listOf("accent", "font", "duration", "vibration", "transition")

internal fun quickSettings(saved: List<String>?): List<String> = saved?.let { (listOf("app") + it.map(String::trim)).filter { id -> id in QuickAll }.distinct() } ?: QuickDefault

@Composable
internal fun quickLabel(id: String): String = when (id) {
    "app" -> stringResource(R.string.desk_updates)
    "advanced" -> stringResource(R.string.settings_advanced_open)
    "theme" -> stringResource(R.string.theme_select)
    "language" -> stringResource(R.string.settings_language)
    "help" -> stringResource(R.string.settings_help)
    "tutorial" -> stringResource(R.string.tutorials_title)
    "about" -> stringResource(R.string.settings_about)
    "report" -> stringResource(R.string.settings_report_issue) + " · " + stringResource(R.string.settings_suggest_feature)
    "discord" -> stringResource(R.string.join_discord)
    "crash" -> stringResource(R.string.crash_logs)
    "accent" -> stringResource(R.string.settings_theme_color)
    "font" -> stringResource(R.string.settings_app_font)
    "duration" -> stringResource(R.string.new_layer_length)
    "vibration" -> stringResource(R.string.settings_vibration)
    else -> stringResource(R.string.settings_transition_in_preview)
}

@Composable
private fun QuickCard(content: @Composable () -> Unit) {
    Box(Modifier.padding(horizontal = 6.dp).fillMaxWidth().clip(PanelShape).background(PanelColor)) { content() }
}

@Composable
private fun AppCard(settings: AppSettings, onWhatsNew: () -> Unit) {
    val context = LocalContext.current
    val version = app.absentmotion.platform.appVersion().trim()
    val notes = remember { WhatsNewNotes.currentName(context) != null }
    Column(Modifier.padding(horizontal = 6.dp).fillMaxWidth().clip(PanelShape).background(PanelColor).padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column(Modifier.widthIn(max = 140.dp).padding(end = 8.dp)) {
                Text("Open Motion", color = Am.HomeInk, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(8.sp, 15.sp))
                if (version.isNotEmpty()) Text(stringResource(R.string.about_version, version.keptLeftToRight()), color = Am.HomeMid, fontSize = 12.sp, maxLines = 1, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(7.sp, 12.sp))
            }
            Pill(stringResource(R.string.update_check_now), Am.Navy, Am.OnNavy, Modifier.weight(1f, fill = false), pad = 12.dp, busy = Updates.checking) { Updates.check(context, settings, manual = true) }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (notes) Pill(stringResource(R.string.settings_whats_new), Am.Card, Am.HomeInk, onClick = onWhatsNew)
            val on = settings.autoUpdateCheck
            Pill(
                stringResource(if (on) R.string.settings_auto_check_on else R.string.settings_auto_check_off), Am.Card, Am.HomeInk,
                Modifier.toggleable(value = on, role = androidx.compose.ui.semantics.Role.Switch) { settings.chooseUpdates(it) },
            )
        }
    }
}

@Composable
private fun Pill(label: String, fill: Color, ink: Color, modifier: Modifier = Modifier, pad: androidx.compose.ui.unit.Dp = 14.dp, busy: Boolean = false, onClick: (() -> Unit)? = null) {
    Box(
        Modifier.heightIn(min = 38.dp).clip(RoundedCornerShape(19.dp)).background(fill).then(modifier)
            .then(if (onClick != null) Modifier.deskPress(19.dp).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = pad, vertical = 6.dp),
        Alignment.Center,
    ) {
        Text(label, Modifier.alpha(if (busy) 0f else 1f), color = ink, fontSize = 13.sp, lineHeight = 16.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (busy) CircularProgressIndicator(Modifier.size(16.dp), color = ink, strokeWidth = 2.dp)
    }
}

@Composable
internal fun EditorSettings(settings: AppSettings) {
    CustomizationRows(settings)
    EditorRows(settings)
}

@Composable
internal fun CustomizationRows(settings: AppSettings) {
    CustomizationAppearanceRows(settings)
    Divider(16.dp)
    CustomizationBehaviorRows(settings)
}

@Composable
internal fun CustomizationAppearanceRows(settings: AppSettings) {
    ThemeRow(settings)
    if (DESK) {
        Divider(16.dp)
        HomePictureRows(settings)
    }
    Divider(16.dp)
    AccentRow(settings)
    Divider(16.dp)
    FontRow(settings)
}

@Composable
internal fun CustomizationBehaviorRows(settings: AppSettings) {
    SwitchRow(stringResource(R.string.settings_scrim_closes), settings.scrimCloses, enabled = true) { settings.scrimCloses = it }
    if (!DESK && !app.absentmotion.ui.editor.LocalTablet.current) {
        Divider(16.dp)
        SwitchRow(stringResource(R.string.settings_allow_landscape), settings.allowLandscape, enabled = true) { settings.allowLandscape = it }
    }
    if (!DESK && (app.absentmotion.ui.adaptive.DeskLayout.detected || !settings.computerLayout)) {
        Divider(16.dp)
        SwitchRow(stringResource(R.string.settings_computer_layout), settings.computerLayout, enabled = true) { settings.computerLayout = it }
    }
    if (!app.absentmotion.ui.adaptive.deskLayout) {
        Divider(16.dp)
        var quick by remember { mutableStateOf(false) }
        ActionRow(stringResource(R.string.settings_quick_customize)) { quick = true }
        if (quick) CustomizeQuickSheet(settings) { quick = false }
    }
    Divider(16.dp)
    var tools by remember { mutableStateOf(false) }
    ActionRow(stringResource(R.string.tools_customize)) { tools = true }
    if (tools) CustomizeToolsSheet(settings) { tools = false }
    if (!DESK && (app.absentmotion.ui.editor.LocalTablet.current || settings.computerLayoutAlways)) {
        Divider(16.dp)
        SwitchRow(stringResource(R.string.settings_computer_always), settings.computerLayoutAlways, enabled = true) { settings.computerLayoutAlways = it }
    }
    if (!DESK) {
        Divider(16.dp)
        ExportCustomizeRow(settings)
        Divider(16.dp)
        HomePictureRows(settings)
    }
}

@Composable
internal fun ExportCustomizeRow(settings: AppSettings) {
    var export by remember { mutableStateOf(false) }
    ActionRow(stringResource(R.string.export_customize)) { export = true }
    if (export) CustomizeExportSheet(settings) { export = false }
}

@Composable
internal fun EditorRows(settings: AppSettings) {
    EditorBehaviorRows(settings)
    Divider(10.dp)
    EditorEmojiRow(settings)
}

@Composable
internal fun EditorBehaviorRows(settings: AppSettings) {
    DurationRow(settings)
    Divider(16.dp)
    SwitchRow(stringResource(R.string.settings_timeline_snap), settings.timelineSnap, enabled = true) { settings.timelineSnap = it }
    Divider(16.dp)
    SwitchRow(stringResource(R.string.settings_legacy_rotation_dial), settings.legacyRotationDial, enabled = true) { settings.legacyRotationDial = it }
    if (!DESK) {
        Divider(16.dp)
        SwitchRow(stringResource(R.string.settings_vibration), settings.vibration, enabled = true) { settings.vibration = it }
    }
    if (!DESK) {
        Divider(16.dp)
        SwitchRow(stringResource(R.string.settings_scrub_snap), settings.scrubSnap, enabled = true) { settings.scrubSnap = it }
    }
    Divider(16.dp)
    SwitchRow(stringResource(R.string.settings_transition_in_preview), settings.transitionInPreview, enabled = true) { settings.transitionInPreview = it }
    Divider(16.dp)
    SwitchRow(stringResource(R.string.settings_packs_in_categories), settings.packsInCategories, enabled = true) { settings.packsInCategories = it }
    if (DESK && app.absentmotion.platform.PlatformFeatures.dragPastEdge) {
        Divider(16.dp)
        SwitchRow(stringResource(R.string.settings_drag_past_edge), settings.dragPastEdge, enabled = true) { settings.dragPastEdge = it }
    }
    if (DESK) {
        Divider(16.dp)
        SwitchRow(stringResource(R.string.settings_discord_status), settings.discordStatus, enabled = true) { settings.discordStatus = it }
    }
}

@Composable
internal fun EditorNewRows(settings: AppSettings) {
    SwitchRow(stringResource(R.string.settings_length_in_frames), settings.lengthInFrames, enabled = true) { settings.lengthInFrames = it }
    Divider(16.dp)
    SwitchRow(stringResource(R.string.settings_audio_names), settings.audioClipNames, enabled = true) { settings.audioClipNames = it }
}

@Composable
internal fun EditorEmojiRow(settings: AppSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    val picker = rememberDocumentPicker { uri ->
        if (uri == null || importing) return@rememberDocumentPicker
        importing = true
        scope.launch {
            try {
                when (val result = withContext(Dispatchers.IO) { settings.importCustomEmoji(uri) }) {
                    is AppSettings.CustomEmojiImport.Saved -> settings.setCustomEmoji(result.fileName, result.displayName)
                    is AppSettings.CustomEmojiImport.Failed -> {
                        if (settings.validCustomEmojiFile() == null) settings.fallbackCustomEmoji()
                        val message = if (result.problem == app.absentmotion.fonts.FontProblem.TooLarge) {
                            R.string.settings_emoji_too_large
                        } else {
                            R.string.settings_emoji_invalid
                        }
                        Toast.makeText(context, context.getString(message), Toast.LENGTH_LONG).show()
                    }
                }
            } finally {
                importing = false
            }
        }
    }
    LaunchedEffect(settings.emojiStyle, settings.customEmojiFileName) {
        if (settings.emojiStyle == app.absentmotion.fonts.EmojiStyle.Custom && settings.validCustomEmojiFile() == null) {
            val message = if (settings.customEmojiExists()) R.string.settings_emoji_invalid else R.string.settings_emoji_missing
            settings.fallbackCustomEmoji()
            Toast.makeText(context, context.getString(message), Toast.LENGTH_LONG).show()
        }
    }
    val shownName = settings.customEmojiName?.takeIf { settings.effectiveEmojiStyle == app.absentmotion.fonts.EmojiStyle.Custom }
    ChoicesBlock(
        R.string.settings_emoji,
        note = if (shownName != null) {
            {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        shownName,
                        Modifier.weight(1f),
                        color = Am.HomeMid,
                        fontSize = if (DESK) 13.sp else 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.settings_emoji_change),
                        Modifier.clip(RoundedCornerShape(6.dp)).deskPress(6.dp).clickable(enabled = !importing) { picker.launch() }.padding(horizontal = 8.dp, vertical = 4.dp),
                        color = Am.HomeAccent,
                        fontSize = if (DESK) 13.sp else 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        } else null,
    ) {
        Choices(
            listOf(R.string.settings_emoji_system, R.string.settings_emoji_android, R.string.settings_emoji_custom),
            settings.effectiveEmojiStyle.ordinal,
        ) { index ->
            if (importing) return@Choices
            when (app.absentmotion.fonts.EmojiStyle.entries[index]) {
                app.absentmotion.fonts.EmojiStyle.System -> settings.emojiStyle = app.absentmotion.fonts.EmojiStyle.System
                app.absentmotion.fonts.EmojiStyle.Android -> settings.emojiStyle = app.absentmotion.fonts.EmojiStyle.Android
                app.absentmotion.fonts.EmojiStyle.Custom -> {
                    if (settings.validCustomEmojiFile() != null) settings.emojiStyle = app.absentmotion.fonts.EmojiStyle.Custom
                    else picker.launch()
                }
            }
        }
    }
}

@Composable
internal fun PlaybackSettings(settings: AppSettings) {
    PreviewRows(settings)
    Divider(10.dp)
    PlaybackAdvancedRows(settings)
    PreviewCopyRows(settings)
}

@Composable
internal fun PreviewRows(settings: AppSettings) {
    if (DESK && settings.weakComputer) {
        SwitchRow(stringResource(R.string.settings_lighter_preview), settings.lighterPreview, enabled = true) { settings.lighterPreview = it }
        Divider(10.dp)
    }
    ChoicesBlock(R.string.preview_quality) {
        Choices(PreviewQuality.entries.map { it.label }, settings.previewQuality.ordinal) { settings.previewQuality = PreviewQuality.entries[it] }
    }
    Divider(10.dp)
    SwitchRow(stringResource(R.string.settings_background_preview), settings.backgroundPreview, enabled = true) { settings.backgroundPreview = it }
}

@Composable
internal fun PreviewCopyRows(settings: AppSettings) {
    SwitchRow(stringResource(R.string.settings_auto_proxies), settings.previewCopies, enabled = true) { settings.previewCopies = it }
    Divider(16.dp)
    ChoicesBlock(R.string.settings_proxy_size) {
        Choices(listOf(R.string.settings_proxy_360, R.string.settings_proxy_540, R.string.settings_proxy_720), ProxyRules.SHORT_SIDES.indexOf(settings.proxySize)) {
            settings.proxySize = ProxyRules.SHORT_SIDES[it]
        }
    }
    Divider(16.dp)
    ChoicesBlock(R.string.settings_proxy_limit) {
        Choices(listOf(R.string.settings_proxy_1gb, R.string.settings_proxy_2gb, R.string.settings_proxy_5gb, R.string.settings_proxy_10gb, R.string.settings_proxy_20gb),
            VideoProxies.LIMITS_GB.indexOf(settings.proxyLimitGb)) { settings.proxyLimitGb = VideoProxies.LIMITS_GB[it] }
    }
    Divider(16.dp)
    PreviewCopiesRow()
}

@Composable
internal fun PlaybackAdvancedRows(settings: AppSettings) {
    SwitchRow(stringResource(R.string.settings_model_detail), settings.highDetailModels, enabled = true) { settings.highDetailModels = it }
    Text(stringResource(R.string.settings_model_detail_note, triangles(MODEL_HIGH_DETAIL_BUDGET), triangles(MODEL_TRIANGLE_BUDGET)), Modifier.padding(horizontal = 10.dp),
        color = Am.HomeMid, fontSize = 12.sp, lineHeight = 16.sp)
    Divider(10.dp)
    if (app.absentmotion.platform.PlatformFeatures.graphicsChoice) {
        val now = stringResource(R.string.settings_graphics_note, if (app.absentmotion.Tier.openGl) "OpenGL" else "Vulkan")
        ChoicesBlock(R.string.settings_graphics, note = {
            Text(if (settings.openGl) now else now + " " + stringResource(R.string.settings_graphics_hint), Modifier.padding(horizontal = 10.dp),
                color = Am.HomeMid, fontSize = 12.sp, lineHeight = 16.sp)
        }) {
            Choices(listOf(R.string.settings_graphics_auto, R.string.settings_graphics_opengl), if (settings.openGl) 1 else 0) { settings.openGl = it == 1 }
        }
        Divider(10.dp)
    }
    if (!DESK && app.absentmotion.platform.PlatformFeatures.ffamp) {
        val reading = stringResource(if (app.absentmotion.media.MediaReader.ffamp(LocalContext.current)) R.string.settings_media_ffamp else R.string.settings_media_standard)
        ChoicesBlock(R.string.settings_media, note = {
            Text(stringResource(R.string.settings_graphics_note, reading) + " " + stringResource(R.string.settings_media_hint), Modifier.padding(horizontal = 10.dp),
                color = Am.HomeMid, fontSize = 12.sp, lineHeight = 16.sp)
        }) {
            Choices(listOf(R.string.settings_media_standard, R.string.settings_media_ffamp), if (settings.ffamp) 1 else 0) { settings.ffamp = it == 1 }
        }
        Divider(10.dp)
    }
    ChoicesBlock(R.string.playback_resampling) {
        Choices(listOf(R.string.settings_level_low, R.string.settings_level_high, R.string.settings_level_ultra), settings.audioResampling) { settings.audioResampling = it }
    }
    Divider(10.dp)
}

@Composable
internal fun ProjectsSettings(settings: AppSettings, onDemoMode: (Boolean) -> Unit) {
    if (!DESK) SwitchRow(stringResource(R.string.settings_open_xml), settings.xmlUpload, enabled = true) { settings.xmlUpload = it }
    SwitchRow(stringResource(R.string.settings_keep_media_copies), settings.keepMediaCopies, enabled = true) { settings.keepMediaCopies = it }
    if (app.absentmotion.platform.PlatformFeatures.exportFolders) ExportFolderRows(settings)
    DemoModeRow(settings, onDemoMode)
    if (!DESK) SwitchRow(stringResource(R.string.settings_ask_mobile_data), settings.askMobileData, enabled = true) { settings.askMobileData = it }
    AiRows()
    AiGpuRow()
    ProjectNewRows(settings)
}

@Composable
internal fun ProjectFileRows(settings: AppSettings) {
    if (!DESK) {
        val context = LocalContext.current
        SwitchRow(stringResource(R.string.settings_open_xml), settings.xmlUpload, enabled = true) { settings.xmlUpload = it }
        Divider(16.dp)
        LinkRow(stringResource(R.string.settings_open_links_default)) {
            val pkg = android.net.Uri.fromParts("package", context.packageName, null)
            runCatching {
                context.startActivity(android.content.Intent("android.settings.APP_OPEN_BY_DEFAULT_SETTINGS", pkg))
            }.onFailure {
                runCatching { context.startActivity(android.content.Intent("android.settings.APPLICATION_DETAILS_SETTINGS", pkg)) }
            }
        }
        Divider(16.dp)
    }
    SwitchRow(stringResource(R.string.settings_keep_media_copies), settings.keepMediaCopies, enabled = true) { settings.keepMediaCopies = it }
}

@Composable
internal fun ProjectNewRows(settings: AppSettings) {
    SwitchRow(stringResource(R.string.settings_mute_videos_on_add), settings.muteVideosOnAdd, enabled = true) { settings.muteVideosOnAdd = it }
    if (app.absentmotion.platform.PlatformFeatures.deviceSend) {
        Divider(16.dp)
        app.absentmotion.ui.editor.LiveLinkRow(settings)
    }
}

@Composable
internal fun MobileDataRow(settings: AppSettings) {
    if (!DESK) SwitchRow(stringResource(R.string.settings_ask_mobile_data), settings.askMobileData, enabled = true) { settings.askMobileData = it }
}

@Composable
internal fun DemoModeRow(settings: AppSettings, onDemoMode: (Boolean) -> Unit) {
    if (settings.demoModeShown) SwitchRow(stringResource(R.string.settings_demo_mode), settings.demoMode, enabled = true) { settings.demoMode = it; onDemoMode(it) }
}

@Composable
internal fun AiRows() {
    CaptionModelRow()
    CutoutRows()
    AiModelRows()
    DownloaderRow()
}

@Composable
private fun ChoicesBlock(@StringRes label: Int, note: (@Composable () -> Unit)? = null, choices: @Composable () -> Unit) {
    if (DESK) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 560.dp) Column(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 8.dp)) {
                Text(stringResource(label), Modifier.padding(start = 10.dp, bottom = 8.dp), color = Am.HomeInk, fontSize = 14.sp, lineHeight = 18.sp)
                choices()
            } else Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(label), Modifier.weight(1f).padding(start = 10.dp), color = Am.HomeInk, fontSize = 14.sp, lineHeight = 18.sp)
                Box(Modifier.width(320.dp)) { choices() }
            }
        }
        if (note != null) Box(Modifier.padding(start = 5.dp, end = 5.dp, bottom = 8.dp)) { note() }
        return
    }
    Spacer(Modifier.height(10.dp))
    Text(stringResource(label), Modifier.padding(start = 10.dp), color = Am.HomeMid, fontSize = 13.sp, lineHeight = 18.sp)
    Spacer(Modifier.height(10.dp))
    choices()
    if (note != null) {
        Spacer(Modifier.height(8.dp))
        note()
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun PreviewCopiesRow() {
    val context = LocalContext.current
    val made by VideoProxies.revision.collectAsState()
    var bytes by remember { mutableLongStateOf(0L) }
    LaunchedEffect(made) { bytes = withContext(Dispatchers.IO) { VideoProxies.bytes(context) } }
    var ask by remember { mutableStateOf(false) }
    ActionRow(stringResource(R.string.settings_delete_proxies), formatBytes(bytes), chevron = false) { ask = true }
    if (ask) AppDialog(
        onDismissRequest = { ask = false },
        title = { Text(stringResource(R.string.settings_delete_proxies_title), color = Am.Navy) },
        confirmButton = { DialogPill(stringResource(R.string.delete)) { ask = false; VideoProxies.clear(context) } },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false) { ask = false } },
        containerColor = Am.Card,
    )
}

@Composable
private fun CaptionModelRow() {
    val context = LocalContext.current
    var bytes by remember { mutableLongStateOf(CaptionModel.storedBytes(context)) }
    val downloaded = bytes > 0L
    if (!downloaded) return
    var ask by remember { mutableStateOf(false) }
    ActionRow(stringResource(R.string.remove_caption_model), formatBytes(bytes), chevron = false) { ask = true }
    if (ask) AppDialog(
        onDismissRequest = { ask = false },
        title = { Text(stringResource(R.string.settings_delete_model_title, stringResource(R.string.caption_model)), color = Am.Navy) },
        text = { Text(stringResource(R.string.settings_delete_model_text), color = Am.Navy) },
        confirmButton = { DialogPill(stringResource(R.string.delete)) { ask = false; CaptionModel.remove(context); bytes = CaptionModel.storedBytes(context) } },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false) { ask = false } },
        containerColor = Am.Card,
    )
}

@Composable
private fun FolderRows(settings: AppSettings, @StringRes title: Int, @StringRes reset: Int, @StringRes lost: Int, folder: String?, fallback: String, onFolder: (String?) -> Unit) {
    val context = LocalContext.current
    val pick = rememberFolderChoice(settings, folder, stringResource(title), onFolder)
    val view = folderView(folder)
    ActionRow(stringResource(title), if (folder == null) fallback else view?.label.orEmpty(), chevron = true) { pick() }
    if (view?.reachable == false) Text(stringResource(lost, fallback), Modifier.padding(start = 15.dp, end = 15.dp, bottom = 6.dp), color = Am.HomeAccent, fontSize = 12.sp, lineHeight = 16.sp)
    if (folder != null) ActionRow(stringResource(reset), "", chevron = false) {
        onFolder(null)
        settings.release(context, folder)
    }
}

@Composable
internal fun ExportFolderRows(settings: AppSettings) {
    FolderRows(settings, R.string.settings_bundles_folder, R.string.settings_bundles_default, R.string.bundle_folder_lost, settings.bundlesFolder, defaultBundles()) { settings.bundlesFolder = it }
    Divider(16.dp)
    FolderRows(settings, R.string.settings_video_folder, R.string.settings_folder_default, R.string.export_folder_lost, settings.videoFolder, defaultFolder("Movies")) { settings.videoFolder = it }
    Divider(16.dp)
    FolderRows(settings, R.string.settings_sound_folder, R.string.settings_folder_default, R.string.export_folder_lost, settings.soundFolder, defaultFolder("Music")) { settings.soundFolder = it }
}

@Composable
private fun defaultFolder(root: String): String {
    val context = LocalContext.current
    return remember(root) { app.absentmotion.export.MediaStoreExport(context).location("$root/${app.absentmotion.export.AppFolder}") }
}

@Composable
internal fun defaultBundles(): String = defaultFolder("Documents")

internal fun AppSettings.release(context: Context, folder: String) {
    if (folder !in listOf(bundlesFolder, videoFolder, soundFolder)) app.absentmotion.platform.forgetFolder(context, folder)
}

@Composable
private fun rememberFolderChoice(settings: AppSettings, folder: String?, title: String, onFolder: (String?) -> Unit): () -> Unit {
    val context = LocalContext.current
    return app.absentmotion.platform.rememberFolderPicker(folder, title) { picked ->
        onFolder(picked)
        folder?.takeIf { it != picked }?.let { settings.release(context, it) }
    }
}

internal class FolderView(val label: String, val reachable: Boolean)

@Composable
internal fun folderView(folder: String?): FolderView? {
    val context = LocalContext.current
    var tick by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { tick++ }
    var view by remember(folder) { mutableStateOf<FolderView?>(null) }
    androidx.compose.runtime.LaunchedEffect(folder, tick) {
        view = folder?.let {
            withContext(Dispatchers.IO) { FolderView(app.absentmotion.platform.folderLabel(context, it), app.absentmotion.platform.folderReachable(context, it)) }
        }
    }
    return view
}

@Composable
internal fun rememberBundleFolderPicker(settings: AppSettings): () -> Unit =
    rememberFolderChoice(settings, settings.bundlesFolder, stringResource(R.string.settings_bundles_folder)) { settings.bundlesFolder = it }

@Composable
private fun DownloaderRow() {
    val context = LocalContext.current
    var present by remember { mutableStateOf(app.absentmotion.platform.videoDownloader().installed(context)) }
    var bytes by remember { mutableLongStateOf(-1L) }
    androidx.compose.runtime.LaunchedEffect(present) { if (present) bytes = withContext(Dispatchers.IO) { app.absentmotion.platform.videoDownloader().storedBytes(context) } }
    if (!present) return
    var ask by remember { mutableStateOf(false) }
    val name = stringResource(R.string.downloader_engine_name)
    ActionRow(stringResource(R.string.ai_delete_model, name), if (bytes > 0L) formatBytes(bytes) else "", chevron = false) { ask = true }
    if (ask) AppDialog(
        onDismissRequest = { ask = false },
        title = { Text(stringResource(R.string.settings_delete_model_title, name), color = Am.Navy) },
        text = { Text(stringResource(R.string.settings_delete_model_text), color = Am.Navy) },
        confirmButton = {
            DialogPill(stringResource(R.string.delete)) {
                ask = false
                app.absentmotion.platform.videoDownloader().remove(context)
                present = false
            }
        },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false) { ask = false } },
        containerColor = Am.Card,
    )
}

@Composable
private fun AiModelRows() {
    val context = LocalContext.current
    fun deletable() = app.absentmotion.ai.AiModel.downloaded(context).filter { it != app.absentmotion.ai.AiModel.CutoutSmall && (it != app.absentmotion.ai.AiModel.Cutout || !app.absentmotion.ai.BestCutout.kept) }
    var models by remember { mutableStateOf(deletable()) }
    var sizes by remember { mutableStateOf(emptyMap<app.absentmotion.ai.AiModel, Long>()) }
    var askFor by remember { mutableStateOf<app.absentmotion.ai.AiModel?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(models) { sizes = withContext(Dispatchers.IO) { models.associateWith { it.onDisk(context) } } }
    for (model in models) {
        ActionRow(stringResource(R.string.ai_delete_model, stringResource(model.title)), sizes[model]?.let(::formatBytes).orEmpty(), chevron = false) {
            askFor = model
        }
    }
    askFor?.let { target ->
        AppDialog(
            onDismissRequest = { askFor = null },
            title = { Text(stringResource(R.string.settings_delete_model_title, stringResource(target.title)), color = Am.Navy) },
            text = { Text(stringResource(R.string.settings_delete_model_text), color = Am.Navy) },
            confirmButton = {
                DialogPill(stringResource(R.string.delete)) {
                    askFor = null
                    scope.launch {
                        withContext(Dispatchers.IO) { target.delete(context) }
                        models = deletable()
                    }
                }
            },
            dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false) { askFor = null } },
            containerColor = Am.Card,
        )
    }
}

@Composable
private fun CutoutRows() {
    if (!app.absentmotion.ai.BestCutout.kept) return
    val context = LocalContext.current
    val model = app.absentmotion.ai.AiModel.Cutout
    val choice = remember { app.absentmotion.ai.CutoutChoice.of(context) }
    var chosen by remember { mutableStateOf(choice.saved) }
    var bytes by remember { mutableLongStateOf(model.onDisk(context)) }
    val qualities = app.absentmotion.ai.CutoutQuality.entries
    Divider(10.dp)
    ChoicesBlock(R.string.settings_cutout_quality) {
        Column(Modifier.selectableGroup()) {
            for (quality in qualities) OptionRow(stringResource(quality.title), quality == chosen) { choice.choose(quality); chosen = quality }
        }
    }
    Divider(10.dp)
    var ask by remember { mutableStateOf(false) }
    if (bytes > 0L) ActionRow(stringResource(R.string.ai_delete_model, stringResource(model.title)), formatBytes(bytes), chevron = false) {
        ask = true
    }
    if (ask) AppDialog(
        onDismissRequest = { ask = false },
        title = { Text(stringResource(R.string.settings_delete_model_title, stringResource(model.title)), color = Am.Navy) },
        text = { Text(stringResource(R.string.settings_delete_model_text), color = Am.Navy) },
        confirmButton = {
            DialogPill(stringResource(R.string.delete)) {
                ask = false
                model.delete(context)
                bytes = model.onDisk(context)
                choice.choose(app.absentmotion.ai.CutoutQuality.Standard)
                chosen = app.absentmotion.ai.CutoutQuality.Standard
            }
        },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false) { ask = false } },
        containerColor = Am.Card,
    )
}

@Composable
internal fun AiGpuRow() {
    if (!app.absentmotion.Tier.has(app.absentmotion.Feature.AiSmooth) && !app.absentmotion.Tier.has(app.absentmotion.Feature.AiEnhance)) return
    val context = LocalContext.current
    var state by remember { mutableStateOf<Pair<Boolean, Boolean>?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        state = withContext(Dispatchers.Default) {
            if (app.absentmotion.ai.AiNative.gpu?.software == false) app.absentmotion.ai.AiDevice.gpuOn(context) to app.absentmotion.ai.AiDevice.gpuRisky(context) else null
        }
        loaded = true
    }
    val current = state
    if (current == null) {
        if (!loaded) Spacer(Modifier.height(44.dp))
        return
    }
    val (on, risky) = current
    fun choose(value: Boolean) {
        app.absentmotion.ai.AiDevice.setGpu(context, value)
        state = value to risky
    }
    SwitchRow(stringResource(R.string.settings_ai_gpu), on, enabled = true) { if (it && risky) ask = true else choose(it) }
    if (ask) AppDialog(
        onDismissRequest = { ask = false },
        title = { Text(stringResource(R.string.settings_ai_gpu), color = Am.Navy) },
        text = { Text(stringResource(R.string.ai_gpu_warning), color = Am.Navy) },
        confirmButton = { DialogPill(stringResource(R.string.audiofx_turn_on)) { ask = false; choose(true) } },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false) { ask = false } },
        containerColor = Am.Card,
    )
}

@Composable
internal fun Divider(inset: androidx.compose.ui.unit.Dp) {
    val bubble = LocalSettingsBubble.current
    Box(Modifier.padding(horizontal = if (bubble) 18.dp else inset).fillMaxWidth().height(1.dp).background(if (bubble) Am.HomeLine.copy(alpha = 0.65f) else DividerColor))
}

@Composable
internal fun UpdateSettings(settings: AppSettings) {
    val context = LocalContext.current
    SwitchRow(stringResource(R.string.update_check_on_open), settings.autoUpdateCheck, enabled = true) { settings.chooseUpdates(it) }
    Divider(10.dp)
    ActionRow(stringResource(R.string.update_check_now), busy = Updates.checking) { Updates.check(context, settings, manual = true) }
    val version = app.absentmotion.platform.appVersion().trim()
    if (version.isNotEmpty()) {
        val spoken = stringResource(R.string.about_version, version)
        Text(
            "V $version", Modifier.fillMaxWidth().padding(start = 15.dp, end = 15.dp, bottom = 8.dp).semantics { contentDescription = spoken },
            color = Am.HomeMid, fontSize = if (DESK) 13.sp else 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun LinkRow(label: String, value: String? = null, onClick: () -> Unit) {
    Box(Modifier.padding(horizontal = 6.dp).fillMaxWidth().clip(PanelShape).background(PanelColor)) {
        ActionRow(label, value, chevron = true, onClick = onClick)
    }
}

@Composable
private fun Modifier.beside(label: String, size: androidx.compose.ui.unit.TextUnit, weight: FontWeight, more: androidx.compose.ui.unit.Dp): Modifier {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer(1)
    val style = androidx.compose.material3.LocalTextStyle.current.merge(androidx.compose.ui.text.TextStyle(fontSize = size, fontWeight = weight))
    val word = remember(label, style, androidx.compose.ui.platform.LocalDensity.current) { kotlin.math.ceil(measurer.measure(label, style).multiParagraph.minIntrinsicWidth).toInt() }
    return layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = (constraints.maxWidth - word - more.roundToPx()).coerceAtLeast(constraints.maxWidth / 3)))
        layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
    }
}

@Composable
internal fun ActionRow(label: String, value: String? = null, chevron: Boolean = true, busy: Boolean = false, onClick: () -> Unit) {
    val bubble = LocalSettingsBubble.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (bubble) 52.dp else 44.dp).deskPress().clickable(onClick = onClick)
            .padding(start = if (bubble) 18.dp else 15.dp, end = if (chevron) 12.dp else if (bubble) 18.dp else 15.dp, top = if (bubble) 8.dp else 4.dp, bottom = if (bubble) 8.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val size = if (bubble || DESK) 15.sp else 13.sp
        val weight = if (bubble) FontWeight.Medium else FontWeight.Normal
        Text(label, Modifier.weight(1f), color = Am.HomeInk, fontSize = size, fontWeight = weight)
        if (value != null) Text(value, Modifier.beside(label, size, weight, if (busy || chevron) 24.dp else 0.dp), color = Am.HomeMid, fontSize = if (bubble || DESK) 14.sp else 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (busy) Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(16.dp), color = Am.HomeMid, strokeWidth = 2.dp)
        } else if (chevron) Icon(HomeIcons.ChevronRight, null, Modifier.size(22.dp), tint = Am.HomeMid)
    }
}

@Composable
internal fun SwitchRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val bubble = LocalSettingsBubble.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (bubble) 52.dp else 44.dp).alpha(if (enabled) 1f else 0.35f).deskPress()
            .toggleable(value = checked, enabled = enabled, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange)
            .padding(horizontal = if (bubble) 18.dp else 15.dp, vertical = if (bubble) 8.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), color = Am.HomeInk, fontSize = if (bubble) 15.sp else if (DESK) 14.sp else 12.sp, fontWeight = if (bubble) FontWeight.Medium else if (DESK) FontWeight.Normal else FontWeight.Bold)
        ThinSwitch(checked, Modifier.clearAndSetSemantics {}, enabled = enabled, offTrack = Am.SwitchOff, onTrack = Am.HomeAccent.copy(alpha = 0.5f), onThumb = Am.HomeAccent, onChange = onChange)
    }
}

@Composable
internal fun RefSwitch(checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) =
    ThinSwitch(checked, enabled = enabled, offTrack = Am.SwitchOff, onTrack = Am.HomeAccent.copy(alpha = 0.5f), onThumb = Am.HomeAccent, onChange = onChange)

@Composable
private fun DurationRow(settings: AppSettings) {
    var open by remember { mutableStateOf(false) }
    val bubble = LocalSettingsBubble.current
    val shape = RoundedCornerShape(10.dp)
    Row(Modifier.fillMaxWidth().heightIn(min = if (bubble) 52.dp else 44.dp).padding(horizontal = if (bubble) 18.dp else 15.dp, vertical = if (bubble) 8.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.new_layer_length), Modifier.weight(1f), color = Am.HomeInk, fontSize = if (bubble) 15.sp else if (DESK) 14.sp else 12.sp, fontWeight = if (bubble) FontWeight.Medium else if (DESK) FontWeight.Normal else FontWeight.Bold)
        Box(Modifier.size(90.dp, if (DESK) 34.dp else 37.dp)) {
            Row(
                Modifier.fillMaxSize().clip(shape).background(Am.Card).deskPress(10.dp).clickable { open = true }.padding(start = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${settings.defaultLayerDuration}s", Modifier.weight(1f), color = Am.Navy, fontSize = 16.sp)
                Icon(HomeIcons.ChevronDown, null, Modifier.size(24.dp), tint = Am.Navy)
            }
            RefMenu(open, { open = false }, Am.Navy, shape, Modifier.width(90.dp), maxHeight = 327.dp) {
                AppSettings.LAYER_DURATIONS.forEachIndexed { i, seconds ->
                    val chosen = seconds == settings.defaultLayerDuration
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 40.dp).background(if (chosen) ChosenRow else Color.Transparent)
                            .clickable { settings.defaultLayerDuration = seconds; open = false }.padding(start = 14.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text("${seconds}s", color = Am.OnNavy, fontSize = 16.sp)
                    }
                    if (i < AppSettings.LAYER_DURATIONS.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(ListLineColor))
                }
            }
        }
    }
}

@Composable
private fun ThemeRow(settings: AppSettings) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var making by remember { mutableStateOf(false) }
    var browsing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val picker = rememberDocumentPicker { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val text = withContext(Dispatchers.IO) { readThemeText(context, uri) }
                    settings.importTheme(text)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val message = (e as? ThemeError)?.text?.resolve(context) ?: context.getString(R.string.settings_theme_read_failed)
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    PickerRow(R.string.theme_select) { wide ->
        PickerBox(settings.themeLabel.text(), null, open, { open = true }, { open = false }, wide, 407.dp) {
            for ((id, label) in settings.menuThemes) ThemeItem(label.text(), id == settings.theme) { open = false; if (id != settings.theme) app.absentmotion.ui.theme.ThemeFade.change { settings.theme = id } }
            Box(Modifier.fillMaxWidth().height(1.dp).background(ListLineColor))
            ThemeItem(stringResource(R.string.settings_import_theme), false) { open = false; picker.launch() }
            ThemeItem(stringResource(R.string.theme_create), false) { open = false; making = true }
            ThemeItem(stringResource(R.string.home_more), false) { open = false; browsing = true }
        }
    }
    if (browsing) ThemesPage(settings, { picker.launch() }) { browsing = false }
    if (making) ThemeMaker(settings) { making = false }
}

@Composable
private fun HomePictureRows(settings: AppSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = app.absentmotion.platform.rememberMediaPicker(imageOnly = true) { uri ->
        if (uri != null) scope.launch {
            val name = withContext(Dispatchers.IO) { settings.copyHomePicture(uri) }
            if (name != null) settings.chooseHomePicture(name)
            else Toast.makeText(context, context.getString(R.string.settings_theme_read_failed), Toast.LENGTH_LONG).show()
        }
    }
    val chosen = settings.homePicture != null
    val picture = rememberHomePicture(settings)
    val shape = RoundedCornerShape(10.dp)
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 15.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        SettingLabel(R.string.settings_home_picture, Modifier.weight(1f))
        if (chosen) DeskButton(stringResource(R.string.added_effect_remove), { settings.chooseHomePicture(null) }, Modifier.padding(end = 8.dp), height = 34.dp)
        Box(
            Modifier.size(190.dp, if (chosen) 107.dp else 34.dp).clip(shape).background(Am.Card).border(1.dp, Am.HomeLine, shape).deskPress(10.dp)
                .clickable(role = androidx.compose.ui.semantics.Role.Button) { picker.launch() },
            Alignment.Center,
        ) {
            if (picture != null) androidx.compose.foundation.Image(picture, stringResource(R.string.settings_home_picture), Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            else if (!chosen) Text(stringResource(R.string.tools_convert_pick), color = Am.Navy, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (chosen) Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        SettingLabel(R.string.draw_opacity, Modifier.weight(1f))
        app.absentmotion.ui.editor.panels.ThinSlider(
            settings.homePictureOpacity / 100f, { settings.homePictureOpacity = kotlin.math.round(it * 100).toInt() }, Modifier.width(146.dp),
            active = Am.HomeAccent, inactive = Am.SwitchOff,
        )
        app.absentmotion.ui.editor.panels.TypedValue(app.absentmotion.editor.KeypadField(stringResource(R.string.draw_opacity), settings.homePictureOpacity.toFloat(), "%", 0f, 100f), Modifier.width(44.dp),
            onDone = { settings.homePictureOpacity = kotlin.math.round(it).toInt() }) {
            Text("${settings.homePictureOpacity}%", Modifier.fillMaxWidth(), color = Am.HomeMid, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1)
        }
    }
    if (chosen && !DESK) SwitchRow(stringResource(R.string.settings_timeline_picture), settings.timelinePicture, enabled = true) { settings.timelinePicture = it }
}

private val AccentNames = listOf(R.string.accent_blue, R.string.accent_green, R.string.accent_purple, R.string.accent_pink)

@Composable
private fun PickerBox(label: String, swatch: Color?, open: Boolean, onOpen: () -> Unit, onDismiss: () -> Unit, wide: Boolean = false, menuHeight: androidx.compose.ui.unit.Dp = 327.dp, items: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val height = if (DESK) 34.dp else 37.dp
    Box(if (wide) Modifier.fillMaxWidth().height(height) else Modifier.size(if (DESK) 190.dp else 150.dp, height)) {
        Row(
            Modifier.fillMaxSize().clip(shape).background(Am.Card).deskPress(10.dp).clickable(onClick = onOpen).padding(start = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (swatch != null) Box(Modifier.padding(end = 8.dp).size(16.dp).clip(RoundedCornerShape(50)).background(swatch))
            Text(label, Modifier.weight(1f), color = Am.Navy, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(HomeIcons.ChevronDown, null, Modifier.size(24.dp), tint = Am.Navy)
        }
        RefMenu(open, onDismiss, Am.Navy, shape, Modifier.width(210.dp), maxHeight = menuHeight, content = items)
    }
}

@Composable
private fun PickerRow(@StringRes label: Int, picker: @Composable (Boolean) -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 330.dp) Column(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SettingLabel(label, Modifier)
            picker(true)
        } else Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingLabel(label, Modifier.weight(1f))
            picker(false)
        }
    }
}

@Composable
private fun SettingLabel(@StringRes label: Int, modifier: Modifier) =
    Text(stringResource(label), modifier.padding(end = 8.dp), color = Am.HomeInk, fontSize = if (DESK) 14.sp else 12.sp, fontWeight = if (DESK) FontWeight.Normal else FontWeight.Bold,
        autoSize = app.absentmotion.ui.theme.WholeWords(9f, if (DESK) 14f else 12f))

@Composable
private fun AccentRow(settings: AppSettings) {
    var open by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val current = settings.accent
    val preset = Accents.Presets.indexOf(current)
    val ownColour = remember(settings.theme, settings.systemDark) { settings.themeAccent }
    val label = when {
        current == null -> stringResource(R.string.accent_default)
        preset >= 0 -> stringResource(AccentNames[preset])
        else -> stringResource(R.string.accent_custom)
    }
    fun choose(value: Int?) { open = false; if (value != settings.accent) app.absentmotion.ui.theme.ThemeFade.change { settings.accent = value } }
    PickerRow(R.string.settings_theme_color) { wide ->
        PickerBox(label, current?.let(::Color) ?: ownColour, open, { open = true }, { open = false }, wide) {
            ThemeItem(stringResource(R.string.accent_default), current == null, ownColour) { choose(null) }
            Accents.Presets.forEachIndexed { i, colour -> ThemeItem(stringResource(AccentNames[i]), current == colour, Color(colour)) { choose(colour) } }
            Box(Modifier.fillMaxWidth().height(1.dp).background(ListLineColor))
            ThemeItem(stringResource(R.string.accent_custom), current != null && preset < 0, current?.takeIf { preset < 0 }?.let(::Color)) { open = false; picking = true }
        }
    }
    if (picking) AccentPicker(settings, current ?: ownColour.toArgb()) { picking = false }
}

@Composable
private fun AccentPicker(settings: AppSettings, start: Int, onClose: () -> Unit) {
    var latest by remember { androidx.compose.runtime.mutableStateOf<Int?>(null) }
    val request = remember { app.absentmotion.editor.FullColor(start) { c, drag -> val v = c or 0xFF000000.toInt(); latest = v; if (drag) settings.showAccent(v) else settings.accent = v } }
    val keep = { latest?.let { settings.accent = it } }
    val close = { keep(); onClose() }
    androidx.compose.ui.window.Dialog(close, app.absentmotion.platform.sheetDialogProperties()) {
        app.absentmotion.ui.editor.PhoneScreen(onDismiss = close, title = stringResource(R.string.color), onConfirm = close) { app.absentmotion.ui.editor.panels.FullColorPicker(settings, request, close, { keep() }) }
    }
}

@Composable
private fun FontRow(settings: AppSettings) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val fonts = remember { app.absentmotion.ui.theme.UiFonts.bundled() + app.absentmotion.fonts.FontLibrary(context).importedFonts() }
    val current = settings.uiFont
    LaunchedEffect(fonts, current) { if (current != null && fonts.none { it.xml == current }) settings.uiFont = null }
    val label = current?.let { name -> fonts.firstOrNull { it.xml == name }?.let(::fontLabel) } ?: stringResource(R.string.ui_font_default)
    fun choose(value: String?) { open = false; settings.uiFont = value }
    PickerRow(R.string.settings_app_font) { wide ->
        PickerBox(label, null, open, { open = true }, { open = false }, wide) {
            ThemeItem(stringResource(R.string.ui_font_default), current == null) { choose(null) }
            Box(Modifier.fillMaxWidth().height(1.dp).background(ListLineColor))
            for (font in fonts) ThemeItem(fontLabel(font), font.xml == current) { choose(font.xml) }
        }
    }
}

internal fun fontLabel(font: app.absentmotion.fonts.FontName): String = if (font.source == "imported") font.label else font.family

@Composable
private fun ThemeItem(label: String, chosen: Boolean, swatch: Color?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp).background(if (chosen) ChosenRow else Color.Transparent).deskPress().clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.padding(end = 10.dp).size(18.dp).clip(RoundedCornerShape(50)).then(if (swatch != null) Modifier.background(swatch) else Modifier.border(1.dp, Am.OnNavy.copy(alpha = 0.5f), RoundedCornerShape(50))))
        Text(label, color = Am.OnNavy, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ThemeItem(label: String, chosen: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 40.dp).background(if (chosen) ChosenRow else Color.Transparent).deskPress().clickable(onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(label, color = Am.OnNavy, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

internal fun readThemeText(context: Context, uri: Uri): String {
    val stream: java.io.InputStream? = try { context.contentResolver.openInputStream(uri) } catch (e: Exception) { null }
    val bytes = stream?.use { it.readAtMost(Themes.MAX_BYTES + 1) } ?: throw ThemeError(txt(R.string.settings_theme_open_failed))
    if (bytes.size > Themes.MAX_BYTES) throw ThemeError(txt(R.string.settings_theme_not_theme_file))
    return String(bytes, Charsets.UTF_8)
}

@Composable
private fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).deskPress().selectable(selected, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null, colors = RadioButtonDefaults.colors(selectedColor = Am.HomeAccent, unselectedColor = Am.HomeMid))
        Text(label, Modifier.padding(start = 6.dp), color = Am.HomeInk, fontSize = if (DESK) 14.sp else 13.sp)
    }
}

@Composable
private fun Choices(labels: List<Int>, chosen: Int, onPick: (Int) -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Row(Modifier.padding(horizontal = 10.dp).fillMaxWidth().height(if (DESK) 34.dp else 38.dp).background(Am.Card, shape).padding(3.dp)) {
        for ((index, label) in labels.withIndex()) {
            val selected = index == chosen
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(shape).background(if (selected) Am.Navy else Color.Transparent).then(if (selected) Modifier else Modifier.deskPress(6.dp)).clickable { onPick(index) },
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(label).uppercase(androidx.compose.ui.platform.LocalConfiguration.current.locales[0]), Modifier.padding(horizontal = 2.dp), color = if (selected) Am.OnNavyAccent else Am.Navy,
                    fontWeight = FontWeight.Medium, maxLines = 1, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(9.sp, 14.sp))
            }
        }
    }
}
