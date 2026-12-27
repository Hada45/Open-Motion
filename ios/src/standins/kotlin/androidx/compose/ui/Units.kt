package androidx.compose.ui.unit

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.roundToInt

data class Dp(val value: Float) : Comparable<Dp> {
    operator fun plus(o: Dp) = Dp(value + o.value)
    operator fun minus(o: Dp) = Dp(value - o.value)
    operator fun unaryMinus() = Dp(-value)
    operator fun times(k: Float) = Dp(value * k)
    operator fun times(k: Int) = Dp(value * k)
    operator fun div(k: Float) = Dp(value / k)
    operator fun div(k: Int) = Dp(value / k)
    operator fun div(o: Dp): Float = value / o.value
    override fun compareTo(other: Dp): Int = value.compareTo(other.value)

    companion object {
        val Hairline = Dp(0f)
        val Infinity = Dp(Float.POSITIVE_INFINITY)
        val Unspecified = Dp(Float.NaN)
    }
}

val Int.dp: Dp get() = Dp(toFloat())
val Float.dp: Dp get() = Dp(this)
val Double.dp: Dp get() = Dp(toFloat())
fun Dp.coerceAtLeast(o: Dp) = Dp(value.coerceAtLeast(o.value))
fun Dp.coerceAtMost(o: Dp) = Dp(value.coerceAtMost(o.value))
fun Dp.coerceIn(a: Dp, b: Dp) = Dp(value.coerceIn(a.value, b.value))
fun min(a: Dp, b: Dp) = Dp(minOf(a.value, b.value))
fun max(a: Dp, b: Dp) = Dp(maxOf(a.value, b.value))

data class TextUnit(val value: Float)
val Int.sp: TextUnit get() = TextUnit(toFloat())
val Float.sp: TextUnit get() = TextUnit(this)
val Double.sp: TextUnit get() = TextUnit(toFloat())

data class DpSize(val width: Dp, val height: Dp)

data class IntSize(val width: Int, val height: Int) { companion object { val Zero = IntSize(0, 0) } }
data class IntOffset(val x: Int, val y: Int) { companion object { val Zero = IntOffset(0, 0) } }
data class IntRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

fun IntSize.toSize() = Size(width.toFloat(), height.toFloat())
fun IntOffset.toOffset() = Offset(x.toFloat(), y.toFloat())
fun Offset.round() = IntOffset(x.roundToInt(), y.roundToInt())

interface Density {
    val density: Float
    val fontScale: Float get() = 1f
    fun Dp.toPx(): Float = value * density
    fun Dp.roundToPx(): Int = toPx().roundToInt()
    fun TextUnit.toPx(): Float = value * density * fontScale
    fun Int.toDp(): Dp = Dp(this / density)
    fun Float.toDp(): Dp = Dp(this / density)
    fun DpSize.toSize(): Size = Size(width.toPx(), height.toPx())
}

fun Density(density: Float, fontScale: Float = 1f): Density = object : Density {
    override val density = density
    override val fontScale = fontScale
}

data class Velocity(val x: Float, val y: Float) { companion object { val Zero = Velocity(0f, 0f) } }
data class Constraints(val minWidth: Int = 0, val maxWidth: Int = Int.MAX_VALUE, val minHeight: Int = 0, val maxHeight: Int = Int.MAX_VALUE)
enum class LayoutDirection { Ltr, Rtl }
