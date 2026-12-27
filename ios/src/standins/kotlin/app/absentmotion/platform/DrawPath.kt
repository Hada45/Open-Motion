@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package app.absentmotion.platform

import kotlinx.cinterop.rawValue
import platform.CoreGraphics.CGPathAddArc
import platform.CoreGraphics.CGPathAddLineToPoint
import platform.CoreGraphics.CGPathCloseSubpath
import platform.CoreGraphics.CGPathCreateMutable
import platform.CoreGraphics.CGPathMoveToPoint
import platform.CoreGraphics.CGPathRelease

class DrawPath {
    private val path = CGPathCreateMutable()!!
    private val freed = kotlin.native.ref.createCleaner(path) { CGPathRelease(it) }
    val pointer: Long get() = path.rawValue.toLong()
    internal val cg get() = path

    fun moveTo(x: Float, y: Float) = CGPathMoveToPoint(path, null, x.toDouble(), y.toDouble())
    fun lineTo(x: Float, y: Float) = CGPathAddLineToPoint(path, null, x.toDouble(), y.toDouble())
    fun close() = CGPathCloseSubpath(path)
    fun addCircle(x: Float, y: Float, radius: Float, clockwise: Boolean) {
        CGPathMoveToPoint(path, null, (x + radius).toDouble(), y.toDouble())
        CGPathAddArc(path, null, x.toDouble(), y.toDouble(), radius.toDouble(), 0.0, if (clockwise) 2 * kotlin.math.PI else -2 * kotlin.math.PI, !clockwise)
        CGPathCloseSubpath(path)
    }
}

fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLiveStroke(path: DrawPath, filled: Boolean, color: Int, width: Float, opacity: Float, matrix: android.graphics.Matrix, eraser: Boolean, softness: Float = 0f) {
    val v = matrix.v
    val argb = if (eraser) 0x66FFFFFF else color
    val alpha = ((argb ushr 24) and 0xFF) / 255.0 * opacity
    val red = ((argb shr 16) and 0xFF) / 255.0
    val green = ((argb shr 8) and 0xFF) / 255.0
    val blue = (argb and 0xFF) / 255.0
    platform.CoreGraphics.CGContextSaveGState(context)
    platform.CoreGraphics.CGContextConcatCTM(context, platform.CoreGraphics.CGAffineTransformMake(v[0].toDouble(), v[3].toDouble(), v[1].toDouble(), v[4].toDouble(), v[2].toDouble(), v[5].toDouble()))
    platform.CoreGraphics.CGContextAddPath(context, path.cg)
    if (filled) {
        platform.CoreGraphics.CGContextSetRGBFillColor(context, red, green, blue, alpha)
        platform.CoreGraphics.CGContextFillPath(context)
    } else {
        platform.CoreGraphics.CGContextSetRGBStrokeColor(context, red, green, blue, alpha)
        platform.CoreGraphics.CGContextSetLineWidth(context, width.toDouble())
        platform.CoreGraphics.CGContextSetLineCap(context, platform.CoreGraphics.CGLineCap.kCGLineCapRound)
        platform.CoreGraphics.CGContextSetLineJoin(context, platform.CoreGraphics.CGLineJoin.kCGLineJoinRound)
        platform.CoreGraphics.CGContextStrokePath(context)
    }
    platform.CoreGraphics.CGContextRestoreGState(context)
}
