package app.absentmotion.export

import android.content.Context
import app.absentmotion.model.Scene
import org.json.JSONObject

class ExportPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("export_settings", Context.MODE_PRIVATE)

    fun load(kind: ExportKind, scene: Scene): ExportSettings {
        val fallback = defaultSettings(kind, scene)
        val saved = prefs.getString(kind.name, null)?.let { runCatching { settingsFromJson(JSONObject(it), fallback) }.getOrNull() } ?: return fallback
        return forScene(kind, saved, fallback)
    }

    fun save(kind: ExportKind, settings: ExportSettings) {
        prefs.edit().putString(kind.name, settingsToJson(settings).toString()).apply()
    }
}

internal fun forScene(kind: ExportKind, saved: ExportSettings, fallback: ExportSettings): ExportSettings =
    if (kind != ExportKind.Video) saved else saved.copy(shortSide = minOf(saved.shortSide, fallback.shortSide), fps = fallback.fps)

internal fun settingsToJson(s: ExportSettings): JSONObject = JSONObject()
    .put("shortSide", s.shortSide).put("fps", s.fps).put("codec", s.codec.name).put("quality", s.quality.toDouble())
    .put("image", s.image.name).put("imageQuality", s.imageQuality).put("background", s.background)
    .put("interpolation", s.interpolation.name).put("container", s.container.name).put("audioFormat", s.audioFormat.name)
    .put("audioCodec", s.audio.codec.name).put("audioKbps", s.audio.bitrateKbps).put("audioRate", s.audio.sampleRate)
    .put("audioChannels", s.audio.channels).put("audioEven", s.audio.even).put("interpolationLevel", s.interpolationLevel.name).put("motionBlur", s.motionBlur.name)
    .put("hardwareInterpolation", s.hardwareInterpolation).put("transparent", s.transparent)

internal fun settingsFromJson(o: JSONObject, fallback: ExportSettings): ExportSettings {
    fun <E : Enum<E>> pick(key: String, values: List<E>, default: E): E = values.firstOrNull { it.name == o.optString(key) } ?: default
    val audio = AudioSettings(
        pick("audioCodec", AudioCodec.entries, fallback.audio.codec),
        o.optInt("audioKbps", fallback.audio.bitrateKbps).takeIf { it in AudioBitratesKbps } ?: fallback.audio.bitrateKbps,
        o.optInt("audioRate", fallback.audio.sampleRate).takeIf { it in AudioSampleRates } ?: fallback.audio.sampleRate,
        o.optInt("audioChannels", fallback.audio.channels).takeIf { it in 1..2 } ?: fallback.audio.channels,
        o.optBoolean("audioEven", fallback.audio.even),
    )
    return ExportSettings(
        o.optInt("shortSide", fallback.shortSide).takeIf { it > 0 } ?: fallback.shortSide,
        o.optInt("fps", fallback.fps).takeIf { it > 0 } ?: fallback.fps,
        pick("codec", Codec.entries, fallback.codec),
        o.optDouble("quality", fallback.quality.toDouble()).toFloat().takeIf { it in 0f..1f } ?: fallback.quality,
        pick("image", ImageKind.entries, fallback.image),
        o.optInt("imageQuality", fallback.imageQuality).takeIf { it in 1..100 } ?: fallback.imageQuality,
        o.optInt("background", fallback.background),
        pick("interpolation", FrameInterpolation.entries.filter { it != FrameInterpolation.Ai || app.absentmotion.Tier.has(app.absentmotion.Feature.AiSmooth) }, fallback.interpolation),
        pick("container", Container.entries, fallback.container),
        audio,
        pick("audioFormat", AudioFormat.entries, fallback.audioFormat),
        pick("interpolationLevel", SmoothLevel.entries, fallback.interpolationLevel),
        pick("motionBlur", MotionBlur.entries, fallback.motionBlur),
        hardwareInterpolation = o.optBoolean("hardwareInterpolation", fallback.hardwareInterpolation),
        transparent = o.optBoolean("transparent", fallback.transparent),
    ).fixedFormat(app.absentmotion.platform.platformSdk)
}
