package app.absentmotion.ui.editor.panels

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.KeyTarget
import app.absentmotion.editor.openEasing
import app.absentmotion.model.Easing
import app.absentmotion.model.Keyframe
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.XmlNode
import app.absentmotion.model.expression
import app.absentmotion.model.floats
import app.absentmotion.model.formatFloats
import app.absentmotion.model.keyframes
import app.absentmotion.model.valueAt
import app.absentmotion.model.withKeyframes
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.theme.Am
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

internal data class CurveChannel(val ref: PropRef, val axis: Int, val label: String, val size: Int, val sign: Float = 1f)

internal val CurveChannels = listOf(
    CurveChannel(PropRef.Location, 0, "X", 3),
    CurveChannel(PropRef.Location, 1, "Y", 3),
    CurveChannel(PropRef.Location, 2, "Z", 3),
    CurveChannel(PropRef.Tilt, 0, "ROT X", 2),
    CurveChannel(PropRef.Tilt, 1, "ROT Y", 2),
    CurveChannel(PropRef.Rotation, 0, "ROT Z", 1, -1f),
)

internal fun Layer.curveChannelsFor(initialRef: PropRef?): List<CurveChannel> = buildList {
    if (initialRef != null && (initialRef.kind == PropRef.Kind.Effect || initialRef.kind == PropRef.Kind.Property)) {
        val raw = element(initialRef)?.valueAt(t, durationSec, id) ?: element(initialRef)?.get("value")
        val size = raw?.split(',')?.size?.coerceAtLeast(1) ?: 1
        val title = initialRef.name.take(10).uppercase(Locale.US)
        add(CurveChannel(initialRef, 0, title, size))
    }
    if (hasSplitLocation) {
        add(CurveChannel(PropRef.LocationX, 0, "X", 1))
        add(CurveChannel(PropRef.LocationY, 0, "Y", 1))
        add(CurveChannel(PropRef.LocationZ, 0, "Z", 1))
    } else {
        add(CurveChannel(PropRef.Location, 0, "X", 3))
        add(CurveChannel(PropRef.Location, 1, "Y", 3))
        add(CurveChannel(PropRef.Location, 2, "Z", 3))
    }
    if (hasSplitTilt) {
        add(CurveChannel(PropRef.TiltX, 0, "ROT X", 1))
        add(CurveChannel(PropRef.TiltY, 0, "ROT Y", 1))
    } else {
        add(CurveChannel(PropRef.Tilt, 0, "ROT X", 2))
        add(CurveChannel(PropRef.Tilt, 1, "ROT Y", 2))
    }
    add(CurveChannel(PropRef.Rotation, 0, "ROT Z", 1, -1f))
    add(CurveChannel(PropRef.Scale, 0, "SCALE X", 2))
    add(CurveChannel(PropRef.Scale, 1, "SCALE Y", 2))
    add(CurveChannel(PropRef.Opacity, 0, "OPACITY", 1))
}

internal data class CurveEasePreset(val labelRes: Int, val easing: Easing)

internal val CurveEasePresets = listOf(
    CurveEasePreset(R.string.curve_preset_linear, Easing.Linear),
    CurveEasePreset(R.string.curve_preset_easy_ease, Easing("cubicBezier", listOf(0.42f, 0f, 0.58f, 1f))),
    CurveEasePreset(R.string.curve_preset_ease_in, Easing("cubicBezier", listOf(0.42f, 0f, 1f, 1f))),
    CurveEasePreset(R.string.curve_preset_ease_out, Easing("cubicBezier", listOf(0f, 0f, 0.58f, 1f))),
    CurveEasePreset(R.string.curve_preset_snappy, Easing("cubicBezier", listOf(0.18f, 0.9f, 0.22f, 1f))),
    CurveEasePreset(R.string.curve_preset_overshoot, Easing("cubicBezier", listOf(0.3f, 1.35f, 0.7f, 1f))),
)

private const val CURVE_SAMPLES = 120

internal fun Layer.channelScalarAt(channel: CurveChannel, time: Float): Float {
    val el = element(channel.ref) ?: return if (channel.ref == PropRef.Scale || channel.ref == PropRef.Opacity) 1f else 0f
    val arr = floats(el.valueAt(time, durationSec, id), FloatArray(channel.size))
    return arr.getOrElse(channel.axis) { 0f } * channel.sign
}

