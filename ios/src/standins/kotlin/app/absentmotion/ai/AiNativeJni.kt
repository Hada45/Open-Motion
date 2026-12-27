@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.absentmotion.ai

import app.absentmotion.ios.*
import app.absentmotion.ios.engine.*
import android.graphics.Bitmap

internal object AiNativeJni {
    fun nativeGpu(): String? = jni { jniText(Java_app_absentmotion_ai_AiNative_nativeGpu(jniEnv, null)) }
    fun nativeCpuCores(): Int = jni { Java_app_absentmotion_ai_AiNative_nativeCpuCores(jniEnv, null) }
    fun nativeOpen(param: String, bin: String, blendBin: String?, weight: Float, useGpu: Boolean): Long = jni { Java_app_absentmotion_ai_AiNative_nativeOpen(jniEnv, null, s(param), s(bin), s(blendBin), weight, useGpu.jni()) }
    fun nativeOnGpu(handle: Long): Boolean = jni { Java_app_absentmotion_ai_AiNative_nativeOnGpu(jniEnv, null, handle).jni() }
    fun nativeCancel(handle: Long): Unit = jni { Java_app_absentmotion_ai_AiNative_nativeCancel(jniEnv, null, handle) }
    fun nativeClearCancel(handle: Long): Unit = jni { Java_app_absentmotion_ai_AiNative_nativeClearCancel(jniEnv, null, handle) }
    fun nativeClose(handle: Long): Unit = jni { Java_app_absentmotion_ai_AiNative_nativeClose(jniEnv, null, handle) }
    fun nativeUpscale(handle: Long, input: IntArray, width: Int, height: Int, netScale: Int, outScale: Int, tile: Int, overlap: Int, output: IntArray): Int = jni { Java_app_absentmotion_ai_AiNative_nativeUpscale(jniEnv, null, handle, i(input), width, height, netScale, outScale, tile, overlap, i(output)) }
    fun nativeCutout(handle: Long, bitmap: Bitmap, size: Int): Int = 0
    fun nativeInpaint(handle: Long, pixels: IntArray, mask: ByteArray, width: Int, height: Int, output: IntArray): Int = jni { Java_app_absentmotion_ai_AiNative_nativeInpaint(jniEnv, null, handle, i(pixels), b(mask), width, height, i(output)) }
    fun nativeInterpolate(handle: Long, first: IntArray, second: IntArray, width: Int, height: Int, t: Float, padding: Int, maxPixels: Int, output: IntArray): Int = jni { Java_app_absentmotion_ai_AiNative_nativeInterpolate(jniEnv, null, handle, i(first), i(second), width, height, t, padding, maxPixels, i(output)) }
    fun nativeOpenStrict(param: String, bin: String, checked: Boolean = false): Long = jni { Java_app_absentmotion_ai_AiNative_nativeOpenStrict(jniEnv, null, s(param), s(bin), checked.jni()) }
    fun nativeForward(handle: Long, input: FloatArray, shapes: IntArray, output: FloatArray, outShapes: IntArray): Int = jni { Java_app_absentmotion_ai_AiNative_nativeForward(jniEnv, null, handle, f(input), i(shapes), f(output), i(outShapes)) }
}
