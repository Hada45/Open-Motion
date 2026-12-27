package androidx.compose.ui.graphics

import androidx.compose.ui.geometry.Offset
import kotlin.math.pow

@kotlin.native.ObjCName("KColor") data class Color(val argb: Int) {
    val alpha: Float get() = (argb ushr 24) / 255f
    val red: Float get() = (argb shr 16 and 255) / 255f
    val green: Float get() = (argb shr 8 and 255) / 255f
    val blue: Float get() = (argb and 255) / 255f
    fun copy(alpha: Float = this.alpha, red: Float = this.red, green: Float = this.green, blue: Float = this.blue): Color = Color(red, green, blue, alpha)

    companion object {
        val Black = Color(0xFF000000.toInt())
        val DarkGray = Color(0xFF444444.toInt())
        val Gray = Color(0xFF888888.toInt())
        val LightGray = Color(0xFFCCCCCC.toInt())
        val White = Color(0xFFFFFFFF.toInt())
        val Red = Color(0xFFFF0000.toInt())
        val Green = Color(0xFF00FF00.toInt())
        val Blue = Color(0xFF0000FF.toInt())
        val Yellow = Color(0xFFFFFF00.toInt())
        val Cyan = Color(0xFF00FFFF.toInt())
        val Magenta = Color(0xFFFF00FF.toInt())
        val Transparent = Color(0)
        val Unspecified = Color(0)

        fun hsv(hue: Float, saturation: Float, value: Float, alpha: Float = 1f): Color =
            Color(android.graphics.Color.HSVToColor(byte(alpha), floatArrayOf(hue, saturation, value)))

        fun hsl(hue: Float, saturation: Float, lightness: Float, alpha: Float = 1f): Color {
            val v = lightness + saturation * minOf(lightness, 1 - lightness)
            return hsv(hue, if (v == 0f) 0f else 2 * (1 - lightness / v), v, alpha)
        }
    }
}

private fun byte(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()

fun Color(value: Long): Color = Color(value.toInt())
fun Color(red: Float, green: Float, blue: Float, alpha: Float = 1f): Color = Color((byte(alpha) shl 24) or (byte(red) shl 16) or (byte(green) shl 8) or byte(blue))
fun Color(red: Int, green: Int, blue: Int, alpha: Int = 255): Color = Color((alpha shl 24) or (red shl 16) or (green shl 8) or blue)
fun Color.toArgb(): Int = argb

private fun linear(v: Float): Double = if (v <= 0.04045f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)

fun Color.luminance(): Float = (0.2126 * linear(red) + 0.7152 * linear(green) + 0.0722 * linear(blue)).toFloat().coerceIn(0f, 1f)

fun lerp(start: Color, stop: Color, fraction: Float): Color {
    val f = fraction.coerceIn(0f, 1f)
    fun mix(a: Float, b: Float) = a + (b - a) * f
    return Color(mix(start.red, stop.red), mix(start.green, stop.green), mix(start.blue, stop.blue), mix(start.alpha, stop.alpha))
}

fun Color.compositeOver(background: Color): Color {
    val a = alpha + background.alpha * (1 - alpha)
    if (a == 0f) return Color.Transparent
    fun over(top: Float, under: Float) = (top * alpha + under * background.alpha * (1 - alpha)) / a
    return Color(over(red, background.red), over(green, background.green), over(blue, background.blue), a)
}

class ImageBitmap(val bitmap: android.graphics.Bitmap) {
    val width: Int get() = bitmap.width
    val height: Int get() = bitmap.height
    fun readPixels(into: IntArray) = bitmap.getPixels(into, 0, width, 0, 0, width, height)
}

fun android.graphics.Bitmap.asImageBitmap(): ImageBitmap = ImageBitmap(this)
fun ImageBitmap.asAndroidBitmap(): android.graphics.Bitmap = bitmap

sealed class Brush {
    companion object {
        fun linearGradient(colors: List<Color>, start: Offset = Offset.Zero, end: Offset = Offset.Infinite): Brush = GradientBrush(stops(colors), start, end)
        fun linearGradient(vararg colorStops: Pair<Float, Color>, start: Offset = Offset.Zero, end: Offset = Offset.Infinite): Brush = GradientBrush(colorStops.toList(), start, end)
        fun horizontalGradient(colors: List<Color>, startX: Float = 0f, endX: Float = Float.POSITIVE_INFINITY): Brush = GradientBrush(stops(colors), Offset(startX, 0f), Offset(endX, 0f))
        fun horizontalGradient(vararg colorStops: Pair<Float, Color>, startX: Float = 0f, endX: Float = Float.POSITIVE_INFINITY): Brush = GradientBrush(colorStops.toList(), Offset(startX, 0f), Offset(endX, 0f))
        fun verticalGradient(colors: List<Color>, startY: Float = 0f, endY: Float = Float.POSITIVE_INFINITY): Brush = GradientBrush(stops(colors), Offset(0f, startY), Offset(0f, endY))
        fun verticalGradient(vararg colorStops: Pair<Float, Color>, startY: Float = 0f, endY: Float = Float.POSITIVE_INFINITY): Brush = GradientBrush(colorStops.toList(), Offset(0f, startY), Offset(0f, endY))
        fun radialGradient(colors: List<Color>, center: Offset = Offset.Unspecified, radius: Float = Float.POSITIVE_INFINITY): Brush = GradientBrush(stops(colors), center, center, radius)
        private fun stops(colors: List<Color>) = colors.mapIndexed { i, c -> (if (colors.size < 2) 0f else i.toFloat() / (colors.size - 1)) to c }
    }
}

class SolidColor(val value: Color) : Brush()
class GradientBrush(val stops: List<Pair<Float, Color>>, val start: Offset, val end: Offset, val radius: Float? = null) : Brush()

enum class PathFillType { NonZero, EvenOdd }
enum class StrokeCap { Butt, Round, Square }
enum class StrokeJoin { Miter, Round, Bevel }

class Paint { var color = Color.Black }

class ColorMatrix(internal val values: FloatArray? = null) {
    internal var saturation = 1f
    fun setToSaturation(sat: Float) { saturation = sat }
}
class ColorFilter(internal val tint: Color? = null, internal val saturation: Float? = null, internal val multiply: Color? = null) {
    companion object {
        fun tint(color: Color) = ColorFilter(tint = color)
        fun colorMatrix(colorMatrix: ColorMatrix) = colorMatrix.values?.let { ColorFilter(multiply = Color(it[0], it[6], it[12])) } ?: ColorFilter(saturation = colorMatrix.saturation)
    }
}
enum class FilterQuality { None, Low, Medium, High }
