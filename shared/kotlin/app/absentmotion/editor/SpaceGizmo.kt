package app.absentmotion.editor

import app.absentmotion.engine.SpaceEye
import app.absentmotion.engine.SpaceView
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.lookAt
import app.absentmotion.model.orbits
import app.absentmotion.ui.editor.livePanel
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

enum class SpaceTool { Move, Turn, Size }

class SpaceDrag(val axis: Int, val value: Float)

private val Ways = listOf(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, -1f, 0f), floatArrayOf(0f, 0f, -1f))
private const val RING = 48

class SpaceGizmo(private val eye: SpaceEye, val at: FloatArray, val length: Float, val tool: SpaceTool, private val own: List<FloatArray>) {
    val axes: List<Int> = if (tool == SpaceTool.Size) listOf(0, 1) else listOf(0, 1, 2)

    fun way(axis: Int): FloatArray = if (tool == SpaceTool.Size) own[axis].let { v -> if (axis == 1) FloatArray(3) { -v[it] } else v } else Ways[axis]

    private fun point(axis: Int, far: Float): FloatArray? = way(axis).let { v -> eye.seen(FloatArray(3) { at[it] + v[it] * far }) }

    val middle: FloatArray? get() = eye.seen(at)

    fun tip(axis: Int): FloatArray? = if (tool == SpaceTool.Turn) null else {
        val from = middle
        val to = point(axis, length)
        to?.takeIf { from != null && hypot(it[0] - from[0], it[1] - from[1]) > length * eye.scaleAt(at) * 0.15f }
    }

    fun ring(axis: Int): List<FloatArray> {
        val v = Ways[axis]
        val a = Ways[(axis + 1) % 3]
        val b = floatArrayOf(v[1] * a[2] - v[2] * a[1], v[2] * a[0] - v[0] * a[2], v[0] * a[1] - v[1] * a[0])
        return (0..RING).mapNotNull { i ->
            val turn = 2 * PI * i / RING
            eye.seen(FloatArray(3) { at[it] + length * (a[it] * cos(turn) + b[it] * sin(turn)).toFloat() })
        }
    }

    fun grab(x: Float, y: Float, reach: Float): Int {
        val near = axes.mapNotNull { axis ->
            val far = if (tool == SpaceTool.Turn) ring(axis).minOfOrNull { hypot(it[0] - x, it[1] - y) } else tip(axis)?.let { hypot(it[0] - x, it[1] - y) }
            far?.takeIf { it < reach * (if (tool == SpaceTool.Turn) 0.7f else 1f) }?.let { axis to it }
        }
        return near.minByOrNull { it.second }?.first ?: -1
    }

    fun moved(axis: Int, fromX: Float, fromY: Float, toX: Float, toY: Float): Float? {
        val a = eye.along(at, way(axis), fromX, fromY) ?: return null
        return (eye.along(at, way(axis), toX, toY) ?: return null) - a
    }

    fun turned(axis: Int, fromX: Float, fromY: Float, toX: Float, toY: Float): Float? = eye.turned(at, Ways[axis], length, fromX, fromY, toX, toY)

    fun sized(axis: Int, fromX: Float, fromY: Float, toX: Float, toY: Float): Float? {
        val a = eye.along(at, way(axis), fromX, fromY)?.takeIf { abs(it) > length * 0.2f } ?: return null
        return ((eye.along(at, way(axis), toX, toY) ?: return null) / a).coerceAtLeast(0.01f)
    }
}

internal const val SPACE_TURN_STEP = 15f
internal const val SPACE_MOVE_STEP = 10f
internal const val SPACE_SIZE_STEP = 0.1f

internal fun stepped(value: Float, step: Float): Float = (value / step).roundToInt() * step

internal fun Scene.draggedAlong(layer: Layer, timeMs: Int, axis: Int, by: Float, snap: Boolean): Pair<Layer, Float> {
    val from = standing(layer, timeMs)[axis]
    val way = Ways[axis][axis]
    val to = (from + way * by).let { if (snap) stepped(it, SPACE_MOVE_STEP) else it }
    return steppedInSpace(layer, timeMs, FloatArray(3) { if (it == axis) to - from else 0f }) to to
}

internal fun Scene.draggedAround(layer: Layer, timeMs: Int, axis: Int, by: Float, snap: Boolean): Pair<Layer, Float> {
    val turn = if (snap) stepped(by, SPACE_TURN_STEP) else by
    return turnedInSpace(layer, timeMs, axis, turn * Ways[axis][axis]) to turn
}

