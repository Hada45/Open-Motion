package app.absentmotion.library

import app.absentmotion.platform.drain
import app.absentmotion.platform.readAtMost
import app.absentmotion.R
import app.absentmotion.i18n.AppText
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.txt
import app.absentmotion.platform.Context
import app.absentmotion.platform.Uri
import app.absentmotion.compat.EffectMigration
import app.absentmotion.compat.FlaPart
import app.absentmotion.compat.LottieError
import app.absentmotion.compat.PsdError
import app.absentmotion.compat.isLottieHead
import app.absentmotion.compat.readLottieBytes
import app.absentmotion.compat.TimelineError
import app.absentmotion.compat.TimelineKind
import app.absentmotion.compat.partSections
import app.absentmotion.compat.readTimeline
import app.absentmotion.compat.timelineKind
import app.absentmotion.compat.copyToTempPsd
import app.absentmotion.compat.flaPicture
import app.absentmotion.compat.flaSound
import app.absentmotion.compat.isPsdHeader
import app.absentmotion.compat.psdSections
import app.absentmotion.compat.readFla
import app.absentmotion.compat.readPsd
import app.absentmotion.effects.AddedEffectBundleLimit
import app.absentmotion.effects.AddedEffectMaxBytes
import app.absentmotion.effects.AddedEffectPrefix
import app.absentmotion.effects.addedEffectKey
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.export.CommunityThumbnail
import app.absentmotion.fonts.FontImportError
import app.absentmotion.fonts.FontLibrary
import app.absentmotion.fonts.FontName
import app.absentmotion.fonts.MAX_FONT_BYTES
import app.absentmotion.fonts.checkedFont
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.mapMediaUris
import app.absentmotion.model.mediaUris
import app.absentmotion.model.storedMediaUris
import app.absentmotion.model.withUniqueLayerIds
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import java.io.FilterInputStream
import java.io.InputStream
import java.io.Serializable
import java.util.Locale
import java.util.zip.ZipInputStream

internal fun XmlNode.mapFonts(change: Map<String, String>): XmlNode =
    (this["font"]?.let(change::get)?.let { with("font", it) } ?: this).let { it.copy(children = it.children.map { child -> child.mapFonts(change) }) }

class ImportFailed(val text: UiText) : Exception(text.toString())

