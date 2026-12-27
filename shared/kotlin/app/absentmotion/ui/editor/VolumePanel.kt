package app.absentmotion.ui.editor

import app.absentmotion.editor.openEasing
import app.absentmotion.ui.editor.panels.typeOnDoubleTap
import app.absentmotion.platform.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.audio.GainRef
import app.absentmotion.audio.MAX_GAIN
import app.absentmotion.audio.audioEffects
import app.absentmotion.audio.gain
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.KeyTarget
import app.absentmotion.editor.KeypadField
import app.absentmotion.editor.KeypadRequest
import app.absentmotion.editor.setGain
import app.absentmotion.editor.toggleKeyframe
import app.absentmotion.ui.editor.panels.EasingPanel
import app.absentmotion.ui.editor.panels.PanelIcon
import app.absentmotion.ui.editor.panels.dimmed
import app.absentmotion.ui.editor.panels.px
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Swap
import app.absentmotion.model.Layer
import androidx.compose.foundation.layout.fillMaxSize
import kotlin.math.roundToInt
import app.absentmotion.ui.editor.panels.sliderSemantics
import app.absentmotion.ui.HoldName

internal val VolumeGreen get() = Am.AccentLit
internal val VolumeBoost get() = Am.Gold
private val TrackOff get() = Am.Well
internal val ValueBox get() = Am.PanelInset
private val SliderPad = 45.px
private val ThumbRadius = 5.9.dp
private val BarShape = RoundedCornerShape(4.dp)

private fun gainToFraction(gain: Float): Float {
    val g = gain.coerceIn(0f, MAX_GAIN)
    return if (g <= 1f) g * 0.5f else 0.5f + ((g - 1f) / (MAX_GAIN - 1f)) * 0.5f
}

private fun fractionToGain(fraction: Float): Float {
    val f = fraction.coerceIn(0f, 1f)
    if (kotlin.math.abs(f - 0.5f) <= 0.025f) return 1f
    val raw = if (f <= 0.5f) f * 2f else 1f + (f - 0.5f) * 2f * (MAX_GAIN - 1f)
    return (raw * 100f).roundToInt() / 100f
}

@Composable
internal fun VolumePanel(state: EditorState, modifier: Modifier = Modifier) {
    val layer = state.selected ?: return
    DisposableEffect(Unit) {
        onDispose { if (!state.effectBrowserOpen && state.audioFxFocus == null) state.volumeOpen = false; state.easingOpen = false; state.keyTarget = null }
    }
    val direct = remember { state.audioFxFocus != null }
    var effects by remember { mutableStateOf(direct) }
    LaunchedEffect(state.audioFxFocus) { if (state.audioFxFocus != null) effects = true }
    Swap(effects, modifier, rise = 0.dp) {
        if (effects) AudioEffectsPanel(state, Modifier.fillMaxSize()) { if (direct) state.volumeOpen = false else effects = false }
        else VolumeMain(state, layer, Modifier.fillMaxSize()) { state.easingOpen = false; effects = true }
    }
}

