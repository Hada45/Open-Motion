package app.absentmotion.export

import app.absentmotion.i18n.AppText
import app.absentmotion.model.xmlBytes

import androidx.annotation.StringRes
import app.absentmotion.Feature
import app.absentmotion.R
import app.absentmotion.Tier
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.txt
import app.absentmotion.model.Scene
import app.absentmotion.model.mediaUris
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt

enum class ExportKind { Video, Package, Frame, FrameAs, Sequence, Gif, Xml, Audio }

val ExportMenuDefault: List<Pair<ExportKind, Boolean>> = listOf(ExportKind.Video, ExportKind.Audio, ExportKind.Package, ExportKind.Frame, ExportKind.FrameAs, ExportKind.Sequence, ExportKind.Gif, ExportKind.Xml).map { it to true }

fun exportMenu(text: String?): List<Pair<ExportKind, Boolean>> {
    val saved = text.orEmpty().split(',').mapNotNull { part -> ExportKind.entries.firstOrNull { it.name == part.removePrefix("-") }?.let { it to !part.startsWith("-") } }.distinctBy { it.first }
    val all = saved + ExportMenuDefault.filter { (kind, _) -> saved.none { it.first == kind } }
    return if (all.any { it.second }) all else ExportMenuDefault
}

fun exportMenuText(menu: List<Pair<ExportKind, Boolean>>): String = menu.joinToString(",") { (kind, on) -> if (on) kind.name else "-" + kind.name }

data class Resolution(val label: String, val shortSide: Int)

val VideoResolutions = listOf(
    Resolution("2160p (4k)", 2160), Resolution("1440p (QHD)", 1440), Resolution("1080p (FHD)", 1080),
    Resolution("720p (HD)", 720), Resolution("540p (SD)", 540), Resolution("360p", 360),
    Resolution("270p", 270), Resolution("180p", 180),
)

val GifResolutions = VideoResolutions.filter { it.shortSide <= 720 }
val VideoFrameRates = listOf(10, 15, 24, 25, 30, 48, 50, 60)
val GifFrameRates = listOf(5, 10, 12, 15, 20, 25, 30)

enum class Codec(val label: String, val mime: String, val bitsVsH264: Double) {
    H264("H.264/AVC", "video/avc", 1.0),
    Hevc("H.265/HEVC", "video/hevc", 0.6),
    Av1("AV1", "video/av01", 0.5),
    Vp9("VP9", "video/x-vnd.on2.vp9", 0.65),
    Apv("APV", "video/apv", 8.0),
    ProRes("ProRes 4444", "video/prores", 56.0),
}

enum class Container(val label: String, val ext: String, val mime: String) {
    Mp4("MP4", "mp4", "video/mp4"),
    Mov("MOV", "mov", "video/quicktime"),
    WebM("WebM", "webm", "video/webm"),
    Mkv("MKV", "mkv", "video/x-matroska"),
}

enum class AudioCodec(val label: String, val mime: String) {
    Aac("AAC", "audio/mp4a-latm"),
    Opus("Opus", "audio/opus"),
    Pcm("PCM", "audio/raw"),
}

data class AudioSettings(
    val codec: AudioCodec = AudioCodec.Aac,
    val bitrateKbps: Int = 128,
    val sampleRate: Int = 44100,
    val channels: Int = 2,
    val even: Boolean = false,
) {
    val effectiveRate: Int get() = if (codec == AudioCodec.Opus) 48000 else sampleRate
}

val AudioBitratesKbps = listOf(64, 96, 128, 160, 192, 256, 320)
val AudioSampleRates = listOf(44100, 48000)

enum class AudioFormat(@StringRes val label: Int, val ext: String, val mime: String, val lossless: Boolean) {
    Wav16(R.string.export_audio_wav16, "wav", "audio/x-wav", true),
    Wav24(R.string.export_audio_wav24, "wav", "audio/x-wav", true),
    Flac(R.string.export_audio_flac, "flac", "audio/flac", true),
    M4a(R.string.export_audio_m4a, "m4a", "audio/mp4", false),
    Ogg(R.string.export_audio_ogg, "ogg", "audio/ogg", false),
    Mp3(R.string.export_audio_mp3, "mp3", "audio/mpeg", false),
    Flac24(R.string.export_audio_flac24, "flac", "audio/flac", true),
}

