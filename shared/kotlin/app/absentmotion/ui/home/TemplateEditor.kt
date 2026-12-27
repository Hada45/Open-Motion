package app.absentmotion.ui.home

import androidx.compose.foundation.interaction.MutableInteractionSource
import app.absentmotion.ui.AppDialog
import app.absentmotion.globalState
import app.absentmotion.ui.theme.pressShape
import app.absentmotion.model.finiteDouble
import app.absentmotion.model.formatFloats
import app.absentmotion.model.withCopiedLayerIds
import app.absentmotion.i18n.Ltr
import app.absentmotion.platform.Uri
import app.absentmotion.platform.Toast
import app.absentmotion.platform.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import app.absentmotion.platform.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import app.absentmotion.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.absentmotion.engine.EngineThread
import app.absentmotion.engine.PreviewView
import app.absentmotion.library.AppSettings
import app.absentmotion.library.TemplateStore
import app.absentmotion.media.mediaDeclaration
import app.absentmotion.model.Layer
import app.absentmotion.model.loopStart
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.MediaFillMode
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.withPath
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.export.ExportIcons
import app.absentmotion.ui.editor.TimelineMath
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.adaptive.WideFrom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import app.absentmotion.ui.HoldName

private val Rounded = RoundedCornerShape(12.dp)
internal const val ReplaceHint = 1
internal const val ScaleHint = 2

object EmbedRequest {
    var templateId by globalState { mutableStateOf<String?>(null) }
}

fun app.absentmotion.editor.EditorState.embedTemplate(local: Scene, name: String) {
    val start = scene.frameStart(frame)
    val id = Layer.newId()
    val copied = local.withCopiedLayerIds().node
    val inner = copied.copy(children = copied.children.filterNot { it.name == "media" })
    val layer = Layer(XmlNode("embedScene", linkedMapOf("id" to "$id", "label" to local.title.ifBlank { name }, "startTime" to "$start", "endTime" to "${start + local.totalTime}"),
        listOf(XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(scene.width / 2f, scene.height / 2f, 0f)))))), inner)))
    edit { it.add(layer, local.media) }
    selectedId = id
}

private fun layersOf(scene: XmlNode, offset: Int = 0): Sequence<Pair<XmlNode, Int>> = scene.children.asSequence().filter { it.name in Scene.LAYER_TAGS }
    .flatMap { sequenceOf(it to offset) + (it.child("scene")?.let { inner -> layersOf(inner, offset + it.int("startTime", 0)) } ?: emptySequence()) }

private fun XmlNode.mapLayers(change: (XmlNode) -> XmlNode): XmlNode = copy(
    children = children.map { c ->
        if (c.name !in Scene.LAYER_TAGS) c else change(c).let { l -> l.child("scene")?.let { l.withChild("scene", it.mapLayers(change)) } ?: l }
    },
)

private fun XmlNode.int(name: String, default: Int) = this[name]?.toIntOrNull() ?: default

internal class Slot(val uri: String, val video: Boolean, val length: Int, val start: Int, val end: Int, val mode: MediaFillMode, val loop: Boolean)

internal class Choice(val media: MediaDeclaration?, val trim: Int, val mode: MediaFillMode)

internal class Trimming(val slot: Slot, val media: MediaDeclaration)

private fun XmlNode.span() = int("endTime", 0) - int("startTime", 0)

private fun XmlNode.sourceEnd() = app.absentmotion.model.VideoTiming(Layer(this)).mediaMs(span().toDouble()).roundToInt()

private fun XmlNode.sourceStart() = Layer(this).loopStart ?: int("inTime", 0)

internal fun slotsOf(scene: Scene): List<Slot> =
    layersOf(scene.node).filter { (it, _) -> it["fillType"] == "media" && (it["fillImage"] ?: it["fillVideo"]) != null }
        .sortedWith(compareBy({ (it, at) -> it.int("startTime", 0) + at }, { (it, at) -> it.int("endTime", 0) + at }))
        .groupBy { (it, _) -> it["fillImage"] ?: it["fillVideo"]!! }
        .map { (uri, pairs) ->
            val layers = pairs.map { it.first }
            val video = layers.first()["fillImage"] == null
            val length = if (video) layers.maxOf { minOf(it.int("outTime", Int.MAX_VALUE), it.sourceEnd()) } - layers.minOf { it.sourceStart() }
                else layers.maxOf { it.span() }
            Slot(uri, video, length, pairs.minOf { (it, at) -> it.int("startTime", 0) + at }, pairs.maxOf { (it, at) -> it.int("endTime", 0) + at },
                MediaFillMode.entries.firstOrNull { it.xml == layers.first()["mediaFillMode"] } ?: MediaFillMode.Fill, video && layers.any { it["loop"] == "true" })
        }

