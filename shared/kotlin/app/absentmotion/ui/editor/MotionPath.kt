package app.absentmotion.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.place
import app.absentmotion.editor.screenStepToOwn
import app.absentmotion.model.Keyframe
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.formatFloats
import app.absentmotion.model.keyframes
import app.absentmotion.model.withKeyframes
import app.absentmotion.model.floats
import app.absentmotion.model.valueAt
import app.absentmotion.ui.theme.Am
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class MotionPathPoint(
    val kfIndex: Int,
    val t: Float,
    val ms: Int,
    val canvas: Offset,
    val z: Float,
    val active: Boolean,
)

internal fun motionPathData(
    scene: Scene,
    layer: Layer,
    sampleMs: Int,
    samples: Int = 64,
): Pair<List<Offset>, List<MotionPathPoint>>? {
    val span = layer.endTime - layer.startTime
    if (span <= 0) return null
    val keyTimes: List<Float> = if (layer.hasSplitLocation) {
        val raw = buildList {
            layer.element(PropRef.LocationX)?.keyframes?.forEach { add(it.t) }
            layer.element(PropRef.LocationY)?.keyframes?.forEach { add(it.t) }
            layer.element(PropRef.LocationZ)?.keyframes?.forEach { add(it.t) }
        }.sorted()
        val deduped = ArrayList<Float>()
        for (kt in raw) {
            if (deduped.isEmpty() || abs(kt - deduped.last()) > 1e-5f) deduped += kt
        }
        deduped
    } else {
        val locNode = layer.element(PropRef.Location) ?: return null
        locNode.keyframes.map { it.t }
    }
    if (keyTimes.size < 2) return null

    val minT = keyTimes.first()
    val maxT = keyTimes.last()
    val steps = samples.coerceAtLeast(8)
    val curve = ArrayList<Offset>(steps + 1)
    for (i in 0..steps) {
        val u = i.toFloat() / steps.toFloat()
        val kt = minT + (maxT - minT) * u
        val ms = layer.startTime + (kt * span).roundToInt()
        val placed = scene.place(layer, ms)
        if (placed.x.isFinite() && placed.y.isFinite()) curve += Offset(placed.x, placed.y)
    }
    if (curve.size < 2) return null

    val tolMs = maxOf(17, 1000 / maxOf(scene.fps, 1))
    val points = keyTimes.mapIndexedNotNull { idx, kt ->
        val at = layer.copy(t = kt).location
        val z = at.getOrElse(2) { 0f }
        val ms = layer.startTime + (kt * span).roundToInt()
        val placed = scene.place(layer, ms)
        if (!placed.x.isFinite() || !placed.y.isFinite()) return@mapIndexedNotNull null
        MotionPathPoint(idx, kt, ms, Offset(placed.x, placed.y), z, abs(ms - sampleMs) <= tolMs)
    }
    if (points.size < 2) return null
    return curve to points
}

private fun updateAxisKeyframeAt(layer: Layer, ref: PropRef, kt: Float, delta: Float): Layer {
    if (delta == 0f) return layer
    val node = layer.element(ref)
    val keys = node?.keyframes.orEmpty()
    val curVal = node?.valueAt(kt)?.let { floats(it, floatArrayOf(0f)).getOrElse(0) { 0f } } ?: 0f
    val nextVal = formatFloats(floatArrayOf(curVal + delta))
    val updated = if (node == null || keys.isEmpty()) {
        app.absentmotion.model.XmlNode(ref.name, linkedMapOf("value" to nextVal))
    } else {
        val hit = keys.indexOfFirst { abs(it.t - kt) <= 1e-5f }
        val nextKeys = keys.toMutableList()
        if (hit >= 0) {
            val old = nextKeys[hit]
            nextKeys[hit] = Keyframe(old.t, nextVal, old.e, old.gen, old.extra)
        } else {
            nextKeys += Keyframe(kt, nextVal, null)
            nextKeys.sortBy { it.t }
        }
        node.withKeyframes(nextKeys)
    }
    return layer.withElement(ref, updated)
}

