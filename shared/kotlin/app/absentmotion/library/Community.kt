package app.absentmotion.library

import app.absentmotion.BuildConfig
import app.absentmotion.effects.AddedEffect
import app.absentmotion.effects.AddedEffectMaxBytes
import app.absentmotion.effects.AddedEffectPrefix
import app.absentmotion.effects.AddedEffectUse
import app.absentmotion.effects.addedEffectKey
import app.absentmotion.effects.addedEffectVersion
import app.absentmotion.effects.readAddedEffectEntries
import app.absentmotion.effects.isAddedEffectFile
import app.absentmotion.engine.EngineThread
import app.absentmotion.platform.Context
import app.absentmotion.export.ExportSettings
import app.absentmotion.model.Scene
import app.absentmotion.model.mapMediaUris
import app.absentmotion.platform.encodeRgba
import app.absentmotion.ui.home.GitHubReleaseAssetHosts
import app.absentmotion.ui.home.HOME_PAGE
import app.absentmotion.ui.home.UPSTREAM_HOME
import app.absentmotion.ui.home.TrustedHttp
import app.absentmotion.ui.home.UpdateSource
import app.absentmotion.ui.home.isSha256
import app.absentmotion.ui.home.sha256Of
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.text.Collator
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import app.absentmotion.ui.editor.matchesSearch

private val COMMUNITY_OWNER = UPSTREAM_HOME.removePrefix("https://github.com/").substringBefore('/')
val COMMUNITY_RAW = "https://raw.githubusercontent.com/$COMMUNITY_OWNER/AbsentMotion-Community/main/"
private val OPEN_MOTION_COMMUNITY_OWNER = HOME_PAGE.removePrefix("https://github.com/").substringBefore('/')
val OPEN_MOTION_COMMUNITY_RAW = "https://raw.githubusercontent.com/$OPEN_MOTION_COMMUNITY_OWNER/Open-Motion-Community/main/"

enum class CommunityOrigin { OpenMotion, AbsentMotion }

private const val INDEX_MAX_BYTES = 4L shl 20
private const val THUMB_MAX_BYTES = 4L shl 20
internal const val EFFECT_PICTURE_MAX_BYTES = 150L shl 10
private const val PICTURE_DOWNLOADS = 24

internal fun <T> inParallel(count: Int, threads: Int, work: (Int) -> T): List<T> {
    if (count <= 1) return List(count, work)
    val pool = java.util.concurrent.Executors.newFixedThreadPool(minOf(threads, count))
    try {
        return List(count) { i -> pool.submit(java.util.concurrent.Callable { work(i) }) }.map { it.get() }
    } finally {
        pool.shutdownNow()
    }
}
private const val PRESET_PROBES = 5
private const val PRESET_PROBE_SIDE = 64
private const val PRESET_PICTURE_SIDE = 512
private val NAME_REGEX = Regex("^[a-z0-9-]{1,48}$")
private const val COMMUNITY_RELEASE = "items"
private const val COUNTS_MAX_BYTES = 4L shl 20
private const val COUNTS_CACHE_MAX_BYTES = 512L shl 10
internal const val COMMUNITY_COUNTS_TTL_MS = 60 * 60 * 1000L
private val ASSET_REGEX = Regex("[A-Za-z0-9._-]{1,120}")
private val PATH_REGEX = Regex("^[A-Za-z0-9._/-]+$")

internal object CommunitySource : UpdateSource {
    private const val HOST = "raw.githubusercontent.com"
    private val PREFIX = "/${COMMUNITY_OWNER.lowercase(Locale.ROOT)}/absentmotion-community/main/"

    override val releases: String = COMMUNITY_RAW

    override fun asset(tag: String, name: String): String =
        "$COMMUNITY_RAW${name.trimStart('/')}"

    override fun allows(url: URI, first: Boolean): Boolean {
        if (!url.isAbsolute || url.isOpaque || !url.scheme.equals("https", ignoreCase = true)) return false
        val authority = url.rawAuthority ?: return false
        if ('@' in authority || '\\' in authority) return false
        if (url.rawUserInfo != null || url.userInfo != null) return false
        if (url.rawFragment != null || url.fragment != null) return false
        if (url.port != -1 && url.port != 443) return false
        val host = url.host?.lowercase(Locale.ROOT) ?: return false
        if (host != HOST) return false
        val rawPath = url.rawPath ?: return false
        val path = url.path ?: return false
        if ('\\' in rawPath || '\\' in path) return false
        if (!rawPath.lowercase(Locale.ROOT).startsWith(PREFIX) || !path.lowercase(Locale.ROOT).startsWith(PREFIX)) return false
        if (rawPath.split('/').any { it == "." || it == ".." }) return false
        if (path.split('/').any { it == "." || it == ".." }) return false
        return true
    }
}

internal object CommunityReleaseSource : UpdateSource {
    private val repository = "$COMMUNITY_OWNER/AbsentMotion-Community"
    private val releasePath = "/$repository/releases/download/$COMMUNITY_RELEASE/"
    override val releases = "https://api.github.com/repos/$repository/releases/tags/$COMMUNITY_RELEASE"

    override fun asset(tag: String, name: String) = "https://github.com$releasePath$name"

    override fun allows(url: URI, first: Boolean): Boolean {
        if (!standardHttps(url)) return false
        val host = url.host?.lowercase(Locale.ROOT) ?: return false
        val path = url.rawPath.orEmpty()
        if (host == "github.com" && path.startsWith(releasePath, ignoreCase = true)) {
            return validCommunityAsset(path.substring(releasePath.length))
        }
        return !first && host in GitHubReleaseAssetHosts &&
            '\\' !in path && path.split('/').none { it == "." || it == ".." }
    }
}

private object CommunityCountsSource : UpdateSource by CommunityReleaseSource {
    override fun allows(url: URI, first: Boolean): Boolean =
        standardHttps(url) && url.toString().equals(releases, ignoreCase = true)
}