internal fun InputStream.readUpTo(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (out.size() < limit) {
        val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

internal fun InputStream.stoppableImport(job: Job): InputStream = object : FilterInputStream(this) {
    override fun read(): Int {
        job.ensureActive()
        return super.read()
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        job.ensureActive()
        return super.read(b, off, len)
    }
}

fun reportText(value: String): UiText = txt(R.string.library_text_value, value)

data class ImportReport(
    val id: String,
    val title: String,
    val element: Boolean,
    val sections: List<Pair<UiText, List<UiText>>>,
    val template: Boolean = false,
    val community: CommunityInfo? = null,
    val bundledEffects: Map<String, ByteArray> = emptyMap(),
) : Serializable

class CommunityInfo(
    val title: String,
    val creator: String,
    val description: String,
    val tags: List<String>,
    val thumbnail: ByteArray?,
    val preset: Boolean = false,
) : Serializable {
    companion object {
        internal fun read(json: JSONObject, entries: Map<String, ByteArray>) = CommunityInfo(
            json.optString("title").trim().take(80),
            json.optString("creator").trim().take(80),
            json.optString("description").trim().take(500),
            json.optJSONArray("tags")?.let { list -> List(list.length()) { list.optString(it).trim().take(30) }.filter { it.isNotEmpty() }.take(8) }.orEmpty(),
            entries[json.optString("thumbnail")],
            json.optString("kind") == "preset",
        )
    }
}

data class ImportLimits(
    val entries: Int = 2_000,
    val scenes: Int = 1_000,
    val unpacked: Long = 2L shl 30,
    val sceneText: Int = 32 shl 20,
)

class Importer(
    private val store: ProjectStore,
    private val exists: (String) -> Boolean = { true },
    private val canRun: (String) -> Boolean = { true },
    private val hasFont: (String) -> Boolean = { true },
    private val googleFont: (String) -> String? = { null },
    private val daFont: (String) -> String? = { null },
    private val relink: (Scene) -> Scene = { it },
    private val migration: EffectMigration? = null,
    private val access: MediaAccess = MediaAccess.Unlimited,
    private val limits: ImportLimits = ImportLimits(),
    private val fonts: File? = null,
    private val asElement: Boolean? = null,
) {
    fun import(open: () -> InputStream?): List<ImportReport> = import({}, null, open)

    fun import(onProgress: (Float) -> Unit, fileName: String? = null, open: () -> InputStream?): List<ImportReport> = try {
        CrashLogs.note("import")
        onProgress(0.05f)
        fun stream() = open() ?: throw ImportFailed(txt(R.string.library_err_no_data))
        val head = stream().use { it.readAtMost(4096) }
        val timeline = if (isPsdHeader(head)) null else timelineKind(head, fileName)
        if (isPsdHeader(head)) fromPsd(::stream, fileName, onProgress)
        else if (timeline != null) fromTimeline(timeline, ::stream, fileName, onProgress)
        else if (isLottieHead(head, fileName)) fromLottie(::stream, fileName, onProgress)
        else if (head.size >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) fromPackage(::stream, onProgress)
        else if (head.size >= 4 && head.copyOf(4).contentEquals(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte()))) throw ImportFailed(txt(R.string.fla_err_old))
        else {
            if (isModel(head)) throw ImportFailed(txt(R.string.library_err_is_model))
            val start = head.toString(Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
            if (start.isNotEmpty() && !start.startsWith("<") && !start.startsWith("PROXY-CS5")) throw ImportFailed(txt(R.string.library_err_unsupported_type))
            val own = OwnMark in start
            val text = stream().use { readText(it, if (own) OwnXml else MaxXml) }.removePrefix("\uFEFF")
            if (text.startsWith("PROXY-CS5")) throw ImportFailed(txt(R.string.fla_err_xfl_alone))
            if (!text.trimStart().startsWith("<")) throw ImportFailed(txt(R.string.library_err_unsupported_type))
            onProgress(0.35f)
            val checked = check(text, own)
            onProgress(0.65f)
            listOf(add(store.newId(), checked, emptyMap())).also { onProgress(1f) }
        }
    } catch (e: OutOfMemoryError) {
        throw ImportFailed(txt(R.string.crash_reason_memory))
    } catch (e: StackOverflowError) {
        throw ImportFailed(txt(R.string.library_err_unsupported_type))
    }

    private fun fromTimeline(kind: TimelineKind, open: () -> InputStream, fileName: String?, onProgress: (Float) -> Unit): List<ImportReport> {
        if (kind == TimelineKind.Resolve) throw ImportFailed(txt(R.string.tl_err_resolve))
        val bytes = open().use { it.readAtMost(MaxTimelineBytes + 1) }
        if (bytes.size > MaxTimelineBytes) throw ImportFailed(txt(R.string.tl_err_too_big))
        onProgress(0.3f)
        val title = fileName?.substringAfterLast('/')?.substringAfterLast('\\')?.substringBeforeLast('.').orEmpty()
        val result = try { readTimeline(kind, bytes, title) } catch (e: TimelineError) { throw ImportFailed(e.text) }
        checkScene(result.root)?.let { throw ImportFailed(it) }
        onProgress(0.7f)
        val found = Scene(result.root).media.filter { app.absentmotion.platform.PlatformFeatures.userFiles && MediaRelink.lookupKind(it) != null && !onNetwork(it.uri) && access.allows(it.uri) && exists(it.uri) }
        return listOf(add(store.newId(), result.root, found.associate { it.uri to it.uri }, partSections(result.counts))).also { onProgress(1f) }
    }

    private fun fromLottie(open: () -> InputStream, fileName: String?, onProgress: (Float) -> Unit): List<ImportReport> {
        val bytes = open().use { it.readAtMost(MaxLottieBytes + 1) }
        if (bytes.size > MaxLottieBytes) throw ImportFailed(txt(R.string.lt_err_too_big))
        val id = store.newId()
        val dir = store.mediaDir(id)
        val marker = File(dir, ImportMarker)
        var written: List<File> = emptyList()
        try {
            marker.parentFile?.mkdirs()
            marker.createNewFile()
            onProgress(0.3f)
            val title = fileName?.substringAfterLast('/')?.substringAfterLast('\\')?.substringBeforeLast('.').orEmpty()
            val result = try { readLottieBytes(bytes, title, dir) } catch (e: LottieError) { throw ImportFailed(e.text) }
            written = result.files
            checkScene(result.root)?.let { throw ImportFailed(it) }
            onProgress(0.8f)
            val report = add(id, result.root, written.map { it.toURI().toString() }.associateWith { it }, partSections(result.counts))
            marker.delete()
            dir.delete()
            return listOf(report).also { onProgress(1f) }
        } catch (t: Throwable) {
            written.forEach { it.delete() }
            marker.delete()
            dir.delete()
            throw t
        }
    }

    private fun fromPsd(open: () -> InputStream, fileName: String?, onProgress: (Float) -> Unit): List<ImportReport> {
        val id = store.newId()
        val dir = store.mediaDir(id)
        val marker = File(dir, ImportMarker)
        var temp: File? = null
        var written: List<File> = emptyList()
        try {
            marker.parentFile?.mkdirs()
            marker.createNewFile()
            temp = open().use { copyToTempPsd(it, dir) }
            onProgress(0.12f)
            val title = fileName?.substringAfterLast('/')?.substringAfterLast('\\')?.substringBeforeLast('.').orEmpty()
            val result = try {
                readPsd(temp, title, dir, onProgress = { onProgress(0.12f + it * 0.78f) })
            } catch (e: PsdError) {
                throw ImportFailed(e.text)
            }
            written = result.files
            checkScene(result.root)?.let { throw ImportFailed(it) }
            val moved = result.media.associate { it.uri to it.uri }
            onProgress(0.92f)
            val report = add(id, result.root, moved, psdSections(result.counts))
            onProgress(1f)
            marker.delete()
            dir.delete()
            return listOf(report)
        } catch (t: Throwable) {
            written.forEach { it.delete() }
            marker.delete()
            dir.delete()
            throw t
        } finally {
            temp?.delete()
        }
    }

    private fun fromPackage(open: () -> InputStream, onProgress: (Float) -> Unit): List<ImportReport> {
        val scenes = ArrayList<String>()
        val files = LinkedHashSet<String>()
        var sigs: Map<String, String>? = null
        var links: Map<String, String>? = null
        var companions: Map<String, List<String>> = emptyMap()
        var packedFonts: Map<String, String> = emptyMap()
        val fontFiles = ArrayList<File>()
        var projectEntry: String? = null
        var ours = false
        var bare = false
        var community: JSONObject? = null
        val communityFiles = HashMap<String, ByteArray>()
        val bundledEffects = linkedMapOf<String, ByteArray>()
        var effectBytes = 0
        var sceneText = 0
        var written = limits.unpacked
        val ids = ArrayList<String>()
        val saved = ArrayList<ImportReport>()
        try {
            onProgress(0.10f)
            eachEntry(open, limits) { name, input ->
                files += name
                when {
                    name == CommunityThumbnail -> input.readAtMost(MaxThumb + 1).takeIf { it.size <= MaxThumb }?.let { communityFiles[name] = it }
                    leaf(name) == "manifest.txt" -> sigs = readText(input, MaxXml).lineSequence().map { it.trim().split(':', limit = 3) }.filter { it.size >= 2 }
                        .associate { p -> p[0] to p.last() }
                    leaf(name) == "manifest.json" -> {
                        val manifest = JSONObject(readText(input, MaxXml))
                        projectEntry = manifest.optString("project").takeIf { it.isNotBlank() }
                        ours = manifest.optString("format") == "absentmotion-package"
                        community = manifest.optJSONObject("community")
                        val listed = manifest.optJSONArray("media")?.let { list -> (0 until list.length()).map { list.getJSONObject(it) }.filter { it.has("entry") } }.orEmpty()
                        links = listed.associate { m -> m.getString("uri") to m.getString("entry") }
                        companions = listed.filter { it.has("companions") }.associate { m ->
                            m.getString("uri") to m.getJSONArray("companions").let { c -> List(c.length()) { c.getString(it) } }
                        }
                        packedFonts = manifest.optJSONArray("fonts")?.let { list -> (0 until list.length()).map { list.getJSONObject(it) } }.orEmpty()
                            .filter { it.optString("font").startsWith("imported?") && it.has("entry") }.associate { it.getString("entry") to it.getString("font") }
                    }
                }
            }
            if (sigs == null && links == null) {
                if (files.any { leaf(it) == "DOMDocument.xml" }) return fromFla(open, files, onProgress)
                if (files.none { it.endsWith(".xml", ignoreCase = true) }) throw ImportFailed(txt(R.string.library_err_missing_manifest))
                bare = true
            }
            onProgress(0.25f)
            val declaredProject = projectEntry?.let { find(it, files) ?: throw ImportFailed(txt(R.string.library_err_package_project_missing)) }
            val mediaEntries = (links.orEmpty().values + sigs.orEmpty().values).mapNotNull { find(it, files) }.toSet()
            eachEntry(open, limits) { name, input ->
                if (ours && name.startsWith("effects/") && name.endsWith(".json", ignoreCase = true)) {
                    val cap = minOf(app.absentmotion.effects.AddedEffectStoredBytes, AddedEffectBundleLimit - effectBytes)
                    val bytes = input.readAtMost(cap + 1)
                    effectBytes += bytes.size.coerceAtMost(cap)
                    bundledEffects[name] = if (bytes.size <= cap && name !in bundledEffects) bytes else ByteArray(0)
                } else if (name == declaredProject || declaredProject == null && name.endsWith(".xml", ignoreCase = true) && name !in mediaEntries) {
                    val text = readText(input, if (ours) OwnXml else MaxXml)
                    val isScene = declaredProject != null || runCatching { XmlNode.parse(text.removePrefix("\uFEFF"), XmlNode.IMPORT_NODES).name == "scene" }.getOrDefault(false)
                    if (isScene) {
                        if (scenes.size >= limits.scenes) throw ImportFailed(txt(R.string.library_err_too_many_projects, limits.scenes.toString()))
                        sceneText += text.length
                        if (sceneText > if (ours) maxOf(limits.sceneText, OwnXml) else limits.sceneText) throw ImportFailed(txt(R.string.library_err_project_files_large))
                        scenes += text
                    }
                }
            }
            if (scenes.isEmpty()) throw ImportFailed(txt(R.string.library_err_no_project))
            repeat(scenes.size) { ids += store.newId(ids) }
            ids.forEach { File(store.mediaDir(it), ImportMarker).apply { parentFile?.mkdirs(); createNewFile() } }
            val copies = HashMap<String, MutableList<File>>()
            val used = HashSet<String>()
            val moved = scenes.mapIndexed { i, text ->
                val id = ids[i]
                val root = check(text, ours)
                used += fontsOf(root)
                val declared = Scene(root).media.associateBy { it.uri }
                val entries = root.storedMediaUris().mapNotNull { uri ->
                    val entry = links?.get(uri) ?: declared[uri]?.node?.get("sig")?.let { sigs?.get(it) }
                        ?: uri.substringAfter(':').takeIf { uri.startsWith("amproj:") || uri.startsWith("am-docs:") }
                    entry?.let { find(it, files) }?.let { uri to it }
                }.toMap()
                val names = hashSetOf(ImportMarker)
                fun free(name: String) = names.add(name.lowercase(Locale.ROOT))
                fun unique(name: String) = (sequenceOf(name) + generateSequence(2) { it + 1 }.map { "${it}_$name" }).first(::free)
                val target = HashMap<String, File>()
                for ((uri, path) in entries) {
                    if (path in target) continue
                    val parts = companions[uri]?.mapNotNull { find(it, files) }
                    if (parts == null) target[path] = File(store.mediaDir(id), unique(portable(leaf(path)!!)))
                    else {
                        val folder = File(store.mediaDir(id), generateSequence(1) { it + 1 }.map { "model-$it" }.first(::free))
                        (listOf(path) + parts).forEach { part -> target.putIfAbsent(part, File(folder, portable(leaf(part)!!))) }
                    }
                }
                target.forEach { (path, file) -> copies.getOrPut(path) { ArrayList() } += file }
                entries.mapValues { (_, entry) -> target.getValue(entry).toURI().toString() }
            }
            val fontEntries = if (fonts == null) emptyMap() else packedFonts.mapNotNull { (entry, font) -> find(entry, files)?.takeIf { font in used }?.let { it to font } }.toMap()
            val localFonts = HashMap<String, String>()
            onProgress(0.45f)
            if (copies.isNotEmpty() || fontEntries.isNotEmpty()) {
                copies.values.flatten().forEach { it.parentFile?.mkdirs() }
                val copyTotal = (copies.size + fontEntries.size).coerceAtLeast(1)
                var copiedDone = 0
                eachEntry(open, limits) { name, input ->
                    fontEntries[name]?.let { font ->
                        installFont(input, font, fonts!!, fontFiles)?.let { localFonts[font] = it }
                        copiedDone++
                        onProgress(0.45f + 0.40f * copiedDone.toFloat() / copyTotal)
                    }
                    val targets = copies[name] ?: return@eachEntry
                    written -= copy(input, targets.first(), written)
                    for (other in targets.drop(1)) written -= targets.first().inputStream().use { copy(it, other, written) }
                    copiedDone++
                    onProgress(0.45f + 0.40f * copiedDone.toFloat() / copyTotal)
                }
            }
            onProgress(0.88f)
            val renamedFonts = localFonts.filter { (old, new) -> old != new }
            scenes.indices.forEach { i ->
                saved += add(ids[i], check(scenes[i], ours).let { root -> if (renamedFonts.isEmpty()) root else root.mapFonts(renamedFonts) }, moved[i])
                onProgress(0.88f + 0.12f * (i + 1).toFloat() / scenes.size)
            }
            ids.forEach { File(store.mediaDir(it), ImportMarker).delete(); store.mediaDir(it).delete() }
            val shared = community?.takeIf { saved.size == 1 }?.let { CommunityInfo.read(it, communityFiles) }
            return if (!ours) saved.map { if (asElement != null || it.element || bare) it else it.copy(template = true) }
                else saved.map { it.copy(community = shared, bundledEffects = bundledEffects) }
        } catch (t: Throwable) {
            ids.forEach { store.mediaDir(it).deleteRecursively() }
            saved.forEach { store.delete(it.id) }
            fontFiles.forEach { it.delete() }
            if (t is IOException || t is org.json.JSONException) throw ImportFailed(txt(R.string.library_err_malformed_package, t.message.toString()))
            throw t
        }
    }

    private fun fromFla(open: () -> InputStream, files: Set<String>, onProgress: (Float) -> Unit): List<ImportReport> {
        val root = files.filter { leaf(it) == "DOMDocument.xml" }.minBy { path -> path.count { it == '/' } }.removeSuffix("DOMDocument.xml")
        val texts = HashMap<String, String>()
        var size = 0
        onProgress(0.20f)
        eachEntry(open, limits) { name, input ->
            val path = name.takeIf { it.startsWith(root) }?.removePrefix(root) ?: return@eachEntry
            if (path == "DOMDocument.xml" || path.startsWith("LIBRARY/") && path.endsWith(".xml", ignoreCase = true)) {
                val text = readText(input, MaxXml)
                size += text.length
                if (size > limits.sceneText) throw ImportFailed(txt(R.string.library_err_project_files_large))
                texts[path] = text
            }
        }
        val fla = try { readFla(texts) } catch (e: IllegalArgumentException) { throw ImportFailed(txt(R.string.library_err_malformed_xml, e.message.toString())) }
        checkScene(fla.root)?.let { throw ImportFailed(it) }
        val title = files.lastOrNull { it.startsWith(root) && '/' !in it.removePrefix(root) && it.endsWith(".xfl", ignoreCase = true) }?.removePrefix(root)?.dropLast(4).orEmpty()
        val records = fla.root.children.filter { it.name == "media" }.associateBy { it["uri"] }
        val wanted = fla.media.entries.groupBy({ root + it.value }, { it.key })
        val counts = LinkedHashMap(fla.counts)
        val id = store.newId()
        val dir = store.mediaDir(id)
        val marker = File(dir, ImportMarker)
        val written = ArrayList<File>()
        val moved = HashMap<String, String>()
        try {
            marker.parentFile?.mkdirs()
            marker.createNewFile()
            var left = limits.unpacked
            val names = HashSet<String>()
            val mediaTotal = wanted.size.coerceAtLeast(1)
            var mediaDone = 0
            onProgress(0.40f)
            eachEntry(open, limits) { name, input ->
                val uris = wanted[name] ?: return@eachEntry
                mediaDone++
                onProgress(0.40f + 0.45f * mediaDone.toFloat() / mediaTotal)
                val sound = records[uris.first()]?.get("type")?.startsWith("audio/") == true
                val bytes = input.readAtMost(MaxFlaMedia + 1).takeIf { it.size <= MaxFlaMedia }
                val decoded = bytes?.let { if (sound) flaSound(it) else flaPicture(it) }
                if (decoded == null) {
                    val part = if (sound) FlaPart.UnreadSounds else FlaPart.UnreadPictures
                    counts[part] = (counts[part] ?: 0) + 1
                    return@eachEntry
                }
                left -= decoded.first.size
                if (left < 0) throw ImportFailed(txt(R.string.library_err_package_large, (limits.unpacked shr 20).toString()))
                val stem = (records[uris.first()]?.get("filename") ?: "media").substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").take(80).ifBlank { "media" }
                val file = File(dir, (sequenceOf("$stem.${decoded.second}") + generateSequence(2) { it + 1 }.map { "$stem-$it.${decoded.second}" }).first { names.add(it) })
                written += file
                file.outputStream().use { it.write(decoded.first); it.fd.sync() }
                uris.forEach { moved[it] = file.toURI().toString() }
            }
            val parts = counts.filterValues { it > 0 }.entries
            val sections = listOf(true, false).map { kept ->
                txt(if (kept) R.string.fla_report_imported else R.string.fla_report_skipped) to parts.filter { it.key.imported == kept }.map { txt(it.key.label, it.value.toString()) }
            }.filter { it.second.isNotEmpty() }
            onProgress(0.90f)
            val report = add(id, fla.root.with("title", title), moved, sections)
            onProgress(1f)
            marker.delete()
            dir.delete()
            return listOf(report)
        } catch (t: Throwable) {
            written.forEach { it.delete() }
            marker.delete()
            dir.delete()
            throw t
        }
    }

    private fun check(text: String, own: Boolean = false): XmlNode {
        val root = try { XmlNode.parse(text.removePrefix("\uFEFF"), if (own) XmlNode.PROJECT_NODES else XmlNode.IMPORT_NODES) } catch (e: Exception) { throw ImportFailed(txt(R.string.library_err_malformed_xml, e.message.toString())) }
        checkScene(root)?.let { throw ImportFailed(it) }
        return root
    }

    private fun add(id: String, root: XmlNode, moved: Map<String, String>, sections: List<Pair<UiText, List<UiText>>> = emptyList()): ImportReport {
        try {
            val target = when {
                asElement == true -> root.with("type", "element")
                asElement == false && root["type"] in setOf("element", "preset") -> root.with("type", null)
                else -> root
            }
            var scene = relink(Scene(target.mapMediaUris { moved[it] ?: access.imported(it) }.withUniqueLayerIds()))
            val migrated = migration?.migrate(scene)
            if (migrated != null) scene = migrated.scene
            val swaps = fontsOf(scene.node).filterNot(hasFont).mapNotNull { font -> (googleFont(font) ?: daFont(font))?.let { font to it } }.toMap()
            if (swaps.isNotEmpty()) scene = Scene(scene.node.mapFonts(swaps))
            if (scene.title.isBlank()) scene = scene.withTitle(AppText.get(R.string.library_imported_project))
            val missing = scene.node.mediaUris().filterNot { access.allows(it) && exists(it) }
            for (uri in missing) scene = scene.withMedia(MediaDeclaration(XmlNode("media", mapOf("uri" to uri))))
            scene = Scene(scene.node.copy(children = scene.node.children.map { if (it.name == "media" && it["uri"] in missing) it.with("missing", "true") else it }))
            val result = ImportReport(id, scene.title, scene.node["type"] == "element", sections + report(scene, missing, migrated))
            store.save(id, scene)
            return result
        } catch (t: Throwable) {
            store.mediaDir(id).deleteRecursively()
            throw t
        }
    }

    private fun report(scene: Scene, missing: List<String>, migrated: EffectMigration.Result?): List<Pair<UiText, List<UiText>>> {
        val layers = allLayers(scene.node).toList()
        val unknown = sortedSetOf<String>()
        scene.node.children.filter { it.name !in Scene.LAYER_TAGS && it.name != "media" && it.name != "bookmark" }.forEach { unknown += "<${it.name}>" }
        for (layer in layers) for (attr in layer.attrs.keys - KnownAttributes) unknown += "${layer.name} $attr"
        val effects = layers.flatMap { l -> l.children.filter { it.name == "effect" }.mapNotNull { it["id"] }.distinct() }
            .groupingBy { it }.eachCount().filterKeys { id ->
                !canRun(id) && !(id.startsWith(AddedEffectPrefix) && addedEffectKey.matches(id.removePrefix(AddedEffectPrefix)))
            }
            .map { (id, n) -> UiText.plural(R.plurals.library_report_effect_layers, n, id.substringAfterLast('.'), n.toString()) }
        val fonts = layers.filter { it.name == "text" }.mapNotNull { it["font"] }.filter { it.startsWith("imported") && !hasFont(it) }
            .map { FontName.parse(it).family }.distinct()
        val names = missing.map { uri -> scene.media(uri)?.filename?.takeIf { it.isNotEmpty() } ?: uri.substringAfterLast('/') }
        return listOf(
            txt(R.string.library_report_unknown) to unknown.map(::reportText), txt(R.string.library_report_cannot_run) to effects,
            txt(R.string.library_report_dropped) to migrated?.dropped?.map(::reportText).orEmpty(),
            txt(R.string.library_report_media) to names.map(::reportText), txt(R.string.library_report_fonts) to fonts.map(::reportText),
        ).filter { it.second.isNotEmpty() }
    }

    companion object {
        private const val MaxXml = 16 shl 20
        const val OwnXml = 64 shl 20
        private const val OwnMark = " am=\"app.absentmotion\""
        private const val MaxFlaMedia = 256 shl 20
        private const val MaxTimelineBytes = 32 shl 20
        private const val MaxLottieBytes = 64 shl 20
        private const val MaxThumb = 2 shl 20
        private const val MaxSide = 16384
        private const val MaxFps = 240
        private const val MaxHours = 24

        internal fun checkScene(root: XmlNode): UiText? {
            val width = root["width"]?.toIntOrNull() ?: 0
            val height = root["height"]?.toIntOrNull() ?: 0
            return when {
                root.name != "scene" || width <= 0 || height <= 0 -> txt(R.string.library_err_scene_needs_size)
                width > MaxSide || height > MaxSide -> txt(R.string.library_err_scene_too_big, MaxSide.toString())
                root["fps"]?.toIntOrNull()?.let { it !in 1..MaxFps } == true -> txt(R.string.library_err_scene_fps, MaxFps.toString())
                root["totalTime"]?.toLongOrNull()?.let { it !in 0..MaxHours * 3_600_000L } == true -> txt(R.string.library_err_scene_long, MaxHours.toString())
                else -> null
            }
        }

        private val KnownAttributes = setOf(
            "id", "label", "startTime", "endTime", "fillType", "fillImage", "fillVideo", "inTime", "outTime", "speed", "blending",
            "parent", "hidden", "lock", "clippingMask", "mediaFillMode", "s", "tag", "align", "font", "size", "wrapWidth", "src", "type", "link",
            "presetId", "templatePPId", "points", "color", "stroke", "style", "scaleLinked", "loop", "loopIn", "mixPieces", "threeD",
            "noiseId", "retimeLength", "pathLayer", "matteFrame", "matteEdge", "genIn", "genOut", "genLoop", "outlineShape", "outlineMark", "textMetrics", "blendSource", "mediaCrop", "lookAt",
        )

        private fun allLayers(scene: XmlNode): Sequence<XmlNode> = scene.children.asSequence().filter { it.name in Scene.LAYER_TAGS }
            .flatMap { sequenceOf(it) + (it.child("scene")?.let(::allLayers) ?: emptySequence()) }

        private fun fontsOf(root: XmlNode): Set<String> = allLayers(root).filter { it.name == "text" }.mapNotNull { it["font"] }.filter { it.startsWith("imported?") }.toSet()

        private fun installFont(input: InputStream, font: String, dir: File, made: MutableList<File>): String? {
            val bytes = input.readAtMost(MAX_FONT_BYTES + 1).takeIf { it.size <= MAX_FONT_BYTES } ?: return null
            val (checked, kind) = try { checkedFont(bytes) } catch (e: FontImportError) { return null }
            if (!dir.isDirectory && !dir.mkdirs()) return null
            dir.listFiles()?.firstOrNull { it.isFile && it.length() == checked.size.toLong() && it.readBytes().contentEquals(checked) }?.let { return "imported?name=${it.name}" }
            val clean = File(FontName.parse(font).family).name.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").take(80).ifBlank { "font" }
            val target = (sequenceOf("$clean.${kind.extension}") + generateSequence(1) { it + 1 }.map { "$clean-$it.${kind.extension}" }).map { File(dir, it) }.first { !it.exists() }
            val part = File(dir, target.name + ".part")
            try {
                part.outputStream().use { it.write(checked); it.fd.sync() }
                if (!part.renameTo(target)) return null
            } finally {
                part.delete()
            }
            made += target
            return "imported?name=${target.name}"
        }

        internal fun isModel(head: ByteArray): Boolean {
            if (head.size >= 4 && head.copyOf(4).decodeToString() == "glTF") return true
            val text = head.decodeToString().removePrefix("\uFEFF").trimStart()
            if (text.startsWith("{")) return "\"asset\"" in text && "\"version\"" in text
            val words = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }?.split(Regex("\\s+")) ?: return false
            return words.size >= 2 && when (words[0]) { "v", "vt", "vn" -> words[1].toFloatOrNull() != null; "o", "g", "mtllib", "usemtl" -> true; else -> false }
        }

        private fun leaf(name: String): String? = name.substringAfterLast('/').substringAfterLast('\\').takeIf { it.isNotEmpty() && it != "." && it != ".." }

        private fun portable(name: String) = name.replace(Regex("[<>:\"|?*\\x00-\\x1f]"), "_").trimEnd(' ', '.').ifEmpty { "media" }

        private fun entryPath(name: String) = name.replace('\\', '/').trimStart('/')

        private fun find(reference: String, paths: Collection<String>): String? {
            val path = entryPath(reference)
            val name = leaf(path) ?: return null
            return path.takeIf { it in paths } ?: paths.firstOrNull { it.endsWith("/$path") } ?: paths.firstOrNull { leaf(it) == name }
        }

        private fun eachEntry(open: () -> InputStream, limits: ImportLimits, visit: (String, InputStream) -> Unit) {
            var left = limits.unpacked
            var entries = 0
            ZipInputStream(open().buffered()).use { zip ->
                fun charge(n: Int) {
                    left -= n
                    if (left < 0) throw ImportFailed(txt(R.string.library_err_package_large, (limits.unpacked shr 20).toString()))
                }
                val counted = object : InputStream() {
                    override fun read(): Int = zip.read().also { if (it >= 0) charge(1) }
                    override fun read(b: ByteArray, off: Int, len: Int): Int = zip.read(b, off, len).also { if (it > 0) charge(it) }
                }
                while (true) {
                    val entry = (try { zip.nextEntry } catch (e: IllegalArgumentException) { throw ImportFailed(txt(R.string.library_err_malformed_package, e.message.toString())) }) ?: break
                    if (++entries > limits.entries) throw ImportFailed(txt(R.string.library_err_too_many_files, limits.entries.toString()))
                    if (!entry.isDirectory) entryPath(entry.name).takeIf { leaf(it) != null }?.let { visit(it, counted) }
                    counted.drain()
                }
            }
        }

        private fun readText(input: InputStream, limit: Int): String {
            val bytes = input.readAtMost(limit + 1)
            if (bytes.size > limit) throw ImportFailed(if (limit == MaxXml) txt(R.string.library_err_xml_large) else txt(R.string.library_err_project_too_large, (limit shr 20).toString()))
            return bytes.toString(Charsets.UTF_8)
        }

        private fun copy(input: InputStream, target: File, allowed: Long): Long {
            var total = 0L
            val buffer = ByteArray(64 * 1024)
            try {
                target.outputStream().use { out ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > allowed) throw ImportFailed(txt(R.string.library_err_media_large, (allowed shr 20).toString()))
                        out.write(buffer, 0, n)
                    }
                    out.fd.sync()
                }
            } catch (t: Throwable) {
                target.delete()
                throw t
            }
            return total
        }

        fun forApp(context: Context, store: ProjectStore, asElement: Boolean? = null): Importer {
            val catalog = EffectCatalog.read(context)
            val fonts = FontLibrary(context)
            val importedDir = File(context.filesDir, "fonts/imported")
            val daFontCache = HashMap<String, String?>()
            return Importer(
                store,
                access = MediaAccess.forApp(context),
                exists = { uri -> runCatching { context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { true } }.getOrNull() == true },
                canRun = { catalog.find(it) != null || it.endsWith(".textspacing") },
                hasFont = { fonts.localFile(it) != null },
                googleFont = { font -> app.absentmotion.fonts.googleFontFor(FontName.parse(font).family, kotlinx.coroutines.runBlocking { fonts.googleFonts() })?.xml },
                daFont = { font ->
                    if (font in daFontCache) daFontCache[font]
                    else if (daFontCache.size >= 8) null
                    else runCatching {
                        val family = FontName.parse(font).family
                        kotlinx.coroutines.runBlocking {
                            app.absentmotion.fonts.resolveDaFont(family, install = { _, bytes ->
                                installFont(bytes.inputStream(), font, importedDir, mutableListOf())
                            })
                        }
                    }.getOrNull().also { daFontCache[font] = it }
                },
                relink = { MediaRelink.relink(context, it) },
                migration = EffectMigration.read(context, catalog),
                fonts = importedDir,
                asElement = asElement,
            )
        }
    }
}
