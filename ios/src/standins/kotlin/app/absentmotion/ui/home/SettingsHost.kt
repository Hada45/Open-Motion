package app.absentmotion.ui.home

import app.absentmotion.export.DeviceCapabilities
import app.absentmotion.export.DeskEncoders
import app.absentmotion.media.VideoProxies
import app.absentmotion.ios.fromSwift
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.absentmotion.Feature
import app.absentmotion.R
import app.absentmotion.Tier
import app.absentmotion.ai.AiDevice
import app.absentmotion.ai.AiModel
import app.absentmotion.ai.AiNative
import app.absentmotion.ai.BestCutout
import app.absentmotion.ai.CaptionModel
import app.absentmotion.ai.CutoutChoice
import app.absentmotion.ai.CutoutQuality
import app.absentmotion.export.Codec
import app.absentmotion.export.formatBytes
import app.absentmotion.export.sizeLabel
import app.absentmotion.fonts.FontCatalog
import app.absentmotion.fonts.FontLibrary
import app.absentmotion.globalState
import app.absentmotion.i18n.AppLanguage
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.currentLanguage
import app.absentmotion.i18n.txt
import app.absentmotion.ios.IosAppState
import app.absentmotion.ios.IosHost
import app.absentmotion.ios.IosPick
import app.absentmotion.ios.Strings
import app.absentmotion.ios.screenScope
import app.absentmotion.library.AppSettings
import app.absentmotion.library.CrashEntry
import app.absentmotion.library.CrashLogs
import app.absentmotion.platform.Uri
import app.absentmotion.ui.onboarding.PhoneCheckResult
import app.absentmotion.ui.onboarding.PhoneSpeed
import app.absentmotion.ui.onboarding.runPhoneCheck
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Palette
import app.absentmotion.ui.theme.ThemeError
import app.absentmotion.ui.theme.ThemeFile
import app.absentmotion.ui.theme.Themes
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun say(text: String, long: Boolean = true) {
    val context = android.content.Desk.context
    android.widget.Toast.makeText(context, text, if (long) android.widget.Toast.LENGTH_LONG else android.widget.Toast.LENGTH_SHORT).show()
}

class FontChoice(val xml: String, val label: String)

class LanguageRow(val language: AppLanguage, val name: String, val local: String?)

class CrashRow(val entry: CrashEntry, val time: String, val sentence: String)

fun closedRow(entry: CrashEntry): CrashRow {
    val context = android.content.Desk.context
    val locale = android.content.res.Configuration().locales[0]
    return CrashRow(entry, versionLabel(entry.time, locale = locale).resolve(context), closedText(entry.time, locale = locale).resolve(context) + " " + context.getString(entry.reason.sentence))
}

@Throws(Exception::class)
suspend fun crashes(): List<CrashRow> = fromSwift(Dispatchers.IO) {
    val context = android.content.Desk.context
    val locale = android.content.res.Configuration().locales[0]
    CrashLogs.list(context).map { CrashRow(it, versionLabel(it.time, locale = locale).resolve(context), context.getString(it.reason.sentence)) }
}

@Throws(Exception::class)
suspend fun crashDetail(entry: CrashEntry): String = fromSwift(Dispatchers.IO) { CrashLogs.text(entry) }

@Throws(Exception::class)
suspend fun clearCrashes() = fromSwift(Dispatchers.IO) { CrashLogs.clear(android.content.Desk.context) }

class HelpTarget(val file: String, val root: String)

fun helpTarget(page: String): HelpTarget? {
    val clean = page.substringBefore('#').takeIf { !it.startsWith("/") && !it.contains("..") } ?: "index.html"
    val root = File(android.content.AssetManager.root(), "help")
    val language = Strings.loaded.tag
    val file = File(root, "$language/$clean").takeIf { language != "en" && it.isFile } ?: File(root, clean).takeIf { it.isFile } ?: return null
    return HelpTarget(file.path, root.path)
}

@Throws(Exception::class)
suspend fun licenceTexts(): List<LicencePart> = fromSwift(Dispatchers.IO) {
    runCatching { licenceParts(android.content.Desk.context.assets.open(LICENCES_ASSET).bufferedReader().use { it.readText() }) }.getOrDefault(emptyList())
}