internal object OpenMotionCommunitySource : UpdateSource {
    private const val HOST = "raw.githubusercontent.com"
    private val PREFIX = "/${OPEN_MOTION_COMMUNITY_OWNER.lowercase(Locale.ROOT)}/open-motion-community/main/"

    override val releases: String = OPEN_MOTION_COMMUNITY_RAW

    override fun asset(tag: String, name: String): String =
        "$OPEN_MOTION_COMMUNITY_RAW${name.trimStart('/')}"

    override fun allows(url: URI, first: Boolean): Boolean {
        if (!url.isAbsolute || url.isOpaque || !url.scheme.equals("https", ignoreCase = true)) return false
        val authority = url.rawAuthority ?: return false
        if ('@' in authority || '\\' in authority) return false
        if (url.rawUserInfo != null || url.userInfo != null) return false
        if (url.rawFragment != null || url.fragment != null) return false
        if (url.port != -1 && url.port != 443) return false
        val host = url.host?.lowercase(Locale.ROOT) ?: return false
        if (host != HOST) return false
        val rawPath = url.rawPath ?: return false
        val path = url.path ?: return false
        if ('\\' in rawPath || '\\' in path) return false
        if (!rawPath.lowercase(Locale.ROOT).startsWith(PREFIX) || !path.lowercase(Locale.ROOT).startsWith(PREFIX)) return false
        if (rawPath.split('/').any { it == "." || it == ".." }) return false
        if (path.split('/').any { it == "." || it == ".." }) return false
        return true
    }
}

internal object OpenMotionCommunityReleaseSource : UpdateSource {
    private val repository = "$OPEN_MOTION_COMMUNITY_OWNER/Open-Motion-Community"
    private val releasePath = "/$repository/releases/download/$COMMUNITY_RELEASE/"
    override val releases = "https://api.github.com/repos/$repository/releases/tags/$COMMUNITY_RELEASE"

    override fun asset(tag: String, name: String) = "https://github.com$releasePath$name"

    override fun allows(url: URI, first: Boolean): Boolean {
        if (!standardHttps(url)) return false
        val host = url.host?.lowercase(Locale.ROOT) ?: return false
        val path = url.rawPath.orEmpty()
        if (host == "github.com" && path.startsWith(releasePath, ignoreCase = true)) {
            return validCommunityAsset(path.substring(releasePath.length))
        }
        return !first && host in GitHubReleaseAssetHosts &&
            '\\' !in path && path.split('/').none { it == "." || it == ".." }
    }
}

private object OpenMotionCommunityCountsSource : UpdateSource by OpenMotionCommunityReleaseSource {
    override fun allows(url: URI, first: Boolean): Boolean =
        standardHttps(url) && url.toString().equals(releases, ignoreCase = true)
}

private fun validCommunityAsset(name: String) = ASSET_REGEX.matches(name) && name != "." && name != ".."

internal fun isCommunityReleaseSource(source: UpdateSource): Boolean =
    source === CommunityReleaseSource || source === OpenMotionCommunityReleaseSource

internal fun communityRawSource(item: CommunityItem): UpdateSource =
    if (CommunityFeed.source !== CommunitySource) CommunityFeed.source
    else if (item.origin == CommunityOrigin.OpenMotion) OpenMotionCommunitySource
    else CommunitySource

internal fun communityDownloadSource(item: CommunityItem): UpdateSource {
    if (CommunityFeed.source !== CommunitySource) {
        return if (item.asset?.let(::validCommunityAsset) == true) CommunityReleaseSource else CommunityFeed.source
    }
    return if (item.origin == CommunityOrigin.OpenMotion) {
        if (item.asset?.let(::validCommunityAsset) == true) OpenMotionCommunityReleaseSource else OpenMotionCommunitySource
    } else {
        if (item.asset?.let(::validCommunityAsset) == true) CommunityReleaseSource else CommunitySource
    }
}

internal fun communityDownloadUrl(item: CommunityItem, source: UpdateSource = communityDownloadSource(item)): String =
    if (isCommunityReleaseSource(source)) source.asset(COMMUNITY_RELEASE, requireNotNull(item.asset)) else source.asset("", item.file)

internal fun parseCommunityDownloadCounts(text: String): Map<String, Long> {
    val assets = JSONObject(text).getJSONArray("assets")
    return buildMap {
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            val name = asset.opt("name") as? String ?: continue
            val count = communityCount(asset.opt("download_count")) ?: continue
            if (validCommunityAsset(name)) put(name, count)
        }
    }
}

private fun communityCount(value: Any?): Long? = when (value) {
    is Int -> value.toLong()
    is Long -> value
    else -> null
}?.takeIf { it >= 0 }

internal class CommunityCountsCache(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    private data class Entry(val fetchedAt: Long, val counts: Map<String, Long>)
    private var entry: Entry? = null

    @Synchronized
    fun counts(fetch: () -> Map<String, Long>): Map<String, Long> {
        val timestamp = now()
        val current = entry ?: read()
        if (current != null && timestamp - current.fetchedAt in 0L until COMMUNITY_COUNTS_TTL_MS) {
            entry = current
            return current.counts
        }
        val counts = try {
            fetch()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is InterruptedIOException && e !is java.net.SocketTimeoutException) return current?.counts.orEmpty()
            emptyMap()
        }
        entry = Entry(timestamp, counts)
        runCatching {
            val bytes = JSONObject().put("fetchedAt", timestamp).put("counts", JSONObject(counts)).toString().toByteArray()
            if (bytes.size <= COUNTS_CACHE_MAX_BYTES) keepCached(file, bytes)
        }
        return counts
    }

    private fun read(): Entry? = runCatching {
        if (!file.isFile || file.length() !in 1L..COUNTS_CACHE_MAX_BYTES) return null
        val root = JSONObject(file.readText())
        val counts = root.getJSONObject("counts")
        Entry(root.getLong("fetchedAt"), counts.keys().asSequence().mapNotNull { name ->
            if (validCommunityAsset(name)) communityCount(counts.opt(name))?.let { name to it } else null
        }.toMap())
    }.getOrNull()
}

