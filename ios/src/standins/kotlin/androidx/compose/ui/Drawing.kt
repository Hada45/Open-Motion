@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package androidx.compose.ui.graphics.drawscope

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.GradientBrush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.cinterop.refTo
import platform.CoreGraphics.*
import platform.UIKit.UIGraphicsPopContext
import platform.UIKit.UIGraphicsPushContext

sealed class DrawStyle
data object Fill : DrawStyle()
data class Stroke(val width: Float = 0f, val miter: Float = 4f, val cap: StrokeCap = StrokeCap.Butt, val join: StrokeJoin = StrokeJoin.Miter, val pathEffect: PathEffect? = null) : DrawStyle()

class DrawScope(val context: CGContextRef, val size: Size, override val density: Float) : Density {
    val center: Offset get() = size.center
    private val scratch = Path()

    private fun Color.fill(alpha: Float) = CGContextSetRGBFillColor(context, red.toDouble(), green.toDouble(), blue.toDouble(), (this.alpha * alpha).toDouble())
    private fun Color.stroke(alpha: Float) = CGContextSetRGBStrokeColor(context, red.toDouble(), green.toDouble(), blue.toDouble(), (this.alpha * alpha).toDouble())

    private fun pen(width: Float, cap: StrokeCap, join: StrokeJoin, effect: PathEffect?, miter: Float = 4f) {
        CGContextSetLineWidth(context, if (width <= 0f) 1.0 else width.toDouble())
        CGContextSetLineCap(context, when (cap) { StrokeCap.Butt -> CGLineCap.kCGLineCapButt; StrokeCap.Round -> CGLineCap.kCGLineCapRound; StrokeCap.Square -> CGLineCap.kCGLineCapSquare })
        CGContextSetLineJoin(context, when (join) { StrokeJoin.Miter -> CGLineJoin.kCGLineJoinMiter; StrokeJoin.Round -> CGLineJoin.kCGLineJoinRound; StrokeJoin.Bevel -> CGLineJoin.kCGLineJoinBevel })
        CGContextSetMiterLimit(context, miter.toDouble())
        run {
            if (effect == null) CGContextSetLineDash(context, 0.0, null, 0u)
            else CGContextSetLineDash(context, effect.phase.toDouble(), DoubleArray(effect.intervals.size) { effect.intervals[it].toDouble() }.refTo(0), effect.intervals.size.toULong())
        }
    }

    private fun rect(at: Offset, size: Size) = CGRectMake(at.x.toDouble(), at.y.toDouble(), size.width.toDouble(), size.height.toDouble())

    fun drawRect(color: Color, topLeft: Offset = Offset.Zero, size: Size = Size(this.size.width - topLeft.x, this.size.height - topLeft.y), alpha: Float = 1f, style: DrawStyle = Fill) {
        if (style is Stroke) {
            color.stroke(alpha)
            pen(style.width, style.cap, style.join, style.pathEffect)
            CGContextStrokeRect(context, rect(topLeft, size))
        } else {
            color.fill(alpha)
            CGContextFillRect(context, rect(topLeft, size))
        }
    }

    fun drawRect(brush: Brush, topLeft: Offset = Offset.Zero, size: Size = Size(this.size.width - topLeft.x, this.size.height - topLeft.y), alpha: Float = 1f, style: DrawStyle = Fill) {
        scratch.rewind()
        scratch.addRect(Rect(topLeft, size))
        drawPath(scratch, brush, alpha, style)
    }

    fun drawLine(color: Color, start: Offset, end: Offset, strokeWidth: Float = 0f, cap: StrokeCap = StrokeCap.Butt, pathEffect: PathEffect? = null, alpha: Float = 1f) {
        color.stroke(alpha)
        pen(strokeWidth, cap, StrokeJoin.Miter, pathEffect)
        CGContextMoveToPoint(context, start.x.toDouble(), start.y.toDouble())
        CGContextAddLineToPoint(context, end.x.toDouble(), end.y.toDouble())
        CGContextStrokePath(context)
    }