fun videoCodecsFor(container: Container): List<Codec> = when (container) {
    Container.Mp4 -> listOf(Codec.H264, Codec.Hevc, Codec.Av1, Codec.Apv)
    Container.Mov -> listOf(Codec.H264, Codec.Hevc, Codec.ProRes)
    Container.WebM -> listOf(Codec.Vp9, Codec.Av1)
    Container.Mkv -> listOf(Codec.H264, Codec.Hevc, Codec.Av1, Codec.Vp9)
}

fun canBeClear(container: Container, codec: Codec): Boolean = codec == Codec.ProRes || container == Container.WebM && codec == Codec.Vp9

fun audioCodecsFor(container: Container): List<AudioCodec> = when (container) {
    Container.Mp4 -> listOf(AudioCodec.Aac)
    Container.Mov -> listOf(AudioCodec.Pcm, AudioCodec.Aac)
    Container.WebM -> listOf(AudioCodec.Opus)
    Container.Mkv -> listOf(AudioCodec.Aac, AudioCodec.Opus)
}

fun platformAndroid(container: Container, codec: Codec): Int = when {
    container != Container.Mp4 && container != Container.Mov -> 0
    codec == Codec.Av1 -> 34
    codec == Codec.Apv -> 36
    else -> 0
}

private fun androidName(sdk: Int): String = when (sdk) { 29 -> "10"; 34 -> "14"; 36 -> "16"; else -> sdk.toString() }

fun containersFor(codec: Codec, sdk: Int = Int.MAX_VALUE): List<Container> = Container.entries.filter { codec in videoCodecsFor(it) && sdk >= platformAndroid(it, codec) }

fun formatProblem(s: ExportSettings, hasAudio: Boolean, sdk: Int = Int.MAX_VALUE): UiText? = when {
    s.codec !in videoCodecsFor(s.container) -> txt(R.string.export_problem_container_video, s.container.label, s.codec.label)
    sdk < platformAndroid(s.container, s.codec) -> txt(R.string.export_problem_android, s.container.label, s.codec.label, androidName(platformAndroid(s.container, s.codec)))
    hasAudio && s.audio.codec !in audioCodecsFor(s.container) -> txt(R.string.export_problem_container_audio, s.container.label, s.audio.codec.label)
    s.audio.bitrateKbps !in 32..512 -> txt(R.string.export_problem_audio_bitrate)
    s.audio.channels !in 1..2 -> txt(R.string.export_problem_audio_channels)
    s.audio.sampleRate !in AudioSampleRates -> txt(R.string.export_problem_audio_rate)
    else -> null
}

fun audioFormatProblem(format: AudioFormat, sdk: Int): UiText? =
    if (format == AudioFormat.Ogg && sdk < 29) txt(R.string.export_problem_android, "Ogg", AudioCodec.Opus.label, androidName(29)) else null

fun imageProblem(kind: ImageKind, sdk: Int): UiText? = if (kind == ImageKind.WebpLossless && sdk < 29) txt(R.string.export_reason_webp_lossless) else null

internal fun turnsToLandscape(width: Int, height: Int, container: Container, hardwarePortrait: Boolean, hardwareLandscape: Boolean, canTurn: Boolean): Boolean =
    canTurn && width < height && (container == Container.Mp4 || container == Container.Mov) && !hardwarePortrait && hardwareLandscape

internal fun stillFits(width: Int, height: Int, heapBytes: Long = Runtime.getRuntime().maxMemory()): Boolean =
    width > 0 && height > 0 && width.toLong() * height * 4 <= heapBytes / 2

