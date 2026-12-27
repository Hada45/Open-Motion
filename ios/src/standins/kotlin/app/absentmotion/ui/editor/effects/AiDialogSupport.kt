package app.absentmotion.ui.editor.effects

import app.absentmotion.ios.fromSwift
import android.content.Desk
import android.os.Build
import app.absentmotion.R
import app.absentmotion.ai.AiDevice
import app.absentmotion.ai.AiEnhance
import app.absentmotion.ai.AiEstimate
import app.absentmotion.ai.AiModel
import app.absentmotion.ai.AiSmooth
import app.absentmotion.ai.AiTools
import app.absentmotion.ai.AiVerdict
import app.absentmotion.ai.EnhanceOptions
import app.absentmotion.ai.LONG_MATTE_SECONDS
import app.absentmotion.ai.MAX_MATTE_SECONDS
import app.absentmotion.ai.MAX_SMOOTH_FRAMES
import app.absentmotion.ai.aiEstimate
import app.absentmotion.ai.aiMarks
import app.absentmotion.ai.backgroundMark
import app.absentmotion.ai.AiKind
import app.absentmotion.ai.imageEstimateText
import app.absentmotion.ai.imageFits
import app.absentmotion.ai.matteBytes
import app.absentmotion.ai.matteSeconds
import app.absentmotion.ai.matteSize
import app.absentmotion.ai.model
import app.absentmotion.ai.smoothPlan
import app.absentmotion.ai.smoothSource
import app.absentmotion.export.DeviceCapabilities
import app.absentmotion.export.FrameInterpolation
import app.absentmotion.export.SmoothLevel
import app.absentmotion.export.formatBytes
import app.absentmotion.i18n.AppText
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.ui.onboarding.PhoneSpeed
import app.absentmotion.ui.onboarding.phoneCheckResult
import kotlin.math.roundToInt

class VideoSetupInfo(val orientation: Int, val tooLong: Boolean, val missingSize: Boolean, val frames: Int, val width: Int, val height: Int, val megabytes: Long, val long: Boolean)

class CutoutSetupInfo(val source: String?, val turn: Int, val bestInstalled: Boolean, val size: String, val cutBefore: Boolean)

class EnhanceSetupInfo(val known: Boolean, val image: Boolean, val fits: Boolean, val seconds: Double, val tooLong: Boolean, val missing: Long)

class SmoothSetupInfo(val missing: Boolean, val plan: app.absentmotion.ai.SmoothPlan?, val tooLong: Boolean, val tooLongSeconds: Boolean, val gmac: Double)

class SmoothHelpText(val speed: String?, val titles: List<String>, val lines: List<List<String>>)

object AiDialogSupport {
    private val context get() = Desk.context

    fun videoInfo(layer: Layer, scene: Scene, side: Int): VideoSetupInfo {
        val media = layer.mediaFill?.uri?.let(scene::media)
        val seconds = media?.let(layer::matteSeconds) ?: 0.0
        val frames = (seconds * (media?.fps ?: 30f)).roundToInt()
        val size = media?.let { matteSize(it.width, it.height, side) }
        return VideoSetupInfo(
            media?.orientation ?: 0, seconds > MAX_MATTE_SECONDS, size == null, frames, size?.first ?: 0, size?.second ?: 0,
            size?.let { matteBytes(seconds, it.first, it.second) / 1_000_000 + 1 } ?: 0L, seconds > LONG_MATTE_SECONDS,
        )
    }

    fun missingBytes(model: AiModel): Long = if (AiModel.revision >= 0 && model.installed(context)) 0L else model.bytes

    fun cutoutInfo(layer: Layer, scene: Scene): CutoutSetupInfo {
        val mark = layer.backgroundMark
        val source = mark?.original ?: layer.node["fillImage"]
        val turn = (source?.let(scene::media) ?: mark?.media)?.orientation ?: 0
        return CutoutSetupInfo(source, turn, AiModel.Cutout.installed(context), formatBytes(AiModel.Cutout.bytes), mark != null)
    }

    fun enhanceInfo(layer: Layer, scene: Scene, options: EnhanceOptions): EnhanceSetupInfo {
        val media = layer.mediaFill?.uri?.let(scene::media)
        val image = layer.mediaFill?.video == false
        val fits = media != null && if (image) imageFits(media.width, media.height, options) else options.mode.fits(media.width, media.height)
        val seconds = if (image) 0.0 else media?.let(layer::matteSeconds) ?: 0.0
        return EnhanceSetupInfo(media != null, image, fits, seconds, !image && seconds > MAX_MATTE_SECONDS, options.models.filterNot { it.installed(context) }.sumOf { it.bytes })
    }

