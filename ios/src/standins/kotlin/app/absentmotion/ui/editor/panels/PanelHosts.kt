package app.absentmotion.ui.editor.panels

import app.absentmotion.ios.fromSwift
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.ai.AiTools
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.KeyTarget
import app.absentmotion.editor.KeypadField
import app.absentmotion.editor.KeypadRequest
import app.absentmotion.editor.discardUntouchedAddedCrop
import app.absentmotion.editor.keepCopy
import app.absentmotion.editor.uncropped
import app.absentmotion.audio.gain
import app.absentmotion.audio.soundCollator
import app.absentmotion.engine.EngineThread
import app.absentmotion.fonts.FontChoices
import app.absentmotion.fonts.FontLibrary
import app.absentmotion.ios.Drawn
import app.absentmotion.ios.IosPick
import app.absentmotion.ios.Logic
import app.absentmotion.ios.picture
import platform.UIKit.UIImage
import app.absentmotion.ios.screenScope
import app.absentmotion.media.ModelFacts
import app.absentmotion.media.ModelMaterial
import app.absentmotion.media.copyModelPicture
import app.absentmotion.media.imageDeclaration
import app.absentmotion.model.CropBox
import app.absentmotion.model.CropSides
import app.absentmotion.model.CurvePoint
import app.absentmotion.model.Keyframe
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.SpriteFrame
import app.absentmotion.model.SpriteState
import app.absentmotion.model.XmlNode
import app.absentmotion.model.cropRatio
import app.absentmotion.model.curveSpan
import app.absentmotion.model.finiteFloat
import app.absentmotion.model.outline
import app.absentmotion.model.valueAt
import app.absentmotion.model.withMaterialPicture
import app.absentmotion.model.withSpriteStates
import app.absentmotion.model.spriteStates
import app.absentmotion.editor.setCrop
import app.absentmotion.ui.editor.volumeGestures
import app.absentmotion.ui.editor.drawVolumeSlider
import app.absentmotion.ui.editor.StripPicture
import app.absentmotion.ui.editor.frameNode
import app.absentmotion.ui.editor.rememberShapePicture
import app.absentmotion.ui.editor.videoStripPicture
import app.absentmotion.library.modelFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.roundToInt

class SpeedHost(val state: EditorState) {
    private val scope = screenScope()
    val ai = AiTools(android.content.Desk.context, state, scope)

    fun close() = scope.cancel()
}

class RemapGraphPad(val state: EditorState, density: Float) : Pad(density) {
    var remap by mutableStateOf<XmlNode?>(null)
    var keys by mutableStateOf<List<Keyframe>>(emptyList())
    var top by mutableFloatStateOf(0.1f)
    var length by mutableFloatStateOf(0f)
    var chosen by mutableIntStateOf(-1)
    var playhead by mutableStateOf<Float?>(null)
    var onPick: (Int?, Float) -> Unit = { _, _ -> }
    var onScrub: (Float) -> Unit = {}
    var onMove: (List<Keyframe>) -> Unit = {}
    var onDrop: () -> Unit = {}
    private val measurer = Drawn.measurer(density)
    private val labels = TextStyle(color = PanelCaption, fontSize = 9.sp)
    private var sampled: XmlNode? = null
    private var curve = FloatArray(0)

    init { pointer.listen { remapGraphGestures({ keys }, { top }, { i, u -> onPick(i, u) }, { onScrub(it) }, { onMove(it) }) { onDrop() } } }

    override fun draw(scope: DrawScope) {
        val node = remap ?: return
        if (node !== sampled) {
            curve = FloatArray(REMAP_SAMPLES + 1) { (node.valueAt(it / REMAP_SAMPLES.toFloat())?.finiteFloat() ?: 0f).coerceAtLeast(0f) }
            sampled = node
        }
        scope.drawRemapGraph(curve, keys, top, length, chosen.takeIf { it >= 0 }, playhead, measurer, labels)
    }
}

