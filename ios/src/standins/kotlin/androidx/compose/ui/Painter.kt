@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package androidx.compose.ui.graphics.painter

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGBlendMode
import platform.UIKit.UIColor
import platform.UIKit.UIImage
import platform.UIKit.UIImageRenderingMode

class Painter(val image: UIImage, val intrinsicSize: Size) {
    fun DrawScope.draw(size: Size, alpha: Float = 1f, colorFilter: ColorFilter? = null) = onScreen {
        val tinted = colorFilter?.tint?.let { image.imageWithTintColor(UIColor(red = it.red.toDouble(), green = it.green.toDouble(), blue = it.blue.toDouble(), alpha = it.alpha.toDouble()), UIImageRenderingMode.UIImageRenderingModeAlwaysOriginal) } ?: image
        tinted.drawInRect(CGRectMake(0.0, 0.0, size.width.toDouble(), size.height.toDouble()), CGBlendMode.kCGBlendModeNormal, alpha.toDouble())
    }
}
