package app.absentmotion.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import java.io.File
import platform.Foundation.NSBundle
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSThread
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

@kotlin.native.ObjCName("MainThread") object Main {
    val isMain: Boolean get() = NSThread.isMainThread
    fun post(block: () -> Unit) = dispatch_async(dispatch_get_main_queue()) { block() }
    fun later(ms: Long, block: () -> Unit) = platform.darwin.dispatch_after(platform.darwin.dispatch_time(platform.darwin.DISPATCH_TIME_NOW, ms * 1_000_000), dispatch_get_main_queue()) { block() }
}

object IosOs {
    val dataDir: File get() = File(NSHomeDirectory(), "Library/Application Support/AbsentMotion").also { it.mkdirs() }
    val documents: File get() = File(NSHomeDirectory(), "Documents").also { it.mkdirs() }
    val exports: File get() = File(documents, "Exports").also { it.mkdirs() }
    val cacheDir: File get() = File(NSHomeDirectory(), "Library/Caches/AbsentMotion").also { it.mkdirs() }
    @OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
    val filesDir: File by lazy {
        File(dataDir, "files").also { files ->
            files.mkdirs()
            exports
            for ((inside, shown) in listOf("projects" to "Projects", "media" to "Media")) {
                File(documents, shown).mkdirs()
                val link = File(files, inside).path
                if (platform.Foundation.NSFileManager.defaultManager.attributesOfItemAtPath(link, null) == null) platform.posix.symlink("../../../../Documents/$shown", link)
            }
        }
    }
    val bundle: File get() = File(NSBundle.mainBundle.resourcePath ?: ".")
    const val revealLabel = "Share"
    fun systemDark(): Boolean = platform.UIKit.UIScreen.mainScreen.traitCollection.userInterfaceStyle == platform.UIKit.UIUserInterfaceStyle.UIUserInterfaceStyleDark
}

object IosInfo {
    val version: String get() = app.absentmotion.BuildConfig.VERSION_NAME
    val stamp: Long get() = 0L
}

object IosGallery {
    private class Item(val id: String, val name: String, val video: Boolean, val durationMs: Long, val added: Long, val modified: Long, val albumId: String, val album: String, val mime: String)

    @Volatile private var byKey: Map<Long, Item> = emptyMap()
    private val fileLocks = java.util.concurrent.ConcurrentHashMap<Long, Any>()
    private val thumbLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()
    private var listed: Pair<Long, List<Item>>? = null

    private fun key(id: String): Long = id.fold(1125899906842597L) { h, c -> 31 * h + c.code } and Long.MAX_VALUE

    private fun items(): List<Item> {
        synchronized(this) { listed?.takeIf { System.currentTimeMillis() - it.first < 2000 }?.second ?: run { listed = null; null } }?.let { return it }
        val list = IosHost.native?.galleryList().orEmpty().mapNotNull { row ->
            val f = row.split('\t')
            if (f.size < 9) null else Item(f[0], f[1], f[2] == "1", f[3].toLongOrNull() ?: 0, f[4].toLongOrNull() ?: 0, f[5].toLongOrNull() ?: 0, f[6], f[7], f[8])
        }
        byKey = list.associateBy { key(it.id) }
        synchronized(this) { listed = System.currentTimeMillis() to list }
        return list
    }

    private fun item(uri: android.net.Uri): Item? {
        if (uri.scheme != "content" || uri.authority != "media") return null
        val k = uri.lastPathSegment?.toLongOrNull() ?: return null
        return byKey[k] ?: run { items(); byKey[k] }
    }

    fun forget() = synchronized(this) { listed = null }

    fun owns(uri: android.net.Uri): Boolean = uri.scheme == "content" && uri.authority == "media"

    fun query(uri: android.net.Uri, projection: Array<String>?, selection: String?, args: Array<String>?): android.database.Cursor? {
        val video = when (uri) {
            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI -> false
            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI -> true
            else -> return null
        }
        val columns = projection ?: arrayOf("_id", "_display_name", "mime_type")
        val wanted = selection?.split(" AND ")?.mapIndexed { i, part -> part.substringBefore('=').trim() to args?.getOrNull(i) }.orEmpty()
        val none = IosGalleryAccess.level() < IosGalleryAccess.Limited || wanted.any { (column, arg) -> column == "_size" && arg != "0" }
        val rows = (if (none) emptyList() else items()).filter { item -> item.video == video && wanted.all { (column, arg) -> value(item, column)?.toString() == arg } }
            .map { item -> Array(columns.size) { i -> value(item, columns[i]) } }
        return android.database.DeskCursor(columns, rows)
    }

    private fun value(item: Item, column: String): Any? = when (column) {
        "_id" -> key(item.id); "_display_name" -> item.name; "bucket_id" -> item.albumId; "bucket_display_name" -> item.album
        "date_added" -> item.added; "date_modified" -> item.modified; "mime_type" -> item.mime; "duration" -> item.durationMs
        "_size" -> 0L; else -> null
    }

    fun mime(uri: android.net.Uri): String? = item(uri)?.mime

    fun fileOf(uri: android.net.Uri): File? {
        val item = item(uri) ?: return null
        val k = key(item.id)
        val dir = File(IosOs.cacheDir, "gallery/$k-${item.modified}")
        dir.listFiles()?.firstOrNull { it.isFile && !it.name.startsWith(".") }?.let { return it }
        val lock = fileLocks.computeIfAbsent(k) { Any() }
        synchronized(lock) {
            dir.listFiles()?.firstOrNull { it.isFile && !it.name.startsWith(".") }?.let { return it }
            val staging = File(dir, ".tmp-${java.util.UUID.randomUUID()}").apply { mkdirs() }
            return try {
                val built = IosHost.native?.galleryFile(item.id, staging.path)?.let(::File)?.takeIf { it.isFile } ?: return null
                val dest = File(dir, built.name)
                if (built.renameTo(dest)) dest else built.takeIf { it.isFile }
            } finally {
                staging.deleteRecursively()
            }
        }
    }

    fun thumbnail(uri: android.net.Uri, side: Int): android.graphics.Bitmap? {
        val item = item(uri) ?: return null
        val name = "${key(item.id)}-${item.modified}-$side.jpg"
        val file = File(IosOs.cacheDir, "thumbs/$name")
        if (!file.isFile) {
            val lock = thumbLocks.computeIfAbsent(name) { Any() }
            synchronized(lock) {
                if (!file.isFile) {
                    file.parentFile?.mkdirs()
                    val tmp = File(file.parentFile, ".tmp-${java.util.UUID.randomUUID()}.jpg")
                    try {
                        if (IosHost.native?.galleryThumb(item.id, side, tmp.path) != true) return null
                        if (!tmp.renameTo(file) && !file.isFile) return null
                    } finally {
                        tmp.delete()
                    }
                }
            }
        }
        return android.graphics.BitmapFactory.decodeFile(file.path)
    }
}
