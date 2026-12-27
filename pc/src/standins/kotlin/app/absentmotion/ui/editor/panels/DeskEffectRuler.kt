package app.absentmotion.ui.editor.panels

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import app.absentmotion.editor.Glide
import app.absentmotion.platform.PlatformFeatures
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private const val RestMs = 350L

@Composable
internal fun EffectRuler(
    value: Float, step: Float, min: Float, max: Float, enabled: Boolean,
    onStart: () -> Unit, onValue: (Float) -> Unit, onEnd: () -> Unit,
    modifier: Modifier = Modifier, default: Float? = null, vibrate: Boolean = true, between: Boolean = false,
) {
    val density = LocalDensity.current.density
    val spacing = 5.5f * density
    val s = step.takeIf { it > 0f } ?: 1f
    val current by rememberUpdatedState(value)
    val start by rememberUpdatedState(onStart)
    val change by rememberUpdatedState(onValue)
    val end by rememberUpdatedState(onEnd)
    val scope = rememberCoroutineScope()
    var carry by remember { mutableFloatStateOf(0f) }
    var flingJob by remember { mutableStateOf<Job?>(null) }
    fun clamp(v: Float) = ((v / s).roundToInt() * s).coerceIn(min, max)
    Canvas(modifier
        .then(if (enabled) app.absentmotion.platform.dragPastEdge(vertical = false) else Modifier)
        .pointerInput(enabled, s, min, max) {
            if (!enabled) return@pointerInput
            val tracker = VelocityTracker()
            detectHorizontalDragGestures(
                onDragStart = {
                    flingJob?.cancel()
                    flingJob = null
                    tracker.resetTracking()
                    Glide.stop()
                    carry = current
                    start()
                },
                onDragEnd = {
                    if (PlatformFeatures.desktop) {
                        end()
                    } else {
                        val vx = tracker.calculateVelocity().x
                        if (abs(vx) <= 120f * density) {
                            end()
                        } else {
                            val job = scope.launch {
                                var prev = 0f
                                try {
                                    AnimationState(0f, vx).animateDecay(exponentialDecay(frictionMultiplier = 1.6f)) {
                                        val dx = this.value - prev
                                        prev = this.value
                                        carry = (carry - dx / spacing * s).coerceIn(min, max)
                                        val next = clamp(carry)
                                        if (next != current) change(next)
                                        if (carry <= min || carry >= max) cancelAnimation()
                                    }
                                } finally {
                                    flingJob = null
                                    end()
                                }
                            }
                            flingJob = job
                        }
                    }
                },
                onDragCancel = { flingJob?.cancel(); flingJob = null; end() },
            ) { change2, dx ->
                if (!PlatformFeatures.desktop) tracker.addPosition(change2.uptimeMillis, change2.position)
                change2.consume()
                carry = (carry - dx / spacing * s).coerceIn(min, max)
                val next = clamp(carry)
                if (next != current) change(next)
            }
        }
        .pointerInput(enabled, default) {
            if (!enabled || default == null) return@pointerInput
            detectTapGestures(onDoubleTap = { start(); change(clamp(default)); end() })
        }
        .pointerInput(enabled, s, min, max) {
            if (!enabled) return@pointerInput
            coroutineScope {
                var pending = 0f
                var target = 0f
                var open = false
                var closing: Job? = null
                var passing = Long.MIN_VALUE / 2
                try {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent()
                            val now = e.changes.firstOrNull()?.uptimeMillis ?: continue
                            if (e.type == PointerEventType.Enter) passing = now
                            if (e.type != PointerEventType.Scroll || e.changes.first().isConsumed) continue
                            if (!open && now - passing < RestMs) { passing = now; continue }
                            val d = e.changes.first().scrollDelta
                            val amount = if (abs(d.x) > abs(d.y)) d.x else d.y
                            if (amount == 0f) continue
                            e.changes.forEach { it.consume() }
                            pending += amount
                            val steps = pending.toInt()
                            if (steps == 0) continue
                            pending -= steps
                            if (!open) { start(); open = true; target = current }
                            target = clamp(target - steps * s)
                            change(target)
                            closing?.cancel()
                            closing = launch { delay(300); open = false; pending = 0f; end() }
                        }
                    }
                } finally { if (open) end() }
            }
        }
    ) {
        val mid = size.width / 2f
        val ticks = (size.width / spacing / 2).toInt() + 2
        val origin = if (min < -1e30f) 0f else min
        val base = (value - origin) / s
        val frac = base - base.toInt()
        for (i in -ticks..ticks) {
            val x = mid + (i - frac) * spacing
            if (x < 8f * density || x > size.width - 8f * density) continue
            val index = base.toInt() + i
            val at = origin + index * s
            if (at < min - s / 2 || at > max + s / 2) continue
            val big = index % 10 == 0
            val h = size.height * if (big) 0.5f else 0.28f
            drawLine(if (enabled) Am.OnDarkDim else Am.Inactive, Offset(x, (size.height - h) / 2f), Offset(x, (size.height + h) / 2f), strokeWidth = 0.5f * density + if (big) 0.5f * density else 0f, cap = StrokeCap.Round)
        }
        drawLine(if (enabled) Am.Accent else Am.Inactive, Offset(mid, size.height * 0.15f), Offset(mid, size.height * 0.85f), strokeWidth = 1.5f * density, cap = StrokeCap.Round)
    }
}
