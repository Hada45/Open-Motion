package android.graphics.fonts

import java.io.File

class FontStyle(val weight: Int = 400, val slant: Int = 0)

@kotlin.native.ObjCName("DroidFont") class Font private constructor(val file: File?, val ttcIndex: Int, val style: FontStyle) {
    val localeList: android.os.LocaleList get() = android.os.LocaleList.getEmptyLocaleList()
    class Builder(private val file: File) {
        private var index = 0
        fun setTtcIndex(i: Int) = apply { index = i }
        fun setWeight(w: Int) = this
        fun setSlant(s: Int) = this
        fun build(): Font = Font(file, index, SystemFonts.styleOf(file, index))
    }
}

object SystemFonts {
    private class Face(val family: String, val style: FontStyle)
    private val faces = java.util.concurrent.ConcurrentHashMap<String, List<Face>>()
    private fun weightOf(name: String): Int {
        val n = name.lowercase().replace(" ", "").replace("-", "")
        return when {
            "thin" in n || "hairline" in n -> 100
            "extralight" in n || "ultralight" in n -> 200
            "semibold" in n || "demibold" in n -> 600
            "extrabold" in n || "ultrabold" in n -> 800
            "black" in n || "heavy" in n -> 900
            "light" in n -> 300
            "medium" in n -> 500
            "bold" in n -> 700
            else -> 400
        }
    }
    private fun face(family: String, full: String) =
        Face(family, FontStyle(weightOf(full.removePrefix(family)), if ("italic" in full.lowercase() || "oblique" in full.lowercase()) 1 else 0))
    private fun read(file: File): List<Face> = faces.getOrPut(file.path) {
        names(file)
    }
    private fun names(file: File): List<Face> = runCatching {
        java.io.RandomAccessFile(file, "r").use { f ->
            fun read(at: Long, size: Int) = ByteArray(size).also { f.seek(at); f.readFully(it) }
            fun u16(b: ByteArray, at: Int) = (b[at].toInt() and 255 shl 8) or (b[at + 1].toInt() and 255)
            fun u32(b: ByteArray, at: Int) = (u16(b, at).toLong() shl 16) or u16(b, at + 2).toLong()
            val head = read(0, 12)
            val starts = if (String(head, 0, 4, Charsets.ISO_8859_1) == "ttcf") List(u32(head, 8).toInt().coerceIn(0, 1000)) { u32(read(12L + it * 4, 4), 0) } else listOf(0L)
            starts.map { at ->
                val count = u16(read(at + 4, 2), 0)
                val records = read(at + 12, count * 16)
                val i = (0 until count).first { String(records, it * 16, 4, Charsets.ISO_8859_1) == "name" }
                val name = read(u32(records, i * 16 + 8), u32(records, i * 16 + 12).toInt().coerceAtMost(1 shl 20))
                fun rank(r: Int) = when { u16(name, r) == 3 && u16(name, r + 4) == 0x409 -> 0; u16(name, r) == 0 -> 1; u16(name, r) == 1 && u16(name, r + 4) == 0 -> 2; u16(name, r) == 3 -> 3; else -> 4 }
                fun string(id: Int): String? {
                    val r = (0 until u16(name, 2)).map { 6 + it * 12 }.filter { u16(name, it + 6) == id && rank(it) < 4 }.minByOrNull(::rank) ?: return null
                    val start = u16(name, 4) + u16(name, r + 10)
                    return String(name, start, u16(name, r + 8), if (u16(name, r) == 1) Charsets.ISO_8859_1 else Charsets.UTF_16BE).trim().ifBlank { null }
                }
                val family = string(1)!!
                face(family, string(4) ?: family)
            }
        }
    }.getOrDefault(emptyList())
    fun familyOf(file: File): String? = read(file).firstOrNull()?.family?.takeIf { it.isNotBlank() }
    fun styleOf(file: File, index: Int): FontStyle = read(file).getOrNull(index)?.style ?: FontStyle()
    private val available: Set<Font> by lazy {
        val home = System.getProperty("user.home").orEmpty()
        val env = System.getenv()
        listOfNotNull("/System/Library/Fonts", "/System/Library/Fonts/Supplemental", "/Library/Fonts", "$home/Library/Fonts", "${env["WINDIR"] ?: "C:\\Windows"}\\Fonts",
            env["LOCALAPPDATA"]?.let { "$it\\Microsoft\\Windows\\Fonts" }, "/usr/share/fonts", "/usr/local/share/fonts", "$home/.fonts",
            "${env["XDG_DATA_HOME"]?.takeIf { it.isNotBlank() } ?: "$home/.local/share"}/fonts")
            .flatMap { File(it).walk().maxDepth(3).filter { file -> file.isFile }.toList() }
            .filter { it.extension.lowercase() in setOf("ttf", "otf", "ttc") && familyOf(it) != null }
            .flatMap { file -> read(file).indices.map { Font.Builder(file).setTtcIndex(it).build() } }.toSet()
    }
    @JvmStatic fun getAvailableFonts(): Set<Font> = available
}