internal fun Layer.channelSpeedSamples(channel: CurveChannel, count: Int = CURVE_SAMPLES): FloatArray {
    val dur = durationSec
    val dt = 1f / (count - 1).coerceAtLeast(1)
    return FloatArray(count) { i ->
        val u = i / (count - 1f).coerceAtLeast(1f)
        val u0 = (u - dt).coerceIn(0f, 1f)
        val u1 = (u + dt).coerceIn(0f, 1f)
        val spanT = (u1 - u0) * dur
        if (spanT <= 1e-6f) 0f else abs(channelScalarAt(channel, u1) - channelScalarAt(channel, u0)) / spanT
    }
}

internal fun Layer.channelKeys(channel: CurveChannel): List<Pair<Float, Float>> {
    val el = element(channel.ref) ?: return emptyList()
    return el.keyframes.mapNotNull { k ->
        val num = floats(k.v, FloatArray(channel.size)).getOrNull(channel.axis) ?: return@mapNotNull null
        k.t to (num * channel.sign)
    }
}

private fun Layer.channelSegmentParams(channel: CurveChannel, segIndex: Int): List<Float> {
    val keys = element(channel.ref)?.keyframes ?: return listOf(0.25f, 0.25f, 0.75f, 0.75f)
    val e = keys.getOrNull(segIndex)?.e ?: return listOf(0.25f, 0.25f, 0.75f, 0.75f)
    val parsed = Easing.parse(e)
    return if (parsed.type == "cubicBezier" && parsed.p.size >= 4) parsed.p.take(4)
    else listOf(0.25f, 0.25f, 0.75f, 0.75f)
}

internal fun Layer.withCurveSegmentEasing(channel: CurveChannel, segIndex: Int, easing: Easing): Layer =
    withCurveSegmentsEasing(channel, setOf(segIndex), easing)

internal fun Layer.withCurveSegmentsEasing(channel: CurveChannel, segIndices: Set<Int>, easing: Easing): Layer {
    val el = element(channel.ref) ?: return this
    val keys = el.keyframes.toMutableList()
    if (segIndices.isEmpty()) return this
    val text = easing.takeUnless { it.isLinear }?.toString()
    var changed = false
    for (segIndex in segIndices) {
        if (segIndex in 1..keys.lastIndex) {
            keys[segIndex] = keys[segIndex].copy(e = text)
            changed = true
        }
    }
    return if (!changed) this else withElement(channel.ref, el.withKeyframes(keys))
}

internal fun Layer.withCurveKeyframeMoved(channel: CurveChannel, index: Int, newT: Float, newVal: Float): Layer {
    val el = element(channel.ref) ?: return this
    val keys = el.keyframes.toMutableList()
    if (index !in keys.indices) return this
    val clampedT = newT.coerceIn(0f, 1f)
    val arr = floats(keys[index].v, FloatArray(channel.size)).copyOf(channel.size)
    arr[channel.axis] = newVal * channel.sign
    keys[index] = keys[index].copy(t = clampedT, v = formatFloats(arr))
    return withElement(channel.ref, el.withKeyframes(keys.sortedBy { it.t }))
}

internal fun Layer.withCurveKeyframesShifted(channel: CurveChannel, indices: Set<Int>, dt: Float, dv: Float): Layer {
    val el = element(channel.ref) ?: return this
    val keys = el.keyframes.toMutableList()
    val valid = indices.filter { it in keys.indices }.sorted()
    if (valid.isEmpty()) return this
    var loDt = -keys[valid.first()].t
    var hiDt = 1f - keys[valid.last()].t
    for (i in valid) {
        if (i - 1 in keys.indices && (i - 1) !in valid) {
            loDt = max(loDt, (keys[i - 1].t + 1e-3f) - keys[i].t)
        }
        if (i + 1 in keys.indices && (i + 1) !in valid) {
            hiDt = min(hiDt, (keys[i + 1].t - 1e-3f) - keys[i].t)
        }
    }
    val safeDt = if (loDt <= hiDt) dt.coerceIn(loDt, hiDt) else 0f
    for (i in valid) {
        val old = keys[i]
        val arr = floats(old.v, FloatArray(channel.size)).copyOf(channel.size)
        arr[channel.axis] = arr[channel.axis] + dv * channel.sign
        keys[i] = old.copy(t = (old.t + safeDt).coerceIn(0f, 1f), v = formatFloats(arr))
    }
    return withElement(channel.ref, el.withKeyframes(keys.sortedBy { it.t }))
}

