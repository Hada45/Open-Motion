package app.absentmotion.fonts

import android.os.Build
import app.absentmotion.R
import app.absentmotion.i18n.AppText
import app.absentmotion.model.Scene
import app.absentmotion.model.fontNames
import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import app.absentmotion.platform.PlatformFeatures
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection

class FontLibrary(context: Context) {
    companion object {
        const val ANDROID_EMOJI = "androidEmoji"
        const val EMOJI_STYLE = "emojiStyle"
        const val CUSTOM_EMOJI_FILE = "customEmojiFile"
        const val CUSTOM_EMOJI_NAME = "customEmojiName"
        const val CUSTOM_EMOJI_DIR = "fonts/emoji"
        private val ImportLock = Any()
        private val WindowsDeviceName = Regex("(?i)^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?: *[.]|$)")
        private const val EMOJI = "NotoColorEmoji.ttf"
        private const val EMOJI_FLAGS = "NotoColorEmojiFlags.ttf"
    }
    private val context = context.applicationContext
    private val prefs = this.context.getSharedPreferences("fonts", Context.MODE_PRIVATE)
    private val imported = File(this.context.filesDir, "fonts/imported").apply { mkdirs() }
    private val cache = File(this.context.filesDir, "fonts/google").apply { mkdirs() }
    private val builtin = File(this.context.filesDir, "fonts/builtin").apply { mkdirs() }
    init { synchronized(ImportLock) { unicodeMapsOnce(imported, File(this.context.filesDir, "fonts/.unicode-maps")) } }
    private val bundledNames: Set<String> by lazy {
        this.context.assets.list("fonts").orEmpty().flatMap { folder ->
            this.context.assets.list("fonts/$folder").orEmpty().filter { it.endsWith(".ttf") }.map { "$folder/$it" }
        }.toSet()
    }
    private val downloadLocks = ConcurrentHashMap<String, Mutex>()
    private val fontRevision = MutableStateFlow(0L)
    val revision = fontRevision.asStateFlow()
    private val failed = ConcurrentHashMap<String, Long>()
    private fun read(key: String): List<String> = runCatching {
        val array = JSONArray(prefs.getString(key, "[]"))
        List(array.length()) { array.getString(it) }
    }.getOrDefault(emptyList())
    val favourites: List<String> get() = read("favourites")
    val recent: List<String> get() {
        val uses = JSONObject(prefs.getString("uses", "{}")!!)
        return read("recent").ifEmpty { listOf(FontName.Default.xml) }.sortedByDescending { uses.optInt(it) }
    }
    fun remember(name: String) {
        val uses = JSONObject(prefs.getString("uses", "{}")!!)
        uses.put(name, uses.optInt(name) + 1)
        prefs.edit().putString("recent", JSONArray((listOf(name) + read("recent")).distinct().take(30)).toString())
            .putString("uses", uses.toString()).apply()
    }
    fun favourite(name: String) {
        val old = favourites
        prefs.edit().putString("favourites", JSONArray(if (name in old) old - name else old + name).toString()).apply()
    }
    var browserCategories: Set<Int>
        get() = prefs.getStringSet("browserCategories", emptySet())!!.mapNotNull { it.toIntOrNull() }.toSet()
        set(value) { prefs.edit().putStringSet("browserCategories", value.map { "$it" }.toSet()).apply() }
    var browserSorting: String
        get() = prefs.getString("browserSorting", "Popular") ?: "Popular"
        set(value) { prefs.edit().putString("browserSorting", value).apply() }
    var browserLanguage: Int
        get() = prefs.getInt("browserScript", 0)
        set(value) { prefs.edit().putInt("browserScript", value).apply() }
    fun deleteImported(name: String) {
        val font = FontName.parse(name)
        if (font.source != "imported") return
        File(imported, File(font.family).name).delete()
        prefs.edit().putString("favourites", JSONArray(favourites - name).toString())
            .putString("recent", JSONArray(read("recent") - name).toString()).apply()
        fontRevision.update { it + 1 }
    }
    fun importedFonts(): List<FontName> = imported.listFiles()?.filter { it.isFile && !Files.isSymbolicLink(it.toPath()) && it.extension.lowercase() in ImportableSfntExtensions }
        ?.sortedByDescending { it.lastModified() }?.map { FontName("imported", it.name) } ?: emptyList()
    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun cachedFile(name: String): File = File(cache, hash(name) + ".ttf")
    private val hashesFontFiles = Build.VERSION.SDK_INT < 31
    private val systemFiles: Map<String, List<File>> by lazy {
        (listOf("/system/fonts", "/product/fonts", "/system_ext/fonts").flatMap { File(it).listFiles()?.toList().orEmpty() } +
            if (hashesFontFiles) emptyList() else collectionFaces.keys).distinct()
            .filter { it.isFile && it.extension.lowercase() in setOf("ttf", "otf", "ttc") }
            .groupBy { familyKey(app.absentmotion.platform.systemFontFamily(it) ?: it.nameWithoutExtension.substringBefore('-')) }
    }
    fun deviceFonts(): List<FontName> = if (Build.VERSION.SDK_INT < 29) emptyList() else systemFiles.values.map { files ->
        FontName("googlefonts", app.absentmotion.platform.systemFontFamily(files.first())
            ?: files.first().nameWithoutExtension.substringBefore('-').replace(Regex("(?<=[a-z])(?=[A-Z])"), " "))
    }.filterNot { it.family.startsWith(".") }.distinctBy { familyKey(it.family) }.sortedWith(compareBy({ it.family.startsWith("Noto") }, { it.family.lowercase() }))
    val openFonts: List<OpenFamily> by lazy { OpenFonts.parse(runCatching { this.context.assets.open(OpenFonts.ASSET).bufferedReader().use { it.readText() } }.getOrDefault("")) }
    private val openByKey by lazy { openFonts.associateBy { familyKey(it.family) } }
    fun openFamily(family: String): OpenFamily? = openByKey[familyKey(family)]
    private val googleList = File(this.context.cacheDir, "google-fonts.json")
    private var googleListFailed = 0L
    suspend fun googleFonts(): List<GoogleFamily> = withContext(Dispatchers.IO) {
        if (System.currentTimeMillis() - googleListFailed < 60_000) return@withContext emptyList()
        GoogleFonts.load(googleList, System.currentTimeMillis()) { request(GoogleFonts.URL) { it.reader().readText() } }
            .also { if (it.isEmpty()) googleListFailed = System.currentTimeMillis() }
    }
    private val systemFamilies = ConcurrentHashMap<String, List<Font>>()
    private val collectionFaces: Map<File, List<Font>> by lazy {
        if (Build.VERSION.SDK_INT >= 29) android.graphics.fonts.SystemFonts.getAvailableFonts().filter { it.file != null }.groupBy { it.file!! } else emptyMap()
    }
    private fun facesOf(file: File): List<Font> =
        if (Build.VERSION.SDK_INT < 29) emptyList()
        else (if (hashesFontFiles && !file.extension.equals("ttc", ignoreCase = true)) null else collectionFaces[file])
            ?: listOfNotNull(runCatching { Font.Builder(file).build() }.getOrNull())
    private fun familyKey(value: String) = value.lowercase().filter { it.isLetterOrDigit() }
    fun systemFont(name: String): Font? {
        if (Build.VERSION.SDK_INT < 29) return null
        val wanted = FontName.parse(name)
        if (wanted.source != "googlefonts") return null
        val key = familyKey(wanted.family)
        val here = if (Build.VERSION.SDK_INT >= 33) java.util.Locale.getDefault() else java.util.Locale.forLanguageTag(app.absentmotion.i18n.currentLanguage(context).tag)
        if (systemFamilies.size > 64) systemFamilies.clear()
        return systemFamilies.getOrPut("$key/${here.toLanguageTag()}") {
            systemFiles[key].orEmpty().flatMap { file ->
                if (file.extension.equals("ttc", ignoreCase = true)) facesOf(file) else listOfNotNull(runCatching { Font.Builder(file).build() }.getOrNull())
            }.sortedBy { font -> if ((0 until font.localeList.size()).any { sameWriting(font.localeList[it], here) }) 0 else 1 }
        }.minByOrNull { font -> kotlin.math.abs(font.style.weight - wanted.weight) +
            if ((font.style.slant == 1) == wanted.italic) 0 else 1000 }
    }
    fun fontIndex(name: String): Int = if (Build.VERSION.SDK_INT < 29) 0 else systemFont(name)?.takeIf { it.file == localFile(name) }?.ttcIndex ?: 0
    fun systemFamily(name: String): String? = when (FontName.parse(name).family) {
        "Roboto" -> "sans-serif"; "Roboto Condensed" -> "sans-serif-condensed"; "Noto Serif" -> "serif"; "Droid Sans Mono" -> "monospace"; else -> null
    }
    private fun bundledAsset(font: FontName, exact: Boolean = true): String? = BundledFonts.pick(font, bundledNames, exact)
    private val builtinCurrent: Boolean by lazy {
        val stamp = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        if (prefs.getLong("builtinStamp", 0L) != stamp) {
            builtin.listFiles()?.forEach { it.delete() }
            prefs.edit().putLong("builtinStamp", stamp).apply()
        }
        true
    }
    private fun bundledFile(asset: String, folder: String = "fonts"): File? = synchronized(builtin) {
        check(builtinCurrent)
        val target = File(builtin, asset.replace('/', '_'))
        if (!target.isFile || target.length() == 0L) runCatching {
            val temporary = File.createTempFile("builtin-", ".font", builtin)
            try {
                context.assets.open("$folder/$asset").use { input -> temporary.outputStream().use { input.copyTo(it) } }
                check(temporary.renameTo(target))
            } finally { temporary.delete() }
        }
        target.takeIf { it.isFile && it.length() > 0 }
    }
    fun localFile(name: String): File? {
        val font = FontName.parse(name)
        if (font.source == "imported") return File(imported, File(font.family).name).takeIf { it.isFile }
        bundledAsset(font)?.let { asset -> bundledFile(asset)?.let { return it } }
        cachedFile(name).takeIf { it.isFile }?.let { return it }
        if (Build.VERSION.SDK_INT >= 29) systemFont(name)?.file?.takeIf { it.isFile }?.let { return it }
        val base = when (font.family) { "Roboto" -> "Roboto"; "Noto Serif" -> "NotoSerif"; "Droid Sans Mono" -> "DroidSansMono"; else -> return null }
        val variant = when (font.weight) { 100 -> "Thin"; 200, 300 -> "Light"; 500 -> "Medium"; 600, 700 -> "Bold"; 800, 900 -> "Black"; else -> "Regular" }
        val suffix = if (font.italic) { if (variant == "Regular") "Italic" else "${variant}Italic" } else variant
        return listOf(File("/system/fonts/$base-$suffix.ttf"), File("/system/fonts/$base.ttf"), File("/system/fonts/$base-VariableFont_wght.ttf"))
            .firstOrNull { it.isFile }
    }
    private val unicodeCopies = ConcurrentHashMap<String, File>()
    @Volatile internal var fileLookups = 0
        private set
    fun renderFile(name: String): File? = (localFile(name).also { fileLookups++ } ?: bundledAsset(FontName.parse(name), exact = false)?.let { bundledFile(it) })?.let { file ->
        val key = "${file.path}:${file.length()}:${file.lastModified()}"
        unicodeCopies[key]?.takeIf { it.isFile } ?: (unicodeCopy(file, File(context.cacheDir, "fonts/unicode/${hash(key)}.${file.extension}")) ?: file).also {
            if (unicodeCopies.size > 64) unicodeCopies.clear()
            unicodeCopies[key] = it
        }
    }
    fun emojiStyle(): EmojiStyle = migrateEmojiStyle(context.getSharedPreferences("settings", Context.MODE_PRIVATE))
    fun androidEmoji(): Boolean = emojiStyle() == EmojiStyle.Android
    fun customEmojiFile(): File? {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        return resolveCustomEmojiFile(File(context.filesDir, CUSTOM_EMOJI_DIR), prefs.getString(CUSTOM_EMOJI_FILE, null))
    }
    fun emojiSelection(): Pair<EmojiStyle, File?> {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        return emojiSelection(migrateEmojiStyle(prefs), prefs.getString(CUSTOM_EMOJI_FILE, null), File(context.filesDir, CUSTOM_EMOJI_DIR))
    }
    fun emojiIdentity(): String {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        return emojiIdentity(migrateEmojiStyle(prefs), prefs.getString(CUSTOM_EMOJI_FILE, null), File(context.filesDir, CUSTOM_EMOJI_DIR))
    }
    fun emojiFile(flags: Boolean = false): File? {
        val (style, custom) = emojiSelection()
        return when (style) {
            EmojiStyle.System -> null
            EmojiStyle.Android -> bundledFile(if (flags) EMOJI_FLAGS else EMOJI, "emoji")
            EmojiStyle.Custom -> if (flags) null else custom
        }
    }
    private val faces = ConcurrentHashMap<String, Pair<String, Typeface>>()
    private val unloaded = ConcurrentHashMap.newKeySet<String>()
    fun cachedTypeface(name: String): Typeface? = faces[name]?.second
    fun typefaceFellBack(name: String): Boolean = name in unloaded
    fun typeface(name: String): Typeface {
        val font = FontName.parse(name)
        val file = renderFile(name)
        val stamp = file?.let { it.path + ":" + it.lastModified() }.orEmpty()
        faces[name]?.takeIf { it.first == stamp }?.let { return it.second }
        val imported = font.source == "imported"
        val variable = weightAxis(font, file)
        val loaded = file?.takeUnless { it.path.startsWith("/system/") && systemFamily(name) != null }?.let { runCatching {
            Typeface.Builder(it).setTtcIndex(fontIndex(name)).apply { if (variable) setFontVariationSettings("'wght' ${font.weight}"); if (imported) setWeight(400).setItalic(false) }.build()
        }.getOrNull() }
        if (imported && file != null && loaded == null) unloaded += name else unloaded -= name
        val face = loaded ?: Typeface.create(systemFamily(name) ?: font.family, Typeface.NORMAL)
        return (if (imported || variable) face else if (android.os.Build.VERSION.SDK_INT >= 28) Typeface.create(face, font.weight, font.italic)
            else Typeface.create(face, when { font.weight >= 600 && font.italic -> Typeface.BOLD_ITALIC; font.weight >= 600 -> Typeface.BOLD; font.italic -> Typeface.ITALIC; else -> Typeface.NORMAL })).also {
            if (faces.size > 128) faces.clear()
            faces[name] = stamp to it
        }
    }
    private val faceInfo = ConcurrentHashMap<String, Pair<List<FontAxis>, FontFace?>>()
    private fun info(file: File, index: Int): Pair<List<FontAxis>, FontFace?> {
        if (faceInfo.size > 64) faceInfo.clear()
        return faceInfo.getOrPut("${file.path}:${file.length()}:${file.lastModified()}:$index") { fontAxes(file, index) to fontFace(file, index) }
    }
    fun choices(name: String): FontChoices {
        val font = FontName.parse(name)
        val axes = renderFile(name)?.let { info(it, fontIndex(name)).first }.orEmpty()
        if (axes.any { it.tag == "wght" }) return FontChoices(axes, emptyMap())
        val weights = if (font.source == "imported") {
            val own = localFile(name)?.let { info(it, 0).second } ?: return FontChoices(axes, emptyMap())
            importedFonts().mapNotNull { other -> localFile(other.xml)?.let { info(it, 0).second }?.takeIf { it.family == own.family && it.italic == own.italic }?.let { it.weight to other.xml } }
                .sortedBy { it.second != name }.distinctBy { it.first }.toMap()
        } else {
            val folder = FontName.assetFolder(font.family)
            val bundled = bundledNames.filter { it.startsWith("$folder/") && it.endsWith("Italic.ttf") == font.italic && "-Variable" !in it }.map { if ("Bold" in it) 700 else 400 }
            val listed = FontCatalog.entries.filter { it.name.family == font.family && it.name.italic == font.italic }.map { it.name.weight }
            val cached = (100..900 step 100).filter { cachedFile(FontName("googlefonts", font.family, it, font.italic).xml).isFile }
            val open = openFamily(font.family)?.files.orEmpty().filter { it.italic == font.italic }.map { it.weight }
            val device = if (Build.VERSION.SDK_INT >= 29) systemFiles[familyKey(font.family)].orEmpty().flatMap(::facesOf).filter { (it.style.slant == 1) == font.italic }.map { it.style.weight } else emptyList()
            (bundled + listed + open + cached + device + font.weight).filter { it in 1..1000 }.distinct().associateWith { FontName("googlefonts", font.family, it, font.italic).xml }
        }
        return FontChoices(axes, if (weights.size > 1) weights.toSortedMap() else emptyMap())
    }
    class Imported(val fonts: List<FontName>, val failures: List<Pair<String, FontProblem>>)
    suspend fun import(uri: Uri): FontName = withContext(Dispatchers.IO) { store(displayName(uri), read(uri, MAX_FONT_BYTES)) }
    suspend fun importAll(uri: Uri): Imported = withContext(Dispatchers.IO) {
        val filename = displayName(uri)
        val head = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(4)
                var read = 0
                while (read < 4) {
                    val n = input.read(buf, read, 4 - read)
                    if (n < 0) break
                    read += n
                }
                buf.copyOf(read)
            } ?: throw FontImportError(FontProblem.Unreadable)
        } catch (e: FontImportError) {
            return@withContext Imported(emptyList(), listOf(filename to e.problem))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            unreadable("open $filename", e)
            return@withContext Imported(emptyList(), listOf(filename to FontProblem.Unreadable))
        }
        if (!isZip(head) && !filename.endsWith(".zip", ignoreCase = true)) {
            return@withContext try {
                Imported(listOf(store(filename, read(uri, MAX_FONT_BYTES))), emptyList())
            } catch (e: FontImportError) {
                Imported(emptyList(), listOf(filename to e.problem))
            }
        }
        val fonts = mutableListOf<FontName>()
        val failures = mutableListOf<Pair<String, FontProblem>>()
        var any = false
        try {
            streamZipFonts({ limitedZipStream(uri) }) { name, bytes ->
                any = true
                try { fonts += store(name, bytes) } catch (e: FontImportError) { failures += name to e.problem }
            }
        } catch (e: FontImportError) {
            return@withContext Imported(fonts, failures + (filename to e.problem))
        }
        if (!any) return@withContext Imported(emptyList(), listOf(filename to FontProblem.NoFonts))
        Imported(fonts, failures)
    }
    private fun limitedZipStream(uri: Uri): java.io.InputStream {
        val inner = try {
            context.contentResolver.openInputStream(uri) ?: throw FontImportError(FontProblem.Unreadable)
        } catch (e: FontImportError) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            unreadable("open the zip", e)
            throw FontImportError(FontProblem.Unreadable)
        }
        return object : java.io.FilterInputStream(inner) {
            private var seen = 0L
            private fun add(n: Int) {
                if (n > 0) {
                    seen += n
                    if (seen > MAX_ZIP_BYTES) throw FontImportError(FontProblem.ZipTooBig)
                }
            }
            override fun read(): Int = super.read().also { if (it >= 0) add(1) }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also(::add)
        }
    }
    private fun displayName(uri: Uri): String = runCatching { context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } }.getOrNull() ?: uri.lastPathSegment ?: "font"
    private fun read(uri: Uri, limit: Int): ByteArray = try {
        context.contentResolver.openInputStream(uri)?.use { input -> ByteArrayOutputStream().also { copyLimited(input, it, limit) }.toByteArray() }
    } catch (e: FontImportError) { throw e }
    catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (e: Exception) { unreadable("read", e); null } ?: throw FontImportError(FontProblem.Unreadable)
    private fun unreadable(step: String, e: Exception) {
        app.absentmotion.platform.Log.w("AMFonts", "font import: cannot $step", e)
        app.absentmotion.library.CrashLogs.note("font import: cannot $step (${e.javaClass.simpleName}: ${e.message?.take(120)})")
    }
    private fun store(filename: String, raw: ByteArray): FontName {
        val (bytes, kind) = checkedFont(raw)
        val stem = filename.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
            .replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").take(80).trim(' ', '.').ifBlank { "font" }
        val safeStem = if (WindowsDeviceName.containsMatchIn(stem)) "_$stem" else stem
        return synchronized(ImportLock) {
            try {
                Files.createDirectories(imported.toPath())
                val duplicate = imported.listFiles().orEmpty().any { file ->
                    file.isFile && file.extension.lowercase() in ImportableSfntExtensions && !Files.isSymbolicLink(file.toPath()) &&
                        file.length() == bytes.size.toLong() && matchesBytes(file, bytes)
                }
                if (duplicate) throw FontImportError(FontProblem.AlreadyImported)

                val pending = File.createTempFile(".font-", ".part", imported)
                try {
                    pending.writeBytes(bytes)
                    if (!PlatformFeatures.desktop && runCatching { Typeface.Builder(pending).setWeight(400).setItalic(false).build() }.getOrNull() == null) throw FontImportError(FontProblem.Corrupted)
                    var number = 0
                    lateinit var destination: File
                    while (true) {
                        val suffix = if (number == 0) "" else "-$number"
                        destination = File(imported, "$safeStem$suffix.${kind.extension}")
                        try {
                            Files.move(pending.toPath(), destination.toPath())
                            break
                        } catch (_: FileAlreadyExistsException) {
                            number++
                        }
                    }
                    fontRevision.update { it + 1 }
                    FontName("imported", destination.name)
                } finally {
                    pending.delete()
                }
            } catch (e: IOException) {
                unreadable("save $filename", e)
                throw FontImportError(FontProblem.Unreadable)
            } catch (e: SecurityException) {
                unreadable("save $filename", e)
                throw FontImportError(FontProblem.Unreadable)
            }
        }
    }
    private fun matchesBytes(file: File, expected: ByteArray): Boolean = runCatching {
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            var offset = 0
            while (offset < expected.size) {
                val n = input.read(buf, 0, minOf(buf.size, expected.size - offset))
                if (n <= 0) return false
                for (i in 0 until n) if (buf[i] != expected[offset + i]) return false
                offset += n
            }
            input.read() < 0
        }
    }.getOrDefault(false)
    private fun checkFont(file: File) = checkNotNull(Typeface.Builder(file).build()) { "Not a font." }
    suspend fun resolve(name: String, download: Boolean = false): File? = withContext(Dispatchers.IO) {
        localFile(name)?.let { found ->
            val now = System.currentTimeMillis()
            if (found.parentFile == cache && now - found.lastModified() > 86_400_000L) found.setLastModified(now)
            return@withContext found
        }
        val font = FontName.parse(name)
        if (!download || font.source != "googlefonts") return@withContext null
        val now = System.currentTimeMillis()
        if (failed.size > 64) failed.entries.removeIf { now - it.value >= 60_000 }
        downloadLocks.getOrPut(name) { Mutex() }.withLock {
            localFile(name)?.let { return@withLock it }
            if (System.currentTimeMillis() - (failed[name] ?: 0L) < 60_000) return@withLock null
            runCatching {
                val open = openFamily(font.family)
                if (open != null) {
                    val file = checkNotNull(open.file(font))
                    val bytes = ByteArrayOutputStream().also { out -> request(file.url) { copyLimited(it, out, file.size) } }.toByteArray()
                    check(file.matches(bytes))
                    return@runCatching keep(name) { it.writeBytes(checkedFont(bytes).first) }
                }
                val css = styleCss(font) ?: renderFile(name)?.let { return@withLock it }
                    ?: googleFonts().firstOrNull { GoogleFonts.key(it.family) == GoogleFonts.key(font.family) }?.nearest(font.weight, font.italic)?.takeIf { it != font }?.let(::styleCss)
                    ?: error(AppText.get(R.string.font_err_unavailable))
                val fontUrl = Regex("url\\((https://fonts\\.gstatic\\.com/[^)]+)\\)").find(css)?.groupValues?.get(1) ?: error(AppText.get(R.string.font_err_unavailable))
                keep(name) { temporary -> request(fontUrl) { input -> temporary.outputStream().use { copyLimited(input, it) } } }
            }.onSuccess { failed.remove(name) }.getOrElse { if (it is app.absentmotion.platform.MobileDataRefused) mobileRefused = true; failed[name] = System.currentTimeMillis(); null }
        }
    }
    private fun keep(name: String, write: (File) -> Unit): File {
        val temporary = File.createTempFile("download-", ".font", cache)
        try {
            write(temporary)
            checkFont(temporary)
            val destination = cachedFile(name)
            check(temporary.renameTo(destination))
            fontRevision.update { it + 1 }
            pruneGoogleCache(destination)
            return destination
        } finally { temporary.delete() }
    }
    @Volatile private var mobileRefused = false
    private fun pruneGoogleCache(current: File, keep: Int = 256) {
        val files = cache.listFiles() ?: return
        if (files.size <= keep + 16) return
        files.sortedBy { it.lastModified() }.dropLast(keep).forEach { if (it != current) runCatching { it.delete() } }
    }
    private fun styleCss(font: FontName): String? = runCatching {
        request("https://fonts.googleapis.com/css2?family=${Uri.encode(font.family)}:ital,wght@${if (font.italic) 1 else 0},${font.weight}") { it.reader().readText() }
    }.getOrElse { if (it is app.absentmotion.platform.MobileDataRefused) throw it else null }
    suspend fun fetchMissing(scene: Scene, again: (suspend () -> Boolean)? = null): List<String> {
        val missing = scene.fontNames().filter { FontName.parse(it).source == "googlefonts" && resolve(it, download = true) == null }
        if (missing.isEmpty() || again?.invoke() != true) return missing
        missing.forEach { failed.remove(it) }
        return missing.filter { resolve(it, download = true) == null }
    }
    private fun <T> request(url: String, read: (java.io.InputStream) -> T): T {
        val target = URL(url)
        require(target.protocol == "https" && (target.host in listOf("fonts.googleapis.com", "fonts.gstatic.com", "fonts.google.com") || OpenFonts.allows(url)))
        app.absentmotion.platform.MobileData.check(quiet = mobileRefused)
        val connection = target.openConnection() as HttpsURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 10000
        connection.readTimeout = 10000
        connection.setRequestProperty("User-Agent", "AbsentMotion/1.0")
        return try { check(connection.responseCode == 200); connection.inputStream.use(read) } finally { connection.disconnect() }
    }
    private fun copyLimited(input: java.io.InputStream, output: java.io.OutputStream, limit: Int = MAX_FONT_BYTES) {
        val bytes = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(bytes)
            if (count < 0) break
            total += count
            if (total > limit) throw FontImportError(FontProblem.TooLarge)
            output.write(bytes, 0, count)
        }
    }
}

