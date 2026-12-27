package app.absentmotion.fonts

import app.absentmotion.ui.editor.matchesSearch
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest

class OpenFile(val weight: Int, val italic: Boolean, val url: String, val size: Int, val sha256: String) {
    fun matches(bytes: ByteArray) = bytes.size == size && MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } == sha256
}

class OpenFamily(val family: String, val author: String, val licence: String, val licenceUrl: String, val category: Int, val languages: Set<Int>, val files: List<OpenFile>) {
    private val styles = GoogleFamily(family, category, files.filter { !it.italic }.map { it.weight }.toSet(), files.filter { it.italic }.map { it.weight }.toSet())
    val regular: FontName get() = styles.regular
    fun file(font: FontName): OpenFile? {
        val near = styles.nearest(font.weight, font.italic) ?: regular
        return files.firstOrNull { it.weight == near.weight && it.italic == near.italic }
    }
}

class FreeFont(val family: String, val name: FontName, val category: Int, val author: String, val licence: String)

object OpenFonts {
    const val ASSET = "open-fonts.json"
    val hosts = setOf("raw.githubusercontent.com")

    fun allows(url: String): Boolean = runCatching { URI(url) }.getOrNull()?.let { it.scheme == "https" && it.host in hosts && it.port == -1 && it.userInfo == null } == true

    fun parse(text: String): List<OpenFamily> = runCatching {
        val list = JSONObject(text).getJSONArray("fonts")
        (0 until list.length()).map { index ->
            val item = list.getJSONObject(index)
            val languages = item.getJSONArray("languages")
            val files = item.getJSONArray("files")
            OpenFamily(item.getString("name"), item.getString("author"), item.getString("licence"), item.getString("licenceUrl"), item.getInt("category"),
                (0 until languages.length()).map { languages.getInt(it) }.toSet(),
                (0 until files.length()).map { i ->
                    val file = files.getJSONObject(i)
                    val style = file.getString("style")
                    OpenFile(style.removeSuffix("i").toInt(), style.endsWith("i"), file.getString("url"), file.getInt("size"), file.getString("sha256"))
                })
        }
    }.getOrDefault(emptyList())

    fun free(open: List<OpenFamily>, google: List<GoogleFamily>, query: String): List<FreeFont> {
        val listed = open.map { GoogleFonts.key(it.family) }.toSet()
        return open.filter { matchesSearch(query, it.family, it.author) }.map { FreeFont(it.family, it.regular, it.category, it.author, it.licence) } +
            google.filter { GoogleFonts.key(it.family) !in listed && matchesSearch(query, it.family) }.map { FreeFont(it.family, it.regular, it.category, "", "") }
    }
}