internal fun Layer.withCurveKeyframesDeleted(channel: CurveChannel, indices: Set<Int>): Layer {
    val el = element(channel.ref) ?: return this
    val keys = el.keyframes
    if (keys.isEmpty() || indices.isEmpty()) return this
    val remaining = keys.filterIndexed { idx, _ -> idx !in indices }
    val next = when {
        remaining.isEmpty() -> el.copy(children = el.children.filterNot { it.name == "kf" }).with("value", keys.first().v)
        remaining.size == 1 -> el.copy(children = el.children.filterNot { it.name == "kf" }).with("value", remaining[0].v)
        else -> el.withKeyframes(remaining)
    }
    return withElement(channel.ref, next)
}

internal fun Layer.withCurveKeyframeAdded(channel: CurveChannel): Layer {
    val fallback = formatFloats(FloatArray(channel.size) { if (channel.ref == PropRef.Scale || channel.ref == PropRef.Opacity) 1f else 0f })
    val existing = element(channel.ref) ?: XmlNode(channel.ref.name, linkedMapOf("value" to fallback))
    val curVal = existing.valueAt(t, durationSec, id) ?: fallback
    val keys = existing.keyframes
    val next = if (keys.any { abs(it.t - t) < 1e-4f }) existing
    else existing.withKeyframes(keys + Keyframe(t.coerceIn(0f, 1f), curVal))
    return withElement(channel.ref, next)
}

private fun DrawScope.drawDiamondMarker(center: Offset, r: Float, strokeColor: Color, fillColor: Color) {
    val path = Path().apply {
        moveTo(center.x, center.y - r)
        lineTo(center.x + r, center.y)
        lineTo(center.x, center.y + r)
        lineTo(center.x - r, center.y)
        close()
    }
    drawPath(path, fillColor, style = Fill)
    drawPath(path, strokeColor, style = Stroke(width = 1.75.dp.toPx(), join = StrokeJoin.Round))
}