internal object CommunityFeed {
    @Volatile var source: UpdateSource = CommunitySource
}

enum class CommunityKind(
    val id: String,
    val folder: String,
    val maxBytes: Long
) {
    Bundle("bundle", "bundles", 20L shl 20),
    Preset("preset", "presets", 1L shl 20),
    Effect("effect", "effects", AddedEffectMaxBytes.toLong()),
    Brush("brush", "brushes", app.absentmotion.brushes.BrushFileMaxBytes.toLong()),
    Tool("tool", "tools", app.absentmotion.tools.custom.MAX_SIGNED_PACKAGE_BYTES),
    Theme("theme", "themes", app.absentmotion.ui.theme.Themes.MAX_BYTES.toLong())
}

internal fun communityThemeText(file: File): String {
    if (file.length() !in 1L..CommunityKind.Theme.maxBytes) throw CommunityDamagedException("Theme file exceeds size limit")
    return file.readText().also { app.absentmotion.ui.theme.ThemeFile.parse(it) }
}

internal const val OfficialPackMaxBytes = 8L shl 20

internal fun communityLimit(kind: CommunityKind, file: String, official: Boolean = false): Long = when {
    file.endsWith(".absproj") -> CommunityKind.Bundle.maxBytes
    official && kind == CommunityKind.Effect -> OfficialPackMaxBytes
    else -> kind.maxBytes
}

data class CommunityEffectContent(val id: String, val name: String, val version: Long, val thumbnail: String? = null, val hero: String? = null)

internal fun communityEffectPicture(bytes: ByteArray, hero: Boolean): Boolean {
    if (bytes.size < 21 || bytes.size > EFFECT_PICTURE_MAX_BYTES) return false
    val head = String(bytes, 0, 16, Charsets.ISO_8859_1)
    return head.startsWith("RIFF") && head.substring(8, 12) == "WEBP" && !(hero && head.endsWith("VP8X") && (bytes[20].toInt() and 2) != 0)
}

internal fun CommunityItem.installedIn(catalog: app.absentmotion.effects.EffectCatalog): Boolean =
    kind == CommunityKind.Effect && contents.isNotEmpty() &&
        contents.all { c -> (catalog.find(app.absentmotion.effects.AddedEffectPrefix + c.id)?.addedVersion ?: 0L) >= c.version }

data class CommunityItem(
    val kind: CommunityKind,
    val name: String,
    val title: String,
    val creator: String,
    val description: String,
    val tags: List<String>,
    val added: String,
    val file: String,
    val bytes: Long,
    val sha256: String,
    val thumbnail: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val lengthMs: Long = 0L,
    val credit: String? = null,
    val contents: List<CommunityEffectContent> = emptyList(),
    val minVersion: Int = 0,
    val asset: String? = null,
    val official: Boolean = false,
    val tooNew: Set<String> = emptySet(),
    val cover: String? = null,
    val origin: CommunityOrigin = CommunityOrigin.AbsentMotion,
)

internal fun CommunityItem.coverContent(): CommunityEffectContent? = contents.firstOrNull { it.id == cover } ?: contents.firstOrNull()

internal fun CommunityItem.runnable(entries: List<Pair<String, Result<AddedEffect>>>) =
    entries.filter { it.second.getOrNull()?.definition?.key !in tooNew }

data class CommunityIndex(
    val items: List<CommunityItem>,
    val tooNew: Boolean = false,
    val unavailableEffects: List<CommunityItem> = emptyList(),
    val revokedTools: Set<String> = emptySet(),
)

class CommunityDamagedException(message: String) : IOException(message)

internal class CommunityItemUnavailable : IOException()

internal class CommunityWriteException(cause: Exception) : IOException(cause)

internal fun CommunityIndex.effectPacks(missing: List<AddedEffectUse>): Map<CommunityItem, List<AddedEffectUse>> {
    val remaining = missing.toMutableList()
    val candidates = items.filter { it.kind == CommunityKind.Effect }.associateWith { pack ->
        missing.filter { use -> pack.contents.any { it.id == use.id.removePrefix(AddedEffectPrefix) && it.version >= use.version } }
    }.toMutableMap()
    val chosen = linkedMapOf<CommunityItem, List<AddedEffectUse>>()
    while (remaining.isNotEmpty()) {
        val matches = candidates.mapValues { (_, uses) -> uses.filter { it in remaining } }
        val best = matches.maxWithOrNull(compareBy<Map.Entry<CommunityItem, List<AddedEffectUse>>>(
            { it.value.size }, { (item, uses) -> uses.count { it.pack == item.name } },
        )) ?: break
        if (best.value.isEmpty()) break
        chosen[best.key] = best.value
        remaining.removeAll(best.value.toSet())
        candidates.remove(best.key)
    }
    return chosen
}

fun safeCommunityPath(path: String, folder: String): Boolean {
    if (path.isEmpty() || folder.isEmpty()) return false
    if (path.startsWith("/") || path.endsWith("/")) return false
    if (folder.startsWith("/")) return false
    if (!PATH_REGEX.matches(path) || !PATH_REGEX.matches(folder)) return false
    val prefix = if (folder.endsWith('/')) folder else "$folder/"
    if (!path.startsWith(prefix) || path.length <= prefix.length) return false
    if (path.split('/').any { it.isEmpty() || it == "." || it == ".." }) return false
    if (folder.trimEnd('/').split('/').any { it.isEmpty() || it == "." || it == ".." }) return false
    return true
}

private val BuiltInCommunityTools = setOf("frame-grab")

