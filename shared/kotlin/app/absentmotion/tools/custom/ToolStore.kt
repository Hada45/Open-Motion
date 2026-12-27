package app.absentmotion.tools.custom

import android.content.Context
import android.net.Uri
import app.absentmotion.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Review(
    val manifest: ToolManifest, val files: Map<String, ByteArray>, val hash: String, val signed: Boolean, val previous: InstalledTool?,
    val added: Set<Perm>, val addedHosts: List<String>, val source: String, val assets: Map<String, ToolBlob> = emptyMap(),
) {
    fun discard() { assets.values.forEach { it.file?.delete() } }

    val newParts: Set<String> get() {
        val old = previous?.manifest ?: return emptySet()
        return buildSet {
            if (manifest.buttons.any { b -> old.buttons.none { it.id == b.id && it.label == b.label } }) add("buttons")
            if ((manifest.badge || manifest.ticks) && !(old.badge || old.ticks)) add("running")
            if (manifest.downloadMb > old.downloadMb && Perm.Download in old.perms) add("download")
            manifest.models.filter { m -> old.models.none { it == m } }.forEach { add("model:" + it.id) }
        }
    }
}

data class InstalledTool(
    val key: String, val manifest: ToolManifest, val folder: File, val hash: String, val signed: Boolean, val approvedHash: String,
    val approvedPerms: Set<Perm>, val approvedHosts: List<String>, val enabled: Boolean, val revoked: Boolean, val source: String,
    val assets: List<String> = emptyList(), val assetHashes: Map<String, String> = emptyMap(),
) {
    val changed: Boolean get() = hash != approvedHash || !approvedPerms.containsAll(manifest.perms) || !approvedHosts.containsAll(manifest.hosts)
    val usable: Boolean get() = enabled && !revoked && !changed && (signed || ToolVerification.off)
    val files: File get() = File(folder, "files")
    fun file(name: String): ByteArray? = if (allowedFile(name) && name != SIGNATURE_FILE) File(files, name).takeIf { it.isFile }?.readBytes() else null
    val script: String get() = File(files, "main.js").readText()
    fun asset(name: String): File? = if (name in assets) File(files, name).takeIf { it.isFile } else null

    fun assetsIntact(): Boolean = assetHashes.all { (name, sha) -> File(files, name).let { it.isFile && AssetHashes.of(it) == sha } }
}

private object AssetHashes {
    private val known = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun of(file: File): String {
        val key = "${file.path}:${file.length()}:${file.lastModified()}"
        known[key]?.let { return it }
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 shl 10)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        if (known.size > 512) known.clear()
        return digest.digest().joinToString("") { "%02x".format(it) }.also { known[key] = it }
    }
}

internal fun toolKey(manifest: ToolManifest) = manifest.id + "@" + sha256Hex(manifest.creator.lowercase().toByteArray()).take(8)

private val SignedCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

internal fun reviewOf(
    files: Map<String, ByteArray>, appVersion: Int, installed: List<InstalledTool>, seen: Map<String, Long> = emptyMap(), source: String = "file",
    keys: List<TrustKey> = ToolKeys, verify: Boolean = !ToolVerification.off, assets: Map<String, ToolBlob> = emptyMap(), packed: Long = 0,
): Review {
    val trusted = signed(files, keys, assets)
    checkFiles(files, assets, ToolLimits.Signed, packed)
    requireSigned(files, keys, verify, assets)
    val manifest = parseManifest(files.getValue("tool.json").decodeToString(), appVersion)
    runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(files.getValue("main.js"))) }.getOrNull() ?: problem(R.string.ctool_unreadable)
    ToolLogo.parse(files.getValue("logo.svg").decodeToString()) ?: problem(R.string.ctool_bad_logo)
    val hash = packageHash(files, assets)
    val key = toolKey(manifest)
    val previous = installed.firstOrNull { it.key == key }
    val highest = maxOf(previous?.manifest?.version ?: 0L, seen[key] ?: 0L)
    when {
        previous != null && manifest.version == previous.manifest.version && hash == previous.hash -> problem(R.string.ctool_already_added)
        manifest.version < highest -> problem(R.string.ctool_older, highest.toString())
        previous != null && manifest.version == previous.manifest.version -> problem(R.string.ctool_same_version)
    }
    val added = if (previous == null) emptySet() else manifest.perms - previous.approvedPerms
    val addedHosts = if (previous == null) emptyList() else manifest.hosts - previous.approvedHosts.toSet()
    return Review(manifest, files, hash, verify || trusted, previous, added, addedHosts, source, assets)
}

