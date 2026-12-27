@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package androidx.compose.ui.graphics

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGMutablePathRef
import platform.CoreGraphics.CGPathAddArc
import platform.CoreGraphics.CGPathAddCurveToPoint
import platform.CoreGraphics.CGPathAddEllipseInRect
import platform.CoreGraphics.CGPathAddLineToPoint
import platform.CoreGraphics.CGPathAddPath
import platform.CoreGraphics.CGPathAddQuadCurveToPoint
import platform.CoreGraphics.CGPathAddRect
import platform.CoreGraphics.CGAffineTransformMake
import platform.CoreGraphics.CGAffineTransformMakeTranslation
import platform.CoreGraphics.CGPathCloseSubpath
import platform.CoreGraphics.CGPathCreateCopyBySubtractingPath
import platform.CoreGraphics.CGPathCreateCopyByIntersectingPath
import platform.CoreGraphics.CGPathCreateCopyByUnioningPath
import platform.CoreGraphics.CGPathCreateCopyBySymmetricDifferenceOfPath
import platform.CoreGraphics.CGPathCreateMutable
import platform.CoreGraphics.CGPathGetPathBoundingBox
import platform.CoreGraphics.CGPathIsEmpty
import platform.CoreGraphics.CGPathMoveToPoint
import platform.CoreGraphics.CGPathRelease
import platform.CoreGraphics.CGRectMake

private class PathHandle { var ref: CGMutablePathRef = CGPathCreateMutable()!! }

@kotlin.native.ObjCName("KPath") class Path {
    private val handle = PathHandle()
    @Suppress("unused") private val freed = kotlin.native.ref.createCleaner(handle) { CGPathRelease(it.ref) }
    val ref: CGMutablePathRef get() = handle.ref
    var fillType = PathFillType.NonZero
    val isEmpty: Boolean get() = CGPathIsEmpty(ref)

    fun rewind() {
        if (isEmpty) return
        CGPathRelease(handle.ref)
        handle.ref = CGPathCreateMutable()!!
    }

    fun reset() = rewind()
    fun moveTo(x: Float, y: Float) = CGPathMoveToPoint(ref, null, x.toDouble(), y.toDouble())
    fun lineTo(x: Float, y: Float) = CGPathAddLineToPoint(ref, null, x.toDouble(), y.toDouble())
    fun quadraticTo(x1: Float, y1: Float, x2: Float, y2: Float) = CGPathAddQuadCurveToPoint(ref, null, x1.toDouble(), y1.toDouble(), x2.toDouble(), y2.toDouble())
    fun quadraticBezierTo(x1: Float, y1: Float, x2: Float, y2: Float) = quadraticTo(x1, y1, x2, y2)
    fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) =
        CGPathAddCurveToPoint(ref, null, x1.toDouble(), y1.toDouble(), x2.toDouble(), y2.toDouble(), x3.toDouble(), y3.toDouble())
    fun close() { if (!isEmpty) CGPathCloseSubpath(ref) }
    fun addRect(r: Rect) = CGPathAddRect(ref, null, CGRectMake(r.left.toDouble(), r.top.toDouble(), r.width.toDouble(), r.height.toDouble()))
    fun addOval(r: Rect) = CGPathAddEllipseInRect(ref, null, CGRectMake(r.left.toDouble(), r.top.toDouble(), r.width.toDouble(), r.height.toDouble()))
    fun addPath(path: Path, offset: Offset = Offset.Zero) = kotlinx.cinterop.memScoped {
        CGPathAddPath(ref, CGAffineTransformMakeTranslation(offset.x.toDouble(), offset.y.toDouble()).getPointer(this), path.ref)
    }

    fun arcTo(rect: Rect, startAngleDegrees: Float, sweepAngleDegrees: Float, forceMoveTo: Boolean) {
        val from = startAngleDegrees * kotlin.math.PI / 180
        val sweep = sweepAngleDegrees * kotlin.math.PI / 180
        val rx = (rect.width / 2).toDouble().coerceAtLeast(1e-6)
        val ry = (rect.height / 2).toDouble().coerceAtLeast(1e-6)
        val c = rect.center
        if (forceMoveTo || isEmpty) CGPathMoveToPoint(ref, null, c.x + rx * kotlin.math.cos(from), c.y + ry * kotlin.math.sin(from))
        kotlinx.cinterop.memScoped {
            CGPathAddArc(ref, CGAffineTransformMake(rx, 0.0, 0.0, ry, c.x.toDouble(), c.y.toDouble()).getPointer(this), 0.0, 0.0, 1.0, from, from + sweep, sweep < 0)
        }
    }

    fun addArc(oval: Rect, startAngleDegrees: Float, sweepAngleDegrees: Float) = arcTo(oval, startAngleDegrees, sweepAngleDegrees, true)

    fun addRoundRect(r: RoundRect) {
        val w = r.right - r.left
        val h = r.bottom - r.top
        val most = minOf(w, h) / 2
        fun corner(v: Float) = v.coerceIn(0f, most.coerceAtLeast(0f))
        val tl = corner(r.topLeft.x)
        val tr = corner(r.topRight.x)
        val br = corner(r.bottomRight.x)
        val bl = corner(r.bottomLeft.x)
        moveTo(r.left + tl, r.top)
        lineTo(r.right - tr, r.top)
        if (tr > 0) arcTo(Rect(r.right - 2 * tr, r.top, r.right, r.top + 2 * tr), -90f, 90f, false)
        lineTo(r.right, r.bottom - br)
        if (br > 0) arcTo(Rect(r.right - 2 * br, r.bottom - 2 * br, r.right, r.bottom), 0f, 90f, false)
        lineTo(r.left + bl, r.bottom)
        if (bl > 0) arcTo(Rect(r.left, r.bottom - 2 * bl, r.left + 2 * bl, r.bottom), 90f, 90f, false)
        lineTo(r.left, r.top + tl)
        if (tl > 0) arcTo(Rect(r.left, r.top, r.left + 2 * tl, r.top + 2 * tl), 180f, 90f, false)
        close()
    }

    fun getBounds(): Rect = if (isEmpty) Rect.Zero else CGPathGetPathBoundingBox(ref).useContents { Rect(origin.x.toFloat(), origin.y.toFloat(), (origin.x + size.width).toFloat(), (origin.y + size.height).toFloat()) }

    companion object {
        fun combine(operation: PathOperation, path1: Path, path2: Path): Path {
            val a = path1.ref
            val b = path2.ref
            val made = when (operation) {
                PathOperation.Difference -> CGPathCreateCopyBySubtractingPath(a, b, false)
                PathOperation.Intersect -> CGPathCreateCopyByIntersectingPath(a, b, false)
                PathOperation.Union -> CGPathCreateCopyByUnioningPath(a, b, false)
                PathOperation.Xor -> CGPathCreateCopyBySymmetricDifferenceOfPath(a, b, false)
                PathOperation.ReverseDifference -> CGPathCreateCopyBySubtractingPath(b, a, false)
            }
            return Path().also { CGPathAddPath(it.ref, null, made); CGPathRelease(made) }
        }
    }
}

enum class PathOperation { Difference, Intersect, Union, Xor, ReverseDifference }

class PathEffect(val intervals: FloatArray, val phase: Float) {
    companion object { fun dashPathEffect(intervals: FloatArray, phase: Float = 0f) = PathEffect(intervals, phase) }
}
