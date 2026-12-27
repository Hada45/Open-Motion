@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.absentmotion.tools

import app.absentmotion.R
import app.absentmotion.ios.IosHost
import app.absentmotion.ios.IosOs
import app.absentmotion.ios.engine.am_python_run
import app.absentmotion.ios.engine.am_python_start
import app.absentmotion.media.FfampNative
import java.io.File
import kotlinx.cinterop.*
import platform.CoreMedia.kCMVideoCodecType_AV1
import platform.CoreMedia.kCMVideoCodecType_VP9
import platform.Foundation.NSBundle
import platform.posix.malloc
import platform.posix.memcpy

private fun answer(request: CPointer<ByteVar>?): CPointer<ByteVar>? = try {
    val bytes = PyEngine.call(request!!.toKString().encodeToByteArray())
    malloc((bytes.size + 1).convert())?.reinterpret<ByteVar>()?.also { out ->
        if (bytes.isNotEmpty()) bytes.usePinned { memcpy(out, it.addressOf(0), bytes.size.convert()) }
        out[bytes.size] = 0
    }
} catch (_: Throwable) {
    null
}

object PyJni {
    fun nativeStart(libs: Array<String>, home: String): String? = memScoped {
        val problem = allocArray<ByteVar>(512)
        val bytecode = File(IosOs.cacheDir, "python").path
        if (am_python_start(libs.last(), home, NSBundle.mainBundle.executablePath, bytecode, staticCFunction(::answer), problem, 512) == 0) null else problem.toKString()
    }

    fun nativeRun(code: String): Int = am_python_run(code)
}

val iosPython: BundledPython by lazy {
    val opens = mapOf(VideoCodec.Vp9 to kCMVideoCodecType_VP9, VideoCodec.Av1 to kCMVideoCodecType_AV1).filterValues { IosHost.native?.opensVideo(it.toInt()) == true }.keys
    BundledPython(
        File(IosOs.bundle, "Frameworks/Python.framework/Python"), File(IosOs.bundle, "python"), File(IosOs.bundle, "python/cacert.pem"),
        opens = { it != VideoCodec.Vp8 && it != VideoCodec.Vp9 && it != VideoCodec.Av1 || it in opens }, join = ::joined,
    )
}

private fun joined(files: List<File>, plan: Plan, mode: SaveMode): File {
    val first = files.first()
    val out = File(first.parentFile, first.nameWithoutExtension + "-joined." + if (mode == SaveMode.AudioOnly) "m4a" else if (plan.webm) "webm" else "mp4")
    val problem = when {
        files.size > 1 -> FfampNative.merge(first.path, files[1].path, out.path)
        mode == SaveMode.AudioOnly -> {
            val copied = first.extension.lowercase() in setOf("m4a", "mp4") && FfampNative.extractAudio(first.path, out.path, 1, 0) { true } == null
            if (copied) null else FfampNative.extractAudio(first.path, out.path, 2, 192_000) { true }
        }
        mode == SaveMode.VideoOnly && plan.video?.hasAudio == true -> FfampNative.stripAudio(first.path, out.path)
        else -> FfampNative.rewrap(first.path, out.path)
    }
    if (problem != null || out.length() == 0L) throw DownloadProblem(R.string.downloader_error_save, problem ?: "empty file")
    return out
}
