package app.absentmotion.library

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.mediaUris
import app.absentmotion.model.replaceMedia
import app.absentmotion.model.withLegacyExifOrientation
import app.absentmotion.media.exifTag
import app.absentmotion.media.mediaDeclaration

internal data class GalleryLink(val kind: String?, val column: String, val value: String)

internal data class GalleryRow(val uri: String, val name: String, val size: Long, val type: String)

object MediaRelink {
    private val videoExtensions = MediaFiles.videos.keys
    private val imageExtensions = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "svg")
    private val audioExtensions = MediaFiles.sounds.keys
    private val kinds = listOf("image", "video", "audio")
    private val galleryKinds = mapOf("images" to "image", "video" to "video", "audio" to "audio")
    private val pickers = setOf("picker", "picker_get_content")
    private val galleryLinks get() = !app.absentmotion.platform.PlatformFeatures.userFiles

    fun opens(context: Context, uri: String) =
        runCatching { context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { true } }.getOrNull() == true

    internal fun lookupName(media: MediaDeclaration): String =
        media.filename.ifEmpty { media.title }.substringAfterLast('/').substringAfterLast('\\')

    private fun kindOf(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
        in videoExtensions -> "video"
        in imageExtensions -> "image"
        in audioExtensions -> "audio"
        else -> null
    }

    internal fun lookupKind(media: MediaDeclaration): String? = when {
        media.type.startsWith("video") -> "video"
        media.type.startsWith("image") -> "image"
        media.type.startsWith("audio") -> "audio"
        else -> kindOf(lookupName(media))
    }

    internal fun canAutoFind(media: MediaDeclaration): Boolean =
        lookupName(media).isNotEmpty() && media.size > 0 && lookupKind(media) != null

    internal fun galleryLink(uri: String): GalleryLink? {
        val link = uri.removePrefix(MediaAccess.BLOCKED)
        if (link.startsWith("/")) return sharedPath(link)
        val parsed = runCatching { java.net.URI(link) }.getOrNull()
            ?: return if (link.startsWith("file:///", ignoreCase = true)) sharedPath(link.substring(7)) else null
        if (parsed.query != null || parsed.fragment != null) return null
        return when (parsed.scheme?.lowercase()) {
            "content" -> if (parsed.authority == "media") mediaId(parsed.path.orEmpty().split('/').filter { it.isNotEmpty() }) else null
            "file" -> if (parsed.authority.isNullOrEmpty()) parsed.path?.let(::sharedPath) else null
            else -> null
        }
    }

    private fun mediaId(parts: List<String>): GalleryLink? {
        val id = parts.lastOrNull()?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        val kind = when {
            parts.size == 4 && parts[0] != "internal" && parts[0] !in pickers && parts[2] == "media" -> galleryKinds[parts[1]] ?: return null
            parts.size == 3 && parts[0] != "internal" && parts[1] == "file" -> null
            parts.size == 5 && parts[0] in pickers && parts[2] == "com.android.providers.media.photopicker" && parts[3] == "media" -> null
            else -> return null
        }
        return GalleryLink(kind, MediaStore.MediaColumns._ID, id.toString())
    }

    private fun sharedPath(path: String): GalleryLink? {
        val given = path.split('/').filter { it.isNotEmpty() }
        if (given.any { it == "." || it == ".." }) return null
        val parts = when (given.firstOrNull()) {
            "sdcard" -> listOf("storage", "emulated", "0") + given.drop(1)
            "storage" -> given
            else -> return null
        }
        val inside = if (parts.getOrNull(1) == "emulated") parts.drop(3).takeIf { parts.getOrNull(2)?.toIntOrNull() != null } else parts.drop(2)
        if (inside.isNullOrEmpty() || inside.size >= 2 && inside[0].equals("Android", true) && inside[1].lowercase() in setOf("data", "obb")) return null
        return GalleryLink(kindOf(parts.last()), MediaStore.MediaColumns.DATA, parts.joinToString("/", prefix = "/"))
    }

    internal fun findKinds(media: MediaDeclaration): List<String> =
        galleryLink(media.uri)?.takeIf { galleryLinks }?.let { link -> listOfNotNull(link.kind ?: lookupKind(media)).ifEmpty { kinds } }
            ?: listOfNotNull(lookupKind(media)?.takeIf { canAutoFind(media) })

    internal fun fromGallery(media: MediaDeclaration, lookup: (String, GalleryLink) -> GalleryRow?): MediaDeclaration? {
        val link = galleryLink(media.uri) ?: return null
        val declared = lookupKind(media)
        if (link.kind != null && declared != null && link.kind != declared) return null
        val row = listOfNotNull(link.kind ?: declared).ifEmpty { kinds }.firstNotNullOfOrNull { lookup(it, link) } ?: return null
        if (media.size > 0 && row.size > 0 && media.size != row.size) return null
        return MediaDeclaration(media.node.with("uri", row.uri)
            .let { if (row.name.isEmpty()) it else it.with("filename", row.name) }
            .let { if (media.size > 0 || row.size <= 0) it else it.with("size", row.size.toString()) }
            .let { if (media.type.isNotEmpty() || row.type.isEmpty()) it else it.with("type", row.type) })
    }

    private fun collection(kind: String?) = when (kind) {
        "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        else -> null
    }

    private fun galleryRow(context: Context, kind: String, link: GalleryLink): GalleryRow? {
        val collection = collection(kind) ?: return null
        val direct = runCatching {
            context.contentResolver.query(
                collection, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.MIME_TYPE),
                "${link.column} = ?", arrayOf(link.value), null,
            )?.use { c ->
                if (c.moveToFirst()) GalleryRow(android.content.ContentUris.withAppendedId(collection, c.getLong(0)).toString(), c.getString(1).orEmpty(), c.getLong(2), c.getString(3).orEmpty()) else null
            }
        }.getOrNull()
        if (direct != null) return direct
        return runCatching { dataFallback(context, collection, kind, link) }.getOrNull()
    }

    private fun dataFallback(context: Context, collection: android.net.Uri, kind: String, link: GalleryLink): GalleryRow? {
        if (android.os.Build.VERSION.SDK_INT < 29 || link.column != MediaStore.MediaColumns.DATA) return null
        val name = link.value.substringAfterLast('/')
        if (name.isEmpty()) return null
        val rows = mutableListOf<StoreRow>()
        val types = mutableMapOf<Long, Pair<String, Long>>()
        context.contentResolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.RELATIVE_PATH),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(name), null,
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val sizeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val typeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val pathCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                rows += StoreRow(id, c.getString(pathCol).orEmpty())
                types[id] = (c.getString(typeCol).orEmpty()) to c.getLong(sizeCol)
            }
        } ?: return null
        val id = preferByPath(link.value, rows) ?: return null
        val (type, size) = types[id] ?: return null
        return GalleryRow(android.content.ContentUris.withAppendedId(collection, id).toString(), name, size, type)
    }

    fun find(context: Context, media: MediaDeclaration): String? {
        val name = lookupName(media)
        if (name.isEmpty() || media.size <= 0) return null
        val collection = collection(lookupKind(media)) ?: return null
        return runCatching {
            context.contentResolver.query(
                collection, arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.SIZE} = ?",
                arrayOf(name, media.size.toString()), null,
            )?.use { c -> pick(media, generateSequence { if (c.moveToNext()) c.getLong(0) else null }) }
                ?.let { android.content.ContentUris.withAppendedId(collection, it).toString() }
        }.getOrNull() ?: runCatching { disambiguated(context, collection, media, name) }.getOrNull()
    }

    internal data class StoreRow(val id: Long, val relativePath: String)

    internal fun preferByPath(given: String, rows: List<StoreRow>): Long? {
        val dirSeg = given.substringBeforeLast('/').split('/', '\\').filter { it.isNotEmpty() }.map { it.lowercase() }
        if (dirSeg.isEmpty() || rows.isEmpty()) return null
        val scored = rows.mapNotNull { r ->
            val relSeg = r.relativePath.trim('/', '\\').lowercase().split('/').filter { it.isNotEmpty() }
            if (relSeg.isEmpty() || dirSeg.size < relSeg.size) return@mapNotNull null
            val fits = dirSeg.subList(dirSeg.size - relSeg.size, dirSeg.size) == relSeg
            if (fits) r.id to relSeg.size else null
        }
        if (scored.isEmpty()) return null
        val best = scored.maxByOrNull { it.second }!!
        val winners = scored.filter { it.second == best.second }
        return winners.singleOrNull()?.first
    }

    private fun disambiguated(context: Context, collection: android.net.Uri, media: MediaDeclaration, name: String): String? {
        if (android.os.Build.VERSION.SDK_INT < 29) return null
        val rows = mutableListOf<StoreRow>()
        context.contentResolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.RELATIVE_PATH),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.SIZE} = ?",
            arrayOf(name, media.size.toString()), null,
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val pathCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
            while (c.moveToNext()) rows += StoreRow(c.getLong(idCol), c.getString(pathCol).orEmpty())
        } ?: return null
        val id = preferByPath(media.uri, rows) ?: return null
        return android.content.ContentUris.withAppendedId(collection, id).toString()
    }

    internal fun pick(media: MediaDeclaration, candidates: Sequence<Long>): Long? =
        if (lookupName(media).isEmpty() || media.size <= 0) null else candidates.take(2).toList().singleOrNull()

    private fun located(context: Context, media: MediaDeclaration): MediaDeclaration? = when {
        opens(context, media.uri) -> media
        else -> (if (galleryLinks) fromGallery(media) { kind, link -> galleryRow(context, kind, link) } else null)
            ?: find(context, media)?.let { MediaDeclaration(media.node.with("uri", it)) }
    }

    private fun candidates(scene: Scene): List<MediaDeclaration> {
        if (!galleryLinks) return scene.media
        val declared = scene.media.mapTo(HashSet()) { it.uri }
        return scene.media + scene.node.mediaUris().filter { it !in declared && galleryLink(it) != null }.map { MediaDeclaration(XmlNode("media", mapOf("uri" to it))) }
    }

    fun relinked(context: Context, scene: Scene): List<Pair<String, MediaDeclaration>> = candidates(scene).mapNotNull { m ->
        located(context, m)?.takeIf { it.uri != m.uri }?.let { m.uri to MediaDeclaration(it.node.with("missing", null)) }
    }

    private fun measured(context: Context, media: MediaDeclaration): MediaDeclaration {
        val kind = lookupKind(media)
        if (media.width > 0 && media.height > 0 || kind != "image" && kind != "video") return media
        val probe = kotlinx.coroutines.runBlocking { mediaDeclaration(context, Uri.parse(media.uri), "$kind/*") } ?: return media
        return MediaDeclaration(listOf("width", "height", "duration", "fps").fold(media.node) { node, key -> probe.node[key]?.let { node.with(key, it) } ?: node })
    }

    fun relink(context: Context, scene: Scene): Scene = candidates(scene).fold(scene) { s, m ->
        val found = located(context, m)?.let { measured(context, it) }
        if (found == null) s else {
            val uri = found.uri
            val linked = when {
                found.uri != m.uri || s.isMissing(uri) -> s.replaceMedia(m.uri, MediaDeclaration(found.node.with("missing", null)))
                found == m -> s
                else -> Scene(s.node.copy(children = s.node.children.map { if (it.name == "media" && it["uri"] == uri) found.node else it }))
            }
            if ((found.type.startsWith("image/") || lookupKind(found) == "image") && m.orientation == 0) linked.withLegacyExifOrientation(uri, exifTag(context.contentResolver, Uri.parse(uri))) else linked
        }
    }
}