internal fun moveLocationKeyframe(layer: Layer, kfIndex: Int, dx: Float, dy: Float, atT: Float? = null): Layer {
    if (layer.hasSplitLocation) {
        val kt = atT ?: run {
            val raw = buildList {
                layer.element(PropRef.LocationX)?.keyframes?.forEach { add(it.t) }
                layer.element(PropRef.LocationY)?.keyframes?.forEach { add(it.t) }
                layer.element(PropRef.LocationZ)?.keyframes?.forEach { add(it.t) }
            }.sorted()
            val deduped = ArrayList<Float>()
            for (v in raw) if (deduped.isEmpty() || abs(v - deduped.last()) > 1e-5f) deduped += v
            deduped.getOrNull(kfIndex) ?: return layer
        }
        return updateAxisKeyframeAt(updateAxisKeyframeAt(layer, PropRef.LocationX, kt, dx), PropRef.LocationY, kt, dy)
    }
    val locNode = layer.element(PropRef.Location) ?: return layer
    val keys = locNode.keyframes
    val kf = keys.getOrNull(kfIndex) ?: return layer
    val nums = kf.v.split(',').mapNotNull { it.trim().toFloatOrNull() }
    val x = nums.getOrElse(0) { 0f } + dx
    val y = nums.getOrElse(1) { 0f } + dy
    val updated = if (nums.size >= 3) floatArrayOf(x, y, nums[2]) else floatArrayOf(x, y)
    val nextKeys = keys.toMutableList().also {
        it[kfIndex] = Keyframe(kf.t, formatFloats(updated), kf.e, kf.gen, kf.extra)
    }
    return layer.withElement(PropRef.Location, locNode.withKeyframes(nextKeys))
}

internal fun dragMotionPathKeyframe(
    state: EditorState,
    layer: Layer,
    kfIndex: Int,
    kfMs: Int,
    screenDelta: Offset,
    scale: Float,
    atT: Float? = null,
) {
    if (scale <= 0f) return
    val step = state.scene.screenStepToOwn(layer, kfMs)
    val (dx, dy) = step(screenDelta.x / scale, screenDelta.y / scale)
    if (!dx.isFinite() || !dy.isFinite() || (dx == 0f && dy == 0f)) return
    state.editSelected("motion-path-$kfIndex") { current ->
        moveLocationKeyframe(current, kfIndex, dx, dy, atT)
    }
}

@Composable
internal fun MotionPathOverlay(state: EditorState, scale: Float, offset: Offset) {
    val layer = state.selected ?: return
    if (scale <= 0f) return
    val data = remember(state.scene, layer.id, layer.node, state.sampleMs) {
        motionPathData(state.scene, layer, state.sampleMs)
    } ?: return
    val (curve, points) = data

    Canvas(Modifier.fillMaxSize()) {
        if (curve.size < 2) return@Canvas
        val path = Path().apply {
            val start = curve.first() * scale + offset
            moveTo(start.x, start.y)
            for (i in 1 until curve.size) {
                val p = curve[i] * scale + offset
                lineTo(p.x, p.y)
            }
        }
        drawPath(
            path,
            Color.Black.copy(alpha = 0.28f),
            style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path,
            Color.White.copy(alpha = 0.82f),
            style = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }

    val reach = 14.dp
    for (pt in points) {
        val screenAt = pt.canvas * scale + offset
        val heldLayer by rememberUpdatedState(layer)
        val heldZoom by rememberUpdatedState(scale)
        val heldMs by rememberUpdatedState(pt.ms)
        val dotSize = if (pt.active) 9.dp else 7.dp
        val fill = if (pt.active) Am.Accent else Color.White
        Box(
            Modifier
                .placedAt {
                    IntOffset((screenAt.x - reach.toPx()).roundToInt(), (screenAt.y - reach.toPx()).roundToInt())
                }
                .size(reach * 2)
                .pointerInput(layer.id, pt.kfIndex) {
                    detectDragGestures(
                        onDragEnd = { state.endGesture() },
                        onDragCancel = { state.endGesture() },
                    ) { change, delta ->
                        change.consume()
                        dragMotionPathKeyframe(state, heldLayer, pt.kfIndex, heldMs, delta, heldZoom, pt.t)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(dotSize)
                    .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                    .padding(1.2.dp)
                    .background(fill, CircleShape),
            )
        }
    }
}