class FontChoices(val axes: List<FontAxis>, val weights: Map<Int, String>)

internal fun weightAxis(font: FontName, file: File?): Boolean = font.source != "imported" && file?.name?.contains("-Variable") == true

internal fun sameWriting(a: java.util.Locale, b: java.util.Locale): Boolean {
    fun script(l: java.util.Locale) = l.script.ifEmpty { if (l.language == "zh") if (l.country in setOf("TW", "HK", "MO")) "Hant" else "Hans" else "" }
    return a.language == b.language && script(a) == script(b)
}

enum class EmojiStyle(val id: String) {
    System("system"),
    Android("android"),
    Custom("custom");

    companion object {
        fun fromId(value: String?): EmojiStyle? = entries.firstOrNull { it.id == value }
    }
}

private data class EmojiHeaderStamp(val path: String, val length: Long, val modified: Long, val valid: Boolean)

@Volatile private var lastEmojiHeader: EmojiHeaderStamp? = null

internal fun resolveEmojiStyle(stored: String?, legacyAndroid: Boolean): EmojiStyle =
    EmojiStyle.fromId(stored) ?: if (legacyAndroid) EmojiStyle.Android else EmojiStyle.System

internal fun migrateEmojiStyle(prefs: android.content.SharedPreferences): EmojiStyle {
    val existing = EmojiStyle.fromId(prefs.getString(FontLibrary.EMOJI_STYLE, null))
    if (existing != null) return existing
    val migrated = resolveEmojiStyle(null, prefs.getBoolean(FontLibrary.ANDROID_EMOJI, false))
    if (prefs.contains(FontLibrary.ANDROID_EMOJI)) {
        prefs.edit().putString(FontLibrary.EMOJI_STYLE, migrated.id).apply()
    }
    return migrated
}

