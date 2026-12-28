package app.absentmotion.media

import app.absentmotion.model.Layer
import app.absentmotion.model.LayerTrack
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.imageUris
import kotlin.math.abs

internal const val FAR_PICTURE_SIDE = 256
private const val STEP_MS = 500

internal class PictureSpan(val from: Double, val until: Double) {
    fun away(ms: Int): Double = if (ms < from) from - ms else if (ms > until) (ms - until) * 2 else 0.0
}

internal fun Scene.pictureSpans(): Map<String, List<PictureSpan>> {
    val found = HashMap<String, MutableList<PictureSpan>>()
    fun walk(scene: Scene, parents: List<Pair<Layer, Int>>) {
        for (layer in scene.layers) {
            val nested = layer.nested
            val own = if (nested == null) layer.node else layer.node.copy(children = layer.node.children.filter { it.name != "scene" })
            val images = own.imageUris()
            if (images.isNotEmpty()) {
                val track = LayerTrack(layer, scene, parents)
                val shown = if (layer.hidden || parents.any { it.first.hidden }) null else track.linearAudioWindow()
                val span = shown?.let { PictureSpan(it.first, it.second) } ?: PictureSpan(track.startMs.toDouble(), track.endMs.toDouble())
                for (uri in images) found.getOrPut(uri) { ArrayList(1) } += span
            }
            if (nested != null) walk(nested, parents + (layer to scene.fps))
        }
    }
    walk(this, emptyList())
    return found
}

internal class PictureRoom(val scene: XmlNode, val at: Int, private val spans: Map<String, List<PictureSpan>>, val sharp: Set<String>, val roomy: Boolean) {
    private fun near(ms: Int): Boolean = spans.all { (uri, list) -> uri in sharp || list.none { it.away(ms) <= 0 } }
    fun fits(scene: XmlNode, ms: Int): Boolean = scene === this.scene && (roomy || near(ms))
    fun follows(scene: XmlNode, ms: Int): Boolean = scene === this.scene && (roomy || abs(ms - at) < STEP_MS && near(ms))
}

internal fun pictureRoom(scene: Scene, images: Set<String>, at: Int, keep: Int?, budget: Long, bytes: (String) -> Long): PictureRoom {
    val spans = scene.pictureSpans()
    val roomy = budget <= 0 || images.sumOf(bytes) <= budget
    if (roomy) return PictureRoom(scene.node, at, spans, images, true)
    fun away(uri: String): Double = spans[uri]?.minOf { span -> minOf(span.away(at), keep?.let(span::away) ?: Double.MAX_VALUE) } ?: 0.0
    var left = budget
    val sharp = LinkedHashSet<String>()
    for ((uri, far) in images.map { it to away(it) }.sortedBy { it.second }) {
        val cost = bytes(uri)
        if (far > 0 && cost > left) break
        sharp += uri
        left -= cost
    }
    return PictureRoom(scene.node, at, spans, sharp, false)
}

internal fun pictureBytes(width: Int, height: Int, limit: Int): Long {
    val side = maxOf(width, height)
    if (side <= 0) return 4L * limit * limit
    val scale = minOf(1.0, limit.toDouble() / side)
    return (width * scale * height * scale * 16 / 3).toLong()
}

internal fun pictureBudget(totalBytes: Long, availableBytes: Long, held: Long): Long =
    if (totalBytes <= 0) 0 else minOf(totalBytes / if (totalBytes < 5L shl 30) 16 else 10, (availableBytes + held) * 35 / 100).coerceIn(96L shl 20, 1L shl 30)