internal fun readPackage(bytes: ByteArray, appVersion: Int, installed: List<InstalledTool>, seen: Map<String, Long> = emptyMap(), source: String = "file",
    keys: List<TrustKey> = ToolKeys, verify: Boolean = !ToolVerification.off): Review {
    if (bytes.size > MAX_PACKAGE_BYTES) problem(R.string.ctool_too_big)
    val unpacked = unpackTool(ZipBytes(bytes), null, ToolLimits.Unsigned)
    return reviewOf(unpacked.files, appVersion, installed, seen, source, keys, verify, unpacked.assets, unpacked.packedBytes)
}

internal fun readPackage(file: File, staging: File, appVersion: Int, installed: List<InstalledTool>, seen: Map<String, Long> = emptyMap(), source: String = "file",
    keys: List<TrustKey> = ToolKeys, verify: Boolean = !ToolVerification.off): Review {
    if (file.length() > MAX_SIGNED_PACKAGE_BYTES) problem(R.string.ctool_too_big)
    staging.deleteRecursively()
    staging.mkdirs()
    return try {
        val unpacked = ZipFile(file).use { unpackTool(it, staging, ToolLimits.Signed) }
        reviewOf(unpacked.files, appVersion, installed, seen, source, keys, verify, unpacked.assets, unpacked.packedBytes)
    } catch (t: Throwable) {
        staging.deleteRecursively()
        throw t
    }
}

internal val BuiltInToolKeys = setOf("frame-grab@" + sha256Hex("absentmotion".toByteArray()).take(8))

class ToolStore internal constructor(private val root: File, private val appVersion: Int, private val keys: List<TrustKey> = ToolKeys) {
    constructor(context: Context) : this(File(context.filesDir, "tools"), app.absentmotion.BuildConfig.VERSION_CODE)

    private val seenFile = File(root, ".seen.json")