internal fun applied(template: Scene, slots: List<Slot>, choices: Map<String, Choice>): Scene {
    val byUri = slots.associateBy { it.uri }
    val minIns = slots.filter { it.uri in choices }.associate { slot ->
        slot.uri to layersOf(template.node).map { it.first }.filter { (it["fillImage"] ?: it["fillVideo"]) == slot.uri }.minOf { it.sourceStart() }
    }
    var node = template.node.mapLayers { l ->
        val uri = l["fillImage"] ?: l["fillVideo"]
        val slot = uri?.let(byUri::get)
        val choice = uri?.let(choices::get)
        if (slot != null && choice != null) swap(l, slot, choice, template.media(uri), minIns.getValue(uri)) else l
    }
    val replaced = choices.filterValues { it.media != null }.keys
    if (replaced.isNotEmpty()) {
        node = node.copy(children = node.children.filterNot { it.name == "media" && it["uri"] in replaced })
        var scene = Scene(node)
        for (slot in slots) choices[slot.uri]?.media?.let { scene = scene.withMedia(it) }
        return scene
    }
    return Scene(node)
}

private fun swap(layer: XmlNode, slot: Slot, choice: Choice, old: MediaDeclaration?, minIn: Int): XmlNode {
    var n = layer.with("mediaFillMode", choice.mode.xml)
    val media = choice.media ?: return n
    val video = media.type.startsWith("video/")
    n = n.with("fillImage", media.uri.takeUnless { video }).with("fillVideo", media.uri.takeIf { video })
    if (!video) {
        n = n.with("inTime", null).with("outTime", null).with("speed", null).with("loop", null).withChild("speedMap", null)
    } else {
        val length = layer.int("endTime", 0) - layer.int("startTime", 0)
        val wasVideo = layer["fillVideo"] != null
        val from = if (wasVideo) layer.int("inTime", 0) - minIn else 0
        val known = old?.let { (it.duration / 1000).toInt() }?.takeIf { it > 0 }
        val used = layer.sourceEnd().let { end -> known?.let { min(end, it) } ?: end }.coerceAtLeast(layer.int("inTime", 0))
        val to = if (wasVideo) layer.int("outTime", used) - minIn else length
        val duration = (media.duration / 1000).toInt()
        val start = if (duration < slot.length) min(from, duration) else from + choice.trim
        val end = if (duration < slot.length) min(to, duration) else to + choice.trim
        n = n.with("inTime", start.takeIf { it != 0 }?.toString()).with("outTime", "$end")
        n.child("speedMap")?.let { n = n.withChild("speedMap", it.keysShifted("t", (start - layer.int("inTime", 0)) * 1e6)) }
        if (layer["loopIn"] != null) n = n.with("loopIn", (layer.int("loopIn", 0) + start - layer.int("inTime", 0)).coerceIn(0, start).toString())
    }
    return turned(n, media.orientation - (old?.orientation ?: 0))
}

private fun XmlNode.keysShifted(attr: String, by: Double): XmlNode = copy(children = children.map { k ->
    k[attr]?.finiteDouble()?.takeIf { k.name == "kf" }?.let { k.with(attr, String.format(Locale.US, "%.6f", it + by)) } ?: k
})

private fun turned(node: XmlNode, degrees: Int): XmlNode {
    if (degrees % 360 == 0) return node
    val layer = Layer(node)
    var out = if (layer.keyframes(PropRef.Rotation).isEmpty()) layer.withTransform("rotation", layer.transform("rotation", 0f)[0] + degrees)
        else layer.copy(node = node.withPath("transform/rotation", layer.element(PropRef.Rotation)!!.keysShifted("v", degrees.toDouble())))
    val size = out.prop("size")
    if (degrees % 180 != 0 && out.shape == ".rect" && size != null && size.size >= 2) out = out.withProp("size", "vec2", size[1], size[0])
    return out.node
}

