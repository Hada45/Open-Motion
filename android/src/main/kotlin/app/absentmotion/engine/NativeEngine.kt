package app.absentmotion.engine

import android.hardware.HardwareBuffer
import android.graphics.Rect
import android.graphics.Bitmap
import android.view.Surface

enum class VideoPicture { Refused, Whole, Small }

class NativeEngine(internal val backend: Backend) : AutoCloseable {
    enum class Backend { GRAPHITE, GANESH, GL }

    private var handle = nativeCreate(backend.ordinal)
    val failed: Boolean get() = nativeFailed(handle)

    val info: String get() = nativeInfo(handle)

    fun attach(surface: Surface, forEncoder: Boolean): Long =
        nativeAttach(handle, surface, forEncoder).also { check(it != 0L) { "attach failed" } }

    fun detach(target: Long) = nativeDetach(handle, target)

    fun timing(target: Long): String = nativeTiming(handle, target)

    fun setScene(xml: String, keepHeld: Boolean = false) {
        nativeSetScene(handle, xml.toByteArray(), keepHeld)?.let { throw IllegalArgumentException(it) }
    }

    private val sceneParts = SceneParts()

    internal fun setScene(node: app.absentmotion.model.XmlNode, cache: java.io.File?, keepHeld: Boolean = false) {
        node.smallSceneBytes(parts = sceneParts)?.let { bytes -> nativeSetScene(handle, bytes, keepHeld)?.let { throw IllegalArgumentException(it) }; return }
        node.withSceneFile(cache) { file ->
            nativeSetSceneFile(handle, file.absolutePath.toByteArray(), keepHeld)?.let { throw IllegalArgumentException(it) }
        }
    }

    internal fun setAudio(source: Long, data: ByteArray) = nativeSetAudio(handle, source, data)
    fun loadEffect(xml: String): String = nativeLoadEffect(handle, xml.toByteArray())

    fun forgetHeld() = nativeForgetHeld(handle)

    val maxPictureSize: Int get() = nativeMaxPictureSize(handle)

    fun setPicture(uri: String, bitmap: Bitmap?, layerId: Long = 0): Boolean =
        nativeSetPicture(handle, uri.toByteArray(), layerId, bitmap, null, bitmap?.hasAlpha() == false, 0, 0, 0, 0, 0, 0)

    fun setPicture(uri: String, buffer: HardwareBuffer, layerId: Long = 0, opaque: Boolean = true, standard: Int = 0, range: Int = 0, crop: Rect? = null): Boolean =
        nativeSetPicture(handle, uri.toByteArray(), layerId, null, buffer, opaque, standard, range, crop?.left ?: 0, crop?.top ?: 0, crop?.right ?: 0, crop?.bottom ?: 0)

    fun setVideoPicture(uri: String, buffer: HardwareBuffer, layerId: Long, standard: Int, range: Int, crop: Rect, shrink: Boolean, busy: (() -> Unit) -> Unit): VideoPicture {
        val made = nativeSetVideoPicture(handle, uri.toByteArray(), layerId, buffer, standard, range, crop.left, crop.top, crop.right, crop.bottom, shrink)
        if (made == -1L) return VideoPicture.Refused
        val copy = made and 1L.inv()
        if (copy != 0L) busy { nativeFinishVideoCopy(copy) }
        return if (made and 1L != 0L) VideoPicture.Small else VideoPicture.Whole
    }

    fun setVideoFrame(uri: String, layerId: Long, pts: Long, buffer: HardwareBuffer, standard: Int = 0, range: Int = 0, crop: Rect? = null): Boolean =
        nativeSetVideoFrame(handle, uri.toByteArray(), layerId, pts, buffer, standard, range, crop?.left ?: 0, crop?.top ?: 0, crop?.right ?: 0, crop?.bottom ?: 0)

    fun interpolateVideo(uri: String, layerId: Long, frames: LongArray, t: Float, mode: Int, soft: Boolean, blur: Float, params: FloatArray, made: Bitmap? = null): Boolean =
        nativeInterpolateVideo(handle, uri.toByteArray(), layerId, frames, t, mode, soft, blur, params, made)

    fun moshStart(uri: String, layerId: Long, pts: LongArray, mosh: FloatArray, flow: FloatArray): Int =
        nativeMoshStart(handle, uri.toByteArray(), layerId, pts, mosh, flow)

    fun moshFrame(uri: String, layerId: Long, step: Int, buffer: HardwareBuffer, standard: Int = 0, range: Int = 0, crop: Rect? = null): Boolean =
        nativeMoshFrame(handle, uri.toByteArray(), layerId, step, buffer, standard, range, crop?.left ?: 0, crop?.top ?: 0, crop?.right ?: 0, crop?.bottom ?: 0)

