package app.absentmotion.library

import app.absentmotion.R
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.txt
import app.absentmotion.platform.Context
import app.absentmotion.ui.theme.Accents
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Palette
import app.absentmotion.ui.theme.Themes
import androidx.annotation.StringRes
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class AppSettings(internal val context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val demoModeShown = context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0

    private var previewQualityState by mutableStateOf(PreviewQuality.chosen(prefs.getString("previewQuality", null), prefs.getBoolean("lowQualityPreview", false)))
    private var defaultLayerDurationState by mutableIntStateOf(prefs.getInt("defaultLayerDuration", 2))
    private var sortByState by mutableStateOf(prefs.getString("sortBy", "date")!!)
    private var homeCardsState by mutableStateOf(prefs.getBoolean("homeCards", false))
    private var pinnedState by mutableStateOf(prefs.getString("pinnedProjects", "")!!.split(',').filter { it.isNotEmpty() }.toSet())
    private var audioResamplingState by mutableStateOf(if (prefs.contains("audioResampling")) prefs.getInt("audioResampling", 2) else null)
    private var lighterPreviewState by mutableStateOf(if (prefs.contains(LIGHTER_PREVIEW)) prefs.getBoolean(LIGHTER_PREVIEW, false) else null)
    private var demoModeState by mutableStateOf(prefs.getBoolean("demoMode", false))
    private var loopingPlayState by mutableStateOf(prefs.getBoolean("loopingPlay", false))
    private var timelineAutoScrollState by mutableStateOf(prefs.getBoolean("timelineAutoScroll", true))
    private var countInState by mutableIntStateOf(prefs.getInt("playCountIn", 0).coerceIn(0, 3))
    private var overwriteRecordingState by mutableStateOf(prefs.getBoolean("overwriteRecording", false))
    private var askMobileDataState by mutableStateOf(prefs.getBoolean(app.absentmotion.platform.MobileData.KEY, true))

    var askMobileData: Boolean
        get() = askMobileDataState
        set(value) { askMobileDataState = value; prefs.edit().putBoolean(app.absentmotion.platform.MobileData.KEY, value).apply() }
    private var playbackSpeedState by mutableIntStateOf(prefs.getInt("playbackSpeed", 4).takeIf { it in listOf(1, 2, 4) } ?: 4)
    private var xmlUploadState by mutableStateOf(prefs.getBoolean("xmlUpload", true))
    private var vibrationState by mutableStateOf(prefs.getBoolean("trimLimitVibration", true))
    private var basicTransformState by mutableStateOf(prefs.getBoolean("basicTransform", true))
    private var rotate3dState by mutableStateOf(prefs.getBoolean("rotate3d", false))
    private var rotateFreeState by mutableStateOf(prefs.getBoolean("rotateFree", false))
    private var moveXyzRotationState by mutableStateOf(prefs.getBoolean("moveXyzRotation", false))
    private var lowDrawPanelState by mutableStateOf(prefs.getBoolean("drawLowPanel", false))
    private var bigCanvasState by mutableStateOf(if (prefs.contains("drawBigCanvas")) prefs.getBoolean("drawBigCanvas", false) else null)
    private var classicBarState by mutableStateOf(prefs.getBoolean("classicBar", false))
    private var moveOwnAxesState by mutableStateOf(prefs.getBoolean("moveOwnAxes", false))
    private var lengthInFramesState by mutableStateOf(prefs.getBoolean("lengthInFrames", false))
    private var legacyRotationDialState by mutableStateOf(prefs.getBoolean("legacyRotationDial", false))
    private var openGlState by mutableStateOf(prefs.getBoolean("graphicsOpenGl", false))
    private var ffampState by mutableStateOf(app.absentmotion.media.ffampChosen(prefs))

    private var themeState by mutableStateOf(Themes.firstChoice(prefs.getString("theme", null), prefs.getInt("onboarding", 0), prefs.getBoolean("lookChosen", false)))
    private var systemDarkState by mutableStateOf(app.absentmotion.platform.systemDark(context))
    private var ownThemesState by mutableStateOf(Themes.own(context))
    private var removedThemesState by mutableStateOf(prefs.getString("removedThemes", null)?.split(',')?.toSet().orEmpty())
    private var accentState by mutableStateOf(prefs.getString("accent", null)?.toLongOrNull(16)?.toInt())
    private var uiFontState by mutableStateOf(prefs.getString("uiFont", null))
    private var allowLandscapeState by mutableStateOf(prefs.getBoolean("allowLandscape", false))

    private fun show(palette: app.absentmotion.ui.theme.Palette) = androidx.compose.runtime.snapshots.Snapshot.global { Am.palette = palette }

    private fun look(accent: Int? = accentState) = Accents.apply(Themes.palette(context, themeState, systemDarkState), accent)

    init {
        if (!prefs.contains("theme")) prefs.edit().putString("theme", themeState).apply()
        show(look())
        val scrims = prefs.getBoolean("scrimCloses", true)
        androidx.compose.runtime.snapshots.Snapshot.global { app.absentmotion.ui.theme.Scrims.closes = scrims }
        val rows = prefs.getInt("timelineRows", 0).coerceIn(0, 2)
        val names = prefs.getBoolean("audioClipNames", true)
        androidx.compose.runtime.snapshots.Snapshot.global { TimelineRows.level = rows; TimelineRows.audioNames = names }
        val computer = prefs.getBoolean("computerLayout", true)
        val always = prefs.getBoolean("computerLayoutAlways", false)
        androidx.compose.runtime.snapshots.Snapshot.global { app.absentmotion.ui.adaptive.DeskLayout.allowed = computer; app.absentmotion.ui.adaptive.DeskLayout.always = always }
    }

    var computerLayout: Boolean
        get() = app.absentmotion.ui.adaptive.DeskLayout.allowed
        set(value) { app.absentmotion.ui.adaptive.DeskLayout.allowed = value; prefs.edit().putBoolean("computerLayout", value).apply() }

    var computerLayoutAlways: Boolean
        get() = app.absentmotion.ui.adaptive.DeskLayout.always
        set(value) { app.absentmotion.ui.adaptive.DeskLayout.always = value; prefs.edit().putBoolean("computerLayoutAlways", value).apply() }

    var accent: Int?
        get() = accentState
        set(value) {
            accentState = value
            prefs.edit().putString("accent", value?.let(Integer::toHexString)).apply()
            show(look())
        }

    fun showAccent(value: Int) { show(look(value)) }

    fun restoreLook() { show(look()) }

    val themeAccent: androidx.compose.ui.graphics.Color get() = Themes.palette(context, themeState, systemDarkState).HomeAccent

    var uiFont: String?
        get() = uiFontState
        set(value) { uiFontState = value; prefs.edit().putString("uiFont", value).apply() }

    private var homePictureState by mutableStateOf(prefs.getString("homePicture", null))
    private var homePictureOpacityState by mutableIntStateOf(prefs.getInt("homePictureOpacity", 30).coerceIn(0, 100))

    val homePicture: java.io.File? get() = homePictureState?.let { java.io.File(context.filesDir, it) }

    fun chooseHomePicture(name: String?) {
        val old = homePicture
        homePictureState = name
        prefs.edit().putString("homePicture", name).apply()
        if (old != null && old != homePicture) old.delete()
    }

    fun copyHomePicture(uri: android.net.Uri): String? {
        val name = "home/background-${System.currentTimeMillis()}"
        val file = java.io.File(context.filesDir, name).apply { parentFile?.mkdirs() }
        val copied = runCatching { context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } } != null }.getOrDefault(false)
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (copied) android.graphics.BitmapFactory.decodeFile(file.path, bounds)
        if (copied && bounds.outWidth > 0) return name
        file.delete()
        return null
    }

    private var timelinePictureState by mutableStateOf(prefs.getBoolean("timelinePicture", false))

    var timelinePicture: Boolean
        get() = timelinePictureState
        set(value) { timelinePictureState = value; prefs.edit().putBoolean("timelinePicture", value).apply() }

    var homePictureOpacity: Int
        get() = homePictureOpacityState
        set(value) {
            val percent = value.coerceIn(0, 100)
            if (percent != homePictureOpacityState) { homePictureOpacityState = percent; prefs.edit().putInt("homePictureOpacity", percent).apply() }
        }

    private var savedColoursState by mutableStateOf(
        prefs.getString("savedColours", null)?.split(',')?.mapNotNull { it.toIntOrNull() } ?: listOf(0x264653, 0x2A9D8F, 0xE9C46A, 0xE76F51),
    )

    val weakComputer: Boolean get() = app.absentmotion.platform.weakComputer()

    var lighterPreview: Boolean
        get() = lighterPreviewState ?: weakComputer
        set(value) {
            lighterPreviewState = value
            prefs.edit().putBoolean(LIGHTER_PREVIEW, value).apply()
            app.absentmotion.media.VideoProxies.settingChanged()
        }

    val quickerWhileMoving: Boolean get() = previewQualityState == null && lighterPreview && app.absentmotion.platform.PlatformFeatures.desktop

    var previewQuality: PreviewQuality
        get() = previewQualityState ?: if (lighterPreview && app.absentmotion.platform.PlatformFeatures.desktop) PreviewQuality.Half else PreviewQuality.Full
        set(value) { previewQualityState = value; prefs.edit().putString("previewQuality", value.name).apply() }

    var defaultLayerDuration: Int
        get() = defaultLayerDurationState
        set(value) { defaultLayerDurationState = value; prefs.edit().putInt("defaultLayerDuration", value).apply() }

    var audioResampling: Int
        get() = audioResamplingState ?: if (lighterPreview) app.absentmotion.audio.Resampler.LOW else app.absentmotion.audio.Resampler.ULTRA
        set(value) { audioResamplingState = value; prefs.edit().putInt("audioResampling", value).apply() }

    var demoMode: Boolean
        get() = demoModeState && demoModeShown
        set(value) { demoModeState = value; prefs.edit().putBoolean("demoMode", value).apply() }

    var loopingPlay: Boolean
        get() = loopingPlayState
        set(value) { loopingPlayState = value; prefs.edit().putBoolean("loopingPlay", value).apply() }

    var timelineAutoScroll: Boolean
        get() = timelineAutoScrollState
        set(value) { timelineAutoScrollState = value; prefs.edit().putBoolean("timelineAutoScroll", value).apply() }

    var timelineRows: Int
        get() = TimelineRows.level
        set(value) { TimelineRows.level = value.coerceIn(0, 2); prefs.edit().putInt("timelineRows", TimelineRows.level).apply() }

    var audioClipNames: Boolean
        get() = TimelineRows.audioNames
        set(value) { TimelineRows.audioNames = value; prefs.edit().putBoolean("audioClipNames", value).apply() }

    var overwriteRecording: Boolean
        get() = overwriteRecordingState
        set(value) { overwriteRecordingState = value; prefs.edit().putBoolean("overwriteRecording", value).apply() }

    var countIn: Int
        get() = countInState
        set(value) { countInState = value.coerceIn(0, 3); prefs.edit().putInt("playCountIn", countInState).apply() }

    var playbackSpeed: Int
        get() = playbackSpeedState
        set(value) { playbackSpeedState = value.takeIf { it in listOf(1, 2, 4) } ?: 4; prefs.edit().putInt("playbackSpeed", playbackSpeedState).apply() }

    var xmlUpload: Boolean
        get() = xmlUploadState
        set(value) { xmlUploadState = value; prefs.edit().putBoolean("xmlUpload", value).apply() }

    var basicTransform: Boolean
        get() = basicTransformState
        set(value) { basicTransformState = value; prefs.edit().putBoolean("basicTransform", value).apply() }

    var rotate3d: Boolean
        get() = rotate3dState
        set(value) { rotate3dState = value; prefs.edit().putBoolean("rotate3d", value).apply() }

    var rotateFree: Boolean
        get() = rotateFreeState
        set(value) { rotateFreeState = value; prefs.edit().putBoolean("rotateFree", value).apply() }

    var moveXyzRotation: Boolean
        get() = moveXyzRotationState
        set(value) { moveXyzRotationState = value; prefs.edit().putBoolean("moveXyzRotation", value).apply() }

    var lowDrawPanel: Boolean
        get() = lowDrawPanelState
        set(value) { lowDrawPanelState = value; prefs.edit().putBoolean("drawLowPanel", value).apply() }

    var bigCanvas: Boolean
        get() = bigCanvasState ?: false
        set(value) { bigCanvasState = value; prefs.edit().putBoolean("drawBigCanvas", value).apply() }

    fun drawsBig(wide: Boolean, low: Boolean) = if (low) !lowDrawPanel else bigCanvasState ?: wide

    fun toggleDrawsBig(wide: Boolean, low: Boolean) { if (low) lowDrawPanel = !lowDrawPanel else bigCanvas = !drawsBig(wide, false) }

    var classicBar: Boolean
        get() = classicBarState
        set(value) { classicBarState = value; prefs.edit().putBoolean("classicBar", value).apply() }

    var moveOwnAxes: Boolean
        get() = moveOwnAxesState
        set(value) { moveOwnAxesState = value; prefs.edit().putBoolean("moveOwnAxes", value).apply() }

    var lengthInFrames: Boolean
        get() = lengthInFramesState
        set(value) { lengthInFramesState = value; prefs.edit().putBoolean("lengthInFrames", value).apply() }

    var legacyRotationDial: Boolean
        get() = legacyRotationDialState
        set(value) { legacyRotationDialState = value; prefs.edit().putBoolean("legacyRotationDial", value).apply() }

    var openGl: Boolean
        get() = openGlState
        set(value) { openGlState = value; prefs.edit().putBoolean("graphicsOpenGl", value).apply() }

    var ffamp: Boolean
        get() = ffampState
        set(value) { ffampState = value; prefs.edit().putBoolean(app.absentmotion.media.FFAMP_PREF, value).apply() }

    var vibration: Boolean
        get() = vibrationState
        set(value) { vibrationState = value; prefs.edit().putBoolean("trimLimitVibration", value).apply() }

    private var timelineSnapState by mutableStateOf(prefs.getBoolean("timelineSnap", true))

    var timelineSnap: Boolean
        get() = timelineSnapState
        set(value) { timelineSnapState = value; prefs.edit().putBoolean("timelineSnap", value).apply() }

    private var scrubSnapState by mutableStateOf(prefs.getBoolean("scrubSnapBookmarks", false))

    var scrubSnap: Boolean
        get() = scrubSnapState
        set(value) { scrubSnapState = value; prefs.edit().putBoolean("scrubSnapBookmarks", value).apply() }

    private var transitionInPreviewState by mutableStateOf(prefs.getBoolean("transitionInPreview", false))

    var transitionInPreview: Boolean
        get() = transitionInPreviewState
        set(value) { transitionInPreviewState = value; prefs.edit().putBoolean("transitionInPreview", value).apply() }

    private var discordStatusState by mutableStateOf(prefs.getBoolean("discordStatus", true))

    var discordStatus: Boolean
        get() = discordStatusState
        set(value) { discordStatusState = value; prefs.edit().putBoolean("discordStatus", value).apply() }

    private var liveLinkOnState by mutableStateOf(prefs.getBoolean("liveLinkOn", false))

    var liveLinkOn: Boolean
        get() = liveLinkOnState
        set(value) { liveLinkOnState = value; prefs.edit().putBoolean("liveLinkOn", value).apply() }

    private var liveLinkDurationState by mutableLongStateOf(LiveDuration.normalize(prefs.getLong("liveLinkDuration", LiveLinkDefaultDurationMs)))

    var liveLinkDuration: Long
        get() = liveLinkDurationState
        set(value) { liveLinkDurationState = LiveDuration.normalize(value); prefs.edit().putLong("liveLinkDuration", liveLinkDurationState).apply() }

    private var dragPastEdgeState by mutableStateOf(prefs.getBoolean("dragPastEdge", false))

    var dragPastEdge: Boolean
        get() = dragPastEdgeState
        set(value) { dragPastEdgeState = value; prefs.edit().putBoolean("dragPastEdge", value).apply() }

    private var packsInCategoriesState by mutableStateOf(prefs.getBoolean("packsInCategories", false))

    var packsInCategories: Boolean
        get() = packsInCategoriesState
        set(value) { packsInCategoriesState = value; prefs.edit().putBoolean("packsInCategories", value).apply() }

    private var emojiStyleState by mutableStateOf(app.absentmotion.fonts.migrateEmojiStyle(prefs))
    private var customEmojiFileState by mutableStateOf(prefs.getString(app.absentmotion.fonts.FontLibrary.CUSTOM_EMOJI_FILE, null))
    private var customEmojiNameState by mutableStateOf(prefs.getString(app.absentmotion.fonts.FontLibrary.CUSTOM_EMOJI_NAME, null))
    private val customEmojiDir: java.io.File by lazy { java.io.File(context.filesDir, app.absentmotion.fonts.FontLibrary.CUSTOM_EMOJI_DIR) }

    sealed interface CustomEmojiImport {
        class Saved(val fileName: String, val displayName: String) : CustomEmojiImport
        class Failed(val problem: app.absentmotion.fonts.FontProblem) : CustomEmojiImport
    }

    var emojiStyle: app.absentmotion.fonts.EmojiStyle
        get() = emojiStyleState
        set(value) {
            emojiStyleState = value
            prefs.edit()
                .putString(app.absentmotion.fonts.FontLibrary.EMOJI_STYLE, value.id)
                .putBoolean(app.absentmotion.fonts.FontLibrary.ANDROID_EMOJI, value == app.absentmotion.fonts.EmojiStyle.Android)
                .apply()
        }

    val customEmojiFileName: String? get() = customEmojiFileState
    val customEmojiName: String? get() = customEmojiNameState

    val effectiveEmojiStyle: app.absentmotion.fonts.EmojiStyle
        get() = app.absentmotion.fonts.emojiSelection(emojiStyleState, customEmojiFileState, customEmojiDir).first

    val emojiCacheKey: String
        get() = app.absentmotion.fonts.emojiIdentity(emojiStyleState, customEmojiFileState, customEmojiDir)

    fun validCustomEmojiFile(): java.io.File? =
        app.absentmotion.fonts.resolveCustomEmojiFile(customEmojiDir, customEmojiFileState)

    fun customEmojiExists(): Boolean {
        val name = customEmojiFileState ?: return false
        if (name.contains('/') || name.contains('\\') || name == "." || name == "..") return false
        return java.io.File(customEmojiDir, name).isFile
    }

    fun setCustomEmoji(fileName: String, displayName: String) {
        val oldName = customEmojiFileState
        customEmojiFileState = fileName
        customEmojiNameState = displayName
        emojiStyleState = app.absentmotion.fonts.EmojiStyle.Custom
        prefs.edit()
            .putString(app.absentmotion.fonts.FontLibrary.EMOJI_STYLE, app.absentmotion.fonts.EmojiStyle.Custom.id)
            .putString(app.absentmotion.fonts.FontLibrary.CUSTOM_EMOJI_FILE, fileName)
            .putString(app.absentmotion.fonts.FontLibrary.CUSTOM_EMOJI_NAME, displayName)
            .putBoolean(app.absentmotion.fonts.FontLibrary.ANDROID_EMOJI, false)
            .apply()
        if (oldName != null && oldName != fileName && !oldName.contains('/') && !oldName.contains('\\')) {
            runCatching { java.io.File(customEmojiDir, oldName).delete() }
        }
    }

    fun fallbackCustomEmoji() {
        val oldName = customEmojiFileState
        customEmojiFileState = null
        customEmojiNameState = null
        emojiStyleState = app.absentmotion.fonts.EmojiStyle.System
        prefs.edit()
            .putString(app.absentmotion.fonts.FontLibrary.EMOJI_STYLE, app.absentmotion.fonts.EmojiStyle.System.id)
            .remove(app.absentmotion.fonts.FontLibrary.CUSTOM_EMOJI_FILE)
            .remove(app.absentmotion.fonts.FontLibrary.CUSTOM_EMOJI_NAME)
            .putBoolean(app.absentmotion.fonts.FontLibrary.ANDROID_EMOJI, false)
            .apply()
        if (oldName != null && !oldName.contains('/') && !oldName.contains('\\')) {
            runCatching { java.io.File(customEmojiDir, oldName).delete() }
        }
    }

    fun importCustomEmoji(uri: android.net.Uri): CustomEmojiImport {
        val displayName = readEmojiDisplayName(uri)
        val raw = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > app.absentmotion.fonts.MAX_FONT_BYTES) throw app.absentmotion.fonts.FontImportError(app.absentmotion.fonts.FontProblem.TooLarge)
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            } ?: throw app.absentmotion.fonts.FontImportError(app.absentmotion.fonts.FontProblem.Unreadable)
        } catch (e: app.absentmotion.fonts.FontImportError) {
            return CustomEmojiImport.Failed(e.problem)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: OutOfMemoryError) {
            return CustomEmojiImport.Failed(app.absentmotion.fonts.FontProblem.TooLarge)
        } catch (_: Exception) {
            return CustomEmojiImport.Failed(app.absentmotion.fonts.FontProblem.Unreadable)
        }
        val (checked, kind) = try {
            app.absentmotion.fonts.checkedFont(raw)
        } catch (e: app.absentmotion.fonts.FontImportError) {
            return CustomEmojiImport.Failed(e.problem)
        } catch (_: Exception) {
            return CustomEmojiImport.Failed(app.absentmotion.fonts.FontProblem.Corrupted)
        }
        return try {
            val dir = customEmojiDir.apply { mkdirs() }
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(checked)
                .take(8).joinToString("") { "%02x".format(it) }
            val target = java.io.File(dir, "custom-$digest.${kind.extension.ifBlank { "ttf" }}")
            if (!target.isFile || target.length() != checked.size.toLong()) {
                val pending = java.io.File.createTempFile("custom-", ".part", dir)
                try {
                    pending.writeBytes(checked)
                    java.nio.file.Files.move(pending.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                } finally {
                    pending.delete()
                }
            }
            CustomEmojiImport.Saved(target.name, displayName)
        } catch (_: Exception) {
            CustomEmojiImport.Failed(app.absentmotion.fonts.FontProblem.Unreadable)
        }
    }

    private fun readEmojiDisplayName(uri: android.net.Uri): String {
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        val raw = queried?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment
        return raw?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf { it.isNotBlank() } ?: "emoji.ttf"
    }

    private var previewCopiesState by mutableStateOf(app.absentmotion.media.VideoProxies.enabled(context))

    var previewCopies: Boolean
        get() = previewCopiesState
        set(value) {
            previewCopiesState = value
            prefs.edit().putBoolean(app.absentmotion.media.VideoProxies.SETTING, value).apply()
            app.absentmotion.media.VideoProxies.settingChanged()
        }

    private var useProxiesState by mutableStateOf(app.absentmotion.media.VideoProxies.used(context))

    var useProxies: Boolean
        get() = useProxiesState
        set(value) {
            useProxiesState = value
            prefs.edit().putBoolean(app.absentmotion.media.VideoProxies.USE, value).apply()
            app.absentmotion.media.VideoProxies.settingChanged()
        }

    private var proxySizeState by mutableIntStateOf(prefs.getInt(app.absentmotion.media.VideoProxies.SIZE, app.absentmotion.media.ProxyRules.SHORT_SIDE))

    var proxySize: Int
        get() = proxySizeState
        set(value) {
            proxySizeState = value
            prefs.edit().putInt(app.absentmotion.media.VideoProxies.SIZE, value).apply()
            app.absentmotion.media.VideoProxies.settingChanged()
        }

    private var proxyLimitState by mutableIntStateOf(app.absentmotion.media.VideoProxies.limitGb(context))

    var proxyLimitGb: Int
        get() = proxyLimitState
        set(value) {
            proxyLimitState = value
            prefs.edit().putInt(app.absentmotion.media.VideoProxies.LIMIT, value).apply()
            app.absentmotion.media.VideoProxies.limitChanged(context)
        }

    private var fullMotionBlurState by mutableStateOf(prefs.getBoolean("fullMotionBlur", false))
    private var backgroundPreviewState by mutableStateOf(if (prefs.contains("backgroundPreview")) prefs.getBoolean("backgroundPreview", true) else null)

    var fullMotionBlur: Boolean
        get() = fullMotionBlurState
        set(value) { fullMotionBlurState = value; prefs.edit().putBoolean("fullMotionBlur", value).apply() }

    var backgroundPreview: Boolean
        get() = backgroundPreviewState ?: !lighterPreview
        set(value) { backgroundPreviewState = value; prefs.edit().putBoolean("backgroundPreview", value).apply() }

    private var highDetailModelsState by mutableStateOf(prefs.getBoolean("highDetailModels", false).also(::useModelDetail))

    var highDetailModels: Boolean
        get() = highDetailModelsState
        set(value) { highDetailModelsState = value; useModelDetail(value); prefs.edit().putBoolean("highDetailModels", value).apply() }

    private fun useModelDetail(high: Boolean) {
        app.absentmotion.media.ModelDetail.budget.value = if (high) app.absentmotion.media.MODEL_HIGH_DETAIL_BUDGET else app.absentmotion.media.MODEL_TRIANGLE_BUDGET
    }



    private var keepMediaCopiesState by mutableStateOf(prefs.getBoolean("keepMediaCopies", true))
    private var bundlesFolderState by mutableStateOf(prefs.getString("bundlesFolder", null))
    private var videoFolderState by mutableStateOf(prefs.getString("videoFolder", null))
    private var soundFolderState by mutableStateOf(prefs.getString("soundFolder", null))

    var communityCreator: String
        get() = prefs.getString("communityCreator", "").orEmpty()
        set(value) { prefs.edit().putString("communityCreator", value).apply() }

    var bundlesFolder: String?
        get() = bundlesFolderState
        set(value) { bundlesFolderState = value; prefs.edit().putString("bundlesFolder", value).apply() }

    var videoFolder: String?
        get() = videoFolderState
        set(value) { videoFolderState = value; prefs.edit().putString("videoFolder", value).apply() }

    var soundFolder: String?
        get() = soundFolderState
        set(value) { soundFolderState = value; prefs.edit().putString("soundFolder", value).apply() }

    var keepMediaCopies: Boolean
        get() = keepMediaCopiesState
        set(value) { keepMediaCopiesState = value; prefs.edit().putBoolean("keepMediaCopies", value).apply() }

    var soundView: app.absentmotion.audio.SoundView
        get() = app.absentmotion.audio.SoundView.parse(prefs.getString("soundView", null))
        set(value) { prefs.edit().putString("soundView", value.text).apply() }

    private var weeklyBackupState by mutableStateOf(prefs.getBoolean("weeklyBackup", false))

    var weeklyBackup: Boolean
        get() = weeklyBackupState
        set(value) { weeklyBackupState = value; prefs.edit().putBoolean("weeklyBackup", value).apply() }

    private var checkUpdatesState by mutableStateOf(prefs.getBoolean("checkUpdates", true))
    private var updatesAskedState by mutableStateOf(prefs.getBoolean("updatesAsked", false))

    val checkUpdates: Boolean get() = checkUpdatesState
    val updatesAsked: Boolean get() = updatesAskedState
    val autoUpdateCheck: Boolean get() = updatesAskedState && checkUpdatesState

    fun chooseUpdates(on: Boolean) {
        checkUpdatesState = on
        updatesAskedState = true
        prefs.edit().putBoolean("checkUpdates", on).putBoolean("updatesAsked", true).apply()
    }

    private var newestVersionState by mutableStateOf(prefs.getString("newestVersion", null))
    private var newestLinkState by mutableStateOf(prefs.getString("newestLink", null))

    val newestVersion: String? get() = newestVersionState
    val newestLink: String? get() = newestLinkState

    fun rememberNewest(version: String, link: String) {
        newestVersionState = version
        newestLinkState = link
        prefs.edit().putString("newestVersion", version).putString("newestLink", link).apply()
    }

    var lastAutoBackup: Long
        get() = prefs.getLong("lastAutoBackup", 0L)
        set(value) { prefs.edit().putLong("lastAutoBackup", value).apply() }

    var autoBackupUri: String?
        get() = prefs.getString("autoBackupUri", null)
        set(value) { prefs.edit().putString("autoBackupUri", value).apply() }

    var autoBackupFailed: Boolean
        get() = prefs.getBoolean("autoBackupFailed", false)
        set(value) { prefs.edit().putBoolean("autoBackupFailed", value).apply() }

    var communityConnectedAt: Long
        get() = prefs.getLong("communityConnectedAt", 0L)
        set(value) { prefs.edit().putLong("communityConnectedAt", value).apply() }

    var theme: String
        get() = themeState
        set(value) {
            themeState = value
            prefs.edit().putString("theme", value).apply()
            if (value == Themes.SYSTEM) systemDarkState = app.absentmotion.platform.systemDark(context)
            show(look())
        }

    var systemDark: Boolean
        get() = systemDarkState
        set(value) {
            systemDarkState = value
            if (themeState == Themes.SYSTEM) show(look())
        }

    val themes: List<Pair<String, UiText>>
        get() = listOf(Themes.SYSTEM to txt(R.string.theme_system)) + Palette.BuiltIn.filter { it.first !in removedThemesState }.map { it.first to builtInThemeName(it.first) } +
            ownThemesState.map { (id, name) -> id to if (name.isNotEmpty()) txt(R.string.theme_custom_named, name) else if (id == Themes.CUSTOM) txt(R.string.theme_custom) else txt(R.string.theme_custom_named, id.removePrefix(Themes.CUSTOM)) }

    val menuThemes: List<Pair<String, UiText>>
        get() = themes.let { all -> all.take(MENU_THEMES) + all.drop(MENU_THEMES).filter { it.first == themeState } }

    val removedThemes: List<Pair<String, UiText>> get() = Palette.BuiltIn.filter { it.first in removedThemesState }.map { it.first to builtInThemeName(it.first) }

    fun themeName(id: String): String? = ownThemesState.firstOrNull { it.first == id }?.second?.ifEmpty { null }

    fun palette(id: String): Palette = Themes.palette(context, id, systemDarkState)

    val themeLabel: UiText get() = themes.firstOrNull { it.first == themeState }?.second ?: builtInThemeName(Themes.DEFAULT)

    private fun builtInThemeName(id: String) = when (id) {
        "Daylight" -> txt(R.string.theme_daylight)
        "LightGreen" -> txt(R.string.theme_light_green)
        "Dark" -> txt(R.string.theme_dark)
        else -> txt(R.string.theme_light)
    }

    fun importTheme(text: String) = saveTheme(text, null)

    fun saveTheme(text: String, replace: String?) {
        val id = Themes.import(context, text, replace)
        ownThemesState = Themes.own(context)
        theme = id
    }

    fun deleteTheme(id: String) {
        if (!Themes.canDelete(id)) return
        if (themeState == id) theme = Themes.SYSTEM
        if (Themes.isOwn(id)) {
            Themes.delete(context, id)
            ownThemesState = Themes.own(context)
        } else keepRemoved(removedThemesState + id)
    }

    fun restoreTheme(id: String) = keepRemoved(removedThemesState - id)

    private fun keepRemoved(ids: Set<String>) {
        removedThemesState = ids
        prefs.edit().putString("removedThemes", ids.joinToString(",").ifEmpty { null }).apply()
    }

    private var savedSizesState by mutableStateOf(SavedSizes.decode(prefs.getString("savedSizes", null)))
    private var savedCurvesState by mutableStateOf(SavedCurves.decode(prefs.getString("savedCurves", null)))
    private var toolOrderState by mutableStateOf(app.absentmotion.ui.home.toolOrder(prefs.getString("toolOrder", null)?.split(',').orEmpty()))

    var savedCurves: List<SavedCurve>
        get() = savedCurvesState
        set(value) { savedCurvesState = value; prefs.edit().putString("savedCurves", SavedCurves.encode(value)).apply() }

    var savedSizes: List<SavedSize>
        get() = savedSizesState
        set(value) { savedSizesState = value; prefs.edit().putString("savedSizes", SavedSizes.encode(value)).apply() }

    var savedColours: List<Int>
        get() = savedColoursState
        set(value) { savedColoursState = value; prefs.edit().putString("savedColours", value.joinToString(",")).apply() }

    var toolOrder: List<String>
        get() = toolOrderState
        set(value) {
            val normalized = app.absentmotion.ui.home.toolOrder(value)
            toolOrderState = normalized
            prefs.edit().putString("toolOrder", normalized.joinToString(",")).apply()
        }

    private fun savedTools(key: String) = prefs.getString(key, null)?.split(',').orEmpty()
    private fun knownTools(): Set<String> = if (prefs.contains("toolsKnown")) savedTools("toolsKnown").toSet() else app.absentmotion.ui.home.DefaultToolOrder.toSet() - "merge"
    private var toolsHiddenState by mutableStateOf(
        if (prefs.contains("toolsHidden")) app.absentmotion.ui.home.toolSet(savedTools("toolsHidden") + (app.absentmotion.ui.home.DefaultHiddenTools - knownTools()))
        else app.absentmotion.ui.home.DefaultHiddenTools,
    )
    private var projectToolOrderState by mutableStateOf(app.absentmotion.ui.home.toolOrder(savedTools("projectToolOrder"), project = true))
    private var projectToolsHiddenState by mutableStateOf(app.absentmotion.ui.home.toolSet(savedTools("projectToolsHidden")))

    var toolsHidden: Set<String>
        get() = toolsHiddenState
        set(value) {
            toolsHiddenState = app.absentmotion.ui.home.toolSet(value)
            prefs.edit().putString("toolsHidden", toolsHiddenState.joinToString(",")).putString("toolsKnown", app.absentmotion.ui.home.DefaultToolOrder.joinToString(",")).apply()
        }

    var projectToolOrder: List<String>
        get() = projectToolOrderState
        set(value) { projectToolOrderState = app.absentmotion.ui.home.toolOrder(value, project = true); prefs.edit().putString("projectToolOrder", projectToolOrderState.joinToString(",")).apply() }

    var projectToolsHidden: Set<String>
        get() = projectToolsHiddenState
        set(value) { projectToolsHiddenState = app.absentmotion.ui.home.toolSet(value); prefs.edit().putString("projectToolsHidden", projectToolsHiddenState.joinToString(",")).apply() }

    private var exportMenuState by mutableStateOf(app.absentmotion.export.exportMenu(prefs.getString("exportMenu", null)))

    var exportMenu: List<Pair<app.absentmotion.export.ExportKind, Boolean>>
        get() = exportMenuState
        set(value) { exportMenuState = value; prefs.edit().putString("exportMenu", app.absentmotion.export.exportMenuText(value)).apply() }

    private var quickSettingsState by mutableStateOf(app.absentmotion.ui.home.quickSettings(prefs.getString("quickSettings", null)?.split(',')))

    var quickSettings: List<String>
        get() = quickSettingsState
        set(value) { quickSettingsState = app.absentmotion.ui.home.quickSettings(value); prefs.edit().putString("quickSettings", quickSettingsState.joinToString(",")).apply() }

    var templateHints: Int
        get() = prefs.getInt("templateHints", 0)
        set(value) { prefs.edit().putInt("templateHints", value).apply() }

    var lookChosen: Boolean
        get() = prefs.getBoolean("lookChosen", false) || themeState != Themes.DEFAULT && themeState != Themes.SYSTEM
        set(value) { prefs.edit().putBoolean("lookChosen", value).apply() }

    var onboarding: Int
        get() = prefs.getInt("onboarding", 0)
        set(value) { prefs.edit().putInt("onboarding", value).apply() }

    private var whatsNewSeenState by mutableStateOf(prefs.getString("whatsNewSeen", null))

    var whatsNewSeen: String?
        get() = whatsNewSeenState
        set(value) { whatsNewSeenState = value; prefs.edit().putString("whatsNewSeen", value).apply() }

    var scrimCloses: Boolean
        get() = app.absentmotion.ui.theme.Scrims.closes
        set(value) { androidx.compose.runtime.snapshots.Snapshot.global { app.absentmotion.ui.theme.Scrims.closes = value }; prefs.edit().putBoolean("scrimCloses", value).apply() }

    var allowLandscape: Boolean
        get() = allowLandscapeState
        set(value) { allowLandscapeState = value; prefs.edit().putBoolean("allowLandscape", value).apply() }

    private var tutorialStepState by mutableStateOf(prefs.getString("tutorialStep", null))

    var tutorialStep: String?
        get() = tutorialStepState
        set(value) { tutorialStepState = value; prefs.edit().putString("tutorialStep", value).apply() }

    var tutorialProject: String?
        get() = prefs.getString("tutorialProject", null)
        set(value) { prefs.edit().putString("tutorialProject", value).apply() }

    var tutorialCourse: String?
        get() = prefs.getString("tutorialCourse", null)
        set(value) { prefs.edit().putString("tutorialCourse", value).apply() }

    var tutorialAsk: Int
        get() = prefs.getInt("tutorialAsk", 0)
        set(value) { prefs.edit().putInt("tutorialAsk", value).apply() }

    var sortBy: String
        get() = sortByState
        set(value) { sortByState = value; prefs.edit().putString("sortBy", value).apply() }

    var homeCards: Boolean
        get() = homeCardsState
        set(value) { homeCardsState = value; prefs.edit().putBoolean("homeCards", value).apply() }

    private var safeZonesState by mutableStateOf(prefs.getBoolean("safeZones", false))

    var safeZones: Boolean
        get() = safeZonesState
        set(value) { safeZonesState = value; prefs.edit().putBoolean("safeZones", value).apply() }

    private var spaceSnapState by mutableStateOf(prefs.getBoolean("spaceSnap", false))

    var spaceSnap: Boolean
        get() = spaceSnapState
        set(value) { spaceSnapState = value; prefs.edit().putBoolean("spaceSnap", value).apply() }

    private var muteVideosOnAddState by mutableStateOf(prefs.getBoolean("muteVideosOnAdd", false))

    var muteVideosOnAdd: Boolean
        get() = muteVideosOnAddState
        set(value) { muteVideosOnAddState = value; prefs.edit().putBoolean("muteVideosOnAdd", value).apply() }

    val pinned: Set<String> get() = pinnedState

    fun togglePin(id: String) {
        pinnedState = if (id in pinnedState) pinnedState - id else pinnedState + id
        prefs.edit().putString("pinnedProjects", pinnedState.joinToString(",")).apply()
    }

    var newProject: NewProjectChoice
        get() = NewProjectChoice(
            prefs.getString("np.aspect", "1:1")!!, prefs.getInt("np.resolution", 1080),
            prefs.getInt("np.customWidth", 1280), prefs.getInt("np.customHeight", 720),
            prefs.getInt("np.fps", 60), prefs.getInt("np.background", 0), prefs.getBoolean("np.tracks", false),
        )
        set(v) = prefs.edit().putString("np.aspect", v.aspect).putInt("np.resolution", v.resolution)
            .putInt("np.customWidth", v.customWidth).putInt("np.customHeight", v.customHeight)
            .putInt("np.fps", v.fps).putInt("np.background", v.background).putBoolean("np.tracks", v.tracks).apply()

    companion object {
        const val LIGHTER_PREVIEW = "lighterPreview"
        fun lighterPreview(context: Context): Boolean = context.getSharedPreferences("settings", Context.MODE_PRIVATE).let { prefs ->
            if (prefs.contains(LIGHTER_PREVIEW)) prefs.getBoolean(LIGHTER_PREVIEW, false) else app.absentmotion.platform.weakComputer()
        }
        private const val MENU_THEMES = 6
        val LAYER_DURATIONS = listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 15, 20, 25, 30, 45, 60)
        fun vibrates(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("trimLimitVibration", true)
    }
}

