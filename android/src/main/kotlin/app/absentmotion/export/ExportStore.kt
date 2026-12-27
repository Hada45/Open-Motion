package app.absentmotion.export

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.storage.StorageManager
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import app.absentmotion.R
import app.absentmotion.i18n.txt
import java.io.File
import java.io.IOException
import java.io.OutputStream

internal class PendingExports(private val file: File, private val mine: MutableSet<String> = ThisProcess) {
    fun add(entry: String): Boolean = synchronized(Lock) {
        try {
            file.parentFile?.mkdirs()
            file.appendText(entry + "\n")
            mine += entry
            true
        } catch (e: IOException) {
            false
        }
    }

    fun remove(entry: String): Boolean = synchronized(Lock) {
        mine -= entry
        try {
            val left = read().filter { it != entry }
            if (left.isEmpty()) file.delete() else replace(left)
            true
        } catch (e: IOException) {
            false
        }
    }

    fun abandoned(): List<String> = synchronized(Lock) { (try { read() } catch (e: IOException) { emptyList() }).filter { it !in mine }.distinct() }

    private fun read() = if (file.exists()) file.readLines().filter { it.isNotBlank() } else emptyList()

    private fun replace(entries: List<String>) {
        val next = File(file.path + ".new")
        next.writeText(entries.joinToString("\n", postfix = "\n"))
        if (!next.renameTo(file)) {
            next.delete()
            throw IOException("cannot replace " + file.name)
        }
    }

    private companion object {
        val Lock = Any()
        val ThisProcess = HashSet<String>()
    }
}

class MediaStoreExport(context: Context) : ExportStore {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val scoped = Build.VERSION.SDK_INT >= 29
    private val pending = PendingExports(File(app.noBackupFilesDir, "export-pending.txt"))

    fun discardAbandoned() {
        if (!swept.compareAndSet(false, true)) return
        for (entry in pending.abandoned()) if (runCatching { abandon(entry) }.getOrDefault(false)) pending.remove(entry)
    }

    private fun abandon(entry: String): Boolean {
        if (entry.startsWith("/")) return File(entry).let { !it.exists() || it.delete() }
        val uri = Uri.parse(entry)
        if (DocumentsContract.isDocumentUri(app, uri)) {
            val shown = runCatching { resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
            return shown?.endsWith(PartName) != true || DocumentsContract.deleteDocument(resolver, uri)
        }
        return when (pendingState(uri) ?: return false) {
            -1, 0 -> true
            else -> { resolver.delete(uri, null, null); true }
        }
    }

    private fun pendingState(uri: Uri): Int? {
        val columns = arrayOf(MediaStore.MediaColumns.IS_PENDING)
        val cursor = when {
            Build.VERSION.SDK_INT >= 30 -> resolver.query(uri, columns, Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE) }, null)
            Build.VERSION.SDK_INT >= 29 -> @Suppress("DEPRECATION") resolver.query(MediaStore.setIncludePending(uri), columns, null, null, null)
            else -> return -1
        }
        return cursor?.use { if (it.moveToFirst()) it.getInt(0) else -1 }
    }

    private fun discard(uri: Uri) {
        resolver.delete(uri, null, null)
        pending.remove(uri.toString())
    }

    private fun collection(mime: String): Pair<Uri, String> {
        val volume = if (scoped) MediaStore.VOLUME_EXTERNAL_PRIMARY else "external"
        return when {
            mime.startsWith("video/") -> MediaStore.Video.Media.getContentUri(volume) to Environment.DIRECTORY_MOVIES
            mime.startsWith("image/") -> MediaStore.Images.Media.getContentUri(volume) to Environment.DIRECTORY_PICTURES
            mime.startsWith("audio/") -> MediaStore.Audio.Media.getContentUri(volume) to Environment.DIRECTORY_MUSIC
            else -> MediaStore.Files.getContentUri(volume) to Environment.DIRECTORY_DOCUMENTS
        }
    }

    private fun folderPath(root: String, folder: String?) = "$root/$AppFolder" + (folder?.let { "/$it" } ?: "")

    private fun done(uri: Uri, name: String) {
        fun publish(shown: String?) = resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
            if (shown != null) put(MediaStore.MediaColumns.DISPLAY_NAME, shown)
        }, null, null)
        val published = try { publish(null) } catch (_: RuntimeException) { publish(stampedName(name, System.currentTimeMillis())) }
        if (published <= 0) throw ExportError(txt(R.string.export_error_write, name))
        pending.remove(uri.toString())
    }

    override fun open(folder: String?, name: String, mime: String): OpenExport = if (scoped) openScoped(folder, name, mime) else openLegacy(folder, name, mime)

    private fun openScoped(folder: String?, name: String, mime: String): OpenExport {
        val (collection, root) = collection(mime)
        fun insert(shown: String) = resolver.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, shown)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folderPath(root, folder))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        })
        val uri = try { insert(name) } catch (_: RuntimeException) { insert(stampedName(name, System.currentTimeMillis())) }
            ?: throw ExportError(txt(R.string.export_error_create, name, root))
        if (!pending.add(uri.toString())) {
            runCatching { resolver.delete(uri, null, null) }
            throw ExportError(txt(R.string.export_error_create, name, root))
        }
        val file = try { resolver.openFileDescriptor(uri, "rw") ?: throw ExportError(txt(R.string.export_error_write, name)) }
            catch (t: Throwable) { runCatching { discard(uri) }; throw t }
        return OpenExport(file.fileDescriptor, file::close, { done(uri, name); uri }, { discard(uri) })
    }

    private fun openLegacy(folder: String?, name: String, mime: String): OpenExport {
        val (collection, root) = collection(mime)
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStorageDirectory(), folderPath(root, folder))
        dir.mkdirs()
        val part = File(dir, ".${System.nanoTime()}.part")
        if (!pending.add(part.path)) throw ExportError(txt(R.string.export_error_create, name, root))
        val access = try { java.io.RandomAccessFile(part, "rw") } catch (t: Throwable) {
            pending.remove(part.path)
            throw ExportError(txt(R.string.export_error_create, name, root), t)
        }
        return OpenExport(access.fd, access::close, { publishLegacy(part, dir, name, mime, collection, root) }, { if (part.delete() || !part.exists()) pending.remove(part.path) })
    }

    private fun publishLegacy(part: File, dir: File, name: String, mime: String, collection: Uri, root: String): Uri {
        val target = freeFile(dir, name)
        @Suppress("DEPRECATION")
        runCatching { resolver.delete(collection, "${MediaStore.MediaColumns.DATA}=?", arrayOf(target.path)) }
        if (!part.renameTo(target)) throw ExportError(txt(R.string.export_error_write, name))
        pending.remove(part.path)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, target.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            @Suppress("DEPRECATION")
            put(MediaStore.MediaColumns.DATA, target.path)
        }
        val uri = runCatching { resolver.insert(collection, values) }.getOrNull()
            ?: run { target.delete(); throw ExportError(txt(R.string.export_error_create, target.name, root)) }
        MediaScannerConnection.scanFile(app, arrayOf(target.path), arrayOf(mime), null)
        return uri
    }

    override fun save(folder: String?, name: String, mime: String, write: (OutputStream) -> Unit): Uri {
        val file = open(folder, name, mime)
        return try {
            fdStream(file.fd).use(write)
            file.publish()
        } catch (t: Throwable) {
            file.discard()
            throw t
        }
    }

    override fun delete(uri: Uri) { discard(uri) }

    @Suppress("DEPRECATION")
    override fun storage(mime: String): ExportSpace =
        exportSpaceAt(Environment.getExternalStorageDirectory(), folderPath(collection(mime).second, null))

    @Suppress("DEPRECATION")
    override fun sequenceFolder(name: String, mime: String): String =
        freeFolder(File(Environment.getExternalStorageDirectory(), folderPath(collection(mime).second, null)), name)

    private companion object {
        val swept = java.util.concurrent.atomic.AtomicBoolean(false)
    }
}

