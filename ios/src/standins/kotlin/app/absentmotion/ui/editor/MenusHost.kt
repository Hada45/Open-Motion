package app.absentmotion.ui.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.IntSize
import android.widget.Toast
import app.absentmotion.R
import app.absentmotion.ai.AiTools
import app.absentmotion.ai.SmoothKeeper
import app.absentmotion.audio.MidiSong
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.markMidi
import app.absentmotion.engine.PreviewView
import app.absentmotion.ios.IosPick
import app.absentmotion.ios.Logic
import app.absentmotion.ios.screenScope
import app.absentmotion.library.PresetStore
import app.absentmotion.library.SavedPreset
import app.absentmotion.media.MODEL_HIGH_DETAIL_BUDGET
import app.absentmotion.media.MODEL_TRIANGLE_BUDGET
import app.absentmotion.media.ModelDetail
import app.absentmotion.media.VideoProxies
import app.absentmotion.media.triangles
import app.absentmotion.model.Layer
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class LayerPicturesHost(private val state: EditorState) {
    var wanted by mutableStateOf(emptyList<Layer>())
    private val logic = Logic {
        buildMap { for (layer in wanted) key(layer.id) { if (layerIcon(layer) == null) layerPicture(layer, state.engine)?.let { put(layer.id, it) } } }
    }

    fun start() { logic.start() }
    fun stop() = logic.stop()
    fun picture(layer: Layer): ImageBitmap? = logic.value?.get(layer.id)
    fun icon(layer: Layer): ImageVector? = layerIcon(layer)
}

class ToolBadgesHost {
    private val logic = Logic { rememberToolBadges() }
    val badges: List<String> get() = logic.value.orEmpty()
    fun start() { logic.start() }
    fun stop() = logic.stop()
}

class SmoothUpdatesHost(val state: EditorState) {
    private val scope = screenScope()
    val ai = AiTools(android.content.Desk.context, state, scope)
    val keeper = SmoothKeeper(android.content.Desk.context, state, ai)

    fun start() { scope.launch { keeper.watch() } }
    fun stop() = scope.cancel()
}

class ObjectImportHost(private val state: EditorState) {
    private val scope = screenScope()
    private val context = android.content.Desk.context
    var reading by mutableStateOf(false)
        private set
    var asking by mutableStateOf<Int?>(null)
        private set

    val askBody: String
        get() = asking?.let { context.getString(R.string.model_detail_ask_body, triangles(it), triangles(MODEL_TRIANGLE_BUDGET), triangles(MODEL_HIGH_DETAIL_BUDGET)) }.orEmpty()
    val keepLabel: String get() = context.getString(R.string.model_detail_keep, triangles(MODEL_TRIANGLE_BUDGET))
    val allowLabel: String get() = context.getString(R.string.model_detail_allow, triangles(MODEL_HIGH_DETAIL_BUDGET))

    fun stop() = scope.cancel()

    fun svg() = IosPick.files(listOf("image/svg+xml"), false) { uris ->
        uris.firstOrNull()?.let { uri ->
            scope.launch {
                reading = true
                try { state.importSvgFile(context, uri) } finally { reading = false }
            }
        }
    }

    fun model() = IosPick.files(listOf("*/*"), true) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            reading = true
            val (note, count) = try { importModel(context, state, uris) } finally { reading = false }
            if (count > MODEL_TRIANGLE_BUDGET && !ModelDetail.high) asking = count
            else note?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
        }
    }

    fun keep() { asking = null }

    fun allow() {
        val count = asking ?: return
        asking = null
        state.settings.highDetailModels = true
        if (count > MODEL_HIGH_DETAIL_BUDGET) Toast.makeText(context, context.getString(R.string.model_simplified, "$count", "$MODEL_HIGH_DETAIL_BUDGET"), Toast.LENGTH_LONG).show()
    }
}

class MidiHost(private val state: EditorState) {
    private val scope = screenScope()
    private val context = android.content.Desk.context
    var song by mutableStateOf<MidiSong?>(null)
        private set
    var message by mutableStateOf<Int?>(null)
        private set

    fun stop() = scope.cancel()

    fun pick() = IosPick.files(listOf("*/*"), false) { uris ->
        uris.firstOrNull()?.let { uri ->
            scope.launch {
                message = null
                song = null
                val loaded = loadMidi(context, uri)
                song = loaded.song
                message = loaded.message
            }
        }
    }

    fun place(track: Int?): Int = song?.let { state.markMidi(it, track) } ?: 0
}