    fun videoTrail(uri: String, layerId: Long, shown: Long, tags: LongArray, step: Float): LongArray =
        nativeVideoTrail(handle, uri.toByteArray(), layerId, shown, tags, step) ?: LongArray(0)

    fun setTrailBudget(layerMb: Int) = nativeSetTrailBudget(handle, layerMb)

    fun videoTrailFrame(uri: String, layerId: Long, tag: Long, buffer: HardwareBuffer, standard: Int = 0, range: Int = 0, crop: Rect? = null): Boolean =
        nativeVideoTrailFrame(handle, uri.toByteArray(), layerId, tag, buffer, standard, range, crop?.left ?: 0, crop?.top ?: 0, crop?.right ?: 0, crop?.bottom ?: 0)

    fun renderScene(
        target: Long, timeMs: Double, scale: Float, dx: Float, dy: Float, background: Int, selectedId: Long, handles: Int,
        view: PreviewView,
    ): Int = nativeRenderScene(
        handle, target, timeMs, scale, dx, dy, background, selectedId, handles,
        view.pixels, view.divisor, view.gridSpacing, view.solo, view.soloIds.takeIf { it.isNotEmpty() }?.toLongArray(),
        view.guides.flatMap { listOf(if (it.vertical) 1f else 0f, it.at, if (it.wide) 1f else 0f) }.toFloatArray(), view.refPx,
        if (view.surfaceWidth > 0) (view.surfaceWidth / view.divisor.coerceAtLeast(1)).coerceAtLeast(1) else 0,
    )

    fun setCameraView(on: Boolean) = nativeSetCameraView(handle, on)

    fun setSpaceView(view: SpaceView?) = (view ?: SpaceView()).let { nativeSetSpaceView(handle, view != null, it.yaw, it.pitch, it.distance, it.panX, it.panY, it.panZ) }

    fun setAccurateBlur(on: Boolean) = nativeSetAccurateBlur(handle, on)
    fun setMoving(on: Boolean) = nativeSetMoving(handle, on)

    fun renderFrame(target: Long, timeMs: Double, background: Int, presentTimeNs: Long): Int =
        nativeRenderFrame(handle, target, timeMs, background, presentTimeNs)

    fun renderBuffer(buffer: HardwareBuffer, timeMs: Double, background: Int): Int = nativeRenderBuffer(handle, buffer, timeMs, background)

    fun releaseBuffers() = nativeReleaseBuffers(handle)

    fun trim() {
        sceneParts.clear()
        nativeTrim(handle)
    }

    val displayTiming: Boolean get() = org.json.JSONObject(info).optBoolean("displayTiming")
    val openGl: Boolean get() = org.json.JSONObject(info).optString("backend") == "gl"

    fun layerQuad(layerId: Long, timeMs: Double): FloatArray? = nativeLayerQuad(handle, layerId, timeMs)

    fun propertyNumbers(layerId: Long, effect: Int, name: String, timeMs: Double): FloatArray? = nativePropertyNumbers(handle, layerId, effect, name, timeMs)

    fun layerMatrix(layerId: Long, timeMs: Double): FloatArray? = nativeLayerMatrix(handle, layerId, timeMs)

    fun layerBounds(layerId: Long, timeMs: Double): FloatArray? = nativeLayerBounds(handle, layerId, timeMs)
    fun modelJoints(layerId: Long, timeMs: Double): FloatArray? = nativeModelJoints(handle, layerId, timeMs)

    fun layerOutline(layerId: Long, timeMs: Double): String? = nativeLayerOutline(handle, layerId, timeMs)

    fun textGlyphs(layerId: Long, timeMs: Double): FloatArray? = nativeTextGlyphs(handle, layerId, timeMs)

    fun setTextGlyphs(layerId: Long, values: FloatArray?): Boolean = nativeSetTextGlyphs(handle, layerId, values)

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

    fun hitTest(x: Float, y: Float, timeMs: Double): Long = nativeHitTest(handle, x, y, timeMs)

    fun still(timeMs: Double, width: Int, height: Int): ByteArray? = nativeStill(handle, timeMs, width, height)

    fun previewStill(timeMs: Double, width: Int, height: Int, accurateBlur: Boolean): ByteArray? = nativePreviewStill(handle, timeMs, width, height, accurateBlur)

    fun shapeIcon(xml: String, size: Int, color: Int): ByteArray? = nativeShapeIcon(handle, xml.toByteArray(), size, color)

    fun setModel(uri: String, mesh: app.absentmotion.media.Mesh?): Boolean =
        nativeSetModel(uri.toByteArray(), mesh?.positions, mesh?.normals, mesh?.uvs, mesh?.colors, mesh?.triangles, mesh?.slots, mesh?.twoSided == true,
            mesh?.parts, mesh?.skin?.ints(), mesh?.skin?.floats(), mesh?.surfaces)

    override fun close() {
        nativeDestroy(handle)
        handle = 0
    }

