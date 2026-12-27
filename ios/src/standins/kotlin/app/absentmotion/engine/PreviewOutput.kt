package app.absentmotion.engine

import androidx.compose.ui.graphics.ImageBitmap

class PreviewOutput {
    @Volatile var layer = 0L
    @Volatile var shown = false
        private set
    val frame: ImageBitmap? get() = null
    private var last: Triple<Int, Int, PreviewView>? = null
    val fits: Boolean get() = last?.let { (width, _, view) -> previewScaleFix(view.surfaceWidth, view.divisor, width) == 1f } ?: false
    private var background = 0
    private var copy: IntArray? = null
    private var source: NativeEngine? = null

    fun draw(native: NativeEngine, width: Int, height: Int, background: Int, view: PreviewView): Boolean {
        val target = layer
        fun present() = native.present(target, width, height, background, view)
        if (target == 0L || !(present() || present())) return false
        last = Triple(width, height, view)
        this.background = background
        copy = null
        source = native
        shown = true
        return true
    }

    fun start(native: NativeEngine, width: Int, height: Int, background: Int, view: PreviewView): Boolean = false

    fun same(native: NativeEngine, width: Int, height: Int, background: Int, view: PreviewView): Boolean = shown && native.samePreview(layer, width, height, background, view)

    fun finish(native: NativeEngine, width: Int, height: Int): Boolean = false

    fun renderMs(native: NativeEngine, started: Long): Double = native.presentedMs

    fun pixel(x: Float, y: Float): Int? {
        val native = source ?: return null
        val (width, height, view) = last ?: return null
        val pixels = copy ?: IntArray(width * height).also { if (!native.renderPreview(it, width, height, background, view)) return null; copy = it }
        return pixels.getOrNull((y * height).toInt().coerceIn(0, height - 1) * width + (x * width).toInt().coerceIn(0, width - 1))
    }

    fun trim() = Unit

    fun close() { shown = false; layer = 0L; copy = null; source = null }
}
