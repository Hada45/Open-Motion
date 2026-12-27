package app.absentmotion.library

import app.absentmotion.model.withSlowestSpeeds
import app.absentmotion.R
import app.absentmotion.i18n.AppText
import app.absentmotion.platform.Context
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.LINK_EDITED
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.mapMediaUris
import app.absentmotion.model.mediaUris
import app.absentmotion.model.withCopiedLayerIds
import app.absentmotion.model.writeUtf8
import java.io.OutputStream
import java.io.Writer
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class ProjectInfo(
    val id: String,
    val title: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val durationMs: Int,
    val sizeBytes: Long,
    val modified: Long,
    val thumbnail: File?,
    val isElement: Boolean,
    val damaged: Boolean = false,
)

class ProjectStore(private val root: File, private val dropProxies: (Collection<String>, (String) -> Boolean) -> Unit = { _, _ -> }) {
    constructor(context: Context) : this(context.filesDir, proxyDropper(context.applicationContext))

    private val dir = File(root, "projects").apply { mkdirs() }

    private val listed = ConcurrentHashMap<String, ProjectInfo>()

    val versions = ProjectVersions(File(dir, "versions"))

    val folders by lazy { Folders.at(root) }

    private val index = File(root, "projects.index")
    private var indexRead = false
    private class LinkScan(val modified: Long, val length: Long, val links: Set<String>)
    private val linkScans = HashMap<String, LinkScan>()
    private val linkScanLock = Any()
    private val linkIndex = File(root, "links.index")
    private var linkIndexRead = false
    private var linkDirty = false

    @Synchronized private fun readIndex() {
        if (indexRead) return
        indexRead = true
        runCatching {
            val all = org.json.JSONObject(index.readText())
            for (id in all.keys()) {
                val a = all.getJSONArray(id)
                listed.putIfAbsent(id, ProjectInfo(id, a.getString(0), a.getInt(1), a.getInt(2), a.getInt(3), a.getInt(4), a.getLong(5), a.getLong(6), null, a.getBoolean(7)))
            }
        }
    }

    private fun writeIndex(ids: Set<String>) {
        listed.keys.retainAll(ids)
        val all = org.json.JSONObject()
        for (info in listed.values) if (!info.damaged) all.put(info.id, org.json.JSONArray(listOf(info.title, info.width, info.height, info.fps, info.durationMs, info.sizeBytes, info.modified, info.isElement)))
        runCatching { writeAtomically(index, all.toString(), sync = false) }
    }

    fun folderStamp(): Long = dir.lastModified()

    fun list(includeDamaged: Boolean = false): List<ProjectInfo> {
        readIndex()
        val files = dir.listFiles { f -> f.extension == "xml" && safeSegment(f.nameWithoutExtension) }.orEmpty()
        var parsed = false
        val infos = files.mapNotNull { file -> info(file, includeDamaged) { parsed = true } }
        val present = files.mapTo(HashSet()) { it.nameWithoutExtension }
        listed.keys.retainAll(present)
        if (parsed || listed.size != files.size) writeIndex(present)
        return infos
    }

    private val mediaBytes = ConcurrentHashMap<String, Pair<Long, Long>>()

    private fun mediaSizeBytes(id: String): Long {
        val dir = mediaDir(id)
        if (!dir.isDirectory) {
            mediaBytes.remove(id)
            return 0L
        }
        val stamp = dir.lastModified()
        mediaBytes[id]?.let { (cachedStamp, bytes) -> if (cachedStamp == stamp) return bytes }
        val total = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        mediaBytes[id] = stamp to total
        return total
    }

    private fun info(file: File, includeDamaged: Boolean, onParsed: () -> Unit): ProjectInfo? {
        val id = file.nameWithoutExtension
        val modified = file.savedTime()
        val size = file.length()
        val info = listed[id]?.takeIf { it.modified == modified && it.sizeBytes == size } ?: run {
            onParsed()
            val scene = file.projectScene()
            if (scene == null) ProjectInfo(id, damagedTitle(runCatching { file.bufferedReader().use { it.readPrefix() } }.getOrNull()), 0, 0, 0, 0, size, modified, null, isElement = false, damaged = true)
            else ProjectInfo(
                id = id, title = scene.title, width = scene.width, height = scene.height,
                fps = scene.fps, durationMs = scene.totalTime, sizeBytes = size, modified = modified,
                thumbnail = null, isElement = scene.node["type"] == "element",
            )
        }.also { listed[id] = it }
        return if (info.damaged && !includeDamaged) null else info.copy(thumbnail = thumbnailFile(id).takeIf { it.exists() }, sizeBytes = size + mediaSizeBytes(id))
    }