fun compatibleAboutNote(): String? {
    if (!Tier.compatible) return null
    val left = Tier.leftOut.map { android.content.Desk.context.getString(it.label) }
    return if (left.isEmpty()) null else android.content.Desk.context.getString(R.string.about_compatible_note, left.joinToString(", "))
}

fun languageRows(): List<LanguageRow> {
    val context = android.content.Desk.context
    val ui = android.content.res.Configuration().locales[0]
    return AppLanguage.suggestedOrder(currentLanguage(context)).map { language ->
        val local = java.util.Locale.forLanguageTag(when (language.tag) { "zh-TW" -> "zh-Hant"; "zh-CN" -> "zh-Hans"; else -> language.tag }).getDisplayName(ui).replaceFirstChar { it.titlecase(ui) }
        LanguageRow(language, language.nativeName, local.takeIf { !it.equals(language.nativeName, ignoreCase = true) })
    }
}

fun scrubbed(text: String): String = scrubReport(text)

class SettingsHost(private val settings: AppSettings) {
    private val scope = screenScope()
    private val context = android.content.Desk.context

    private val cutoutChoice by lazy { CutoutChoice.of(context) }

    var importingEmoji by mutableStateOf(false)
        private set
    var captionBytes by mutableLongStateOf(CaptionModel.storedBytes(context))
        private set
    var models by mutableStateOf(deletableModels())
        private set
    var modelBytes by mutableStateOf(emptyMap<AiModel, Long>())
        private set
    var cutoutBytes by mutableLongStateOf(AiModel.Cutout.onDisk(context))
        private set
    var cutoutChosen by mutableStateOf(cutoutChoice.saved)
        private set
    var gpuLoaded by mutableStateOf(false)
        private set
    var gpuOn by mutableStateOf(false)
        private set
    var gpuRisky by mutableStateOf(false)
        private set
    var gpuKnown by mutableStateOf(false)
        private set

    var proxyBytes by mutableLongStateOf(0L)
        private set

    fun deleteProxies() = VideoProxies.clear(context)

    val cutoutKept: Boolean get() = BestCutout.kept
    val gpuAvailable: Boolean get() = Tier.has(Feature.AiSmooth) || Tier.has(Feature.AiEnhance)
    val cutoutQualities: List<CutoutQuality> get() = CutoutQuality.entries

    private fun deletableModels(): List<AiModel> =
        AiModel.downloaded(context).filter { it != AiModel.CutoutSmall && (it != AiModel.Cutout || !BestCutout.kept) }

    fun start() {
        scope.launch { modelBytes = withContext(Dispatchers.IO) { models.associateWith { it.onDisk(context) } } }
        scope.launch { VideoProxies.revision.collect { proxyBytes = withContext(Dispatchers.IO) { VideoProxies.bytes(context) } } }
        if (gpuAvailable) scope.launch {
            val state = withContext(Dispatchers.Default) {
                if (AiNative.gpu?.software == false) AiDevice.gpuOn(context) to AiDevice.gpuRisky(context) else null
            }
            if (state != null) { gpuOn = state.first; gpuRisky = state.second; gpuKnown = true }
            gpuLoaded = true
        }
    }

    fun stop() = scope.cancel()

    fun deleteCaption() {
        CaptionModel.remove(context)
        captionBytes = CaptionModel.storedBytes(context)
    }

    fun deleteModel(model: AiModel) {
        scope.launch {
            withContext(Dispatchers.IO) { model.delete(context) }
            models = deletableModels()
            modelBytes = withContext(Dispatchers.IO) { models.associateWith { it.onDisk(context) } }
        }
    }

    fun chooseCutout(quality: CutoutQuality) {
        cutoutChoice.choose(quality)
        cutoutChosen = quality
    }

    fun deleteCutout() {
        AiModel.Cutout.delete(context)
        cutoutBytes = AiModel.Cutout.onDisk(context)
        chooseCutout(CutoutQuality.Standard)
    }

    fun setGpu(on: Boolean) {
        AiDevice.setGpu(context, on)
        gpuOn = on
    }

    fun sizeText(bytes: Long): String = formatBytes(bytes)

    fun pickEmoji() = IosPick.files(listOf("*/*"), false) { uris -> uris.firstOrNull()?.let(::importEmoji) }

