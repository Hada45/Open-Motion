package app.absentmotion.ios

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreGraphics.CGImageRelease
import platform.UIKit.UIImage

@OptIn(ExperimentalForeignApi::class)
fun Bitmap.picture(): UIImage? {
    val image = cgImage() ?: return null
    return UIImage.imageWithCGImage(image).also { CGImageRelease(image) }
}

fun ImageBitmap.picture(): UIImage? = bitmap.picture()

object UiFontFiles {
    fun paths(name: String): List<String> {
        val library = app.absentmotion.fonts.FontLibrary(android.content.Desk.context)
        val chosen = app.absentmotion.fonts.FontName.parse(name)
        val regular = library.renderFile(chosen.copy(weight = 400, italic = false).xml) ?: return emptyList()
        val bold = if (chosen.source == "imported") null else library.renderFile(chosen.copy(weight = 700, italic = false).xml)?.takeIf { it != regular }
        return listOfNotNull(regular.path, bold?.path)
    }
}

@OptIn(ExperimentalForeignApi::class)
object DrawnPictures {
    private class Held(val image: platform.CoreGraphics.CGImageRef) {
        @Suppress("unused")
        @OptIn(kotlin.experimental.ExperimentalNativeApi::class)
        private val cleaner = kotlin.native.ref.createCleaner(image) { CGImageRelease(it) }
    }

    private const val MOST_PICTURES = 160
    private const val MOST_PIXELS = 32L * 1024 * 1024
    private val held = AccessMap<ImageBitmap, Held>(16, 0.75f, true)
    var pixels = 0L
        private set

    private fun size(image: ImageBitmap) = image.width.toLong() * image.height

    fun of(image: ImageBitmap): platform.CoreGraphics.CGImageRef? {
        held[image]?.let { return it.image }
        val made = image.bitmap.cgImage() ?: return null
        held[image] = Held(made)
        pixels += size(image)
        while (held.size > MOST_PICTURES || (pixels > MOST_PIXELS && held.size > 1)) {
            val oldest = held.keys.first()
            held.remove(oldest)
            pixels -= size(oldest)
        }
        return made
    }
}
