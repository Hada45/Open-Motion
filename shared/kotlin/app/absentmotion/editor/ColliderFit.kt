package app.absentmotion.editor

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import app.absentmotion.model.COLLIDER_EFFECT
import app.absentmotion.model.Layer
import app.absentmotion.model.Pt
import app.absentmotion.model.XmlNode
import app.absentmotion.model.effectProperty
import app.absentmotion.model.effects
import app.absentmotion.model.finiteFloat
import app.absentmotion.model.formatFloats
import app.absentmotion.model.valueAt
import app.absentmotion.model.withEffect
import app.absentmotion.model.withEffectProperty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

private const val MaxFitPoints = 24

private fun turn(a: Pt, b: Pt, c: Pt): Double = (b.x - a.x).toDouble() * (c.y - a.y) - (b.y - a.y).toDouble() * (c.x - a.x)

internal fun simplifiedHull(points: List<Pt>, most: Int = MaxFitPoints): List<Pt> {
    val sorted = points.distinct().sortedWith(compareBy<Pt> { it.x }.thenBy { it.y })
    if (sorted.size < 3) return emptyList()
    fun half(input: List<Pt>): List<Pt> {
        val out = ArrayList<Pt>()
        for (p in input) {
            while (out.size >= 2 && turn(out[out.size - 2], out.last(), p) <= 1e-9) out.removeAt(out.lastIndex)
            out += p
        }
        return out.dropLast(1)
    }
    val hull = (half(sorted) + half(sorted.asReversed())).toMutableList()
    while (hull.size > most) hull.removeAt(hull.indices.minByOrNull { i -> abs(turn(hull[(i + hull.size - 1) % hull.size], hull[i], hull[(i + 1) % hull.size])) }!!)
    return hull
}

internal fun alphaHull(width: Int, height: Int, alpha: (Int, Int) -> Int): List<Pt> {
    val edge = ArrayList<Pt>()
    for (y in 0 until height) {
        val first = (0 until width).firstOrNull { alpha(it, y) > 25 } ?: continue
        val last = (width - 1 downTo first).first { alpha(it, y) > 25 }
        for (px in listOf(first, last + 1)) for (py in listOf(y, y + 1)) edge += Pt(px * 2f / width - 1, py * 2f / height - 1)
    }
    return simplifiedHull(edge)
}

private fun pictureHull(context: Context, uri: String): List<Pt>? = runCatching {
    val target = Uri.parse(uri)
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(target)?.use { BitmapFactory.decodeStream(it, null, options) }
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    val sample = generateSequence(1) { it * 2 }.first { maxOf(options.outWidth, options.outHeight) / it <= 256 }
    val bitmap = context.contentResolver.openInputStream(target)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
    try {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        alphaHull(bitmap.width, bitmap.height) { x, y -> pixels[y * bitmap.width + x] ushr 24 }.takeIf { it.size >= 3 }
    } finally {
        bitmap.recycle()
    }
}.getOrNull()

internal fun Layer.fitOutline(context: Context, timeMs: Int, fps: Int): String? {
    val size = prop("size")
    val w = abs(size?.getOrNull(0) ?: 1f).coerceAtLeast(1f)
    val h = abs(size?.getOrNull(1) ?: 1f).coerceAtLeast(1f)
    val picture = mediaFill?.takeIf { !it.video }?.let { pictureHull(context, it.uri) }?.map { Pt(it.x * w, it.y * h) }
    val points = picture ?: simplifiedHull(outlinePoints(this, timeMs, fps) ?: return null)
    if (points.size < 3) return null
    return formatFloats(floatArrayOf(if (size == null) 0f else w, if (size == null) 0f else h) + points.flatMap { listOf(it.x, it.y) })
}

internal fun XmlNode.fittedOutline(layer: Layer, t: Float): FloatArray? {
    if (effectProperty("fit")?.valueAt(t) != "true") return null
    val values = effectProperty("outline")?.valueAt(0f)?.split(',')?.map { it.trim().finiteFloat() ?: return null } ?: return null
    if (values.size < 8 || values.size % 2 != 0 || values.size > 2 + 4 * MaxFitPoints) return null
    val size = layer.prop("size")
    val sx = if (values[0] > 0f && size != null) abs(size[0]) / values[0] else 1f
    val sy = if (values[1] > 0f && size != null && size.size > 1) abs(size[1]) / values[1] else 1f
    return FloatArray(values.size - 2) { i -> values[i + 2] * if (i % 2 == 0) sx else sy }
}

internal suspend fun EditorState.fitCollider(context: Context, layerId: Long, index: Int) {
    val layer = scene.layer(layerId) ?: return
    val ms = sampleMs
    val outline = withContext(Dispatchers.IO) { layer.at(ms, scene.fps).fitOutline(context, ms, scene.fps) }
    edit { s ->
        s.update(layerId, ms) { l ->
            if (l.effects.getOrNull(index)?.get("id") != COLLIDER_EFFECT) l else l.withEffect(index) { effect ->
                val on = effect.withEffectProperty("fit", "bool", "true", l.t, l.snap)
                if (outline == null) on else on.withEffectProperty("outline", "text", outline, l.t, l.snap)
            }
        }
    }
}

internal fun Place.unplaced(worldX: Float, worldY: Float): Pair<Float, Float> {
    val a = Math.toRadians(rot.toDouble())
    val dx = worldX - x
    val dy = worldY - y
    return ((dx * kotlin.math.cos(a) + dy * kotlin.math.sin(a)) / sx + px).toFloat() to ((-dx * kotlin.math.sin(a) + dy * kotlin.math.cos(a)) / sy + py).toFloat()
}