class CurveGraphPad(val state: EditorState, density: Float) : Pad(density) {
    var layer by mutableStateOf<Layer?>(null)
    var points by mutableStateOf<List<CurvePoint>>(emptyList())
    var chosen by mutableIntStateOf(-1)
    var tiles by mutableIntStateOf(6)
    var onPick: (Int?, Float) -> Unit = { _, _ -> }
    var onScrub: (Float) -> Unit = {}
    var onMove: (List<CurvePoint>?) -> Unit = {}
    var onDrop: (List<CurvePoint>) -> Unit = {}
    var onAdd: (Float) -> Unit = {}
    private var strip by mutableStateOf<StripPicture?>(null)
    private var stripFrom = 0
    private var stripMs = 1
    private val measurer = Drawn.measurer(density)
    private val labels = TextStyle(color = PanelCaption, fontSize = 9.sp)
    private var outlined: List<CurvePoint>? = null
    private var outline = emptyList<Pair<Float, Float>>()
    private var facts: CurveFacts? = null

    override val logic = Logic {
        val l = layer
        if (l == null) strip = null
        else {
            val ms = remember(l.node) { l.curveSpan().let { (it.endInclusive - it.start).roundToInt().coerceAtLeast(1) } }
            val flat = remember(l.node) { l.copy(node = l.node.withChild("speedMap", null).with("speed", null).with("endTime", "${l.startTime + ms}")) }
            strip = videoStripPicture(flat, state.scene, flat.startTime.toFloat(), flat.endTime.toFloat(), ms.toFloat() / tiles)
            stripFrom = flat.startTime
            stripMs = ms
        }
    }

    init { pointer.listen { curveGraphGestures({ points }, { i, u -> onPick(i, u) }, { onScrub(it) }, { onMove(it) }, { onDrop(it) }, { onAdd(it) }) { Drawn.buzz(state, it) } } }

    override fun draw(scope: DrawScope) {
        val l = layer ?: return
        scope.drawCurveStrip(strip, stripFrom, stripMs, tiles)
        if (outlined !== points) {
            outline = points.outline()
            outlined = points
        }
        val known = facts?.takeIf { it.layer.node === l.node } ?: CurveFacts(l).also { facts = it }
        scope.drawCurveGraph(outline, points, chosen.takeIf { it >= 0 }, known.playhead(state.sampleMs), measurer, labels)
    }
}

class VolumePad(val state: EditorState, density: Float) : Pad(density) {
    init { pointer.listen { volumeGestures(state) } }

    override fun draw(scope: DrawScope) = scope.drawVolumeSlider(((state.selected?.gain ?: 1f) * 100).roundToInt())
}

class CountPad(low: Int, high: Int, density: Float) : Pad(density) {
    var value by mutableIntStateOf(low)
    var onValue: (Int) -> Unit = {}
    var onEnd: () -> Unit = {}
    private val range = low to high

    init {
        pointer.listen { countTaps(range.first, range.second, { onValue(it) }) { onEnd() } }
        pointer.listen { countDrags(range.first, range.second, { onValue(it) }) { onEnd() } }
    }

    override fun draw(scope: DrawScope) = scope.drawCountSlider(value, range.first, range.second)
}

class JoystickPad(density: Float) : Pad(density) {
    var live by mutableStateOf(false)
    private var knobX by mutableFloatStateOf(0f)
    private var knobY by mutableFloatStateOf(0f)

    init { pointer.listen { joystickGestures { x, y -> knobX = x; knobY = y } } }

    override fun draw(scope: DrawScope) = scope.drawJoystick(live, knobX, knobY)
}

class SpriteTimePad(val state: EditorState, layer: Layer, recording: Boolean, last: Int, density: Float) : Pad(density) {
    var layer by mutableStateOf(layer)
    var recording by mutableStateOf(recording)

    init { pointer.listen { seekGestures(state, recording, last) } }

    override fun draw(scope: DrawScope) = scope.drawSpriteTime(state, layer, recording)
}

class FrameThumb(val layer: Layer, val frame: Int, val engine: EngineThread) {
    var picture by mutableStateOf<UIImage?>(null)
        private set
    private val logic = Logic {
        val inner = layer.nested?.node
        picture = if (inner == null) null else rememberShapePicture(frameNode(inner, frame), 0xFF000000.toInt(), engine)?.picture()
    }