private const val PartName = ".part"

internal fun stampedName(name: String, stamp: Long): String {
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    return "${name.substring(0, dot)} $stamp${name.substring(dot)}"
}

internal fun freeFile(dir: File, name: String): File {
    dir.mkdirs()
    val base = name.substringBeforeLast('.')
    val extension = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
    return generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) name else "$base ($it)$extension") }.first { !it.exists() }
}

class FolderExport(private val dir: File) : ExportStore {
    override fun storage(mime: String): ExportSpace = exportSpaceAt(dir)

    override fun open(folder: String?, name: String, mime: String): OpenExport {
        val file = File(if (folder == null) dir else File(dir, folder), name)
        file.parentFile!!.mkdirs()
        val part = File.createTempFile(".export-", PartName, file.parentFile)
        val access = try {
            java.io.RandomAccessFile(part, "rw")
        } catch (t: Throwable) {
            part.delete()
            throw t
        }
        return OpenExport(access.fd, access::close, {
            if (!part.renameTo(file)) {
                part.delete()
                throw ExportError(txt(R.string.export_error_write, name))
            }
            Uri.fromFile(file)
        }, { part.delete() })
    }

    override fun save(folder: String?, name: String, mime: String, write: (OutputStream) -> Unit): Uri {
        val file = open(folder, name, mime)
        return try {
            fdStream(file.fd).use(write)
            file.publish()
        } catch (t: Throwable) {
            file.discard()
            throw t
        }
    }

    override fun delete(uri: Uri) { uri.path?.let { File(it).delete() } }

    override fun sequenceFolder(name: String, mime: String): String = freeFolder(dir, name)
}

fun freeSpace(): Long = ExportDebug.fakeFreeBytes.takeIf { it >= 0 } ?: StatFs(Environment.getExternalStorageDirectory().path).availableBytes

fun ensureStorage() {
    if (freeSpace() < MinFreeBytes) throw StorageFullException()
}

internal fun needsSeek(mime: String) = mime !in setOf("application/octet-stream", "audio/mpeg", "image/gif")