    private fun damagedTitle(text: String?): String =
        text?.take(65_536)?.let { DamagedTitle.find(it)?.groupValues?.get(1) }
            ?.replace("&quot;", "\"")?.replace("&lt;", "<")?.replace("&gt;", ">")?.replace("&apos;", "'")?.replace("&amp;", "&")
            ?.takeIf { it.isNotBlank() } ?: AppText.get(R.string.library_damaged_project)

    class DamagedVersion : java.io.IOException("The chosen version is damaged")

    fun restore(id: String, version: ProjectVersions.Version) {
        val chosen = version.file.readText()
        if (projectScene(chosen) == null) throw DamagedVersion()
        val picture = version.thumbnail.takeIf { it.exists() }?.readBytes()
        text(id)?.let { if (projectScene(it) != null) versions.snapshot(id, it) else versions.keepDamaged(id, it) }
        save(id, chosen)
        if (picture != null) thumbnailFile(id).writeBytes(picture) else thumbnailFile(id).delete()
        recoveryFile(id).delete()
    }

    private fun recoveryFile(id: String) = File(root, "recovery").child("$id.xml")

    fun load(id: String): Scene? = read(id)?.let { withLinkedElements(it, id) }?.withSlowestSpeeds()

    private fun read(id: String): Scene? = sceneFile(id).projectScene(report = true)

    private fun withLinkedElements(scene: Scene, id: String): Scene {
        val media = ArrayList<MediaDeclaration>()
        var inlined = 0
        val byLink by lazy { projectIds().associateBy(::linkOf) }
        fun follow(layers: List<XmlNode>, open: Set<String>): List<XmlNode> = layers.map { layer ->
            val linked = layer["link"]?.takeIf { layer[LINK_EDITED] == null }?.let(byLink::get)?.takeIf { it !in open }
            val element = linked?.let(::read)?.takeIf { it.isElement }?.withCopiedLayerIds()
            when {
                element != null -> {
                    inlined += 1 + element.node.children.size
                    check(inlined <= 100_000) { AppText.get(R.string.project_too_many_linked) }
                    media += element.media
                    val inner = element.node.copy(children = follow(element.node.children, open + linked))
                    layer.copy(children = layer.children.map { if (it.name == "scene") inner else it })
                }
                layer.name == "embedScene" -> layer.copy(children = layer.children.map { if (it.name == "scene") it.copy(children = follow(it.children, open)) else it })
                else -> layer
            }
        }
        val followed = Scene(scene.node.copy(children = follow(scene.node.children, setOf(id))))
        return media.fold(followed) { acc, record -> acc.withMedia(record) }
    }

    fun linkOf(id: String): String = runCatching { UUID.fromString(id).toString() }.getOrNull() ?: UUID.nameUUIDFromBytes(id.toByteArray()).toString()

    fun idOfLink(link: String): String? = projectIds().firstOrNull { linkOf(it) == link }

    private fun projectIds() = dir.listFiles { f -> f.extension == "xml" }.orEmpty().map { it.nameWithoutExtension }

    private fun readLinkIndex() {
        synchronized(linkScanLock) {
            if (linkIndexRead) return
            linkIndexRead = true
            runCatching {
                val all = org.json.JSONObject(linkIndex.readText())
                for (id in all.keys()) {
                    val entry = all.getJSONArray(id)
                    val values = entry.getJSONArray(2)
                    val links = HashSet<String>(values.length())
                    for (i in 0 until values.length()) links += values.getString(i)
                    linkScans.putIfAbsent(id, LinkScan(entry.getLong(0), entry.getLong(1), links))
                }
            }
        }
    }

