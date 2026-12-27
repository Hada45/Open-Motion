package app.absentmotion.model

@JvmInline
value class MediaDeclaration(val node: XmlNode) {
    val uri: String get() = node["uri"] ?: ""
    val filename: String get() = node["filename"] ?: ""
    val title: String get() = node["title"] ?: filename
    val type: String get() = node["type"] ?: ""
    val size: Long get() = node["size"]?.toLongOrNull() ?: -1
    val orientation: Int get() = node["orientation"]?.toIntOrNull() ?: 0
    val infoUpdated: Long get() = node["infoUpdated"]?.toLongOrNull() ?: 0
    val width: Int get() = node["width"]?.toIntOrNull() ?: 0
    val height: Int get() = node["height"]?.toIntOrNull() ?: 0
    val duration: Long get() = node["duration"]?.toLongOrNull() ?: -1
    val fps: Float? get() = node["fps"]?.finiteFloat()?.takeIf { it > 0 }
}

fun exifOrientation(tag: Int): Pair<Int, Boolean> = when (tag) {
    2 -> 0 to true
    3 -> 180 to false
    4 -> 180 to true
    5 -> 270 to true
    6 -> 90 to false
    7 -> 90 to true
    8 -> 270 to false
    else -> 0 to false
}

fun fpsText(fps: Float): String = String.format(java.util.Locale.US, "%.2f", fps)

enum class MediaFillMode(val xml: String) { Fill("fill"), Fit("fit"), Stretch("stretch") }

data class MediaFill(
    val uri: String,
    val video: Boolean = false,
    val mode: MediaFillMode = MediaFillMode.Fill,
    val inTime: Int = 0,
    val outTime: Int = Int.MAX_VALUE,
    val speed: Float = 1f,
)

private fun XmlNode.usesMediaFill(): Boolean = this["fillType"].let { it == null || it == "media" }

private val MarkNodes = setOf("media", "facepath", "stabpath")

fun XmlNode.mediaUris(): Set<String> = scan().uris

fun XmlNode.storedMediaUris(): Set<String> = mediaUris() + buildSet {
    fun walk(node: XmlNode) {
        if (node.name == "ai") listOf("original", "result").forEach { key -> node[key]?.let(::add) }
        node.children.forEach(::walk)
    }
    walk(this@storedMediaUris)
}

fun XmlNode.imageUris(): Set<String> = scan().images

internal fun Scene.previewImages(timeMs: Int): Set<String> = buildSet {
    for (track in layerTracks()) {
        if (track.timeAt(timeMs.toDouble(), true) != null) addAll(track.layer.node.imageUris())
    }
}

fun XmlNode.modelUris(): Set<String> = scan().models

fun XmlNode.modelKey(): String? = this["src"]?.let { src ->
    app.absentmotion.media.modelKey(src, this["pose"], children.mapNotNull { m -> if (m.name == "material") m["index"]?.let { i -> m["picture"]?.let { i to it } } else null }, this["look"])
}

internal class EngineSceneWalk(
    val fonts: List<String>,
    val images: Set<String>,
    val models: Set<String>,
    val media: List<MediaDeclaration>,
)

internal fun XmlNode.walkForEngine(): EngineSceneWalk {
    val found = scan()
    return EngineSceneWalk(found.fonts.toList(), found.images, found.models, children.filter { it.name == "media" }.map(::MediaDeclaration))
}

internal class MediaScan(val uris: Set<String>, val fonts: Set<String>, val images: Set<String>, val models: Set<String>)

private val NoScan = MediaScan(emptySet(), emptySet(), emptySet(), emptySet())

private fun XmlNode.scan(): MediaScan = scanCache ?: gatherScan().also { scanCache = it }

private fun XmlNode.gatherScan(): MediaScan {
    if (name in MarkNodes) return NoScan
    val uris = ArrayList<String>(2)
    val images = ArrayList<String>(1)
    if (usesMediaFill()) {
        this["fillImage"]?.let { uris += it; images += it }
        this["fillVideo"]?.let { uris += it }
    }
    if (name == "spriteFrame") this["uri"]?.let { uris += it; images += it }
    this["src"]?.let { uris += it }
    val inner = children.map { it.scan() }
    val found = MediaScan(
        union(uris, inner.map { it.uris }),
        union(if (name == "text") listOf(this["font"] ?: "") else emptyList(), inner.map { it.fonts }),
        union(images, inner.map { it.images }),
        union(if (name == "model") listOfNotNull(modelKey()) else emptyList(), inner.map { it.models }),
    )
    return if (found.uris.isEmpty() && found.fonts.isEmpty() && found.images.isEmpty() && found.models.isEmpty()) NoScan else found
}

private fun union(own: List<String>, inner: List<Set<String>>): Set<String> {
    val more = inner.filter { it.isNotEmpty() }
    if (own.isEmpty() && more.size <= 1) return more.firstOrNull() ?: emptySet()
    return LinkedHashSet(own).also { found -> more.forEach { found += it } }
}

fun XmlNode.mapMediaUris(change: (String) -> String): XmlNode {
    val keys = if (name in MarkNodes) listOf("uri") else listOf("fillImage", "fillVideo", "src") + when (name) { "spriteFrame" -> listOf("uri"); "ai" -> listOf("original", "result"); else -> emptyList() }
    val self = keys.fold(this) { node, key -> node[key]?.let { node.with(key, change(it)) } ?: node }
    return self.copy(children = children.map { it.mapMediaUris(change) })
}

fun Scene.mediaName(uri: String): String = (media(uri)?.filename?.takeIf { it.isNotEmpty() }
    ?: (runCatching { java.net.URI(uri).path }.getOrNull() ?: uri).substringAfterLast('/').takeIf { it.isNotEmpty() } ?: "media").substringAfterLast('/')

private fun XmlNode.withoutMarksOf(uri: String): XmlNode =
    copy(children = children.filterNot { it.name == "ai" && it["result"] == uri || (it.name == "facepath" || it.name == "stabpath") && it["uri"] == uri }.map { it.withoutMarksOf(uri) })

fun Scene.replaceMedia(old: String, with: MediaDeclaration, dropMarks: Boolean = false): Scene =
    Scene(node.copy(children = node.children.filterNot { it.name == "media" && it["uri"] == old })
        .let { if (dropMarks) it.withoutMarksOf(old) else it }
        .mapMediaUris { if (it == old) with.uri else it }
        .let { if (with.type.isEmpty()) it else it.withFillKind(with.uri, with.type.startsWith("video/"), (with.duration / 1000).takeIf { d -> d > 0 }?.coerceAtMost(Int.MAX_VALUE.toLong())) }).withMedia(with)

private fun XmlNode.withFillKind(uri: String, video: Boolean, endMs: Long?): XmlNode {
    val self = when {
        video && this["fillImage"] == uri -> with("fillImage", null).with("fillVideo", uri).with("inTime", null).with("outTime", endMs?.let { "$it" })
        !video && this["fillVideo"] == uri -> with("fillVideo", null).with("fillImage", uri).with("inTime", null).with("outTime", null)
        video && endMs != null && this["fillVideo"] == uri && (this["inTime"]?.toLongOrNull() ?: 0L) >= endMs -> with("inTime", null).with("loopIn", null).with("outTime", "$endMs")
        else -> this
    }
    return self.copy(children = self.children.map { it.withFillKind(uri, video, endMs) })
}
