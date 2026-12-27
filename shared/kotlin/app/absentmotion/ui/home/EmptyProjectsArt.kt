package app.absentmotion.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.absentmotion.ui.theme.Am

@Composable
internal fun EmptyProjectsArt(modifier: Modifier = Modifier) {
    Canvas(modifier.size(220.dp, 160.dp).clearAndSetSemantics {}) { drawEmptyProjects() }
}

internal fun DrawScope.drawEmptyProjects() {
    val accent = Am.HomeAccent
    val card = Am.Card
    val back = Am.HomePanel
    val line = Am.HomeLine
    val ink = Am.Navy
    val onAccent = Am.OnAccent
    val u = size.width / 220f
    fun p(x: Float, y: Float) = Offset(x * u, y * u)
    drawCircle(accent.copy(alpha = 0.06f), 98f * u, p(110f, 82f))
    drawCircle(accent.copy(alpha = 0.10f), 72f * u, p(110f, 82f))
    rotate(8f, p(122f, 80f)) {
        drawRoundRect(back, p(62f, 38f), Size(120f * u, 84f * u), CornerRadius(14f * u))
        drawRoundRect(line, p(62f, 38f), Size(120f * u, 84f * u), CornerRadius(14f * u), style = Stroke(1.5f * u))
    }
    rotate(-6f, p(105f, 84f)) {
        drawRoundRect(card, p(45f, 42f), Size(120f * u, 84f * u), CornerRadius(14f * u))
        drawRoundRect(line, p(45f, 42f), Size(120f * u, 84f * u), CornerRadius(14f * u), style = Stroke(1.5f * u))
        drawLine(line, p(57f, 114f), p(153f, 114f), 3f * u, StrokeCap.Round)
        drawLine(accent, p(57f, 114f), p(101f, 114f), 3f * u, StrokeCap.Round)
        drawCircle(accent, 4f * u, p(101f, 114f))
        val motion = Path().apply {
            moveTo(60f * u, 96f * u)
            cubicTo(80f * u, 56f * u, 112f * u, 104f * u, 146f * u, 62f * u)
        }
        drawPath(motion, accent.copy(alpha = 0.85f), style = Stroke(2.5f * u, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * u, 5f * u))))
        diamond(p(60f, 96f), 5.5f * u, ink)
        diamond(p(98f, 79.5f), 5.5f * u, ink)
        drawCircle(accent, 10f * u, p(146f, 62f))
        drawCircle(Color.White.copy(alpha = 0.55f), 3.5f * u, p(142.5f, 58.5f))
    }
    drawCircle(accent, 17f * u, p(168f, 126f))
    drawCircle(card, 17f * u, p(168f, 126f), style = Stroke(3f * u))
    drawLine(onAccent, p(161f, 126f), p(175f, 126f), 3f * u, StrokeCap.Round)
    drawLine(onAccent, p(168f, 119f), p(168f, 133f), 3f * u, StrokeCap.Round)
    sparkle(p(38f, 40f), 8f * u, accent)
    sparkle(p(188f, 34f), 6f * u, ink.copy(alpha = 0.45f))
    sparkle(p(28f, 116f), 4.5f * u, ink.copy(alpha = 0.3f))
    sparkle(p(200f, 92f), 4f * u, accent.copy(alpha = 0.7f))
}

private fun DrawScope.diamond(at: Offset, r: Float, color: Color) {
    drawPath(Path().apply {
        moveTo(at.x, at.y - r)
        lineTo(at.x + r, at.y)
        lineTo(at.x, at.y + r)
        lineTo(at.x - r, at.y)
        close()
    }, color)
}

private fun DrawScope.sparkle(at: Offset, r: Float, color: Color) {
    val k = r * 0.26f
    drawPath(Path().apply {
        moveTo(at.x, at.y - r)
        lineTo(at.x + k, at.y - k)
        lineTo(at.x + r, at.y)
        lineTo(at.x + k, at.y + k)
        lineTo(at.x, at.y + r)
        lineTo(at.x - k, at.y + k)
        lineTo(at.x - r, at.y)
        lineTo(at.x - k, at.y - k)
        close()
    }, color)
}
