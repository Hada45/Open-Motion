package app.absentmotion.ai

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.StringRes
import app.absentmotion.R
import app.absentmotion.audio.GainRef
import app.absentmotion.editor.grouped
import app.absentmotion.i18n.AppText
import app.absentmotion.library.openableUri
import app.absentmotion.media.decodePicture
import app.absentmotion.model.Keyframe
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.effects
import app.absentmotion.model.formatFloats
import app.absentmotion.model.withKeyframes
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class DepthLook(@StringRes val title: Int, @StringRes val hint: Int) {
    Gray(R.string.depth_gray, R.string.depth_gray_hint), Heat(R.string.depth_heat, R.string.depth_heat_hint), Move(R.string.depth_move, R.string.depth_move_hint)
}

internal const val DEPTH_SIDE = 392
private const val DEPTH_PICTURE_SIDE = 4096
private const val DEPTH_MEMORY = 2_600_000_000L
private const val NEAR_SPREAD = 6
private const val MOVE_SHARE = 0.03f

internal fun depthInput(argb: IntArray, width: Int, height: Int, side: Int = DEPTH_SIDE): FloatArray {
    val out = FloatArray(3 * side * side)
    for (y in 0 until side) {
        val y0 = (y.toLong() * height / side).toInt()
        val y1 = max(y0 + 1, ((y + 1L) * height / side).toInt()).coerceAtMost(height)
        for (x in 0 until side) {
            val x0 = (x.toLong() * width / side).toInt()
            val x1 = max(x0 + 1, ((x + 1L) * width / side).toInt()).coerceAtMost(width)
            var r = 0
            var g = 0
            var b = 0
            for (sy in y0 until y1) for (sx in x0 until x1) {
                val c = argb[sy * width + sx]
                r += c shr 16 and 255
                g += c shr 8 and 255
                b += c and 255
            }
            val n = (y1 - y0) * (x1 - x0) * 255f
            val at = y * side + x
            out[at] = r / n
            out[side * side + at] = g / n
            out[2 * side * side + at] = b / n
        }
    }
    return out
}

private inline fun slid(source: FloatArray, side: Int, reach: Int, across: Boolean, pick: (FloatArray, Int, Int, Int) -> Float): FloatArray = FloatArray(source.size) { i ->
    val at = if (across) i % side else i / side
    val step = if (across) 1 else side
    pick(source, i + (max(0, at - reach) - at) * step, i + (min(side - 1, at + reach) - at) * step, step)
}

internal fun widenNear(depth: FloatArray, side: Int, reach: Int = NEAR_SPREAD): FloatArray {
    val largest = { d: FloatArray, from: Int, to: Int, step: Int -> var m = 0f; for (i in from..to step step) m = max(m, d[i]); m }
    val mean = { d: FloatArray, from: Int, to: Int, step: Int -> var m = 0f; for (i in from..to step step) m += d[i]; m / ((to - from) / step + 1) }
    return listOf(largest, mean, mean).fold(depth) { d, pick -> slid(slid(d, side, reach, true, pick), side, reach, false, pick) }
}

internal fun depthPicture(depth: FloatArray, colors: FloatArray?, side: Int, argb: IntArray, width: Int, height: Int): IntArray = IntArray(width * height).also { out ->
    for (y in 0 until height) {
        val fy = ((y + 0.5f) * side / height - 0.5f).coerceIn(0f, side - 1f)
        val y0 = min(fy.toInt(), side - 2)
        for (x in 0 until width) {
            val fx = ((x + 0.5f) * side / width - 0.5f).coerceIn(0f, side - 1f)
            val x0 = min(fx.toInt(), side - 2)
            val c = argb[y * width + x]
            var total = 0f
            var value = 0f
            for (k in 0..3) {
                val at = (y0 + (k shr 1)) * side + x0 + (k and 1)
                var weight = (if (k and 1 == 1) fx - x0 else 1 - fx + x0) * (if (k > 1) fy - y0 else 1 - fy + y0) + 1e-4f
                if (colors != null) {
                    val r = colors[at] - (c shr 16 and 255) / 255f
                    val g = colors[side * side + at] - (c shr 8 and 255) / 255f
                    val b = colors[2 * side * side + at] - (c and 255) / 255f
                    weight /= 0.002f + r * r + g * g + b * b
                }
                total += weight
                value += weight * depth[at]
            }
            val v = (value / total * 255 + 0.5f).toInt().coerceIn(0, 255)
            out[y * width + x] = (c and 0xFF000000.toInt()) or v * 0x010101
        }
    }
}

internal class DepthWork(private val soft: Boolean, private val net: suspend (FloatArray) -> FloatArray) : FrameWork {
    private var before: FloatArray? = null
    private var low = 0f
    private var high = 1f

    suspend fun map(argb: IntArray, width: Int, height: Int): IntArray {
        val colors = depthInput(argb, width, height)
        val raw = net(colors)
        val lowest = raw.min()
        val highest = raw.max()
        val last = before
        val cut = last == null || raw.indices.step(7).let { i -> i.sumOf { abs((raw[it] - low) / (high - low) - last[it]).toDouble() } / (raw.size / 7) } > SCENE_CUT
        low = if (cut) lowest else low + (lowest - low) * FOLLOW
        high = max(if (cut) highest else high + (highest - high) * FOLLOW, low + 1e-6f)
        val steady = FloatArray(raw.size) {
            val v = ((raw[it] - low) / (high - low)).coerceIn(0f, 1f)
            if (cut) v else last[it] + (v - last[it]) * (0.35f + 6 * abs(v - last[it])).coerceAtMost(1f)
        }
        before = steady
        return if (soft) depthPicture(widenNear(steady, DEPTH_SIDE), null, DEPTH_SIDE, argb, width, height) else depthPicture(steady, colors, DEPTH_SIDE, argb, width, height)
    }