fun parseCommunityIndex(text: String, versionCode: Int, origin: CommunityOrigin = CommunityOrigin.AbsentMotion): CommunityIndex {
    val root = JSONObject(text)
    val format = root.optString("format", "")
    val version = root.optInt("version", -1)
    if (format != "absentmotion-community" || version != 2) {
        return CommunityIndex(emptyList(), tooNew = true)
    }
    val arr = root.optJSONArray("items") ?: return CommunityIndex(emptyList())
    val items = ArrayList<CommunityItem>(arr.length())
    val unavailableEffects = ArrayList<CommunityItem>()
    val seen = HashSet<String>()
    for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val kind = when (obj.optString("kind", "")) {
            CommunityKind.Bundle.id -> CommunityKind.Bundle
            CommunityKind.Preset.id -> CommunityKind.Preset
            CommunityKind.Effect.id -> CommunityKind.Effect
            CommunityKind.Brush.id -> CommunityKind.Brush
            CommunityKind.Tool.id -> CommunityKind.Tool
            CommunityKind.Theme.id -> CommunityKind.Theme
            else -> continue
        }
        val minVersion = obj.optInt("minVersion", 0)
        if (minVersion > versionCode && kind != CommunityKind.Effect) continue
        val name = obj.optString("name", "")
        if (!NAME_REGEX.matches(name) || (kind == CommunityKind.Tool && name in BuiltInCommunityTools)) continue
        val folder = "${kind.folder}/$name/"
        val file = obj.optString("file", "")
        if (!safeCommunityPath(file, folder) || (kind == CommunityKind.Effect && !isAddedEffectFile(file)) || (kind == CommunityKind.Brush && !file.endsWith(".ambrush")) || (kind == CommunityKind.Tool && !file.endsWith(".amtool")) || (kind == CommunityKind.Theme && !file.endsWith(".json"))) continue
        val rawThumb = if (kind != CommunityKind.Bundle || obj.isNull("thumbnail")) "" else obj.optString("thumbnail", "")
        if (rawThumb.isNotEmpty() && !safeCommunityPath(rawThumb, folder)) continue
        val bytes = obj.optLong("bytes", -1L)
        val official = kind == CommunityKind.Effect && obj.optBoolean("official", false)
        if (bytes <= 0L || bytes > communityLimit(kind, file, official)) continue
        val sha256 = obj.optString("sha256", "")
        if (!isSha256(sha256) || !seen.add("${kind.id}/$name")) continue
        val title = obj.optString("title", "").trim().take(80)
        val creator = obj.optString("creator", "").trim().take(80)
        val description = obj.optString("description", "").trim().take(500)
        val tagsArr = obj.optJSONArray("tags")
        val tags = ArrayList<String>(8)
        if (tagsArr != null) {
            for (j in 0 until tagsArr.length()) {
                if (tags.size >= 8) break
                val tag = tagsArr.optString(j, "").trim().take(30)
                if (tag.isNotEmpty()) tags.add(tag)
            }
        }
        val added = obj.optString("added", "").trim().take(32)
        val width = obj.optInt("width", 0).coerceAtLeast(0)
        val height = obj.optInt("height", 0).coerceAtLeast(0)
        val lengthMs = obj.optLong("lengthMs", 0L).coerceAtLeast(0L)
        val entries = if (kind == CommunityKind.Effect) obj.optJSONArray("contents") else null
        val tooNew = mutableSetOf<String>()
        val contents = if (entries == null) emptyList() else (0 until entries.length()).mapNotNull { j ->
            val entry = entries.optJSONObject(j) ?: return@mapNotNull null
            val id = entry.opt("id") as? String ?: return@mapNotNull null
            val label = (entry.opt("name") as? String)?.trim()?.take(80) ?: return@mapNotNull null
            val version = addedEffectVersion(entry.opt("version")) ?: return@mapNotNull null
            fun picture(field: String, extension: String) = (entry.opt(field) as? String)?.takeIf { safeCommunityPath(it, folder) && it.endsWith(extension) }
            if (label.isEmpty() || !addedEffectKey.matches(id)) null
            else if (entry.optInt("minVersion", 0) > versionCode) null.also { tooNew += id }
            else CommunityEffectContent(id, label, version, picture("thumbnail", ".webp"), picture("hero", ".webp"))
        }
        val target = if (minVersion > versionCode) unavailableEffects else items
        target.add(
            CommunityItem(
                kind = kind,
                name = name,
                title = title,
                creator = creator,
                description = description,
                tags = tags,
                added = added,
                file = file,
                bytes = bytes,
                sha256 = sha256,
                thumbnail = rawThumb.ifEmpty { null } ?: (obj.opt("thumbnail") as? String)?.takeIf { kind == CommunityKind.Effect && it.endsWith(".webp") && safeCommunityPath(it, folder) }
                    ?: (obj.opt("logo") as? String)?.takeIf { kind == CommunityKind.Tool && it.endsWith(".svg") && safeCommunityPath(it, folder) },
                width = width,
                height = height,
                lengthMs = lengthMs,
                credit = (obj.opt("credit") as? String)?.trim()?.take(500)?.takeIf { it.isNotEmpty() },
                contents = contents,
                minVersion = minVersion,
                asset = (obj.opt("asset") as? String)?.takeIf(::validCommunityAsset),
                official = official,
                tooNew = tooNew,
                cover = (obj.opt("cover") as? String)?.takeIf { cover -> contents.any { it.id == cover } },
                origin = origin,
            )
        )
    }
    val revoked = root.optJSONArray("revokedTools")?.let { list -> (0 until minOf(list.length(), 10_000)).mapNotNull { (list.opt(it) as? String)?.takeIf(::isSha256) }.toSet() }.orEmpty()
    return CommunityIndex(items, unavailableEffects = unavailableEffects, revokedTools = revoked)
}