fun ExportSettings.fixedFormat(sdk: Int = Int.MAX_VALUE): ExportSettings {
    val container = if (codec in videoCodecsFor(container) && sdk >= platformAndroid(container, codec)) container else containersFor(codec, sdk).firstOrNull() ?: container.takeIf { codec in videoCodecsFor(it) } ?: Container.Mp4
    val audioCodec = if (audio.codec in audioCodecsFor(container)) audio.codec else audioCodecsFor(container).first()
    return copy(container = container, audio = audio.copy(codec = audioCodec))
}

enum class ImageKind(@StringRes val label: Int, val ext: String, val mime: String, val alpha: Boolean, val lossy: Boolean, val bytesPerPixel: Double) {
    Png(R.string.export_image_png, "png", "image/png", true, false, 0.8),
    Jpeg(R.string.export_image_jpeg, "jpg", "image/jpeg", false, true, 0.2),
    Webp(R.string.export_image_webp, "webp", "image/webp", true, true, 0.12),
    WebpLossless(R.string.export_image_webp_lossless, "webp", "image/webp", true, false, 0.5),
    Bmp(R.string.export_image_bmp, "bmp", "image/bmp", false, false, 3.0),
}

fun frameTitle(image: ImageKind): String = AppText.get(R.string.export_kind_frame_png).replace("PNG", AppText.get(image.label).substringBefore(' '))

val ImageQualities = listOf(50, 70, 85, 95, 100)
const val BackgroundWhite = 0xFFFFFFFF.toInt()
const val BackgroundBlack = 0xFF000000.toInt()

enum class FrameInterpolation(@StringRes val label: Int, @StringRes val help: Int, @StringRes val levels: Int?) {
    Off(R.string.export_interpolation_off, R.string.export_interpolation_off_help, null),
    Blend(R.string.export_interpolation_blend, R.string.export_interpolation_blend_help, R.string.export_interpolation_blend_levels),
    Flow(R.string.export_interpolation_flow, R.string.export_interpolation_flow_help, R.string.export_interpolation_flow_levels),
    Ai(R.string.export_interpolation_ai, R.string.export_interpolation_ai_help, R.string.export_interpolation_ai_levels),
}

enum class SmoothLevel(@StringRes val label: Int) {
    Low(R.string.export_level_low), Medium(R.string.export_level_medium), High(R.string.export_level_high)
}

enum class MotionBlur(@StringRes val label: Int, val shutter: Float) {
    Off(R.string.export_interpolation_off, 0f), Low(R.string.export_level_low, 90f), Medium(R.string.export_level_medium, 180f), High(R.string.export_level_high, 360f)
}

private val SlowMotion = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 1f)

data class Smoothing(
    val method: FrameInterpolation = FrameInterpolation.Off,
    val level: SmoothLevel = SmoothLevel.Medium,
    val blur: MotionBlur = MotionBlur.Off,
    val blurScale: Float = 1f,
    val slow: Boolean = false,
) {
    val active: Boolean get() = method != FrameInterpolation.Off || blur != MotionBlur.Off
    @get:StringRes val label: Int get() = if (method != FrameInterpolation.Off) method.label else R.string.export_motion_blur

    fun flowParams(medium: FloatArray): FloatArray = when {
        slow -> SlowMotion
        method != FrameInterpolation.Flow -> medium
        level == SmoothLevel.Low -> floatArrayOf(8f, 4f, 4f, 1f, 0.15f, 4f)
        level == SmoothLevel.High && Tier.runs(Feature.FlowHigh) -> floatArrayOf(2f, 6f, 8f, 2f, 0.15f, 4f)
        else -> medium.copyOf().also { it[3] = maxOf(it[3], 2f) }
    }
}