    fun list(): List<InstalledTool> = (root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") } ?: emptyList()).mapNotNull(::load)
        .filterNot { it.signed && it.key in BuiltInToolKeys && File(root, it.key).deleteRecursively() }.sortedBy { it.manifest.name.lowercase() }

    private fun load(folder: File): InstalledTool? = runCatching {
        val record = JSONObject(File(folder, "record.json").readText())
        val dir = File(folder, "files")
        val listed = (dir.listFiles() ?: emptyArray()).filter { it.isFile }
        val files = listed.filter { !audioAsset(it.name) }.associate { it.name to it.readBytes() }
        val known = record.optJSONObject("assets") ?: JSONObject()
        val assets = listed.filter { audioAsset(it.name) }.associate { f ->
            val entry = known.optJSONObject(f.name) ?: error("unknown asset")
            check(entry.optLong("size", -1) == f.length())
            f.name to ToolBlob(f.length(), entry.getString("sha256"), f)
        }
        if (known.length() != assets.size) error("missing asset")
        val manifest = parseManifest(files.getValue("tool.json").decodeToString(), Int.MAX_VALUE)
        val hash = packageHash(files, assets)
        if (SignedCache.size > 256) SignedCache.clear()
        val signed = SignedCache.getOrPut(hash + keys.joinToString { it.id }) { signed(files, keys, assets) }
        checkFiles(files, assets, ToolLimits.Signed)
        val perms = record.getJSONArray("perms").let { a -> List(a.length()) { a.getString(it) } }.mapNotNull { id -> Perm.entries.firstOrNull { it.id == id } }.toSet()
        val hosts = record.getJSONArray("hosts").let { a -> List(a.length()) { a.getString(it) } }
        InstalledTool(folder.name, manifest, folder, hash, signed, record.getString("hash"), perms, hosts, record.optBoolean("enabled", true),
            record.optBoolean("revoked", false), record.optString("source", "file"), assets.keys.sorted(), assets.mapValues { it.value.sha256 })
            .takeIf { toolKey(manifest) == folder.name }
    }.getOrNull()

    fun find(key: String): InstalledTool? = File(root, key).takeIf { !key.startsWith(".") && it.parentFile == root && it.isDirectory }?.let(::load)
        ?.takeUnless { it.signed && it.key in BuiltInToolKeys }

    fun seen(): Map<String, Long> = runCatching {
        val json = JSONObject(seenFile.readText())
        json.keys().asSequence().associateWith { json.getLong(it) }
    }.getOrDefault(emptyMap())

    private fun remember(key: String, version: Long) {
        val all = seen().toMutableMap()
        if ((all[key] ?: 0L) >= version) return
        all[key] = version
        root.mkdirs()
        app.absentmotion.library.writeAtomically(seenFile, JSONObject(all as Map<*, *>).toString(), sync = false)
    }

    fun review(bytes: ByteArray, source: String): Review = readPackage(bytes, appVersion, list(), seen(), source, keys)

    fun review(file: File, source: String): Review {
        root.mkdirs()
        root.listFiles()?.filter { it.name.startsWith(".incoming-") && System.currentTimeMillis() - it.lastModified() > 3_600_000L }?.forEach { it.deleteRecursively() }
        return readPackage(file, File(root, ".incoming-${System.nanoTime()}"), appVersion, list(), seen(), source, keys)
    }

    suspend fun review(context: Context, uri: Uri): Review = withContext(Dispatchers.IO) {
        val copy = File(context.cacheDir, "tool-${System.nanoTime()}.zip")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                copy.outputStream().use { out ->
                    val buffer = ByteArray(64 shl 10)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_SIGNED_PACKAGE_BYTES) problem(R.string.ctool_too_big)
                        out.write(buffer, 0, n)
                    }
                }
            } ?: problem(R.string.ctool_bad_zip)
            review(copy, "file")
        } finally {
            copy.delete()
        }
    }

    fun install(review: Review): InstalledTool {
        requireSigned(review.files, keys, assets = review.assets)
        root.mkdirs()
        val key = toolKey(review.manifest)
        val staging = File(root, ".new-$key").apply { deleteRecursively(); mkdirs() }
        try {
            val dir = File(staging, "files").apply { mkdirs() }
            review.files.forEach { (name, bytes) ->
                require(allowedFile(name) && !audioAsset(name))
                File(dir, name).writeBytes(bytes)
            }
            review.assets.forEach { (name, blob) ->
                require(audioAsset(name))
                val target = File(dir, name)
                val from = blob.file
                if (from == null || !from.renameTo(target)) blob.open().use { input -> target.outputStream().use { input.copyTo(it) } }
                if (target.length() != blob.size) problem(R.string.ctool_write_failed)
            }
            review.assets.values.mapNotNull { it.file?.parentFile }.distinct().forEach { if (it.name.startsWith(".incoming-")) it.deleteRecursively() }
            writeRecord(staging, review.hash, review.manifest.perms, review.manifest.hosts, enabled = true, revoked = false, source = review.source, assets = review.assets)
        } catch (e: Exception) {
            staging.deleteRecursively()
            throw e
        }
        val target = File(root, key)
        val old = File(root, ".old-$key")
        old.deleteRecursively()
        if (target.exists() && !target.renameTo(old)) { staging.deleteRecursively(); problem(R.string.ctool_write_failed) }
        if (!staging.renameTo(target)) { old.renameTo(target); staging.deleteRecursively(); problem(R.string.ctool_write_failed) }
        old.deleteRecursively()
        remember(key, review.manifest.version)
        return load(target) ?: problem(R.string.ctool_write_failed)
    }

    private fun writeRecord(folder: File, hash: String, perms: Set<Perm>, hosts: List<String>, enabled: Boolean, revoked: Boolean, source: String, assets: Map<String, ToolBlob>? = null) {
        val kept = assets?.let { list -> JSONObject().apply { list.forEach { (name, blob) -> put(name, JSONObject().put("size", blob.size).put("sha256", blob.sha256)) } } }
            ?: runCatching { JSONObject(File(folder, "record.json").readText()).optJSONObject("assets") }.getOrNull()
        app.absentmotion.library.writeAtomically(File(folder, "record.json"), JSONObject().apply {
            if (kept != null && kept.length() > 0) put("assets", kept)
            put("hash", hash)
            put("perms", JSONArray(perms.map { it.id }))
            put("hosts", JSONArray(hosts))
            put("enabled", enabled)
            put("revoked", revoked)
            put("source", source)
        }.toString(), sync = false)
    }

    fun setEnabled(tool: InstalledTool, enabled: Boolean) {
        writeRecord(tool.folder, tool.approvedHash, tool.approvedPerms, tool.approvedHosts, enabled, tool.revoked, tool.source)
    }

    fun revoke(hashes: Set<String>): List<InstalledTool> = list().filter { it.hash in hashes && !it.revoked }.onEach {
        writeRecord(it.folder, it.approvedHash, it.approvedPerms, it.approvedHosts, false, true, it.source)
    }

    fun remove(tool: InstalledTool, dataRoot: File) {
        remember(tool.key, tool.manifest.version)
        File(root, tool.key).deleteRecursively()
        File(dataRoot, tool.key).deleteRecursively()
        ToolModels.root(dataRoot, tool).deleteRecursively()
    }
}