internal fun clipScene(media: MediaDeclaration, fps: Int): Scene {
    val turned = media.orientation == 90 || media.orientation == 270
    val duration = (media.duration / 1000).toInt()
    var layer = Layer(XmlNode("shape", linkedMapOf("id" to "1", "startTime" to "0", "endTime" to "$duration", "fillType" to "media",
        "fillVideo" to media.uri, "outTime" to "$duration", "mediaFillMode" to "fill", "s" to ".rect")))
    val w = if (turned) media.height else media.width
    val h = if (turned) media.width else media.height
    layer = layer.withTransform("location", w / 2f, h / 2f, 0f).withProp("size", "vec2", media.width / 2f, media.height / 2f)
    if (media.orientation != 0) layer = layer.withTransform("rotation", media.orientation.toFloat())
    return Scene.create("", w, h, fps, 0xFF000000.toInt()).add(layer, listOf(media))
}

internal enum class TemplatePick { Unreadable, Choose, Frozen, Trim }

internal fun templatePick(slot: Slot, media: MediaDeclaration?): TemplatePick {
    val duration = (media?.duration ?: -1) / 1000
    return when {
        media == null -> TemplatePick.Unreadable
        !media.type.startsWith("video/") -> TemplatePick.Choose
        !slot.loop && slot.length - 300 > duration -> TemplatePick.Frozen
        slot.length + 600 < duration -> TemplatePick.Trim
        else -> TemplatePick.Choose
    }
}

internal fun templateHint(trimming: Boolean, selected: Boolean, choices: Map<String, Choice>, hints: Int): Pair<Int, Int>? = when {
    trimming -> null
    selected && hints and ReplaceHint == 0 -> R.string.template_hint_replace to ReplaceHint
    choices.values.any { it.media != null } && hints and ScaleHint == 0 -> R.string.template_hint_scale to ScaleHint
    else -> null
}

internal fun templateView(time: Int, scene: Scene, width: Int, height: Int): PreviewView? {
    if (width <= 0) return null
    val fit = min(width.toFloat() / scene.width, height.toFloat() / scene.height)
    return PreviewView(time, fit, (width - scene.width * fit) / 2, (height - scene.height * fit) / 2, 0, -1)
}

internal fun trimStartAt(fraction: Float, duration: Int, needed: Int): Int = (fraction * duration - needed / 2f).roundToInt().coerceIn(0, (duration - needed).coerceAtLeast(0))

internal fun MediaFillMode.next(): MediaFillMode = MediaFillMode.entries[(ordinal + 1) % MediaFillMode.entries.size]

internal fun templateTimecode(ms: Int, fps: Int) = TimelineMath.timecode((ms * fps / 1000f).roundToInt(), fps)

internal suspend fun templatePlayback(
    engine: EngineThread, settings: AppSettings, from: Int, total: Int, playing: () -> Boolean, frame: suspend () -> Long, setPos: (Int) -> Unit, stop: () -> Unit,
) {
    val audio = engine.audio
    audio?.quality = settings.audioResampling
    val audible = audio?.play(from.toDouble()) == true
    val start = frame()
    try {
        while (true) {
            val now = frame()
            if (!playing()) break
            if (audible && audio.interrupted) { stop(); break }
            val next = if (audible) audio.positionMs()?.toInt()?.coerceAtLeast(from) ?: from else from + ((now - start) / 1_000_000).toInt()
            if (next >= total) { setPos(total); stop(); break }
            setPos(next)
        }
    } finally {
        audio?.stop()
    }
}