    private fun importEmoji(uri: Uri) {
        if (importingEmoji) return
        importingEmoji = true
        scope.launch {
            try {
                when (val result = withContext(Dispatchers.IO) { settings.importCustomEmoji(uri) }) {
                    is AppSettings.CustomEmojiImport.Saved -> settings.setCustomEmoji(result.fileName, result.displayName)
                    is AppSettings.CustomEmojiImport.Failed -> {
                        if (settings.validCustomEmojiFile() == null) settings.fallbackCustomEmoji()
                        say(context.getString(if (result.problem == app.absentmotion.fonts.FontProblem.TooLarge) R.string.settings_emoji_too_large else R.string.settings_emoji_invalid))
                    }
                }
            } finally {
                importingEmoji = false
            }
        }
    }

    fun chooseEmoji(index: Int) {
        if (importingEmoji) return
        when (app.absentmotion.fonts.EmojiStyle.entries[index]) {
            app.absentmotion.fonts.EmojiStyle.System -> settings.emojiStyle = app.absentmotion.fonts.EmojiStyle.System
            app.absentmotion.fonts.EmojiStyle.Android -> settings.emojiStyle = app.absentmotion.fonts.EmojiStyle.Android
            app.absentmotion.fonts.EmojiStyle.Custom -> if (settings.validCustomEmojiFile() != null) settings.emojiStyle = app.absentmotion.fonts.EmojiStyle.Custom else pickEmoji()
        }
    }

    fun checkEmoji() {
        if (settings.emojiStyle == app.absentmotion.fonts.EmojiStyle.Custom && settings.validCustomEmojiFile() == null) {
            val message = if (settings.customEmojiExists()) R.string.settings_emoji_invalid else R.string.settings_emoji_missing
            settings.fallbackCustomEmoji()
            say(context.getString(message))
        }
    }

    fun pickTheme() = IosPick.files(listOf("*/*"), false) { uris ->
        uris.firstOrNull()?.let { uri ->
            scope.launch {
                try {
                    val text = withContext(Dispatchers.IO) { readThemeText(context, uri) }
                    settings.importTheme(text)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    say((e as? ThemeError)?.text?.resolve(context) ?: context.getString(R.string.settings_theme_read_failed))
                }
            }
        }
    }

    fun pickHomePicture() = IosPick.media(2, 1) { uris ->
        uris.firstOrNull()?.let { uri ->
            scope.launch {
                val name = withContext(Dispatchers.IO) { settings.copyHomePicture(uri) }
                if (name != null) settings.chooseHomePicture(name) else say(context.getString(R.string.settings_theme_read_failed))
            }
        }
    }

    fun fonts(): List<FontChoice> = (FontCatalog.entries.filter { it.bundled && it.name.weight == 400 && !it.name.italic }.map { it.name }.distinctBy { it.family } + FontLibrary(context).importedFonts()).map { FontChoice(it.xml, fontLabel(it)) }
}

class ThemeDraft(private val settings: AppSettings) {
    private val context = android.content.Desk.context
    private val scope = screenScope()
    private val colors = mutableStateMapOf<String, Color>().apply { putAll(Themes.palette(context, settings.theme, settings.systemDark).toMap()) }
    private val own = Themes.custom(context, settings.theme)
    private var devices by mutableStateOf(own?.devices.orEmpty())
    private var kept = false
    val starts: List<Pair<String, UiText>> = settings.themes.filter { it.first != Themes.SYSTEM }
    var name by mutableStateOf(own?.name.orEmpty())

    fun rename(text: String) { name = text.take(40) }

    fun argb(key: String): Int = (colors[key] ?: Color.Black).toArgb()

    fun hex(key: String): String = colorText(colors[key] ?: Color.Black)

    fun set(key: String, argb: Int) {
        colors[key] = Color(argb)
        show()
    }

    private fun show() { Am.palette = Palette.from(colors) }

    private fun json() = themeJson(name, colors, devices - Themes.device)

    fun startFrom(id: String) {
        colors.putAll(Themes.palette(context, id).toMap())
        devices = emptyMap()
        show()
    }

    fun load() = IosPick.files(listOf("*/*"), false) { uris ->
        uris.firstOrNull()?.let { uri ->
            scope.launch {
                try {
                    val theme = ThemeFile.parse(withContext(Dispatchers.IO) { readThemeText(context, uri) })
                    colors.putAll(theme.paletteFor(Themes.device).toMap())
                    devices = theme.devices
                    theme.name?.let { name = it }
                    show()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    say((e as? ThemeError)?.text?.resolve(context) ?: context.getString(R.string.settings_theme_read_failed))
                }
            }
        }
    }

