package app.absentmotion.export

import androidx.annotation.StringRes
import app.absentmotion.Feature
import app.absentmotion.R
import app.absentmotion.Risk
import app.absentmotion.Tier
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.txt
import java.util.Locale

data class Choice<T>(val value: T, val reason: UiText? = null, val risky: Boolean = false) {
    val enabled: Boolean get() = reason == null
}

val Codec.shortName: String get() = label.substringBefore('/')

fun sizeLabel(shortSide: Int): String = if (shortSide >= 2160) "4K" else "${shortSide}p"

fun khz(rate: Int): String = if (rate % 1000 == 0) "${rate / 1000} kHz" else String.format(Locale.ROOT, "%.1f kHz", rate / 1000.0)

fun channelsLabel(channels: Int): UiText = txt(if (channels == 1) R.string.export_channels_mono else R.string.export_channels_stereo)

fun audioSummary(a: AudioSettings): UiText =
    if (a.codec == AudioCodec.Pcm) txt(R.string.export_audio_summary_lossless, a.codec.label, khz(a.effectiveRate), channelsLabel(a.channels))
    else txt(R.string.export_audio_summary, a.codec.label, "${a.bitrateKbps}", khz(a.effectiveRate), channelsLabel(a.channels))

fun audioOnlySummary(s: ExportSettings): UiText =
    if (s.audioFormat.lossless) txt(R.string.export_audio_summary_lossless, txt(s.audioFormat.label), khz(audioRate(s)), channelsLabel(s.audio.channels))
    else txt(R.string.export_audio_summary, txt(s.audioFormat.label), "${s.audio.bitrateKbps}", khz(audioRate(s)), channelsLabel(s.audio.channels))

fun listed(items: List<String>, @StringRes join: Int): Any =
    items.drop(1).fold<String, Any>(items.first()) { list, next -> txt(join, list, next) }

private fun ExportSettings.fitAudio(): ExportSettings =
    if (audio.codec in audioCodecsFor(container)) this else copy(audio = audio.copy(codec = audioCodecsFor(container).first()))

private fun <T> choice(value: T, support: Support): Choice<T> =
    (support as? Support.Unsupported)?.takeIf { !it.sound }.let { Choice(value, it?.reason, it?.risky == true) }

val SmoothedKinds = setOf(ExportKind.Video, ExportKind.Gif, ExportKind.Sequence)

fun exportRisks(kind: ExportKind, s: ExportSettings, support: Support): List<Risk> = listOfNotNull(
    Tier.risk(Feature.AiSmooth).takeIf { kind in SmoothedKinds && s.interpolation == FrameInterpolation.Ai },
    Tier.risk(Feature.FlowHigh).takeIf { kind in SmoothedKinds && s.interpolation == FrameInterpolation.Flow && s.interpolationLevel == SmoothLevel.High },
    (support as? Support.Unsupported)?.takeIf { kind == ExportKind.Video && it.risky }?.let { Risk("${s.container} ${s.codec} ${s.shortSide}", it.reason) },
)

fun savable(s: ExportSettings, safe: ExportSettings, support: Support): ExportSettings {
    val smooth = if (exportRisks(ExportKind.Video, s, Support.Supported).isEmpty()) s else safe
    val format = if ((support as? Support.Unsupported)?.risky == true) safe else s
    return s.copy(interpolation = smooth.interpolation, interpolationLevel = smooth.interpolationLevel,
        shortSide = format.shortSide, codec = format.codec, container = format.container, audio = s.audio.copy(codec = format.audio.codec))
}

fun containerChoices(s: ExportSettings, check: (ExportSettings) -> Support): List<Choice<Container>> = Container.entries.map { c ->
    val codecs = videoCodecsFor(c)
    val results = codecs.flatMap { codec -> audioCodecsFor(c).map { check(s.copy(container = c, codec = codec, audio = s.audio.copy(codec = it))) } }
    val noSound = results.firstNotNullOfOrNull { (it as? Support.Unsupported)?.takeIf { u -> u.sound }?.reason }
    Choice(c, when {
        results.any { it !is Support.Unsupported } -> null
        noSound != null -> noSound
        else -> txt(R.string.export_reason_container_codecs, c.label, listed(codecs.map { it.shortName }, R.string.export_list_or), sizeLabel(s.shortSide))
    }, risky = noSound == null && results.all { it is Support.Unsupported } && results.any { (it as Support.Unsupported).risky })
}

fun withContainer(s: ExportSettings, c: Container, check: (ExportSettings) -> Support): ExportSettings {
    val sounds = (listOfNotNull(s.audio.codec.takeIf { c != Container.Mov || s.container == c }) + audioCodecsFor(c)).distinct().filter { it in audioCodecsFor(c) }
    val options = (listOf(s.codec) + videoCodecsFor(c)).distinct().filter { it in videoCodecsFor(c) }
        .flatMap { codec -> sounds.map { s.copy(container = c, codec = codec, audio = s.audio.copy(codec = it)) } }
    return options.firstOrNull { check(it) is Support.Supported } ?: options.firstOrNull { check(it) !is Support.Unsupported }
        ?: options.firstOrNull { (check(it) as? Support.Unsupported)?.risky == true } ?: options.first()
}

fun codecChoices(s: ExportSettings, check: (ExportSettings) -> Support): List<Choice<Codec>> =
    videoCodecsFor(s.container).map { choice(it, check(s.copy(codec = it))) }

