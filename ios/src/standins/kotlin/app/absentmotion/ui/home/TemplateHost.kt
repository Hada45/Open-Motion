package app.absentmotion.ui.home

import app.absentmotion.ios.fromSwift
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import app.absentmotion.R
import app.absentmotion.ios.IosAppState
import app.absentmotion.ios.IosPick
import app.absentmotion.ios.ScreenClock
import app.absentmotion.ios.picture
import app.absentmotion.ios.screenScope
import app.absentmotion.library.TemplateStore
import app.absentmotion.media.mediaDeclaration
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.MediaFillMode
import app.absentmotion.model.Scene
import app.absentmotion.platform.Toast
import app.absentmotion.platform.slotPicture
import app.absentmotion.ui.editor.mediaTroubleOf
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import platform.UIKit.UIImage
import kotlin.math.roundToInt

class TemplateHost(private val app: IosAppState, private val id: String, private val into: app.absentmotion.editor.EditorState? = null) {
    private val scope = screenScope()
    private val context = app.context
    private val engine get() = app.engine
    private val token = Any()
    private var keep = 0L
    private var width = 0
    private var height = 0
    private var player: Job? = null
    private var started = false

    var template by mutableStateOf<Scene?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    var slots by mutableStateOf<List<Slot>>(emptyList())
        private set
    var choices by mutableStateOf<Map<String, Choice>>(emptyMap())
        private set
    var selected by mutableStateOf<Slot?>(null)
        private set
    var trimming by mutableStateOf<Trimming?>(null)
        private set
    var trimStart by mutableIntStateOf(0)
        private set
    var asking by mutableIntStateOf(0)
    var frozen by mutableStateOf(false)
    var hints by mutableIntStateOf(app.settings.templateHints)
        private set
    var playing by mutableStateOf(false)
        private set
    var pos by mutableIntStateOf(0)
        private set
    private var working by mutableStateOf<Scene?>(null)
    private var clip by mutableStateOf<Scene?>(null)

    private val shown: Scene? get() = clip ?: working
    val total: Int get() = (if (trimming != null) clip?.totalTime else template?.totalTime)?.coerceAtLeast(1) ?: 1
    val time: Int get() = if (trimming != null) trimStart else pos
    val fps: Int get() = template?.fps ?: 30
    val hintText: Int get() = templateHint(trimming != null, selected != null, choices, hints)?.first ?: 0
    val needed: Int get() = trimming?.slot?.length ?: 0
    val duration: Int get() = trimming?.let { (it.media.duration / 1000).toInt() } ?: 1

    fun timecode(ms: Int): String = templateTimecode(ms, fps)

    fun load() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { TemplateStore(context).load(id) }
            if (loaded == null) {
                Toast.makeText(context, context.getString(R.string.template_unreadable), Toast.LENGTH_LONG).show()
                failed = true
                return@launch
            }
            template = loaded
            slots = slotsOf(loaded)
            working = applied(loaded, slots, choices)
            if (started) scene()
        }
    }

    fun start(layer: Long) {
        keep = engine.output.layer
        engine.output.layer = layer
        started = true
        scene()
    }

    fun attach(width: Int, height: Int) {
        this.width = width
        this.height = height
        engine.attachDesktop(token, IntSize(width, height))
        view()
    }

    fun stop() {
        player?.cancel()
        scope.cancel()
        engine.setPlaying(false)
        engine.audio?.stop()
        engine.detachDesktop(token)
        engine.output.layer = keep
        into?.let { state ->
            engine.setScene(state.scene)
            state.previewView?.let { engine.setView(it.copy(timeMs = state.timeMs)) }
        }
    }

    private fun scene() { shown?.let(engine::setScene); view() }

    private fun view() { shown?.let { templateView(time, it, width, height) }?.let(engine::setView) }

    private fun halt() {
        player?.cancel()
        playing = false
        engine.setPlaying(false)
    }

    fun pause() { if (playing) halt() }

    fun toggle() {
        if (trimming != null) return
        if (playing) { halt(); return }
        playing = true
        engine.setPlaying(true)
        if (pos >= total) pos = 0
        val from = pos
        player = scope.launch {
            templatePlayback(engine, app.settings, from, total, { playing }, { ScreenClock.withFrameNanos { it } }, { pos = it; view() }, { playing = false; engine.setPlaying(false) })
        }
    }

    fun seek(fraction: Float) {
        halt()
        if (trimming != null) return
        pos = (fraction * total).roundToInt()
        view()
    }

    fun drag(fraction: Float) {
        val clip = trimming ?: return
        trimStart = trimStartAt(fraction, duration, clip.slot.length)
        view()
    }

    fun sourceOf(slot: Slot): String = choices[slot.uri]?.media?.uri ?: slot.uri
    fun videoOf(slot: Slot): Boolean = choices[slot.uri]?.media?.type?.startsWith("video/") ?: slot.video
    fun modeOf(slot: Slot): MediaFillMode = choices[slot.uri]?.mode ?: slot.mode

    @Throws(Exception::class)
    suspend fun picture(uri: String, video: Boolean): UIImage? = fromSwift { slotPicture(context, uri, video)?.picture() }

    fun tap(slot: Slot) {
        if (slot === selected) { pick(); return }
        selected = slot
        halt()
        pos = slot.start
        view()
    }

    fun scale(slot: Slot) {
        val choice = choices[slot.uri]
        choices = choices + (slot.uri to Choice(choice?.media, choice?.trim ?: 0, modeOf(slot).next()))
        rebuild()
    }

    private fun choose(slot: Slot, media: MediaDeclaration, trim: Int) {
        choices = choices + (slot.uri to Choice(media, trim, choices[slot.uri]?.mode ?: slot.mode))
        rebuild()
    }

    private fun rebuild() {
        val base = template ?: return
        working = applied(base, slots, choices)
        scene()
    }

    private fun pick() {
        IosPick.media(0, false) { uris ->
            val slot = selected
            val uri = uris.firstOrNull()
            if (uri == null || slot == null) return@media
            scope.launch {
                val media = mediaDeclaration(context, uri)
                val picked = templatePick(slot, media)
                if (media == null) {
                    Toast.makeText(context, mediaTroubleOf(context, uri) ?: context.getString(R.string.library_err_unsupported_type), Toast.LENGTH_SHORT).show()
                    return@launch
                }
                when (picked) {
                    TemplatePick.Unreadable -> Unit
                    TemplatePick.Choose -> choose(slot, media, 0)
                    TemplatePick.Frozen -> { frozen = true; choose(slot, media, 0) }
                    TemplatePick.Trim -> {
                        trimStart = 0
                        halt()
                        trimming = Trimming(slot, media)
                        clip = clipScene(media, fps)
                        scene()
                    }
                }
            }
        }
    }

    private fun endTrim() {
        trimming = null
        clip = null
        scene()
    }

    fun cancelTrim() = endTrim()

    fun finishTrim() {
        val now = trimming ?: return
        choose(now.slot, now.media, trimStart)
        endTrim()
    }

    fun back(close: () -> Unit) {
        if (trimming != null) endTrim() else if (choices.isEmpty()) close() else asking = 1
    }

    fun next() { asking = 2 }

    fun proceed() {
        asking = 0
        halt()
        val scene = working ?: return
        app.scope?.launch { if (into != null) app.embed(into, scene) else app.projectFromTemplate(scene) }
    }

    fun hintDone() {
        val flag = templateHint(trimming != null, selected != null, choices, hints)?.second ?: return
        hints = hints or flag
        app.settings.templateHints = hints
    }
}
