package app.absentmotion.model

import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

const val NATIVE_AMVER = "1002592"
const val LINK_EDITED = "linkEdited"

@JvmInline
value class Scene(val node: XmlNode) {
    val title: String get() = node["title"] ?: ""
    val fromAlight: Boolean get() = node["am"]?.startsWith("com.alightcreative") == true || node["alightImport"] == "true" || node["amver"].let { it != null && it != NATIVE_AMVER }
    val width: Int get() = node["width"]?.toIntOrNull() ?: 1080
    val height: Int get() = node["height"]?.toIntOrNull() ?: 1080
    val fps: Int get() = node["fps"]?.toIntOrNull()?.takeIf { it > 0 } ?: 30
    val bgColor: Int get() = parseColor(node["bgcolor"]) ?: 0
    val totalTime: Int get() = node["totalTime"]?.toIntOrNull() ?: 0
    val depthOrder: Boolean get() = node["depthOrder"] == "true"
    val pieceOrder: Boolean get() = node["depthSort"] == "piece"

    val isElement: Boolean get() = node["type"] == "element"

    val precompose: String get() = node["precompose"] ?: "dynamicResolution"

    val retime: String get() = node["retime"] ?: "off"

    val retimeIn: Int get() = node["retimeIn"]?.toIntOrNull() ?: 0
    val retimeOut: Int get() = node["retimeOut"]?.toIntOrNull() ?: 0

    val layers: List<Layer> get() = node.layerList()

    val media: List<MediaDeclaration>
        get() {
            val cache = node.sceneCache()
            return cache.media ?: node.children.mapNotNull { if (it.name == "media") MediaDeclaration(it) else null }.also { cache.media = it }
        }

    fun media(uri: String): MediaDeclaration? = media.firstOrNull { it.uri == uri }
    fun isMissing(uri: String): Boolean = media(uri)?.node?.get("missing") == "true"

    val bookmarks: List<Int> get() = node.children.filter { it.name == "bookmark" }.mapNotNull { it["t"]?.toIntOrNull() }.sorted()

    class Mark(val t: Int, val name: String, val colour: String?)

    val bookmarkMarks: List<Mark>
        get() = node.children.filter { it.name == "bookmark" }.mapNotNull { n -> n["t"]?.toIntOrNull()?.let { Mark(it, n["name"].orEmpty(), n["color"]) } }.sortedBy { it.t }

    fun withBookmarkDetails(t: Int, name: String?, colour: String?): Scene {
        val children = node.children.map { if (it.name == "bookmark" && it["t"]?.toIntOrNull() == t) it.with("name", name?.take(40)?.ifBlank { null }).with("color", colour?.takeIf { c -> parseColor(c) != null }) else it }
        return Scene(node.copy(children = children))
    }

    fun withBookmarkRemoved(t: Int): Scene = Scene(node.copy(children = node.children.filterNot { it.name == "bookmark" && it["t"]?.toIntOrNull() == t }))

    fun withBookmarkToggled(frame: Int): Scene {
        val here = { n: XmlNode -> n.name == "bookmark" && n["t"]?.toIntOrNull()?.let { frameAt(it) == frame } == true }
        return if (node.children.any(here)) Scene(node.copy(children = node.children.filterNot(here)))
        else withBookmarks(listOf(frameStart(frame)))
    }

    fun withoutBookmarks(): Scene = if (node.children.none { it.name == "bookmark" }) this else Scene(node.copy(children = node.children.filter { it.name != "bookmark" }))

    fun withBookmarks(times: List<Int>, beat: Boolean = false): Scene {
        val have = bookmarks.toHashSet()
        val added = times.distinct().filter { it !in have }.sorted().map { XmlNode("bookmark", if (beat) mapOf("t" to "$it", "beat" to "1") else mapOf("t" to "$it")) }
        if (added.isEmpty()) return this
        val kept = node.children.filter { it.name != "bookmark" }
        val all = (node.children.filter { it.name == "bookmark" } + added).sortedBy { it["t"]?.toIntOrNull() ?: 0 }
        val index = kept.indexOfFirst { it.name in LAYER_TAGS }.let { if (it < 0) kept.size else it }
        return Scene(node.copy(children = kept.take(index) + all + kept.drop(index)))
    }

    fun withMedia(media: MediaDeclaration): Scene {
        if (this.media(media.uri) != null) return this
        val index = node.children.indexOfFirst { it.name == "bookmark" || it.name in LAYER_TAGS }.let { if (it < 0) node.children.size else it }
        return Scene(node.copy(children = node.children.toMutableList().also { it.add(index, media.node) }))
    }

    fun layer(id: Long): Layer? = node.layerNode(id)?.let { Layer(it) }

    fun layerAt(id: Long, timeMs: Int, drawn: Boolean = false): Layer? = layer(id)?.at(timeMs, fps, drawn)

    fun frameStart(frame: Int): Int = (frame * 1000L / fps).toInt()
    fun frameAt(timeMs: Int): Int = frameOfMs(timeMs.toLong(), fps).toInt()
    fun frameTime(frame: Int): Int = ((2 * frame + 1) * 500L / fps).toInt()
    fun frameEnd(frame: Int): Int = frameStart(frame + 1) - 1
    fun endTimeFor(frame: Int, durationMs: Int): Int = frameEnd(frameAt(frameStart(frame) + durationMs.coerceAtLeast(1) - 1))
    private val alightFrames: Boolean get() = node["alightImport"] == "true"
    fun firstShownFrame(start: Int): Int =
        if (alightFrames) firstFrameFrom(if (start - 1 in shownEnds) start - 1 else start)
        else frameAt(start).let { if (frameTime(it) < start) it + 1 else it }
    fun lastShownFrame(end: Int): Int =
        if (alightFrames) firstFrameFrom(end) - 1
        else frameAt(end).let { if (frameTime(it) > end) it - 1 else it }
    private fun firstFrameFrom(ms: Int): Int = -Math.floorDiv(-ms.toLong() * fps, 1000L).toInt()
    private val shownEnds: Set<Int>
        get() {
            val cache = node.sceneCache()
            return cache.ends ?: layers.mapNotNullTo(HashSet()) { if (it.hidden) null else it.endTime }.also { cache.ends = it }
        }
    fun showsAnyFrame(start: Int, end: Int): Boolean = firstShownFrame(start) <= lastShownFrame(end)
    val lastFrame: Int get() = frameAt(totalTime)

    fun thumbnailTime(at: Int): Int {
        val pictures = layers.filter { it.kind != "audio" && !it.hidden }
        val frame = frameAt(at)
        return if (pictures.isEmpty() || pictures.any { frame in firstShownFrame(it.startTime)..lastShownFrame(it.endTime) }) at
        else pictures.minBy { minOf(abs(it.startTime - at), abs(it.endTime - at)) }.let { frameTime((firstShownFrame(it.startTime) + lastShownFrame(it.endTime)) / 2) }
    }

    fun drawnFrames(start: Int, end: Int): Int = (frameAt(end) - frameAt(start - 1)).coerceAtLeast(0)

    fun movedClip(layer: Layer, start: Int, keepEnd: Boolean = false): Layer {
        val moved = layer.movedTo(start)
        val count = drawnFrames(layer.startTime, layer.endTime)
        if (count == 0 || minOf(start, layer.startTime) < 0 || drawnFrames(moved.startTime, moved.endTime) == count) return moved
        val from = if (keepEnd) frameStart(frameAt(moved.endTime) - count + 1) else start
        val to = if (keepEnd) moved.endTime else frameStart(frameAt(start - 1) + 1 + count) - 1
        return if (from < 0) moved else moved.copy(node = moved.node.with("startTime", "$from").with("endTime", "$to"))
    }

    fun withTitle(title: String) = Scene(node.with("title", title))
    fun withDepthOrder(on: Boolean) = Scene(node.with("depthOrder", on.toString()))
    fun withPieceOrder(on: Boolean) = Scene(node.with("depthSort", if (on) "piece" else null))
    fun mixing(layer: Layer): Boolean = depthOrder && pieceOrder && layer.mixesPieces
    fun withMixing(id: Long, on: Boolean): Scene =
        (if (on) withDepthOrder(true).withPieceOrder(true) else this).update(id) { it.withMixPieces(on) }

    fun withSettings(width: Int, height: Int, fps: Int, bgColor: Int) = Scene(
        node.with("width", "$width").with("height", "$height")
            .with("exportWidth", "$width").with("exportHeight", "$height")
            .with("fps", "$fps").with("bgcolor", formatColor(bgColor)),
    )

    fun update(id: Long, timeMs: Int? = null, drawn: Boolean = false, change: (Layer) -> Layer): Scene = withChildren(
        node.children.map {
            if (it.name !in LAYER_TAGS || Layer(it).id != id) it
            else change(if (timeMs == null) Layer(it) else Layer(it).at(timeMs, fps, drawn)).node
        },
    )

    fun updateAll(ids: Set<Long>, timeMs: Int? = null, drawn: Boolean = false, change: (Layer) -> Layer): Scene = withChildren(
        node.children.map {
            if (it.name !in LAYER_TAGS || Layer(it).id !in ids) it
            else change(if (timeMs == null) Layer(it) else Layer(it).at(timeMs, fps, drawn)).node
        },
    )

    fun add(layer: Layer, media: List<MediaDeclaration> = emptyList()): Scene {
        var next = media.fold(this) { scene, record -> scene.withMedia(record) }
        layer.node.mediaUris().forEach { uri ->
            next = next.withMedia(MediaDeclaration(XmlNode("media", mapOf("uri" to uri))))
        }
        return next.withChildren(next.node.children + unique(layer).node)
    }

    fun freeLayerId(): Long = node.layerIdSet().let { taken -> generateSequence { Layer.newId() }.first { it !in taken } }

    fun freeLayerIds(): () -> Long {
        val taken = HashSet(node.layerIdSet())
        return { generateSequence { Layer.newId() }.first { taken.add(it) } }
    }

    private fun unique(layer: Layer): Layer {
        val taken = node.layerIdSet()
        val seenIncoming = HashSet<Long>()
        var dup = false
        val incoming = ArrayList<Long>()
        layer.node.collectLayerIds(incoming)
        for (id in incoming) {
            if (id == 0L) continue
            if (id in taken || !seenIncoming.add(id)) { dup = true; break }
        }
        if (!dup) return layer
        return layer.copy(node = XmlNode("scene", children = listOf(layer.node)).withUniqueLayerIds(taken).children.single())
    }

    fun remove(id: Long): Scene = withChildren(node.children.filterNot { it.name in LAYER_TAGS && Layer(it).id == id }
        .map { child -> child.withoutValueLinks(setOf(id)).let { if (it["lookAt"] == "$id") it.with("lookAt", null) else it } })

    fun reorder(id: Long, index: Int): Scene = move(id, index).let { moved ->
        if (moved.layer(id)?.node?.get("pathLayer") == null) moved else moved.update(id) { it.copy(node = it.node.with("pathLayer", null)) }
    }

    fun reorderBlock(chosen: Set<Long>, anchor: Long, index: Int): Scene {
        val list = layers
        val block = list.filter { it.id in chosen }
        val at = block.indexOfFirst { it.id == anchor }
        if (block.size < 2 || at < 0) return reorder(anchor, index)
        val rest = list.filterNot { it.id in chosen }
        val start = (index - at).coerceIn(0, rest.size)
        val moved = withLayers(rest.subList(0, start) + block + rest.subList(start, rest.size))
        return block.fold(moved) { scene, layer -> if (layer.node["pathLayer"] == null) scene else scene.update(layer.id) { it.copy(node = it.node.with("pathLayer", null)) } }
    }

    fun landed(ids: List<Long>, slot: Int): Scene {
        val list = layers
        val block = list.filter { it.id in ids }
        if (block.isEmpty()) return this
        val rest = list.filterNot { it.id in ids }
        val at = slot.coerceIn(0, rest.size)
        val unpinned = block.map { if (it.node["pathLayer"] == null) it else it.copy(node = it.node.with("pathLayer", null)) }
        return withLayers(rest.subList(0, at) + unpinned + rest.subList(at, rest.size))
    }

    fun move(id: Long, index: Int): Scene {
        val moving = layer(id) ?: return this
        val others = layers.filterNot { it.id == id }.toMutableList()
        others.add(index.coerceIn(0, others.size), moving)
        return withLayers(others)
    }

    internal fun withLayers(list: List<Layer>): Scene = withChildren(node.children.filterNot { it.name in LAYER_TAGS } + list.map { it.node })

    fun addAbove(layer: Layer, below: Long): Scene {
        val list = layers
        val index = list.indexOfFirst { it.id == below }
        if (index < 0) return add(layer)
        var end = index + 1
        if (!list.isMask(index)) while (end < list.size && list[end].leansOnBelow) end++
        val unique = unique(layer)
        return add(unique).move(unique.id, end)
    }

    fun withCopiesAbove(copies: Map<Long, Layer>): Scene {
        val list = layers
        val out = ArrayList<Layer>(list.size + copies.size)
        var i = 0
        while (i < list.size) {
            var end = i
            while (end < list.size && list[end].id in copies && list.isMask(end)) end++
            if (end == i && list[i].id in copies) {
                end = i + 1
                while (end < list.size && (list[end].id in copies || list[end].leansOnBelow)) end++
            }
            if (end == i) {
                out += list[i++]
                continue
            }
            val block = list.subList(i, end)
            out += block
            out += block.filter { it.id in copies }.map { copies.getValue(it.id) }
            i = end
        }
        return withLayers(out)
    }

    private fun withChildren(children: List<XmlNode>): Scene {
        val end = children.filter { it.name in LAYER_TAGS }.maxOfOrNull { Layer(it).endTime } ?: 0
        val before = identitySet(node.children)
        val after = identitySet(children)
        val dropped = node.children.filterNot { it in after }.flatMapTo(HashSet()) { it.mediaUris() }
        if (dropped.isNotEmpty()) dropped -= children.filterNot { it in before }.flatMapTo(HashSet()) { it.mediaUris() }
        val removed = if (dropped.isEmpty()) dropped else dropped - node.copy(children = children).mediaUris()
        return Scene(node.copy(children = children.filterNot { it.name == "media" && it["uri"] in removed }).with("totalTime", "$end"))
    }

    private fun identitySet(nodes: List<XmlNode>): Set<XmlNode> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<XmlNode, Boolean>(nodes.size * 2)).apply { addAll(nodes) }

    fun toXml(): String = savedNode().toXml()

    fun writeXml(out: java.io.Writer) = savedNode().writeXml(out)

    internal fun savedNode(): XmlNode = node.with("modifiedTime", "${System.currentTimeMillis()}")

    companion object {
        val LAYER_TAGS = setOf("shape", "text", "drawing", "embedScene", "camera", "audio", "nullobj", "model", "light")
        var platform = "android"

        fun parse(xml: String) = parse(xml.reader())

        fun parse(source: java.io.Reader) = Scene(XmlNode.parse(source).withoutAnyValueLinks().withoutStrayBlends().uniqueIds())

        fun parseForEngine(xml: String): Pair<Scene, String> {
            val parsed = XmlNode.parse(xml)
            val node = parsed.withoutAnyValueLinks().withoutStrayBlends().uniqueIds()
            return Scene(node) to if (node === parsed) xml else node.toXml()
        }

        private fun XmlNode.uniqueIds(): XmlNode = if (duplicateLayerIds()) withUniqueLayerIds() else this

        fun create(title: String, width: Int, height: Int, fps: Int, bgColor: Int) = Scene(
            XmlNode(
                "scene",
                linkedMapOf(
                    "title" to title, "width" to "$width", "height" to "$height",
                    "exportWidth" to "$width", "exportHeight" to "$height", "precompose" to "dynamicResolution",
                    "bgcolor" to formatColor(bgColor), "totalTime" to "0", "fps" to "$fps", "depthOrder" to "true",
                    "amver" to NATIVE_AMVER, "ffver" to "106",
                    "am" to "app.absentmotion", "amplatform" to platform, "retime" to "freeze", "retimeAdaptFPS" to "false",
                ),
            ),
        )
    }
}