@Composable
internal fun ValueCurvePanel(state: EditorState, layer: Layer, initialRef: PropRef?, modifier: Modifier = Modifier) {
    val channels = remember(layer.id, layer.hasSplitLocation, layer.hasSplitTilt, initialRef) {
        layer.curveChannelsFor(initialRef)
    }
    var channel by remember(layer.id) {
        mutableStateOf(
            channels.firstOrNull { it.ref == initialRef }
                ?: channels.firstOrNull { layer.channelKeys(it).isNotEmpty() }
                ?: channels.first(),
        )
    }
    if (channel !in channels) channel = channels.first()
    SideEffect {
        val fallback = formatFloats(FloatArray(channel.size))
        if (state.keyTarget?.ref != channel.ref) state.keyTarget = KeyTarget(channel.ref, fallback)
    }
    var speedMode by remember(layer.id) { mutableStateOf(false) }
    var zoomLevel by remember(layer.id) { mutableIntStateOf(1) }
    var chosenSeg by remember(layer.id, channel) { mutableIntStateOf(-1) }
    var selectedKeys by remember(layer.id, channel) { mutableStateOf(emptySet<Int>()) }

    val keys = layer.channelKeys(channel)
    val cleanSelected = selectedKeys.filter { it in keys.indices }.toSet()
    val hasExpr = layer.element(channel.ref)?.expression()?.isNotBlank() == true

    val viewSpan = 1f / zoomLevel.coerceIn(1, 4)
    val viewStart = (layer.t.coerceIn(0f, 1f) - viewSpan * 0.5f).coerceIn(0f, (1f - viewSpan).coerceAtLeast(0f))
    val viewEnd = (viewStart + viewSpan).coerceAtMost(1f)

    val playheadSeg = remember(keys, layer.t) {
        if (keys.size < 2) -1
        else {
            val next = keys.indexOfFirst { it.first > layer.t }
            when {
                next <= 0 -> if (layer.t <= keys.first().first) 1 else keys.lastIndex
                else -> next
            }
        }
    }
    val activeSeg = chosenSeg.takeIf { it in 1..keys.lastIndex } ?: playheadSeg
    val targetSegs: Set<Int> = remember(cleanSelected, activeSeg, keys.size) {
        when {
            cleanSelected.size >= 2 -> {
                val lo = cleanSelected.minOrNull()!!
                val hi = cleanSelected.maxOrNull()!!
                ((lo + 1)..hi).filter { it in 1..keys.lastIndex }.toSet()
            }
            activeSeg in 1..keys.lastIndex -> setOf(activeSeg)
            else -> emptySet()
        }
    }
    val bezierP = remember(layer.node, channel, activeSeg) {
        if (activeSeg in 1..keys.lastIndex) layer.channelSegmentParams(channel, activeSeg) else listOf(0.25f, 0.25f, 0.75f, 0.75f)
    }

    val valueSamples = remember(layer.node, channel, layer.durationSec) {
        FloatArray(CURVE_SAMPLES) { i -> layer.channelScalarAt(channel, i / (CURVE_SAMPLES - 1f)) }
    }
    val speedSamples = remember(layer.node, channel, layer.startTime, layer.endTime) {
        layer.channelSpeedSamples(channel, CURVE_SAMPLES)
    }

    val samples = if (speedMode) speedSamples else valueSamples
    val rawMin = if (speedMode) 0f else min(samples.minOrNull() ?: 0f, keys.minOfOrNull { it.second } ?: 0f)
    val rawMax = if (speedMode) max(samples.maxOrNull() ?: 10f, 10f) else max(samples.maxOrNull() ?: 0f, keys.maxOfOrNull { it.second } ?: 0f)
    val vMin: Float
    val vMax: Float
    if (speedMode) {
        vMin = 0f
        vMax = rawMax * 1.15f
    } else {
        val span = (rawMax - rawMin).let { if (it < 10f) 20f else it * 1.25f }
        val center = (rawMin + rawMax) * 0.5f
        vMin = center - span * 0.5f
        vMax = center + span * 0.5f
    }

    val liveLayer by rememberUpdatedState(layer)
    val liveChannel by rememberUpdatedState(channel)
    val liveVMin by rememberUpdatedState(vMin)
    val liveVMax by rememberUpdatedState(vMax)
    val liveSpeedMode by rememberUpdatedState(speedMode)
    val liveActiveSeg by rememberUpdatedState(activeSeg)
    val liveBezier by rememberUpdatedState(bezierP)
    val liveSelected by rememberUpdatedState(cleanSelected)
    val liveViewStart by rememberUpdatedState(viewStart)
    val liveViewSpan by rememberUpdatedState(viewSpan)

    val durationSec = layer.durationSec
    val peakSpeed = remember(speedSamples) { speedSamples.maxOrNull() ?: 0f }
    val readout = if (speedMode) {
        val sampleIdx = (layer.t.coerceIn(0f, 1f) * (CURVE_SAMPLES - 1)).toInt()
        String.format(Locale.US, "%.0f/s (max %.0f)", speedSamples.getOrElse(sampleIdx) { 0f }, peakSpeed)
    } else {
        String.format(Locale.US, "%.1f", layer.channelScalarAt(channel, layer.t))
    }

    Column(modifier.background(Am.Field)) {
        // Top bar: back, channel chips, value/speed switch, zoom, fx
        Row(
            Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)).clickable { state.valueCurveOpen = false },
                Alignment.Center,
            ) {
                Icon(PanelIcons.Back, stringResource(R.string.topbar_back), Modifier.size(18.dp), tint = Am.OnDark)
            }
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (item in channels) {
                    val active = item == channel
                    val count = layer.channelKeys(item).size
                    val itemExpr = layer.element(item.ref)?.expression()?.isNotBlank() == true
                    val text = buildString {
                        append(item.label)
                        if (count > 0) append(" ($count)")
                        if (itemExpr) append(" fx")
                    }
                    Box(
                        Modifier.clip(RoundedCornerShape(6.dp))
                            .background(if (active) Am.Accent.copy(alpha = 0.2f) else Am.PanelInset)
                            .border(1.dp, if (active) Am.Accent else Color.Transparent, RoundedCornerShape(6.dp))
                            .clickable { channel = item }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    ) {
                        Text(text, color = if (active) Am.Accent else Am.OnDark, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }
            }
            Row(
                Modifier.clip(RoundedCornerShape(6.dp)).background(Am.PanelInset).padding(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CurveModePill(stringResource(R.string.curve_mode_value), !speedMode) { speedMode = false }
                CurveModePill(stringResource(R.string.curve_mode_speed), speedMode) { speedMode = true }
            }
            Box(
                Modifier.clip(RoundedCornerShape(6.dp))
                    .background(Am.PanelInset)
                    .clickable { zoomLevel = when (zoomLevel) { 1 -> 2; 2 -> 4; else -> 1 } }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                Alignment.Center,
            ) {
                Text("${zoomLevel}×", color = if (zoomLevel > 1) Am.Accent else Am.OnDark, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Box(
                Modifier.clip(RoundedCornerShape(6.dp))
                    .background(if (hasExpr) Am.Accent else Am.PanelInset)
                    .clickable { state.expressionRef = channel.ref }
                    .padding(horizontal = 7.dp, vertical = 4.dp),
                Alignment.Center,
            ) {
                Text("fx", color = if (hasExpr) Color.Black else Am.Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Graph Canvas
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) {
            Canvas(
                Modifier.fillMaxSize()
                    .clipToBounds()
                    .pointerInput(layer.id, channel) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val ch = liveChannel
                            val curLayer = liveLayer
                            val curKeys = curLayer.channelKeys(ch)
                            val lo = liveVMin
                            val hi = liveVMax
                            val range = (hi - lo).coerceAtLeast(1e-4f)
                            val padX = 16.dp.toPx()
                            val padY = 12.dp.toPx()
                            val w = (size.width - 2f * padX).coerceAtLeast(1f)
                            val h = (size.height - 2f * padY).coerceAtLeast(1f)
                            val speed = liveSpeedMode
                            val seg = liveActiveSeg
                            val bp = liveBezier
                            val vStart = liveViewStart
                            val vSpan = liveViewSpan.coerceAtLeast(0.05f)

                            fun xOf(kt: Float) = padX + ((kt - vStart) / vSpan) * w
                            fun tOf(px: Float) = (vStart + ((px - padX) / w) * vSpan).coerceIn(0f, 1f)
                            fun ptOf(kt: Float, kv: Float) = Offset(
                                xOf(kt),
                                padY + (1f - ((kv - lo) / range)) * h,
                            )

                            var handleIndex = -1
                            if (seg in 1..curKeys.lastIndex) {
                                val (t0, v0) = curKeys[seg - 1]
                                val (t1, v1) = curKeys[seg]
                                val h1 = if (speed) {
                                    Offset(xOf(t0 + (t1 - t0) * bp[0]), padY + h * 0.72f)
                                } else {
                                    ptOf(t0 + (t1 - t0) * bp[0], v0 + (v1 - v0) * bp[1])
                                }
                                val h2 = if (speed) {
                                    Offset(xOf(t0 + (t1 - t0) * bp[2]), padY + h * 0.72f)
                                } else {
                                    ptOf(t0 + (t1 - t0) * bp[2], v0 + (v1 - v0) * bp[3])
                                }
                                val d1 = hypot(down.position.x - h1.x, down.position.y - h1.y)
                                val d2 = hypot(down.position.x - h2.x, down.position.y - h2.y)
                                val threshold = 22.dp.toPx()
                                if (d1 <= threshold && d1 <= d2) handleIndex = 0
                                else if (d2 <= threshold) handleIndex = 1
                            }

                            if (handleIndex >= 0) {
                                down.consume()
                                val wasLinear = abs(bp[0] - 0.25f) < 1e-3f && abs(bp[1] - 0.25f) < 1e-3f &&
                                    abs(bp[2] - 0.75f) < 1e-3f && abs(bp[3] - 0.75f) < 1e-3f
                                var p0 = bp[0]
                                var p1 = if (speed && wasLinear) 0f else bp[1]
                                var p2 = bp[2]
                                var p3 = if (speed && wasLinear) 1f else bp[3]
                                val (t0, v0) = curKeys[seg - 1]
                                val (t1, v1) = curKeys[seg]
                                val dtSeg = (t1 - t0).coerceAtLeast(1e-4f)
                                val dvSeg = v1 - v0
                                val applySegs = if (liveSelected.size >= 2) {
                                    ((liveSelected.minOrNull()!! + 1)..liveSelected.maxOrNull()!!).filter { it in 1..curKeys.lastIndex }.toSet()
                                } else setOf(seg)
                                drag(down.id) { change ->
                                    change.consume()
                                    val nt = tOf(change.position.x)
                                    val nx = ((nt - t0) / dtSeg).coerceIn(0.01f, 0.99f)
                                    if (speed) {
                                        if (handleIndex == 0) p0 = nx else p2 = nx
                                    } else {
                                        val nv = lo + (1f - ((change.position.y - padY) / h).coerceIn(0f, 1f)) * range
                                        val ny = if (abs(dvSeg) >= 1e-3f) ((nv - v0) / dvSeg).coerceIn(-1.5f, 2.5f) else if (handleIndex == 0) p1 else p3
                                        if (handleIndex == 0) { p0 = nx; p1 = ny } else { p2 = nx; p3 = ny }
                                    }
                                    state.editSelected(key = "value-curve-ease") { l ->
                                        l.withCurveSegmentsEasing(ch, applySegs, Easing("cubicBezier", listOf(p0, p1, p2, p3)))
                                    }
                                }
                                state.endGesture()
                                return@awaitEachGesture
                            }

                            val hit = curKeys.indices.minByOrNull { i ->
                                val pt = if (speed) Offset(xOf(curKeys[i].first), padY + h) else ptOf(curKeys[i].first, curKeys[i].second)
                                hypot(down.position.x - pt.x, down.position.y - pt.y)
                            }?.takeIf { i ->
                                val pt = if (speed) Offset(xOf(curKeys[i].first), padY + h) else ptOf(curKeys[i].first, curKeys[i].second)
                                hypot(down.position.x - pt.x, down.position.y - pt.y) <= 24.dp.toPx()
                            }
                            if (hit == null) {
                                if (curKeys.size >= 2) {
                                    val tapT = tOf(down.position.x)
                                    val segHit = curKeys.indexOfFirst { it.first > tapT }.let { idx ->
                                        if (idx <= 0) 1 else idx
                                    }.coerceIn(1, curKeys.lastIndex)
                                    chosenSeg = segHit
                                }
                                selectedKeys = emptySet()
                                return@awaitEachGesture
                            }
                            if (hit > 0) chosenSeg = hit else if (curKeys.size >= 2) chosenSeg = 1
                            down.consume()
                            val groupDrag = liveSelected.size > 1 && hit in liveSelected
                            val dragSet = if (groupDrag) liveSelected else setOf(hit)
                            val startPos = down.position
                            var moved = false
                            val startKeys = curKeys
                            val startLayer = curLayer
                            drag(down.id) { change ->
                                val delta = change.position - startPos
                                if (!moved && hypot(delta.x, delta.y) > 4.dp.toPx()) moved = true
                                if (!moved) return@drag
                                change.consume()
                                val dt = (delta.x / w) * vSpan
                                val dv = if (speed) 0f else -(delta.y / h) * range
                                if (dragSet.size > 1) {
                                    state.editSelected(key = "value-curve-group") { _ ->
                                        startLayer.withCurveKeyframesShifted(ch, dragSet, dt, dv)
                                    }
                                } else {
                                    val baseK = startKeys[hit]
                                    val loT = if (hit > 0) startKeys[hit - 1].first + 1e-3f else 0f
                                    val hiT = if (hit < startKeys.lastIndex) startKeys[hit + 1].first - 1e-3f else 1f
                                    val nt = (baseK.first + dt).coerceIn(loT, maxOf(loT, hiT))
                                    val nv = if (speed) baseK.second else baseK.second + dv
                                    state.editSelected(key = "value-curve") { _ ->
                                        startLayer.withCurveKeyframeMoved(ch, hit, nt, nv)
                                    }
                                }
                            }
                            if (!moved) {
                                selectedKeys = if (hit in liveSelected) liveSelected - hit else liveSelected + hit
                            } else {
                                selectedKeys = dragSet
                                state.endGesture()
                            }
                        }
                    },
            ) {
                val padX = 16.dp.toPx()
                val padY = 12.dp.toPx()
                val w = (size.width - 2f * padX).coerceAtLeast(1f)
                val h = (size.height - 2f * padY).coerceAtLeast(1f)
                val range = (vMax - vMin).coerceAtLeast(1e-4f)
                fun xOf(kt: Float) = padX + ((kt - viewStart) / viewSpan.coerceAtLeast(0.05f)) * w

                for (step in 0..4) {
                    val y = padY + h * step / 4f
                    val x = padX + w * step / 4f
                    drawLine(Am.OnDark.copy(alpha = 0.08f), Offset(padX, y), Offset(padX + w, y), 1.dp.toPx())
                    drawLine(Am.OnDark.copy(alpha = 0.06f), Offset(x, padY), Offset(x, padY + h), 1.dp.toPx())
                }
                val playX = xOf(layer.t.coerceIn(0f, 1f))
                if (playX in padX..(padX + w)) {
                    drawLine(
                        Am.OnDark.copy(alpha = 0.6f),
                        Offset(playX, padY),
                        Offset(playX, padY + h),
                        1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f)),
                    )
                }

                val curvePath = Path()
                var started = false
                for (i in samples.indices) {
                    val st = i / (samples.size - 1f)
                    if (st < viewStart - 0.02f || st > viewEnd + 0.02f) continue
                    val x = xOf(st).coerceIn(padX, padX + w)
                    val y = padY + (1f - ((samples[i] - vMin) / range)) * h
                    if (!started) { curvePath.moveTo(x, y); started = true } else curvePath.lineTo(x, y)
                }
                if (speedMode && started) {
                    val fillPath = Path().apply {
                        addPath(curvePath)
                        lineTo(padX + w, padY + h)
                        lineTo(padX, padY + h)
                        close()
                    }
                    drawPath(fillPath, Am.Accent.copy(alpha = 0.16f), style = Fill)
                }
                if (started) {
                    drawPath(curvePath, Am.Accent, style = Stroke(2.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }

                // Draw bezier handles for active segment (and secondary ticks on multi-selected segments)
                for (segIdx in targetSegs) {
                    val isPrimary = segIdx == activeSeg
                    val (t0, v0) = keys[segIdx - 1]
                    val (t1, v1) = keys[segIdx]
                    val sp = if (isPrimary) bezierP else layer.channelSegmentParams(channel, segIdx)
                    val anchor1: Offset
                    val anchor2: Offset
                    val handle1: Offset
                    val handle2: Offset
                    if (speedMode) {
                        anchor1 = Offset(xOf(t0), padY + h * 0.72f)
                        anchor2 = Offset(xOf(t1), padY + h * 0.72f)
                        handle1 = Offset(xOf(t0 + (t1 - t0) * sp[0]), padY + h * 0.72f)
                        handle2 = Offset(xOf(t0 + (t1 - t0) * sp[2]), padY + h * 0.72f)
                    } else {
                        anchor1 = Offset(xOf(t0), padY + (1f - ((v0 - vMin) / range)) * h)
                        anchor2 = Offset(xOf(t1), padY + (1f - ((v1 - vMin) / range)) * h)
                        val ht1 = t0 + (t1 - t0) * sp[0]
                        val hv1 = v0 + (v1 - v0) * sp[1]
                        val ht2 = t0 + (t1 - t0) * sp[2]
                        val hv2 = v0 + (v1 - v0) * sp[3]
                        handle1 = Offset(xOf(ht1), padY + (1f - ((hv1 - vMin) / range)) * h)
                        handle2 = Offset(xOf(ht2), padY + (1f - ((hv2 - vMin) / range)) * h)
                    }
                    val alpha = if (isPrimary) 0.7f else 0.35f
                    drawLine(Am.OnDark.copy(alpha = alpha), anchor1, handle1, 1.5.dp.toPx())
                    drawLine(Am.OnDark.copy(alpha = alpha), anchor2, handle2, 1.5.dp.toPx())
                    for (hPt in listOf(handle1, handle2)) {
                        drawCircle(Am.Field, if (isPrimary) 5.dp.toPx() else 3.5.dp.toPx(), hPt)
                        drawCircle(Am.OnDark.copy(alpha = if (isPrimary) 1f else 0.6f), if (isPrimary) 5.dp.toPx() else 3.5.dp.toPx(), hPt, style = Stroke(1.75.dp.toPx()))
                    }
                }

                keys.forEachIndexed { idx, (kt, kv) ->
                    val cx = xOf(kt)
                    if (cx < padX - 8f || cx > padX + w + 8f) return@forEachIndexed
                    val cy = if (speedMode) padY + h else padY + (1f - ((kv - vMin) / range)) * h
                    val isPicked = idx in cleanSelected
                    val isSegEnd = activeSeg in 1..keys.lastIndex && (idx == activeSeg || idx == activeSeg - 1)
                    drawDiamondMarker(
                        Offset(cx, cy),
                        if (isPicked) 6.5.dp.toPx() else 5.5.dp.toPx(),
                        if (isPicked || isSegEnd) Am.Accent else Am.OnDark,
                        if (isPicked) Color.White else if (isSegEnd) Am.Accent else Am.Field,
                    )
                }
            }
            Text(
                String.format(Locale.US, "%.1f", vMax),
                Modifier.align(Alignment.TopStart).padding(start = 4.dp, top = 2.dp),
                color = Am.Caption.copy(alpha = 0.8f),
                fontSize = 9.sp,
            )
            Text(
                String.format(Locale.US, "%.1f", vMin),
                Modifier.align(Alignment.BottomStart).padding(start = 4.dp, bottom = 2.dp),
                color = Am.Caption.copy(alpha = 0.8f),
                fontSize = 9.sp,
            )
            Text(
                String.format(Locale.US, "%.2fs–%.2fs (%.1fs)", viewStart * durationSec, viewEnd * durationSec, durationSec),
                Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 2.dp),
                color = Am.Caption.copy(alpha = 0.8f),
                fontSize = 9.sp,
            )
        }

        // One-tap easing preset strip (applies to active or all multi-selected segments)
        if (targetSegs.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (preset in CurveEasePresets) {
                    Box(
                        Modifier.clip(RoundedCornerShape(5.dp))
                            .background(Am.PanelInset)
                            .clickable {
                                state.editSelected { l -> l.withCurveSegmentsEasing(channel, targetSegs, preset.easing) }
                            }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    ) {
                        Text(stringResource(preset.labelRes), color = Am.OnDark, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // Bottom actions bar
        Row(
            Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val selNote = if (cleanSelected.isNotEmpty()) " • ${cleanSelected.size} SEL" else if (keys.size >= 2 && activeSeg in 1..keys.lastIndex) " • KEY $activeSeg/${keys.lastIndex}" else ""
            Text(
                "${channel.label} • $readout$selNote",
                color = Am.OnDark,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (keys.size >= 2) {
                    Text(
                        stringResource(R.string.curve_select_all),
                        Modifier.clip(RoundedCornerShape(5.dp))
                            .background(if (cleanSelected.size == keys.size) Am.Accent.copy(alpha = 0.25f) else Am.PanelInset)
                            .clickable { selectedKeys = if (cleanSelected.size == keys.size) emptySet() else keys.indices.toSet() }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        color = if (cleanSelected.size == keys.size) Am.Accent else Am.OnDark,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (cleanSelected.isNotEmpty()) {
                    Text(
                        stringResource(R.string.curve_delete_key),
                        Modifier.clip(RoundedCornerShape(5.dp))
                            .background(Color(0xFF4A1F24))
                            .clickable {
                                state.editSelected { it.withCurveKeyframesDeleted(channel, cleanSelected) }
                                selectedKeys = emptySet()
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        color = Color(0xFFFF8A8A),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    stringResource(R.string.curve_editor_add_key),
                    Modifier.clip(RoundedCornerShape(5.dp))
                        .background(Am.PanelInset)
                        .clickable { state.editSelected { it.withCurveKeyframeAdded(channel) } }
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    color = Am.Accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(R.string.curve_open_easing),
                    Modifier.clip(RoundedCornerShape(5.dp))
                        .background(Am.PanelInset)
                        .clickable {
                            state.valueCurveOpen = false
                            state.openEasing(layer, channel.ref)
                        }
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    color = Am.OnDark,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun CurveModePill(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(4.dp))
            .background(if (active) Am.Button else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (active) Am.Accent else Am.Caption, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}
