package app.absentmotion.ui.editor

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.audio.LiveMix
import app.absentmotion.editor.EditorState
import app.absentmotion.ui.theme.Am
import kotlin.math.exp
import kotlin.math.log10

private val MixRed = Color(0xFFFF3B30)
private val MixYellow = Color(0xFFFFCC00)
private val MixGreen = Color(0xFF34C759)
private val Digits: TextStyle @Composable get() = TextStyle(fontFeatureSettings = "tnum", fontFamily = androidx.compose.material3.LocalTextStyle.current.fontFamily)
private val BarWidth = 5.dp
private val BarGap = 2.dp
private val StripWidth = 18.dp

internal class MeterBallistics {
    var shown by mutableFloatStateOf(0f)
        private set
    var peak by mutableFloatStateOf(0f)
        private set
    var clip by mutableFloatStateOf(0f)
        private set
    private var age = 0f

    fun reset() { shown = 0f; peak = 0f; clip = 0f; age = 0f }

    fun step(level: Float, dt: Float) {
        shown = maxOf(position(level), shown * exp(-dt / 0.11f)).takeIf { it >= 0.002f } ?: 0f
        if (shown >= peak) { peak = shown; age = 0f }
        else { age += dt; if (age > 0.6f) peak = maxOf(shown, peak - 1.5f * dt) }
        clip = if (level >= 1f) 0.5f else maxOf(0f, clip - dt)
    }

    val moving: Boolean get() = shown > 0f || peak > 0f || clip > 0f

    companion object {
        fun position(level: Float): Float = if (level > 0f) (1f + 20f * log10(level) / 48f).coerceIn(0f, 1f) else 0f

        fun decibels(level: Float, decimals: Int): String = if (level <= 0f) "−∞" else String.format(java.util.Locale.ROOT, "%.${decimals}f", 20f * log10(level)).replace('-', '−')
    }
}

internal class MasterLevels(private val mix: LiveMix) {
    val left = MeterBallistics()
    val right = MeterBallistics()
    var highest by mutableFloatStateOf(mix.highest)
        private set

    suspend fun follow(playing: Boolean) {
        if (playing) mix.restart()
        var last = withFrameNanos { it }
        var after = 0f
        while (playing || after < 0.5f || left.moving || right.moving) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1e9f).coerceIn(0f, 0.1f)
            last = now
            if (!playing) after += dt
            left.step(if (playing) mix.masterLeft else 0f, dt)
            right.step(if (playing) mix.masterRight else 0f, dt)
            highest = mix.highest
        }
    }
}

internal fun meterStart(width: Dp, height: Dp, reserveEnd: Dp, sceneWidth: Int, sceneHeight: Int): Dp {
    val free = width - minOf(reserveEnd, width / 2)
    val canvas = sceneWidth * minOf(free.value / sceneWidth, height.value / sceneHeight)
    val margin = (minOf(width.value / 2, free.value - canvas / 2) - canvas / 2).dp
    return if (margin >= StripWidth + 8.dp) ((margin - StripWidth) / 2).coerceAtMost(12.dp) else 0.dp
}

@Composable
internal fun MasterMeter(state: EditorState, reserveEnd: Dp, modifier: Modifier = Modifier) {
    val mix = state.engine.audio?.mix ?: return
    BoxWithConstraints(modifier.fillMaxSize()) {
        val start = meterStart(maxWidth, maxHeight, reserveEnd, state.scene.width, state.scene.height)
        val top = if (state.spaceView == null) 72.dp else 88.dp
        MeterReadout(
            state, mix,
            Modifier.align(Alignment.TopStart).padding(start = start, top = top).width(StripWidth).height((maxHeight - top - 12.dp).coerceIn(80.dp, 240.dp))
                .graphicsLayer(shape = RoundedCornerShape(6.dp), clip = true).background(Color.Black.copy(alpha = 0.45f)).padding(vertical = 6.dp),
            bar = 4.dp, labelSize = 8.sp, decimals = 0,
        )
    }
}

@Composable
internal fun DeskMasterMeter(state: EditorState, height: Dp, modifier: Modifier = Modifier) {
    Box(modifier.background(Am.Panel).padding(top = 10.dp, bottom = 8.dp), contentAlignment = Alignment.TopCenter) {
        val mix = state.engine.audio?.mix ?: return@Box
        MeterReadout(state, mix, Modifier.heightIn(max = height - 18.dp).fillMaxHeight(), bar = BarWidth, labelSize = 9.sp, decimals = 1)
    }
}

@Composable
private fun MeterReadout(state: EditorState, mix: LiveMix, modifier: Modifier, bar: Dp, labelSize: TextUnit, decimals: Int) {
    val levels = remember(mix) { MasterLevels(mix) }
    val playing = state.playing
    LaunchedEffect(levels, playing) { levels.follow(playing) }
    val label = stringResource(R.string.meter_master)
    Column(modifier.fillMaxWidth().semantics { contentDescription = label }, horizontalAlignment = Alignment.CenterHorizontally) {
        ChannelMeter(levels.left, levels.right, Modifier.weight(1f), bar = bar, labelSize = labelSize)
        Text(MeterBallistics.decibels(levels.highest, decimals), Modifier.padding(top = 4.dp).wrapContentWidth(unbounded = true), color = Am.OnDark, fontSize = (labelSize.value + 1f).sp, style = Digits, maxLines = 1, softWrap = false)
        Text("dB", color = Am.OnDarkDim, fontSize = labelSize, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun ChannelMeter(l: MeterBallistics, r: MeterBallistics, modifier: Modifier, bar: Dp, labelSize: TextUnit) {
    val label = Am.OnDarkDim
    Column(modifier.width(bar * 2 + BarGap), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.weight(1f), Arrangement.spacedBy(BarGap)) {
            Bar(l, Modifier.width(bar).fillMaxHeight())
            Bar(r, Modifier.width(bar).fillMaxHeight())
        }
        Row(Modifier.padding(top = 3.dp), Arrangement.spacedBy(BarGap)) {
            Text(stringResource(R.string.meter_left_short), Modifier.width(bar).wrapContentWidth(unbounded = true), color = label, fontSize = labelSize, maxLines = 1, softWrap = false)
            Text(stringResource(R.string.meter_right_short), Modifier.width(bar).wrapContentWidth(unbounded = true), color = label, fontSize = labelSize, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun Bar(meter: MeterBallistics, modifier: Modifier) {
    Spacer(modifier.drawWithCache {
        val ramp = meterBarRamp(size.height)
        onDrawBehind { drawMeterBar(meter, ramp) }
    })
}

internal fun meterBarRamp(height: Float): Brush = Brush.verticalGradient(0f to MixRed, 0.3f to MixYellow, 1f to MixGreen, startY = 0f, endY = height)

internal fun DrawScope.drawMeterBar(meter: MeterBallistics, ramp: Brush) {
    val h = size.height
    val tick = 2.dp.toPx()
    drawRoundRect(Am.Deepest, cornerRadius = CornerRadius(2.dp.toPx()))
    val shown = meter.shown
    if (shown > 0f) drawRect(ramp, Offset(0f, h * (1f - shown)), Size(size.width, h * shown))
    val peak = meter.peak
    if (peak > 0f) drawRect(Color.White.copy(alpha = 0.7f), Offset(0f, (h * (1f - peak)).coerceIn(0f, h - tick)), Size(size.width, tick))
    if (meter.clip > 0f) drawRect(MixRed, Offset.Zero, Size(size.width, 3.dp.toPx()))
}