internal fun mergeCommunityIndices(vararg indices: CommunityIndex): CommunityIndex {
    if (indices.isEmpty()) return CommunityIndex(emptyList())
    val items = ArrayList<CommunityItem>()
    val seen = HashSet<Pair<CommunityKind, String>>()
    val unavailable = ArrayList<CommunityItem>()
    val seenUnavailable = HashSet<Pair<CommunityKind, String>>()
    val revoked = HashSet<String>()
    for (idx in indices) {
        for (item in idx.items) {
            if (seen.add(item.kind to item.name)) items.add(item)
        }
        for (item in idx.unavailableEffects) {
            if (seenUnavailable.add(item.kind to item.name)) unavailable.add(item)
        }
        revoked.addAll(idx.revokedTools)
    }
    val tooNew = indices.all { it.tooNew }
    return CommunityIndex(items, tooNew = tooNew, unavailableEffects = unavailable, revokedTools = revoked)
}

internal class CommunityClient(
    private val cacheDir: File,
    private val http: (UpdateSource) -> TrustedHttp = { TrustedHttp(it) }
) {
    fun index(): CommunityIndex {
        val current = CommunityFeed.source
        if (current !== CommunitySource) {
            val text = app.absentmotion.ui.home.HttpCache(File(cacheDir, "http")).get(http(current), current.asset("", "index.json"), INDEX_MAX_BYTES.toInt())
                ?.toString(Charsets.UTF_8) ?: throw IOException("Community index unavailable")
            return parseCommunityIndex(text, BuildConfig.VERSION_CODE, CommunityOrigin.AbsentMotion)
        }
        val sources = listOf(
            OpenMotionCommunitySource to CommunityOrigin.OpenMotion,
            CommunitySource to CommunityOrigin.AbsentMotion,
        )
        val cache = app.absentmotion.ui.home.HttpCache(File(cacheDir, "http"))
        val fetched = inParallel(sources.size, sources.size) { i ->
            val (source, origin) = sources[i]
            try {
                val text = cache.get(http(source), source.asset("", "index.json"), INDEX_MAX_BYTES.toInt())
                    ?.toString(Charsets.UTF_8) ?: return@inParallel null
                parseCommunityIndex(text, BuildConfig.VERSION_CODE, origin)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }.filterNotNull()
        if (fetched.isEmpty()) throw IOException("Community index unavailable")
        return mergeCommunityIndices(*fetched.toTypedArray())
    }

    fun downloadCounts(): Map<String, Long> {
        val file = File(cacheDir, "community/download-counts.json")
        return countCaches.computeIfAbsent(file.absolutePath) { CommunityCountsCache(file) }.counts {
            val sources = if (CommunityFeed.source === CommunitySource) {
                listOf(CommunityCountsSource, OpenMotionCommunityCountsSource)
            } else {
                listOf(CommunityCountsSource)
            }
            val merged = linkedMapOf<String, Long>()
            var anyOk = false
            for (src in sources) {
                try {
                    val map = http(src).get(src.releases, mapOf("Accept" to "application/vnd.github+json")) { conn ->
                        if (conn.responseCode != 200 || conn.contentLengthLong > COUNTS_MAX_BYTES) throw IOException()
                        parseCommunityDownloadCounts(conn.inputStream.use { readBounded(it, COUNTS_MAX_BYTES).toString(Charsets.UTF_8) })
                    }
                    merged.putAll(map)
                    anyOk = true
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
            if (!anyOk) throw IOException()
            merged
        }
    }

    fun thumbnail(item: CommunityItem): ByteArray? =
        item.thumbnail?.let { rel -> pictureBytes(item, rel, THUMB_MAX_BYTES) { bytes -> validThumbnailBytes(rel, bytes) } }

    fun invalidateThumbnail(item: CommunityItem) {
        item.thumbnail?.let { rel ->
            if (safeCommunityPath(rel, "${item.kind.folder}/${item.name}/")) {
                File(cacheDir, "community/thumbs/" + sha256String(rel + item.sha256)).delete()
            }
        }
        if (item.kind == CommunityKind.Preset && isSha256(item.sha256)) {
            File(cacheDir, "community/thumbs/${item.sha256}.png").delete()
        } else if (item.kind == CommunityKind.Effect && isSha256(item.sha256)) {
            File(cacheDir, "community/thumbs/${item.sha256}").deleteRecursively()
        }
    }

    fun effectPicture(item: CommunityItem, rel: String?, hero: Boolean): File? =
        rel?.let { picture(item, it, EFFECT_PICTURE_MAX_BYTES) { bytes -> communityEffectPicture(bytes, hero) } }

    fun effectPictures(item: CommunityItem, done: (Int) -> Unit = {}): Map<String, Pair<ByteArray?, ByteArray?>> {
        fun read(rel: String?, hero: Boolean) = rel?.let { runCatching { pictureBytes(item, it, EFFECT_PICTURE_MAX_BYTES) { bytes -> communityEffectPicture(bytes, hero) } }.getOrNull() }
        val count = java.util.concurrent.atomic.AtomicInteger()
        var open = true
        try {
            return inParallel(item.contents.size, PICTURE_DOWNLOADS) { i ->
                val content = item.contents[i]
                (content.id to (read(content.thumbnail, false) to read(content.hero, true))).also { synchronized(count) { if (open) done(count.incrementAndGet()) } }
            }.toMap()
        } finally {
            synchronized(count) { open = false }
        }
    }

    private fun picture(item: CommunityItem, rel: String, limit: Long, valid: (ByteArray) -> Boolean): File? = fetchPicture(item, rel, limit, valid)?.first

    private fun pictureBytes(item: CommunityItem, rel: String, limit: Long, valid: (ByteArray) -> Boolean): ByteArray? =
        fetchPicture(item, rel, limit, valid)?.let { (file, bytes) -> bytes ?: file?.let { runCatching { it.readBytes() }.getOrNull() } }

    private fun fetchPicture(item: CommunityItem, rel: String, limit: Long, valid: (ByteArray) -> Boolean): Pair<File?, ByteArray?>? {
        if (!safeCommunityPath(rel, "${item.kind.folder}/${item.name}/")) return null
        val thumbsDir = File(cacheDir, "community/thumbs")
        val cached = File(thumbsDir, sha256String(rel + item.sha256))
        return synchronized(pictureLocks.getOrPut(cached.absolutePath) { Any() }) {
            if (cached.isFile && cached.length() in 1L..limit) {
                val existing = runCatching { cached.readBytes() }.getOrNull()
                if (existing != null && valid(existing)) {
                    val now = System.currentTimeMillis()
                    if (now - cached.lastModified() > 60_000L) cached.setLastModified(now)
                    return@synchronized cached to existing
                }
                cached.delete()
            }
            val source = communityRawSource(item)
            val bytes = http(source).get(source.asset("", rel)) { conn ->
                if (conn.responseCode !in 200..299) return@get null
                val length = conn.contentLengthLong
                if (length > limit) return@get null
                conn.inputStream.use { readBounded(it, limit) }
            } ?: return@synchronized null
            if (!valid(bytes)) return@synchronized null
            keepCached(cached, bytes)
            trimCommunityCache(thumbsDir, COMMUNITY_THUMBS_CACHE_BYTES, protect = cached)
            cached.takeIf { it.isFile } to bytes
        }
    }

    suspend fun presetPicture(item: CommunityItem, engine: EngineThread): ByteArray? {
        if (item.kind != CommunityKind.Preset || !isSha256(item.sha256)) return null
        val thumbsDir = File(cacheDir, "community/thumbs")
        val cached = File(thumbsDir, "${item.sha256}.png")
        if (cached.isFile && cached.length() in 1L..THUMB_MAX_BYTES) {
            try {
                val existing = cached.readBytes()
                if (validPictureBytes(existing)) {
                    val now = System.currentTimeMillis()
                    if (now - cached.lastModified() > 60_000L) cached.setLastModified(now)
                    return existing
                }
                cached.delete()
            } catch (_: IOException) {
            }
        }
        val file = download(item, preview = true)
        val unpacked = File(cacheDir, "community/preview/${UUID.randomUUID()}")
        val picture = (try {
            val scene = if (file.extension == "absproj") bundleScene(file, unpacked) else communityScene(file, MediaAccess.forPhone(cacheDir))
            scene?.let { renderPresetPicture(engine, it) }
        } finally {
            unpacked.deleteRecursively()
        }) ?: return null
        keepCached(cached, picture)
        trimCommunityCache(thumbsDir, COMMUNITY_THUMBS_CACHE_BYTES, protect = cached)
        return picture
    }

    suspend fun renderedEffectPictures(item: CommunityItem, engine: EngineThread, context: Context): Map<String, ByteArray> {
        if (item.kind != CommunityKind.Effect || !isSha256(item.sha256)) return emptyMap()
        val thumbsDir = File(cacheDir, "community/thumbs")
        val dir = File(thumbsDir, item.sha256)
        val complete = File(dir, ".complete")
        if (dir.isDirectory && complete.isFile) {
            val valid = dir.listFiles().orEmpty().filter { it.extension == "webp" && it.length() in 1L..THUMB_MAX_BYTES }
                .mapNotNull { file ->
                    val bytes = runCatching { file.readBytes() }.getOrNull()
                    if (bytes != null && validPictureBytes(bytes)) file.nameWithoutExtension to bytes else { file.delete(); null }
                }.toMap()
            if (valid.isNotEmpty()) {
                val now = System.currentTimeMillis()
                if (now - dir.lastModified() > 60_000L) dir.setLastModified(now)
                return valid
            }
            complete.delete()
        }
        val file = download(item, preview = true)
        val effects = file.inputStream().use { readAddedEffectEntries(file.name, it, cacheDir, item.official) }.mapNotNull { it.second.getOrNull() }
        val rendered = engine.previewAddedEffects(context, effects).mapNotNull { preview -> preview.picture?.let { preview.effect.definition.key to it } }.toMap()
        var keptAll = rendered.isNotEmpty()
        for ((key, bytes) in rendered) if (!keepCached(File(dir, "$key.webp"), bytes)) keptAll = false
        if (keptAll) keepCached(complete, byteArrayOf(1))
        if (dir.isDirectory) {
            dir.setLastModified(System.currentTimeMillis())
            trimCommunityCache(thumbsDir, COMMUNITY_THUMBS_CACHE_BYTES, protect = dir)
        }
        return rendered
    }

    fun download(item: CommunityItem): File = download(item, preview = false)

    fun themePreview(item: CommunityItem): app.absentmotion.ui.theme.Theme =
        app.absentmotion.ui.theme.ThemeFile.parse(communityThemeText(download(item, preview = true)))

    private fun download(item: CommunityItem, preview: Boolean): File {
        if (item.minVersion > BuildConfig.VERSION_CODE) throw CommunityItemUnavailable()
        val folder = "${item.kind.folder}/${item.name}/"
        if (!NAME_REGEX.matches(item.name) ||
            !safeCommunityPath(item.file, folder) ||
            (item.kind == CommunityKind.Effect && !isAddedEffectFile(item.file)) ||
            (item.kind == CommunityKind.Brush && !item.file.endsWith(".ambrush")) ||
            (item.kind == CommunityKind.Tool && !item.file.endsWith(".amtool")) ||
            (item.kind == CommunityKind.Theme && !item.file.endsWith(".json")) ||
            item.bytes <= 0L ||
            item.bytes > communityLimit(item.kind, item.file, item.official) ||
            !isSha256(item.sha256)
        ) {
            throw CommunityDamagedException("Invalid community item metadata")
        }
        val source = if (preview) communityRawSource(item) else communityDownloadSource(item)
        val dir = File(cacheDir, if (isCommunityReleaseSource(source)) "community/release-files" else "community/files")
        cacheWrite { if (!dir.isDirectory && !dir.mkdirs()) throw IOException() }
        val target = if (item.kind == CommunityKind.Effect || item.kind == CommunityKind.Brush || item.kind == CommunityKind.Tool || item.kind == CommunityKind.Theme) File(dir, "${item.kind.id}-${item.sha256}.${item.file.substringAfterLast('.')}")
            else File(dir, "${item.name}.${if (item.file.endsWith(".absproj")) "absproj" else "xml"}")
        return synchronized(downloads.getOrPut(target.absolutePath) { Any() }) { fetch(item, target, source) }
    }

    private fun fetch(item: CommunityItem, target: File, source: UpdateSource): File {
        if (target.isFile) {
            if (target.length() == item.bytes && sha256Of(target) == item.sha256) {
                val now = System.currentTimeMillis()
                if (now - target.lastModified() > 60_000L) target.setLastModified(now)
                return target
            }
            target.delete()
        }
        val part = File(target.parentFile, "${target.name}.part")
        part.delete()
        try {
            val limit = minOf(item.bytes, communityLimit(item.kind, item.file, item.official))
            http(source).get(communityDownloadUrl(item, source)) { conn ->
                if (conn.responseCode in listOf(404, 410)) throw CommunityItemUnavailable()
                if (conn.responseCode !in 200..299) {
                    throw IOException("HTTP ${conn.responseCode}")
                }
                val contentLength = conn.contentLengthLong
                if (contentLength > 0L && contentLength != item.bytes) {
                    throw CommunityDamagedException("Content length mismatch")
                }
                if (contentLength > limit) {
                    throw CommunityDamagedException("Download exceeds byte limit")
                }
                val buf = ByteArray(8192)
                var total = 0L
                conn.inputStream.use { input ->
                    cacheWrite { part.outputStream() }.use { output ->
                        while (true) {
                            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
                            val read = input.read(buf)
                            if (read < 0) break
                            if (read == 0) continue
                            total += read
                            if (total > limit) {
                                throw CommunityDamagedException("Download exceeds byte limit")
                            }
                            cacheWrite { output.write(buf, 0, read) }
                        }
                    }
                }
            }
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            if (part.length() != item.bytes || sha256Of(part) != item.sha256) {
                throw CommunityDamagedException("Downloaded file verification failed")
            }
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            if (!part.renameTo(target)) {
                cacheWrite { part.copyTo(target, overwrite = true) }
                part.delete()
            }
            target.parentFile?.let { trimCommunityCache(it, COMMUNITY_FILES_CACHE_BYTES, protect = target) }
            return target
        } catch (t: Throwable) {
            part.delete()
            target.delete()
            throw t
        }
    }

    private inline fun <T> cacheWrite(write: () -> T): T = try {
        write()
    } catch (e: IOException) {
        throw CommunityWriteException(e)
    } catch (e: SecurityException) {
        throw CommunityWriteException(e)
    }

    private companion object {
        val downloads = java.util.concurrent.ConcurrentHashMap<String, Any>()
        val pictureLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()
        val countCaches = java.util.concurrent.ConcurrentHashMap<String, CommunityCountsCache>()
    }
}

internal const val COMMUNITY_THUMBS_CACHE_BYTES = 32L shl 20
internal const val COMMUNITY_FILES_CACHE_BYTES = 128L shl 20

internal fun validThumbnailBytes(rel: String, bytes: ByteArray): Boolean {
    if (!rel.endsWith(".svg", ignoreCase = true)) return validPictureBytes(bytes)
    if (bytes.size !in 16..THUMB_MAX_BYTES.toInt()) return false
    val head = String(bytes, 0, minOf(bytes.size, 512), Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
    val lower = head.lowercase(Locale.ROOT)
    if (!lower.startsWith("<svg") && !(lower.startsWith("<?xml") && lower.contains("<svg"))) return false
    val tail = String(bytes, maxOf(0, bytes.size - 256), minOf(bytes.size, 256), Charsets.UTF_8).lowercase(Locale.ROOT)
    return tail.contains("</svg>")
}

internal fun validPictureBytes(bytes: ByteArray): Boolean {
    if (bytes.size < 12) return false
    fun ascii(at: Int, value: String) = at + value.length <= bytes.size && value.indices.all { bytes[at + it] == value[it].code.toByte() }
    if (ascii(0, "RIFF") && ascii(8, "WEBP") && bytes.size >= 20) {
        val riffSize = (bytes[4].toLong() and 0xFF) or ((bytes[5].toLong() and 0xFF) shl 8) or ((bytes[6].toLong() and 0xFF) shl 16) or ((bytes[7].toLong() and 0xFF) shl 24)
        return riffSize >= 12L && riffSize + 8L <= bytes.size
    }
    if (bytes.size >= 24 && bytes[0] == 0x89.toByte() && ascii(1, "PNG\r\n") && bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()) {
        val from = maxOf(8, bytes.size - 16)
        return (from..bytes.size - 4).any { ascii(it, "IEND") }
    }
    if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
        val from = maxOf(3, bytes.size - 16)
        return (from..bytes.size - 2).any { bytes[it] == 0xFF.toByte() && bytes[it + 1] == 0xD9.toByte() }
    }
    if (bytes.size >= 14 && (ascii(0, "GIF87a") || ascii(0, "GIF89a"))) {
        val from = maxOf(13, bytes.size - 16)
        return (from until bytes.size).any { bytes[it] == 0x3B.toByte() }
    }
    return false
}

internal fun trimCommunityCache(dir: File, budget: Long, protect: File? = null, now: Long = System.currentTimeMillis()) {
    val entries = dir.listFiles() ?: return
    val kept = ArrayList<Triple<File, Long, Long>>(entries.size)
    for (entry in entries) {
        if (entry.extension == "part") {
            if (entry.isFile && now - entry.lastModified() > 3_600_000L) entry.delete()
            continue
        }
        val size = if (entry.isDirectory) entry.walkTopDown().filter { it.isFile }.sumOf { it.length() } else entry.length()
        kept += Triple(entry, size, entry.lastModified())
    }
    kept.sortByDescending { (entry, _, mtime) -> if (entry == protect) Long.MAX_VALUE else mtime }
    var total = 0L
    for ((entry, size, _) in kept) {
        if (total + size > budget && entry != protect) {
            if (entry.isDirectory) entry.deleteRecursively() else entry.delete()
        } else {
            total += size
        }
    }
}

internal fun keepCached(cached: File, bytes: ByteArray): Boolean {
    val dir = cached.parentFile ?: return false
    dir.mkdirs()
    val prefix = "part-${cached.name}.".take(24)
    val part = try {
        File.createTempFile(prefix, ".part", dir)
    } catch (_: IOException) {
        return false
    }
    return try {
        part.writeBytes(bytes)
        replaceAtomically(part, cached)
        true
    } catch (_: IOException) {
        false
    } finally {
        part.delete()
    }
}

private fun communityScene(file: File, access: MediaAccess): Scene =
    Scene(Scene.parse(file.readText().removePrefix("\uFEFF")).node.mapMediaUris(access::imported))

private fun bundleScene(file: File, root: File): Scene? {
    val store = ProjectStore(root)
    return Importer(store, access = MediaAccess.forPhone(root)).import { file.inputStream() }.singleOrNull()?.let { store.load(it.id) }
}

fun addCommunityPreset(file: File, store: PresetStore, access: MediaAccess, migration: app.absentmotion.compat.EffectMigration? = null): String {
    if (!file.isFile) throw IllegalArgumentException("Preset file does not exist")
    val size = file.length()
    if (size <= 0L || size > CommunityKind.Preset.maxBytes) {
        throw IllegalArgumentException("Preset file exceeds size limit")
    }
    val parsed = communityScene(file, access)
    val scene = migration?.migrate(parsed)?.scene ?: parsed
    if (scene.node.name != "scene" || scene.layers.isEmpty()) {
        throw IllegalArgumentException("Preset does not contain any layers")
    }
    return store.save(scene)
}

internal suspend fun renderPresetPicture(engine: EngineThread, scene: Scene): ByteArray? {
    val layers = scene.layers.takeIf { it.isNotEmpty() } ?: return null
    val start = layers.minOf { it.startTime }.coerceAtLeast(0)
    val span = (layers.maxOf { it.endTime } - start).coerceAtLeast(0)
    val times = List(PRESET_PROBES) { start + (span * (2L * it + 1) / (2 * PRESET_PROBES)).toInt() }
    val long = maxOf(scene.width, scene.height, 1)
    fun size(edge: Int) = (edge * scene.width / long).coerceAtLeast(1) to (edge * scene.height / long).coerceAtLeast(1)
    val (probeWidth, probeHeight) = size(PRESET_PROBE_SIDE)
    val (width, height) = size(PRESET_PICTURE_SIDE)
    val pixels = engine.exportSession(scene) {
        val sums = times.map { still(it, probeWidth, probeHeight)?.let(::opacitySum) ?: -1L }
        val best = sums.indices.maxBy { sums[it] }
        if (sums[best] > 0) still(times[best], width, height) else null
    } ?: return null
    return ByteArrayOutputStream().also { encodeRgba(pixels, width, height, ExportSettings(minOf(width, height), scene.fps), null, it) }.toByteArray()
}

private fun opacitySum(rgba: ByteArray): Long {
    var sum = 0L
    for (i in 3 until rgba.size step 4) sum += rgba[i].toInt() and 0xff
    return sum
}

private fun readBounded(input: InputStream, maxBytes: Long): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0L
    while (true) {
        val read = input.read(buf)
        if (read < 0) break
        if (read == 0) continue
        total += read
        if (total > maxBytes) throw IOException("Stream exceeds $maxBytes bytes")
        out.write(buf, 0, read)
    }
    return out.toByteArray()
}

internal fun sha256String(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { String.format(Locale.ROOT, "%02x", it) }
}

enum class CommunitySort { Newest, Title }

fun communityMatches(
    items: List<CommunityItem>, query: String = "", sort: CommunitySort = CommunitySort.Newest,
    include: Set<String> = emptySet(), exclude: Set<String> = emptySet(), locale: Locale = Locale.getDefault()
): List<CommunityItem> {
    val matches = items.filter { item ->
        matchesSearch(query, item.title, item.creator, *item.tags.toTypedArray()) &&
            item.tags.containsAll(include) && item.tags.none { it in exclude }
    }
    return when (sort) {
        CommunitySort.Newest -> matches.map { it to communityAdded(it.added) }.sortedByDescending { it.second }.map { it.first }
        CommunitySort.Title -> {
            val collator = Collator.getInstance(locale)
            matches.sortedWith { a, b -> collator.compare(a.title.ifEmpty { a.name }, b.title.ifEmpty { b.name }) }
        }
    }
}

private fun communityAdded(added: String): Instant? = runCatching { Instant.parse(added) }.getOrNull()
    ?: runCatching { LocalDate.parse(added).atStartOfDay().toInstant(ZoneOffset.UTC) }.getOrNull()

fun communityDays(items: List<CommunityItem>, zone: ZoneId): List<Pair<LocalDate, List<CommunityItem>>> =
    items.mapNotNull { item ->
        val day = runCatching { Instant.parse(item.added).atZone(zone).toLocalDate() }.getOrNull() ?: runCatching { LocalDate.parse(item.added) }.getOrNull()
        day?.let { Triple(it, communityAdded(item.added), item) }
    }.sortedWith(compareByDescending<Triple<LocalDate, Instant?, CommunityItem>> { it.first }.thenByDescending { it.second })
        .groupBy({ it.first }, { it.third }).toList()
