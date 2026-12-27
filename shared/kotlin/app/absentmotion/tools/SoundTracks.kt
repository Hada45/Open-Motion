package app.absentmotion.tools

import android.content.Context
import android.media.MediaFormat
import android.net.Uri
import app.absentmotion.R
import app.absentmotion.i18n.currentLanguage
import app.absentmotion.library.openableUri
import app.absentmotion.media.soundFormats
import app.absentmotion.platform.intOr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

class SoundTrack(val index: Int, val name: String, val channels: Int, val aac: Boolean, val kbps: Int, val known: Boolean, val played: Boolean) {
    fun title(context: Context): String = joined(context.getString(R.string.midi_track_name, index + 1), name)

    fun details(context: Context): String = joined(title(context), when (channels) {
        1 -> context.getString(R.string.export_channels_mono)
        2 -> context.getString(R.string.export_channels_stereo)
        6 -> "5.1"
        7 -> "6.1"
        8 -> "7.1"
        in 3..5 -> "$channels.0"
        else -> ""
    })
}

private fun joined(vararg parts: String): String = parts.filter { it.isNotEmpty() }.joinToString(" · ")

suspend fun soundTracks(context: Context, uri: String): List<SoundTrack> = withContext(Dispatchers.IO) {
    val sounds = runCatching { soundFormats(context, Uri.parse(openableUri(uri))) }.getOrNull() ?: return@withContext emptyList()
    val shown = Locale.forLanguageTag(currentLanguage(context).tag)
    sounds.all.mapIndexed { n, format ->
        val listed = sounds.system.getOrNull(n).takeIf { sounds.inSystem }
        val known = format.getString(MediaFormat.KEY_MIME).orEmpty().let { it != "audio/" && "/x-ffamp-" !in it }
        SoundTrack(
            n, trackName(format.getString("am-title").orEmpty(), languageName(format.getString("language").orEmpty(), shown)), format.intOr(MediaFormat.KEY_CHANNEL_COUNT, 0),
            listed?.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC, (listed?.intOr(MediaFormat.KEY_BIT_RATE, 0) ?: 0) / 1000, known, known && n == 0 && sounds.playsFirst,
        )
    }
}

internal fun trackName(title: String, language: String): String {
    val name = title.filterNot { it.isISOControl() }.trim().take(MAX_NAME)
    return joined(name, language.takeIf { !name.contains(it, ignoreCase = true) }.orEmpty())
}

internal fun languageName(code: String, shown: Locale): String {
    val short = code.lowercase().let { Languages[it] ?: it }
    if (short.isBlank() || short == "und") return ""
    return Locale.forLanguageTag(short).getDisplayLanguage(shown).takeIf { it.isNotBlank() && !it.equals(short, ignoreCase = true) }?.replaceFirstChar { it.uppercaseChar() }.orEmpty()
}

private const val MAX_NAME = 40

private val Languages = ("eng en deu de ger de fra fr fre fr spa es ita it por pt rus ru jpn ja zho zh chi zh kor ko ara ar hin hi ben bn tur tr pol pl nld nl dut nl swe sv nor no dan da fin fi " +
    "ces cs cze cs slk sk slo sk hun hu ron ro rum ro bul bg ukr uk ell el gre el heb he tha th vie vi ind id msa ms may ms fil fil fas fa per fa hrv hr srp sr slv sl cat ca").split(' ').chunked(2).associate { (long, short) -> long to short }
