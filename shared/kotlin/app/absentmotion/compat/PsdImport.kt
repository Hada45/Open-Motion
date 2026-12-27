package app.absentmotion.compat

import app.absentmotion.R
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.txt
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.formatFloats
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class PsdPart(val label: Int, val imported: Boolean) {
    Layers(R.string.psd_part_layers, true),
    Groups(R.string.psd_part_groups, true),
    Masks(R.string.psd_part_masks, true),
    Clipped(R.string.psd_part_clipped, true),
    Merged(R.string.psd_part_merged, true),
    Scaled(R.string.psd_part_scaled, false),
    BlendModes(R.string.psd_part_blend_modes, false),
    Unclipped(R.string.psd_part_unclipped, false),
    EmptyLayers(R.string.psd_part_empty_layers, false),
    SkippedLayers(R.string.psd_part_skipped_layers, false),
}

class PsdError(val text: UiText) : Exception(text.toString())

class PsdImportResult(
    val root: XmlNode,
    val media: List<MediaDeclaration>,
    val files: List<File>,
    val counts: Map<PsdPart, Int>,
    val width: Int,
    val height: Int,
)

class PsdLimits(
    val maxFileBytes: Long = 512L shl 20,
    val maxLayers: Int = 512,
    val maxLayerPixels: Long = 40_000_000L,
    val maxTotalPixels: Long = 160_000_000L,
    val maxOutputBytes: Long = 512L shl 20,
    val maxSide: Int = 16384,
)

fun isPsdHeader(head: ByteArray): Boolean =
    head.size >= 6 && head[0] == '8'.code.toByte() && head[1] == 'B'.code.toByte() && head[2] == 'P'.code.toByte() && head[3] == 'S'.code.toByte()

fun readPsd(
    file: File,
    title: String,
    mediaDir: File,
    fps: Int = 30,
    durationMs: Int = 5000,
    limits: PsdLimits = PsdLimits(),
    onProgress: (Float) -> Unit = {},
): PsdImportResult {
    if (!file.isFile) throw PsdError(txt(R.string.psd_err_damaged))
    val len = file.length()
    if (len < 26) throw PsdError(txt(R.string.psd_err_damaged))
    if (len > limits.maxFileBytes) throw PsdError(txt(R.string.psd_err_too_large))
    return FilePsdSource(file).use { source ->
        PsdReader(source, title, mediaDir, fps, durationMs, limits, onProgress).read()
    }
}

fun readPsdBytes(
    bytes: ByteArray,
    title: String,
    mediaDir: File,
    fps: Int = 30,
    durationMs: Int = 5000,
    limits: PsdLimits = PsdLimits(),
    onProgress: (Float) -> Unit = {},
): PsdImportResult {
    if (bytes.size < 26) throw PsdError(txt(R.string.psd_err_damaged))
    if (bytes.size.toLong() > limits.maxFileBytes) throw PsdError(txt(R.string.psd_err_too_large))
    return BytePsdSource(bytes).use { source ->
        PsdReader(source, title, mediaDir, fps, durationMs, limits, onProgress).read()
    }
}

fun copyToTempPsd(input: InputStream, dir: File, limits: PsdLimits = PsdLimits()): File {
    dir.mkdirs()
    val target = File.createTempFile("am-psd-", ".psd", dir)
    var total = 0L
    val buf = ByteArray(64 * 1024)
    try {
        BufferedInputStream(input).use { src ->
            FileOutputStream(target).use { out ->
                while (true) {
                    val n = src.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > limits.maxFileBytes) throw PsdError(txt(R.string.psd_err_too_large))
                    out.write(buf, 0, n)
                }
            }
        }
        return target
    } catch (t: Throwable) {
        target.delete()
        throw t
    }
}

fun psdSections(counts: Map<PsdPart, Int>): List<Pair<UiText, List<UiText>>> {
    val parts = counts.filterValues { it > 0 }.entries
    return listOf(true, false).map { kept ->
        txt(if (kept) R.string.psd_report_imported else R.string.psd_report_skipped) to
            parts.filter { it.key.imported == kept }.map { txt(it.key.label, it.value.toString()) }
    }.filter { it.second.isNotEmpty() }
}

private interface PsdSource : Closeable {
    val length: Long
    var pos: Long
    fun readFully(dst: ByteArray, off: Int = 0, len: Int = dst.size - off)
    fun readAt(offset: Long, dst: ByteArray, off: Int, len: Int)
    fun skip(n: Long)
    fun u8(): Int
    fun i16(): Int
    fun u16(): Int
    fun i32(): Int
    fun u32(): Long
    fun i64(): Long
    fun ascii(n: Int): String
}

private class FilePsdSource(file: File) : PsdSource {
    private val raf = RandomAccessFile(file, "r")
    override val length: Long = raf.length()
    private var cursor: Long = 0L

    override var pos: Long
        get() = cursor
        set(value) {
            if (value < 0 || value > length) throw PsdError(txt(R.string.psd_err_damaged))
            raf.seek(value)
            cursor = value
        }

    private fun need(n: Long) {
        if (n < 0 || n > length - cursor) throw PsdError(txt(R.string.psd_err_damaged))
    }

    override fun readFully(dst: ByteArray, off: Int, len: Int) {
        need(len.toLong())
        try {
            raf.readFully(dst, off, len)
        } catch (_: EOFException) {
            throw PsdError(txt(R.string.psd_err_damaged))
        }
        cursor += len
    }

    override fun readAt(offset: Long, dst: ByteArray, off: Int, len: Int) {
        if (offset < 0 || len < 0 || len.toLong() > length - offset) throw PsdError(txt(R.string.psd_err_damaged))
        raf.seek(offset)
        try {
            raf.readFully(dst, off, len)
        } catch (_: EOFException) {
            throw PsdError(txt(R.string.psd_err_damaged))
        }
        cursor = offset + len
    }

    override fun skip(n: Long) {
        pos = cursor + n
    }

    override fun u8(): Int {
        need(1)
        val b = raf.read()
        if (b < 0) throw PsdError(txt(R.string.psd_err_damaged))
        cursor++
        return b
    }

    override fun i16(): Int = u16().toShort().toInt()
    override fun u16(): Int {
        val a = u8()
        val b = u8()
        return (a shl 8) or b
    }

