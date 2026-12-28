package app.absentmotion.ui.home

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.absentmotion.ui.theme.Am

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
    val style = LocalTextStyle.current.merge(TextStyle(color = Am.Navy, fontSize = 20.sp, fontWeight = FontWeight.SemiBold))
    Text(TitleTrick.WORD, style = style, maxLines = 1)
}