enum class LabelColour(val id: String, val start: Int, val end: Int) {
    Ruby("+ruby", 0xFFE0314B.toInt(), 0xFF9E1B32.toInt()), Red("+red", 0xFFFF6B5E.toInt(), 0xFFD93A2E.toInt()),
    Orange("+orange", 0xFFFFA64D.toInt(), 0xFFE07A1F.toInt()), Yellow("+yellow", 0xFFFFD84D.toInt(), 0xFFE8B80C.toInt()),
    Green("+green", 0xFF5FD38D.toInt(), 0xFF2E9E5B.toInt()), Blue("+blue", 0xFF4FB3F6.toInt(), 0xFF2480D6.toInt()),
    DarkBlue("+darkblue", 0xFF3D5AE0.toInt(), 0xFF1F2F8F.toInt()), Purple("+purple", 0xFFA46BF0.toInt(), 0xFF6F3BC4.toInt()),
    Magenta("+magenta", 0xFFEC5FC2.toInt(), 0xFFB5278F.toInt()), Gray("+gray", 0xFFD4D7DD.toInt(), 0xFF9096A0.toInt()),
    Black("+black", 0xFF5B6070.toInt(), 0xFF2A2D38.toInt()),
}

private val FOLLOWS_BELOW = setOf("absent.movealongpath", "absent.repeatalongpath")