@Composable
fun TemplateEditor(templateId: String, engine: EngineThread, settings: AppSettings, onClose: () -> Unit, onContinue: (Scene) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loaded by produceState<Result<Scene?>?>(null, templateId) { value = Result.success(withContext(Dispatchers.IO) { TemplateStore(context).load(templateId) }) }
    val template = loaded?.getOrNull()
    if (template == null) {
        if (loaded == null) Box(Modifier.fillMaxSize().background(Am.TopBar).pointerInput(Unit) {}) else LaunchedEffect(Unit) {
            android.widget.Toast.makeText(context, context.getString(R.string.template_unreadable), android.widget.Toast.LENGTH_LONG).show()
            onClose()
        }
        return
    }
    val slots = remember(template) { slotsOf(template) }
    var choices by remember(templateId) { mutableStateOf<Map<String, Choice>>(emptyMap()) }
    var selected by remember(templateId) { mutableStateOf<Slot?>(null) }
    var trimming by remember(templateId) { mutableStateOf<Trimming?>(null) }
    var trimStart by remember(templateId) { mutableIntStateOf(0) }
    var asking by remember(templateId) { mutableIntStateOf(0) }
    var frozen by remember(templateId) { mutableStateOf(false) }
    var hints by remember(templateId) { mutableIntStateOf(settings.templateHints) }
    var playing by remember(templateId) { mutableStateOf(false) }
    var pos by remember(templateId) { mutableIntStateOf(0) }
    var box by remember(templateId) { mutableStateOf(IntSize.Zero) }
    val working = remember(template, slots, choices) { applied(template, slots, choices) }
    val clipScene = remember(trimming) { trimming?.let { clipScene(it.media, template.fps) } }
    val shown = clipScene ?: working
    val total = (if (trimming != null) shown.totalTime else template.totalTime).coerceAtLeast(1)
    val time = if (trimming != null) trimStart else pos
    val current by rememberUpdatedState(selected)

    fun choose(slot: Slot, media: MediaDeclaration, trim: Int) { choices = choices + (slot.uri to Choice(media, trim, choices[slot.uri]?.mode ?: slot.mode)) }
    val picker = app.absentmotion.platform.rememberMediaPicker { uri ->
        val slot = current
        if (uri == null || slot == null) return@rememberMediaPicker
        scope.launch {
            val media = mediaDeclaration(context, uri)
            when (templatePick(slot, media)) {
                TemplatePick.Unreadable -> Toast.makeText(context, app.absentmotion.ui.editor.mediaTroubleOf(context, uri) ?: context.getString(R.string.library_err_unsupported_type), Toast.LENGTH_SHORT).show()
                TemplatePick.Choose -> choose(slot, media!!, 0)
                TemplatePick.Frozen -> { frozen = true; choose(slot, media!!, 0) }
                TemplatePick.Trim -> { trimStart = 0; playing = false; trimming = Trimming(slot, media!!) }
            }
        }
    }

    BackHandler { if (trimming != null) trimming = null else if (choices.isEmpty()) onClose() else asking = 1 }
    LaunchedEffect(shown) { engine.setScene(shown) }
    DisposableEffect(Unit) { onDispose { engine.setPlaying(false) } }
    LaunchedEffect(playing) { engine.setPlaying(playing) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { playing = false }
    LaunchedEffect(time, shown, box) {
        templateView(time, shown, box.width, box.height)?.let(engine::setView)
    }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        if (pos >= total) pos = 0
        templatePlayback(engine, settings, pos, total, { playing }, { withFrameNanos { it } }, { pos = it }, { playing = false })
    }
    fun timecode(ms: Int) = templateTimecode(ms, template.fps)

    Box(Modifier.fillMaxSize().background(Am.TopBar).systemBarsPadding().pointerInput(Unit) {}, Alignment.TopCenter) {
    BoxWithConstraints(Modifier.then(if (app.absentmotion.ui.adaptive.deskLayout) Modifier.widthIn(max = 1280.dp) else Modifier).fillMaxSize()) {
    val wide = maxWidth >= WideFrom && maxWidth > maxHeight
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(16.dp))
        val clip = trimming
        if (clip == null) {
            TopBar(stringResource(R.string.template_use_title), ExportIcons.Back, stringResource(R.string.home_back), stringResource(R.string.template_next), { if (choices.isEmpty()) onClose() else asking = 1 }, { asking = 2 })
        } else {
            TopBar(stringResource(R.string.template_drag_to_select), HomeIcons.Close, stringResource(R.string.action_close), stringResource(R.string.done), { trimming = null }, {
                choose(clip.slot, clip.media, trimStart)
                trimming = null
            })
        }
        Spacer(Modifier.height(16.dp))
        val preview: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier.padding(horizontal = 16.dp).clip(Rounded).background(Am.PreviewBg).onSizeChanged { box = it }
            .clickable(enabled = clip == null) { playing = !playing }) {
            app.absentmotion.platform.SceneSurface(engine, 1, box, Modifier.fillMaxSize())
            if (clip == null && !playing) Box(Modifier.align(Alignment.Center).size(56.dp).clip(CircleShape).background(Color(0x66000000)), Alignment.Center) {
                Icon(ChromeIcons.Play, stringResource(R.string.template_play), Modifier.size(32.dp), tint = Color.White)
                HoldName(stringResource(R.string.template_play))
            }
            val hint = templateHint(clip != null, selected != null, choices, hints)?.let { (text, flag) -> stringResource(text) to flag }
            if (hint != null) Hint(hint.first, Modifier.align(Alignment.BottomCenter)) { hints = hints or hint.second; settings.templateHints = hints }
        }
        }
        val controls: @Composable () -> Unit = {
        Spacer(Modifier.height(12.dp))
        if (clip == null) {
            Ltr {
                Track(time.toFloat() / total, selected?.let { it.start.toFloat() / total to it.end.toFloat() / total }, Modifier.padding(horizontal = 16.dp)) {
                    playing = false
                    pos = (it * total).roundToInt()
                }
                Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
                    Text(timecode(pos), Modifier.weight(1f), color = Am.OnDarkDim, fontSize = 13.sp)
                    Text(timecode(total), color = Am.OnDarkDim, fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.media_slots), Modifier.padding(horizontal = 16.dp), color = Am.OnDark, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            LazyRow(Modifier.fillMaxWidth().height(96.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(slots, key = { _, s -> s.uri }) { _, slot ->
                    val choice = choices[slot.uri]
                    val uri = choice?.media?.uri ?: slot.uri
                    val video = choice?.media?.type?.startsWith("video/") ?: slot.video
                    val picture by produceState<ImageBitmap?>(null, uri, video) { value = app.absentmotion.platform.slotPicture(context, uri, video) }
                    SlotCell(
                        picture, slot === selected, choice?.mode ?: slot.mode,
                        onTap = {
                            if (slot === selected) picker.launch()
                            else { selected = slot; playing = false; pos = slot.start }
                        },
                        onScale = {
                            val next = (choice?.mode ?: slot.mode).next()
                            choices = choices + (slot.uri to Choice(choice?.media, choice?.trim ?: 0, next))
                        },
                    )
                }
            }
            Text(
                stringResource(if (selected == null) R.string.template_tap_to_pick else R.string.template_tap_to_swap),
                Modifier.fillMaxWidth().padding(vertical = 12.dp), color = Am.OnDarkDim, fontSize = 14.sp, textAlign = TextAlign.Center,
            )
        } else {
            val needed = clip.slot.length
            val duration = (clip.media.duration / 1000).toInt()
            Ltr {
                Track(0f, trimStart.toFloat() / duration to (trimStart + needed).toFloat() / duration, Modifier.padding(horizontal = 16.dp), window = true) {
                    trimStart = trimStartAt(it, duration, needed)
                }
            }
            Text(
                "${timecode(trimStart)} - ${timecode(trimStart + needed)}",
                Modifier.fillMaxWidth().padding(vertical = 12.dp), color = Am.OnDarkDim, fontSize = 14.sp, textAlign = TextAlign.Center,
            )
            if (!wide) Spacer(Modifier.height(166.dp))
        }
        }
        if (wide) Row(Modifier.weight(1f).fillMaxWidth()) {
            preview(Modifier.weight(0.6f).fillMaxHeight())
            Column(Modifier.weight(0.4f).fillMaxHeight().verticalScroll(rememberScrollState())) { controls() }
        } else {
            preview(Modifier.fillMaxWidth().weight(1f))
            controls()
        }
    }
    }
    }

    if (asking == 1) Ask(
        stringResource(R.string.template_leave_title), stringResource(R.string.template_leave_body),
        stringResource(R.string.template_keep_editing), { asking = 0 }, stringResource(R.string.template_exit), { asking = 0; onClose() },
    )
    if (asking == 2) Ask(
        stringResource(R.string.template_finish_title), stringResource(R.string.template_finish_body),
        stringResource(R.string.template_keep_editing_template), { asking = 0 }, stringResource(R.string.template_go_to_timeline), { asking = 0; playing = false; onContinue(working) },
    )
    if (frozen) AppDialog(
        onDismissRequest = { frozen = false }, title = { Text(stringResource(R.string.video_frozen)) },
        text = { Text(stringResource(R.string.your_video_ended_early_so_its)) },
        confirmButton = { DialogPill(stringResource(R.string.ok)) { frozen = false } },
        containerColor = Am.Field, titleContentColor = Am.OnDark, textContentColor = Am.OnDark,
    )
}