    fun drawCircle(color: Color, radius: Float = size.minDimension / 2f, center: Offset = this.center, alpha: Float = 1f, style: DrawStyle = Fill) =
        drawOval(color, Offset(center.x - radius, center.y - radius), Size(radius * 2, radius * 2), alpha, style)

    fun drawCircle(brush: Brush, radius: Float = size.minDimension / 2f, center: Offset = this.center, alpha: Float = 1f, style: DrawStyle = Fill) {
        scratch.rewind()
        scratch.addOval(Rect(center, radius))
        drawPath(scratch, brush, alpha, style)
    }

    fun drawOval(color: Color, topLeft: Offset = Offset.Zero, size: Size = this.size, alpha: Float = 1f, style: DrawStyle = Fill) {
        if (style is Stroke) {
            color.stroke(alpha)
            pen(style.width, style.cap, style.join, style.pathEffect)
            CGContextStrokeEllipseInRect(context, rect(topLeft, size))
        } else {
            color.fill(alpha)
            CGContextFillEllipseInRect(context, rect(topLeft, size))
        }
    }

    fun drawOval(brush: Brush, topLeft: Offset = Offset.Zero, size: Size = this.size, alpha: Float = 1f, style: DrawStyle = Fill) {
        scratch.rewind()
        scratch.addOval(Rect(topLeft, size))
        drawPath(scratch, brush, alpha, style)
    }

    fun drawRoundRect(color: Color, topLeft: Offset = Offset.Zero, size: Size = Size(this.size.width - topLeft.x, this.size.height - topLeft.y), cornerRadius: CornerRadius = CornerRadius.Zero, style: DrawStyle = Fill, alpha: Float = 1f) {
        if (size.width <= 0f || size.height <= 0f) return
        scratch.rewind()
        scratch.addRoundRect(RoundRect(Rect(topLeft, size), cornerRadius))
        drawPath(scratch, color, alpha, style)
    }

    fun drawRoundRect(brush: Brush, topLeft: Offset = Offset.Zero, size: Size = Size(this.size.width - topLeft.x, this.size.height - topLeft.y), cornerRadius: CornerRadius = CornerRadius.Zero, alpha: Float = 1f, style: DrawStyle = Fill) {
        if (size.width <= 0f || size.height <= 0f) return
        scratch.rewind()
        scratch.addRoundRect(RoundRect(Rect(topLeft, size), cornerRadius))
        drawPath(scratch, brush, alpha, style)
    }

    fun drawArc(color: Color, startAngle: Float, sweepAngle: Float, useCenter: Boolean, topLeft: Offset = Offset.Zero, size: Size = Size(this.size.width - topLeft.x, this.size.height - topLeft.y), alpha: Float = 1f, style: DrawStyle = Fill) {
        val oval = Rect(topLeft, size)
        scratch.rewind()
        if (useCenter) scratch.moveTo(oval.center.x, oval.center.y)
        scratch.arcTo(oval, startAngle, sweepAngle, !useCenter)
        if (useCenter) scratch.close()
        drawPath(scratch, color, alpha, style)
    }

    fun drawPath(path: Path, color: Color, alpha: Float = 1f, style: DrawStyle = Fill) {
        CGContextAddPath(context, path.ref)
        if (style is Stroke) {
            color.stroke(alpha)
            pen(style.width, style.cap, style.join, style.pathEffect, style.miter)
            CGContextStrokePath(context)
        } else {
            color.fill(alpha)
            if (path.fillType == PathFillType.EvenOdd) CGContextEOFillPath(context) else CGContextFillPath(context)
        }
    }