internal fun frameOfMs(timeMs: Long, fps: Int): Long = ((timeMs + 1) * fps + 999) / 1000 - 1

internal fun List<Layer>.isMask(index: Int): Boolean = index > 0 && this[index].node["clippingMask"] == "true"

internal val Layer.bookPages: Int
    get() = nested?.layers?.count {
        !it.hidden && it.node["clippingMask"] != "true" && it.blend !in setOf("mask", "exclude", "luma-mask", "luma-exclude", "clipping-mask") && it.kind !in setOf("camera", "light", "nullobj", "audio")
    } ?: 1

internal fun XmlNode.followsBelow(text: Boolean): Boolean = this["hidden"] != "true" && (this["id"] in FOLLOWS_BELOW ||
    (text && this["id"] == "absent.textpath" && effectProperty("shape")?.let { p -> (listOfNotNull(p["value"]) + p.keyframes.map { it.v }).any { it.finiteFloat()?.roundToInt() == 2 } } == true))

internal val Layer.leansOnBelow: Boolean
    get() = node["clippingMask"] == "true" || effects.any { it.followsBelow(kind == "text") }

fun Scene.pinnedPath(layer: Layer): Layer {
    if (layer.node["pathLayer"] != null || layer.effects.none { it.followsBelow(layer.kind == "text") }) return layer
    val list = layers
    val below = list.getOrNull(list.indexOfFirst { it.id == layer.id } - 1) ?: return layer
    return layer.copy(node = layer.node.with("pathLayer", "${below.id}"))
}

