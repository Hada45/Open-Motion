package app.absentmotion.engine

import android.graphics.Bitmap
import app.absentmotion.pc.engine.DesktopNative

class NativeEngine(backend: Backend = Backend.GANESH, processor: Boolean = false) : AutoCloseable {
    enum class Backend { GRAPHITE, GANESH, GL }

    private var handle = GpuGuard.create(processor).also { app.absentmotion.library.CrashLogs.gpu = runCatching { if (DesktopNative.gpuState() == 1) DesktopNative.gpuName() else "none, drawing on the CPU" }.getOrDefault("") }
    val failed: Boolean get() = false
    val info: String get() = "{\"backend\":\"desktop\"}"
    val displayTiming: Boolean get() = false
    val openGl: Boolean get() = false
    val maxPictureSize: Int get() = 8192

    fun setScene(xml: String, keepHeld: Boolean = false) {
        val error = DesktopNative.setScene(handle, xml, keepHeld)
        require(error == null) { error ?: "Invalid scene" }
    }

    private val sceneParts = SceneParts()

    internal fun setScene(node: app.absentmotion.model.XmlNode, cache: java.io.File?, keepHeld: Boolean = false) {
        node.smallSceneBytes(parts = sceneParts)?.let { bytes -> DesktopNative.setScene(handle, String(bytes, Charsets.UTF_8), keepHeld)?.let { throw IllegalArgumentException(it) }; return }
        node.withSceneFile(cache) { file ->
            DesktopNative.setSceneFile(handle, file.absolutePath, keepHeld)?.let { throw IllegalArgumentException(it) }
        }
    }

    internal fun setAudio(source: Long, data: ByteArray) = DesktopNative.setAudio(handle, source, data)
    fun loadEffect(xml: String): String = DesktopNative.loadEffect(handle, xml)

    fun setPicture(uri: String, bitmap: Bitmap?, layerId: Long = 0): Boolean {
        if (bitmap == null) { DesktopNative.dropPicture(handle, uri); return true }
        val px = bitmap.image.getRGB(0, 0, bitmap.width, bitmap.height, null, 0, bitmap.width)
        return DesktopNative.setPixels(handle, uri, bitmap.width, bitmap.height, px)
    }

    fun setModel(uri: String, mesh: app.absentmotion.media.Mesh?): Boolean = DesktopNative.setModel(uri, mesh?.positions, mesh?.normals, mesh?.uvs, mesh?.colors, mesh?.triangles, mesh?.slots,
        mesh?.twoSided == true, mesh?.parts, mesh?.skin?.ints(), mesh?.skin?.floats(), mesh?.surfaces)

    fun setPictureFile(uri: String, path: String, raw: Boolean = false): Boolean = DesktopNative.setPicture(handle, uri, path, raw)

    fun setFrame(uri: String, width: Int, height: Int, rgba: ByteArray): Boolean = DesktopNative.setFrame(handle, uri, width, height, rgba)

    fun clearLayerFrames() = DesktopNative.clearLayerFrames(handle)
    fun hasLayerFrame(uri: String, layer: Long) = DesktopNative.hasLayerFrame(handle, uri, layer)
    fun forgetHeld() = DesktopNative.forgetHeld(handle)
    fun dropVideo(uri: String) = DesktopNative.dropVideo(handle, uri)
    fun setLayerFrame(uri: String, layer: Long, width: Int, height: Int, rgba: ByteArray) = DesktopNative.setLayerFrame(handle, uri, layer, width, height, rgba)
    fun interpolate(uri: String, layer: Long, width: Int, height: Int, first: ByteArray, second: ByteArray, before: ByteArray?, after: ByteArray?, made: ByteArray?,
        t: Float, mode: Int, blur: Float, parameters: FloatArray) = DesktopNative.interpolate(handle, uri, layer, width, height, first, second, before, after, made, t, mode, blur, parameters)

    fun moshStart(uri: String, layer: Long, stamps: LongArray, params: FloatArray) = DesktopNative.moshStart(handle, uri, layer, stamps, params)
    fun moshFrame(uri: String, layer: Long, step: Int, width: Int, height: Int, rgba: ByteArray) = DesktopNative.moshFrame(handle, uri, layer, step, width, height, rgba)