    override fun i32(): Int {
        val a = u8()
        val b = u8()
        val c = u8()
        val d = u8()
        return (a shl 24) or (b shl 16) or (c shl 8) or d
    }

    override fun u32(): Long = i32().toLong() and 0xFFFFFFFFL
    override fun i64(): Long = (i32().toLong() shl 32) or (i32().toLong() and 0xFFFFFFFFL)

    override fun ascii(n: Int): String {
        val buf = ByteArray(n)
        readFully(buf)
        return buf.toString(Charsets.ISO_8859_1)
    }

    override fun close() = raf.close()
}

private class BytePsdSource(private val data: ByteArray) : PsdSource {
    override val length: Long = data.size.toLong()
    private var cursor = 0

    override var pos: Long
        get() = cursor.toLong()
        set(value) {
            if (value < 0 || value > length) throw PsdError(txt(R.string.psd_err_damaged))
            cursor = value.toInt()
        }

    private fun need(n: Long) {
        if (n < 0 || n > length - cursor) throw PsdError(txt(R.string.psd_err_damaged))
    }

    override fun readFully(dst: ByteArray, off: Int, len: Int) {
        need(len.toLong())
        System.arraycopy(data, cursor, dst, off, len)
        cursor += len
    }

    override fun readAt(offset: Long, dst: ByteArray, off: Int, len: Int) {
        if (offset < 0 || len < 0 || len.toLong() > length - offset) throw PsdError(txt(R.string.psd_err_damaged))
        val at = offset.toInt()
        System.arraycopy(data, at, dst, off, len)
        cursor = at + len
    }

    override fun skip(n: Long) {
        pos = cursor.toLong() + n
    }

    override fun u8(): Int {
        need(1)
        return data[cursor++].toInt() and 0xFF
    }

    override fun i16(): Int = u16().toShort().toInt()
    override fun u16(): Int = (u8() shl 8) or u8()
    override fun i32(): Int = (u8() shl 24) or (u8() shl 16) or (u8() shl 8) or u8()
    override fun u32(): Long = i32().toLong() and 0xFFFFFFFFL
    override fun i64(): Long = (i32().toLong() shl 32) or (i32().toLong() and 0xFFFFFFFFL)

    override fun ascii(n: Int): String {
        val buf = ByteArray(n)
        readFully(buf)
        return buf.toString(Charsets.ISO_8859_1)
    }

    override fun close() = Unit
}

private class ChannelRef(val id: Int, val length: Long, var offset: Long = 0L)

private class MaskInfo(val top: Int, val left: Int, val bottom: Int, val right: Int, val defaultColor: Int, val flags: Int) {
    val width: Int get() = (right.toLong() - left.toLong()).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    val height: Int get() = (bottom.toLong() - top.toLong()).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    val disabled: Boolean get() = (flags and 0x02) != 0
    val relative: Boolean get() = (flags and 0x01) != 0
    val inverted: Boolean get() = (flags and 0x04) != 0
}

private class PsdLayerRecord(
    val top: Int,
    val left: Int,
    val bottom: Int,
    val right: Int,
    val channels: List<ChannelRef>,
    val blendKey: String,
    val opacity: Int,
    val clipping: Boolean,
    val visible: Boolean,
    val name: String,
    val sectionType: Int,
    val mask: MaskInfo?,
) {
    val width: Long get() = right.toLong() - left.toLong()
    val height: Long get() = bottom.toLong() - top.toLong()
}

private class AlphaMask(val top: Int, val left: Int, val width: Int, val height: Int, val alpha: ByteArray)

