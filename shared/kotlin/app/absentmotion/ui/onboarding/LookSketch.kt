package app.absentmotion.ui.onboarding

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import app.absentmotion.desk.ShortcutPlatform
import app.absentmotion.platform.PlatformFeatures
import app.absentmotion.ui.theme.Palette

enum class LookForm(val width: Float, val height: Float) {
    Phone(180f, 390f), Tablet(320f, 232f), Computer(320f, 200f);

    val ratio: Float get() = width / height
}

internal fun DrawScope.drawLook(form: LookForm, p: Palette, floating: Boolean = false, mac: Boolean? = windowDots) = scale(size.width / form.width, Offset.Zero) {
    drawRect(p.HomeBg, size = Size(form.width, form.height * 2f))
    if (form == LookForm.Computer) computerHome(p, mac) else touchHome(p, form, floating)
}

internal fun DrawScope.drawSystemLook(form: LookForm, light: Palette, dark: Palette, floating: Boolean = false, mac: Boolean? = windowDots) {
    drawLook(form, light, floating, mac)
    clipRect(left = (size.width / 2f).toInt().toFloat()) { drawLook(form, dark, floating, mac) }
}

private val windowDots: Boolean? = if (PlatformFeatures.desktop) ShortcutPlatform.mac else null

private fun DrawScope.computerHome(p: Palette, mac: Boolean?) {
    val from = if (mac == true) 42f else 14f
    if (mac == true) for ((i, c) in listOf(0xFFFF5F57, 0xFFFEBC2E, 0xFF28C840).withIndex()) drawCircle(Color(c), 3f, Offset(14f + i * 9f, 12f))
    else if (mac == false) {
        drawLine(p.HomeMid, Offset(272f, 12f), Offset(278f, 12f), 1f)
        drawRect(p.HomeMid, Offset(287.5f, 9.5f), Size(5f, 5f), style = Stroke(1f))
        drawLine(p.HomeMid, Offset(302f, 9f), Offset(308f, 15f), 1f)
        drawLine(p.HomeMid, Offset(308f, 9f), Offset(302f, 15f), 1f)
    }
    menu(p, from, 12f, 8f)
    bar(p.HomeInk, from + 13f, 9.5f, 44f, 5f)

    bar(p.Navy, 12f, 26f, 46f, 17f, 8.5f)
    bar(p.OnNavy, 22f, 32.5f, 26f, 4f)
    bar(p.HomeDim, 70f, 32.5f, 22f, 4f)
    bar(p.HomeDim, 104f, 32.5f, 26f, 4f)
    bar(p.HomeDim, 140f, 32.5f, 16f, 4f)
    bar(p.Card, 188f, 26f, 50f, 17f, 5f)
    drawCircle(p.HomeDim, 2.6f, Offset(198f, 34f), style = Stroke(1.1f))
    drawLine(p.HomeDim, Offset(200f, 36f), Offset(202f, 38f), 1.1f, StrokeCap.Round)
    bar(p.HomeFaint, 207f, 32.5f, 20f, 4f)
    bar(p.Accent, 244f, 26f, 64f, 17f, 5f)
    plus(p.OnAccent, 254f, 34.5f, 3.4f, 1.5f)
    bar(p.OnAccent, 263f, 32.5f, 36f, 4f)

    bar(p.HomeInk, 12f, 56f, 66f, 7f)
    for (i in 0 until 6) {
        val x = 12f + i % 3 * 102f
        val y = 74f + i / 3 * 84f
        val card = Path().apply { addRoundRect(RoundRect(Rect(Offset(x, y), Size(92f, 75f)), CornerRadius(6f))) }
        clipPath(card) {
            drawRect(p.Card, Offset(x, y), Size(92f, 75f))
            picture(i, x, y, 92f, 51f)
            length(x + 5f, y + 40f)
        }
        drawPath(card, p.HomeLine, style = Stroke(1f))
        bar(p.HomeInk, x + 7f, y + 57.5f, listOf(40f, 30f, 46f)[i % 3], 4.5f)
        bar(p.HomeFaint, x + 7f, y + 66f, 58f, 3.5f)
    }
}

