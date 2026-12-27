package app.absentmotion.desk

import android.database.Cursor
import android.database.DeskCursor
import android.net.Uri
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import android.content.mime

object DeskGallery {
    private val images = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "svg", "tif", "tiff")
    private val videos = app.absentmotion.library.MediaFiles.galleryVideos
    private val ids = ConcurrentHashMap<Long, File>()
    private val durationFile get() = File(android.content.Desk.context.cacheDir, "device-media.json")
    private val durations: ConcurrentHashMap<String, Long> by lazy {
        ConcurrentHashMap<String, Long>().also { map -> runCatching { org.json.JSONObject(durationFile.readText()).let { json -> json.keys().forEach { map[it] = json.optLong(it) } } } }
    }

    private fun scan(video: Boolean): List<File> = DeskLibrary.files(if (video) videos else images)

    private val byPath = ConcurrentHashMap<String, Long>()

    fun idOf(file: File): Long = byPath.computeIfAbsent(file.absolutePath) { path ->
        var id = path.hashCode().toLong() and 0x7fffffffL
        while (ids.putIfAbsent(id, file) != null) id = (id + 1) and 0x7fffffffL
        id
    }

    fun fileOf(id: Long): File? = ids[id]

    private fun stamp(file: File) = "${file.path}:${file.length()}:${file.lastModified()}"

    private fun duration(file: File): Long = durations.getOrPut(stamp(file)) { DeskMedia.probe(file)["duration"]?.toLongOrNull() ?: 0L }

    private fun saveDurations() = runCatching {
        val json = org.json.JSONObject()
        durations.forEach { (key, ms) -> if (stamp(File(key.substringBeforeLast(':').substringBeforeLast(':'))) == key) json.put(key, ms) }
        durationFile.parentFile?.mkdirs()
        durationFile.writeText(json.toString())
    }

    fun query(uri: Uri, projection: Array<String>?, selection: String? = null, args: Array<String>? = null): Cursor? {
        val text = uri.toString()
        val video = text.startsWith("content://media/external/video")
        if (!video && !text.startsWith("content://media/external/images")) return null
        val columns = projection ?: arrayOf("_id", "_display_name", "bucket_id", "bucket_display_name", "date_added", "date_modified", "mime_type")
        val byNameAndSize = selection != null && args?.size == 2 && "_display_name" in selection && "_size" in selection
        val byId = selection != null && args?.size == 1 && selection.replace(" ", "") == "_id=?"
        val files = when {
            selection.isNullOrBlank() -> scan(video)
            byNameAndSize -> scan(video).filter { it.name == args!![0] && it.length().toString() == args[1] }
            byId -> scan(video).filter { idOf(it).toString() == args!![0] }
            else -> emptyList()
        }.map { it to it.lastModified() }.sortedByDescending { it.second }.map { it.first }
        if (video && "duration" in columns) {
            val known = durations.size
            files.parallelStream().forEach { duration(it) }
            if (durations.size != known) saveDurations()
        }
        val rows = files.map { f ->
            Array<Any?>(columns.size) { i ->
                when (columns[i]) {
                    "_id" -> idOf(f)
                    "_display_name" -> f.name
                    "bucket_id" -> f.parentFile.absolutePath.hashCode().toString()
                    "bucket_display_name" -> f.parentFile?.name.orEmpty()
                    "date_added", "date_modified" -> f.lastModified() / 1000
                    "mime_type" -> android.content.Desk.mime(f.name)
                    "duration" -> if (video) duration(f) else 0L
                    "_size" -> f.length()
                    "_data" -> f.absolutePath
                    else -> null
                }
            }
        }
        return DeskCursor(columns, rows)
    }
}