internal fun isValidEmojiHeader(file: File): Boolean {
    val length = file.length()
    if (length !in 12L..MAX_FONT_BYTES.toLong()) return false
    val modified = file.lastModified()
    val path = file.path
    val cached = lastEmojiHeader
    if (cached != null && cached.path == path && cached.length == length && cached.modified == modified) {
        return cached.valid
    }
    val valid = runCatching {
        val header = ByteArray(12)
        val read = file.inputStream().use { input ->
            var offset = 0
            while (offset < header.size) {
                val n = input.read(header, offset, header.size - offset)
                if (n < 0) break
                offset += n
            }
            offset
        }
        val kind = if (read == header.size) fontKind(header) else null
        when (kind) {
            FontKind.Ttf, FontKind.Otf -> {
                val count = ((header[4].toInt() and 0xFF) shl 8) or (header[5].toInt() and 0xFF)
                count >= 1 && 12L + count * 16L <= length
            }
            FontKind.Ttc -> {
                val count = ((header[8].toInt() and 0xFF) shl 24) or ((header[9].toInt() and 0xFF) shl 16) or
                    ((header[10].toInt() and 0xFF) shl 8) or (header[11].toInt() and 0xFF)
                count in 1..1000 && 12L + count * 4L <= length
            }
            else -> false
        }
    }.getOrDefault(false)
    lastEmojiHeader = EmojiHeaderStamp(path, length, modified, valid)
    return valid
}

internal fun resolveCustomEmojiFile(dir: File, fileName: String?): File? {
    if (fileName.isNullOrBlank() || fileName.contains('/') || fileName.contains('\\')) return null
    if (fileName == "." || fileName == "..") return null
    val file = File(dir, fileName)
    if (!file.isFile || Files.isSymbolicLink(file.toPath())) return null
    return file.takeIf(::isValidEmojiHeader)
}

internal fun emojiSelection(style: EmojiStyle, customFileName: String?, dir: File): Pair<EmojiStyle, File?> =
    if (style == EmojiStyle.Custom) {
        resolveCustomEmojiFile(dir, customFileName)?.let { EmojiStyle.Custom to it } ?: (EmojiStyle.System to null)
    } else {
        style to null
    }

internal fun emojiIdentity(style: EmojiStyle, customFileName: String?, dir: File): String {
    val (resolved, file) = emojiSelection(style, customFileName, dir)
    return if (resolved == EmojiStyle.Custom && file != null) {
        "custom:${file.name}:${file.length()}:${file.lastModified()}"
    } else {
        resolved.id
    }
}
