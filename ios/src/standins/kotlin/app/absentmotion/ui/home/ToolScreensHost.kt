package app.absentmotion.ui.home

import app.absentmotion.ios.fromSwift
import android.content.Desk
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.R
import app.absentmotion.ai.AiDevice
import app.absentmotion.ai.AiEnhance
import app.absentmotion.ai.EnhanceOptions
import app.absentmotion.ai.aiEstimate
import app.absentmotion.ai.imageEstimateText
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.XmlNode
import app.absentmotion.tools.AudioJob
import app.absentmotion.tools.Compressed
import app.absentmotion.tools.GifJob
import app.absentmotion.tools.MergeClip
import app.absentmotion.tools.MergeJob
import app.absentmotion.tools.PictureFormat
import app.absentmotion.tools.PickedMedia
import app.absentmotion.tools.PictureJob
import app.absentmotion.tools.TrimJob
import app.absentmotion.tools.VideoJob
import app.absentmotion.tools.compressFolder
import app.absentmotion.tools.compressPicture
import app.absentmotion.tools.compressVideo
import app.absentmotion.tools.convertPicture
import app.absentmotion.tools.extractAudio
import app.absentmotion.tools.makeGif
import app.absentmotion.tools.mergeVideos
import app.absentmotion.tools.outputName
import app.absentmotion.tools.trimVideo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CompressRun {
    var retry by mutableStateOf(false)
}

fun startCompress(work: ToolWork, run: CompressRun, media: PickedMedia, video: VideoJob?, picture: PictureJob?) {
    val context = Desk.context
    run.retry = false
    work.start { progress ->
        try {
            if (video != null) compressVideo(context, media, video) { fraction, retry ->
                if (run.retry != retry) run.retry = retry
                progress(fraction)
            } else compressPicture(context, media, checkNotNull(picture))
        } catch (e: OutOfMemoryError) {
            throw IllegalStateException(context.getString(R.string.compress_too_big))
        }
    }
}

fun startTrim(work: ToolWork, media: PickedMedia, job: TrimJob) = work.start { progress -> trimVideo(Desk.context, media, job, progress) }

fun startExtract(work: ToolWork, media: PickedMedia, jobs: List<AudioJob>) = work.start { progress -> extractAudio(Desk.context, media, jobs, progress) }

fun startGif(work: ToolWork, media: PickedMedia, job: GifJob) = work.start { progress -> makeGif(Desk.context, media, job, progress) }

fun startMerge(work: ToolWork, clips: List<MergeClip>, job: MergeJob) = work.start { progress -> mergeVideos(Desk.context, clips, job, progress) }

fun startConvert(work: ToolWork, media: PickedMedia, to: PictureFormat) = work.start { progress -> convertPicture(Desk.context, media, to, progress) }

fun startEnhance(work: ToolWork, media: PickedMedia, chosen: EnhanceOptions) {
    val context = Desk.context
    work.start { report ->
        withContext(Dispatchers.IO) {
            for (model in chosen.models) if (!model.installed(context)) model.download(context) { report(it * 0.1f) }
            val declaration = MediaDeclaration(XmlNode("media", mapOf("uri" to media.uri.toString(), "width" to "${media.source.width}", "height" to "${media.source.height}", "orientation" to "${media.rotation}")))
            val output = AiEnhance.image(context, media.uri.toString(), declaration, chosen, { fraction, _ -> withContext(Dispatchers.Main) { report(0.1f + fraction * 0.9f) } }, upright = true)
            try {
                val target = java.io.File(compressFolder(context).apply { mkdirs() }, outputName(media, "png", "enhanced"))
                output.file.copyTo(target, overwrite = true)
                Compressed(target, "image/png", false)
            } finally { output.file.delete() }
        }
    }
}

fun enhanceMissingBytes(options: EnhanceOptions): Long = options.models.filterNot { it.installed(Desk.context) }.sumOf { it.bytes }