    @Throws(Exception::class)
    suspend fun enhanceEstimate(layer: Layer, scene: Scene, options: EnhanceOptions, update: (String?, Boolean) -> Unit): Unit = fromSwift {
        update(null, false)
        val media = layer.mediaFill?.uri?.let(scene::media) ?: return@fromSwift
        val info = enhanceInfo(layer, scene, options)
        if (!options.usesAi || !info.fits) return@fromSwift
        val phone = AiDevice.phone(context)
        val gmac = (if (info.image) 1.0 else info.seconds * (media.fps ?: 30f)) * options.gmacPerFrame(media.width, media.height)
        fun shown(estimate: AiEstimate) = update(if (info.image) imageEstimateText(estimate) else estimate.text, estimate.verdict == AiVerdict.Cannot)
        shown(aiEstimate(phone, gmac, AiDevice.measured(options.model, phone.usesGpu)))
        AiDevice.benchmark(context, options.model)?.let { shown(aiEstimate(phone, gmac, it)) }
    }

    fun enhanceCap(options: EnhanceOptions, image: Boolean): String = if (image) AiEnhance.imageCapText(options) else AiEnhance.capText(options.mode)

    fun smoothInfo(layer: Layer, scene: Scene, smoothing: app.absentmotion.export.Smoothing): SmoothSetupInfo {
        val previous = layer.aiMarks.firstOrNull { it.kind == AiKind.Smooth }
        val media = previous?.media ?: layer.mediaFill?.uri?.let(scene::media)
        val plan = media?.let { smoothPlan(layer.smoothSource(previous), it, scene.fps, smoothing) }
        val ai = smoothing.method == FrameInterpolation.Ai
        val gmac = if (ai && plan != null && media != null) app.absentmotion.ai.AiSmooth.gmac(smoothing.level, plan.frames.toDouble(), media.width, media.height) else 0.0
        return SmoothSetupInfo(
            media == null, plan, plan != null && (plan.seconds > MAX_MATTE_SECONDS || plan.frames > MAX_SMOOTH_FRAMES),
            plan != null && plan.seconds > MAX_MATTE_SECONDS, gmac,
        )
    }

    fun smoothDownload(level: SmoothLevel): Boolean = !AiSmooth.installed(context, level)

    @Throws(Exception::class)
    suspend fun smoothEstimate(gmac: Double, level: SmoothLevel, update: (AiEstimate?) -> Unit): Unit = fromSwift {
        update(null)
        val phone = AiDevice.phone(context)
        update(aiEstimate(phone, gmac, AiDevice.measured(level.model, phone.usesGpu)))
        AiDevice.benchmark(context, level.model)?.let { update(aiEstimate(phone, gmac, it)) }
    }

    fun smoothNote(estimate: AiEstimate?, level: SmoothLevel): String {
        val download = if (AiModel.revision >= 0 && AiSmooth.installed(context, level)) null else AppText.get(R.string.ai_download_once, formatBytes(AiSmooth.downloadBytes(level)))
        val time = estimate?.text ?: AppText.get(R.string.ai_checking_phone)
        return listOfNotNull(time, download).joinToString("\n")
    }

    fun downloadText(bytes: Long): String = AppText.get(R.string.ai_download_once, formatBytes(bytes))

    @Throws(Exception::class)
    suspend fun smoothHelp(): SmoothHelpText = fromSwift {
        val capabilities = DeviceCapabilities.of(context)
        val report = capabilities.report.value ?: capabilities.load()
        val speed = report?.let { phoneCheckResult(it, if (Build.VERSION.SDK_INT >= 31) Build.VERSION.MEDIA_PERFORMANCE_CLASS else 0).speed }
        val name = when (speed) {
            PhoneSpeed.Fast -> R.string.onboarding_speed_fast
            PhoneSpeed.Good -> R.string.onboarding_speed_good
            PhoneSpeed.Basic -> R.string.onboarding_speed_basic
            null -> null
        }
        val titles = FrameInterpolation.entries.map { AppText.get(it.label) } + AppText.get(R.string.export_motion_blur)
        val lines = FrameInterpolation.entries.map { listOfNotNull(it.help, it.levels).map { id -> AppText.get(id) } } + listOf(listOf(AppText.get(R.string.export_motion_blur_help)))
        SmoothHelpText(name?.let { AppText.get(R.string.export_phone_speed, AppText.get(it)) }, titles, lines)
    }
}