enum class PreviewQuality(val divisor: Int, @StringRes val label: Int) {
    Auto(1, R.string.settings_preview_auto), Full(1, R.string.settings_preview_full), Half(2, R.string.settings_preview_half), Quarter(4, R.string.settings_preview_quarter);

    companion object {
        fun of(stored: String?, draft: Boolean): PreviewQuality = chosen(stored, draft) ?: Full
        fun chosen(stored: String?, draft: Boolean): PreviewQuality? = entries.firstOrNull { it.name == stored } ?: if (draft) Half else null
    }
}

data class NewProjectChoice(
    val aspect: String,
    val resolution: Int,
    val customWidth: Int,
    val customHeight: Int,
    val fps: Int,
    val background: Int,
    val tracks: Boolean = false,
)

data class SavedSize(val name: String, val width: Int, val height: Int) {
    val label get() = "$width × $height"
}

data class SavedCurve(val name: String, val easing: String)

object SavedCurves {
    const val MAX = 60
    const val MAX_TEXT = 200
    private val Allowed = Regex("[A-Za-z0-9.+\\- ]{1,$MAX_TEXT}")

    fun valid(text: String) = Allowed.matches(text) && app.absentmotion.model.Easing.parse(text).let { it.type != "linear" || text.trim().startsWith("linear") }

