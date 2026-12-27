package app.absentmotion.model

import app.absentmotion.R
import app.absentmotion.i18n.AppText
import app.absentmotion.platform.xmlParser
import org.xmlpull.v1.XmlPullParser
import java.io.OutputStream
import java.io.Reader
import java.io.Writer

data class XmlNode(
    val name: String,
    val attrs: Map<String, String> = emptyMap(),
    val children: List<XmlNode> = emptyList(),
    val text: String = "",
) {
    operator fun get(attr: String): String? = attrs[attr]

    internal class SceneCache {
        @Volatile var layers: List<Layer>? = null
        @Volatile var ids: Map<Long, XmlNode>? = null
        @Volatile var tracks: List<LayerTrack>? = null
        @Volatile var media: List<MediaDeclaration>? = null
        @Volatile var ends: Set<Int>? = null
    }

    @Volatile private var sceneCache: SceneCache? = null
    @Volatile private var hashCache: Int = 0

    internal fun sceneCache(): SceneCache = sceneCache ?: synchronized(this) {
        sceneCache ?: SceneCache().also { sceneCache = it }
    }

    internal fun dropSceneCache() { sceneCache = null }

    override fun hashCode(): Int {
        val cached = hashCache
        if (cached != 0) return cached
        var h = name.hashCode()
        h = 31 * h + attrs.hashCode()
        h = 31 * h + children.hashCode()
        h = 31 * h + text.hashCode()
        if (h == 0) h = 1
        hashCache = h
        return h
    }

    override fun equals(other: Any?): Boolean = this === other || other is XmlNode &&
        name == other.name && attrs == other.attrs && children == other.children && text == other.text

    @Volatile internal var keyCache: List<Keyframe>? = null
    @Volatile internal var effectCache: List<XmlNode>? = null
    @Volatile internal var scanCache: MediaScan? = null
    @Volatile private var editFlagsCache: Int = -1

    internal fun editFlags(): Int {
        val cached = editFlagsCache
        if (cached >= 0) return cached
        var flags = when {
            name == "embedScene" -> EDIT_FLAG_GROUPS
            name == "shape" && this["outlineShape"] != null -> EDIT_FLAG_OUTLINE
            name == "facepath" -> EDIT_FLAG_FACE
            name == "stabpath" -> EDIT_FLAG_STAB
            name == "effect" && this["hidden"] != "true" && (this["id"] == "absent.motionblur" || this["id"] == "absent.shutterblur") -> EDIT_FLAG_MOTION_BLUR
            else -> 0
        }
        for (child in children) flags = flags or child.editFlags()
        editFlagsCache = flags
        return flags
    }
    internal fun layerList(): List<Layer> {
        val cache = sceneCache()
        return cache.layers ?: children.mapNotNull { if (it.name in Scene.LAYER_TAGS) Layer(it) else null }.also { cache.layers = it }
    }

    internal fun layerNode(id: Long): XmlNode? {
        val cache = sceneCache()
        return (cache.ids ?: HashMap<Long, XmlNode>().also { map ->
            for (child in children) if (child.name in Scene.LAYER_TAGS) map.putIfAbsent(child["id"]?.toLongOrNull() ?: 0L, child)
            cache.ids = map
        })[id]
    }

    fun child(name: String): XmlNode? = children.firstOrNull { it.name == name }

    fun with(attr: String, value: String?): XmlNode =
        copy(attrs = if (value == null) attrs - attr else attrs + (attr to value))

    fun withChild(name: String, node: XmlNode?): XmlNode {
        val index = children.indexOfFirst { it.name == name }
        return copy(
            children = when {
                node == null -> children.filterNot { it.name == name }
                index < 0 -> children + node
                else -> children.toMutableList().also { it[index] = node }
            },
        )
    }

    fun nodeCount(): Int = 1 + children.sumOf { it.nodeCount() }

    fun toXml(): String = buildString { writeXml(this) }

    fun writeXml(out: Appendable) {
        out.append("<?xml version='1.0' encoding='UTF-8' ?>\n")
        write(out, 0)
    }

    internal fun writeOpenTag(out: Appendable) {
        out.append('<').append(name)
        for ((key, value) in attrs) {
            out.append(' ').append(key).append("=\"")
            escape(out, value)
            out.append('"')
        }
    }

    internal fun writeAt(out: Appendable, depth: Int) = write(out, depth)

    private fun write(out: Appendable, depth: Int) {
        repeat(depth) { out.append("  ") }
        writeOpenTag(out)
        if (children.isEmpty() && text.isEmpty()) {
            out.append(" />\n")
            return
        }
        out.append('>')
        if (children.isEmpty()) {
            escape(out, text)
        } else {
            out.append('\n')
            for (child in children) child.write(out, depth + 1)
            repeat(depth) { out.append("  ") }
        }
        out.append("</").append(name).append(">\n")
    }

    companion object {
        fun parse(xml: String, maxNodes: Int = Int.MAX_VALUE): XmlNode = parse(xml.reader(), maxNodes)

        fun parse(source: Reader, maxNodes: Int = Int.MAX_VALUE): XmlNode {
            val parser = xmlParser()
            parser.setInput(source)
            while (parser.eventType != XmlPullParser.START_TAG) {
                if (parser.eventType == XmlPullParser.END_DOCUMENT) throw IllegalArgumentException(AppText.get(R.string.xml_err_empty))
                parser.next()
            }
            return read(parser, 1, intArrayOf(maxNodes))
        }

        const val IMPORT_NODES = 500_000

        const val PROJECT_NODES = 2_000_000

        private const val MAX_DEPTH = 256

        private fun read(parser: XmlPullParser, depth: Int, budget: IntArray): XmlNode {
            if (depth > MAX_DEPTH) throw IllegalArgumentException(AppText.get(R.string.xml_err_too_deep, MAX_DEPTH.toString()))
            if (--budget[0] < 0) throw IllegalArgumentException(AppText.get(R.string.xml_err_too_many))
            val name = parser.name
            val count = parser.attributeCount
            val attrs = when (count) {
                0 -> emptyMap()
                1 -> mapOf(parser.getAttributeName(0) to parser.getAttributeValue(0))
                else -> LinkedHashMap<String, String>(count + count / 3 + 1).apply {
                    for (i in 0 until count) put(parser.getAttributeName(i), parser.getAttributeValue(i))
                }
            }
            var children: ArrayList<XmlNode>? = null
            var text: StringBuilder? = null
            while (true) {
                when (parser.next()) {
                    XmlPullParser.START_TAG -> {
                        val child = read(parser, depth + 1, budget)
                        (children ?: ArrayList<XmlNode>().also { children = it }).add(child)
                    }
                    XmlPullParser.TEXT -> {
                        val chunk = parser.text ?: ""
                        if (chunk.isNotEmpty() && (name == "content" || !(chunk.isBlank() && (chunk.indexOf('\n') >= 0 || chunk.indexOf('\t') >= 0)))) {
                            (text ?: StringBuilder().also { text = it }).append(chunk)
                        }
                    }
                    XmlPullParser.END_TAG -> break
                    XmlPullParser.END_DOCUMENT -> throw IllegalArgumentException(AppText.get(R.string.xml_err_unexpected_end, name))
                }
            }
            val childList = children
            return if (childList == null) XmlNode(name, attrs, text = text?.toString() ?: "") else XmlNode(name, attrs, childList)
        }

        private fun escape(out: Appendable, s: String) {
            var from = 0
            for (i in s.indices) {
                val c = s[i]
                val entity = when (c) {
                    '&' -> "&amp;"
                    '<' -> "&lt;"
                    '>' -> "&gt;"
                    '"' -> "&quot;"
                    '\n' -> "&#10;"
                    '\r' -> "&#13;"
                    '\t' -> "&#9;"
                    else -> if (c >= ' ' && c != '\uFFFE' && c != '\uFFFF') continue else ""
                }
                appendRange(out, s, from, i)
                out.append(entity)
                from = i + 1
            }
            appendRange(out, s, from, s.length)
        }

        private fun appendRange(out: Appendable, s: String, start: Int, end: Int) {
            if (out is Writer) {
                var offset = start
                while (offset < end) {
                    val length = minOf(end - offset, 8192)
                    out.write(s, offset, length)
                    offset += length
                }
            } else {
                out.append(s, start, end)
            }
        }
    }
}

internal fun OutputStream.writeUtf8(write: (Writer) -> Unit) {
    val destination = object : OutputStream() {
        override fun write(value: Int) = this@writeUtf8.write(value)
        override fun write(bytes: ByteArray, offset: Int, length: Int) = this@writeUtf8.write(bytes, offset, length)
    }
    destination.bufferedWriter(Charsets.UTF_8).use(write)
}

internal class XmlByteCount : OutputStream() {
    var bytes = 0L
        private set
    override fun write(value: Int) { bytes++ }
    override fun write(bytes: ByteArray, offset: Int, length: Int) { this.bytes += length }
}

internal fun XmlNode.xmlBytes(): Long = XmlByteCount().also { count -> count.writeUtf8(::writeXml) }.bytes

internal const val EDIT_FLAG_GROUPS = 1
internal const val EDIT_FLAG_OUTLINE = 2
internal const val EDIT_FLAG_FACE = 4
internal const val EDIT_FLAG_STAB = 8
internal const val EDIT_FLAG_MOTION_BLUR = 16
