package app.absentmotion.ios

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.RNames
import java.io.File
import java.util.Locale

object Strings {
    private val strings = HashMap<String, String>()
    private val plurals = HashMap<String, Map<String, String>>()
    private var language = "en"
    var loaded: app.absentmotion.i18n.AppLanguage = app.absentmotion.i18n.AppLanguage.English
        private set
    var locale: Locale = Locale.getDefault()
        private set
    var revision by mutableIntStateOf(0)
        private set
    val rtl: Boolean get() = language in setOf("ar", "fa", "ur")

    fun resDir(): File = IosOs.bundle.resolve("res")

    val DeviceWording = mapOf(
        "desk_export_note_software" to "ios_export_note_software",
        "desk_export_no_encoder" to "ios_export_no_encoder",
        "media_error_mpeg4_asp" to "ios_media_error_mpeg4_asp",
    )

    init { loadStrings() }

    fun reload() {
        loadStrings()
        revision++
    }

    private fun loadStrings() {
        strings.clear()
        plurals.clear()
        language = "en"
        loaded = app.absentmotion.i18n.AppLanguage.English
        locale = Locale.getDefault()
        load(resDir().resolve("values/strings.xml"))
        val chosen = runCatching { android.content.SharedPreferences.named("language").getString("tag", null) }.getOrNull()
        folderFor(chosen ?: Locale.getDefault().toLanguageTag())?.let { load(resDir().resolve("$it/strings.xml")) }
        if (chosen != null) locale = Locale.forLanguageTag(chosen)
        val reveal = IosOs.revealLabel
        listOf("export_share", "export_share_video", "export_share_gif", "export_share_sequence", "export_share_image", "export_share_xml", "compress_share").forEach { strings[it] = reveal }
        val device = if (platform.UIKit.UIDevice.currentDevice.userInterfaceIdiom == platform.UIKit.UIUserInterfaceIdiomPad) "ipad" else "iphone"
        DeviceWording.forEach { (key, ios) -> strings["${ios}_$device"]?.let { strings[key] = it } }
    }


    private fun folderFor(tag: String): String? {
        val match = app.absentmotion.i18n.AppLanguage.match(listOf(tag)) ?: return null
        val code = if (match.language == "id") "in" else match.language
        if (match == app.absentmotion.i18n.AppLanguage.English) return null
        return listOfNotNull(match.region?.let { "values-$code-r$it" }, "values-$code").firstOrNull { resDir().resolve("$it/strings.xml").isFile }
            ?.also { language = if (match == app.absentmotion.i18n.AppLanguage.PortuguesePortugal) match.tag else code; loaded = match }
    }

    fun pluralCategory(language: String, count: Int): String {
        val n = kotlin.math.abs(count)
        val tens = n % 10
        val hundreds = n % 100
        val millions = n != 0 && n % 1_000_000 == 0
        return when (language) {
            "ru", "uk" -> when { tens == 1 && hundreds != 11 -> "one"; tens in 2..4 && hundreds !in 12..14 -> "few"; else -> "many" }
            "ro" -> when { n == 1 -> "one"; n == 0 || hundreds in 1..19 -> "few"; else -> "other" }
            "pl" -> when { n == 1 -> "one"; tens in 2..4 && hundreds !in 12..14 -> "few"; else -> "many" }
            "ar" -> when { n == 0 -> "zero"; n == 1 -> "one"; n == 2 -> "two"; hundreds in 3..10 -> "few"; hundreds in 11..99 -> "many"; else -> "other" }
            "fr", "pt" -> when { n <= 1 -> "one"; millions -> "many"; else -> "other" }
            "es", "it", "pt-PT" -> when { n == 1 -> "one"; millions -> "many"; else -> "other" }
            "fa", "hi", "bn" -> if (n <= 1) "one" else "other"
            "fil" -> if (tens != 4 && tens != 6 && tens != 9) "one" else "other"
            "in", "ms", "th", "vi", "ja", "ko", "zh" -> "other"
            else -> if (n == 1) "one" else "other"
        }
    }

    private fun load(file: File) {
        if (!file.isFile) return
        val parser = org.xmlpull.v1.SimpleXmlParser()
        parser.setInput(java.io.StringReader(file.readText()))
        var depth = 0
        var kind = ""
        var name = ""
        var quantity = ""
        val text = StringBuilder()
        var items = HashMap<String, String>()
        while (true) {
            when (parser.next()) {
                org.xmlpull.v1.XmlPullParser.START_TAG -> {
                    depth++
                    if (depth == 2) {
                        kind = parser.name.orEmpty()
                        name = parser.getAttributeValue(null, "name").orEmpty()
                        text.clear()
                        items = HashMap()
                    } else if (depth == 3 && parser.name == "item") {
                        quantity = parser.getAttributeValue(null, "quantity").orEmpty()
                        text.clear()
                    }
                }
                org.xmlpull.v1.XmlPullParser.TEXT -> text.append(parser.text)
                org.xmlpull.v1.XmlPullParser.END_TAG -> {
                    if (depth == 3 && kind == "plurals") items[quantity] = unescape(text.toString())
                    if (depth == 2) when (kind) {
                        "string" -> strings[name] = unescape(text.toString())
                        "plurals" -> plurals[name] = items
                    }
                    depth--
                }
                org.xmlpull.v1.XmlPullParser.END_DOCUMENT -> return
            }
        }
    }

    private fun unescape(raw: String): String {
        var s = raw
        val quoted = s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")
        if (quoted) s = s.substring(1, s.length - 1) else s = s.replace(Regex("\\s+"), " ").trim()
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    'u' -> if (i + 5 < s.length) { out.append(s.substring(i + 2, i + 6).toInt(16).toChar()); i += 4 } else out.append(n)
                    else -> out.append(n)
                }
                i += 2
            } else if (c == '"' && !quoted) { i++ } else { out.append(c); i++ }
        }
        return out.toString()
    }

    fun nameOf(id: Int): String? = RNames.strings.getOrNull(id - 0x7f100000)

    fun raw(id: Int): String = nameOf(id)?.let { strings[it] } ?: "#$id"

    fun get(id: Int, vararg args: Any?): String {
        val text = raw(id)
        return if (args.isEmpty()) text else runCatching { String.format(Locale.ENGLISH, text, *args) }.getOrDefault(text)
    }

    fun plural(id: Int, count: Int, vararg args: Any?): String {
        val forms = RNames.plurals.getOrNull(id - 0x7f110000)?.let { plurals[it] } ?: return "#$id"
        val text = forms[pluralCategory(language, count)] ?: forms["other"] ?: forms.values.firstOrNull() ?: ""
        return runCatching { String.format(Locale.ENGLISH, text, *args) }.getOrDefault(text)
    }

    fun byName(name: String): String? = strings[name]
}