    fun with(list: List<SavedCurve>, easing: String): List<SavedCurve> {
        if (!valid(easing) || list.any { it.easing == easing } || list.size >= MAX) return list
        var n = list.size + 1
        while (list.any { it.name == "Curve $n" }) n++
        return list + SavedCurve("Curve $n", easing)
    }

    fun renamed(list: List<SavedCurve>, curve: SavedCurve, name: String): List<SavedCurve> {
        val clean = name.trim().take(SavedSizes.MAX_NAME).ifEmpty { return list }
        return list.map { if (it == curve) it.copy(name = clean) else it }
    }

    fun without(list: List<SavedCurve>, curve: SavedCurve): List<SavedCurve> = list.filterNot { it == curve }

    fun encode(list: List<SavedCurve>): String = JSONArray().also { array ->
        list.forEach { array.put(JSONObject().put("n", it.name).put("e", it.easing)) }
    }.toString()

    fun decode(text: String?): List<SavedCurve> = runCatching {
        val array = JSONArray(text ?: return emptyList())
        (0 until minOf(array.length(), MAX)).mapNotNull { i ->
            runCatching {
                val o = array.getJSONObject(i)
                val name = o.getString("n").trim().take(SavedSizes.MAX_NAME)
                val easing = o.getString("e").trim()
                if (name.isNotEmpty() && valid(easing)) SavedCurve(name, easing) else null
            }.getOrNull()
        }
    }.getOrDefault(emptyList())
}