    fun start() { logic.start() }
    fun stop() = logic.stop()
}

class ModelFactsHost(layer: Layer) {
    var layer by mutableStateOf(layer)
    var facts by mutableStateOf<ModelFacts?>(null)
        private set
    private val logic = Logic { facts = rememberModelFacts(layer) }

    fun picture(texture: Int): UIImage? = facts?.pictures?.getOrNull(texture)?.picture()

    fun start() { logic.start() }
    fun stop() = logic.stop()
}

class CropHost(val state: EditorState) {
    private val scope = screenScope()
    private var job: Job? = null
    private var made: Triple<Long, Int, (Scene) -> Scene>? = null

    fun sync(layerId: Long, index: Int, page: Int, playing: Boolean) {
        val change = if (index < 0) null else made?.takeIf { it.first == layerId && it.second == index }?.third ?: uncropped(layerId, index).also { made = Triple(layerId, index, it) }
        state.keyTarget = if (page == 0 && index >= 0) KeyTarget(PropRef.effect(index, "left"), "0.000000") else null
        state.previewChange = if (playing || page != 0 || index < 0) null else change
    }

    fun fit(ratio: Float?, page: Int, real: Boolean) {
        job?.cancel()
        job = null
        state.cropAspect = ratio
        if (ratio == null) return
        val id = state.selected?.id ?: return
        job = scope.launch {
            val q = state.engine.layerQuad(id, state.timeMs) ?: return@launch
            if (state.selectedId != id || state.cropAspect != ratio || state.cropPage != page) return@launch
            val w = hypot(q[2] - q[0], q[3] - q[1])
            val h = hypot(q[6] - q[0], q[7] - q[1])
            val box = CropBox.fit(cropRatio(ratio, w, h))
            if (real) state.realCropBox = box else state.setCrop(box)
        }
    }

    fun keypad(labels: Map<String, String>, box: CropBox, active: Int, real: Boolean) {
        val shown = List(4) { kotlin.math.round(box.side(it) * 1000f) / 10f }
        state.keypad = KeypadRequest(CropSides.mapIndexed { i, side -> KeypadField(labels[side] ?: side, shown[i], "%", 0f, 100f) }, active) { next ->
            val typed = box.typed(next.withIndex().filter { (i, v) -> v != shown[i] }.associate { (i, v) -> i to v / 100f })
            if (real) state.realCropBox = typed else state.setCrop(typed)
        }
    }

    fun labels(): Map<String, String> = state.engine.effects.value.find(app.absentmotion.model.CROP_ID)?.params?.associate { it.id to it.label }.orEmpty()

    fun close() {
        job?.cancel()
        job = null
        scope.cancel()
        state.previewChange = null
        state.keyTarget = null
        if (state.panel != EditorPanel.Crop && state.cropPage == 1) state.discardUntouchedAddedCrop()
    }
}

class FontAxesHost(val state: EditorState) {
    private val scope = screenScope()
    private val library = state.engine.fonts ?: FontLibrary(android.content.Desk.context)
    private var job: Job? = null
    private var shown: String? = null
    var choices by mutableStateOf<FontChoices?>(null)
        private set

    fun show(font: String) {
        if (shown == font && job != null) return
        shown = font
        job?.cancel()
        job = scope.launch { library.revision.collectLatest { choices = withContext(Dispatchers.IO) { library.choices(font) } } }
    }

    fun close() = scope.cancel()
}

class TexturesHost(val state: EditorState) {
    private val scope = screenScope()
    private val context = android.content.Desk.context

    fun replace(layer: Layer, index: Int) = IosPick.media(2, false) { uris -> if (uris.isNotEmpty()) add(layer, uris) { listOf(index to 0) } }

    fun addMissing(layer: Layer, materials: List<ModelMaterial>) = IosPick.media(2, true) { uris ->
        if (uris.isNotEmpty()) add(layer, uris) { names -> missingPictureMatches(materials.filter { it.missing(layer) }.map { it.index to it.picture.orEmpty() }, names) }
    }

