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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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

private const val CURVE_SAMPLES = 120

internal fun Layer.channelScalarAt(channel: CurveChannel, time: Float): Float {
    val el = element(channel.ref) ?: return 0f
    val arr = floats(el.valueAt(time), FloatArray(channel.size))
    return arr.getOrElse(channel.axis) { 0f } * channel.sign
}

internal fun Layer.channelSpeedSamples(channel: CurveChannel, count: Int = CURVE_SAMPLES): FloatArray {
    val durationSec = ((endTime - startTime).coerceAtLeast(1)) / 1000f
    val dt = 1f / (count - 1).coerceAtLeast(1)
    return FloatArray(count) { i ->
        val u = i / (count - 1f).coerceAtLeast(1f)
        val u0 = (u - dt).coerceIn(0f, 1f)
        val u1 = (u + dt).coerceIn(0f, 1f)
        val spanT = (u1 - u0) * durationSec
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

internal fun Layer.withCurveSegmentEasing(channel: CurveChannel, segIndex: Int, easing: Easing): Layer {
    val el = element(channel.ref) ?: return this
    val keys = el.keyframes.toMutableList()
    if (segIndex < 1 || segIndex !in keys.indices) return this
    val text = easing.takeUnless { it.isLinear }?.toString()
    keys[segIndex] = keys[segIndex].copy(e = text)
    return withElement(channel.ref, el.withKeyframes(keys))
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

internal fun Layer.withCurveKeyframeAdded(channel: CurveChannel): Layer {
    val fallback = formatFloats(FloatArray(channel.size))
    val existing = element(channel.ref) ?: XmlNode(channel.ref.name, linkedMapOf("value" to fallback))
    val curVal = existing.valueAt(t) ?: fallback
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
    var channel by remember(layer.id) {
        mutableStateOf(
            CurveChannels.firstOrNull { it.ref == initialRef }
                ?: CurveChannels.firstOrNull { layer.channelKeys(it).isNotEmpty() }
                ?: CurveChannels.first(),
        )
    }
    SideEffect {
        val fallback = formatFloats(FloatArray(channel.size))
        if (state.keyTarget?.ref != channel.ref) state.keyTarget = KeyTarget(channel.ref, fallback)
    }
    var speedMode by remember(layer.id) { mutableStateOf(false) }
    var chosenSeg by remember(layer.id, channel) { mutableIntStateOf(-1) }

    val keys = layer.channelKeys(channel)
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
    val bezierP = remember(layer.node, channel, activeSeg) {
        if (activeSeg in 1..keys.lastIndex) layer.channelSegmentParams(channel, activeSeg) else listOf(0.25f, 0.25f, 0.75f, 0.75f)
    }

    val valueSamples = remember(layer.node, channel) {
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

    val onKeyframe = layer.onKeyframe(channel.ref)
    val durationSec = ((layer.endTime - layer.startTime).coerceAtLeast(1)) / 1000f
    val readout = if (speedMode) {
        val sampleIdx = (layer.t.coerceIn(0f, 1f) * (CURVE_SAMPLES - 1)).toInt()
        String.format(Locale.US, "%.0f/s", speedSamples.getOrElse(sampleIdx) { 0f })
    } else {
        String.format(Locale.US, "%.1f", layer.channelScalarAt(channel, layer.t))
    }
    val channelLabel = channel.label

    Column(modifier.background(Am.Field)) {
        Row(
            Modifier.fillMaxWidth().height(36.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)).clickable { state.valueCurveOpen = false },
                Alignment.Center,
            ) {
                Icon(PanelIcons.Back, stringResource(R.string.topbar_back), Modifier.size(20.dp), tint = Am.OnDark)
            }
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (item in CurveChannels) {
                    val active = item == channel
                    val count = layer.channelKeys(item).size
                    val text = if (count > 0) "${item.label} ($count)" else item.label
                    Box(
                        Modifier.clip(RoundedCornerShape(6.dp))
                            .background(if (active) Am.Accent.copy(alpha = 0.2f) else Am.PanelInset)
                            .border(1.dp, if (active) Am.Accent else Color.Transparent, RoundedCornerShape(6.dp))
                            .clickable { channel = item }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(text, color = if (active) Am.Accent else Am.OnDark, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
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
                Modifier.size(30.dp).clip(RoundedCornerShape(6.dp))
                    .background(if (onKeyframe) Am.Accent.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable {
                        val fallback = formatFloats(FloatArray(channel.size))
                        state.editSelected { it.withKeyframeToggled(channel.ref, fallback) }
                    },
                Alignment.Center,
            ) {
                Icon(
                    if (onKeyframe) PanelIcons.KeyframeRemove else PanelIcons.Keyframe,
                    stringResource(if (onKeyframe) R.string.a11y_remove_keyframe else R.string.a11y_add_keyframe),
                    Modifier.size(18.dp),
                    tint = if (onKeyframe) Am.Accent else Am.OnDark,
                )
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth().background(Am.Chosen)) {
            Canvas(
                Modifier.fillMaxSize().clipToBounds()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val padX = 16.dp.toPx()
                            val padY = 14.dp.toPx()
                            val w = (size.width - 2f * padX).coerceAtLeast(1f)
                            val h = (size.height - 2f * padY).coerceAtLeast(1f)
                            val ch = liveChannel
                            val curKeys = liveLayer.channelKeys(ch)
                            val lo = liveVMin
                            val hi = liveVMax
                            val range = (hi - lo).coerceAtLeast(1e-4f)
                            val seg = liveActiveSeg
                            val bp = liveBezier
                            val speed = liveSpeedMode

                            fun ptOf(kt: Float, kv: Float): Offset {
                                val px = padX + kt.coerceIn(0f, 1f) * w
                                val py = padY + (1f - ((kv - lo) / range).coerceIn(0f, 1f)) * h
                                return Offset(px, py)
                            }

                            var handleIndex = -1
                            if (seg in 1..curKeys.lastIndex) {
                                val (t0, v0) = curKeys[seg - 1]
                                val (t1, v1) = curKeys[seg]
                                val h1 = if (speed) {
                                    Offset(padX + (t0 + (t1 - t0) * bp[0]) * w, padY + h * 0.72f)
                                } else {
                                    ptOf(t0 + (t1 - t0) * bp[0], v0 + (v1 - v0) * bp[1])
                                }
                                val h2 = if (speed) {
                                    Offset(padX + (t0 + (t1 - t0) * bp[2]) * w, padY + h * 0.72f)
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
                                drag(down.id) { change ->
                                    change.consume()
                                    val nt = ((change.position.x - padX) / w).coerceIn(0f, 1f)
                                    val nx = ((nt - t0) / dtSeg).coerceIn(0.01f, 0.99f)
                                    if (speed) {
                                        if (handleIndex == 0) p0 = nx else p2 = nx
                                    } else {
                                        val nv = lo + (1f - ((change.position.y - padY) / h).coerceIn(0f, 1f)) * range
                                        val ny = if (abs(dvSeg) >= 1e-3f) ((nv - v0) / dvSeg).coerceIn(-1.5f, 2.5f) else if (handleIndex == 0) p1 else p3
                                        if (handleIndex == 0) {
                                            p0 = nx
                                            p1 = ny
                                        } else {
                                            p2 = nx
                                            p3 = ny
                                        }
                                    }
                                    state.editSelected(key = "value-curve-ease") { l ->
                                        l.withCurveSegmentEasing(ch, seg, Easing("cubicBezier", listOf(p0, p1, p2, p3)))
                                    }
                                }
                                state.endGesture()
                                return@awaitEachGesture
                            }

                            val hit = curKeys.indices.minByOrNull { i ->
                                val pt = if (speed) Offset(padX + curKeys[i].first * w, padY + h) else ptOf(curKeys[i].first, curKeys[i].second)
                                hypot(down.position.x - pt.x, down.position.y - pt.y)
                            }?.takeIf { i ->
                                val pt = if (speed) Offset(padX + curKeys[i].first * w, padY + h) else ptOf(curKeys[i].first, curKeys[i].second)
                                hypot(down.position.x - pt.x, down.position.y - pt.y) <= 24.dp.toPx()
                            }
                            if (hit == null) {
                                if (curKeys.size >= 2) {
                                    val tapT = ((down.position.x - padX) / w).coerceIn(0f, 1f)
                                    val segHit = curKeys.indexOfFirst { it.first > tapT }.let { idx ->
                                        if (idx <= 0) 1 else idx
                                    }.coerceIn(1, curKeys.lastIndex)
                                    chosenSeg = segHit
                                }
                                return@awaitEachGesture
                            }
                            if (hit > 0) chosenSeg = hit else if (curKeys.size >= 2) chosenSeg = 1
                            down.consume()
                            val fixedV = curKeys[hit].second
                            val loT = if (hit > 0) curKeys[hit - 1].first + 1e-3f else 0f
                            val hiT = if (hit < curKeys.lastIndex) curKeys[hit + 1].first - 1e-3f else 1f
                            drag(down.id) { change ->
                                change.consume()
                                val nt = ((change.position.x - padX) / w).coerceIn(loT, maxOf(loT, hiT))
                                val nv = if (speed) fixedV else lo + (1f - ((change.position.y - padY) / h).coerceIn(0f, 1f)) * range
                                state.editSelected(key = "value-curve") { l -> l.withCurveKeyframeMoved(ch, hit, nt, nv) }
                            }
                            state.endGesture()
                        }
                    },
            ) {
                val padX = 16.dp.toPx()
                val padY = 14.dp.toPx()
                val w = (size.width - 2f * padX).coerceAtLeast(1f)
                val h = (size.height - 2f * padY).coerceAtLeast(1f)
                val range = (vMax - vMin).coerceAtLeast(1e-4f)
                for (step in 0..4) {
                    val y = padY + h * step / 4f
                    val x = padX + w * step / 4f
                    drawLine(Am.OnDark.copy(alpha = 0.08f), Offset(padX, y), Offset(padX + w, y), 1.dp.toPx())
                    drawLine(Am.OnDark.copy(alpha = 0.06f), Offset(x, padY), Offset(x, padY + h), 1.dp.toPx())
                }
                val playX = padX + layer.t.coerceIn(0f, 1f) * w
                drawLine(
                    Am.OnDark.copy(alpha = 0.6f),
                    Offset(playX, padY),
                    Offset(playX, padY + h),
                    1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f)),
                )

                val curvePath = Path()
                for (i in samples.indices) {
                    val x = padX + (i / (samples.size - 1f)) * w
                    val y = padY + (1f - ((samples[i] - vMin) / range)) * h
                    if (i == 0) curvePath.moveTo(x, y) else curvePath.lineTo(x, y)
                }
                if (speedMode) {
                    val fillPath = Path().apply {
                        addPath(curvePath)
                        lineTo(padX + w, padY + h)
                        lineTo(padX, padY + h)
                        close()
                    }
                    drawPath(fillPath, Am.Accent.copy(alpha = 0.16f), style = Fill)
                }
                drawPath(curvePath, Am.Accent, style = Stroke(2.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

                if (activeSeg in 1..keys.lastIndex) {
                    val (t0, v0) = keys[activeSeg - 1]
                    val (t1, v1) = keys[activeSeg]
                    val anchor1: Offset
                    val anchor2: Offset
                    val handle1: Offset
                    val handle2: Offset
                    if (speedMode) {
                        anchor1 = Offset(padX + t0.coerceIn(0f, 1f) * w, padY + h * 0.72f)
                        anchor2 = Offset(padX + t1.coerceIn(0f, 1f) * w, padY + h * 0.72f)
                        handle1 = Offset(padX + (t0 + (t1 - t0) * bezierP[0]).coerceIn(0f, 1f) * w, padY + h * 0.72f)
                        handle2 = Offset(padX + (t0 + (t1 - t0) * bezierP[2]).coerceIn(0f, 1f) * w, padY + h * 0.72f)
                    } else {
                        anchor1 = Offset(padX + t0.coerceIn(0f, 1f) * w, padY + (1f - ((v0 - vMin) / range)) * h)
                        anchor2 = Offset(padX + t1.coerceIn(0f, 1f) * w, padY + (1f - ((v1 - vMin) / range)) * h)
                        val ht1 = t0 + (t1 - t0) * bezierP[0]
                        val hv1 = v0 + (v1 - v0) * bezierP[1]
                        val ht2 = t0 + (t1 - t0) * bezierP[2]
                        val hv2 = v0 + (v1 - v0) * bezierP[3]
                        handle1 = Offset(padX + ht1.coerceIn(0f, 1f) * w, padY + (1f - ((hv1 - vMin) / range)) * h)
                        handle2 = Offset(padX + ht2.coerceIn(0f, 1f) * w, padY + (1f - ((hv2 - vMin) / range)) * h)
                    }
                    drawLine(Am.OnDark.copy(alpha = 0.55f), anchor1, handle1, 1.5.dp.toPx())
                    drawLine(Am.OnDark.copy(alpha = 0.55f), anchor2, handle2, 1.5.dp.toPx())
                    for (hPt in listOf(handle1, handle2)) {
                        drawCircle(Am.Field, 5.dp.toPx(), hPt)
                        drawCircle(Am.OnDark, 5.dp.toPx(), hPt, style = Stroke(1.75.dp.toPx()))
                    }
                }

                keys.forEachIndexed { idx, (kt, kv) ->
                    val cx = padX + kt.coerceIn(0f, 1f) * w
                    val cy = if (speedMode) padY + h else padY + (1f - ((kv - vMin) / range)) * h
                    val isSegEnd = activeSeg in 1..keys.lastIndex && (idx == activeSeg || idx == activeSeg - 1)
                    drawDiamondMarker(
                        Offset(cx, cy),
                        5.5.dp.toPx(),
                        if (isSegEnd) Am.Accent else Am.OnDark,
                        if (isSegEnd) Am.Accent else Am.Field,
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
                String.format(Locale.US, "%.1fs", durationSec),
                Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 2.dp),
                color = Am.Caption.copy(alpha = 0.8f),
                fontSize = 9.sp,
            )
        }

        Row(
            Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val segText = if (keys.size >= 2 && activeSeg in 1..keys.lastIndex) " \u2022 KEY ${activeSeg}/${keys.lastIndex}" else ""
            Text(
                "$channelLabel \u2022 $readout$segText",
                color = Am.OnDark,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.curve_editor_add_key),
                    Modifier.clip(RoundedCornerShape(5.dp))
                        .background(Am.PanelInset)
                        .clickable { state.editSelected { it.withCurveKeyframeAdded(channel) } }
                        .padding(horizontal = 8.dp, vertical = 2.dp),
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
                        .padding(horizontal = 8.dp, vertical = 2.dp),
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
            .padding(horizontal = 7.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (active) Am.Accent else Am.Caption, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}