object TimelineRows {
    var level by mutableIntStateOf(0)
    var audioNames by mutableStateOf(true)
    val factor: Float get() = when (level) { 1 -> 1.4f; 2 -> 1.8f; else -> 1f }
}

object SavedSizes {
    const val MAX_NAME = 40

    fun with(list: List<SavedSize>, name: String, width: Int, height: Int): List<SavedSize> {
        val clean = name.trim().take(MAX_NAME).ifEmpty { "$width × $height" }
        val size = SavedSize(clean, width, height)
        return listOf(size) + list.filterNot { it == size }
    }

    fun renamed(list: List<SavedSize>, size: SavedSize, name: String): List<SavedSize> {
        val clean = name.trim().take(MAX_NAME).ifEmpty { return list }
        return list.map { if (it == size) it.copy(name = clean) else it }
    }

    fun without(list: List<SavedSize>, size: SavedSize): List<SavedSize> = list.filterNot { it == size }

    fun encode(list: List<SavedSize>): String = JSONArray().also { array ->
        list.forEach { array.put(JSONObject().put("n", it.name).put("w", it.width).put("h", it.height)) }
    }.toString()

    fun decode(text: String?): List<SavedSize> = runCatching {
        val array = JSONArray(text ?: return emptyList())
        (0 until array.length()).mapNotNull { i ->
            runCatching {
                val o = array.getJSONObject(i)
                val w = o.getInt("w")
                val h = o.getInt("h")
                if (w in 1..8192 && h in 1..8192) SavedSize(o.getString("n"), w, h) else null
            }.getOrNull()
        }
    }.getOrDefault(emptyList())
}