    private fun writeLinkIndex() {
        val snapshot = synchronized(linkScanLock) {
            if (!linkDirty) return
            linkDirty = false
            HashMap(linkScans)
        }
        val present = runCatching { projectIds().toHashSet() }.getOrDefault(emptySet())
        val all = org.json.JSONObject()
        for ((id, scan) in snapshot) {
            if (present.isNotEmpty() && id !in present) continue
            all.put(id, org.json.JSONArray().put(scan.modified).put(scan.length).put(org.json.JSONArray(scan.links.toList())))
        }
        runCatching { writeAtomically(linkIndex, all.toString(), sync = false) }
    }

    private fun projectLinks(file: File): Set<String> {
        val id = file.nameWithoutExtension
        val modified = file.lastModified()
        val length = file.length()
        synchronized(linkScanLock) {
            linkScans[id]?.takeIf { it.modified == modified && it.length == length }?.let { return it.links }
        }
        val links = file.linkIds() ?: return emptySet()
        synchronized(linkScanLock) {
            if (linkScans.size > 512) linkScans.clear()
            linkScans[id] = LinkScan(modified, length, links)
            linkDirty = true
        }
        return links
    }

    fun linkedBy(id: String): List<String> = linkedBy(listOf(id)).toList()

    fun linkedBy(ids: Collection<String>): Set<String> {
        val requested = ids.toSet()
        if (requested.isEmpty()) return emptySet()
        readLinkIndex()
        val parsed = requested.associateWith(::linkOf)
        val found = LinkedHashSet<String>()
        for (info in list()) {
            val links = projectLinks(sceneFile(info.id))
            if (links.isNotEmpty() && parsed.any { (id, link) -> id != info.id && link in links }) found += info.title
        }
        writeLinkIndex()
        return found
    }

    @Synchronized
    fun save(id: String, scene: Scene) = writeAtomically(sceneFile(id), write = scene::writeXml)

    @Synchronized
    internal fun snapshot(id: String) = versions.snapshotFile(id, sceneFile(id))

    fun revision(id: String): java.nio.file.attribute.BasicFileAttributes? = runCatching {
        java.nio.file.Files.readAttributes(sceneFile(id).toPath(), java.nio.file.attribute.BasicFileAttributes::class.java)
    }.getOrNull()

    @Synchronized
    fun save(id: String, xml: String) = writeAtomically(sceneFile(id), xml)

    fun text(id: String): String? = runCatching { sceneFile(id).readText() }.getOrNull()