data class ExportSettings(
    val shortSide: Int,
    val fps: Int,
    val codec: Codec = Codec.H264,
    val quality: Float = 0.5f,
    val image: ImageKind = ImageKind.Png,
    val imageQuality: Int = 95,
    val background: Int = BackgroundWhite,
    val interpolation: FrameInterpolation = FrameInterpolation.Off,
    val container: Container = Container.Mp4,
    val audio: AudioSettings = AudioSettings(),
    val audioFormat: AudioFormat = AudioFormat.M4a,
    val interpolationLevel: SmoothLevel = SmoothLevel.Medium,
    val motionBlur: MotionBlur = MotionBlur.Off,
    val bitrate: Int = 0,
    val hardwareInterpolation: Boolean = false,
    val transparent: Boolean = false,
) {
    val smoothing: Smoothing get() = Smoothing(interpolation, interpolationLevel, motionBlur)
    val clear: Boolean get() = transparent && canBeClear(container, codec)
}

fun defaultSettings(kind: ExportKind, scene: Scene): ExportSettings = when (kind) {
    ExportKind.Video -> ExportSettings(
        VideoResolutions.firstOrNull { it.shortSide <= minOf(scene.width, scene.height) }?.shortSide ?: VideoResolutions.last().shortSide,
        scene.fps,
    )
    ExportKind.Gif -> ExportSettings(360, 15)
    ExportKind.FrameAs -> ExportSettings(360, 30, image = ImageKind.Jpeg)
    else -> ExportSettings(360, 30)
}

fun resolutionLabel(shortSide: Int): String = VideoResolutions.firstOrNull { it.shortSide == shortSide }?.label ?: "${shortSide}p"

fun exportSize(scene: Scene, shortSide: Int, even: Boolean): Pair<Int, Int> {
    val scale = shortSide.toFloat() / minOf(scene.width, scene.height).coerceAtLeast(1)
    fun side(v: Int) = (v * scale).roundToInt().let { if (even) (it + 1) and 1.inv() else it }.coerceAtLeast(2)
    return side(scene.width) to side(scene.height)
}

fun frameCount(scene: Scene, fps: Int): Int =
    if (fps == scene.fps) scene.frameAt(scene.exportUntil) - scene.frameAt(scene.exportFrom) + 1 else ((scene.exportMs.toLong() * fps + 999) / 1000).toInt().coerceAtLeast(1)

fun gifFrameCount(scene: Scene, fps: Int): Int = gifFrameCount(frameCount(scene, fps), fps)

fun frameTimeMs(scene: Scene, fps: Int, index: Int): Int =
    if (fps == scene.fps) scene.frameStart(scene.frameAt(scene.exportFrom) + index) else scene.exportFrom + (index * 1000L / fps).toInt()

fun sequenceFrameName(index: Int, ext: String): String = String.format(Locale.ROOT, "frame_%05d.%s", index + 1, ext)

fun videoBitrate(width: Int, height: Int, s: ExportSettings): Int {
    if (s.bitrate > 0) return s.bitrate
    val bitsPerPixel = 0.03 * 10.0.pow(s.quality.coerceIn(0f, 1f).toDouble()) * s.codec.bitsVsH264
    return (width.toDouble() * height * s.fps * bitsPerPixel).coerceAtMost(Int.MAX_VALUE.toDouble()).roundToInt()
}

fun soleVideo(scene: Scene): String? {
    val videos = ArrayList<app.absentmotion.model.XmlNode>()
    fun walk(n: app.absentmotion.model.XmlNode) {
        if (n.name == "media") return
        if (n["fillVideo"] != null) videos += n
        n.children.forEach(::walk)
    }
    walk(scene.node)
    val only = app.absentmotion.model.Layer(videos.singleOrNull() ?: return null)
    return only.node["fillVideo"]?.takeIf { (only.endTime - only.startTime + 1) * 10L >= (scene.totalTime + 1) * 9L }
}

fun videoBitrate(width: Int, height: Int, s: ExportSettings, bitrates: IntRange?): Int =
    videoBitrate(width, height, s).let { rate -> bitrates?.takeIf { it.last > 0 }?.let { rate.coerceIn(it) } ?: rate }

fun audioRate(s: ExportSettings): Int = if (s.audioFormat == AudioFormat.Ogg) 48000 else s.audio.sampleRate

