@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.absentmotion.pc.engine

import app.absentmotion.ios.*
import app.absentmotion.ios.engine.*
import java.nio.ByteBuffer

object DesktopNative {
    fun detectFaces(pixels: IntArray, width: Int, height: Int): FloatArray? = jni { jniFloats(Java_app_absentmotion_pc_engine_DesktopNative_detectFaces(jniEnv, null, i(pixels), width, height)) }
    fun subjectLabels(pixels: IntArray, width: Int, height: Int): ByteArray? = jni { jniBytes(Java_app_absentmotion_pc_engine_DesktopNative_subjectLabels(jniEnv, null, i(pixels), width, height)) }
    fun warpPointer(x: Int, y: Int): Boolean = false
    fun create(): Long = Java_app_absentmotion_pc_engine_DesktopNative_create(jniEnv, null)
    fun gpuState(): Int = Java_app_absentmotion_pc_engine_DesktopNative_gpuState(jniEnv, null)
    fun watchDrawing(file: String): Unit = jni { Java_app_absentmotion_pc_engine_DesktopNative_watchDrawing(jniEnv, null, s(file)) }
    fun shaderFolder(folder: String, version: String): Unit = Unit
    fun planesDifference(handle: Long, deep: Boolean): Int = 0
    fun previewTimes(): FloatArray = jniFloats(Java_app_absentmotion_pc_engine_DesktopNative_previewTimes(jniEnv, null)) ?: FloatArray(0)
    fun useSoftware(on: Boolean): Unit = Java_app_absentmotion_pc_engine_DesktopNative_useSoftware(jniEnv, null, on.jni())
    fun gpuLost(handle: Long): Boolean = Java_app_absentmotion_pc_engine_DesktopNative_gpuLost(jniEnv, null, handle).jni()
    fun trim(handle: Long): Unit = Java_app_absentmotion_pc_engine_DesktopNative_trim(jniEnv, null, handle)
    fun release(handle: Long): Unit = Java_app_absentmotion_pc_engine_DesktopNative_release(jniEnv, null, handle)
    fun exportPriority(low: Boolean): Unit = Java_app_absentmotion_pc_engine_DesktopNative_exportPriority(jniEnv, null, low.jni())
    fun lowerThread(): Unit = Java_app_absentmotion_pc_engine_DesktopNative_lowerThread(jniEnv, null)
    fun gpuBytes(handle: Long): Long = Java_app_absentmotion_pc_engine_DesktopNative_gpuBytes(jniEnv, null, handle)
    fun gpuName(): String = jniText(Java_app_absentmotion_pc_engine_DesktopNative_gpuName(jniEnv, null)) ?: ""
    fun destroy(handle: Long): Unit = Java_app_absentmotion_pc_engine_DesktopNative_destroy(jniEnv, null, handle)
    fun setAudio(handle: Long, source: Long, data: ByteArray): Unit = jni { Java_app_absentmotion_pc_engine_DesktopNative_setAudio(jniEnv, null, handle, source, b(data)) }
    fun effectPicture(name: String, png: ByteArray): Unit = jni { Java_app_absentmotion_pc_engine_DesktopNative_effectPicture(jniEnv, null, s(name), b(png)) }
    fun loadEffect(handle: Long, xml: String): String = jni { jniText(Java_app_absentmotion_pc_engine_DesktopNative_loadEffect(jniEnv, null, handle, s(xml))) ?: "" }
    fun setScene(handle: Long, xml: String, keepHeld: Boolean = false): String? = jni { jniText(Java_app_absentmotion_pc_engine_DesktopNative_setScene(jniEnv, null, handle, s(xml), keepHeld.jni())) }
    fun setSceneFile(handle: Long, path: String, keepHeld: Boolean): String? = jni { jniText(Java_app_absentmotion_pc_engine_DesktopNative_setSceneFile(jniEnv, null, handle, s(path), keepHeld.jni())) }
    fun setPicture(handle: Long, uri: String, path: String, raw: Boolean): Boolean = jni { Java_app_absentmotion_pc_engine_DesktopNative_setPicture(jniEnv, null, handle, s(uri), s(path), raw.jni()).jni() }
    fun setFrame(handle: Long, uri: String, width: Int, height: Int, rgba: ByteArray): Boolean = jni { Java_app_absentmotion_pc_engine_DesktopNative_setFrame(jniEnv, null, handle, s(uri), width, height, b(rgba)).jni() }
    fun clearLayerFrames(handle: Long): Unit = Java_app_absentmotion_pc_engine_DesktopNative_clearLayerFrames(jniEnv, null, handle)
    fun hasLayerFrame(handle: Long, uri: String, layer: Long): Boolean = jni { Java_app_absentmotion_pc_engine_DesktopNative_hasLayerFrame(jniEnv, null, handle, s(uri), layer).jni() }
    fun forgetHeld(handle: Long): Unit = Java_app_absentmotion_pc_engine_DesktopNative_forgetHeld(jniEnv, null, handle)
    fun dropVideo(handle: Long, uri: String): Unit = jni { Java_app_absentmotion_pc_engine_DesktopNative_dropVideo(jniEnv, null, handle, s(uri)) }
    fun setLayerFrame(handle: Long, uri: String, layerId: Long, width: Int, height: Int, rgba: ByteArray): Boolean = jni { Java_app_absentmotion_pc_engine_DesktopNative_setLayerFrame(jniEnv, null, handle, s(uri), layerId, width, height, b(rgba)).jni() }
    fun interpolate(handle: Long, uri: String, layerId: Long, width: Int, height: Int, first: ByteArray, second: ByteArray, before: ByteArray?, after: ByteArray?, made: ByteArray?, t: Float, mode: Int, blur: Float, parameters: FloatArray): Boolean = jni { Java_app_absentmotion_pc_engine_DesktopNative_interpolate(jniEnv, null, handle, s(uri), layerId, width, height, b(first), b(second), b(before), b(after), b(made), t, mode, blur, f(parameters)).jni() }
    fun moshStart(handle: Long, uri: String, layerId: Long, stamps: LongArray, params: FloatArray): Int = jni { Java_app_absentmotion_pc_engine_DesktopNative_moshStart(jniEnv, null, handle, s(uri), layerId, l(stamps), f(params)) }
    fun moshFrame(handle: Long, uri: String, layerId: Long, step: Int, width: Int, height: Int, rgba: ByteArray): Boolean = jni { Java_app_absentmotion_pc_engine_DesktopNative_moshFrame(jniEnv, null, handle, s(uri), layerId, step, width, height, b(rgba)).jni() }
    fun videoTrail(handle: Long, uri: String, layerId: Long, shown: Long, tags: LongArray, step: Float): LongArray? = jni { jniLongs(Java_app_absentmotion_pc_engine_DesktopNative_videoTrail(jniEnv, null, handle, s(uri), layerId, shown, l(tags), step)) }
    fun videoTrailKeep(handle: Long, uri: String, layerId: Long, tag: Long): Boolean = jni { Java_app_absentmotion_pc_engine_DesktopNative_videoTrailKeep(jniEnv, null, handle, s(uri), layerId, tag).jni() }
    fun trailBudget(handle: Long, layerMb: Int, totalMb: Int): Unit = Java_app_absentmotion_pc_engine_DesktopNative_trailBudget(jniEnv, null, handle, layerMb, totalMb)
    fun render(handle: Long, timeMs: Double, width: Int, height: Int, output: ByteBuffer): Boolean = false
    fun hitTest(handle: Long, x: Float, y: Float, timeMs: Double): Long = Java_app_absentmotion_pc_engine_DesktopNative_hitTest(jniEnv, null, handle, x, y, timeMs)
    fun layerQuad(handle: Long, id: Long, timeMs: Double): FloatArray? = jniFloats(Java_app_absentmotion_pc_engine_DesktopNative_layerQuad(jniEnv, null, handle, id, timeMs))
    fun renderPreview(handle: Long, timeMs: Double, width: Int, height: Int, address: Long, rowBytes: Long, scale: Float, dx: Float, dy: Float, background: Int, selectedId: Long, handles: Int, pixels: Boolean, pixelDivisor: Int, gridSpacing: Float, solo: Int, soloIds: LongArray?, guides: FloatArray, refPx: Float): Boolean = jni { Java_app_absentmotion_pc_engine_DesktopNative_renderPreview(jniEnv, null, handle, timeMs, width, height, address, rowBytes, scale, dx, dy, background, selectedId, handles, pixels.jni(), pixelDivisor, gridSpacing, solo, l(soloIds), f(guides), refPx).jni() }
    fun samePreview(handle: Long, timeMs: Double, layer: Long, width: Int, height: Int, scale: Float, dx: Float, dy: Float, background: Int, selectedId: Long, handles: Int, pixels: Boolean, pixelDivisor: Int, gridSpacing: Float, solo: Int, soloIds: LongArray?, guides: FloatArray, refPx: Float): Boolean = jni { Java_app_absentmotion_pc_engine_DesktopNative_samePreview(jniEnv, null, handle, timeMs, layer, width, height, scale, dx, dy, background, selectedId, handles, pixels.jni(), pixelDivisor, gridSpacing, solo, l(soloIds), f(guides), refPx).jni() }
    fun previewReady(handle: Long): Boolean = Java_app_absentmotion_pc_engine_DesktopNative_previewReady(jniEnv, null, handle).jni()
    fun takePreview(handle: Long, address: Long, width: Int, height: Int, rowBytes: Long): Boolean = Java_app_absentmotion_pc_engine_DesktopNative_takePreview(jniEnv, null, handle, address, width, height, rowBytes).jni()
    fun still(handle: Long, timeMs: Double, width: Int, height: Int, accurate: Boolean): ByteArray? = jniBytes(Java_app_absentmotion_pc_engine_DesktopNative_still(jniEnv, null, handle, timeMs, width, height, accurate.jni()))
    fun stillInto(handle: Long, timeMs: Double, width: Int, height: Int, out: ByteArray): Boolean = jni { Java_app_absentmotion_pc_engine_DesktopNative_stillInto(jniEnv, null, handle, timeMs, width, height, b(out)).jni() }
    fun exportFrame(handle: Long, timeMs: Double, width: Int, height: Int, out: ByteArray): Int = jni { Java_app_absentmotion_pc_engine_DesktopNative_exportFrame(jniEnv, null, handle, timeMs, width, height, b(out)) }
    fun exportFlush(handle: Long, out: ByteArray?): Int = jni { Java_app_absentmotion_pc_engine_DesktopNative_exportFlush(jniEnv, null, handle, b(out)) }
    fun worked(): Long = Java_app_absentmotion_pc_engine_DesktopNative_worked(jniEnv, null)
    fun setPixels(handle: Long, uri: String, width: Int, height: Int, argb: IntArray): Boolean = jni { Java_app_absentmotion_pc_engine_DesktopNative_setPixels(jniEnv, null, handle, s(uri), width, height, i(argb)).jni() }
    fun setModel(uri: String, positions: FloatArray?, normals: FloatArray?, uvs: FloatArray?, colors: IntArray?, triangles: IntArray?, slots: IntArray?, twoSided: Boolean, parts: IntArray?, skinInts: IntArray?, skinFloats: FloatArray?, surfaces: FloatArray?): Boolean = jni { Java_app_absentmotion_pc_engine_DesktopNative_setModel(jniEnv, null, s(uri), f(positions), f(normals), f(uvs), i(colors), i(triangles), i(slots), twoSided.jni(), i(parts), i(skinInts), f(skinFloats), f(surfaces)).jni() }
    fun dropPicture(handle: Long, uri: String): Unit = jni { Java_app_absentmotion_pc_engine_DesktopNative_dropPicture(jniEnv, null, handle, s(uri)) }
    fun setCameraView(handle: Long, on: Boolean): Unit = Java_app_absentmotion_pc_engine_DesktopNative_setCameraView(jniEnv, null, handle, on.jni())
    fun setSpaceView(handle: Long, on: Boolean, yaw: Float, pitch: Float, distance: Float, panX: Float, panY: Float, panZ: Float): Unit = Java_app_absentmotion_pc_engine_DesktopNative_setSpaceView(jniEnv, null, handle, on.jni(), yaw, pitch, distance, panX, panY, panZ)
    fun setAccurateBlur(handle: Long, on: Boolean): Unit = Java_app_absentmotion_pc_engine_DesktopNative_setAccurateBlur(jniEnv, null, handle, on.jni())
    fun setPlaying(handle: Long, on: Boolean): Unit = Java_app_absentmotion_pc_engine_DesktopNative_setPlaying(jniEnv, null, handle, on.jni())
    fun setMoving(handle: Long, on: Boolean): Unit = Java_app_absentmotion_pc_engine_DesktopNative_setMoving(jniEnv, null, handle, on.jni())
    fun stopPreview(): Unit = Java_app_absentmotion_pc_engine_DesktopNative_stopPreview(jniEnv, null)
    fun propertyNumbers(handle: Long, layerId: Long, effect: Int, name: String, timeMs: Double): FloatArray? = jni { jniFloats(Java_app_absentmotion_pc_engine_DesktopNative_propertyNumbers(jniEnv, null, handle, layerId, effect, s(name), timeMs)) }
    fun layerMatrix(handle: Long, id: Long, timeMs: Double): FloatArray? = jniFloats(Java_app_absentmotion_pc_engine_DesktopNative_layerMatrix(jniEnv, null, handle, id, timeMs))
    fun layerBounds(handle: Long, id: Long, timeMs: Double): FloatArray? = jniFloats(Java_app_absentmotion_pc_engine_DesktopNative_layerBounds(jniEnv, null, handle, id, timeMs))
    fun modelJoints(handle: Long, id: Long, timeMs: Double): FloatArray? = jniFloats(Java_app_absentmotion_pc_engine_DesktopNative_modelJoints(jniEnv, null, handle, id, timeMs))
    fun layerOutline(handle: Long, id: Long, timeMs: Double): String? = jniText(Java_app_absentmotion_pc_engine_DesktopNative_layerOutline(jniEnv, null, handle, id, timeMs))
    fun textGlyphs(handle: Long, id: Long, timeMs: Double): FloatArray? = jniFloats(Java_app_absentmotion_pc_engine_DesktopNative_textGlyphs(jniEnv, null, handle, id, timeMs))
    fun setTextGlyphs(handle: Long, id: Long, values: FloatArray?): Boolean = jni { Java_app_absentmotion_pc_engine_DesktopNative_setTextGlyphs(jniEnv, null, handle, id, f(values)).jni() }
    fun shapeIcon(handle: Long, xml: String, size: Int, color: Int): ByteArray? = jni { jniBytes(Java_app_absentmotion_pc_engine_DesktopNative_shapeIcon(jniEnv, null, handle, s(xml), size, color)) }
    fun ease(easing: String, u: Float): Float = jni { Java_app_absentmotion_pc_engine_DesktopNative_ease(jniEnv, null, s(easing), u) }
    fun fontOpens(data: ByteArray, faces: Int): Boolean = jni { Java_app_absentmotion_pc_engine_DesktopNative_fontOpens(jniEnv, null, b(data), faces).jni() }
    fun shapeOutline(scene: String, t: Float, rounded: Boolean): String? = jni { jniText(Java_app_absentmotion_pc_engine_DesktopNative_shapeOutline(jniEnv, null, s(scene), t, rounded.jni())) }
    fun encodeWebp(rgba: ByteArray, width: Int, height: Int, quality: Int, lossless: Boolean): ByteArray? = jni { jniBytes(Java_app_absentmotion_pc_engine_DesktopNative_encodeWebp(jniEnv, null, b(rgba), width, height, quality, lossless.jni())) }
    fun ffampVideoOpen(path: String): Long = jni { Java_app_absentmotion_pc_engine_DesktopNative_ffampVideoOpen(jniEnv, null, s(path)) }
    fun ffampVideoInfo(video: Long): DoubleArray = jniDoubles(Java_app_absentmotion_pc_engine_DesktopNative_ffampVideoInfo(jniEnv, null, video)) ?: DoubleArray(0)
    fun ffampVideoFrame(handle: Long, video: Long, uri: String, timeUs: Long, exact: Boolean): Int = jni { Java_app_absentmotion_pc_engine_DesktopNative_ffampVideoFrame(jniEnv, null, handle, video, s(uri), timeUs, exact.jni()) }
    fun ffampVideoFrameLayer(handle: Long, video: Long, uri: String, layer: Long, timeUs: Long, waitMs: Int): Int = jni { Java_app_absentmotion_pc_engine_DesktopNative_ffampVideoFrameLayer(jniEnv, null, handle, video, s(uri), layer, timeUs, waitMs) }
    fun ffampVideoClose(video: Long): Unit = Java_app_absentmotion_pc_engine_DesktopNative_ffampVideoClose(jniEnv, null, video)
    fun ffampVideoRest(video: Long): Int = Java_app_absentmotion_pc_engine_DesktopNative_ffampVideoRest(jniEnv, null, video)
    fun ffampVideoFlat(video: Long, layer: Long): Boolean = Java_app_absentmotion_pc_engine_DesktopNative_ffampVideoFlat(jniEnv, null, video, layer).jni()
    fun ffampFewerFrames(on: Boolean): Unit = Java_app_absentmotion_pc_engine_DesktopNative_ffampFewerFrames(jniEnv, null, on.jni())
    fun ffampFullFrames(on: Boolean): Unit = Java_app_absentmotion_pc_engine_DesktopNative_ffampFullFrames(jniEnv, null, on.jni())
    fun blipTimes(text: String, speed: Float, pause: Float, every: Int): FloatArray = jni { jniFloats(Java_app_absentmotion_pc_engine_DesktopNative_blipTimes(jniEnv, null, s(text), speed, pause, every)) ?: FloatArray(0) }
    fun pickFiles(owner: Long, mode: Int, multiple: Boolean, title: String, name: String, filters: Array<String>): Array<String>? = null
    fun exportFolder(root: String): String? = null
    fun systemMenu(window: Long): Boolean = false
    fun suppressKeyMenu(window: Long): Boolean = false
}
