package app.absentmotion.editor

import app.absentmotion.R
import app.absentmotion.globalState
import app.absentmotion.i18n.AppText
import app.absentmotion.platform.Color
import app.absentmotion.platform.Matrix
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.model.BrushLook
import app.absentmotion.model.BrushPreset
import app.absentmotion.model.Contour
import app.absentmotion.model.DrawTool
import app.absentmotion.model.Handle
import app.absentmotion.model.Layer
import app.absentmotion.model.Pt
import app.absentmotion.model.Scene
import app.absentmotion.model.StrokeTarget
import app.absentmotion.model.XmlNode
import app.absentmotion.model.asPoints
import app.absentmotion.model.outlineShape
import app.absentmotion.model.contours
import app.absentmotion.model.pointsLoseAnimation
import app.absentmotion.model.formatColor
import app.absentmotion.model.formatFloats
import app.absentmotion.model.brushMaskInverted
import app.absentmotion.model.brushMaskOn
import app.absentmotion.model.copyLayers
import app.absentmotion.model.hasBrushMask
import app.absentmotion.model.maskable
import app.absentmotion.model.paintable
import app.absentmotion.model.pinnedPath
import app.absentmotion.model.withBrushMask
import app.absentmotion.model.parseSvgPath
import app.absentmotion.model.strokes
import app.absentmotion.model.withContours
import app.absentmotion.model.withHoles
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan
import kotlin.random.Random

sealed class DrawingMode(val layerId: Long, val created: Boolean) {
    abstract val handlesCode: Int
    internal var added: Scene? = null
    var seen by mutableStateOf<FloatArray?>(null)
}

internal fun DrawingMode.screenMatrix(scene: Scene, timeMs: Int): Matrix? =
    seen?.let { Matrix().apply { setValues(it.copyOf(9)) } } ?: scene.worldMatrix(layerId, timeMs)

enum class Pressure { Off, Stylus, Speed }

class BrushSettings(width: Float) {
    var width by mutableFloatStateOf(width)
    var hardness by mutableFloatStateOf(1f)
    var smoothing by mutableFloatStateOf(0f)
}

internal val BrushWidths = intArrayOf(1, 2, 3, 4, 5, 6, 8, 10, 12, 14, 16, 18, 20, 24, 28, 32, 36, 40, 48, 56, 64, 72, 80, 96, 112, 128, 160, 192, 224, 256, 300)

private object DrawingDefaults {
    var tool = DrawTool.Pen
    var color = 0xFFE53935.toInt()
    val brush = BrushSettings(10f)
    val eraser = BrushSettings(10f)
    var penPressure by globalState { mutableStateOf(Pressure.Off) }
    var brushPressure by globalState { mutableStateOf(Pressure.Stylus) }
    var wholeStrokes by globalState { mutableStateOf(false) }
    var preset by globalState { mutableStateOf(BrushPreset.Classic) }
    var look by globalState { mutableStateOf<BrushLook?>(null) }
    var smartMask by globalState { mutableStateOf(false) }
    var custom by globalState { mutableStateOf<app.absentmotion.brushes.CustomBrush?>(null) }
}

class FreehandMode(layerId: Long, created: Boolean, val target: StrokeTarget = StrokeTarget.Drawing, val returnTo: StrokeTarget? = null) : DrawingMode(layerId, created) {
    var tool by mutableStateOf(DrawingDefaults.tool)
        private set
    var color by mutableIntStateOf(DrawingDefaults.color)
        private set
    var settingsOpen by mutableStateOf(false)
    var colourOpen by mutableStateOf(false)
    var eyedropper by mutableStateOf(false)
    var layersOpen by mutableStateOf(false)
    var brushesOpen by mutableStateOf(false)

    val settings: BrushSettings get() = if (tool == DrawTool.Eraser) DrawingDefaults.eraser else DrawingDefaults.brush
    val width: Float get() = settings.width

    var pressure: Pressure
        get() = when (tool) { DrawTool.Pen -> DrawingDefaults.penPressure; DrawTool.Brush -> DrawingDefaults.brushPressure; else -> Pressure.Off }
        set(value) { if (tool == DrawTool.Pen) DrawingDefaults.penPressure = value else if (tool == DrawTool.Brush) DrawingDefaults.brushPressure = value }

    var wholeStrokes: Boolean
        get() = DrawingDefaults.wholeStrokes
        set(value) { DrawingDefaults.wholeStrokes = value }

    val preset: BrushPreset get() = DrawingDefaults.preset

    var look: BrushLook?
        get() = DrawingDefaults.look
        set(value) { DrawingDefaults.look = value }