fun resolutionChoices(s: ExportSettings, check: (ExportSettings) -> Support): List<Choice<Resolution>> =
    VideoResolutions.map { choice(it, check(s.copy(shortSide = it.shortSide))) }

fun audioCodecChoices(container: Container, hasEncoder: (String) -> Boolean): List<Choice<AudioCodec>> = AudioCodec.entries.map { a ->
    Choice(a, when {
        a !in audioCodecsFor(container) ->
            txt(R.string.export_reason_audio_container, container.label, a.label, listed(Container.entries.filter { a in audioCodecsFor(it) }.map { it.label }, R.string.export_list_and))
        !hasEncoder(a.mime) -> txt(R.string.export_support_no_encoder, a.label)
        else -> null
    })
}

fun sampleRateChoices(only48: Any?): List<Choice<Int>> =
    AudioSampleRates.map { Choice(it, if (only48 != null && it != 48000) txt(R.string.export_reason_only_48k, only48) else null) }

fun bitrateChoices(format: AudioFormat?, refuse: (Int) -> UiText? = { null }): List<Choice<Int>> =
    AudioBitratesKbps.map { Choice(it, if (format?.lossless == true) txt(R.string.export_reason_lossless, txt(format.label)) else refuse(it)) }

fun fitBitrate(s: ExportSettings, fits: (ExportSettings) -> Boolean): ExportSettings =
    if (fits(s)) s else AudioBitratesKbps.filter { it < s.audio.bitrateKbps }.map { s.copy(audio = s.audio.copy(bitrateKbps = it)) }.lastOrNull(fits) ?: s

fun audioFormatChoices(hasEncoder: (String) -> Boolean): List<Choice<AudioFormat>> = AudioFormat.entries.map { f ->
    val mime = when (f) {
        AudioFormat.Flac -> "audio/flac"
        AudioFormat.Flac24 -> "audio/flac-24"
        AudioFormat.M4a -> AudioCodec.Aac.mime
        AudioFormat.Ogg -> AudioCodec.Opus.mime
        else -> null
    }
    Choice(f, if (mime != null && !hasEncoder(mime)) txt(R.string.export_support_no_encoder, txt(f.label)) else null)
}

fun codecWarning(s: ExportSettings, support: Support): UiText? = when (support) {
    Support.Supported -> null
    is Support.SlowSoftwareOnly -> txt(R.string.export_warning_slow, s.codec.shortName, sizeLabel(s.shortSide), "${s.fps}")
    is Support.Unsupported -> if (support.risky) support.reason else txt(R.string.export_warning_unsupported, support.reason)
}

fun betterChoice(s: ExportSettings, support: Support, check: (ExportSettings) -> Support): ExportSettings? {
    if (support is Support.Supported) return null
    (support as? Support.Unsupported)?.suggestion?.let { return it }
    val codecs = (listOf(s.codec, Codec.H264, Codec.Hevc) + Codec.entries).distinct()
    val sides = listOf(s.shortSide) + VideoResolutions.map { it.shortSide }.filter { it < s.shortSide }
    return sides.asSequence()
        .flatMap { side -> codecs.asSequence().map { s.copy(shortSide = side, codec = it) } }
        .map { if (it.codec in videoCodecsFor(it.container)) it.fitAudio() else it.fixedFormat(app.absentmotion.platform.platformSdk) }
        .firstOrNull { it != s && check(it) is Support.Supported }
}

fun suggestionLabel(from: ExportSettings, to: ExportSettings): UiText = listOfNotNull(
    to.codec.shortName.takeIf { to.codec != from.codec },
    sizeLabel(to.shortSide).takeIf { to.shortSide != from.shortSide },
    "${to.fps}fps".takeIf { to.fps != from.fps },
    to.container.label.takeIf { to.container != from.container },
    to.audio.codec.label.takeIf { to.audio.codec != from.audio.codec },
).joinToString(" · ").let { if (it.isEmpty()) txt(R.string.export_use_suggested) else txt(R.string.export_use, it) }

fun exportBlock(storage: StorageStatus, support: Support): UiText? = when {
    storage is StorageStatus.NotEnough -> txt(R.string.export_block_storage)
    support is Support.Unsupported && !support.risky -> txt(R.string.export_block_unsupported)
    else -> null
}

fun thermalLabel(level: ThermalLevel): UiText = txt(when (level) {
    ThermalLevel.Normal -> R.string.export_heat_normal
    ThermalLevel.Warm -> R.string.export_heat_warm
    ThermalLevel.Hot -> R.string.export_heat_hot
    ThermalLevel.Critical -> R.string.export_heat_critical
})

fun exportHeatText(level: ThermalLevel): UiText? = when (level) {
    ThermalLevel.Hot -> txt(R.string.export_heat_text_hot)
    ThermalLevel.Critical -> txt(R.string.export_heat_text_critical)
    else -> null
}

fun verificationLine(v: Verification, still: Boolean = false): UiText =
    if (v.ok) txt(if (still) R.string.export_checked_ok_still else R.string.export_checked_ok) else txt(R.string.export_checked_problems, v.problems)

fun app.absentmotion.model.Scene.withMissing(uris: Set<String>): app.absentmotion.model.Scene {
    if (uris.isEmpty()) return this
    val declared = uris.fold(this) { s, uri -> s.withMedia(app.absentmotion.model.MediaDeclaration(app.absentmotion.model.XmlNode("media", mapOf("uri" to uri)))) }
    return app.absentmotion.model.Scene(declared.node.copy(children = declared.node.children.map { if (it.name == "media" && it["uri"] in uris) it.with("missing", "true") else it }))
}
