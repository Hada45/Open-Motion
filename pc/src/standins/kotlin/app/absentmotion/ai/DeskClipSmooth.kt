package app.absentmotion.ai

import android.content.Context
import android.net.Uri
import app.absentmotion.R
import app.absentmotion.engine.EngineThread
import app.absentmotion.export.Smoothing
import app.absentmotion.export.frameCount
import app.absentmotion.export.frameTimeMs
import app.absentmotion.i18n.AppText
import app.absentmotion.library.openableUri
import app.absentmotion.media.FrameSinkSpec
import app.absentmotion.media.MediaEngine
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.fpsText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.io.OutputStream
import java.util.Locale

private suspend fun EngineThread.ExportSession.writeStills(scene: Scene, fps: Int, frames: Int, width: Int, height: Int, output: OutputStream, progress: AiProgress) = coroutineScope {
    val drawn = Channel<ByteArray>(1)
    val writer = launch(Dispatchers.IO) { for (pixels in drawn) app.absentmotion.platform.withAutoReleasePool { output.write(pixels) } }
    for (index in 0 until frames) {
        ensureActive()
        drawn.send(checkNotNull(still(frameTimeMs(scene, fps, index), width, height)) { AppText.get(R.string.ai_unable_to_process) })
        progress(0.98f * (index + 1) / frames, AppText.get(R.string.smooth_frame, (index + 1).toString(), frames.toString()))
    }
    drawn.close()
    writer.join()
}

internal suspend fun desktopClipSmooth(context: Context, layer: Layer, media: MediaDeclaration, projectFps: Int, smoothing: Smoothing,
                                       providedEngine: EngineThread? = null, progress: AiProgress): AiMedia {
    val fill = checkNotNull(layer.mediaFill?.takeIf { it.video }) { AppText.get(R.string.ai_select_video_layer) }
    val plan = checkNotNull(smoothPlan(layer, media, projectFps, smoothing)) { AppText.get(R.string.smooth_nothing) }
    check(plan.seconds <= MAX_MATTE_SECONDS) { AppText.get(R.string.ai_clip_too_long, (MAX_MATTE_SECONDS / 60).toString()) }
    check(plan.frames <= MAX_SMOOTH_FRAMES) { AppText.get(R.string.smooth_too_many_frames, MAX_SMOOTH_FRAMES.toString()) }
    check(plan.width.toLong() * plan.height <= 16_000_000L) { AppText.get(R.string.ai_unable_to_process) }
    val input = Uri.parse(openableUri(fill.uri)).toFile() ?: error(AppText.get(R.string.ai_unable_to_process))
    val start = String.format(Locale.US, "%.6f", plan.fromMs / 1000.0)
    val span = String.format(Locale.US, "%.6f", plan.seconds)
    val file = aiFile(context, "mp4")
    check(file.parentFile!!.usableSpace >= plan.bytes * 2) { AppText.get(R.string.ai_not_enough_storage, (plan.bytes * 2 / 1_000_000).toString()) }
    val scene = smoothScene(fill, media, plan)
    val frames = minOf(plan.frames, frameCount(scene, plan.fps))
    val engine = providedEngine ?: EngineThread(0xff000000.toInt(), context)
    var success = false
    try {
        progress(0f, AppText.get(R.string.ai_preparing))
        val sink = MediaEngine.current.frameSink(file, FrameSinkSpec(plan.width, plan.height, "rgba", "${plan.fps}", null, input, start, span, span))
        try {
            val output = sink.output.buffered(1 shl 20)
            engine.exportSession(scene, smoothing.copy(blurScale = plan.blurScale), plan.fps) { writeStills(scene, plan.fps, frames, plan.width, plan.height, output, progress) }
            output.flush()
            check(runInterruptible(Dispatchers.IO) { sink.finish() }) { AppText.get(R.string.ai_unable_to_process) }
        } finally { sink.close() }
        progress(0.99f, AppText.get(R.string.smooth_saving))
        success = true
        return aiMedia(context, file, "video/mp4", mapOf("width" to "${plan.width}", "height" to "${plan.height}", "duration" to "${(plan.seconds * 1_000_000).toLong()}",
            "fps" to fpsText(plan.fps.toFloat()), "orientation" to "${media.orientation}"))
    } finally {
        if (providedEngine == null) engine.close()
        if (!success) file.delete()
    }
}

internal suspend fun desktopSlowmo(
    context: Context,
    uri: String,
    media: MediaDeclaration,
    fromMs: Int,
    spanMs: Int,
    options: SlowmoOptions,
    upright: Boolean,
    providedEngine: EngineThread? = null,
    progress: AiProgress,
): AiMedia {
    val plan = checkNotNull(slowmoPlan(media.width, media.height, media.orientation, fromMs, spanMs, options, upright)) { AppText.get(R.string.ai_unable_to_process) }
    check(plan.outputSeconds <= MAX_MATTE_SECONDS) { AppText.get(R.string.ai_clip_too_long, (MAX_MATTE_SECONDS / 60).toString()) }
    check(plan.frames <= MAX_SMOOTH_FRAMES) { AppText.get(R.string.smooth_too_many_frames, MAX_SMOOTH_FRAMES.toString()) }
    check(plan.width.toLong() * plan.height <= 16_000_000L) { AppText.get(R.string.ai_unable_to_process) }
    val file = aiFile(context, "mp4")
    check(file.parentFile!!.usableSpace >= plan.bytes * 2) { AppText.get(R.string.ai_not_enough_storage, (plan.bytes * 2 / 1_000_000).toString()) }
    val scene = slowmoScene(uri, media, plan)
    val frames = minOf(plan.frames, frameCount(scene, plan.fps))
    val engine = providedEngine ?: EngineThread(0xff000000.toInt(), context)
    var success = false
    try {
        progress(0f, AppText.get(R.string.ai_preparing))
        val sink = MediaEngine.current.frameSink(file, FrameSinkSpec(plan.width, plan.height, "rgba", "${plan.fps}", null, null, null, null, null))
        try {
            val output = sink.output.buffered(1 shl 20)
            engine.exportSession(scene, options.smoothing, plan.fps) { writeStills(scene, plan.fps, frames, plan.width, plan.height, output, progress) }
            output.flush()
            check(runInterruptible(Dispatchers.IO) { sink.finish() }) { AppText.get(R.string.ai_unable_to_process) }
        } finally { sink.close() }
        progress(0.99f, AppText.get(R.string.smooth_saving))
        success = true
        return aiMedia(context, file, "video/mp4", mapOf(
            "width" to "${plan.width}", "height" to "${plan.height}",
            "duration" to "${(plan.outputSeconds * 1_000_000).toLong()}",
            "fps" to fpsText(plan.fps.toFloat()),
            "orientation" to "${if (upright) 0 else media.orientation}",
        ))
    } finally {
        if (providedEngine == null) engine.close()
        if (!success) file.delete()
    }
}
