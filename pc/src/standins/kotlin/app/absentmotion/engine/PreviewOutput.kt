package app.absentmotion.engine

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicReference

internal class PreviewOutput {
    var frame by mutableStateOf<ImageBitmap?>(null)
        private set
    private var current: Bitmap? = null
    private var previous: Bitmap? = null
    @Volatile private var target: Bitmap? = null
    private val spare = AtomicReference<CompletableFuture<Bitmap>?>()
    val shown: Boolean get() = target != null

    private fun blank(width: Int, height: Int) = Bitmap().apply {
        allocPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL, ColorSpace.sRGB))
        erase(0)
    }

    private fun take(width: Int, height: Int): Bitmap {
        val ready = spare.getAndSet(null)?.let { runCatching { it.get() }.getOrNull() } ?: return blank(width, height)
        if (ready.width == width && ready.height == height) return ready
        ready.close()
        return blank(width, height)
    }

    fun draw(native: NativeEngine, width: Int, height: Int, background: Int, view: PreviewView): Boolean =
        show(width, height) { native.renderPreview(it, view.timeMs.toDouble(), view.scale, view.dx, view.dy, background, view.selectedId, view.handles, view) }

    fun start(native: NativeEngine, width: Int, height: Int, background: Int, view: PreviewView): Boolean =
        native.startPreview(view.timeMs.toDouble(), width, height, view.scale, view.dx, view.dy, background, view.selectedId, view.handles, view)

    fun same(native: NativeEngine, width: Int, height: Int, background: Int, view: PreviewView): Boolean = shown && native.samePreview(0L, width, height, background, view)

    fun finish(native: NativeEngine, width: Int, height: Int): Boolean = show(width, height, native::takePreview)

    private inline fun show(width: Int, height: Int, fill: (Bitmap) -> Boolean): Boolean {
        val next = take(width, height)
        if (!fill(next)) {
            next.close()
            return false
        }
        next.setImmutable()
        spare.set(CompletableFuture.supplyAsync { blank(width, height) })
        target = next
        val picture = next.asComposeImageBitmap()
        javax.swing.SwingUtilities.invokeLater {
            frame = picture
            previous?.close()
            previous = current
            current = next
        }
        return true
    }

    fun renderMs(native: NativeEngine, started: Long): Double = (System.nanoTime() - started) / 1e6

    fun pixel(x: Float, y: Float): Int? {
        val picture = target?.takeUnless { it.isClosed } ?: return null
        return runCatching { picture.getColor((x * picture.width).toInt().coerceIn(0, picture.width - 1), (y * picture.height).toInt().coerceIn(0, picture.height - 1)) }.getOrNull()
    }

    fun trim() { spare.getAndSet(null)?.thenAccept { it.close() } }

    fun close() {
        target = null
        trim()
        javax.swing.SwingUtilities.invokeLater {
            frame = null
            current?.close()
            current = null
            previous?.close()
            previous = null
        }
    }
}