private fun DrawScope.touchHome(p: Palette, form: LookForm, floating: Boolean) {
    val w = form.width
    val h = form.height
    val middle = w / 2f
    val phone = form == LookForm.Phone
    val top = if (phone) 30f else 18f
    menu(p, 14f, top, 11f)
    bar(p.HomeInk, middle - 32f, top - 3.5f, 64f, 7f)
    drawCircle(p.HomeInk, 4.6f, Offset(w - 38f, top), style = Stroke(1.6f))
    drawCircle(p.HomeInk, 1.4f, Offset(w - 38f, top))
    drawCircle(p.HomeInk, 4.4f, Offset(w - 19f, top - 0.6f), style = Stroke(1.6f))
    drawLine(p.HomeInk, Offset(w - 15.6f, top + 2.8f), Offset(w - 12.6f, top + 5.8f), 1.6f, StrokeCap.Round)

    val chips = top + 19f
    bar(p.Navy, 12f, chips, 50f, 20f, 10f)
    bar(p.OnNavy, 22f, chips + 7.5f, 30f, 5f)
    for (x in listOf(67f, 112f)) {
        bar(p.Card, x, chips, 40f, 20f, 10f)
        bar(p.HomeDim, x + 9f, chips + 7.5f, 22f, 5f)
    }
    bar(p.HomeInk, 12f, chips + 33f, 66f, 7.5f)

    val columns = if (phone) 1 else 2
    val wide = (w - 24f - (columns - 1) * 10f) / columns
    var y = chips + 50f
    var i = 0
    while (y < h) {
        for (c in 0 until columns) projectRow(p, i++, 12f + c * (wide + 10f), y, wide)
        y += 60f
    }

    val bottom = h - if (phone) 50f else 42f
    val plusY = if (floating) bottom + 16f else bottom + 2f
    if (floating) {
        val left = if (phone) 10f else middle - 110f
        bar(p.Card, left, bottom - 2f, 2f * (middle - left), 36f, 18f)
        drawRoundRect(p.HomeLine, Offset(left, bottom - 2f), Size(2f * (middle - left), 36f), CornerRadius(18f), Stroke(1f))
    } else {
        drawRect(p.Card, Offset(0f, bottom), Size(w, h))
        drawLine(p.HomeLine, Offset(0f, bottom), Offset(w, bottom), 1f)
    }
    for ((n, x) in listOf(-66f, -36f, 36f, 66f).withIndex()) tab(p, n, middle + x, bottom + if (floating) 12f else 15f)
    drawCircle(p.Accent, 17f, Offset(middle, plusY))
    plus(p.OnAccent, middle, plusY, 6.5f, 2.2f)
}

private fun DrawScope.projectRow(p: Palette, i: Int, x: Float, y: Float, w: Float) {
    bar(p.Card, x, y, w, 52f, 8f)
    val thumb = Path().apply { addRoundRect(RoundRect(Rect(Offset(x + 6f, y + 6f), Size(40f, 40f)), CornerRadius(6f))) }
    clipPath(thumb) {
        picture(i, x + 6f, y + 6f, 40f, 40f)
        length(x + 9f, y + 36f)
    }
    bar(p.HomeInk, x + 55f, y + 11f, listOf(58f, 44f, 52f)[i % 3], 6f)
    for ((n, d) in listOf(24f, 20f).withIndex()) {
        bar(p.HomeFaint, x + 55f, y + 25f + n * 9f, d, 4f)
        bar(p.HomeFaint, x + 85f, y + 25f + n * 9f, 22f, 4f)
    }
    for (d in 0..2) drawCircle(p.HomeDim, 1.3f, Offset(x + w - 16f + d * 4.4f, y + 26f))
}