@Composable
private fun TopBar(title: String, icon: ImageVector, description: String, action: String, onBack: () -> Unit, onAction: () -> Unit) {
    val desk = app.absentmotion.platform.PlatformFeatures.desktop
    Box(Modifier.fillMaxWidth().height(48.dp)) {
        Box(Modifier.size(48.dp).deskPress(8.dp).clickable(onClick = onBack), Alignment.Center) { Icon(icon, description, Modifier.size(24.dp), tint = Am.OnDark); HoldName(description) }
        Text(title, Modifier.align(Alignment.Center).padding(horizontal = 92.dp), color = Am.OnDark, fontWeight = FontWeight.Bold, maxLines = 1,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(11.sp, if (desk) 18.sp else 22.sp, 0.5.sp))
        Box(Modifier.align(Alignment.CenterEnd).height(48.dp).deskPress(8.dp).clickable(onClick = onAction).padding(horizontal = 16.dp), Alignment.Center) {
            Text(action, color = Am.Accent, fontSize = if (desk) 15.sp else 18.sp, fontWeight = if (desk) FontWeight.Medium else null, maxLines = 1)
        }
    }
}

@Composable
private fun Hint(text: String, modifier: Modifier, onOk: () -> Unit) {
    Row(modifier.padding(12.dp).clip(Rounded).background(Am.Field).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f, fill = false), color = Am.OnDark, fontSize = 15.sp)
        DialogPill(stringResource(R.string.ok), Modifier.padding(6.dp), onClick = onOk)
    }
}