    fun usedMedia(context: Context): List<app.absentmotion.media.DeviceMedia> {
        val seen = HashSet<String>()
        return list().sortedByDescending { it.modified }.flatMap { project ->
            text(project.id)?.let { MediaTag.findAll(it) }.orEmpty().mapNotNull { tag ->
                val media = runCatching { app.absentmotion.model.MediaDeclaration(XmlNode.parse(tag.value)) }.getOrNull() ?: return@mapNotNull null
                val video = media.type.startsWith("video/")
                if (!video && !media.type.startsWith("image/") || !seen.add(media.uri)) return@mapNotNull null
                val uri = runCatching { android.net.Uri.parse(openableUri(media.uri)) }.getOrNull()?.takeIf { uri -> runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } }.getOrNull() == true } ?: return@mapNotNull null
                app.absentmotion.media.DeviceMedia(uri, media.title, "", project.title, video, (media.duration / 1000).coerceAtLeast(0), project.modified, project.modified, svg = media.type == "image/svg+xml")
            }
        }
    }

    fun exists(id: String): Boolean = runCatching { sceneFile(id).exists() }.getOrDefault(false)

    fun newId(taken: Collection<String> = emptyList()): String {
        var n = System.currentTimeMillis()
        synchronized(reservedIds) {
            while (sceneFile("p$n").exists() || "p$n" in taken || "p$n" in reservedIds) n++
            reservedIds.add("p$n")
        }
        return "p$n"
    }

    fun create(scene: Scene): String = newId().also { save(it, scene) }

    fun mediaDir(id: String) = File(root, "media").child(id)

    fun createElement(scene: Scene): String {
        val id = UUID.randomUUID().toString()
        save(id, scene)
        return id
    }

    fun duplicate(id: String): String? {
        val source = load(id) ?: return null
        val copy = newId()
        val name = AppText.get(R.string.edit_layer_copy_name, source.title)
        val taken = list().mapTo(HashSet()) { it.title }
        var scene = source.withTitle(if (name in taken) generateSequence(2) { it + 1 }.map { "$name $it" }.first { it !in taken } else name)
        val from = mediaDir(id)
        try {
            if (from.isDirectory) {
                val old = folderUri(from)
                val new = folderUri(mediaDir(copy))
                from.copyRecursively(mediaDir(copy))
                scene = Scene(scene.node.mapMediaUris { uri -> fileForm(uri).let { if (it.startsWith(old)) new + it.substring(old.length) else uri } })
            }
            save(copy, scene)
        } catch (e: Exception) {
            mediaDir(copy).deleteRecursively()
            sceneFile(copy).delete()
            throw e
        }
        runCatching { thumbnailFile(id).takeIf { it.exists() }?.copyTo(thumbnailFile(copy), overwrite = true) }
        folders.follow(id, copy)
        return copy
    }

    fun replaceWith(id: String, from: String) {
        val incoming = text(from) ?: throw java.io.IOException("Missing project $from")
        text(id)?.let { if (projectScene(it) != null) versions.snapshot(id, it) else versions.keepDamaged(id, it) }
        val source = mediaDir(from)
        val moved = mediaDir(id).child("from-$from").takeIf { source.isDirectory }
        val xml = if (moved == null) incoming else {
            val old = folderUri(source)
            val new = folderUri(moved)
            Scene(Scene.parse(incoming).node.mapMediaUris { uri -> fileForm(uri).let { if (it.startsWith(old)) new + it.substring(old.length) else uri } }).toXml()
        }
        fun move(a: File, b: File) {
            b.parentFile?.mkdirs()
            if (!a.renameTo(b)) { a.copyRecursively(b, overwrite = true); a.deleteRecursively() }
        }
        moved?.let { move(source, it) }
        try {
            save(id, xml)
        } catch (t: Throwable) {
            moved?.let { runCatching { move(it, source) } }
            throw t
        }
        runCatching { thumbnailFile(from).takeIf { it.exists() }?.let { it.copyTo(thumbnailFile(id), overwrite = true); it.delete() } }
        sceneFile(from).delete()
        recoveryFile(from).delete()
        versions.delete(from)
    }

    fun delete(id: String, aiDir: File? = null, keep: Boolean = false) = delete(listOf(id), aiDir, keep)

    fun delete(all: Collection<String>, aiDir: File? = null, keep: Boolean = false) {
        val ids = all.toSet()
        if (!keep) this.folders.move(ids, null)
        fun discard(file: File, entry: String) {
            if (!keep || !file.exists()) { file.deleteRecursively(); return }
            val place = File(File(trashRoot, entry), file.path.removePrefix(root.path).trimStart('/', '\\'))
            place.parentFile?.mkdirs()
            if (!file.renameTo(place)) { file.copyRecursively(place, overwrite = true); file.deleteRecursively() }
        }
        if (keep) for (id in ids.filter { safeSegment(it) }) File(trashRoot, id).also { it.deleteRecursively(); it.mkdirs(); runCatching { File(it, "deleted").writeText(System.currentTimeMillis().toString()) } }
        val ownUris = LinkedHashSet<String>()
        for (id in ids) {
            for (file in listOf(sceneFile(id)) + versions.list(id).map { it.file }) {
                runCatching { file.bufferedReader().use { Scene.parse(it) }.node.keptUris() }.getOrNull()?.let(ownUris::addAll)
            }
        }
        val owners = (ids + ownUris.mapNotNull(::ownerOf)).distinct()
        for (id in ids) {
            discard(sceneFile(id), id)
            discard(thumbnailFile(id), id)
            recoveryFile(id).delete()
            if (safeSegment(id)) discard(versions.dir(id), id)
        }
        val damaged = ArrayList<String>()
        var unreadable = false
        val others by lazy {
            (dir.listFiles { f -> f.extension == "xml" }.orEmpty().toList() + File(root, "templates").listFiles { f -> f.isDirectory }.orEmpty().map { File(it, "scene.xml") }.filter { it.exists() } + trashedScenes().filter { it.nameWithoutExtension !in ids })
                .flatMapTo(HashSet()) { f ->
                    if (unreadable) return@flatMapTo emptyList()
                    val text = try { f.readText() } catch (e: Exception) { unreadable = true; return@flatMapTo emptyList() } catch (e: OutOfMemoryError) { unreadable = true; return@flatMapTo emptyList() }
                    val uris = runCatching { Scene.parse(text).node.keptUris() }.getOrNull()
                    if (uris == null) { damaged += text; emptyList() } else uris.map(::fileForm)
                }
        }
        val otherUris = others
        if (!unreadable) runCatching { dropProxies(ownUris) { fileForm(it) in otherUris } }
        val targets = owners.filter { it in ids || !sceneFile(it).exists() }
        if (aiDir?.list().isNullOrEmpty() && targets.all { mediaDir(it).list().isNullOrEmpty() }) {
            targets.forEach { mediaDir(it).delete() }
            return
        }
        val folders = owners.map { folderUri(mediaDir(it)) }.flatMap { listOf(it, otherFileForm(it)) }
        val used = app.absentmotion.editor.clipboardUris().mapTo(HashSet(), ::fileForm)
        used += others
        fun scan(text: String) {
            val uris = runCatching { Scene.parse(text).node.keptUris() }.getOrNull()
            if (uris != null) uris.mapTo(used, ::fileForm) else damaged += text
        }
        if (!unreadable) {
            val versionsAndRecovery = File(dir, "versions").listFiles { f -> f.isDirectory }.orEmpty().flatMap { it.listFiles { f -> f.extension == "xml" || f.extension == "damaged" }.orEmpty().toList() } +
                File(root, "recovery").listFiles { f -> f.extension == "xml" }.orEmpty()
            for (file in versionsAndRecovery) {
                val text = try { file.readText() } catch (e: Exception) { unreadable = true; break } catch (e: OutOfMemoryError) { unreadable = true; break }
                if (file.extension == "damaged" || folders.any(text::contains) || aiDir != null && text.contains("/ai/")) scan(text)
            }
        }
        if (unreadable) return
        fun mentioned(part: String) = listOf(part, otherFileForm(part)).any { form -> damaged.any { it.contains(form) || it.contains(form.replace("&", "&amp;")) } }
        for (owner in targets) {
            val folder = mediaDir(owner)
            folder.listFiles()?.filter { f ->
                val uri = f.toURI().toString()
                !mentioned(uri) && if (f.isDirectory) used.none { it.startsWith(uri) } else uri !in used
            }?.forEach { discard(it, if (owner in ids) owner else ids.first()) }
            folder.delete()
        }
        aiDir?.listFiles()?.filter { f -> f.isFile && used.none { it.endsWith("/" + f.name) } && !(keep && ownUris.any { it.endsWith("/" + f.name) }) && !mentioned("/" + f.name) }?.forEach { it.delete() }
    }

    class Trashed(val id: String, val title: String, val deleted: Long, val thumbnail: File?)

    private val trashRoot = File(root, "trash")

    val hasTrash: Boolean get() = trashedScenes().isNotEmpty()

    private fun trashedScenes(): List<File> = trashRoot.listFiles { f -> f.isDirectory }.orEmpty().map { File(it, "projects/${it.name}.xml") }.filter { it.isFile }

    private fun deletedAt(entry: File): Long = runCatching { File(entry, "deleted").readText().trim().toLong() }.getOrNull() ?: entry.lastModified()

    fun trashed(): List<Trashed> = trashRoot.listFiles { f -> f.isDirectory && safeSegment(f.name) }.orEmpty().mapNotNull { entry ->
        val scene = File(entry, "projects/${entry.name}.xml").takeIf { it.isFile } ?: return@mapNotNull null
        Trashed(entry.name, damagedTitle(runCatching { scene.bufferedReader().use { it.readPrefix() } }.getOrNull()), deletedAt(entry), File(entry, "projects/${entry.name}.png").takeIf { it.exists() })
    }.sortedByDescending { it.deleted }

    fun purgeTrash(aiDir: File? = null, now: Long = System.currentTimeMillis(), days: Long = 30) {
        for (entry in trashRoot.listFiles { f -> f.isDirectory }.orEmpty()) {
            if (now - deletedAt(entry) > days * 86_400_000L) deleteNow(entry.name, aiDir)
        }
    }

    fun deleteNow(id: String, aiDir: File? = null) {
        if (restoreTrashed(id)) delete(id, aiDir) else if (safeSegment(id)) File(trashRoot, id).deleteRecursively()
    }

    fun restoreTrashed(id: String): Boolean {
        val entry = File(trashRoot, id).takeIf { safeSegment(id) && it.isDirectory } ?: return false
        if (sceneFile(id).exists()) return false
        fun back(from: File, to: File) {
            if (from.isDirectory) from.listFiles().orEmpty().forEach { back(it, File(to, it.name)) }
            else if (from.exists() && !to.exists()) {
                to.parentFile?.mkdirs()
                if (!from.renameTo(to)) { from.copyTo(to); from.delete() }
            }
        }
        back(File(entry, "media"), File(root, "media"))
        File(entry, "projects/$id.xml").setLastModified(System.currentTimeMillis())
        back(File(entry, "projects"), dir)
        entry.deleteRecursively()
        val media = folderUri(File(root, "media"))
        val missing = load(id)?.node?.keptUris().orEmpty().map(::fileForm).filter { it.startsWith(media) }.map { runCatching { File(java.net.URI(it)) }.getOrNull() }.filter { it != null && !it.exists() }
        for (file in missing) file?.let { lost ->
            val inside = lost.path.removePrefix(root.path).trimStart('/', '\\')
            trashRoot.listFiles { f -> f.isDirectory }.orEmpty().map { File(it, inside) }.firstOrNull { it.isFile }?.let { back(it, lost) }
        }
        return true
    }

    fun inMediaFolder(uri: String): Boolean = ownerOf(uri) != null

    fun mentions(part: String): Boolean = (dir.listFiles { f -> f.extension == "xml" }.orEmpty().toList() + File(root, "templates").listFiles { f -> f.isDirectory }.orEmpty().map { File(it, "scene.xml") } + trashedScenes())
        .any { f -> f.exists() && runCatching { f.readText().contains(part) }.getOrDefault(true) }

    private fun ownerOf(uri: String): String? {
        val media = folderUri(File(root, "media"))
        return fileForm(uri).takeIf { it.startsWith(media) }?.removePrefix(media)?.substringBefore('/')?.takeIf(::safeSegment)
    }

    fun thumbnailFile(id: String) = dir.child("$id.png")

    private fun folderUri(dir: File) = dir.toURI().toString().trimEnd('/') + "/"

    private fun fileForm(uri: String) = if (uri.startsWith("file:")) runCatching { File(java.net.URI(uri)).toURI().toString() }.getOrDefault(uri) else uri

    private fun otherFileForm(uri: String) = if (uri.startsWith("file:/") && !uri.startsWith("file://")) "file://" + uri.removePrefix("file:") else uri

    internal fun sceneFile(id: String) = dir.child("$id.xml")

    private companion object {
        val reservedIds = HashSet<String>()
        val DamagedTitle = Regex("""<scene\b[^>]*?\btitle="([^"]*)"""")
    }
}

