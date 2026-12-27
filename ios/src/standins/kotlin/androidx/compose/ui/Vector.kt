package androidx.compose.ui.graphics.vector

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.unit.Dp

class PathData(val text: String) {
    fun isEmpty(): Boolean = text.isBlank()
}

fun addPathNodes(path: String?): PathData = PathData(path.orEmpty())

class VectorPath(
    val data: String,
    val evenOdd: Boolean,
    val filled: Boolean,
    val fill: Int,
    val fillAlpha: Float,
    val stroked: Boolean,
    val stroke: Int,
    val strokeAlpha: Float,
    val strokeWidth: Float,
    val roundCap: Boolean,
    val squareCap: Boolean,
    val roundJoin: Boolean,
    val bevelJoin: Boolean,
    val rotate: Float,
    val pivotX: Float,
    val pivotY: Float,
    val scaleX: Float,
    val scaleY: Float,
    val moveX: Float,
    val moveY: Float,
)

class PathBuilder {
    private val out = StringBuilder()
    val text: String get() = out.toString()
    private fun put(command: Char, vararg v: Float): PathBuilder { out.append(command); v.forEach { out.append(it).append(' ') }; return this }
    fun moveTo(x: Float, y: Float) = put('M', x, y)
    fun moveToRelative(x: Float, y: Float) = put('m', x, y)
    fun lineTo(x: Float, y: Float) = put('L', x, y)
    fun lineToRelative(x: Float, y: Float) = put('l', x, y)
    fun horizontalLineTo(x: Float) = put('H', x)
    fun horizontalLineToRelative(x: Float) = put('h', x)
    fun verticalLineTo(y: Float) = put('V', y)
    fun verticalLineToRelative(y: Float) = put('v', y)
    fun curveTo(a: Float, b: Float, c: Float, d: Float, x: Float, y: Float) = put('C', a, b, c, d, x, y)
    fun curveToRelative(a: Float, b: Float, c: Float, d: Float, x: Float, y: Float) = put('c', a, b, c, d, x, y)
    fun reflectiveCurveTo(c: Float, d: Float, x: Float, y: Float) = put('S', c, d, x, y)
    fun reflectiveCurveToRelative(c: Float, d: Float, x: Float, y: Float) = put('s', c, d, x, y)
    fun quadTo(a: Float, b: Float, x: Float, y: Float) = put('Q', a, b, x, y)
    fun quadToRelative(a: Float, b: Float, x: Float, y: Float) = put('q', a, b, x, y)
    private fun flag(on: Boolean) = if (on) 1f else 0f
    fun arcTo(rx: Float, ry: Float, angle: Float, large: Boolean, sweep: Boolean, x: Float, y: Float) = put('A', rx, ry, angle, flag(large), flag(sweep), x, y)
    fun arcToRelative(rx: Float, ry: Float, angle: Float, large: Boolean, sweep: Boolean, x: Float, y: Float) = put('a', rx, ry, angle, flag(large), flag(sweep), x, y)
    fun close(): PathBuilder { out.append('Z'); return this }
}

class ImageVector(
    val name: String,
    val defaultWidth: Dp,
    val defaultHeight: Dp,
    val viewportWidth: Float,
    val viewportHeight: Float,
    val autoMirror: Boolean,
    val paths: List<VectorPath>,
) {
    class Builder(
        private val name: String = "",
        private val defaultWidth: Dp,
        private val defaultHeight: Dp,
        private val viewportWidth: Float,
        private val viewportHeight: Float,
        private val autoMirror: Boolean = false,
    ) {
        private val paths = ArrayList<VectorPath>()
        private val groups = ArrayList<FloatArray>()

        fun addGroup(name: String = "", rotate: Float = 0f, pivotX: Float = 0f, pivotY: Float = 0f, scaleX: Float = 1f, scaleY: Float = 1f, translationX: Float = 0f, translationY: Float = 0f): Builder {
            groups += floatArrayOf(rotate, pivotX, pivotY, scaleX, scaleY, translationX, translationY)
            return this
        }

        fun clearGroup(): Builder { groups.removeAt(groups.lastIndex); return this }

        fun addPath(
            pathData: PathData, pathFillType: PathFillType = PathFillType.NonZero, name: String = "", fill: Brush? = null, fillAlpha: Float = 1f, stroke: Brush? = null, strokeAlpha: Float = 1f,
            strokeLineWidth: Float = 0f, strokeLineCap: StrokeCap = StrokeCap.Butt, strokeLineJoin: StrokeJoin = StrokeJoin.Miter, strokeLineMiter: Float = 4f,
        ): Builder {
            val g = groups.lastOrNull() ?: floatArrayOf(0f, 0f, 0f, 1f, 1f, 0f, 0f)
            paths += VectorPath(
                pathData.text, pathFillType == PathFillType.EvenOdd, fill != null, (fill as? SolidColor)?.value?.argb ?: 0, fillAlpha, stroke != null, (stroke as? SolidColor)?.value?.argb ?: 0, strokeAlpha,
                strokeLineWidth, strokeLineCap == StrokeCap.Round, strokeLineCap == StrokeCap.Square, strokeLineJoin == StrokeJoin.Round, strokeLineJoin == StrokeJoin.Bevel, g[0], g[1], g[2], g[3], g[4], g[5], g[6],
            )
            return this
        }

        fun build() = ImageVector(name, defaultWidth, defaultHeight, viewportWidth, viewportHeight, autoMirror, paths.toList())
    }
}

fun ImageVector.Builder.path(
    name: String = "", fill: Brush? = null, fillAlpha: Float = 1f, stroke: Brush? = null, strokeAlpha: Float = 1f, strokeLineWidth: Float = 0f, strokeLineCap: StrokeCap = StrokeCap.Butt,
    strokeLineJoin: StrokeJoin = StrokeJoin.Miter, strokeLineMiter: Float = 4f, pathFillType: PathFillType = PathFillType.NonZero, pathBuilder: PathBuilder.() -> Unit,
): ImageVector.Builder = addPath(PathData(PathBuilder().apply(pathBuilder).text), pathFillType, name, fill, fillAlpha, stroke, strokeAlpha, strokeLineWidth, strokeLineCap, strokeLineJoin, strokeLineMiter)

fun ImageVector.Builder.group(
    name: String = "", rotate: Float = 0f, pivotX: Float = 0f, pivotY: Float = 0f, scaleX: Float = 1f, scaleY: Float = 1f, translationX: Float = 0f, translationY: Float = 0f, block: ImageVector.Builder.() -> Unit,
): ImageVector.Builder { addGroup(name, rotate, pivotX, pivotY, scaleX, scaleY, translationX, translationY); block(); return clearGroup() }
