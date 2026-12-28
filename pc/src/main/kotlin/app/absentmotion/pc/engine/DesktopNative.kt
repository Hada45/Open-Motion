package app.absentmotion.pc.engine

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.DefaultWindowExceptionHandlerFactory
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory
import app.absentmotion.R
import app.absentmotion.desk.Strings
import app.absentmotion.pc.platform.DesktopPlatform
import java.io.File
import java.nio.ByteBuffer

object NativeLoad {
    @Volatile var problem: String? = null

    @OptIn(ExperimentalComposeUiApi::class)
    val errors = object : WindowExceptionHandlerFactory {
        override fun exceptionHandler(window: java.awt.Window): WindowExceptionHandler {
            val default = DefaultWindowExceptionHandlerFactory.exceptionHandler(window)
            return object : WindowExceptionHandler {
                override fun onException(throwable: Throwable) = default.onException(problem?.takeIf { throwable is LinkageError }?.let(::UnsatisfiedLinkError) ?: named(throwable))
            }
        }
    }

    internal fun named(error: Throwable): Throwable =
        if (!error.message.isNullOrBlank()) error else RuntimeException("${Strings.get(R.string.crash_reason_error)}\n${error.javaClass.simpleName}", error)

    fun load(file: File) {
        try {
            System.load(file.absolutePath)
        } catch (e: UnsatisfiedLinkError) {
            if (!DesktopPlatform.windows) throw e
            val text = Strings.get(R.string.desk_engine_blocked, file.name, e.message.orEmpty().substringAfter(file.absolutePath).trimStart(':', ' '))
            problem = text
            throw UnsatisfiedLinkError(text)
        }
    }
}

object DesktopNative {
    init {
        NativeLoad.load(File(DesktopPlatform.nativeLibrary()))
    }

