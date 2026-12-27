package app.absentmotion.library

import app.absentmotion.platform.drain
import app.absentmotion.platform.readAtMost
import app.absentmotion.R
import app.absentmotion.fonts.FontImportError
import app.absentmotion.fonts.MAX_FONT_BYTES
import app.absentmotion.fonts.checkedFont
import app.absentmotion.fonts.FontName
import app.absentmotion.i18n.txt
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.mapMediaUris
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object Backup {
    const val EXTENSION = "absbackup"
    private const val MARKER = "absentmotion-backup.txt"
    private const val FORMAT = "AbsentMotion backup 1"
    private const val MAX_TEXT = 64 shl 20
    private const val MAX_ENTRIES = 100_000
    private const val UNPACKED_HEADROOM = 64L shl 20
    private const val UNPACKED_RATIO = 200L
    private const val SMALL_STORED = 4L shl 20
    private val VersionFile = Regex("[0-9]{1,19}\\.(?:xml|png|damaged)")

    data class Restored(val added: Int, val renamed: Int, val skipped: Int, val rejected: Int = 0)

    fun files(root: File, includeMedia: Boolean, ai: File? = null): List<Pair<String, File>> {
        fun under(base: File, prefix: String) = base.walkTopDown().filter { it.isFile && it.extension != "tmp" && it.extension != "part" }
            .map { prefix + it.relativeTo(base).invariantSeparatorsPath to it }.toList()
        fun under(dir: String) = under(File(root, dir), "$dir/")
        val projects = under("projects")
        val (scenes, rest) = projects.partition { (name, _) -> name.count { it == '/' } == 1 && name.endsWith(".xml") }
        val templates = under("templates").filter { (name, _) -> includeMedia || name.split('/').getOrNull(2) != "media" }
        val media = if (includeMedia) under("media") + under("fonts/imported") + (ai?.let { under(it, "ai/") } ?: emptyList()) else emptyList()
        val single = listOf(PaletteLibrary.FILE, Folders.FILE).map { it to File(root, it) }.filter { (_, file) -> file.isFile }
        return scenes + rest + under("presets") + single + templates + media
    }

    fun write(root: File, out: OutputStream, includeMedia: Boolean, ai: File? = null, progress: (done: Long, total: Long) -> Unit = { _, _ -> }) =
        writeFiles(root, files(root, includeMedia, ai), out, progress, ai.takeIf { includeMedia })

    private fun isPresetEntry(name: String) = name.startsWith("presets/") || name.startsWith("media/preset-")

    fun presetFiles(root: File): List<Pair<String, File>> =
        (listOf(File(root, "presets")) + File(root, "media").listFiles { f -> f.isDirectory && f.name.startsWith("preset-") }.orEmpty())
            .flatMap { base -> base.walkTopDown().filter { it.isFile && it.extension != "tmp" && it.extension != "part" }.toList() }
            .map { it.relativeTo(root).invariantSeparatorsPath to it }

    fun writePresets(root: File, out: OutputStream) = writeFiles(root, presetFiles(root), out)

    fun isBackup(file: File): Boolean = runCatching { java.util.zip.ZipFile(file).use { it.getEntry(MARKER) != null } }.getOrDefault(false)

    fun restorePresets(store: ProjectStore, root: File, backup: File, access: MediaAccess = MediaAccess.forPhone(root)): Int {
        fun count() = File(root, "presets").listFiles { f -> f.extension == "xml" }.orEmpty().size
        val before = count()
        backup.inputStream().use { restoreFiltered(store, root, it, access, ai = null, onlyPresets = true, progress = {}) }
        return count() - before
    }

    internal fun writeFiles(root: File, files: List<Pair<String, File>>, out: OutputStream, progress: (done: Long, total: Long) -> Unit = { _, _ -> }, ai: File? = null) {
        val total = files.sumOf { it.second.length() }.coerceAtLeast(1)
        var done = 0L
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(MARKER))
            zip.write("$FORMAT\n${rootUri(root)}\n${ai?.let(::rootUri).orEmpty()}\n".toByteArray())
            zip.closeEntry()
            val buffer = ByteArray(64 * 1024)
            for ((name, file) in files) {
                val source = try { java.io.FileInputStream(file) } catch (e: java.io.FileNotFoundException) { if (name.startsWith("projects/versions/")) continue else throw e }
                source.use { opened ->
                    val input = if (!name.endsWith(".xml") && file.length() <= SMALL_STORED) opened.readBytes().inputStream() else opened
                    val entry = if (name.endsWith(".xml")) ZipEntry(name) else storedEntry(name, input)
                    zip.putNextEntry(entry.apply { time = file.lastModified() })
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        zip.write(buffer, 0, n)
                        done += n
                        progress(done, total)
                    }
                    zip.closeEntry()
                }
            }
        }
    }

    fun restore(store: ProjectStore, root: File, input: InputStream, access: MediaAccess = MediaAccess.forPhone(root), ai: File? = null, progress: (read: Long) -> Unit = {}): Restored =
        restoreFiltered(store, root, input, access, ai, onlyPresets = false, progress = progress)

    private fun restoreFiltered(store: ProjectStore, root: File, input: InputStream, access: MediaAccess, ai: File?, onlyPresets: Boolean, progress: (read: Long) -> Unit): Restored {
        val projects = File(root, "projects").apply { mkdirs() }
        val renamed = HashMap<String, String>()
        val skipped = HashSet<String>()
        val rejected = HashSet<String>()
        val scenes = HashSet<String>()
        val early = HashSet<String>()
        val unsure = LinkedHashMap<String, File>()
        val parked = ArrayList<Pair<List<String>, File>>()
        val waiting = ArrayList<Pair<String, File>>()
        val ready = ArrayList<Pair<String, File>>()
        val staged = ArrayList<File>()
        val created = ArrayList<File>()
        val stamps = HashMap<String, Long>()
        val fonts = HashMap<String, String>()
        val texts = ArrayList<File>()
        val staging = File(root, "restore-staging").also { it.deleteRecursively() }
        val held = HashMap<String, Boolean>()
        var folders: String? = null
        var added = 0
        var oldRoot = ""
        var oldAi = ""
        var read = 0L
        val counted = object : FilterInputStream(input) {
            override fun read(): Int = super.read().also { if (it >= 0) progress(++read) }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) { read += it; progress(read) } }
        }
        fun moved(text: String): String {
            val inside = if (oldRoot.isEmpty()) text else fileUris(oldRoot, "(?:media/([^/\"<>]+)/|templates/)").replace(text) {
                val id = it.groupValues[2]
                sameForm(it, root) + if (id.isEmpty()) "templates/" else "media/" + (renamed[id] ?: id) + "/"
            }
            return if (oldAi.isEmpty() || ai == null) inside else fileUris(oldAi, "").replace(inside) { sameForm(it, ai) }
        }
        fun remap(text: String, defuse: Boolean = true): String {
            val moved = moved(text)
            val node = runCatching { Scene.parse(moved).node }.getOrNull() ?: return moved
            val links = renamed.entries.associate { (old, new) -> store.linkOf(old) to store.linkOf(new) }
            val userLinks = app.absentmotion.platform.PlatformFeatures.userFiles && oldRoot == rootUri(root)
            val defused = (if (defuse) node.mapMediaUris { access.defused(it, userLinks) } else node).mapLinks { links[it] ?: it }.mapFonts(fonts)
            return if (defused == node) moved else Scene(defused).toXml()
        }
        fun freshId(id: String): String =
            if (runCatching { UUID.fromString(id) }.isSuccess) UUID.randomUUID().toString()
            else generateSequence(System.currentTimeMillis()) { it + 1 }.map { "p$it" }.first { p ->
                !File(projects, "$p.xml").exists() && p !in renamed.values && waiting.none { it.first == p } && ready.none { it.first == p }
            }
        fun rename(id: String) {
            if (id in early) throw ImportFailed(txt(R.string.library_err_backup_changed))
            renamed[id] = freshId(id)
        }
        fun settle(final: Boolean) {
            for ((id, text) in waiting) {
                store.restoreTrashed(id)
                val local = File(projects, "$id.xml")
                if (local.exists()) {
                    if (runCatching { sameScene(local.readText(), moved(text.readText())) }.getOrDefault(false)) { unsure[id] = text; continue }
                    rename(id)
                }
                ready += id to text
            }
            waiting.clear()
            do {
                var changed = false
                val iterator = unsure.iterator()
                while (iterator.hasNext()) {
                    val (id, text) = iterator.next()
                    if (runCatching { sameScene(File(projects, "$id.xml").readText(), remap(text.readText(), defuse = false)) }.getOrDefault(false)) continue
                    rename(id)
                    ready += id to text
                    iterator.remove()
                    changed = true
                }
            } while (changed)
            val refs = unsure.mapValues { (_, text) -> runCatching { text.bufferedReader().use { Scene.parse(it) }.node.let { it.values("font").toSet() to it.values("link").toSet() } }.getOrNull() }
            val open = if (final) HashSet() else refs.filterValues { ref ->
                ref?.first?.any { font -> FontName.parse(font).takeIf { it.source == "imported" }?.family?.let { safeSegment(it) && File(root, "fonts/imported/$it").exists() } == true } == true
            }.keys.toHashSet()
            do {
                val links = open.map(store::linkOf).toSet()
                val more = refs.filter { (id, ref) -> id !in open && ref?.second?.any(links::contains) == true }.keys
                open += more
            } while (more.isNotEmpty())
            skipped += unsure.keys - open
            unsure.keys.retainAll(open)
        }
        fun makeDirs(dir: File) {
            val missing = generateSequence(dir) { it.parentFile }.takeWhile { !it.exists() }.toList()
            dir.mkdirs()
            created += missing.asReversed()
        }
        fun publish() {
            for ((id, text) in ready) {
                val target = renamed[id] ?: id
                val file = File(projects, "$target.xml").also { created += it }
                store.save(target, remap(text.readText()))
                stamps[id]?.let { file.setLastModified(it) }
                added++
            }
            ready.clear()
        }
        try {
            ZipInputStream(counted.buffered()).use { zip ->
                val first = try { zip.nextEntry } catch (e: IllegalArgumentException) { throw ImportFailed(txt(R.string.library_err_malformed_package, e.message.toString())) }
                val head = if (first?.name == MARKER) zip.readAtMost(4096).toString(Charsets.UTF_8).lines() else emptyList()
                if (head.firstOrNull() != FORMAT) throw ImportFailed(txt(R.string.library_err_not_backup))
                oldRoot = head.getOrNull(1).orEmpty().trim()
                oldAi = head.getOrNull(2).orEmpty().trim()
                var unpacked = 0L
                var entries = 0
                fun charge(n: Int) {
                    unpacked += n
                    val allowed = UNPACKED_HEADROOM + UNPACKED_RATIO * read
                    if (unpacked > allowed) throw ImportFailed(txt(R.string.library_err_package_large, (allowed shr 20).toString()))
                }
                val body = object : InputStream() {
                    override fun read(): Int = zip.read().also { if (it >= 0) charge(1) }
                    override fun read(b: ByteArray, off: Int, len: Int): Int = zip.read(b, off, len).also { if (it > 0) charge(it) }
                }
                fun place(parts: List<String>, input: InputStream) {
                    if (parts.size == 1 && parts[0] == PaletteLibrary.FILE) {
                        PaletteLibrary.at(root).merge(readText(input))
                        return
                    }
                    if (parts.size == 1 && parts[0] == Folders.FILE) {
                        folders = readText(input)
                        return
                    }
                    fun known(id: String) = id.takeIf { ProjectId.matches(it) && it !in rejected }
                    val target = when {
                        parts.size == 2 && parts[0] == "projects" && parts[1].endsWith(".png") ->
                            known(parts[1].removeSuffix(".png"))?.takeIf { it !in skipped }?.let { File(projects, (renamed[it] ?: it) + ".png") }
                        parts.size == 4 && parts[0] == "projects" && parts[1] == "versions" && VersionFile.matches(parts[3]) ->
                            known(parts[2])?.let { File(projects, "versions/${renamed[it] ?: it}/${parts[3]}") }
                        parts.size >= 3 && parts[0] == "media" -> known(parts[1])?.let { File(root, "media/${renamed[it] ?: it}/" + parts.drop(2).joinToString("/")) }
                        parts.size >= 3 && parts[0] == "templates" -> known(parts[1])?.let { id ->
                            if (held.getOrPut(id) { File(root, "templates/$id/scene.xml").exists() }) File(staging, parts.drop(1).joinToString("/"))
                            else File(root, parts.joinToString("/"))
                        }
                        parts.size == 2 && parts[0] == "presets" && parts[1].endsWith(".xml") -> File(root, "presets/${parts[1]}")
                        parts.size == 3 && parts[0] == "fonts" && parts[1] == "imported" -> File(root, "fonts/imported/${parts[2]}")
                        parts.size == 2 && parts[0] == "ai" -> ai?.let { File(it, parts[1]) }
                        else -> null
                    } ?: return
                    when {
                        parts[0] == "media" -> parts[1]
                        parts[0] == "projects" && parts[1] == "versions" -> parts[2]
                        parts[0] == "projects" -> parts[1].removeSuffix(".png")
                        else -> null
                    }?.also { if (it !in scenes) early += it }?.takeIf { it in unsure }?.let {
                        val file = File.createTempFile("restore-", ".part", projects).also { f -> staged += f }
                        file.outputStream().use { out -> input.copyTo(out) }
                        parked += parts to file
                        return
                    }
                    val font = parts[0] == "fonts"
                    val preset = parts[0] == "presets"
                    if (target.exists() && !font && !preset) return
                    makeDirs(target.parentFile!!)
                    val text = target.extension == "xml" && when (parts[0]) { "media" -> false; "templates" -> parts.size == 3; else -> true }
                    if (text) {
                        val content = remap(readText(input))
                        var place = target
                        if (preset && target.exists()) {
                            if (target.parentFile!!.listFiles { f -> f.extension == "xml" }.orEmpty().any { f -> runCatching { sameScene(f.readText(), content) }.getOrDefault(false) }) return
                            place = generateSequence { File(target.parentFile, "${UUID.randomUUID()}.xml") }.first { !it.exists() }
                        }
                        created += place
                        texts += place
                        writeAtomically(place, content)
                    } else {
                        val checked = if (font) {
                            val bytes = input.readAtMost(MAX_FONT_BYTES + 1).takeIf { it.size <= MAX_FONT_BYTES } ?: return
                            try { checkedFont(bytes).first } catch (e: FontImportError) { return }
                        } else null
                        val part = File(target.parentFile, target.name + ".part")
                        try {
                            part.outputStream().use { if (checked != null) it.write(checked) else input.copyTo(it); it.fd.sync() }
                            var place = target
                            if (font && target.exists()) {
                                if (target.length() == part.length() && target.readBytes().contentEquals(part.readBytes())) {
                                    part.delete()
                                    return
                                }
                                place = generateSequence(1) { it + 1 }.map { File(target.parentFile, "${target.nameWithoutExtension}-$it.${target.extension}") }.first { !it.exists() }
                                fonts["imported?name=${target.name}"] = "imported?name=${place.name}"
                                fonts[FontName("imported", target.name).xml] = FontName("imported", place.name).xml
                            }
                            if (!part.renameTo(place)) throw java.io.IOException("Cannot restore ${place.name}")
                            created += place
                        } catch (t: Throwable) {
                            part.delete()
                            throw t
                        }
                    }
                }
                while (true) {
                    body.drain()
                    val entry = (try { zip.nextEntry } catch (e: IllegalArgumentException) { throw ImportFailed(txt(R.string.library_err_malformed_package, e.message.toString())) }) ?: break
                    if (++entries > MAX_ENTRIES) throw ImportFailed(txt(R.string.library_err_too_many_files, MAX_ENTRIES.toString()))
                    val parts = entry.name.replace('\\', '/').split('/')
                    if (entry.isDirectory || !parts.all(::safeSegment)) continue
                    if (onlyPresets && !isPresetEntry(parts.joinToString("/"))) continue
                    val isScene = parts.size == 2 && parts[0] == "projects" && parts[1].endsWith(".xml")
                    if (isScene) {
                        val id = parts[1].removeSuffix(".xml")
                        if (!scenes.add(id)) throw ImportFailed(txt(R.string.library_err_backup_changed))
                        val text = readText(body)
                        if (!ProjectId.matches(id) || runCatching { XmlNode.parse(text.removePrefix("\uFEFF"), XmlNode.PROJECT_NODES) }.getOrNull().let { it == null || Importer.checkScene(it) != null }) rejected += id
                        else {
                            val file = File.createTempFile("restore-", ".part", projects).also { staged += it }
                            file.writeText(text)
                            waiting += id to file
                            if (entry.time > 0) stamps[id] = entry.time
                        }
                        continue
                    }
                    if (waiting.isNotEmpty()) settle(final = false)
                    place(parts, body)
                }
                settle(final = true)
                if (fonts.isNotEmpty()) for (file in texts) {
                    val node = runCatching { Scene.parse(file.readText()).node }.getOrNull() ?: continue
                    val changed = node.mapFonts(fonts)
                    if (changed != node) writeAtomically(file, Scene(changed).toXml())
                }
                for ((parts, file) in parked) file.inputStream().use { place(parts, it) }
                for ((id, aside) in held) if (aside) {
                    val dir = File(staging, id)
                    val incoming = File(dir, "scene.xml")
                    if (!incoming.exists()) continue
                    val local = File(root, "templates/$id")
                    val files = dir.walkTopDown().filter { it.isFile && it != incoming }.toList()
                    if (runCatching { sameScene(File(local, "scene.xml").readText(), incoming.readText()) }.getOrDefault(false)) {
                        for (file in files) {
                            val target = File(local, file.relativeTo(dir).path)
                            if (target.exists()) continue
                            makeDirs(target.parentFile!!)
                            if (file.renameTo(target)) created += target
                        }
                        continue
                    }
                    val fresh = generateSequence(System.currentTimeMillis()) { it + 1 }.map { "t$it" }.first { !File(root, "templates/$it").exists() }
                    val place = File(root, "templates/$fresh")
                    var text = incoming.readText()
                    for (file in files) {
                        val rel = file.relativeTo(dir).invariantSeparatorsPath
                        text = text.replace("\"" + File(root, "templates/$id/$rel").toURI() + "\"", "\"" + File(place, rel).toURI() + "\"")
                    }
                    writeAtomically(incoming, text)
                    place.parentFile!!.mkdirs()
                    if (!dir.renameTo(place)) throw java.io.IOException("Cannot restore template $id")
                    place.walkTopDown().forEach { created += it }
                }
                publish()
                folders?.let { text -> store.folders.merge(text) { id -> (renamed[id] ?: id).takeIf(store::exists) } }
            }
        } catch (t: Throwable) {
            created.asReversed().forEach { it.delete() }
            throw when (t) {
                is OutOfMemoryError -> ImportFailed(txt(R.string.library_err_backup_project_large))
                is java.util.zip.ZipException, is java.io.EOFException -> ImportFailed(txt(R.string.library_err_backup_damaged))
                else -> t
            }
        } finally {
            staged.forEach { it.delete() }
            staging.deleteRecursively()
        }
        return Restored(added, renamed.size, skipped.size, rejected.size)
    }

    private fun readText(input: InputStream): String {
        val bytes = input.readAtMost(MAX_TEXT + 1)
        if (bytes.size > MAX_TEXT) throw ImportFailed(txt(R.string.library_err_backup_project_large))
        return bytes.toString(Charsets.UTF_8)
    }

    private fun rootUri(root: File) = root.toURI().toString().trimEnd('/') + "/"

    private fun fileUris(rootUri: String, tail: String) = Regex("file:(/(?://)?)" + Regex.escape(rootUri.removePrefix("file:").trimStart('/')) + tail)

    private fun sameForm(match: MatchResult, dir: File) = "file:" + match.groupValues[1] + rootUri(dir).removePrefix("file:").trimStart('/')

    private fun XmlNode.values(key: String): List<String> = listOfNotNull(this[key]) + children.flatMap { it.values(key) }

    private fun storedEntry(name: String, input: InputStream): ZipEntry {
        val crc = java.util.zip.CRC32()
        var size = 0L
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            crc.update(buffer, 0, n)
            size += n
        }
        if (input is java.io.FileInputStream) input.channel.position(0) else input.reset()
        return ZipEntry(name).apply { method = ZipEntry.STORED; this.size = size; compressedSize = size; this.crc = crc.value }
    }

    private fun XmlNode.mapLinks(change: (String) -> String): XmlNode =
        (this["link"]?.let { with("link", change(it)) } ?: this).let { it.copy(children = it.children.map { child -> child.mapLinks(change) }) }
}