@Composable
private fun VolumeMain(state: EditorState, layer: Layer, modifier: Modifier, openEffects: () -> Unit) {
    SideEffect { state.keyTarget = KeyTarget(GainRef, "1.000000") }
    BackHandler { if (state.easingOpen) state.easingOpen = false else state.volumeOpen = false }
    if (state.easingOpen && !LocalRail.current) {
        EasingPanel(state, modifier)
        return
    }
    val percent = (layer.gain * 100).roundToInt()
    val volumeLabel = stringResource(R.string.volume_volume)
    Column(modifier.background(Am.Panel).padding(start = 62.px, top = 42.px, end = 62.px)) {
        Row(Modifier.fillMaxWidth().height(107.px).clip(BarShape).background(Am.Button)) {
            val count = layer.audioEffects.size
            Box(Modifier.weight(1f).fillMaxHeight().clickable(onClick = openEffects).padding(start = 14.dp), Alignment.CenterStart) {
                Text(if (count == 0) stringResource(R.string.volume_audio_effects) else stringResource(R.string.volume_audio_effects_count, count.toString()), color = Am.OnDark, fontSize = 14.sp, maxLines = 1)
            }
            Box(Modifier.width(183.px).fillMaxHeight().clickable { state.volumeOpen = false }, Alignment.Center) {
                DeskTip(volumeLabel) { Icon(AudioIcons.Speaker, volumeLabel, Modifier.size(32.dp), tint = VolumeGreen) }
                HoldName(volumeLabel)
                Canvas(Modifier.align(Alignment.BottomStart).padding(start = 14.px, bottom = 14.px).size(4.dp)) {
                    drawPath(Path().apply { moveTo(0f, 0f); lineTo(0f, size.height); lineTo(size.width, size.height); close() }, Am.OnDark.copy(alpha = 0.3f))
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(365.px).clip(BarShape).background(Am.TimelineBg)) {
            Column(Modifier.width(140.px).fillMaxHeight().padding(top = 11.px)) {
                RecordingKeyframeButton(state, Modifier.fillMaxWidth().height(118.px), onClick = { state.toggleKeyframe() }) {
                    PanelIcon(if (layer.onKeyframe(GainRef)) PanelIcons.KeyframeRemove else PanelIcons.Keyframe, Am.OnDark, description = stringResource(if (layer.onKeyframe(GainRef)) R.string.a11y_remove_keyframe else R.string.a11y_add_keyframe))
                    HoldName(stringResource(if (layer.onKeyframe(GainRef)) R.string.a11y_remove_keyframe else R.string.a11y_add_keyframe))
                }
                Box(Modifier.fillMaxWidth().height(118.px).clickable { state.openEasing(layer, GainRef) }, Alignment.Center) {
                    PanelIcon(PanelIcons.Easing, Am.OnDark, description = stringResource(R.string.a11y_easing))
                    HoldName(stringResource(R.string.a11y_easing))
                }
            }
            Row(Modifier.weight(1f).fillMaxHeight().padding(end = 24.px), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(42.px))
                Icon(AudioIcons.Level, null, Modifier.size(15.dp, 12.dp), tint = if (percent > 100) VolumeBoost else Am.OnDark.copy(alpha = 0.5f))
                Spacer(Modifier.width(20.px))
                VolumeSlider(percent, state, Modifier.weight(1f).height(113.px))
                Spacer(Modifier.width(20.px))
                Box(Modifier.width(172.px).height(101.px).clip(RoundedCornerShape(4.dp)).background(ValueBox).typeOnDoubleTap {
                    state.keypad = KeypadRequest(listOf(KeypadField(volumeLabel, layer.gain * 100, "%", 0f, MAX_GAIN * 100)), 0) { values ->
                        state.setGain(values[0].coerceIn(0f, MAX_GAIN * 100) / 100f)
                    }
                }, Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("$percent%", color = if (percent > 100) VolumeBoost else Am.OnDark, fontSize = 14.sp, maxLines = 1)
                        Text(MeterBallistics.decibels(layer.gain, 1) + " dB", color = Am.OnDark.copy(alpha = 0.6f), fontSize = 10.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun VolumeSlider(percent: Int, state: EditorState, modifier: Modifier) {
    Canvas(modifier.sliderSemantics(percent / 100f, 0f..MAX_GAIN) { state.setGain((it * 100).roundToInt() / 100f, "gain"); state.endGesture() }.pointerInput(state) { volumeGestures(state) }) { drawVolumeSlider(percent) }
}

internal suspend fun PointerInputScope.volumeGestures(state: EditorState) {
    awaitEachGesture {
        val down = awaitFirstDown()
        fun update(x: Float) {
            val pad = SliderPad.toPx()
            val fraction = ((x - pad) / (size.width - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
            state.setGain(fractionToGain(fraction), "gain")
        }
        down.consume()
        update(down.position.x)
        try {
            do {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.pressed) { change.consume(); update(change.position.x) }
            } while (event.changes.any { it.pressed })
        } finally { state.endGesture() }
    }
}

internal fun DrawScope.drawVolumeSlider(percent: Int) {
    val pad = SliderPad.toPx()
    val cy = size.height / 2
    val span = (size.width - 2 * pad).coerceAtLeast(1f)
    val unityX = pad + span * 0.5f
    val x = pad + span * gainToFraction(percent / 100f)
    val thickness = 6.px.toPx()
    drawLine(TrackOff, Offset(pad, cy), Offset(size.width - pad, cy), thickness, StrokeCap.Round)
    drawLine(Am.OnDark.copy(alpha = 0.35f), Offset(unityX, cy - 6.dp.toPx()), Offset(unityX, cy + 6.dp.toPx()), 1.5.dp.toPx(), StrokeCap.Round)
    val normalEnd = minOf(x, unityX)
    if (normalEnd > pad) drawLine(VolumeGreen, Offset(pad, cy), Offset(normalEnd, cy), thickness, StrokeCap.Round)
    if (x > unityX) drawLine(VolumeBoost, Offset(unityX, cy), Offset(x, cy), thickness, StrokeCap.Round)
    drawCircle(if (percent > 100) VolumeBoost else VolumeGreen, ThumbRadius.toPx(), Offset(x, cy))
}