    external fun detectFaces(pixels: IntArray, width: Int, height: Int): FloatArray?
    external fun subjectLabels(pixels: IntArray, width: Int, height: Int): ByteArray?
    external fun warpPointer(x: Int, y: Int): Boolean
    external fun create(): Long
    external fun gpuState(): Int
    external fun watchDrawing(file: String)
    external fun shaderFolder(folder: String, version: String)
    external fun planesDifference(handle: Long, deep: Boolean): Int
    external fun previewTimes(): FloatArray
    external fun useSoftware(on: Boolean)
    external fun gpuLost(handle: Long): Boolean
    external fun trim(handle: Long)
    external fun release(handle: Long)
    external fun exportPriority(low: Boolean)
    external fun lowerThread()
    external fun gpuBytes(handle: Long): Long
    external fun gpuName(): String
    external fun destroy(handle: Long)
    external fun setAudio(handle: Long, source: Long, data: ByteArray)
    external fun effectPicture(name: String, png: ByteArray)
    external fun loadEffect(handle: Long, xml: String): String
    external fun setScene(handle: Long, xml: String, keepHeld: Boolean = false): String?
    external fun setSceneFile(handle: Long, path: String, keepHeld: Boolean): String?
    external fun setPicture(handle: Long, uri: String, path: String, raw: Boolean): Boolean
    external fun setFrame(handle: Long, uri: String, width: Int, height: Int, rgba: ByteArray): Boolean
    external fun clearLayerFrames(handle: Long)
    external fun hasLayerFrame(handle: Long, uri: String, layer: Long): Boolean
    external fun forgetHeld(handle: Long)
    external fun dropVideo(handle: Long, uri: String)
    external fun setLayerFrame(handle: Long, uri: String, layerId: Long, width: Int, height: Int, rgba: ByteArray): Boolean
    external fun interpolate(handle: Long, uri: String, layerId: Long, width: Int, height: Int, first: ByteArray, second: ByteArray,
        before: ByteArray?, after: ByteArray?, made: ByteArray?, t: Float, mode: Int, blur: Float, parameters: FloatArray): Boolean
    external fun moshStart(handle: Long, uri: String, layerId: Long, stamps: LongArray, params: FloatArray): Int
    external fun moshFrame(handle: Long, uri: String, layerId: Long, step: Int, width: Int, height: Int, rgba: ByteArray): Boolean
    external fun videoTrail(handle: Long, uri: String, layerId: Long, shown: Long, tags: LongArray, step: Float): LongArray?
    external fun videoTrailKeep(handle: Long, uri: String, layerId: Long, tag: Long): Boolean
    external fun trailBudget(handle: Long, layerMb: Int, totalMb: Int)
    external fun render(handle: Long, timeMs: Double, width: Int, height: Int, output: ByteBuffer): Boolean
    external fun hitTest(handle: Long, x: Float, y: Float, timeMs: Double): Long
    external fun layerQuad(handle: Long, id: Long, timeMs: Double): FloatArray?
    external fun renderPreview(handle: Long, timeMs: Double, width: Int, height: Int, address: Long, rowBytes: Long, scale: Float, dx: Float, dy: Float, background: Int,
        selectedId: Long, handles: Int, pixels: Boolean, pixelDivisor: Int, gridSpacing: Float, solo: Int, soloIds: LongArray?, guides: FloatArray, refPx: Float): Boolean
    external fun samePreview(handle: Long, timeMs: Double, layer: Long, width: Int, height: Int, scale: Float, dx: Float, dy: Float, background: Int,
        selectedId: Long, handles: Int, pixels: Boolean, pixelDivisor: Int, gridSpacing: Float, solo: Int, soloIds: LongArray?, guides: FloatArray, refPx: Float): Boolean
    external fun previewReady(handle: Long): Boolean
    external fun takePreview(handle: Long, address: Long, width: Int, height: Int, rowBytes: Long): Boolean
    external fun still(handle: Long, timeMs: Double, width: Int, height: Int, accurate: Boolean): ByteArray?
    external fun stillInto(handle: Long, timeMs: Double, width: Int, height: Int, out: ByteArray): Boolean
    external fun exportFrame(handle: Long, timeMs: Double, width: Int, height: Int, out: ByteArray): Int
    external fun exportFlush(handle: Long, out: ByteArray?): Int
    external fun worked(): Long
    external fun setPixels(handle: Long, uri: String, width: Int, height: Int, argb: IntArray): Boolean
    external fun setModel(uri: String, positions: FloatArray?, normals: FloatArray?, uvs: FloatArray?, colors: IntArray?, triangles: IntArray?, slots: IntArray?, twoSided: Boolean,
                          parts: IntArray?, skinInts: IntArray?, skinFloats: FloatArray?, surfaces: FloatArray?): Boolean
    external fun dropPicture(handle: Long, uri: String)
    external fun setCameraView(handle: Long, on: Boolean)
    external fun setSpaceView(handle: Long, on: Boolean, yaw: Float, pitch: Float, distance: Float, panX: Float, panY: Float, panZ: Float)
    external fun setAccurateBlur(handle: Long, on: Boolean)
    external fun setPlaying(handle: Long, on: Boolean)
    external fun setMoving(handle: Long, on: Boolean)
    external fun stopPreview()
    external fun propertyNumbers(handle: Long, layerId: Long, effect: Int, name: String, timeMs: Double): FloatArray?
    external fun layerMatrix(handle: Long, id: Long, timeMs: Double): FloatArray?
    external fun layerBounds(handle: Long, id: Long, timeMs: Double): FloatArray?
    external fun modelJoints(handle: Long, id: Long, timeMs: Double): FloatArray?
    external fun layerOutline(handle: Long, id: Long, timeMs: Double): String?
    external fun textGlyphs(handle: Long, id: Long, timeMs: Double): FloatArray?
    external fun setTextGlyphs(handle: Long, id: Long, values: FloatArray?): Boolean
    external fun shapeIcon(handle: Long, xml: String, size: Int, color: Int): ByteArray?
    external fun ease(easing: String, u: Float): Float
    external fun fontOpens(data: ByteArray, faces: Int): Boolean
    external fun shapeOutline(scene: String, t: Float, rounded: Boolean): String?
    external fun encodeWebp(rgba: ByteArray, width: Int, height: Int, quality: Int, lossless: Boolean): ByteArray?
    external fun ffampVideoOpen(path: String): Long
    external fun ffampVideoInfo(video: Long): DoubleArray
    external fun ffampVideoFrame(handle: Long, video: Long, uri: String, timeUs: Long, exact: Boolean): Int
    external fun ffampVideoFrameLayer(handle: Long, video: Long, uri: String, layer: Long, timeUs: Long, waitMs: Int): Int
    external fun ffampVideoClose(video: Long)
    external fun ffampVideoRest(video: Long): Int
    external fun ffampVideoFlat(video: Long, layer: Long): Boolean
    external fun ffampFewerFrames(on: Boolean)
    external fun ffampFullFrames(on: Boolean)
    external fun blipTimes(text: String, speed: Float, pause: Float, every: Int): FloatArray
    external fun pickFiles(owner: Long, mode: Int, multiple: Boolean, title: String, name: String, filters: Array<String>): Array<String>?
    external fun exportFolder(root: String): String?
    external fun systemMenu(window: Long): Boolean
    external fun suppressKeyMenu(window: Long): Boolean
}