fun Layer.withPinnedClock(): Layer =
    if (nested == null || node["retimeLength"] != null) this else copy(node = node.with("retimeLength", "${endTime - startTime + nestedCut}"))

data class Layer(val node: XmlNode, val t: Float = 0f, val snap: ClosedFloatingPointRange<Float> = t..t) {
    val mediaFill: MediaFill? get() {
        if (fillType != "media" || node.name == "embedScene") return null
        val uri = node["fillImage"] ?: node["fillVideo"] ?: return null
        return MediaFill(uri, node["fillImage"] == null,
            MediaFillMode.entries.firstOrNull { it.xml == node["mediaFillMode"] } ?: MediaFillMode.Fill,
            node["inTime"]?.toIntOrNull() ?: 0, node["outTime"]?.toIntOrNull() ?: Int.MAX_VALUE,
            node["speed"]?.finiteFloat() ?: 1f)
    }

    val id: Long get() = node["id"]?.toLongOrNull() ?: 0
    val kind: String get() = node.name

    val link: String? get() = node["link"]

    val nested: Scene? get() = if (kind == "embedScene") node.child("scene")?.let(::Scene) else null
    val label: String get() = node["label"] ?: if (kind == "text") content else ""
    val shape: String get() = node["s"] ?: ""
    val startTime: Int get() = node["startTime"]?.toIntOrNull() ?: 0
    val endTime: Int get() = maxOf(startTime, node["endTime"]?.toIntOrNull() ?: 0)
    val durationSec: Float get() = ((endTime - startTime).coerceAtLeast(1)) / 1000f
    val hidden: Boolean get() = node["hidden"] == "true"
    val locked: Boolean get() = node["lock"] == "all"
    val timingLocked: Boolean get() = node["lock"] == "all" || node["lock"] == "timing"
    val mixesPieces: Boolean get() = node["mixPieces"] != "false"
    fun withMixPieces(on: Boolean) = copy(node = node.with("mixPieces", if (on) null else "false"))
    val isAdjustment: Boolean get() = node["adjustment"] == "true"
    val trackMatte: String get() = node["trackMatte"].orEmpty()
    fun withTrackMatte(mode: String) = copy(node = node.with("trackMatte", mode.ifEmpty { null }))
    val shy: Boolean get() = node["shy"] == "true"
    fun withShy(on: Boolean) = copy(node = node.with("shy", if (on) "true" else null))
    val collapseTransform: Boolean get() = node["collapseTransform"] == "true"
    fun withCollapseTransform(on: Boolean) = copy(node = node.with("collapseTransform", if (on) "true" else null))
    fun hasAnyKeyframes(): Boolean {
        fun walk(n: XmlNode): Boolean {
            if (n.name == "scene") return false
            if (n.name == "kf") return true
            return n.children.any(::walk)
        }
        return node.children.any(::walk)
    }
    val fillType: String get() = node["fillType"] ?: "none"
    val fillColor: Int get() = parseColor(element(PropRef.FillColor)?.valueAt(t)) ?: 0xFFFFFFFF.toInt()