private fun File.linkIds(): Set<String>? = runCatching {
    val out = HashSet<String>()
    bufferedReader().use { reader ->
        val buffer = CharArray(64 * 1024)
        var carry = ""
        while (true) {
            val n = reader.read(buffer)
            if (n < 0) break
            val chunk = buffer.concatToString(0, n)
            val text = if (carry.isEmpty()) chunk else carry + chunk
            var at = 0
            while (true) {
                val open = text.indexOf("link=\"", at)
                if (open < 0) break
                val start = open + 6
                val end = text.indexOf('"', start)
                if (end < 0) break
                if (end - start == 36) out += text.substring(start, end)
                at = end + 1
            }
            carry = if (text.length > 43) text.takeLast(43) else text
        }
    }
    out
}.getOrNull()

private fun java.io.Reader.readPrefix(): String {
    val prefix = CharArray(65536)
    var used = 0
    while (used < prefix.size) {
        val read = read(prefix, used, prefix.size - used)
        if (read < 0) break
        used += read
    }
    return prefix.concatToString(0, used)
}

private fun File.projectScene(report: Boolean = false): Scene? =
    runCatching { bufferedReader().use { Scene.parse(it) } }.onFailure { if (report && exists()) unreadable(name, it) }.getOrNull()?.takeIf(::validProjectScene)