private class PsdReader(
    private val src: PsdSource,
    private val title: String,
    private val mediaDir: File,
    private val fps: Int,
    private val durationMs: Int,
    private val limits: PsdLimits,
    private val onProgress: (Float) -> Unit,
) {
    private val counts = LinkedHashMap<PsdPart, Int>()
    private val mediaList = ArrayList<MediaDeclaration>()
    private val files = ArrayList<File>()
    private var version = 1
    private var headerChannels = 0
    private var docWidth = 0
    private var docHeight = 0
    private var depth = 8
    private var colorMode = 3
    private var docScale = 1.0
    private var canvasW = 0
    private var canvasH = 0
    private var totalDecodedPixels = 0L
    private var totalOutputBytes = 0L
    private var fileSeq = 0
    private val endMs = (durationMs.coerceAtLeast(1) - 1)

    private fun count(part: PsdPart, n: Int = 1) {
        if (n > 0) counts[part] = (counts[part] ?: 0) + n
    }

    private fun readLen(psbWide: Boolean): Long {
        val len = if (psbWide) src.i64() else src.u32()
        if (len < 0) throw PsdError(txt(R.string.psd_err_damaged))
        return len
    }

    private fun psb64Block(key: String): Boolean = version == 2 && key in Psb64Keys

    fun read(): PsdImportResult {
        try {
            val sig = src.ascii(4)
            if (sig != "8BPS") throw PsdError(txt(R.string.psd_err_damaged))
            version = src.u16()
            if (version != 1 && version != 2) throw PsdError(txt(R.string.psd_err_unsupported_version))
            src.skip(6)
            headerChannels = src.u16()
            val h = src.u32()
            val w = src.u32()
            depth = src.u16()
            colorMode = src.u16()
            val maxDoc = if (version == 2) 300_000L else 30_000L
            if (headerChannels !in 1..56 || w !in 1..maxDoc || h !in 1..maxDoc) {
                throw PsdError(txt(R.string.psd_err_damaged))
            }
            if (depth != 8 && depth != 16) {
                throw PsdError(txt(R.string.psd_err_unsupported_depth, depth.toString()))
            }
            if (colorMode != 1 && colorMode != 3 && colorMode != 4) {
                throw PsdError(txt(R.string.psd_err_unsupported_mode))
            }
            docWidth = w.toInt()
            docHeight = h.toInt()
            val maxSide = max(docWidth, docHeight)
            docScale = if (maxSide > limits.maxSide) limits.maxSide.toDouble() / maxSide else 1.0
            if (docScale < 1.0) count(PsdPart.Scaled)
            canvasW = (docWidth * docScale).roundToInt().coerceIn(1, limits.maxSide)
            canvasH = (docHeight * docScale).roundToInt().coerceIn(1, limits.maxSide)

            val colorDataLen = src.u32()
            if (colorDataLen > src.length - src.pos) throw PsdError(txt(R.string.psd_err_damaged))
            src.skip(colorDataLen)

            val resourcesLen = src.u32()
            if (resourcesLen > src.length - src.pos) throw PsdError(txt(R.string.psd_err_damaged))
            src.skip(resourcesLen)

            val lmLen = readLen(version == 2)
            if (lmLen > src.length - src.pos) throw PsdError(txt(R.string.psd_err_damaged))
            val lmEnd = src.pos + lmLen
            val layers = if (lmLen > 0) readLayerSection(lmEnd) else emptyList()
            val imageDataOffset = lmEnd

            onProgress(0.15f)
            mediaDir.mkdirs()
            val nodes = buildLayers(layers).ifEmpty { buildMerged(imageDataOffset) }
            onProgress(1f)
            val root = XmlNode(
                "scene",
                linkedMapOf(
                    "title" to title,
                    "width" to "$canvasW",
                    "height" to "$canvasH",
                    "exportWidth" to "$canvasW",
                    "exportHeight" to "$canvasH",
                    "fps" to "$fps",
                    "bgcolor" to "#00000000",
                    "totalTime" to "$endMs",
                ),
                mediaList.map { it.node } + nodes,
            )
            return PsdImportResult(root, mediaList, files, counts, canvasW, canvasH)
        } catch (e: PsdError) {
            files.forEach { it.delete() }
            throw e
        } catch (e: OutOfMemoryError) {
            files.forEach { it.delete() }
            throw PsdError(txt(R.string.crash_reason_memory))
        } catch (e: IOException) {
            files.forEach { it.delete() }
            throw PsdError(txt(R.string.psd_err_damaged))
        }
    }

    private fun readLayerSection(lmEnd: Long): List<PsdLayerRecord> {
        val liLen = readLen(version == 2)
        if (liLen > lmEnd - src.pos) throw PsdError(txt(R.string.psd_err_damaged))
        val liEnd = src.pos + liLen
        val mainLayers = if (liLen > 0) parseLayerInfo(liEnd) else emptyList()
        src.pos = liEnd
        if (mainLayers.isNotEmpty()) return mainLayers
        if (src.pos + 4 <= lmEnd) {
            val globalMaskLen = src.u32()
            if (globalMaskLen > lmEnd - src.pos) throw PsdError(txt(R.string.psd_err_damaged))
            src.skip(globalMaskLen)
        }
        while (src.pos + 12 <= lmEnd) {
            val sig = src.ascii(4)
            if (sig != "8BIM" && sig != "8B64") break
            val key = src.ascii(4)
            val blockLen = readLen(psb64Block(key))
            if (blockLen > lmEnd - src.pos) throw PsdError(txt(R.string.psd_err_damaged))
            val blockStart = src.pos
            val blockEnd = blockStart + blockLen
            if ((key == "Lr16" || key == "Layr" || key == "Lr32") && blockLen > 2) {
                if (key == "Lr32") throw PsdError(txt(R.string.psd_err_unsupported_depth, "32"))
                val alt = parseLayerInfo(blockEnd)
                if (alt.isNotEmpty()) return alt
            }
            val padded = (blockLen + 3L) and 3L.inv()
            val next = blockStart + padded
            src.pos = if (next <= lmEnd) next else blockEnd
        }
        return emptyList()
    }

    private fun parseLayerInfo(liEnd: Long): List<PsdLayerRecord> {
        if (liEnd - src.pos < 2) return emptyList()
        val rawCount = src.i16()
        val count = abs(rawCount)
        if (count == 0) return emptyList()
        if (count > limits.maxLayers) throw PsdError(txt(R.string.psd_err_too_many_layers, limits.maxLayers.toString()))
        val records = ArrayList<PsdLayerRecord>(count)
        for (i in 0 until count) {
            if (liEnd - src.pos < 18) throw PsdError(txt(R.string.psd_err_damaged))
            val top = src.i32()
            val left = src.i32()
            val bottom = src.i32()
            val right = src.i32()
            val numChannels = src.u16()
            if (numChannels > 64) throw PsdError(txt(R.string.psd_err_damaged))
            val channels = ArrayList<ChannelRef>(numChannels)
            for (c in 0 until numChannels) {
                val id = src.i16()
                val chLen = readLen(version == 2)
                if (chLen > src.length) throw PsdError(txt(R.string.psd_err_damaged))
                channels += ChannelRef(id, chLen)
            }
            if (liEnd - src.pos < 16) throw PsdError(txt(R.string.psd_err_damaged))
            val blendSig = src.ascii(4)
            if (blendSig != "8BIM") throw PsdError(txt(R.string.psd_err_damaged))
            val blendKey = src.ascii(4)
            val opacity = src.u8()
            val clipping = src.u8() != 0
            val flags = src.u8()
            src.u8()
            val extraLen = src.u32()
            if (extraLen > liEnd - src.pos) throw PsdError(txt(R.string.psd_err_damaged))
            val extraEnd = src.pos + extraLen

            val mask = readLayerMask(extraEnd)
            val rangeLen = src.u32()
            if (rangeLen > extraEnd - src.pos) throw PsdError(txt(R.string.psd_err_damaged))
            src.skip(rangeLen)

            val nameLen = src.u8()
            if (nameLen.toLong() > extraEnd - src.pos) throw PsdError(txt(R.string.psd_err_damaged))
            val nameBytes = ByteArray(nameLen)
            src.readFully(nameBytes)
            var name = nameBytes.toString(Charsets.ISO_8859_1)
            val pad = (4 - ((nameLen + 1) % 4)) % 4
            if (pad.toLong() <= extraEnd - src.pos) src.skip(pad.toLong()) else src.pos = extraEnd

            var sectionType = 0
            var effectiveBlend = blendKey
            while (src.pos + 12 <= extraEnd) {
                val sig = src.ascii(4)
                if (sig != "8BIM" && sig != "8B64") break
                val key = src.ascii(4)
                val blockLen = readLen(psb64Block(key))
                if (blockLen > extraEnd - src.pos) throw PsdError(txt(R.string.psd_err_damaged))
                val blockStart = src.pos
                val blockEnd = blockStart + blockLen
                when (key) {
                    "luni" -> if (blockLen >= 4) {
                        val chars = src.u32()
                        val bytesNeed = chars * 2L
                        if (chars <= 4096 && bytesNeed <= blockLen - 4) {
                            val utf16 = ByteArray(bytesNeed.toInt())
                            src.readFully(utf16)
                            val decoded = utf16.toString(Charsets.UTF_16BE).trimEnd('\u0000')
                            if (decoded.isNotEmpty()) name = decoded
                        }
                    }
                    "lsct", "lsdk" -> if (blockLen >= 4) {
                        sectionType = src.i32()
                        if (blockLen >= 12) {
                            val subSig = src.ascii(4)
                            if (subSig == "8BIM") {
                                effectiveBlend = src.ascii(4)
                            }
                        }
                    }
                }
                val evenEnd = blockStart + ((blockLen + 1L) and 1L.inv())
                src.pos = if (evenEnd <= extraEnd) evenEnd else blockEnd
            }
            src.pos = extraEnd
            records += PsdLayerRecord(
                top = top, left = left, bottom = bottom, right = right,
                channels = channels, blendKey = effectiveBlend, opacity = opacity,
                clipping = clipping, visible = (flags and 0x02) == 0,
                name = name.ifBlank { "Layer ${i + 1}" }, sectionType = sectionType, mask = mask,
            )
        }
        for (record in records) {
            for (ch in record.channels) {
                if (ch.length > liEnd - src.pos) throw PsdError(txt(R.string.psd_err_damaged))
                ch.offset = src.pos
                src.skip(ch.length)
            }
        }
        return records
    }

    private fun readLayerMask(extraEnd: Long): MaskInfo? {
        if (extraEnd - src.pos < 4) throw PsdError(txt(R.string.psd_err_damaged))
        val maskLen = src.u32()
        if (maskLen > extraEnd - src.pos) throw PsdError(txt(R.string.psd_err_damaged))
        val maskEnd = src.pos + maskLen
        if (maskLen < 20) {
            src.pos = maskEnd
            return null
        }
        val top = src.i32()
        val left = src.i32()
        val bottom = src.i32()
        val right = src.i32()
        val defaultColor = src.u8()
        val flags = src.u8()
        src.pos = maskEnd
        return MaskInfo(top, left, bottom, right, defaultColor, flags)
    }

    private var groupMasks = emptyList<PsdLayerRecord>()

    private fun masksOfGroups(records: List<PsdLayerRecord>): Map<Int, PsdLayerRecord> {
        val open = ArrayDeque<Int>()
        val out = HashMap<Int, PsdLayerRecord>()
        for ((index, rec) in records.withIndex()) when (rec.sectionType) {
            3 -> open.addLast(index)
            1, 2 -> open.removeLastOrNull()?.let { if (rec.mask?.disabled == false && rec.channels.any { ch -> ch.id == -2 }) out[it] = rec }
        }
        return out
    }

    private fun buildLayers(records: List<PsdLayerRecord>): List<XmlNode> {
        val masks = masksOfGroups(records)
        val maskStack = ArrayDeque<List<PsdLayerRecord>>()
        val stack = ArrayDeque<MutableList<XmlNode>>()
        stack.addLast(ArrayList())
        val baseStack = ArrayDeque<AlphaMask?>()
        baseStack.addLast(null)
        var baseHidden = false
        val total = records.size.coerceAtLeast(1)
        for ((index, rec) in records.withIndex()) {
            onProgress(0.15f + 0.80f * index.toFloat() / total)
            when (rec.sectionType) {
                3 -> {
                    stack.addLast(ArrayList())
                    baseStack.addLast(null)
                    baseHidden = false
                    maskStack.addLast(groupMasks)
                    masks[index]?.let { groupMasks = groupMasks + it; count(PsdPart.Masks) }
                }
                1, 2 -> {
                    if (stack.size > 1) {
                        val children = stack.removeLast()
                        baseStack.removeLast()
                        groupMasks = maskStack.removeLast()
                        if (rec.blendKey == "pass" && children.any { it["blending"] != null }) {
                            if (rec.visible && rec.opacity == 255) {
                                stack.last().addAll(children)
                                baseStack[baseStack.lastIndex] = null
                                baseHidden = false
                                continue
                            }
                            if (rec.visible) count(PsdPart.BlendModes)
                        }
                        val blend = mapBlend(rec.blendKey)
                        val attrs = linkedMapOf(
                            "id" to "${Layer.newId()}",
                            "label" to rec.name,
                            "startTime" to "0",
                            "endTime" to "$endMs",
                        )
                        if (!rec.visible) attrs["hidden"] = "true"
                        if (blend != "normal") attrs["blending"] = blend
                        val trChildren = ArrayList<XmlNode>(2)
                        trChildren += XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(canvasW / 2f, canvasH / 2f, 0f))))
                        if (rec.opacity < 255) trChildren += XmlNode("opacity", mapOf("value" to formatFloats(floatArrayOf(rec.opacity / 255f))))
                        val inner = XmlNode(
                            "scene",
                            linkedMapOf(
                                "title" to "",
                                "width" to "$canvasW",
                                "height" to "$canvasH",
                                "exportWidth" to "$canvasW",
                                "exportHeight" to "$canvasH",
                                "bgcolor" to "#00000000",
                                "totalTime" to "$endMs",
                                "fps" to "$fps",
                                "retime" to "off",
                            ),
                            children,
                        )
                        stack.last().add(XmlNode("embedScene", attrs, listOf(XmlNode("transform", children = trChildren), inner)))
                        count(PsdPart.Groups)
                        if (baseStack.isNotEmpty()) baseStack[baseStack.lastIndex] = null
                        baseHidden = !rec.visible
                    }
                }
                else -> {
                    val currentBase = baseStack.last()
                    val (node, alphaMask) = buildPixelLayer(rec, if (rec.clipping) currentBase else null, rec.visible && !(rec.clipping && baseHidden))
                    if (!rec.clipping) { baseStack[baseStack.lastIndex] = alphaMask; baseHidden = !rec.visible }
                    if (node != null) {
                        stack.last().add(node)
                        count(PsdPart.Layers)
                    }
                }
            }
        }
        while (stack.size > 1) {
            val stray = stack.removeLast()
            baseStack.removeLast()
            stack.last().addAll(stray)
        }
        return stack.removeLast()
    }

    private fun buildPixelLayer(rec: PsdLayerRecord, clipBase: AlphaMask?, visible: Boolean): Pair<XmlNode?, AlphaMask?> {
        val rawW = rec.width
        val rawH = rec.height
        if (rawW <= 0 || rawH <= 0) {
            count(PsdPart.EmptyLayers)
            return null to if (!rec.clipping) AlphaMask(rec.top, rec.left, 0, 0, ByteArray(0)) else null
        }
        if (rawW > limits.maxSide * 4L || rawH > limits.maxSide * 4L || rawW * rawH > limits.maxLayerPixels) {
            count(PsdPart.SkippedLayers)
            return null to null
        }
        val pixels = rawW * rawH
        if (totalDecodedPixels + pixels > limits.maxTotalPixels) {
            count(PsdPart.SkippedLayers)
            return null to null
        }
        totalDecodedPixels += pixels
        val w = rawW.toInt()
        val h = rawH.toInt()
        val byId = rec.channels.associateBy { it.id }
        val colorIds = when (colorMode) {
            1 -> intArrayOf(0)
            3 -> intArrayOf(0, 1, 2)
            else -> intArrayOf(0, 1, 2, 3)
        }
        if (colorIds.any { it !in byId }) {
            count(PsdPart.SkippedLayers)
            return null to null
        }
        val rgba = ByteArray(w * h * 4)
        for (i in 0 until w * h) rgba[i * 4 + 3] = 0xFF.toByte()
        when (colorMode) {
            1 -> {
                decodeChannel(byId.getValue(0), w, h) { y, row ->
                    val base = y * w * 4
                    for (x in 0 until w) {
                        val v = row[x]
                        rgba[base + x * 4] = v
                        rgba[base + x * 4 + 1] = v
                        rgba[base + x * 4 + 2] = v
                    }
                }
            }
            3 -> {
                for (c in 0 until 3) {
                    decodeChannel(byId.getValue(c), w, h) { y, row ->
                        val base = y * w * 4 + c
                        for (x in 0 until w) rgba[base + x * 4] = row[x]
                    }
                }
            }
            4 -> {
                for (c in 0 until 3) {
                    decodeChannel(byId.getValue(c), w, h) { y, row ->
                        val base = y * w * 4 + c
                        for (x in 0 until w) rgba[base + x * 4] = row[x]
                    }
                }
                val k = ByteArray(w * h)
                decodeChannel(byId.getValue(3), w, h) { y, row -> System.arraycopy(row, 0, k, y * w, w) }
                applyBlack(rgba, k)
            }
        }
        byId[-1]?.let { alphaCh ->
            decodeChannel(alphaCh, w, h) { y, row ->
                val base = y * w * 4 + 3
                for (x in 0 until w) rgba[base + x * 4] = row[x]
            }
        }
        val maskRef = byId[-2]
        val maskInfo = rec.mask
        if (maskRef != null && maskInfo != null && !maskInfo.disabled) {
            applyUserMask(rgba, w, h, rec.top, rec.left, maskInfo, maskRef)
            count(PsdPart.Masks)
        }
        for (group in groupMasks) applyUserMask(rgba, w, h, rec.top, rec.left, group.mask!!, group.channels.first { it.id == -2 }, group.top, group.left)
        if (rec.clipping) {
            if (clipBase != null) {
                applyClipBase(rgba, w, h, rec.top, rec.left, clipBase)
                count(PsdPart.Clipped)
            } else {
                count(PsdPart.Unclipped)
            }
        }
        val ownBase = if (!rec.clipping && w.toLong() * h <= MaxClipCachePixels) {
            val alphaCopy = ByteArray(w * h)
            for (i in alphaCopy.indices) alphaCopy[i] = rgba[i * 4 + 3]
            AlphaMask(rec.top, rec.left, w, h, alphaCopy)
        } else null

        val node = saveCroppedLayer(rgba, w, h, rec.top, rec.left, rec.name, rec.opacity, visible, rec.blendKey)
        return node to ownBase
    }

    private fun applyUserMask(rgba: ByteArray, w: Int, h: Int, layerTop: Int, layerLeft: Int, info: MaskInfo, ch: ChannelRef, ownerTop: Int = layerTop, ownerLeft: Int = layerLeft) {
        val mw = info.width
        val mh = info.height
        val maskTop = if (info.relative) ownerTop + info.top else info.top
        val maskLeft = if (info.relative) ownerLeft + info.left else info.left
        val defaultVal = (if (info.inverted) 255 - info.defaultColor else info.defaultColor).coerceIn(0, 255)
        if (mw <= 0 || mh <= 0 || mw.toLong() * mh > limits.maxLayerPixels) {
            if (defaultVal < 255) {
                for (i in 0 until w * h) {
                    val a = rgba[i * 4 + 3].toInt() and 0xFF
                    rgba[i * 4 + 3] = ((a * defaultVal + 127) / 255).toByte()
                }
            }
            return
        }
        val covered = BooleanArray(h)
        decodeChannel(ch, mw, mh) { my, row ->
            val ly = maskTop + my - layerTop
            if (ly !in 0 until h) return@decodeChannel
            covered[ly] = true
            val base = ly * w * 4 + 3
            for (lx in 0 until w) {
                val mx = layerLeft + lx - maskLeft
                val mv = if (mx in 0 until mw) {
                    val raw = row[mx].toInt() and 0xFF
                    if (info.inverted) 255 - raw else raw
                } else defaultVal
                val a = rgba[base + lx * 4].toInt() and 0xFF
                rgba[base + lx * 4] = ((a * mv + 127) / 255).toByte()
            }
        }
        if (defaultVal < 255) {
            for (ly in 0 until h) {
                if (covered[ly]) continue
                val base = ly * w * 4 + 3
                for (lx in 0 until w) {
                    val a = rgba[base + lx * 4].toInt() and 0xFF
                    rgba[base + lx * 4] = ((a * defaultVal + 127) / 255).toByte()
                }
            }
        }
    }

    private fun applyClipBase(rgba: ByteArray, w: Int, h: Int, layerTop: Int, layerLeft: Int, base: AlphaMask) {
        for (ly in 0 until h) {
            val by = layerTop + ly - base.top
            val rowOff = ly * w * 4 + 3
            if (by !in 0 until base.height) {
                for (lx in 0 until w) rgba[rowOff + lx * 4] = 0
                continue
            }
            val bRow = by * base.width
            for (lx in 0 until w) {
                val bx = layerLeft + lx - base.left
                val ba = if (bx in 0 until base.width) base.alpha[bRow + bx].toInt() and 0xFF else 0
                val a = rgba[rowOff + lx * 4].toInt() and 0xFF
                rgba[rowOff + lx * 4] = ((a * ba + 127) / 255).toByte()
            }
        }
    }

    private fun buildMerged(offset: Long): List<XmlNode> {
        if (offset + 2 > src.length) return emptyList()
        src.pos = offset
        val compression = src.u16()
        if (compression !in 0..3) throw PsdError(txt(R.string.psd_err_unsupported_compression, compression.toString()))
        val pixels = docWidth.toLong() * docHeight.toLong()
        if (pixels > limits.maxLayerPixels) throw PsdError(txt(R.string.psd_err_too_many_pixels))
        val w = docWidth
        val h = docHeight
        val neededColor = when (colorMode) { 1 -> 1; 3 -> 3; else -> 4 }
        if (headerChannels < neededColor) throw PsdError(txt(R.string.psd_err_damaged))
        val sampleBytes = depth / 8
        val rowBytesLong = w.toLong() * sampleBytes
        if (rowBytesLong > Int.MAX_VALUE / 4) throw PsdError(txt(R.string.psd_err_too_many_pixels))
        val rowBytes = rowBytesLong.toInt()
        val hasAlpha = headerChannels > neededColor
        val channelsToRead = neededColor + if (hasAlpha) 1 else 0
        val rgba = ByteArray(w * h * 4)
        for (i in 0 until w * h) rgba[i * 4 + 3] = 0xFF.toByte()
        val cmyk = if (colorMode == 4) ByteArray(w * h) else null
        when (compression) {
            0 -> {
                val rawRow = ByteArray(rowBytes)
                val outRow = ByteArray(w)
                for (c in 0 until channelsToRead) {
                    for (y in 0 until h) {
                        src.readFully(rawRow)
                        samplesTo8(rawRow, w, outRow)
                        putMergedRow(rgba, cmyk, colorMode, neededColor, c, y, w, outRow)
                    }
                }
            }
            1 -> {
                val countBytes = if (version == 2) 4 else 2
                val totalRows = headerChannels.toLong() * h.toLong()
                if (totalRows > 2_000_000L || totalRows * countBytes > src.length - src.pos) {
                    throw PsdError(txt(R.string.psd_err_damaged))
                }
                val rowCounts = IntArray(channelsToRead * h)
                val maxPacked = rowBytesLong * 2 + 128
                for (i in 0 until channelsToRead * h) {
                    val rc = if (version == 2) src.u32() else src.u16().toLong()
                    if (rc < 0 || rc > maxPacked) throw PsdError(txt(R.string.psd_err_damaged))
                    rowCounts[i] = rc.toInt()
                }
                val skipExtra = (headerChannels - channelsToRead) * h
                src.skip(skipExtra.toLong() * countBytes)
                var packedBuf = ByteArray(min(maxPacked, 65536L).toInt())
                val rawRow = ByteArray(rowBytes)
                val outRow = ByteArray(w)
                for (c in 0 until channelsToRead) {
                    for (y in 0 until h) {
                        val packedLen = rowCounts[c * h + y]
                        if (packedBuf.size < packedLen) packedBuf = ByteArray(packedLen)
                        src.readFully(packedBuf, 0, packedLen)
                        decodePackBits(packedBuf, packedLen, rawRow, rowBytes)
                        samplesTo8(rawRow, w, outRow)
                        putMergedRow(rgba, cmyk, colorMode, neededColor, c, y, w, outRow)
                    }
                }
            }
            2, 3 -> {
                val dataLen = src.length - src.pos
                val stream = ZipRowReader(src, src.pos, dataLen)
                try {
                    val rawRow = ByteArray(rowBytes)
                    val outRow = ByteArray(w)
                    for (c in 0 until channelsToRead) {
                        for (y in 0 until h) {
                            stream.readFully(rawRow, rowBytes)
                            if (compression == 3) undoPrediction(rawRow, w)
                            samplesTo8(rawRow, w, outRow)
                            putMergedRow(rgba, cmyk, colorMode, neededColor, c, y, w, outRow)
                        }
                    }
                } finally {
                    stream.close()
                }
            }
        }
        if (cmyk != null) applyBlack(rgba, cmyk)
        val node = saveCroppedLayer(rgba, w, h, 0, 0, title.ifBlank { "Image" }, 255, true, "norm") ?: return emptyList()
        count(PsdPart.Merged)
        return listOf(node)
    }

    private fun putMergedRow(rgba: ByteArray, k: ByteArray?, mode: Int, colorCount: Int, ch: Int, y: Int, w: Int, row: ByteArray) {
        if (ch == colorCount) {
            val base = y * w * 4 + 3
            for (x in 0 until w) rgba[base + x * 4] = row[x]
            return
        }
        when (mode) {
            1 -> {
                val base = y * w * 4
                for (x in 0 until w) {
                    val v = row[x]
                    rgba[base + x * 4] = v
                    rgba[base + x * 4 + 1] = v
                    rgba[base + x * 4 + 2] = v
                }
            }
            3 -> {
                val base = y * w * 4 + ch
                for (x in 0 until w) rgba[base + x * 4] = row[x]
            }
            4 -> if (ch < 3) {
                val base = y * w * 4 + ch
                for (x in 0 until w) rgba[base + x * 4] = row[x]
            } else k?.let { System.arraycopy(row, 0, it, y * w, w) }
        }
    }

    private fun decodeChannel(ch: ChannelRef, w: Int, h: Int, onRow: (Int, ByteArray) -> Unit) {
        if (ch.length < 2) throw PsdError(txt(R.string.psd_err_damaged))
        src.pos = ch.offset
        val compression = src.u16()
        if (compression !in 0..3) throw PsdError(txt(R.string.psd_err_unsupported_compression, compression.toString()))
        val sampleBytes = depth / 8
        val rowBytesLong = w.toLong() * sampleBytes
        if (rowBytesLong > Int.MAX_VALUE / 4) throw PsdError(txt(R.string.psd_err_too_many_pixels))
        val rowBytes = rowBytesLong.toInt()
        val dataStart = ch.offset + 2
        val dataLen = ch.length - 2
        val rawRow = ByteArray(rowBytes)
        val outRow = ByteArray(w)
        when (compression) {
            0 -> {
                if (rowBytesLong * h > dataLen) throw PsdError(txt(R.string.psd_err_damaged))
                for (y in 0 until h) {
                    src.readFully(rawRow)
                    samplesTo8(rawRow, w, outRow)
                    onRow(y, outRow)
                }
            }
            1 -> {
                val countBytes = if (version == 2) 4 else 2
                val tableBytes = h.toLong() * countBytes
                if (tableBytes > dataLen) throw PsdError(txt(R.string.psd_err_damaged))
                val counts = IntArray(h)
                val maxPacked = rowBytesLong * 2 + 128
                var totalPacked = 0L
                for (y in 0 until h) {
                    val rc = if (version == 2) src.u32() else src.u16().toLong()
                    if (rc < 0 || rc > maxPacked) throw PsdError(txt(R.string.psd_err_damaged))
                    counts[y] = rc.toInt()
                    totalPacked += rc
                }
                if (tableBytes + totalPacked > dataLen) throw PsdError(txt(R.string.psd_err_damaged))
                var packedBuf = ByteArray(min(maxPacked, 65536L).toInt())
                for (y in 0 until h) {
                    val packedLen = counts[y]
                    if (packedBuf.size < packedLen) packedBuf = ByteArray(packedLen)
                    src.readFully(packedBuf, 0, packedLen)
                    decodePackBits(packedBuf, packedLen, rawRow, rowBytes)
                    samplesTo8(rawRow, w, outRow)
                    onRow(y, outRow)
                }
            }
            2, 3 -> {
                val stream = ZipRowReader(src, dataStart, dataLen)
                try {
                    for (y in 0 until h) {
                        stream.readFully(rawRow, rowBytes)
                        if (compression == 3) undoPrediction(rawRow, w)
                        samplesTo8(rawRow, w, outRow)
                        onRow(y, outRow)
                    }
                } finally {
                    stream.close()
                }
            }
        }
    }

    private fun samplesTo8(raw: ByteArray, w: Int, out: ByteArray) {
        if (depth == 8) {
            System.arraycopy(raw, 0, out, 0, w)
        } else {
            for (x in 0 until w) out[x] = raw[x * 2]
        }
    }

    private fun undoPrediction(raw: ByteArray, w: Int) {
        if (depth == 8) {
            var acc = raw[0].toInt() and 0xFF
            for (x in 1 until w) {
                acc = (acc + (raw[x].toInt() and 0xFF)) and 0xFF
                raw[x] = acc.toByte()
            }
        } else {
            var acc = ((raw[0].toInt() and 0xFF) shl 8) or (raw[1].toInt() and 0xFF)
            for (x in 1 until w) {
                val v = ((raw[x * 2].toInt() and 0xFF) shl 8) or (raw[x * 2 + 1].toInt() and 0xFF)
                acc = (acc + v) and 0xFFFF
                raw[x * 2] = (acc ushr 8).toByte()
                raw[x * 2 + 1] = acc.toByte()
            }
        }
    }

    private fun saveCroppedLayer(
        rgba: ByteArray,
        w: Int,
        h: Int,
        top: Int,
        left: Int,
        name: String,
        opacity: Int,
        visible: Boolean,
        blendKey: String,
    ): XmlNode? {
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            val base = y * w * 4 + 3
            for (x in 0 until w) {
                if (rgba[base + x * 4].toInt() != 0) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) {
            count(PsdPart.EmptyLayers)
            return null
        }
        var cw = maxX - minX + 1
        var ch = maxY - minY + 1
        var cropped = if (cw == w && ch == h) rgba else ByteArray(cw * ch * 4).also { dst ->
            for (y in 0 until ch) {
                System.arraycopy(rgba, ((minY + y) * w + minX) * 4, dst, y * cw * 4, cw * 4)
            }
        }
        val docLeft = left + minX
        val docTop = top + minY
        if (cw > limits.maxSide || ch > limits.maxSide) {
            val fit = limits.maxSide.toDouble() / max(cw, ch)
            val nw = (cw * fit).roundToInt().coerceIn(1, limits.maxSide)
            val nh = (ch * fit).roundToInt().coerceIn(1, limits.maxSide)
            cropped = scaleNearest(cropped, cw, ch, nw, nh)
            cw = nw
            ch = nh
            if (docScale >= 1.0) count(PsdPart.Scaled)
        }
        val encoded = png(cw, ch, cropped)
        totalOutputBytes += encoded.size
        if (totalOutputBytes > limits.maxOutputBytes) throw PsdError(txt(R.string.psd_err_too_large))
        val file = uniquePngFile()
        FileOutputStream(file).use { it.write(encoded) }
        files += file
        val uri = file.toURI().toString()
        mediaList += MediaDeclaration(
            XmlNode(
                "media",
                linkedMapOf(
                    "uri" to uri,
                    "filename" to file.name,
                    "title" to name,
                    "type" to "image/png",
                    "size" to "${encoded.size}",
                    "width" to "$cw",
                    "height" to "$ch",
                ),
            ),
        )
        val blend = mapBlend(blendKey)
        val origCw = maxX - minX + 1
        val origCh = maxY - minY + 1
        val cx = (docLeft + origCw / 2.0) * docScale
        val cy = (docTop + origCh / 2.0) * docScale
        val halfW = origCw * docScale / 2.0
        val halfH = origCh * docScale / 2.0
        val attrs = linkedMapOf(
            "id" to "${Layer.newId()}",
            "label" to name,
            "startTime" to "0",
            "endTime" to "$endMs",
            "fillType" to "media",
            "fillImage" to uri,
            "mediaFillMode" to "stretch",
            "s" to ".rect",
        )
        if (!visible) attrs["hidden"] = "true"
        if (blend != "normal") attrs["blending"] = blend
        val trChildren = ArrayList<XmlNode>(2)
        trChildren += XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(cx.toFloat(), cy.toFloat(), 0f))))
        if (opacity < 255) trChildren += XmlNode("opacity", mapOf("value" to formatFloats(floatArrayOf(opacity / 255f))))
        return XmlNode(
            "shape",
            attrs,
            listOf(
                XmlNode("transform", children = trChildren),
                XmlNode("property", linkedMapOf("name" to "size", "type" to "vec2", "value" to formatFloats(floatArrayOf(halfW.toFloat(), halfH.toFloat())))),
            ),
        )
    }

    private fun uniquePngFile(): File {
        while (true) {
            val candidate = File(mediaDir, "psd-layer-${++fileSeq}.png")
            if (!candidate.exists()) return candidate
        }
    }

    private fun mapBlend(key: String): String {
        val mapped = BlendModes[key]
        if (mapped != null) return mapped
        count(PsdPart.BlendModes)
        return "normal"
    }

    private companion object {
        const val MaxClipCachePixels = 16_000_000L
        val Psb64Keys = setOf("LMsk", "Lr16", "Lr32", "Layr", "Mt16", "Mt32", "Mtrn", "Alph", "FMsk", "lnk2", "FEid", "FXid", "PxSD")
        val BlendModes = mapOf(
            "pass" to "normal",
            "norm" to "normal",
            "mul " to "multiply",
            "scrn" to "screen",
            "over" to "overlay",
            "dark" to "darken",
            "lite" to "lighten",
            "idiv" to "color-burn",
            "div " to "color-dodge",
            "lbrn" to "linear-burn",
            "lddg" to "linear-dodge",
            "dkCl" to "darker-color",
            "lgCl" to "lighter-color",
            "fLit" to "soft-light",
            "sLit" to "soft-light",
            "hLit" to "hard-light",
            "vLit" to "vivid-light",
            "lLit" to "linear-light",
            "pLit" to "pin-light",
            "diff" to "diff",
            "smud" to "exclusion",
            "fsub" to "subtract",
            "fdiv" to "divide",
            "hue " to "hue",
            "sat " to "saturation",
            "colr" to "color",
            "lum " to "luminance",
        )
    }
}