    fun export() {
        val file = File(context.cacheDir, "theme-export").apply { mkdirs() }.resolve(name.trim().ifEmpty { "theme" }.replace('/', '-') + ".json")
        if (runCatching { file.writeText(json()) }.isSuccess) IosHost.native?.share(listOf(file.path))
    }

    fun save(): Boolean {
        try {
            settings.saveTheme(json(), settings.theme.takeIf { own != null && own.name.orEmpty() == name.trim() })
        } catch (_: Exception) {
            say(context.getString(R.string.compress_save_failed, name.trim().ifEmpty { context.getString(R.string.theme_maker_title) }))
            return false
        }
        settings.accent = null
        kept = true
        return true
    }

    fun finish() {
        if (!kept) settings.restoreLook()
        scope.cancel()
    }
}

class BackupHost(private val onRestored: () -> Unit) {
    private val scope = screenScope()
    private val context = android.content.Desk.context
    var task by mutableStateOf<BackupTask?>(null)
        private set

    private fun run(title: UiText, finished: UiText, stoppedText: UiText, after: () -> Unit = {}, work: (BackupTask) -> List<UiText>) {
        if (task != null) return
        val started = BackupTask(title, finished)
        task = started
        scope.launch {
            started.result = withContext(Dispatchers.IO) { guardedBackup(stoppedText) { work(started) } }
            after()
        }
    }

    fun backUpNow() = run(txt(R.string.backup_backing_up_title), txt(R.string.backup_result_title), txt(R.string.backup_stopped)) { backUp(context, it) }

    fun restore() = IosPick.files(listOf("*/*"), false) { uris ->
        uris.firstOrNull()?.let { uri ->
            run(txt(R.string.backup_restoring_title), txt(R.string.backup_restore_result_title), txt(R.string.backup_restore_stopped), onRestored) { restoreBackup(context, uri, it) }
        }
    }

    fun upload(url: String, user: String, password: String) {
        val folder = url.trim()
        if (folder.isBlank()) return
        run(txt(R.string.backup_backing_up_title), txt(R.string.backup_webdav_done, folder), txt(R.string.backup_stopped)) { current -> webDavBackup(context, folder, user, password, current) }
    }

    fun stopTask() { task?.stopped = true }

    fun dismiss() { task = null }

    fun stop() = scope.cancel()
}

class PhoneCheckHost(private val app: IosAppState) {
    private val scope = screenScope()
    var running by mutableStateOf(false)
        private set
    var progress by globalState { mutableFloatStateOf(0f) }
        private set
    var failed by mutableStateOf(false)
        private set
    private var result by mutableStateOf<PhoneCheckResult?>(null)
    val finished: Boolean get() = result != null || failed

    fun run() {
        if (running || finished) return
        running = true
        scope.launch {
            try {
                val caps = DeviceCapabilities.of(app.context)
                if (caps.load() == null) {
                    withContext(Dispatchers.IO) { DeskEncoders.seedReport(app.context) }
                    caps.load()
                }
                result = runPhoneCheck(app.context, app.engine) { progress = it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally { running = false }
        }
    }

    fun stop() = scope.cancel()

    val formats: List<Pair<String, String?>> get() = Codec.entries.filter { it != Codec.ProRes }.map { codec ->
        val found = result?.formats?.firstOrNull { it.name == codec.label }
        codec.label to when {
            found == null -> null
            found.maxShortSide <= 0 -> Strings.get(R.string.onboarding_check_unsupported)
            else -> app.context.getString(
                if (found.hardware) R.string.onboarding_check_up_to_hardware else R.string.onboarding_check_up_to_software, sizeLabel(found.maxShortSide),
            )
        }
    }

    val speed: Pair<Int, Int>? get() = result?.let { found ->
        when (found.speed) {
            PhoneSpeed.Fast -> R.string.onboarding_speed_fast to R.string.onboarding_speed_fast_note
            PhoneSpeed.Good -> R.string.onboarding_speed_good to
                if (found.formats.any { it.maxShortSide >= 2160 }) R.string.onboarding_speed_good_note else R.string.onboarding_speed_good_note_hd
            PhoneSpeed.Basic -> R.string.onboarding_speed_basic to R.string.onboarding_speed_basic_note
        }
    }
}