    private fun add(layer: Layer, uris: List<android.net.Uri>, targets: (List<String>) -> List<Pair<Int, Int>>) {
        val dir = layer.node["src"]?.let(::modelFolder) ?: return
        val id = layer.id
        val src = layer.node["src"]
        scope.launch {
            val resolver = context.contentResolver
            val names = withContext(Dispatchers.IO) {
                uris.map { uri -> resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: uri.lastPathSegment ?: "picture.png" }
            }
            val pairs = targets(names)
            val stored = withContext(Dispatchers.IO) { pairs.map { it.second }.distinct().associateWith { copyModelPicture(resolver, dir, uris[it], names[it]) } }
            val placed = pairs.mapNotNull { (index, at) -> stored[at]?.let { index to it } }
            if (placed.isEmpty()) { Toast.makeText(context, context.getString(R.string.model_picture_failed), Toast.LENGTH_SHORT).show(); return@launch }
            state.edit { scene ->
                scene.update(id, state.sampleMs) { l ->
                    if (l.kind != "model" || l.node["src"] != src) l
                    else placed.fold(l) { next, (index, name) -> next.withMaterialPicture(index, name) }
                }
            }
            val count = placed.map { it.second }.distinct().size
            Toast.makeText(context, context.resources.getQuantityString(R.plurals.model_pictures_added, count, "$count", layer.label), Toast.LENGTH_SHORT).show()
        }
    }

    fun close() = scope.cancel()
}

@Throws(Exception::class)
suspend fun spritePicture(uri: String, side: Int): UIImage? = fromSwift { spriteImage(android.content.Desk.context, uri, side)?.picture() }

class SpriteHost(val state: EditorState) {
    private val scope = screenScope()
    private val context = android.content.Desk.context
    private var job: Job? = null
    var recording by mutableStateOf(false)
        private set

    fun toggle(id: Long) {
        if (recording) {
            recording = false
            job?.cancel()
            return
        }
        recording = true
        job = scope.launch { try { recordSprite(state, id) } finally { recording = false } }
    }

    fun reset() {
        recording = false
        job?.cancel()
    }

    private fun failed() = Toast.makeText(context, context.getString(R.string.sprite_import_failed), Toast.LENGTH_SHORT).show()

    private fun addFrames(layerId: Long, target: String, defaults: List<SpriteState>, media: List<MediaDeclaration>, frames: List<SpriteFrame>) {
        state.edit { scene ->
            media.fold(scene) { acc, m -> acc.withMedia(m) }.update(layerId, state.sampleMs) { l ->
                l.withSpriteStates(l.spriteStates.ifEmpty { defaults }.map { if (it.id == target) it.copy(frames = it.frames + frames) else it })
            }
        }
    }

    fun pickFrames(layerId: Long, target: String, defaults: List<SpriteState>) = IosPick.media(2, true) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val kept = uris.mapNotNull { uri -> imageDeclaration(context, uri)?.let { state.keepCopy(context, it) } }
            if (kept.isEmpty()) failed()
            else {
                val names = soundCollator()
                val sorted = kept.sortedWith { a, b -> names.compare(a.filename.ifEmpty { a.uri }, b.filename.ifEmpty { b.uri }) }
                addFrames(layerId, target, defaults, sorted, sorted.map { SpriteFrame(it.uri) })
            }
        }
    }

    fun pickSheet(done: (MediaDeclaration) -> Unit) = IosPick.media(2, false) { uris ->
        uris.firstOrNull()?.let { uri ->
            scope.launch {
                val declared = imageDeclaration(context, uri)
                if (declared == null) failed() else done(declared)
            }
        }
    }

    fun addSheet(media: MediaDeclaration, layerId: Long, target: String, defaults: List<SpriteState>, frames: List<SpriteFrame>) {
        if (frames.isNotEmpty()) scope.launch {
            val kept = state.keepCopy(context, media)
            addFrames(layerId, target, defaults, listOf(kept), frames)
        }
    }

    fun close() {
        job?.cancel()
        scope.cancel()
    }
}
