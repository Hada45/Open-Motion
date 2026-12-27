@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package androidx.compose.ui.text

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGContextRef
import platform.CoreGraphics.CGContextRestoreGState
import platform.CoreGraphics.CGContextSaveGState
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSAttributedString
import platform.Foundation.create
import platform.UIKit.NSFontAttributeName
import platform.UIKit.NSForegroundColorAttributeName
import platform.UIKit.NSLineBreakByTruncatingTail
import platform.UIKit.NSMutableParagraphStyle
import platform.UIKit.NSParagraphStyleAttributeName
import platform.UIKit.NSStringDrawingTruncatesLastVisibleLine
import platform.UIKit.NSStringDrawingUsesLineFragmentOrigin
import platform.UIKit.UIColor
import platform.UIKit.UIFont
import platform.UIKit.UIGraphicsPopContext
import platform.UIKit.UIGraphicsPushContext
import platform.UIKit.boundingRectWithSize
import platform.UIKit.drawWithRect
import kotlin.math.ceil

data class TextStyle(
    val color: Color = Color.Unspecified, val fontSize: TextUnit = 14.sp, val fontWeight: FontWeight? = null, val fontFamily: Any? = null,
    val fontFeatureSettings: String? = null, val textDirection: Any? = null,
)

class TextLayoutResult(private val text: NSAttributedString, val size: IntSize, private val natural: Float) {
    val multiParagraph get() = this
    val intrinsics get() = this
    val maxIntrinsicWidth: Float get() = natural

    fun draw(context: CGContextRef, at: Offset) {
        UIGraphicsPushContext(context)
        text.drawWithRect(CGRectMake(at.x.toDouble(), at.y.toDouble(), size.width.toDouble() + 1, size.height.toDouble() + 1), NSStringDrawingUsesLineFragmentOrigin or NSStringDrawingTruncatesLastVisibleLine, null)
        UIGraphicsPopContext()
    }
}

class TextMeasurer(private val density: Float, private val font: (size: Double, weight: Int, digits: Boolean) -> UIFont) {
    private data class Key(val text: String, val style: TextStyle, val width: Int)
    private val made = LinkedHashMap<Key, TextLayoutResult>()

    fun forget() = made.clear()

    fun measure(text: String, style: TextStyle = TextStyle(), overflow: TextOverflow = TextOverflow.Clip, softWrap: Boolean = true, maxLines: Int = Int.MAX_VALUE, constraints: Constraints = Constraints()): TextLayoutResult {
        val key = Key(text, style, constraints.maxWidth)
        made[key]?.let { return it }
        if (made.size >= 256) made.remove(made.keys.first())
        val color = UIColor.colorWithRed(style.color.red.toDouble(), style.color.green.toDouble(), style.color.blue.toDouble(), style.color.alpha.toDouble())
        val lines = NSMutableParagraphStyle().apply { setLineBreakMode(NSLineBreakByTruncatingTail) }
        val rich = NSAttributedString.create(text, mapOf<Any?, Any?>(
            NSFontAttributeName to font((style.fontSize.value * density).toDouble(), style.fontWeight?.weight ?: 400, style.fontFeatureSettings == "tnum"),
            NSForegroundColorAttributeName to color, NSParagraphStyleAttributeName to lines,
        ))
        fun wide(limit: Double) = rich.boundingRectWithSize(CGSizeMake(limit, 1e5), NSStringDrawingUsesLineFragmentOrigin or NSStringDrawingTruncatesLastVisibleLine, null).useContents { size.width.toFloat() to size.height.toFloat() }
        val (natural, height) = wide(1e6)
        val width = minOf(ceil(natural).toInt(), constraints.maxWidth)
        return TextLayoutResult(rich, IntSize(width, ceil(height).toInt()), natural).also { made[key] = it }
    }
}

fun androidx.compose.ui.graphics.drawscope.DrawScope.drawText(textLayoutResult: TextLayoutResult, topLeft: Offset = Offset.Zero) = textLayoutResult.draw(context, topLeft)