internal fun fdStream(fd: java.io.FileDescriptor): OutputStream = object : java.io.FilterOutputStream(java.io.FileOutputStream(fd)) {
    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
    override fun close() = flush()
}

class TreeExport(context: Context, private val tree: Uri) : ExportStore {
    private val appContext = context.applicationContext
    private val resolver = context.contentResolver
    private val pending = PendingExports(File(appContext.noBackupFilesDir, "export-pending.txt"))

    private fun parent(): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private inline fun <T> documentOrNull(action: () -> T?): T? = try {
        action()
    } catch (e: Exception) {
        if (isStorageFailure(e)) throw e
        null
    }

    private fun create(name: String, mime: String, under: Uri = parent()): Uri? =
        documentOrNull { DocumentsContract.createDocument(resolver, under, mime, name) }

    private val folders = HashMap<String, Uri>()

    private fun folder(name: String?): Uri = if (name == null) parent() else synchronized(folders) {
        folders.getOrPut(name) { create(name, DocumentsContract.Document.MIME_TYPE_DIR) ?: throw ExportError(txt(R.string.export_error_create, name, location(""))) }
    }

    private fun seekable(file: android.os.ParcelFileDescriptor): Boolean {
        if (runCatching { android.system.Os.lseek(file.fileDescriptor, 0, android.system.OsConstants.SEEK_CUR) }.isSuccess) return true
        file.close()
        return false
    }

    private fun renames(document: Uri): Boolean = runCatching {
        resolver.query(document, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { it.moveToFirst() && it.getInt(0) and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0 }
    }.getOrNull() == true

    override fun open(folder: String?, name: String, mime: String): OpenExport = open(folder(folder), name, mime, seeks = needsSeek(mime))

    private fun open(dir: Uri, name: String, mime: String, seeks: Boolean): OpenExport {
        val stagePart = mime == "application/octet-stream" || tree.authority == "com.android.externalstorage.documents"
        val part = if (!stagePart) null else create(name + PartName, "application/octet-stream", dir)?.let { made ->
            if (renames(made) && pending.add(made.toString())) made else { runCatching { DocumentsContract.deleteDocument(resolver, made) }; null }
        }
        val document = part ?: create(name, mime, dir) ?: throw ExportError(txt(R.string.export_error_create, name, location("")))
        fun discard() {
            DocumentsContract.deleteDocument(resolver, document)
            if (part != null) pending.remove(part.toString())
        }
        val file = try {
            documentOrNull { resolver.openFileDescriptor(document, "rw") }
                ?: documentOrNull { resolver.openFileDescriptor(document, "w") }?.takeIf { !seeks || seekable(it) }
                ?: throw ExportError(txt(R.string.export_error_create, name, location("")))
        } catch (e: Exception) {
            runCatching { discard() }
            throw e
        }
        return OpenExport(file.fileDescriptor, file::close, {
            if (part == null) document else {
                val renamed = documentOrNull { DocumentsContract.renameDocument(resolver, part, name) }
                    ?: throw ExportError(txt(R.string.export_error_create, name, location("")))
                pending.remove(part.toString())
                renamed
            }
        }, ::discard)
    }

    override fun save(folder: String?, name: String, mime: String, write: (OutputStream) -> Unit): Uri {
        val file = open(folder(folder), name, mime, seeks = false)
        return try {
            fdStream(file.fd).use(write)
            file.publish()
        } catch (t: Throwable) {
            file.discard()
            throw t
        }
    }

    private val folderLabel by lazy { app.absentmotion.platform.folderLabel(appContext, tree.toString()) }

    override fun location(where: String): String = folderLabel

    @Suppress("DEPRECATION")
    override fun storage(mime: String): ExportSpace {
        val label = location("")
        val volumeId = if (tree.authority == "com.android.externalstorage.documents") runCatching {
            DocumentsContract.getTreeDocumentId(tree).substringBefore(':')
        }.getOrNull() else null
        val dir = when (volumeId?.lowercase()) {
            null -> null
            "primary" -> Environment.getExternalStorageDirectory()
            else -> runCatching {
                val manager = appContext.getSystemService(StorageManager::class.java)
                val volume = manager.storageVolumes.firstOrNull { it.uuid.equals(volumeId, ignoreCase = true) }
                val mounted = volume?.takeIf { it.state == Environment.MEDIA_MOUNTED }
                if (Build.VERSION.SDK_INT >= 30) mounted?.directory else mounted?.let {
                    appContext.getExternalFilesDirs(null).filterNotNull().firstOrNull { path -> manager.getStorageVolume(path)?.uuid.equals(volumeId, ignoreCase = true) }
                }
            }.getOrNull()
        }
        return dir?.takeIf { it.isDirectory }?.let { exportSpaceAt(it, label) } ?: ExportSpace(label, null)
    }

    override fun delete(uri: Uri) { runCatching { DocumentsContract.deleteDocument(resolver, uri) } }

    override fun sequenceFolder(name: String, mime: String): String {
        synchronized(folders) { folders.remove(name) }
        return name
    }
}