internal fun Layer.draggedWide(axis: Int, factor: Float, snap: Boolean): Pair<Layer, Float> {
    val from = scale
    val to = (from[axis] * factor).let { if (snap) stepped(it, SPACE_SIZE_STEP) else it }
    return withTransform("scale", if (axis == 0) to else from[0], if (axis == 1) to else from[1]) to to
}

private const val FLOOR_FAR = 12f

suspend fun EditorState.placeOnFloor() {
    val layer = selected ?: return
    val document = scene
    val time = sampleMs
    val at = document.standing(layer, time)
    val middle = document.height / 2f
    suspend fun low(side: Float): Float? =
        engine.layerBounds(layer.id, time, SpaceView(side, 0f, FLOOR_FAR, at[0] - document.width / 2f, middle, at[2]))?.let { it[3] - middle }
    val low = listOf(90f, 0f).firstNotNullOfOrNull { side -> listOfNotNull(low(side), low(side - 180f)).takeIf { it.size == 2 } } ?: return
    if (scene.node !== document.node || low.any { abs(it) < 0.01f }) return
    val by = 2 * FLOOR_FAR / (1 / low[0] + 1 / low[1])
    if (by.isFinite() && abs(by) > 0.05f) editSelected { scene.steppedInSpace(it, time, floatArrayOf(0f, -by, 0f)) }
}

val EditorState.standsInSpace: Boolean get() = selected?.let { it.kind != "camera" && it.kind != "light" && it.kind != "audio" } == true

fun EditorState.seeFromCamera() {
    val camera = scene.viewedCamera(sampleMs) ?: return
    turnSpace { scene.fromCamera(camera, sampleMs) }
}

val EditorState.hasSpaceCamera: Boolean get() = scene.viewedCamera(sampleMs) != null

val EditorState.gizmoShown: Boolean
    get() = spaceView != null && !playing && drawing == null && MultiSelect.ids.isEmpty() && livePanel !in GizmoHidden && turner == null && layerPoints == null &&
        selected?.let { it.kind != "audio" && !it.orbits && (spaceTool != SpaceTool.Turn || it.turnsInSpace) && (spaceTool != SpaceTool.Size || standsInSpace) } == true

val EditorState.spaceDragText: String?
    get() = spaceDrag?.let { drag ->
        val name = "XYZ"[drag.axis]
        when (spaceTool) {
            SpaceTool.Move -> "$name ${drag.value.roundToInt()}"
            SpaceTool.Turn -> "$name ${drag.value.roundToInt()}\u00B0"
            SpaceTool.Size -> "$name ${(drag.value * 100).roundToInt()} %"
        }
    }

private val GizmoHidden = setOf(EditorPanel.Crop, EditorPanel.EditText, EditorPanel.ColorFill)

internal fun EditorState.gizmo(length: Float): SpaceGizmo? {
    val space = spaceView?.takeIf { gizmoShown } ?: return null
    val layer = selected ?: return null
    val at = scene.standing(layer, sampleMs)
    val eye = SpaceEye(space, scene.width, scene.height)
    if (eye.seen(at) == null) return null
    return SpaceGizmo(eye, at, length / eye.scaleAt(at), spaceTool, scene.axesOf(layer, sampleMs))
}

internal fun Scene.fromCamera(camera: Layer, timeMs: Int): SpaceView {
    val at = standing(camera, timeMs)
    val ahead = axesOf(camera, timeMs)[2]
    val pitch = asin(ahead[1].toDouble().coerceIn(-1.0, 1.0)).coerceIn(-85 * PI / 180, 85 * PI / 180)
    val yaw = atan2(-ahead[0].toDouble(), ahead[2].toDouble())
    val far = max(width, height) / (2 * tan(PI / 6))
    val way = doubleArrayOf(-sin(yaw) * cos(pitch), sin(pitch), cos(yaw) * cos(pitch))
    return SpaceView(
        Math.toDegrees(yaw).toFloat(), Math.toDegrees(pitch).toFloat(), 1f,
        (at[0] + far * way[0] - width / 2f).toFloat(), (at[1] + far * way[1] - height / 2f).toFloat(), (at[2] + far * way[2]).toFloat(),
    )
}

internal val Layer.turnsInSpace: Boolean get() = lookAt == null && kind != "light"