    val hasSplitLocation: Boolean get() = PropRef.LocationAxes.any { element(it) != null }
    val hasSplitTilt: Boolean get() = PropRef.TiltAxes.any { element(it) != null }

    val location: FloatArray
        get() {
            val base = transform("location", 0f, 0f, 0f)
            if (!hasSplitLocation) return base
            return floatArrayOf(
                element(PropRef.LocationX)?.valueAt(t, durationSec, id)?.let { floats(it, floatArrayOf(base[0]))[0] } ?: base[0],
                element(PropRef.LocationY)?.valueAt(t, durationSec, id)?.let { floats(it, floatArrayOf(base[1]))[0] } ?: base[1],
                element(PropRef.LocationZ)?.valueAt(t, durationSec, id)?.let { floats(it, floatArrayOf(base[2]))[0] } ?: base[2],
            )
        }
    val pivot: FloatArray get() = transform("pivot", 0f, 0f, 0f)
    val scale: FloatArray get() = transform("scale", 1f, 1f)
    val opacity: Float get() = transform("opacity", 1f)[0]

    val rotation: Float get() = -transform("rotation", 0f)[0]

    val skew: FloatArray get() = transform("skew", 0f, 0f).let { floatArrayOf(Math.toDegrees(it[0].toDouble()).toFloat(), Math.toDegrees(it[1].toDouble()).toFloat()) }

    val tilt: FloatArray
        get() {
            val base = transform("tilt", 0f, 0f)
            if (!hasSplitTilt) return base
            return floatArrayOf(
                element(PropRef.TiltX)?.valueAt(t, durationSec, id)?.let { floats(it, floatArrayOf(base[0]))[0] } ?: base[0],
                element(PropRef.TiltY)?.valueAt(t, durationSec, id)?.let { floats(it, floatArrayOf(base[1]))[0] } ?: base[1],
            )
        }

    fun transform(name: String, vararg defaults: Float): FloatArray =
        floats(node.child("transform")?.child(name)?.valueAt(t, durationSec, id), defaults)

    fun propText(name: String): String? = element(PropRef.shape(name))?.valueAt(t, durationSec, id)

    fun prop(name: String): FloatArray? = propText(name)?.let { floats(it, FloatArray(0)) }

    fun activeAt(timeMs: Int): Boolean = !hidden && timeMs in startTime..endTime

    fun at(timeMs: Int, fps: Int, drawn: Boolean = false): Layer {
        val length = (endTime - startTime).coerceAtLeast(1).toFloat()
        val frame = frameOfMs(timeMs.toLong(), fps)
        fun edge(f: Long) = (f * 1000 / fps - startTime - 0.5f) / length
        val sample = if (drawn) maxOf((frame * 1000 / fps).toInt(), startTime) else timeMs
        return copy(t = (sample - startTime) / length, snap = edge(frame)..edge(frame + 1))
    }

    fun timeOf(time: Float): Int = (startTime + time * (endTime - startTime)).roundToInt()

    fun withLabel(label: String) = copy(node = node.with("label", label))

    val labelColour: LabelColour? get() = LabelColour.entries.firstOrNull { it.id == node["tag"] }

    fun withLabelColour(colour: LabelColour?) = copy(node = node.with("tag", colour?.id))
    fun withHidden(hidden: Boolean) = copy(node = node.with("hidden", if (hidden) "true" else null))
    fun withLock(lock: String?) = copy(node = node.with("lock", lock))
    fun withId(id: Long) = copy(node = node.with("id", "$id"))

    fun withTimes(startTime: Int, endTime: Int) = copy(
        node = node.retimed(this.startTime, this.endTime, startTime, endTime).with("startTime", "$startTime").with("endTime", "$endTime"),
    )

    fun movedTo(startTime: Int) = copy(node = node.with("startTime", "$startTime").with("endTime", "${startTime + endTime - this.startTime}"))

    fun withFill(type: String, color: Int? = null): Layer =
        copy(node = node.with("fillType", type)).let { if (color == null) it else it.withValue(PropRef.FillColor, formatColor(color)) }

    internal fun removeTransform(name: String): Layer =
        node.child("transform")?.let { tr -> copy(node = node.withChild("transform", tr.withChild(name, null))) } ?: this