    fun drawPath(path: Path, brush: Brush, alpha: Float = 1f, style: DrawStyle = Fill) {
        if (brush is SolidColor) return drawPath(path, brush.value, alpha, style)
        val shade = brush as GradientBrush
        CGContextSaveGState(context)
        CGContextAddPath(context, path.ref)
        if (style is Stroke) {
            pen(style.width, style.cap, style.join, style.pathEffect, style.miter)
            CGContextReplacePathWithStrokedPath(context)
        }
        if (path.fillType == PathFillType.EvenOdd) CGContextEOClip(context) else CGContextClip(context)
        CGContextSetAlpha(context, alpha.toDouble())
        val space = CGColorSpaceCreateDeviceRGB()
        run {
            val parts = DoubleArray(shade.stops.size * 4)
            shade.stops.forEachIndexed { i, (_, c) -> parts[4 * i] = c.red.toDouble(); parts[4 * i + 1] = c.green.toDouble(); parts[4 * i + 2] = c.blue.toDouble(); parts[4 * i + 3] = c.alpha.toDouble() }
            val gradient = CGGradientCreateWithColorComponents(space, parts.refTo(0), DoubleArray(shade.stops.size) { shade.stops[it].first.toDouble() }.refTo(0), shade.stops.size.toULong())
            val both = kCGGradientDrawsBeforeStartLocation or kCGGradientDrawsAfterEndLocation
            val box = path.getBounds()
            fun x(v: Float) = (if (v.isInfinite()) box.right else v).toDouble()
            fun y(v: Float) = (if (v.isInfinite()) box.bottom else v).toDouble()
            if (shade.radius != null) {
                val c = if (shade.start.x.isNaN()) box.center else shade.start
                val r = if (shade.radius.isInfinite()) box.size.minDimension / 2 else shade.radius
                CGContextDrawRadialGradient(context, gradient, CGPointMake(c.x.toDouble(), c.y.toDouble()), 0.0, CGPointMake(c.x.toDouble(), c.y.toDouble()), r.toDouble(), both)
            } else CGContextDrawLinearGradient(context, gradient, CGPointMake(x(shade.start.x), y(shade.start.y)), CGPointMake(x(shade.end.x), y(shade.end.y)), both)
            CGGradientRelease(gradient)
        }
        CGColorSpaceRelease(space)
        CGContextRestoreGState(context)
    }

    fun drawImage(image: ImageBitmap, topLeft: Offset = Offset.Zero, alpha: Float = 1f) =
        drawImage(image, dstOffset = IntOffset(topLeft.x.toInt(), topLeft.y.toInt()), dstSize = IntSize(image.width, image.height), alpha = alpha)

    fun drawImage(image: ImageBitmap, srcOffset: IntOffset = IntOffset.Zero, srcSize: IntSize = IntSize(image.width, image.height), dstOffset: IntOffset = IntOffset.Zero, dstSize: IntSize = srcSize, alpha: Float = 1f, colorFilter: ColorFilter? = null, filterQuality: FilterQuality = FilterQuality.Low) {
        val whole = app.absentmotion.ios.DrawnPictures.of(image) ?: return
        val part = if (srcOffset.x == 0 && srcOffset.y == 0 && srcSize.width == image.width && srcSize.height == image.height) null
            else CGImageCreateWithImageInRect(whole, CGRectMake(srcOffset.x.toDouble(), srcOffset.y.toDouble(), srcSize.width.toDouble(), srcSize.height.toDouble()))
        CGContextSaveGState(context)
        CGContextSetAlpha(context, alpha.toDouble())
        CGContextTranslateCTM(context, dstOffset.x.toDouble(), (dstOffset.y + dstSize.height).toDouble())
        CGContextScaleCTM(context, 1.0, -1.0)
        val box = CGRectMake(0.0, 0.0, dstSize.width.toDouble(), dstSize.height.toDouble())
        CGContextSetInterpolationQuality(context, if (filterQuality == FilterQuality.None) kCGInterpolationNone else kCGInterpolationLow)
        if (colorFilter != null) CGContextBeginTransparencyLayerWithRect(context, box, null)
        CGContextDrawImage(context, box, part ?: whole)
        if (colorFilter != null) {
            colorFilter.tint?.let { CGContextSetBlendMode(context, CGBlendMode.kCGBlendModeSourceIn); it.fill(1f); CGContextFillRect(context, box) }
            colorFilter.multiply?.let { CGContextSetBlendMode(context, CGBlendMode.kCGBlendModeMultiply); it.fill(1f); CGContextFillRect(context, box) }
            colorFilter.saturation?.takeIf { it < 1f }?.let { CGContextSetBlendMode(context, CGBlendMode.kCGBlendModeSaturation); Color.Gray.fill(1f - it); CGContextFillRect(context, box) }
            CGContextEndTransparencyLayer(context)
        }
        CGContextRestoreGState(context)
        part?.let { CGImageRelease(it) }
    }