    val strokeLook: BrushLook? get() = if (tool == DrawTool.Brush) look else null

    var smart: Boolean
        get() = target == StrokeTarget.Mask && DrawingDefaults.smartMask
        set(value) { DrawingDefaults.smartMask = value }

    val smartStroke: Boolean get() = smart && (tool == DrawTool.Brush || tool == DrawTool.Eraser && !wholeStrokes)

    val custom: app.absentmotion.brushes.CustomBrush? get() = DrawingDefaults.custom

    val brushImages: Map<String, String>
        get() = strokeLook?.takeIf { it.tip != null || it.texture != null }?.let { custom?.images }.orEmpty()

    fun choose(preset: BrushPreset) {
        DrawingDefaults.smartMask = false
        DrawingDefaults.custom = null
        DrawingDefaults.preset = preset
        DrawingDefaults.look = preset.look
        DrawingDefaults.brush.hardness = preset.hardness
    }

    fun choose(brush: app.absentmotion.brushes.CustomBrush) {
        DrawingDefaults.smartMask = false
        DrawingDefaults.custom = brush
        DrawingDefaults.look = brush.look
        DrawingDefaults.brush.hardness = brush.hardness
        pick(DrawTool.Brush)
    }

    val savedTool: DrawTool get() = if (tool == DrawTool.Pen && pressure != Pressure.Off) DrawTool.Brush else tool

    fun pick(tool: DrawTool) { this.tool = tool; DrawingDefaults.tool = tool }
    fun resize(width: Float) { settings.width = width }
    fun recolour(color: Int) { this.color = color; DrawingDefaults.color = color }
    fun opacity(alpha: Float) = recolour((color and 0xFFFFFF) or ((alpha.coerceIn(0f, 1f) * 255).roundToInt() shl 24))

    fun stepSize(up: Boolean) {
        val index = BrushWidths.indexOfLast { it <= width }.coerceAtLeast(0)
        resize(BrushWidths[(index + if (up) 1 else -1).coerceIn(0, BrushWidths.lastIndex)].toFloat())
    }

    fun stepHardness(up: Boolean) { settings.hardness = ((settings.hardness * 10).roundToInt() + if (up) 1 else -1).coerceIn(0, 10) / 10f }

    override val handlesCode: Int get() = -11
}

class PointMode(layerId: Long, created: Boolean, val vector: Boolean) : DrawingMode(layerId, created) {
    var contour by mutableIntStateOf(0)
    var point by mutableIntStateOf(0)
    var handle by mutableStateOf(Handle.Main)

    var angleLock by mutableStateOf(false)
    var distanceLock by mutableStateOf(true)

    var ghost by mutableStateOf<Pt?>(null)
    var curveAt by mutableFloatStateOf(0.5f)

    var previewScale by mutableFloatStateOf(1f)

    var holding by mutableStateOf(false)

    override val handlesCode: Int
        get() = app.absentmotion.model.POINT_EDIT or (contour.coerceIn(0, 127) shl 20) or (point.coerceIn(0, 0xffff) shl 4) or (if (holding) 8 else 0) or handle.ordinal
}

private fun EditorState.newLayer(name: String, tag: String, fill: String, color: Int, children: List<XmlNode>): Layer {
    val number = (scene.layers.mapNotNull { l -> l.label.removePrefix("$name ").toIntOrNull().takeIf { l.label.startsWith("$name ") } }.maxOrNull() ?: 0) + 1
    val id = Layer.newId()
    val node = XmlNode(
        tag,
        linkedMapOf(
            "id" to "$id", "label" to "$name $number",
            "startTime" to "${scene.frameStart(frame)}", "endTime" to "${scene.endTimeFor(frame, settings.defaultLayerDuration * 1000)}",
            "fillType" to fill,
        ),
        listOf(XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(scene.width / 2f, scene.height / 2f, 0f))))))) +
            (if (fill == "color") listOf(XmlNode("fillColor", mapOf("value" to formatColor(color)))) else emptyList()) + children,
    )
    return Layer(node)
}

private fun EditorState.enter(layer: Layer, mode: DrawingMode, created: Boolean) {
    if (created) { edit { it.add(layer) }; mode.added = scene }
    else if (sampleMs !in layer.startTime..layer.endTime) frame = scene.firstShownFrame(layer.startTime)
    selectedId = layer.id
    playing = false
    addOpen = false
    easingOpen = false
    valueCurveOpen = false
    panel = EditorPanel.Tools
    drawing = mode
    if (mode is PointMode) keyTarget = KeyTarget(app.absentmotion.model.PathRef, "", "path")
}