class PresetHost(val state: EditorState) {
    private val scope = screenScope()
    private val context = android.content.Desk.context
    private val token = Any()
    private var keep = 0L
    private var box = IntSize.Zero
    private var player: Job? = null
    val store = PresetStore(context)
    val targets: Set<Long> = if (MultiSelect.active) MultiSelect.ids.toSet() else emptySet()
    val base: Layer? = (if (targets.isNotEmpty()) targets.firstOrNull() else state.selectedId)?.let { state.scene.layer(it) }
    var presets by mutableStateOf<List<SavedPreset>?>(null)
        private set
    var chosen by mutableStateOf<SavedPreset?>(null)
        private set
    var pos by mutableIntStateOf(0)
        private set
    var playing by mutableStateOf(false)
        private set
    private var shown: Layer? = base
    private var framed: app.absentmotion.model.Scene? = null
    val length: Int get() = ((shown?.endTime ?: 1) - (shown?.startTime ?: 0)).coerceAtLeast(1)
    val fps: Int get() = state.scene.fps
    val canSave: Boolean get() = targets.isEmpty() && base != null && app.absentmotion.editor.canSavePreset(base)

    fun start(layer: Long) {
        base ?: return
        keep = state.engine.output.layer
        state.engine.output.layer = layer
        scene()
        reload()
    }

    fun attach(width: Int, height: Int) {
        box = IntSize(width, height)
        state.engine.attachDesktop(token, box)
        view()
    }

    fun stop() {
        player?.cancel()
        scope.cancel()
        state.engine.detachDesktop(token)
        state.engine.output.layer = keep
        state.engine.setScene(state.scene)
        state.previewView?.let { state.engine.setView(it.copy(timeMs = state.timeMs)) }
    }

    private fun scene() {
        val layer = base ?: return
        val now = presetShown(layer, chosen)
        shown = now
        framed = presetScene(state, now).also(state.engine::setScene)
        view()
    }

    private fun view() {
        presetView(shown ?: return, framed ?: return, box, pos)?.let { state.engine.setView(it) }
    }

    fun reload() { scope.launch { presets = loadPresetList(store, context) } }

    fun choose(preset: SavedPreset) {
        chosen = preset
        pos = 0
        scene()
        play()
    }

    fun seek(to: Int) {
        player?.cancel()
        playing = false
        pos = to
        view()
    }

    fun toggle() { if (playing) { player?.cancel(); playing = false } else play() }

    private fun play() {
        player?.cancel()
        playing = true
        if (pos >= length) pos = 0
        val from = pos
        player = scope.launch {
            val clock = kotlin.coroutines.coroutineContext[androidx.compose.runtime.MonotonicFrameClock]!!
            val start = clock.withFrameNanos { it }
            while (true) {
                val next = from + ((clock.withFrameNanos { it } - start) / 1_000_000).toInt()
                if (next >= length) { pos = length; view(); playing = false; break }
                pos = next
                view()
            }
        }
    }

    fun apply() { chosen?.let { applyChosenPreset(state, context, it, targets) } }

    fun save(done: (SavedPreset?) -> Unit) {
        scope.launch {
            val saved = savePresetReported(state, store, context)
            presets = loadPresetList(store, context)
            done(saved)
        }
    }

    fun rename(id: String, title: String) { scope.launch { renamePresetReported(store, context, id, title); presets = loadPresetList(store, context) } }

    fun delete(id: String) {
        scope.launch {
            val removed = deletePresetReported(store, context, id)
            presets = loadPresetList(store, context)
            if (removed && chosen?.id == id) { chosen = null; pos = pos.coerceAtMost(((base?.endTime ?: 1) - (base?.startTime ?: 0)).coerceAtLeast(1)); scene() }
        }
    }

    fun load() = IosPick.files(listOf("*/*"), false) { uris ->
        uris.firstOrNull()?.let { uri -> scope.launch { app.absentmotion.ui.home.loadPresetsReported(context, uri) { reload() } } }
    }
}

class ProxyHost(private val uri: String) {
    private val logic = Logic { rememberProxied(uri) to rememberProxyMakeable(uri) }
    val proxied: Boolean get() = logic.value?.first == true
    val enabled: Boolean get() = logic.value?.let { it.first || it.second } != false

    fun start() { logic.start() }
    fun stop() = logic.stop()
    fun toggle() = toggleProxy(android.content.Desk.context, uri, proxied)
}

private var held = false

fun appHidden(hidden: Boolean) {
    if (hidden && !VideoProxies.paused) { VideoProxies.paused = true; held = true }
    else if (!hidden && held) { held = false; VideoProxies.paused = false }
}