@Throws(Exception::class)
suspend fun enhanceEstimate(options: EnhanceOptions, width: Int, height: Int, set: (String) -> Unit): Unit = fromSwift {
    val context = Desk.context
    val phone = AiDevice.phone(context)
    val gmac = options.gmacPerFrame(width, height)
    set(imageEstimateText(aiEstimate(phone, gmac, AiDevice.measured(options.model, phone.usesGpu))))
    AiDevice.benchmark(context, options.model)?.let { set(imageEstimateText(aiEstimate(phone, gmac, it))) }
}

fun collectToolHaptics(scope: kotlinx.coroutines.CoroutineScope, play: (Int) -> Unit): kotlinx.coroutines.Job = scope.launch {
    app.absentmotion.tools.custom.ToolEffects.haptics.collect {
        play(when (it) {
            androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick -> 0
            androidx.compose.ui.hapticfeedback.HapticFeedbackType.ContextClick -> 1
            androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress -> 2
            else -> 3
        })
    }
}

fun defaultCustom() = app.absentmotion.tools.CustomChoice()

fun defaultGif() = app.absentmotion.tools.GifChoice()

fun defaultExtract() = app.absentmotion.tools.ExtractChoice()

fun defaultEnhance() = EnhanceOptions(max = app.absentmotion.platform.PlatformFeatures.desktop)

fun listTools(): List<app.absentmotion.tools.custom.InstalledTool> = runCatching { app.absentmotion.tools.custom.ToolStore(Desk.context).list() }.getOrDefault(emptyList())

@Throws(Exception::class)
suspend fun installTool(review: app.absentmotion.tools.custom.Review): app.absentmotion.tools.custom.InstalledTool =
    fromSwift(kotlinx.coroutines.Dispatchers.IO) { app.absentmotion.tools.custom.installTool(Desk.context, review) }

@Throws(Exception::class)
suspend fun runUserTool(
    stop: app.absentmotion.ios.SwiftStop, tool: app.absentmotion.tools.custom.InstalledTool, values: Map<String, Any?>,
    project: app.absentmotion.tools.custom.ToolProject?, progress: (Float) -> Unit, status: (String) -> Unit,
): app.absentmotion.tools.custom.ToolEnd = fromSwift(stop.job) {
    app.absentmotion.tools.custom.runTool(Desk.context, tool, app.absentmotion.tools.custom.ToolStore(Desk.context), values, project, progress, status)
}

@Throws(Exception::class)
suspend fun downloadToolModel(
    stop: app.absentmotion.ios.SwiftStop, tool: app.absentmotion.tools.custom.InstalledTool, model: app.absentmotion.tools.custom.ToolModel, progress: (Float) -> Unit,
): Unit = fromSwift(stop.job) { app.absentmotion.tools.custom.toolModelDownload(Desk.context, tool, model, progress) }

@Throws(Exception::class)
suspend fun setToolEnabled(tool: app.absentmotion.tools.custom.InstalledTool, on: Boolean) =
    fromSwift(kotlinx.coroutines.Dispatchers.IO) { app.absentmotion.tools.custom.ToolStore(Desk.context).setEnabled(tool, on) }

@Throws(Exception::class)
suspend fun deleteTool(tool: app.absentmotion.tools.custom.InstalledTool) =
    fromSwift(kotlinx.coroutines.Dispatchers.IO) { app.absentmotion.tools.custom.removeTool(Desk.context, app.absentmotion.tools.custom.ToolStore(Desk.context), tool) }

@Throws(Exception::class)
suspend fun saveToolSettings(tool: app.absentmotion.tools.custom.InstalledTool, values: Map<String, Any?>) =
    fromSwift(kotlinx.coroutines.Dispatchers.IO) { app.absentmotion.tools.custom.ToolSettings.save(Desk.context, tool, values) }

fun trimCopies(job: TrimJob): Boolean = job.copy

fun mergeCopies(job: MergeJob): Boolean = job.copy
