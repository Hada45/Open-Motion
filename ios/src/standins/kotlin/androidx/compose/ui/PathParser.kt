@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package androidx.compose.ui.graphics.vector

import androidx.compose.ui.graphics.Path
import app.absentmotion.ios.Drawn
import platform.CoreGraphics.CGPathAddPath

class PathParser {
    private val path = Path()

    fun parsePathString(data: String) = apply { CGPathAddPath(path.ref, null, Drawn.parts.path(data).CGPath) }
    fun toPath(into: Path = Path()) = into.also { it.addPath(path) }
}
