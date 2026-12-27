package androidx.compose.ui.geometry

import kotlin.math.sqrt

data class Offset(val x: Float, val y: Float) {
    operator fun plus(o: Offset) = Offset(x + o.x, y + o.y)
    operator fun minus(o: Offset) = Offset(x - o.x, y - o.y)
    operator fun unaryMinus() = Offset(-x, -y)
    operator fun times(k: Float) = Offset(x * k, y * k)
    operator fun div(k: Float) = Offset(x / k, y / k)
    fun getDistance(): Float = sqrt(x * x + y * y)
    fun getDistanceSquared(): Float = x * x + y * y

    companion object {
        val Zero = Offset(0f, 0f)
        val Infinite = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
        val Unspecified = Offset(Float.NaN, Float.NaN)
    }
}

val Offset.isSpecified: Boolean get() = !x.isNaN() && !y.isNaN()
val Offset.isUnspecified: Boolean get() = !isSpecified
fun Offset.takeOrElse(other: () -> Offset): Offset = if (isSpecified) this else other()

@kotlin.native.ObjCName("KSize") data class Size(val width: Float, val height: Float) {
    val minDimension: Float get() = minOf(width, height)
    val maxDimension: Float get() = maxOf(width, height)
    val center: Offset get() = Offset(width / 2f, height / 2f)
    fun isEmpty(): Boolean = width <= 0f || height <= 0f
    operator fun times(k: Float) = Size(width * k, height * k)
    operator fun div(k: Float) = Size(width / k, height / k)

    companion object {
        val Zero = Size(0f, 0f)
        val Unspecified = Size(Float.NaN, Float.NaN)
    }
}

@kotlin.native.ObjCName("KRect") data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    constructor(topLeft: Offset, size: Size) : this(topLeft.x, topLeft.y, topLeft.x + size.width, topLeft.y + size.height)
    constructor(topLeft: Offset, bottomRight: Offset) : this(topLeft.x, topLeft.y, bottomRight.x, bottomRight.y)
    constructor(center: Offset, radius: Float) : this(center.x - radius, center.y - radius, center.x + radius, center.y + radius)
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val size: Size get() = Size(width, height)
    val isEmpty: Boolean get() = left >= right || top >= bottom
    val center: Offset get() = Offset((left + right) / 2f, (top + bottom) / 2f)
    val topLeft: Offset get() = Offset(left, top)
    val topRight: Offset get() = Offset(right, top)
    val bottomLeft: Offset get() = Offset(left, bottom)
    val bottomRight: Offset get() = Offset(right, bottom)
    val topCenter: Offset get() = Offset((left + right) / 2f, top)
    val bottomCenter: Offset get() = Offset((left + right) / 2f, bottom)
    fun contains(o: Offset): Boolean = o.x >= left && o.x < right && o.y >= top && o.y < bottom
    fun overlaps(o: Rect): Boolean = right > o.left && o.right > left && bottom > o.top && o.bottom > top
    fun translate(o: Offset) = Rect(left + o.x, top + o.y, right + o.x, bottom + o.y)
    fun translate(x: Float, y: Float) = Rect(left + x, top + y, right + x, bottom + y)
    fun inflate(by: Float) = Rect(left - by, top - by, right + by, bottom + by)
    fun deflate(by: Float) = inflate(-by)
    fun intersect(o: Rect) = Rect(maxOf(left, o.left), maxOf(top, o.top), minOf(right, o.right), minOf(bottom, o.bottom))

    companion object { val Zero = Rect(0f, 0f, 0f, 0f) }
}

data class CornerRadius(val x: Float, val y: Float = x) { companion object { val Zero = CornerRadius(0f) } }

data class RoundRect(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val topLeft: CornerRadius = CornerRadius.Zero, val topRight: CornerRadius = CornerRadius.Zero, val bottomRight: CornerRadius = CornerRadius.Zero, val bottomLeft: CornerRadius = CornerRadius.Zero,
) {
    constructor(left: Float, top: Float, right: Float, bottom: Float, cornerRadius: CornerRadius) : this(left, top, right, bottom, cornerRadius, cornerRadius, cornerRadius, cornerRadius)
    constructor(rect: Rect, cornerRadius: CornerRadius) : this(rect.left, rect.top, rect.right, rect.bottom, cornerRadius)
    constructor(rect: Rect, topLeft: CornerRadius = CornerRadius.Zero, topRight: CornerRadius = CornerRadius.Zero, bottomRight: CornerRadius = CornerRadius.Zero, bottomLeft: CornerRadius = CornerRadius.Zero) :
        this(rect.left, rect.top, rect.right, rect.bottom, topLeft, topRight, bottomRight, bottomLeft)
}