private fun unreadable(name: String, error: Throwable) {
    app.absentmotion.platform.Log.w("AMProject", "cannot read $name", error)
    CrashLogs.note("project $name could not be read: ${error::class.simpleName}: ${error.message.orEmpty().take(200)}")
}

internal fun projectScene(text: String): Scene? = runCatching { Scene.parse(text) }.getOrNull()?.takeIf(::validProjectScene)

private val MediaTag = Regex("<media\\s[^>]*/>")

private fun validProjectScene(scene: Scene): Boolean = run {
    scene.node.name == "scene" && (scene.node["width"]?.toIntOrNull() ?: 0) > 0 && (scene.node["height"]?.toIntOrNull() ?: 0) > 0
}

private fun proxyDropper(context: Context): (Collection<String>, (String) -> Boolean) -> Unit = { uris, used -> app.absentmotion.media.VideoProxies.drop(context, uris, used) }

internal fun XmlNode.keptUris(): Set<String> = mediaUris() + buildSet {
    fun walk(n: XmlNode) {
        if (n.name == "ai") listOf("original", "result").forEach { key -> n[key]?.let { add(it) } }
        n.children.forEach(::walk)
    }
    walk(this@keptUris)
}

internal val ProjectId = Regex("[A-Za-z0-9_-]{1,64}")