private fun DrawScope.tab(p: Palette, i: Int, x: Float, y: Float) {
    val c = p.Navy
    val line = Stroke(1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    when (i) {
        0 -> {
            bar(c, x - 6f, y - 6f, 12f, 12f, 2.5f)
            drawPath(triangle(x - 2f, y - 3f, 5.4f, 6f), p.OnNavy)
        }
        1 -> {
            drawCircle(c, 2.9f, Offset(x - 1.5f, y - 3f), style = line)
            drawPath(Path().apply { moveTo(x - 7f, y + 6f); cubicTo(x - 7f, y - 0.5f, x + 4f, y - 0.5f, x + 4f, y + 6f) }, c, style = line)
            drawPath(Path().apply { moveTo(x + 4f, y - 5.6f); cubicTo(x + 7f, y - 4.8f, x + 7f, y - 1.2f, x + 4f, y - 0.4f) }, c, style = line)
        }
        2 -> {
            drawRoundRect(c, Offset(x - 6f, y - 6f), Size(12f, 5f), CornerRadius(1.4f), line)
            drawRoundRect(c, Offset(x - 6f, y + 2f), Size(5f, 4f), CornerRadius(1.4f), line)
            drawRoundRect(c, Offset(x + 2f, y + 2f), Size(4f, 4f), CornerRadius(1.4f), line)
        }
        else -> {
            drawLine(c, Offset(x - 5f, y + 5f), Offset(x + 1f, y - 1f), 3.4f, StrokeCap.Round)
            drawArc(c, -60f, 285f, false, Offset(x - 1.4f, y - 6.6f), Size(8f, 8f), style = Stroke(1.7f, cap = StrokeCap.Round))
        }
    }
}

private fun DrawScope.bar(c: Color, x: Float, y: Float, w: Float, h: Float, r: Float = h / 2f) = drawRoundRect(c, Offset(x, y), Size(w, h), CornerRadius(r))

private fun DrawScope.menu(p: Palette, x: Float, y: Float, w: Float) {
    for (d in -1..1) drawLine(p.HomeInk, Offset(x, y + d * w * 0.34f), Offset(x + w, y + d * w * 0.34f), w * 0.14f, StrokeCap.Round)
}

private fun DrawScope.plus(c: Color, x: Float, y: Float, r: Float, line: Float) {
    drawLine(c, Offset(x - r, y), Offset(x + r, y), line, StrokeCap.Round)
    drawLine(c, Offset(x, y - r), Offset(x, y + r), line, StrokeCap.Round)
}

private fun DrawScope.length(x: Float, y: Float) {
    bar(Color(0xD92B2825), x, y, 20f, 7f, 2f)
    bar(Color.White, x + 3.5f, y + 2.4f, 13f, 2.2f)
}

private fun triangle(x: Float, y: Float, w: Float, h: Float) = Path().apply { moveTo(x, y); lineTo(x + w, y + h / 2f); lineTo(x, y + h); close() }

private fun DrawScope.picture(i: Int, x: Float, y: Float, w: Float, h: Float) = translate(x + w / 2f - 45f * h / 50f, y) {
    scale(h / 50f, Offset.Zero) {
        fun ground(a: Long, b: Long) = drawRect(Brush.linearGradient(listOf(Color(a), Color(b)), Offset(10f, 0f), Offset(80f, 50f)), Offset(-5f, -1f), Size(100f, 52f))
        when (i % 6) {
            0 -> {
                drawRect(Brush.verticalGradient(listOf(Color(0xFFFFB868), Color(0xFFFF7E6B), Color(0xFFC65B94)), 0f, 46f), Offset(-5f, -1f), Size(100f, 52f))
                drawCircle(Color(0xFFFFF1CF), 10f, Offset(48f, 25f))
                drawPath(Path().apply { moveTo(-5f, 36f); cubicTo(18f, 20f, 34f, 30f, 52f, 36f); cubicTo(66f, 40f, 78f, 28f, 95f, 26f); lineTo(95f, 52f); lineTo(-5f, 52f); close() }, Color(0xFF8E4585))
                drawPath(Path().apply { moveTo(-5f, 46f); cubicTo(20f, 32f, 44f, 48f, 95f, 38f); lineTo(95f, 52f); lineTo(-5f, 52f); close() }, Color(0xFF4C2A63))
            }
            1 -> {
                ground(0xFF4F7DF5, 0xFF6A58C8)
                drawPath(Path().apply { moveTo(30f, 34f); cubicTo(38f, 8f, 48f, 42f, 60f, 17f) }, Color.White, 0.9f, Stroke(2f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))))
                for (at in listOf(Offset(30f, 34f), Offset(44.5f, 25.5f))) drawPath(Path().apply { moveTo(at.x, at.y - 4.4f); lineTo(at.x + 4.4f, at.y); lineTo(at.x, at.y + 4.4f); lineTo(at.x - 4.4f, at.y); close() }, Color.White)
                drawCircle(Color(0xFFFFD65C), 6f, Offset(60f, 17f))
            }
            2 -> {
                ground(0xFF2A2D3A, 0xFF16181F)
                val tall = listOf(10f, 20f, 14f, 28f, 22f, 30f, 16f, 9f)
                for ((n, v) in tall.withIndex()) bar(if (n < 4) Color(0xFF5BB4A0) else Color(0xFFFF8F66), 27.5f + n * 4.6f, 25f - v / 2f, 2.8f, v)
            }
            3 -> {
                ground(0xFF9BE3CB, 0xFF3FA39A)
                drawOval(Color(0xFF24466F), Offset(25f, 35f), Size(40f, 40f))
                drawCircle(Color(0xFFFFDCC2), 9.5f, Offset(45f, 23f))
                drawArc(Color(0xFF3A2A2A), 180f, 180f, true, Offset(34.6f, 11.5f), Size(20.8f, 19f))
            }
            4 -> {
                ground(0xFFFFD65C, 0xFFFFA24F)
                drawCircle(Color.White, 13f, Offset(45f, 25f))
                drawPath(triangle(41.5f, 18.5f, 11f, 13f), Color(0xFF2B2825))
            }
            else -> {
                ground(0xFFF58BBB, 0xFF8A5BD6)
                drawCircle(Color.White, 8.5f, Offset(45f, 25f))
                drawCircle(Color.White, 14f, Offset(45f, 25f), 0.55f, Stroke(2f))
                drawCircle(Color.White, 20f, Offset(45f, 25f), 0.3f, Stroke(2f))
            }
        }
    }
}