    fun videoTrail(uri: String, layer: Long, shown: Long, tags: LongArray, step: Float): LongArray = DesktopNative.videoTrail(handle, uri, layer, shown, tags, step) ?: LongArray(0)
    fun videoTrailKeep(uri: String, layer: Long, tag: Long) = DesktopNative.videoTrailKeep(handle, uri, layer, tag)
    fun trailBudget(layerMb: Int, totalMb: Int) = DesktopNative.trailBudget(handle, layerMb, totalMb)

    fun showVideo(uri: String, source: app.absentmotion.pc.engine.NativeVideoSource, timeUs: Long, exact: Boolean): Int = source.show(handle, uri, timeUs, exact)

    fun showVideoLayer(uri: String, layer: Long, source: app.absentmotion.pc.engine.NativeVideoSource, timeUs: Long, exact: Boolean, waitMs: Int = if (exact) 15000 else 30): Int = source.showLayer(handle, uri, layer, timeUs, exact, waitMs)

    fun setCameraView(on: Boolean) = DesktopNative.setCameraView(handle, on)
    fun setSpaceView(view: SpaceView?) = (view ?: SpaceView()).let { DesktopNative.setSpaceView(handle, view != null, it.yaw, it.pitch, it.distance, it.panX, it.panY, it.panZ) }
    fun setAccurateBlur(on: Boolean) = DesktopNative.setAccurateBlur(handle, on)
    fun setPlaying(on: Boolean) = DesktopNative.setPlaying(handle, on)
    fun setMoving(on: Boolean) = DesktopNative.setMoving(handle, on)
    fun trim() { if (handle != 0L) DesktopNative.trim(handle) }
    fun release() { if (handle != 0L) DesktopNative.release(handle) }
    fun releaseBuffers() = trim()
    fun gpuBytes(): Long = if (handle == 0L) 0 else DesktopNative.gpuBytes(handle)

    fun renderPreview(target: org.jetbrains.skia.Bitmap, timeMs: Double, scale: Float, dx: Float, dy: Float, background: Int, selectedId: Long, handles: Int, view: PreviewView): Boolean =
        target.filled { address, rowBytes -> drawPreview(timeMs, target.width, target.height, address, rowBytes, scale, dx, dy, background, selectedId, handles, view) }

    fun startPreview(timeMs: Double, width: Int, height: Int, scale: Float, dx: Float, dy: Float, background: Int, selectedId: Long, handles: Int, view: PreviewView): Boolean =
        drawPreview(timeMs, width, height, 0L, 0L, scale, dx, dy, background, selectedId, handles, view)

    fun samePreview(layer: Long, width: Int, height: Int, background: Int, view: PreviewView): Boolean =
        DesktopNative.samePreview(handle, view.timeMs.toDouble(), layer, width, height, view.scale, view.dx, view.dy, background, view.selectedId, view.handles,
            view.pixels, view.divisor, view.gridSpacing, view.solo, view.soloIds.takeIf { it.isNotEmpty() }?.toLongArray(), guidesOf(view), view.refPx)

    fun previewReady(): Boolean = DesktopNative.previewReady(handle)

    fun takePreview(target: org.jetbrains.skia.Bitmap): Boolean = target.filled { address, rowBytes -> DesktopNative.takePreview(handle, address, target.width, target.height, rowBytes) }

    private fun org.jetbrains.skia.Bitmap.filled(fill: (Long, Long) -> Boolean): Boolean {
        val pixels = peekPixels() ?: return false
        return try { fill(pixels.addr, pixels.rowBytes.toLong()) } finally { pixels.close() }.also { if (it) notifyPixelsChanged() }
    }

    private fun drawPreview(timeMs: Double, width: Int, height: Int, address: Long, rowBytes: Long, scale: Float, dx: Float, dy: Float, background: Int, selectedId: Long, handles: Int, view: PreviewView): Boolean =
        DesktopNative.renderPreview(handle, timeMs, width, height, address, rowBytes, scale, dx, dy, background, selectedId, handles,
            view.pixels, view.divisor, view.gridSpacing, view.solo, view.soloIds.takeIf { it.isNotEmpty() }?.toLongArray(), guidesOf(view), view.refPx)