    val drawContext: DrawContext get() = DrawContext(this)

    fun onScreen(block: () -> Unit) {
        UIGraphicsPushContext(context)
        block()
        UIGraphicsPopContext()
    }
}

class DrawTransform(private val scope: DrawScope) {
    val size: Size get() = scope.size
    val center: Offset get() = scope.center
    fun translate(left: Float = 0f, top: Float = 0f) = CGContextTranslateCTM(scope.context, left.toDouble(), top.toDouble())
    fun rotate(degrees: Float, pivot: Offset = center) = turnAbout(pivot) { CGContextRotateCTM(scope.context, degrees * kotlin.math.PI / 180) }
    fun scale(scaleX: Float, scaleY: Float = scaleX, pivot: Offset = center) = turnAbout(pivot) { CGContextScaleCTM(scope.context, scaleX.toDouble(), scaleY.toDouble()) }
    fun clipRect(left: Float = 0f, top: Float = 0f, right: Float = size.width, bottom: Float = size.height) =
        CGContextClipToRect(scope.context, CGRectMake(left.toDouble(), top.toDouble(), (right - left).coerceAtLeast(0f).toDouble(), (bottom - top).coerceAtLeast(0f).toDouble()))
    fun clipPath(path: Path) {
        if (path.isEmpty) return clipRect(0f, 0f, 0f, 0f)
        CGContextAddPath(scope.context, path.ref)
        if (path.fillType == PathFillType.EvenOdd) CGContextEOClip(scope.context) else CGContextClip(scope.context)
    }

    private inline fun turnAbout(pivot: Offset, change: () -> Unit) {
        CGContextTranslateCTM(scope.context, pivot.x.toDouble(), pivot.y.toDouble())
        change()
        CGContextTranslateCTM(scope.context, -pivot.x.toDouble(), -pivot.y.toDouble())
    }
}

inline fun DrawScope.withTransform(transformBlock: DrawTransform.() -> Unit, drawBlock: DrawScope.() -> Unit) {
    CGContextSaveGState(context)
    DrawTransform(this).transformBlock()
    drawBlock()
    CGContextRestoreGState(context)
}

inline fun DrawScope.translate(left: Float = 0f, top: Float = 0f, block: DrawScope.() -> Unit) = withTransform({ translate(left, top) }, block)
inline fun DrawScope.rotate(degrees: Float, pivot: Offset = center, block: DrawScope.() -> Unit) = withTransform({ rotate(degrees, pivot) }, block)
inline fun DrawScope.scale(scaleX: Float, scaleY: Float, pivot: Offset = center, block: DrawScope.() -> Unit) = withTransform({ scale(scaleX, scaleY, pivot) }, block)
inline fun DrawScope.scale(scale: Float, pivot: Offset = center, block: DrawScope.() -> Unit) = withTransform({ scale(scale, scale, pivot) }, block)
inline fun DrawScope.clipRect(left: Float = 0f, top: Float = 0f, right: Float = size.width, bottom: Float = size.height, block: DrawScope.() -> Unit) = withTransform({ clipRect(left, top, right, bottom) }, block)
inline fun DrawScope.clipPath(path: Path, block: DrawScope.() -> Unit) = withTransform({ clipPath(path) }, block)

class DrawContext(private val scope: DrawScope) { val canvas = Canvas(scope) }
class Canvas(private val scope: DrawScope) {
    fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: androidx.compose.ui.graphics.Paint) = scope.drawRect(paint.color, Offset(left, top), Size(right - left, bottom - top))
}