fun audioBytesPerSecond(s: ExportSettings): Double = when (s.audioFormat) {
    AudioFormat.Wav16 -> s.audio.sampleRate * s.audio.channels * 2.0
    AudioFormat.Wav24 -> s.audio.sampleRate * s.audio.channels * 3.0
    AudioFormat.Flac -> s.audio.sampleRate * s.audio.channels * 2.0 * 0.6
    AudioFormat.Flac24 -> s.audio.sampleRate * s.audio.channels * 3.0 * 0.6
    AudioFormat.M4a, AudioFormat.Ogg, AudioFormat.Mp3 -> s.audio.bitrateKbps * 125.0
}

const val GifBytesPerPixel = 0.6

fun optionNote(kind: ExportKind, scene: Scene, s: ExportSettings): UiText? = when (kind) {
    ExportKind.Video -> txt(R.string.export_note_video, s.container.label, if (s.codec == Codec.H264) "" else s.codec.shortName + " ", resolutionLabel(s.shortSide), "${s.fps}")
    ExportKind.Sequence -> txt(R.string.export_note_sequence, txt(s.image.label), resolutionLabel(s.shortSide), "${s.fps}")
    ExportKind.Gif -> exportSize(scene, s.shortSide, false).let { txt(R.string.export_note_gif, "${it.first}", "${it.second}", "${s.fps}") }
    ExportKind.Package -> txt(R.string.export_note_package)
    ExportKind.Xml -> txt(R.string.export_note_xml)
    ExportKind.Audio -> audioOnlySummary(s)
    ExportKind.Frame -> null
    ExportKind.FrameAs -> if (s.image.lossy) txt(R.string.export_note_image_quality, txt(s.image.label), "${s.imageQuality}") else txt(s.image.label)
}

fun estimateBytes(kind: ExportKind, scene: Scene, s: ExportSettings, hasAudio: Boolean, bitrates: IntRange? = null): Long {
    val seconds = scene.exportMs / 1000.0
    val frames = frameCount(scene, s.fps)
    return when (kind) {
        ExportKind.Video -> exportSize(scene, s.shortSide, true).let {
            (videoBitrate(it.first, it.second, s, bitrates) / 8.0 * seconds).toLong() + audioTrackBytes(scene, s, hasAudio)
        }
        ExportKind.Gif -> exportSize(scene, s.shortSide, false).let { it.first.toLong() * it.second * gifFrameCount(frames, s.fps) * GifBytesPerPixel }.toLong()
        ExportKind.Sequence -> exportSize(scene, s.shortSide, false).let {
            (it.first.toLong() * it.second * frames * s.image.bytesPerPixel)
        }.toLong()
        ExportKind.Frame -> (scene.width.toLong() * scene.height * ImageKind.Png.bytesPerPixel).toLong()
        ExportKind.FrameAs -> (scene.width.toLong() * scene.height * s.image.bytesPerPixel).toLong()
        ExportKind.Xml -> scene.withoutHome().savedNode().xmlBytes()
        ExportKind.Audio -> (audioBytesPerSecond(s) * seconds).toLong() + 4096
        ExportKind.Package -> scene.savedNode().xmlBytes() + scene.packageBytes()
    }
}

fun formatBytes(bytes: Long): String {
    fun f(v: Double, unit: String) = (if (v >= 10) String.format(Locale.ROOT, "%.0f", v) else String.format(Locale.ROOT, "%.1f", v).removeSuffix(".0")) + unit
    return when {
        bytes < 1024 -> "${bytes.coerceAtLeast(0)}B"
        bytes < 1024L * 1024 - 512 -> f(bytes / 1024.0, "KB")
        bytes < 1024L * 1024 * 1024 - 512L * 1024 -> f(bytes / (1024.0 * 1024), "MB")
        else -> f(bytes / (1024.0 * 1024 * 1024), "GB")
    }
}

internal const val SafeNameChars = "_-.+, &'()!@"

fun safeName(title: String): String =
    title.filter { it.isLetterOrDigit() || it in SafeNameChars }.trim().ifEmpty { "Project" }
