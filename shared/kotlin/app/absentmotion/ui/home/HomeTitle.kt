package app.absentmotion.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.launch

internal object TitleTrick {
    const val WORD = "Open Motion"
    const val SHORT = "OM"
    const val LENGTH_MS = 3700
    const val LOGO_DP = 32f
    val Kept = listOf(0, 5)
    val Arcs = listOf(floatArrayOf(200f, 130f), floatArrayOf(114f, 60f), floatArrayOf(64f, 24f))
    const val RADIUS = 24f / 55f
    const val STROKE = 7f / 55f
    const val DOT = 7f / 55f
    const val SPARK = 3.5f / 55f
    const val SPARK_X = 18.912f / 55f
    const val SPARK_Y = 14.776f / 55f

    private fun part(ms: Float, from: Int, to: Int): Float = ((ms - from) / (to - from)).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

    fun gathered(ms: Float): Float = part(ms, 0, 420) * (1f - part(ms, 3250, LENGTH_MS))
    fun leaving(gathered: Float): Float = (1f - gathered * 1.7f).coerceAtLeast(0f)
    fun folded(ms: Float): Float = part(ms, 900, 1300) * (1f - part(ms, 3050, 3350))
    fun drawn(ms: Float): Float = part(ms, 1000, 1600) * (1f - part(ms, 2900, 3200))
    fun turn(ms: Float): Float = -200f * (1f - part(ms, 1000, 1800)) + 120f * part(ms, 2900, 3200)
    fun dot(ms: Float): Float = drawn(ms) * (1f + 0.45f * part(ms, 1400, 1600) * (1f - part(ms, 1600, 1850)))
}

@Composable
internal fun HomeTitle() {
    val style = LocalTextStyle.current.merge(TextStyle(color = Am.Navy, fontSize = 22.sp, fontWeight = FontWeight.Medium))
    val measurer = rememberTextMeasurer()
    val at = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Text(TitleTrick.WORD, Modifier.pointerInput(Unit) {
        detectTapGestures {
            if (!at.isRunning) scope.launch {
                at.snapTo(0f)
                at.animateTo(TitleTrick.LENGTH_MS.toFloat(), tween(TitleTrick.LENGTH_MS, easing = LinearEasing))
                at.snapTo(0f)
            }
        }
    }.drawWithCache {
        val word = measurer.measure(TitleTrick.WORD, style)
        val letters = TitleTrick.WORD.map { measurer.measure(it.toString(), style) }
        val short = TitleTrick.SHORT.map { measurer.measure(it.toString(), style) }
        onDrawWithContent {
            val ms = at.value
            if (ms <= 0f) { drawContent(); return@onDrawWithContent }
            val gathered = TitleTrick.gathered(ms)
            val folded = TitleTrick.folded(ms)
            val left = (size.width - short.sumOf { it.size.width }) / 2f
            fun x(i: Int) = word.getHorizontalPosition(i, true) + (size.width - word.size.width) / 2f
            fun near(slot: Int) = left + short.take(slot).sumOf { it.size.width }
            scale(1f - 0.5f * folded) {
                letters.forEachIndexed { i, letter ->
                    val slot = TitleTrick.Kept.indexOf(i)
                    val split = TitleTrick.Kept.last()
                    val goal = if (slot >= 0) near(slot) else near(if (i < split) TitleTrick.Kept.lastIndex else TitleTrick.Kept.size) - letter.size.width / 2f
                    val from = x(i) + (goal - x(i)) * gathered
                    val swaps = false
                    drawText(letter, Am.Navy, Offset(from, 0f), alpha = (if (slot >= 0 && !swaps) 1f else TitleTrick.leaving(gathered)) * (1f - folded))
                    if (swaps) drawText(short[1], Am.Navy, Offset(from, 0f), alpha = gathered * (1f - folded))
                }
            }
            drawLogo(ms)
        }
    }, style = style)
}

private fun DrawScope.drawLogo(ms: Float) {
    val drawn = TitleTrick.drawn(ms)
    if (drawn <= 0f) return
    val whole = TitleTrick.LOGO_DP.dp.toPx()
    val radius = TitleTrick.RADIUS * whole
    val dot = TitleTrick.dot(ms)
    rotate(TitleTrick.turn(ms)) {
        TitleTrick.Arcs.forEach { (from, sweep) ->
            drawArc(Am.Navy, from, sweep * drawn, false, center - Offset(radius, radius), Size(radius * 2f, radius * 2f), style = Stroke(TitleTrick.STROKE * whole, cap = StrokeCap.Round), alpha = (drawn * 3f).coerceAtMost(1f))
        }
        drawCircle(Am.Navy, TitleTrick.SPARK * whole * dot, center + Offset(TitleTrick.SPARK_X * whole, TitleTrick.SPARK_Y * whole))
    }
    drawCircle(Am.Navy, TitleTrick.DOT * whole * dot, center)
}