    override suspend fun frame(pts: Long, argb: IntArray, width: Int, height: Int, emit: suspend (Long, IntArray) -> Unit) = emit(pts, map(argb, width, height))

    private companion object {
        const val SCENE_CUT = 0.2
        const val FOLLOW = 0.1f
    }
}

internal object DepthMap {
    suspend fun run(context: Context, layer: Layer, media: MediaDeclaration, soft: Boolean, progress: AiProgress): AiMedia {
        check(aiRam(context).let { it <= 0 || it >= DEPTH_MEMORY }) { AppText.get(R.string.ai_phone_cannot) }
        progress(0f, AppText.get(R.string.ai_loading_ai_model))
        return AiNet.openStrict(context, AiModel.Depth, AiModel.Depth.param!!, AiModel.Depth.bin).use { net ->
            val work = DepthWork(soft) { net.forward(listOf(Tensor(it, DEPTH_SIDE, DEPTH_SIDE, 3)), 1, DEPTH_SIDE * DEPTH_SIDE)[0].data }
            if (layer.mediaFill!!.video) rewriteVideo(context, VideoJob(layer, media), progress, work) else picture(context, layer.mediaFill!!.uri, media, work)
        }
    }

    private suspend fun picture(context: Context, uri: String, media: MediaDeclaration, work: DepthWork): AiMedia {
        val picture = checkNotNull(decodePicture(context.contentResolver, Uri.parse(openableUri(uri)), DEPTH_PICTURE_SIDE, keepOutOfMemory = true)) { AppText.get(R.string.ai_cannot_decode_image) }
        val width = picture.width
        val height = picture.height
        val pixels = IntArray(width * height).also { picture.getPixels(it, 0, width, 0, 0, width, height) }
        picture.recycle()
        val file = aiFile(context, "png")
        var success = false
        try {
            val result = Bitmap.createBitmap(work.map(pixels, width, height), width, height, Bitmap.Config.ARGB_8888)
            file.outputStream().use { check(result.compress(Bitmap.CompressFormat.PNG, 100, it)) { AppText.get(R.string.ai_cannot_save_image) } }
            result.recycle()
            return aiMedia(context, file, "image/png", mapOf("width" to "$width", "height" to "$height", "orientation" to "${media.orientation}")).also { success = true }
        } finally {
            if (!success) file.delete()
        }
    }
}

internal fun Scene.withDepth(original: Layer, depth: MediaDeclaration, look: DepthLook, name: String, movingName: String): Pair<Scene, Long>? {
    val fill = original.mediaFill ?: return null
    if (layer(original.id) == null) return null
    val mapId = freeLayerId()
    val attribute = if (fill.video) "fillVideo" else "fillImage"
    val titled = listOf(original.label, name).filter { it.isNotBlank() }.joinToString(" - ")
    val kept = original.node.children.filterNot { it.name == AI_TAG || it.name == GainRef.name || it.name == "effect" && it["id"] !in MatteFollowedEffects }
    val heat = if (look == DepthLook.Heat) listOf(XmlNode("effect", linkedMapOf("id" to "absent.gradientmap", "hidden" to "false"))) else emptyList()
    val quiet = if (fill.video) listOf(XmlNode(GainRef.name, mapOf("value" to "0"))) else emptyList()
    val map = original.node.with("id", "$mapId").with("label", titled).with(attribute, depth.uri).let { it.copy(children = kept + quiet + heat) }
    val moving = look == DepthLook.Move
    val at = layers.indexOfFirst { it.id == original.id }
    val above = if (original.node["clippingMask"] == "true") original.id else layers.drop(at + 1).takeWhile { it.node["clippingMask"] == "true" }.lastOrNull()?.id ?: original.id
    val children = node.children.flatMap { child ->
        val id = child["id"].takeIf { child.name in Scene.LAYER_TAGS }
        when {
            moving && id == "${original.id}" -> listOf(map, child.copy(children = child.children + depthMove(width * MOVE_SHARE)))
            !moving && id == "$above" -> listOf(child, map)
            else -> listOf(child)
        }
    }
    val added = Scene(node.copy(children = children)).withMedia(depth)
    if (!moving) return added to mapId
    val groupId = added.freeLayerId()
    return added.grouped(setOf(mapId, original.id), null, groupId, listOf(original.label, movingName).filter { it.isNotBlank() }.joinToString(" - ")) to groupId
}

private fun depthMove(reach: Float): XmlNode {
    fun property(name: String, type: String, value: String) = XmlNode("property", linkedMapOf("name" to name, "type" to type, "value" to value))
    val keys = listOf(Keyframe(0f, formatFloats(floatArrayOf(-reach, 0f))), Keyframe(1f, formatFloats(floatArrayOf(reach, 0f))))
    return XmlNode("effect", linkedMapOf("id" to "absent.displacementmap", "hidden" to "false"), listOf(
        XmlNode("property", linkedMapOf("name" to "offset", "type" to "vec2")).withKeyframes(keys),
        property("xchannel", "float", "3"), property("ychannel", "float", "3"), property("edges", "float", "1"),
        property("fromCenter", "bool", "true"), property("map", "float", "1"),
    ))
}