    companion object {
        init {
            System.loadLibrary("amengine")
        }

        fun ease(easing: String, us: FloatArray): FloatArray = nativeEase(easing, us)

        fun blipTimes(text: String, speed: Float, pause: Float, every: Int): FloatArray = nativeBlipTimes(text.toByteArray(), speed, pause, every)

        fun ease(easing: String, u: Float): Float = if (easing.isEmpty()) u else nativeEase(easing, floatArrayOf(u))[0]

        fun captionCpuLevel(): Int = nativeCaptionCpuLevel()

        fun fontOpens(bytes: ByteArray, faces: Int): Boolean = nativeFontOpens(bytes, faces)

        fun shapeOutline(scene: String, t: Float, rounded: Boolean): String? = nativeShapeOutline(scene.toByteArray(), t, rounded)

        fun vulkanDevice(): String? = nativeVulkanDevice()

        fun frameDebug(poison: Int): IntArray = nativeFrameDebug(poison)

        fun effectPicture(name: String, png: ByteArray) = nativeEffectPicture(name.toByteArray(), png)

        fun usePipelineCache(cacheDir: java.io.File, version: Int) {
            val dir = java.io.File(cacheDir, "gpu-$version")
            cacheDir.listFiles { f -> f.isDirectory && f.name.startsWith("gpu-") && f != dir }?.forEach { it.deleteRecursively() }
            val files = dir.listFiles().orEmpty()
            files.filter { ".tmp" in it.name }.forEach { it.delete() }
            val programs = files.filter { it.name.startsWith("p") && ".tmp" !in it.name }.sortedByDescending { it.lastModified() }
            var kept = 0L
            for (file in programs) { kept += file.length(); if (kept > 32L shl 20) file.delete() }
            if (dir.isDirectory || dir.mkdirs()) nativeSetPipelineDir(dir.absolutePath)
        }

        @JvmStatic private external fun nativeCreate(backend: Int): Long
        @JvmStatic private external fun nativeShapeOutline(scene: ByteArray, t: Float, rounded: Boolean): String?
        @JvmStatic private external fun nativeSetPipelineDir(dir: String)
        @JvmStatic private external fun nativeDestroy(engine: Long)
        @JvmStatic private external fun nativeWorked(): Long
        fun worked(): Long = nativeWorked()
        @JvmStatic private external fun nativeInfo(engine: Long): String
        @JvmStatic private external fun nativeFailed(engine: Long): Boolean
        @JvmStatic private external fun nativeAttach(engine: Long, surface: Surface, forEncoder: Boolean): Long
        @JvmStatic private external fun nativeDetach(engine: Long, target: Long)
        @JvmStatic private external fun nativeTiming(engine: Long, target: Long): String
        @JvmStatic private external fun nativeSetScene(engine: Long, xml: ByteArray, keepHeld: Boolean): String?
        @JvmStatic private external fun nativeSetSceneFile(engine: Long, path: ByteArray, keepHeld: Boolean): String?
        @JvmStatic private external fun nativeSetAudio(engine: Long, source: Long, data: ByteArray)
        @JvmStatic private external fun nativeEffectPicture(name: ByteArray, png: ByteArray)
        @JvmStatic private external fun nativeLoadEffect(engine: Long, xml: ByteArray): String
        @JvmStatic private external fun nativeForgetHeld(engine: Long)
        @JvmStatic private external fun nativeMaxPictureSize(engine: Long): Int
        @JvmStatic private external fun nativeSetPicture(engine: Long, uri: ByteArray, layerId: Long,
                                                        bitmap: Bitmap?, buffer: HardwareBuffer?, opaque: Boolean, standard: Int, range: Int, left: Int, top: Int, right: Int, bottom: Int): Boolean
        @JvmStatic private external fun nativeSetVideoPicture(engine: Long, uri: ByteArray, layerId: Long, buffer: HardwareBuffer, standard: Int, range: Int, left: Int, top: Int, right: Int, bottom: Int, shrink: Boolean): Long
        @JvmStatic private external fun nativeFinishVideoCopy(copy: Long)
        @JvmStatic private external fun nativeSetVideoFrame(engine: Long, uri: ByteArray, layerId: Long, pts: Long, buffer: HardwareBuffer, standard: Int, range: Int, left: Int, top: Int, right: Int, bottom: Int): Boolean
        @JvmStatic private external fun nativeInterpolateVideo(engine: Long, uri: ByteArray, layerId: Long, frames: LongArray, t: Float,
                                                               mode: Int, soft: Boolean, blur: Float, params: FloatArray, made: Bitmap?): Boolean
        @JvmStatic private external fun nativeMoshStart(engine: Long, uri: ByteArray, layerId: Long, pts: LongArray, mosh: FloatArray, flow: FloatArray): Int
        @JvmStatic private external fun nativeMoshFrame(engine: Long, uri: ByteArray, layerId: Long, step: Int, buffer: HardwareBuffer, standard: Int, range: Int, left: Int, top: Int, right: Int, bottom: Int): Boolean
        @JvmStatic private external fun nativeVideoTrail(engine: Long, uri: ByteArray, layerId: Long, shown: Long, tags: LongArray, step: Float): LongArray?
        @JvmStatic private external fun nativeSetTrailBudget(engine: Long, layerMb: Int)
        @JvmStatic private external fun nativeVideoTrailFrame(engine: Long, uri: ByteArray, layerId: Long, tag: Long, buffer: HardwareBuffer, standard: Int, range: Int, left: Int, top: Int, right: Int, bottom: Int): Boolean
        @JvmStatic private external fun nativeRenderScene(
            engine: Long, target: Long, timeMs: Double, scale: Float, dx: Float, dy: Float, background: Int,
            selectedId: Long, handles: Int, pixels: Boolean, pixelDivisor: Int, gridSpacing: Float, solo: Int, soloIds: LongArray?,
            guides: FloatArray, refPx: Float, madeFor: Int,
        ): Int
        @JvmStatic private external fun nativeSetCameraView(engine: Long, on: Boolean)
        @JvmStatic private external fun nativeSetSpaceView(
            engine: Long, on: Boolean, yaw: Float, pitch: Float, distance: Float, panX: Float, panY: Float, panZ: Float,
        )
        @JvmStatic private external fun nativeSetAccurateBlur(engine: Long, on: Boolean)
        @JvmStatic private external fun nativeSetMoving(engine: Long, on: Boolean)
        @JvmStatic external fun nativeStopPreview()
        @JvmStatic external fun nativeMemoryState(): Int
        @JvmStatic external fun nativeGraphicsMegabytes(): Int
        @JvmStatic private external fun nativeRenderFrame(
            engine: Long, target: Long, timeMs: Double, background: Int, presentTimeNs: Long,
        ): Int
        @JvmStatic private external fun nativeRenderBuffer(engine: Long, buffer: HardwareBuffer, timeMs: Double, background: Int): Int
        @JvmStatic private external fun nativeReleaseBuffers(engine: Long)
        @JvmStatic private external fun nativeTrim(engine: Long)
        @JvmStatic private external fun nativeEase(easing: String, us: FloatArray): FloatArray
        @JvmStatic private external fun nativeBlipTimes(text: ByteArray, speed: Float, pause: Float, every: Int): FloatArray
        @JvmStatic private external fun nativeCaptionCpuLevel(): Int
        @JvmStatic private external fun nativeFontOpens(data: ByteArray, faces: Int): Boolean
        @JvmStatic private external fun nativeVulkanDevice(): String?
        @JvmStatic private external fun nativeFrameDebug(poison: Int): IntArray
        @JvmStatic private external fun nativeLayerBounds(engine: Long, layerId: Long, timeMs: Double): FloatArray?
        @JvmStatic private external fun nativeLayerQuad(engine: Long, layerId: Long, timeMs: Double): FloatArray?
        @JvmStatic private external fun nativePropertyNumbers(engine: Long, layerId: Long, effect: Int, name: String, timeMs: Double): FloatArray?
        @JvmStatic private external fun nativeLayerMatrix(engine: Long, layerId: Long, timeMs: Double): FloatArray?
        @JvmStatic private external fun nativeLayerOutline(engine: Long, layerId: Long, timeMs: Double): String?
        @JvmStatic private external fun nativeTextGlyphs(engine: Long, layerId: Long, timeMs: Double): FloatArray?
        @JvmStatic private external fun nativeSetTextGlyphs(engine: Long, layerId: Long, values: FloatArray?): Boolean
        @JvmStatic private external fun nativeHitTest(engine: Long, x: Float, y: Float, timeMs: Double): Long
        @JvmStatic private external fun nativeStill(engine: Long, timeMs: Double, width: Int, height: Int): ByteArray?
        @JvmStatic private external fun nativePreviewStill(engine: Long, timeMs: Double, width: Int, height: Int, accurateBlur: Boolean): ByteArray?
        @JvmStatic private external fun nativeShapeIcon(engine: Long, xml: ByteArray, size: Int, color: Int): ByteArray?
        @JvmStatic private external fun nativeSetModel(uri: ByteArray, positions: FloatArray?, normals: FloatArray?, uvs: FloatArray?,
                                                      colors: IntArray?, triangles: IntArray?, slots: IntArray?, twoSided: Boolean,
                                                      parts: IntArray?, skinInts: IntArray?, skinFloats: FloatArray?, surfaces: FloatArray?): Boolean
        @JvmStatic private external fun nativeModelJoints(engine: Long, layerId: Long, timeMs: Double): FloatArray?
    }
}