    fun splitLocation(): Layer {
        if (hasSplitLocation) return this
        val old = element(PropRef.Location)
        val defaults = floatArrayOf(0f, 0f, 0f)
        val base = removeTransform("location")
        return PropRef.LocationAxes.foldIndexed(base) { i, acc, ref ->
            val axisNode = old?.splitAxisNode(ref.name, i, defaults[i])
                ?: XmlNode(ref.name, linkedMapOf("value" to formatFloats(floatArrayOf(defaults[i]))))
            acc.withElement(ref, axisNode)
        }
    }

    fun splitTilt(): Layer {
        if (hasSplitTilt) return this
        val old = element(PropRef.Tilt)
        val base = removeTransform("tilt")
        return PropRef.TiltAxes.foldIndexed(base) { i, acc, ref ->
            val axisNode = old?.splitAxisNode(ref.name, i, 0f)
                ?: XmlNode(ref.name, linkedMapOf("value" to formatFloats(floatArrayOf(0f))))
            acc.withElement(ref, axisNode)
        }
    }

    fun withLocationAxis(axis: Int, value: Float): Layer =
        splitLocation().withValue(PropRef.LocationAxes[axis], formatFloats(floatArrayOf(value)))

    fun withTiltAxis(axis: Int, value: Float): Layer =
        splitTilt().withValue(PropRef.TiltAxes[axis], formatFloats(floatArrayOf(value)))

    fun withTransform(name: String, vararg values: Float): Layer = when {
        name == "location" && hasSplitLocation -> {
            val cur = location
            (0..minOf(2, values.lastIndex)).fold(this) { acc, i ->
                if (kotlin.math.abs(values[i] - cur[i]) >= 1e-4f) acc.withLocationAxis(i, values[i]) else acc
            }
        }
        name == "tilt" && hasSplitTilt -> {
            val cur = tilt
            (0..minOf(1, values.lastIndex)).fold(this) { acc, i ->
                if (kotlin.math.abs(values[i] - cur[i]) >= 1e-4f) acc.withTiltAxis(i, values[i]) else acc
            }
        }
        else -> withValue(PropRef(PropRef.Kind.Transform, name), formatFloats(values))
    }

    fun withRotation(degrees: Float) = withTransform("rotation", -degrees)

    fun withSkew(x: Float, y: Float) = withTransform("skew", Math.toRadians(x.toDouble()).toFloat(), Math.toRadians(y.toDouble()).toFloat())

    fun withTilt(x: Float, y: Float) = withTransform("tilt", x, y)

    val scaleLinked: Boolean get() = node["scaleLinked"] != "false"

    fun withScaleLinked(linked: Boolean) = copy(node = node.with("scaleLinked", if (linked) null else "false"))

    fun withProp(name: String, type: String, value: String): Layer {
        val ref = PropRef.shape(name)
        return if (element(ref) != null) withValue(ref, value)
        else copy(node = node.copy(children = node.children + XmlNode("property", linkedMapOf("name" to name, "type" to type, "value" to value))))
    }

    fun withProp(name: String, type: String, vararg values: Float): Layer = withProp(name, type, formatFloats(values))

    fun element(ref: PropRef): XmlNode? = when (ref.kind) {
        PropRef.Kind.Effect -> effects.getOrNull(ref.effectIndex)?.effectProperty(ref.name)
        PropRef.Kind.Transform -> node.child("transform")?.child(ref.name)
        PropRef.Kind.Child -> node.path(ref.name)
        PropRef.Kind.Property -> node.children.firstOrNull { it.name == "property" && it["name"] == ref.name }
    }

    internal fun withElement(ref: PropRef, element: XmlNode): Layer = copy(
        node = when (ref.kind) {
            PropRef.Kind.Effect -> withEffect(ref.effectIndex) { effect ->
                val old = effect.effectProperty(ref.name)
                val value = element.with("name", ref.name).copy(name = "property")
                effect.copy(children = if (old == null) effect.children + value else effect.children.map { if (it === old) value else it })
            }.node
            PropRef.Kind.Transform -> node.withChild("transform", (node.child("transform") ?: XmlNode("transform")).withChild(ref.name, element))
            PropRef.Kind.Child -> node.withPath(ref.name, element)
            PropRef.Kind.Property -> {
                val old = node.children.firstOrNull { it.name == "property" && it["name"] == ref.name }
                val value = element.with("name", ref.name).copy(name = "property")
                node.copy(children = if (old == null) node.children + value else node.children.map { if (it === old) value else it })
            }
        },
    )

    fun withValue(ref: PropRef, value: String): Layer =
        withElement(ref, (element(ref) ?: XmlNode(ref.name)).withValueAt(t, value, snap))

    internal fun effectiveElement(ref: PropRef): XmlNode? = element(ref) ?: when {
        ref in PropRef.LocationAxes && !hasSplitLocation -> element(PropRef.Location)
        ref in PropRef.TiltAxes && !hasSplitTilt -> element(PropRef.Tilt)
        else -> null
    }

    internal fun splitRefsFor(ref: PropRef): List<PropRef>? = when {
        ref == PropRef.Location && hasSplitLocation -> PropRef.LocationAxes
        ref == PropRef.Tilt && hasSplitTilt -> PropRef.TiltAxes
        else -> null
    }