fun EditorState.startFreehand() {
    val layer = newLayer(AppText.get(R.string.model_layer_drawing), "drawing", "none", 0, emptyList())
    enter(layer, FreehandMode(layer.id, created = true), created = true)
}

fun EditorState.editDrawing() {
    val layer = selected?.takeIf { it.kind == "drawing" } ?: return
    enter(layer, FreehandMode(layer.id, created = false), created = false)
}

fun EditorState.paintOnLayer() {
    val layer = selected?.takeIf { it.paintable } ?: return
    enter(layer, FreehandMode(layer.id, created = false, target = StrokeTarget.Paint), created = false)
}

fun EditorState.maskBrush() {
    val layer = selected?.takeIf { it.maskable } ?: return
    enter(layer, FreehandMode(layer.id, created = false, target = StrokeTarget.Mask), created = false)
}

internal val Layer.ownTarget: StrokeTarget? get() = when {
    kind == "drawing" -> StrokeTarget.Drawing
    paintable -> StrokeTarget.Paint
    else -> null
}

fun EditorState.toggleMaskBrush() {
    val mode = drawing as? FreehandMode ?: return
    val layer = scene.layer(mode.layerId) ?: return
    if (mode.target != StrokeTarget.Mask) {
        if (layer.maskable) drawing = FreehandMode(mode.layerId, mode.created, StrokeTarget.Mask, mode.target).also { it.added = mode.added }
        return
    }
    val back = mode.returnTo ?: layer.ownTarget ?: return leaveDrawing()
    drawing = FreehandMode(mode.layerId, mode.created, back).also { it.added = mode.added }
}

fun EditorState.drawOnLayer(id: Long) {
    val mode = drawing as? FreehandMode ?: return
    if (id == mode.layerId) return
    val layer = scene.layer(id) ?: return
    val target = if (mode.target == StrokeTarget.Mask && layer.maskable) StrokeTarget.Mask else layer.ownTarget ?: StrokeTarget.Mask.takeIf { layer.maskable } ?: return
    leaveDrawing()
    selectedId = id
    when (target) {
        StrokeTarget.Drawing -> editDrawing()
        StrokeTarget.Paint -> paintOnLayer()
        StrokeTarget.Mask -> maskBrush()
    }
}

fun EditorState.switchBrushMask(id: Long) = edit { it.update(id) { layer -> layer.withBrushMask(on = !layer.brushMaskOn) } }

fun EditorState.cutBrushMask(id: Long) {
    val layer = scene.layer(id)?.takeIf { it.hasBrushMask } ?: return
    val piece = copyLayers(listOf(scene.pinnedPath(layer)), preserveOutsideParents = true, newId = scene.freeLayerIds()).single()
        .withLabel(AppText.get(R.string.edit_layer_copy_name, layer.label)).withBrushMask(on = true, invert = !layer.brushMaskInverted)
    edit { it.update(id) { l -> l.withBrushMask(on = true) }.addAbove(piece, id) }
    if (drawing?.layerId == id) leaveDrawing()
    selectedId = piece.id
}

fun EditorState.startVectorDrawing() {
    val colour = Color.rgb(Random.nextInt(200) + 55, Random.nextInt(200) + 55, Random.nextInt(200) + 55)
    val layer = newLayer(AppText.get(R.string.shape_name_shape), "shape", "color", colour, listOf(XmlNode("path", mapOf("d" to ""))))
    enter(layer, PointMode(layer.id, created = true, vector = true).apply { point = -1; handle = Handle.Add }, created = true)
}

fun EditorState.editPoints() {
    val layer = selected ?: return
    val contours = layer.contours ?: return
    enter(layer, PointMode(layer.id, created = false, vector = false).apply { if (contours.none { it.knots.isNotEmpty() }) { point = -1; handle = Handle.Add } }, created = false)
}

internal fun EditorState.dropsOnLeave(mode: DrawingMode): Boolean {
    val layer = scene.layer(mode.layerId) ?: return false
    return mode.created && when (mode) {
        is FreehandMode -> layer.strokes.isNullOrEmpty()
        is PointMode -> layer.contours?.all { it.knots.isEmpty() } == true
        is TrackMode, is FaceMode -> false
    }
}

fun EditorState.leaveDrawing() {
    val mode = drawing ?: return
    drawing = null
    easingOpen = false
    valueCurveOpen = false
    if (mode is PointMode && keyTarget?.ref == app.absentmotion.model.PathRef) keyTarget = null
    endGesture()
    if (dropsOnLeave(mode)) {
        if (!forgetEdit(mode.added)) edit { it.remove(mode.layerId) }
        if (selectedId == mode.layerId) selectedId = null
    }
    if (mode is TrackMode) {
        mode.job?.cancel()
        mode.apply?.targetId?.takeIf { scene.layer(it) != null }?.let { selectedId = it }
    }
    if (mode is FaceMode) {
        mode.job?.cancel()
        previewChange = null
        return
    }
    panel = EditorPanel.Tools
}