private fun applyBlack(rgba: ByteArray, k: ByteArray) {
    for (i in k.indices) {
        val kv = k[i].toInt() and 0xFF
        for (c in 0 until 3) rgba[i * 4 + c] = (((rgba[i * 4 + c].toInt() and 0xFF) * kv + 127) / 255).toByte()
    }
}

private fun decodePackBits(src: ByteArray, srcLen: Int, dst: ByteArray, dstLen: Int) {
    var i = 0
    var o = 0
    while (o < dstLen) {
        if (i >= srcLen) throw PsdError(txt(R.string.psd_err_damaged))
        val n = src[i++].toInt()
        when {
            n >= 0 -> {
                val count = n + 1
                if (count > srcLen - i || count > dstLen - o) throw PsdError(txt(R.string.psd_err_damaged))
                System.arraycopy(src, i, dst, o, count)
                i += count
                o += count
            }
            n != -128 -> {
                val count = 1 - n
                if (i >= srcLen || count > dstLen - o) throw PsdError(txt(R.string.psd_err_damaged))
                val v = src[i++]
                for (k in 0 until count) dst[o + k] = v
                o += count
            }
        }
    }
}

private fun scaleNearest(src: ByteArray, sw: Int, sh: Int, dw: Int, dh: Int): ByteArray {
    val dst = ByteArray(dw * dh * 4)
    for (y in 0 until dh) {
        val sy = (y.toLong() * sh / dh).toInt().coerceIn(0, sh - 1)
        val sRow = sy * sw * 4
        val dRow = y * dw * 4
        for (x in 0 until dw) {
            val sx = (x.toLong() * sw / dw).toInt().coerceIn(0, sw - 1)
            System.arraycopy(src, sRow + sx * 4, dst, dRow + x * 4, 4)
        }
    }
    return dst
}