    fun keyframes(ref: PropRef): List<Keyframe> = when {
        ref == PathRef -> shapeKeys.map { Keyframe(it.t, "", it.e) }
        else -> splitRefsFor(ref)?.let { refs ->
            refs.flatMap { element(it)?.keyframes ?: emptyList() }.sortedBy { it.t }.distinctBy { it.t }
        } ?: effectiveElement(ref)?.keyframes ?: emptyList()
    }

    fun onKeyframe(ref: PropRef): Boolean = when {
        ref == PathRef -> shapeKeyIndex() >= 0
        else -> splitRefsFor(ref)?.let { refs ->
            refs.any { (element(it)?.keyframeAt(snap) ?: -1) >= 0 }
        } ?: ((effectiveElement(ref)?.keyframeAt(snap) ?: -1) >= 0)
    }

    fun withKeyframeToggled(ref: PropRef, fallback: String): Layer {
        if (ref == PathRef) return withShapeKeyToggled()
        splitRefsFor(ref)?.let { refs ->
            val anyOn = refs.any { (element(it)?.keyframeAt(snap) ?: -1) >= 0 }
            return refs.fold(this) { acc, r ->
                val el = acc.element(r) ?: XmlNode(r.name, mapOf("value" to "0.000000"))
                val on = el.keyframeAt(snap) >= 0
                if (anyOn && !on) acc else acc.withElement(r, el.withKeyframeToggled(t, snap))
            }
        }
        val base = when {
            ref in PropRef.LocationAxes -> splitLocation()
            ref in PropRef.TiltAxes -> splitTilt()
            else -> this
        }
        val element = base.element(ref) ?: XmlNode(ref.name, mapOf("value" to fallback))
        return base.withElement(ref, element.withKeyframeToggled(t, snap))
    }

    fun withoutKeyframes(ref: PropRef): Layer {
        if (ref == PathRef) return if (shapeKeys.isEmpty()) this else withContours(contours ?: return this)
        val element = element(ref)?.takeIf { it.isKeyframed } ?: return this
        return withElement(ref, element.withoutKeyframes(t))
    }

    fun easing(ref: PropRef): Easing? {
        if (ref == PathRef) {
            val keys = keyframes(ref)
            val index = keys.stretchAt(snap)
            return if (index < 0) null else Easing.parse(keys[index].e)
        }
        val refs = splitRefsFor(ref)
        if (refs != null) {
            return refs.firstNotNullOfOrNull { r ->
                val el = element(r) ?: return@firstNotNullOfOrNull null
                val index = el.stretchAt(snap)
                if (index < 0) null else Easing.parse(el.keyframes[index].e)
            }
        }
        val element = effectiveElement(ref) ?: return null
        val index = element.stretchAt(snap)
        return if (index < 0) null else Easing.parse(element.keyframes[index].e)
    }

    fun nearestStretchMiddle(ref: PropRef): Float? {
        if (ref == PathRef) {
            val keys = keyframes(ref)
            if (keys.size < 2) return null
            val end = if (t < keys.first().t) 1 else keys.lastIndex
            return (keys[end - 1].t + keys[end].t) / 2
        }
        val refs = splitRefsFor(ref)
        if (refs != null) {
            return refs.firstNotNullOfOrNull { r ->
                val keys = element(r)?.keyframes ?: emptyList()
                if (keys.size < 2) null else {
                    val end = if (t < keys.first().t) 1 else keys.lastIndex
                    (keys[end - 1].t + keys[end].t) / 2
                }
            }
        }
        val keys = effectiveElement(ref)?.keyframes ?: emptyList()
        if (keys.size < 2) return null
        val end = if (t < keys.first().t) 1 else keys.lastIndex
        return (keys[end - 1].t + keys[end].t) / 2
    }

    fun stretchProgress(ref: PropRef): Float? {
        val keys = if (ref == PathRef) {
            keyframes(ref)
        } else {
            val refs = splitRefsFor(ref)
            val element = if (refs != null) {
                refs.firstNotNullOfOrNull { r -> element(r)?.takeIf { it.stretchAt(snap) >= 0 } } ?: return null
            } else {
                effectiveElement(ref) ?: return null
            }
            element.keyframes
        }
        val index = keys.stretchAt(snap)
        if (index < 0) return null
        val span = keys[index].t - keys[index - 1].t
        return if (span > 0f) (t - keys[index - 1].t) / span else null
    }

    fun withEasing(ref: PropRef, easing: Easing): Layer {
        val text = easing.takeUnless { it.isLinear }?.toString()
        if (ref == PathRef) {
            val keys = shapeKeys
            val index = keys.map { Keyframe(it.t, "", it.e) }.stretchAt(snap)
            if (index < 0) return this
            return withShapeKeys(keys.toMutableList().also { it[index] = it[index].copy(e = text) })
        }
        splitRefsFor(ref)?.let { refs ->
            return refs.fold(this) { acc, r ->
                val el = acc.element(r) ?: return@fold acc
                val index = el.stretchAt(snap)
                if (index < 0) acc
                else acc.withElement(r, el.withKeyframes(el.keyframes.toMutableList().also { it[index] = it[index].copy(e = text) }))
            }
        }
        val base = when {
            ref in PropRef.LocationAxes -> splitLocation()
            ref in PropRef.TiltAxes -> splitTilt()
            else -> this
        }
        val element = base.element(ref) ?: return base
        val index = element.stretchAt(snap)
        if (index < 0) return base
        return base.withElement(ref, element.withKeyframes(element.keyframes.toMutableList().also { it[index] = it[index].copy(e = text) }))
    }