fun EditorState.convertToPoints(): Boolean {
    val id = selectedId ?: return false
    val layer = selected ?: return false
    if (layer.kind != "shape" || layer.shape.isEmpty() && layer.outlineShape == null) return false
    val before = scene
    edit { s -> s.update(id, sampleMs, drawn = true) { it.asPoints() ?: it } }
    return scene.node !== before.node
}

fun EditorState.requestPoints(enter: Boolean) {
    val layer = selected ?: return
    val run = {
        convertToPoints()
        if (enter) editPoints()
    }
    if (layer.pointsLoseAnimation) pointsAsk = run else run()
}

suspend fun EditorState.convertToOutline() {
    val layer = selected ?: return
    if (layer.kind == "shape") {
        requestPoints(enter = false)
        return
    }
    if (layer.kind != "text") return
    val document = scene
    val svg = engine.layerOutline(layer.id, timeMs) ?: return
    if (scene != document) return
    val parsed = parseSvgPath(svg)
    if (parsed.none { it.knots.isNotEmpty() }) return
    val contours = parsed.withHoles()
    val catalog = engine.effects.value
    edit { s ->
        s.update(layer.id) { l ->
            val keep = l.node.children.filter { child ->
                child.name != "path" && child.name != "content" && child.name != "property" &&
                    !(child.name == "effect" && (child.attrs["id"] == app.absentmotion.compat.ForeignEffectIds.TEXT_SPACING || catalog.find(child.attrs["id"] ?: "")?.category == "text"))
            }
            val attrs = l.node.attrs - setOf("s", "size", "font", "wrapWidth", "align")
            l.copy(node = l.node.copy(name = "shape", attrs = if ("label" in attrs) attrs else attrs + ("label" to l.label), children = keep)).withContours(contours)
        }
    }
}

fun Scene.worldMatrix(id: Long, timeMs: Int): Matrix? {
    fun effective(l: Layer, depth: Int): FloatArray {
        val c = floatArrayOf(l.location[0], l.location[1], l.pivot[0], l.pivot[1], l.scale[0], l.scale[1], l.transform("rotation", 0f)[0])
        val parent = l.node["parent"]?.toLongOrNull()?.takeIf { it != l.id }?.let { layerAt(it, timeMs) }
        if (parent == null || depth >= 16) return c
        val p = effective(parent, depth + 1)
        val vx = c[0] * p[4]
        val vy = c[1] * p[5]
        val a = Math.toRadians(p[6].toDouble())
        val rx = (vx * cos(a) - vy * sin(a)).toFloat()
        val ry = (vx * sin(a) + vy * cos(a)).toFloat()
        c[0] = p[0] + rx
        c[1] = p[1] + ry
        c[4] *= p[4]; c[5] *= p[5]; c[6] += p[6]
        return c
    }
    val layer = layerAt(id, timeMs) ?: return null
    val e = effective(layer, 0)
    val skew = layer.transform("skew", 0f, 0f)
    return Matrix().apply {
        setTranslate(e[0], e[1])
        preRotate(e[6])
        preSkew(tan(skew[0]), tan(skew[1]))
        preScale(e[4], e[5])
        preTranslate(-e[2], -e[3])
    }
}

internal fun Matrix.map(p: Pt): Pt = floatArrayOf(p.x, p.y).also { mapPoints(it) }.let { Pt(it[0], it[1]) }

internal fun FloatArray.projected(p: Pt): Pt? {
    val w = this[6] * p.x + this[7] * p.y + this[8]
    if (!(w > 0f)) return null
    return Pt((this[0] * p.x + this[1] * p.y + this[2]) / w, (this[3] * p.x + this[4] * p.y + this[5]) / w).takeIf { it.x.isFinite() && it.y.isFinite() }
}

internal fun Matrix.unmapVector(v: Pt): Pt {
    val inverse = Matrix()
    if (!invert(inverse)) return v
    return floatArrayOf(v.x, v.y).also { inverse.mapVectors(it) }.let { Pt(it[0], it[1]) }
}

internal fun Matrix.inverseMap(p: Pt): Pt {
    val inverse = Matrix()
    if (!invert(inverse)) return p
    return inverse.map(p)
}

internal fun List<Contour>.withEmptyTail(selected: Int): List<Contour> =
    if (selected >= size) this + List(selected - size + 1) { Contour(emptyList(), closed = false) } else this