@Composable
private fun Track(progress: Float, lit: Pair<Float, Float>?, modifier: Modifier, window: Boolean = false, onSeek: (Float) -> Unit) {
    Canvas(
        modifier.fillMaxWidth().height(32.dp).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                if (size.width <= 0) return@awaitEachGesture
                val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                if (drag != null) {
                    onSeek((drag.position.x / size.width).coerceIn(0f, 1f))
                    horizontalDrag(drag.id) { change ->
                        onSeek((change.position.x / size.width).coerceIn(0f, 1f))
                        change.consume()
                    }
                } else {
                    val up = currentEvent.changes.firstOrNull { it.id == down.id }
                    if (up != null && !up.pressed && !up.isConsumed && (up.position - down.position).getDistance() <= viewConfiguration.touchSlop) {
                        up.consume()
                        onSeek((up.position.x / size.width).coerceIn(0f, 1f))
                    }
                }
            }
        },
    ) {
        drawRoundRect(Am.Button, Offset.Zero, size, CornerRadius(6.dp.toPx()))
        lit?.let { (a, b) ->
            drawRoundRect(Am.Accent.copy(alpha = if (window) 0.5f else 0.35f), Offset(a * size.width, 0f), Size(((b - a) * size.width).coerceAtLeast(2.dp.toPx()), size.height), CornerRadius(6.dp.toPx()))
        }
        if (!window) drawLine(Am.OnDark, Offset(progress * size.width, 0f), Offset(progress * size.width, size.height), 2.dp.toPx())
    }
}

@Composable
private fun SlotCell(picture: ImageBitmap?, selected: Boolean, mode: MediaFillMode, onTap: () -> Unit, onScale: () -> Unit) {
    Box(
        Modifier.size(96.dp).clip(Rounded).background(Color.Black).then(if (selected) Modifier.border(2.dp, Am.Accent, Rounded) else Modifier).handCursor().clickable(onClickLabel = stringResource(if (selected) R.string.template_replace else R.string.template_tap_to_pick), onClick = onTap),
    ) {
        picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (selected) Box(Modifier.align(Alignment.Center).size(40.dp).clip(CircleShape).background(Color(0x99000000)), Alignment.Center) {
            Icon(HomeIcons.Replace, stringResource(R.string.template_replace), Modifier.size(24.dp), tint = Color.White)
        }
        if (selected) HoldName(stringResource(R.string.template_replace))
        val press = remember { MutableInteractionSource() }
        Box(Modifier.align(Alignment.TopEnd).size(44.dp).clickable(press, null, onClick = onScale), Alignment.Center) {
            Box(Modifier.size(28.dp).pressShape(press, CircleShape).background(Color(0x99000000)), Alignment.Center) {
                Icon(when (mode) { MediaFillMode.Fill -> HomeIcons.CropFill; MediaFillMode.Fit -> HomeIcons.CropFit; MediaFillMode.Stretch -> HomeIcons.CropStretch }, stringResource(R.string.template_scale), Modifier.size(20.dp), tint = Color.White)
            }
            HoldName(stringResource(R.string.template_scale))
        }
    }
}

@Composable
private fun Ask(title: String, body: String, stay: String, onStay: () -> Unit, go: String, onGo: () -> Unit) {
    AppDialog(
        onDismissRequest = onStay, title = { Text(title) }, text = { Text(body) },
        confirmButton = { DialogPill(go, onClick = onGo) },
        dismissButton = { DialogPill(stay, primary = false, editor = true, onClick = onStay) },
        containerColor = Am.Field, titleContentColor = Am.OnDark, textContentColor = Am.OnDark,
    )
}