    private fun guidesOf(view: PreviewView) = view.guides.flatMap { listOf(if (it.vertical) 1f else 0f, it.at, if (it.wide) 1f else 0f) }.toFloatArray()

    fun layerQuad(layerId: Long, timeMs: Double): FloatArray? = DesktopNative.layerQuad(handle, layerId, timeMs)
    fun propertyNumbers(layerId: Long, effect: Int, name: String, timeMs: Double): FloatArray? = DesktopNative.propertyNumbers(handle, layerId, effect, name, timeMs)
    fun layerMatrix(layerId: Long, timeMs: Double): FloatArray? = DesktopNative.layerMatrix(handle, layerId, timeMs)
    fun layerBounds(layerId: Long, timeMs: Double): FloatArray? = DesktopNative.layerBounds(handle, layerId, timeMs)
    fun modelJoints(layerId: Long, timeMs: Double): FloatArray? = DesktopNative.modelJoints(handle, layerId, timeMs)
    fun layerOutline(layerId: Long, timeMs: Double): String? = DesktopNative.layerOutline(handle, layerId, timeMs)
    fun textGlyphs(layerId: Long, timeMs: Double): FloatArray? = DesktopNative.textGlyphs(handle, layerId, timeMs)
    fun setTextGlyphs(layerId: Long, values: FloatArray?): Boolean = DesktopNative.setTextGlyphs(handle, layerId, values)
    internal fun applyTextPhysics(cache: app.absentmotion.editor.PhysicsTextCache, scene: app.absentmotion.model.Scene, timeMs: Int) {
        cache.apply(
            scene,
            timeMs,
            layerMatrix = ::layerMatrix,
            textGlyphs = ::textGlyphs,
            setTextGlyphs = ::setTextGlyphs,
            layerOutline = ::layerOutline,
        )
    }
    fun hitTest(x: Float, y: Float, timeMs: Double): Long = DesktopNative.hitTest(handle, x, y, timeMs)
    fun still(timeMs: Double, width: Int, height: Int): ByteArray? = DesktopNative.still(handle, timeMs, width, height, true)
    fun stillInto(timeMs: Double, width: Int, height: Int, out: ByteArray): Boolean = DesktopNative.stillInto(handle, timeMs, width, height, out)
    fun exportFrame(timeMs: Double, width: Int, height: Int, out: ByteArray): Int = DesktopNative.exportFrame(handle, timeMs, width, height, out)
    fun exportFlush(out: ByteArray?): Int = if (handle == 0L) 0 else DesktopNative.exportFlush(handle, out)
    fun gpuLost(): Boolean = handle != 0L && DesktopNative.gpuLost(handle)
    fun previewStill(timeMs: Double, width: Int, height: Int, accurateBlur: Boolean): ByteArray? = DesktopNative.still(handle, timeMs, width, height, accurateBlur)
    fun shapeIcon(xml: String, size: Int, color: Int): ByteArray? = DesktopNative.shapeIcon(handle, xml, size, color)

    override fun close() {
        if (handle != 0L) DesktopNative.destroy(handle)
        handle = 0
    }

    companion object {
        fun effectPicture(name: String, png: ByteArray) = DesktopNative.effectPicture(name, png)
        fun ease(easing: String, us: FloatArray): FloatArray = FloatArray(us.size) { ease(easing, us[it]) }
        fun ease(easing: String, u: Float): Float = if (easing.isEmpty()) u else DesktopNative.ease(easing, u)
        fun blipTimes(text: String, speed: Float, pause: Float, every: Int): FloatArray = DesktopNative.blipTimes(text, speed, pause, every)
        fun captionCpuLevel(): Int = 0
        fun shapeOutline(scene: String, t: Float, rounded: Boolean): String? = DesktopNative.shapeOutline(scene, t, rounded)
    }
}
