@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.absentmotion.ios

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.TextMeasurer
import app.absentmotion.editor.EditorState
import platform.CoreGraphics.CGContextRestoreGState
import platform.CoreGraphics.CGContextSaveGState
import platform.CoreGraphics.CGContextScaleCTM
import platform.UIKit.UIFont
import platform.UIKit.UIGraphicsGetCurrentContext
import platform.UIKit.UIImage

interface DrawnParts {
    fun path(data: String): platform.UIKit.UIBezierPath
    fun font(size: Double, weight: Int, digits: Boolean): UIFont
    fun icon(vector: ImageVector, width: Double, height: Double): UIImage
    fun buzz(type: HapticFeedbackType)
}

object Drawn {
    lateinit var parts: DrawnParts

    fun measurer(density: Float) = TextMeasurer(density) { size, weight, digits -> parts.font(size, weight, digits) }

    fun painter(vector: ImageVector, size: Size) = Painter(parts.icon(vector, size.width.toDouble(), size.height.toDouble()), size)

    fun painter(vector: ImageVector, density: Float) = painter(vector, Size(vector.defaultWidth.value * density, vector.defaultHeight.value * density))

    fun buzz(state: EditorState, type: HapticFeedbackType) { if (state.settings.vibration) parts.buzz(type) }

    fun paint(width: Double, height: Double, density: Float, block: DrawScope.() -> Unit) {
        val context = UIGraphicsGetCurrentContext() ?: return
        CGContextSaveGState(context)
        CGContextScaleCTM(context, 1.0 / density, 1.0 / density)
        DrawScope(context, Size((width * density).toFloat(), (height * density).toFloat()), density).block()
        CGContextRestoreGState(context)
    }
}