    fun withEasingEverywhere(ref: PropRef, easing: Easing): Layer {
        val text = easing.takeUnless { it.isLinear }?.toString()
        if (ref == PathRef) {
            val keys = shapeKeys
            if (keys.isEmpty()) return this
            return withShapeKeys(keys.mapIndexed { i, k -> if (i == 0) k else k.copy(e = text) })
        }
        splitRefsFor(ref)?.let { refs ->
            return refs.fold(this) { acc, r ->
                val el = acc.element(r) ?: return@fold acc
                if (!el.isKeyframed) acc
                else acc.withElement(r, el.withKeyframes(el.keyframes.mapIndexed { i, k -> if (i == 0) k else k.copy(e = text) }))
            }
        }
        val base = when {
            ref in PropRef.LocationAxes -> splitLocation()
            ref in PropRef.TiltAxes -> splitTilt()
            else -> this
        }
        val element = base.element(ref) ?: return base
        return base.withElement(ref, element.withKeyframes(element.keyframes.mapIndexed { i, k -> if (i == 0) k else k.copy(e = text) }))
    }

    fun keyframeTimes(scope: KeyScope? = null): List<Int> {
        val out = sortedSetOf<Int>()
        fun walk(n: XmlNode) {
            if (n.name == "speedMap") {
                if (scope?.ref != SpeedRef) return
                val timing = VideoTiming(this)
                n.keyframes.forEach { out.add(startTime + timing.localMs(it.t.toDouble() / 1_000_000).roundToInt()) }
            } else if (n.name == "kf") n["t"]?.finiteFloat()?.let { out.add(timeOf(it)) }
            else if (n.name != "scene") n.children.forEach(::walk)
        }
        val targetRef = scope?.ref
        if (targetRef != null) {
            val refs = splitRefsFor(targetRef)
            if (refs != null) {
                refs.forEach { r -> element(r)?.let(::walk) }
                return out.toList()
            }
            walk(effectiveElement(targetRef) ?: return emptyList())
            return out.toList()
        }
        walk(if (scope == null) node else scopeNode(scope) ?: return emptyList())
        return out.toList()
    }

    fun otherKeyframeTimes(scope: KeyScope): List<Int> = keyframeTimes() - keyframeTimes(scope).toSet()

    private fun scopeNode(scope: KeyScope): XmlNode? = if (scope.ref != null) element(scope.ref) else effects.getOrNull(scope.effectIndex)

    companion object {
        private val nextId = AtomicLong(Random.nextLong(ID_SPAN))
        private const val ID_SPAN = 89_999_999L

        fun newId(): Long = 10_000_000 + Math.floorMod(nextId.getAndIncrement(), ID_SPAN)
    }
}

internal fun floats(text: String?, defaults: FloatArray): FloatArray {
    val parsed = text?.split(',')?.map { it.trim().finiteFloat() }?.dropLastWhile { it == null } ?: emptyList()
    return FloatArray(maxOf(parsed.size, defaults.size)) { parsed.getOrNull(it) ?: defaults.getOrElse(it) { 0f } }
}

private fun XmlNode.splitAxisNode(name: String, component: Int, defaultValue: Float): XmlNode {
    val static = floats(this["value"], FloatArray(component + 1) { defaultValue })[component]
    val keys = keyframes
    val links = children.filter { it.name == "valueLink" && (it["component"]?.toIntOrNull() ?: 0) == component }
        .map { it.with("component", "0") }
    val attrs = linkedMapOf<String, String>()
    this["loop"]?.let { attrs["loop"] = it }
    this["loopPause"]?.let { attrs["loopPause"] = it }
    return if (keys.isNotEmpty()) {
        val axisKeys = keys.map { k ->
            val v = floats(k.v, FloatArray(component + 1) { defaultValue })[component]
            Keyframe(k.t, formatFloats(floatArrayOf(v)), k.e, k.gen, k.extra)
        }
        XmlNode(name, attrs, links).withKeyframes(axisKeys)
    } else {
        attrs["value"] = formatFloats(floatArrayOf(static))
        XmlNode(name, attrs, links)
    }
}

fun formatFloats(values: FloatArray): String = values.joinToString(",") { String.format(Locale.US, "%.6f", if (it.isFinite()) it else 0f) }

fun parseColor(text: String?): Int? = text?.removePrefix("#")?.takeIf { it.length == 8 }?.toLongOrNull(16)?.toInt()

fun formatColor(argb: Int): String = String.format(Locale.US, "#%08x", argb)

private val Unblended = setOf("audio", "camera", "nullobj", "light")

internal fun XmlNode.withoutStrayBlends(): XmlNode {
    var changed = false
    val kids = children.map { child ->
        val plain = if (child.name in Unblended && child["blending"] != null) child.with("blending", null) else child
        val deep = if (plain.name == "embedScene" || plain.name == "scene") plain.withoutStrayBlends() else plain
        if (deep !== child) changed = true
        deep
    }
    return if (changed) copy(children = kids) else this
}