private class ZipRowReader(private val src: PsdSource, start: Long, private val totalLen: Long) : Closeable {
    private val inflater = Inflater(false)
    private val chunk = ByteArray(16 * 1024)
    private var offset = start
    private var left = totalLen

    fun readFully(dst: ByteArray, len: Int) {
        var got = 0
        while (got < len) {
            if (inflater.needsInput()) {
                if (left <= 0) throw PsdError(txt(R.string.psd_err_damaged))
                val take = min(left, chunk.size.toLong()).toInt()
                src.readAt(offset, chunk, 0, take)
                offset += take
                left -= take
                inflater.setInput(chunk, 0, take)
            }
            val n = try {
                inflater.inflate(dst, got, len - got)
            } catch (_: DataFormatException) {
                throw PsdError(txt(R.string.psd_err_damaged))
            }
            if (n == 0 && !inflater.needsInput()) {
                throw PsdError(txt(R.string.psd_err_damaged))
            }
            got += n
        }
    }

    override fun close() {
        inflater.end()
    }
}

fun psdLayerGroup(
    result: PsdImportResult,
    title: String,
    host: Scene,
    startTime: Int,
    endTime: Int,
): Layer {
    val span = (endTime - startTime).coerceAtLeast(1)
    val innerEnd = span - 1
    fun retime(node: XmlNode): XmlNode {
        if (node.name in Scene.LAYER_TAGS) {
            val base = node.with("startTime", "0").with("endTime", "$innerEnd")
            return if (base.name == "embedScene") {
                base.copy(children = base.children.map { child ->
                    if (child.name == "scene") child.with("totalTime", "$innerEnd").copy(children = child.children.map(::retime)) else child
                })
            } else base
        }
        return node
    }
    val innerLayers = result.root.children.filter { it.name in Scene.LAYER_TAGS }.map(::retime)
    val scale = min(1.0, min(host.width.toDouble() / result.width.coerceAtLeast(1), host.height.toDouble() / result.height.coerceAtLeast(1)))
    val trChildren = ArrayList<XmlNode>(2)
    trChildren += XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(host.width / 2f, host.height / 2f, 0f))))
    if (scale < 0.9999) trChildren += XmlNode("scale", mapOf("value" to formatFloats(floatArrayOf(scale.toFloat(), scale.toFloat()))))
    val inner = XmlNode(
        "scene",
        linkedMapOf(
            "title" to "",
            "width" to "${result.width}",
            "height" to "${result.height}",
            "exportWidth" to "${result.width}",
            "exportHeight" to "${result.height}",
            "bgcolor" to "#00000000",
            "totalTime" to "$innerEnd",
            "fps" to "${host.fps}",
            "retime" to "off",
        ),
        innerLayers,
    )
    return Layer(
        XmlNode(
            "embedScene",
            linkedMapOf(
                "id" to "${Layer.newId()}",
                "label" to title.ifBlank { "PSD" },
                "startTime" to "$startTime",
                "endTime" to "$endTime",
            ),
            listOf(XmlNode("transform", children = trChildren), inner),
        ),
    )
}