internal fun safeSegment(name: String) = name.isNotEmpty() && name != "." && name != ".." && name.none { it == '/' || it == '\\' || it == '\u0000' }

internal fun File.child(name: String): File {
    require(safeSegment(name)) { "Unsafe file name" }
    return File(this, name).also { require(it.canonicalFile.parentFile == canonicalFile) { "Unsafe file name" } }
}

private val atomicWrites = Any()

internal fun writeAtomically(target: File, text: String, sync: Boolean = true) =
    writeAtomically(target, sync) { writer ->
        for (offset in text.indices step 8192) writer.write(text, offset, minOf(8192, text.length - offset))
    }

internal fun writeAtomically(target: File, sync: Boolean = true, write: (Writer) -> Unit) =
    writeFileAtomically(target, sync) { it.writeUtf8(write) }

internal fun writeFileAtomically(target: File, sync: Boolean = true, write: (OutputStream) -> Unit) = synchronized(atomicWrites) {
    target.parentFile?.mkdirs()
    val temp = File(target.parentFile, target.name + ".tmp")
    try {
        java.io.FileOutputStream(temp).use { out ->
            write(out)
            if (sync) out.fd.sync()
        }
        replaceAtomically(temp, target)
    } catch (e: Throwable) {
        temp.delete()
        throw e
    }
}

internal fun replaceAtomically(temp: File, target: File, tries: Int = if (app.absentmotion.platform.PlatformFeatures.desktop) 4 else 1) {
    repeat(tries) { attempt ->
        try {
            java.nio.file.Files.move(temp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            return
        } catch (e: java.nio.file.FileSystemException) {
            if (attempt == tries - 1 || e is java.nio.file.NoSuchFileException) throw e
            Thread.sleep(50)
        }
    }
}

private const val YEAR_2000_MS = 946_684_800_000L

internal fun File.savedTime(now: Long = System.currentTimeMillis()): Long {
    val time = lastModified()
    if (time !in 1 until YEAR_2000_MS) return time
    val repaired = time * 1000
    if (repaired !in YEAR_2000_MS..now + 86_400_000L) return time
    setLastModified(repaired)
    return repaired
}
