package app.absentmotion.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import app.absentmotion.R
import app.absentmotion.i18n.AppText
import app.absentmotion.library.openableUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal class SplitCandidate(val logits: FloatArray, val mask: BooleanArray, val score: Float, val area: Int, val loose: Boolean = false)

internal class SplitPlan(val labels: IntArray, val parts: List<SplitCandidate>, val background: Boolean)

internal class SplitPart(val name: String, val file: File, val thumb: Bitmap, val share: Float, val background: Boolean)

internal class SplitPreview(val width: Int, val height: Int, val source: IntArray, val partIndex: ByteArray) {
    fun turned(degrees: Int): SplitPreview {
        val quarters = Math.floorMod(degrees / 90, 4)
        if (quarters == 0 || width <= 0 || height <= 0) return this
        val nextSource = IntArray(source.size)
        val nextParts = ByteArray(partIndex.size)
        for (y in 0 until height) for (x in 0 until width) {
            val dst = when (quarters) {
                1 -> x * height + (height - 1 - y)
                2 -> (height - 1 - y) * width + (width - 1 - x)
                else -> (width - 1 - x) * height + y
            }
            val src = y * width + x
            nextSource[dst] = source[src]
            nextParts[dst] = partIndex[src]
        }
        val nw = if (quarters == 2) width else height
        val nh = if (quarters == 2) height else width
        return SplitPreview(nw, nh, nextSource, nextParts)
    }

    fun partAt(u: Float, v: Float): Int? {
        if (width <= 0 || height <= 0 || u.isNaN() || v.isNaN() || u !in 0f..1f || v !in 0f..1f) return null
        val x = (u * width).toInt().coerceIn(0, width - 1)
        val y = (v * height).toInt().coerceIn(0, height - 1)
        val p = partIndex[y * width + x].toInt()
        return p.takeIf { it >= 0 }
    }

    fun overviewPixels(keep: Set<Int>, strokePx: Int = max(1, min(width, height) / 360)): IntArray {
        val out = IntArray(width * height)
        val stroke = strokePx.coerceAtLeast(1)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val i = row + x
                val src = source[i]
                val a = src ushr 24
                val r = (src ushr 16) and 0xFF
                val g = (src ushr 8) and 0xFF
                val b = src and 0xFF
                val p = partIndex[i].toInt()
                if (p < 0 || p !in keep) {
                    val v = ((0.299f * r + 0.587f * g + 0.114f * b) * 0.42f).roundToInt().coerceIn(0, 255)
                    out[i] = (a shl 24) or (v shl 16) or (v shl 8) or v
                } else {
                    val edge = isPartEdge(x, y, p, stroke)
                    val tint = SPLIT_PART_TINTS[p % SPLIT_PART_TINTS.size]
                    val mix = if (edge) 0.88f else 0.28f
                    val inv = 1f - mix
                    val nr = (r * inv + ((tint ushr 16) and 0xFF) * mix).roundToInt().coerceIn(0, 255)
                    val ng = (g * inv + ((tint ushr 8) and 0xFF) * mix).roundToInt().coerceIn(0, 255)
                    val nb = (b * inv + (tint and 0xFF) * mix).roundToInt().coerceIn(0, 255)
                    out[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
                }
            }
        }
        return out
    }

    private fun isPartEdge(x: Int, y: Int, part: Int, stroke: Int): Boolean {
        for (d in 1..stroke) {
            if (x - d >= 0 && partIndex[y * width + (x - d)].toInt() != part) return true
            if (x + d < width && partIndex[y * width + (x + d)].toInt() != part) return true
            if (y - d >= 0 && partIndex[(y - d) * width + x].toInt() != part) return true
            if (y + d < height && partIndex[(y + d) * width + x].toInt() != part) return true
        }
        if (stroke > 1) {
            if (x > 0 && y > 0 && partIndex[(y - 1) * width + (x - 1)].toInt() != part) return true
            if (x + 1 < width && y > 0 && partIndex[(y - 1) * width + (x + 1)].toInt() != part) return true
            if (x > 0 && y + 1 < height && partIndex[(y + 1) * width + (x - 1)].toInt() != part) return true
            if (x + 1 < width && y + 1 < height && partIndex[(y + 1) * width + (x + 1)].toInt() != part) return true
        }
        return false
    }

    fun partPixels(selected: Int): IntArray {
        val out = IntArray(width * height)
        for (i in out.indices) {
            val src = source[i]
            if (partIndex[i].toInt() == selected) {
                out[i] = src
            } else {
                val faintA = ((src ushr 24) * 0.14f).roundToInt().coerceIn(0, 255)
                out[i] = (faintA shl 24) or (src and 0x00FFFFFF)
            }
        }
        return out
    }
}

internal class SplitResult(val parts: List<SplitPart>, val width: Int, val height: Int, val folder: File, val preview: SplitPreview? = null, val source: IntArray? = null) {
    fun discard() { folder.deleteRecursively() }
}

private class SplitEditStep(
    val indices: IntArray,
    val oldOwner: ByteArray,
    val oldAlpha: ByteArray,
    val newOwner: ByteArray,
    val newAlpha: ByteArray,
)

internal class SplitEditSession private constructor(
    val result: SplitResult?,
    val partIndex: Int,
    private val partCount: Int,
    private val backgroundPart: Int,
    val rotation: Int,
    val width: Int,
    val height: Int,
    val source: IntArray,
    val owner: ByteArray,
    val alpha: ByteArray,
    val displayWidth: Int,
    val displayHeight: Int,
) {
    private val eraseTarget: Byte = if (backgroundPart >= 0 && partIndex != backgroundPart) backgroundPart.toByte() else (-1).toByte()
    private val tint = SPLIT_PART_TINTS[partIndex % SPLIT_PART_TINTS.size]
    private val undoStack = ArrayList<SplitEditStep>()
    private val redoStack = ArrayList<SplitEditStep>()
    private val strokeStamp = ShortArray(width * height)
    private var stampId = 1
    private var touchedSize = 0
    private var touchedIndices = IntArray(4096)
    private var touchedOldOwner = ByteArray(4096)
    private var touchedOldAlpha = ByteArray(4096)
    val displayPixels = IntArray(displayWidth * displayHeight)

    init {
        refreshDisplay(0, 0, width - 1, height - 1)
    }

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun beginStroke() {
        touchedSize = 0
        if (stampId == Short.MAX_VALUE.toInt()) {
            strokeStamp.fill(0)
            stampId = 1
        } else {
            stampId++
        }
    }

    private fun recordPixel(i: Int) {
        val tag = stampId.toShort()
        if (strokeStamp[i] == tag) return
        strokeStamp[i] = tag
        if (touchedSize == touchedIndices.size) {
            val cap = touchedSize * 2
            touchedIndices = touchedIndices.copyOf(cap)
            touchedOldOwner = touchedOldOwner.copyOf(cap)
            touchedOldAlpha = touchedOldAlpha.copyOf(cap)
        }
        touchedIndices[touchedSize] = i
        touchedOldOwner[touchedSize] = owner[i]
        touchedOldAlpha[touchedSize] = alpha[i]
        touchedSize++
    }

    fun paintSegment(viewU0: Float, viewV0: Float, viewU1: Float, viewV1: Float, brushSize: Float, add: Boolean) {
        val (fu0, fv0) = viewToFrame(viewU0, viewV0, rotation)
        val (fu1, fv1) = viewToFrame(viewU1, viewV1, rotation)
        paintFrameSegment(fu0, fv0, fu1, fv1, brushSize, add)
    }

    internal fun paintFrameSegment(u0: Float, v0: Float, u1: Float, v1: Float, brushSize: Float, add: Boolean) {
        if (width <= 0 || height <= 0) return
        val unit = min(width, height).toFloat()
        val r = (brushSize * unit * 0.5f).coerceAtLeast(1.5f)
        val feather = max(1.5f, min(r * 0.25f, max(3f, featherPixels(width, height) * 1.5f)))
        val ax = u0 * width
        val ay = v0 * height
        val bx = u1 * width
        val by = v1 * height
        val x0 = max(0, (min(ax, bx) - r - 1f).toInt())
        val x1 = min(width - 1, (max(ax, bx) + r + 1f).toInt())
        val y0 = max(0, (min(ay, by) - r - 1f).toInt())
        val y1 = min(height - 1, (max(ay, by) + r + 1f).toInt())
        if (x0 > x1 || y0 > y1) return
        val dx = bx - ax
        val dy = by - ay
        val length = dx * dx + dy * dy
        val r2 = r * r
        val partByte = partIndex.toByte()
        var changed = false
        for (y in y0..y1) {
            val row = y * width
            for (x in x0..x1) {
                val px = x + 0.5f - ax
                val py = y + 0.5f - ay
                val s = if (length == 0f) 0f else ((px * dx + py * dy) / length).coerceIn(0f, 1f)
                val ex = px - s * dx
                val ey = py - s * dy
                val d2 = ex * ex + ey * ey
                if (d2 > r2) continue
                val dist = kotlin.math.sqrt(d2)
                val rawT = ((r - dist) / feather).coerceIn(0f, 1f)
                val smooth = rawT * rawT * (3f - 2f * rawT)
                val i = row + x
                val srcA = source[i] ushr 24
                if (srcA <= 0) continue
                val curOwner = owner[i].toInt()
                val curAlpha = alpha[i].toInt() and 0xFF
                if (add) {
                    val targetAlpha = (smooth * srcA).roundToInt().coerceIn(0, srcA)
                    if (curOwner == partIndex) {
                        if (targetAlpha > curAlpha) {
                            recordPixel(i)
                            alpha[i] = targetAlpha.toByte()
                            changed = true
                        }
                    } else if (rawT >= 0.08f && targetAlpha >= 16) {
                        recordPixel(i)
                        owner[i] = partByte
                        alpha[i] = targetAlpha.toByte()
                        changed = true
                    }
                } else if (curOwner == partIndex) {
                    if (rawT >= 0.5f) {
                        val targetAlpha = if (eraseTarget >= 0) srcA else 0
                        if (owner[i] != eraseTarget || curAlpha != targetAlpha) {
                            recordPixel(i)
                            owner[i] = eraseTarget
                            alpha[i] = targetAlpha.toByte()
                            changed = true
                        }
                    } else if (rawT > 0f) {
                        val edgeFactor = (1f - rawT * 2f).coerceIn(0f, 1f)
                        val edgeSmooth = edgeFactor * edgeFactor * (3f - 2f * edgeFactor)
                        val targetAlpha = min(curAlpha, (edgeSmooth * srcA).roundToInt())
                        if (targetAlpha < curAlpha) {
                            recordPixel(i)
                            alpha[i] = targetAlpha.toByte()
                            changed = true
                        }
                    }
                }
            }
        }
        if (changed) refreshDisplay(x0, y0, x1, y1)
    }

    fun finishStroke() {
        if (touchedSize == 0) return
        val n = touchedSize
        val indices = touchedIndices.copyOf(n)
        val oldO = touchedOldOwner.copyOf(n)
        val oldA = touchedOldAlpha.copyOf(n)
        val newO = ByteArray(n) { k -> owner[indices[k]] }
        val newA = ByteArray(n) { k -> alpha[indices[k]] }
        redoStack.clear()
        undoStack += SplitEditStep(indices, oldO, oldA, newO, newA)
        while (undoStack.size > MAX_UNDO_STEPS || undoStack.size > 1 && undoStack.sumOf { it.indices.size * 8L } > MAX_UNDO_BYTES) undoStack.removeAt(0)
        touchedSize = 0
    }

    fun abortStroke() {
        if (touchedSize == 0) return
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (k in 0 until touchedSize) {
            val i = touchedIndices[k]
            owner[i] = touchedOldOwner[k]
            alpha[i] = touchedOldAlpha[k]
            val x = i % width
            val y = i / width
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        touchedSize = 0
        if (maxX >= minX) refreshDisplay(minX, minY, maxX, maxY)
    }

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        val step = undoStack.removeAt(undoStack.lastIndex)
        applyStep(step.indices, step.oldOwner, step.oldAlpha)
        redoStack += step
        return true
    }

    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        val step = redoStack.removeAt(redoStack.lastIndex)
        applyStep(step.indices, step.newOwner, step.newAlpha)
        undoStack += step
        return true
    }

    private fun applyStep(indices: IntArray, owners: ByteArray, alphas: ByteArray) {
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (k in indices.indices) {
            val i = indices[k]
            owner[i] = owners[k]
            alpha[i] = alphas[k]
            val x = i % width
            val y = i / width
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        if (maxX >= minX) refreshDisplay(minX, minY, maxX, maxY)
    }

    private fun refreshDisplay(rx0: Int, ry0: Int, rx1: Int, ry1: Int) {
        if (width <= 0 || height <= 0 || displayWidth <= 0 || displayHeight <= 0) return
        val quarters = Math.floorMod(rotation / 90, 4)
        val stroke = max(1, min(width, height) / 360)
        val pad = stroke + 1
        val fx0 = max(0, rx0 - pad)
        val fx1 = min(width - 1, rx1 + pad)
        val fy0 = max(0, ry0 - pad)
        val fy1 = min(height - 1, ry1 + pad)
        val dxRange: IntRange
        val dyRange: IntRange
        if (fx0 == 0 && fx1 == width - 1 && fy0 == 0 && fy1 == height - 1) {
            dxRange = 0 until displayWidth
            dyRange = 0 until displayHeight
        } else {
            val corners = listOf(
                frameToViewPoint(fx0.toFloat() / width, fy0.toFloat() / height, quarters),
                frameToViewPoint((fx1 + 1f) / width, fy0.toFloat() / height, quarters),
                frameToViewPoint(fx0.toFloat() / width, (fy1 + 1f) / height, quarters),
                frameToViewPoint((fx1 + 1f) / width, (fy1 + 1f) / height, quarters),
            )
            val dMinX = max(0, (corners.minOf { it.first } * displayWidth).toInt() - 1)
            val dMaxX = min(displayWidth - 1, kotlin.math.ceil(corners.maxOf { it.first } * displayWidth).toInt() + 1)
            val dMinY = max(0, (corners.minOf { it.second } * displayHeight).toInt() - 1)
            val dMaxY = min(displayHeight - 1, kotlin.math.ceil(corners.maxOf { it.second } * displayHeight).toInt() + 1)
            dxRange = dMinX..dMaxX
            dyRange = dMinY..dMaxY
        }
        val tr = (tint ushr 16) and 0xFF
        val tg = (tint ushr 8) and 0xFF
        val tb = tint and 0xFF
        for (dy in dyRange) {
            val vy = (dy + 0.5f) / displayHeight
            val dRow = dy * displayWidth
            for (dx in dxRange) {
                val vx = (dx + 0.5f) / displayWidth
                val (fu, fv) = viewToFrame(vx, vy, quarters * 90)
                val fx = min(width - 1, max(0, (fu * width).toInt()))
                val fy = min(height - 1, max(0, (fv * height).toInt()))
                val fi = fy * width + fx
                val src = source[fi]
                val r = (src ushr 16) and 0xFF
                val g = (src ushr 8) and 0xFF
                val b = src and 0xFF
                val a = alpha[fi].toInt() and 0xFF
                val o = owner[fi].toInt()
                if (o == partIndex) {
                    val edge = isOwnedEdge(fx, fy, stroke)
                    val mix = if (edge) 0.90f else 0.30f
                    val inv = 1f - mix
                    val nr = (r * inv + tr * mix).roundToInt().coerceIn(0, 255)
                    val ng = (g * inv + tg * mix).roundToInt().coerceIn(0, 255)
                    val nb = (b * inv + tb * mix).roundToInt().coerceIn(0, 255)
                    displayPixels[dRow + dx] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
                } else {
                    val v = ((0.299f * r + 0.587f * g + 0.114f * b) * 0.65f).roundToInt().coerceIn(0, 255)
                    val baseA = if (o >= 0) a else (src ushr 24)
                    val faintA = (baseA * 0.28f).roundToInt().coerceIn(0, 255)
                    displayPixels[dRow + dx] = (faintA shl 24) or (v shl 16) or (v shl 8) or v
                }
            }
        }
    }

    private fun isOwnedEdge(x: Int, y: Int, stroke: Int): Boolean {
        for (d in 1..stroke) {
            if (x - d >= 0 && owner[y * width + (x - d)].toInt() != partIndex) return true
            if (x + d < width && owner[y * width + (x + d)].toInt() != partIndex) return true
            if (y - d >= 0 && owner[(y - d) * width + x].toInt() != partIndex) return true
            if (y + d < height && owner[(y + d) * width + x].toInt() != partIndex) return true
        }
        return false
    }

    fun commit(): SplitResult {
        val current = checkNotNull(result)
        val count = IntArray(current.parts.size)
        for (i in owner.indices) {
            val o = owner[i].toInt()
            if (o in count.indices && (alpha[i].toInt() and 0xFF) > 0) count[o]++
        }
        val total = max(1, width * height).toFloat()
        current.folder.mkdirs()
        val updatedParts = current.parts.mapIndexed { n, old ->
            val pixels = IntArray(width * height) { i ->
                if (owner[i].toInt() == n) {
                    val a = alpha[i].toInt() and 0xFF
                    if (a == 0) 0 else (a shl 24) or (source[i] and 0x00FFFFFF)
                } else 0
            }
            val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
            try {
                app.absentmotion.library.writeFileAtomically(old.file, sync = false) { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
            SplitPart(old.name, old.file, SplitLayers.thumb(pixels, width, height), count[n] / total, old.background)
        }
        val scale = min(1f, PREVIEW_SIDE.toFloat() / max(1, max(width, height)))
        val pw = max(1, (width * scale).roundToInt())
        val ph = max(1, (height * scale).roundToInt())
        val prevSource = IntArray(pw * ph)
        val prevIndex = ByteArray(pw * ph)
        for (py in 0 until ph) {
            val sy = min(height - 1, ((py + 0.5f) / scale).toInt())
            val srcRow = sy * width
            val dstRow = py * pw
            for (px in 0 until pw) {
                val sx = min(width - 1, ((px + 0.5f) / scale).toInt())
                val si = srcRow + sx
                val a = alpha[si].toInt() and 0xFF
                val o = owner[si].toInt()
                prevSource[dstRow + px] = (a shl 24) or (source[si] and 0x00FFFFFF)
                prevIndex[dstRow + px] = if (o in updatedParts.indices && a > 0) o.toByte() else -1
            }
        }
        return SplitResult(updatedParts, width, height, current.folder, SplitPreview(pw, ph, prevSource, prevIndex), source)
    }

    companion object {
        private const val MAX_UNDO_STEPS = 40
        private const val MAX_UNDO_BYTES = 64L shl 20

        private fun frameToViewPoint(u: Float, v: Float, quarters: Int): Pair<Float, Float> = when (quarters) {
            1 -> 1f - v to u
            2 -> 1f - u to 1f - v
            3 -> v to 1f - u
            else -> u to v
        }

        fun forPreview(preview: SplitPreview, partIndex: Int, partCount: Int, backgroundPart: Int, rotation: Int = 0): SplitEditSession {
            val w = preview.width
            val h = preview.height
            val source = IntArray(w * h) { i -> (0xFF shl 24) or (preview.source[i] and 0x00FFFFFF) }
            val owner = preview.partIndex.copyOf()
            val alpha = ByteArray(w * h) { i -> if (owner[i] >= 0) ((preview.source[i] ushr 24).takeIf { it > 0 } ?: 255).toByte() else 0 }
            return create(null, partIndex, partCount, backgroundPart, rotation, w, h, source, owner, alpha)
        }

        fun open(result: SplitResult, rotation: Int, partIndex: Int): SplitEditSession {
            val preview = result.preview
            val cachedSource = result.source
            val hasFiles = result.parts.any { it.file.isFile }
            val bg = result.parts.indexOfFirst { it.background }
            if (hasFiles && result.width > 0 && result.height > 0) {
                val w = result.width
                val h = result.height
                val source = cachedSource?.takeIf { it.size == w * h }?.copyOf() ?: IntArray(w * h)
                val owner = ByteArray(w * h) { -1 }
                val alpha = ByteArray(w * h)
                val layer = IntArray(w * h)
                for (p in result.parts.indices) {
                    val bmp = BitmapFactory.decodeFile(result.parts[p].file.path) ?: continue
                    val scaled = if (bmp.width != w || bmp.height != h) Bitmap.createScaledBitmap(bmp, w, h, true).also { bmp.recycle() } else bmp
                    scaled.getPixels(layer, 0, w, 0, 0, w, h)
                    scaled.recycle()
                    for (i in layer.indices) {
                        val px = layer[i]
                        val a = px ushr 24
                        if (a > 0 && (owner[i] < 0 || a > (alpha[i].toInt() and 0xFF))) {
                            owner[i] = p.toByte()
                            alpha[i] = a.toByte()
                            if (cachedSource == null) source[i] = (0xFF shl 24) or (px and 0x00FFFFFF)
                        }
                    }
                }
                if (cachedSource == null && preview != null && preview.width > 0 && preview.height > 0) {
                    for (y in 0 until h) {
                        val py = min(preview.height - 1, y * preview.height / h)
                        for (x in 0 until w) {
                            val i = y * w + x
                            if ((source[i] ushr 24) == 0) {
                                val px = min(preview.width - 1, x * preview.width / w)
                                source[i] = (0xFF shl 24) or (preview.source[py * preview.width + px] and 0x00FFFFFF)
                            }
                        }
                    }
                }
                return create(result, partIndex, result.parts.size, bg, rotation, w, h, source, owner, alpha)
            }
            val p = preview ?: SplitLayers.buildPreview(result)
            val w = p.width
            val h = p.height
            val source = IntArray(w * h) { i -> (0xFF shl 24) or (p.source[i] and 0x00FFFFFF) }
            val owner = p.partIndex.copyOf()
            val alpha = ByteArray(w * h) { i -> if (owner[i] >= 0) ((p.source[i] ushr 24).takeIf { it > 0 } ?: 255).toByte() else 0 }
            return create(result, partIndex, result.parts.size, bg, rotation, w, h, source, owner, alpha)
        }

        private fun create(result: SplitResult?, partIndex: Int, partCount: Int, backgroundPart: Int, rotation: Int, w: Int, h: Int, source: IntArray, owner: ByteArray, alpha: ByteArray): SplitEditSession {
            val quarters = Math.floorMod(rotation / 90, 4)
            val vw = if (quarters % 2 == 1) h else w
            val vh = if (quarters % 2 == 1) w else h
            val scale = min(1f, PREVIEW_SIDE.toFloat() / max(1, max(vw, vh)))
            val dw = max(1, (vw * scale).roundToInt())
            val dh = max(1, (vh * scale).roundToInt())
            return SplitEditSession(result, partIndex, partCount, backgroundPart, rotation, w, h, source, owner, alpha, dw, dh)
        }
    }
}

internal object SplitLayers {
    const val SIDE = 1024
    const val LOW = 256
    const val MAX_SIDE = 2048
    const val MAX_PARTS = 12
    private const val EMBED = 64
    private const val CHANNELS = 256
    private val Mean = floatArrayOf(123.675f, 116.28f, 103.53f)
    private val Std = floatArrayOf(58.395f, 57.12f, 57.375f)

    val model: AiModel get() = AiModel.SplitParts

    fun grid(attempt: Int): Int = if (attempt % 2 == 0) 10 else 12

    fun points(validW: Float, validH: Float, attempt: Int): List<Pair<Float, Float>> {
        val n = grid(attempt)
        val shift = if (attempt % 3 == 2) 0.25f else 0.5f
        return List(n * n) { i -> ((i % n + shift) / n * validW) to ((i / n + shift) / n * validH) }
    }

    fun decode(context: Context, uri: String): Triple<IntArray, Int, Int> {
        val resolver = context.contentResolver
        val source = Uri.parse(openableUri(uri))
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        check(bounds.outWidth > 0 && bounds.outHeight > 0) { AppText.get(R.string.library_err_unsupported_type) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val decoded = resolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, options) } ?: error(AppText.get(R.string.library_err_unsupported_type))
        val scale = min(1f, MAX_SIDE.toFloat() / max(decoded.width, decoded.height))
        val bitmap = if (scale < 1f) Bitmap.createScaledBitmap(decoded, max(1, (decoded.width * scale).roundToInt()), max(1, (decoded.height * scale).roundToInt()), true).also { decoded.recycle() } else decoded
        return try {
            Triple(IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }, bitmap.width, bitmap.height)
        } finally {
            bitmap.recycle()
        }
    }

    fun input(argb: IntArray, width: Int, height: Int): Pair<FloatArray, Pair<Int, Int>> {
        val scale = SIDE.toFloat() / max(width, height)
        val rw = max(1, (width * scale).roundToInt())
        val rh = max(1, (height * scale).roundToInt())
        val plane = SIDE * SIDE
        val out = FloatArray(plane * 3)
        for (y in 0 until rh) {
            val sy = ((y + 0.5f) / scale - 0.5f).coerceIn(0f, height - 1f)
            val y0 = sy.toInt()
            val y1 = min(y0 + 1, height - 1)
            val fy = sy - y0
            for (x in 0 until rw) {
                val sx = ((x + 0.5f) / scale - 0.5f).coerceIn(0f, width - 1f)
                val x0 = sx.toInt()
                val x1 = min(x0 + 1, width - 1)
                val fx = sx - x0
                val a = argb[y0 * width + x0]; val b = argb[y0 * width + x1]; val c = argb[y1 * width + x0]; val d = argb[y1 * width + x1]
                for (k in 0 until 3) {
                    val shift = 16 - k * 8
                    val top = ((a shr shift) and 0xFF) * (1 - fx) + ((b shr shift) and 0xFF) * fx
                    val bottom = ((c shr shift) and 0xFF) * (1 - fx) + ((d shr shift) and 0xFF) * fx
                    out[k * plane + y * SIDE + x] = (top * (1 - fy) + bottom * fy - Mean[k]) / Std[k]
                }
            }
        }
        return out to (rw to rh)
    }

    fun candidates(logits: FloatArray, scores: FloatArray, masks: Int, validW: Int, validH: Int, loose: Boolean = false): List<SplitCandidate> {
        val plane = LOW * LOW
        val total = validW * validH
        return (0 until masks).mapNotNull { k ->
            val slice = logits.copyOfRange(k * plane, (k + 1) * plane)
            var wide = 0
            var tight = 0
            var area = 0
            val mask = BooleanArray(plane)
            for (y in 0 until validH) for (x in 0 until validW) {
                val v = slice[y * LOW + x]
                if (v > -1f) wide++
                if (v > 1f) tight++
                if (v > 0f) { area++; mask[y * LOW + x] = true }
            }
            val stability = if (wide == 0) 0f else tight.toFloat() / wide
            val iou = scores.getOrElse(k) { 0f }
            if (iou < (if (loose) 0.65f else 0.86f) || stability < (if (loose) 0.75f else 0.9f) || area < total * 0.004f || area > total * 0.95f) null
            else SplitCandidate(slice, mask, iou * stability, area, loose)
        }
    }

    fun plan(found: List<SplitCandidate>, validW: Int, validH: Int, maxParts: Int = MAX_PARTS, minShare: Float = 0.015f, clear: BooleanArray = BooleanArray(LOW * LOW)): SplitPlan {
        val total = validW * validH
        val kept = ArrayList<SplitCandidate>()
        for (c in found.sortedByDescending { it.score }) {
            if (kept.none { overlap(it.mask, c.mask) > 0.75f }) kept += c
        }
        val labels = IntArray(LOW * LOW) { -1 }
        val parts = ArrayList<SplitCandidate>()
        for (c in kept.filter { c -> c.area >= total * minShare && c.area <= total * 0.85f && c.mask.indices.count { c.mask[it] && clear[it] } < c.area / 2 }.sortedWith(compareBy({ it.loose }, { it.area }))) {
            if (parts.size >= maxParts) break
            val open = BooleanArray(labels.size) { c.mask[it] && labels[it] < 0 }
            val free = open.count { it }
            if (free < c.area * 0.6f || free < total * minShare) continue
            val index = parts.size
            val own = if (free < c.area) solid(open, validW, validH, max(1, total / 500)).takeIf { s -> s.any { it } } ?: open else open
            for (i in own.indices) if (own[i]) labels[i] = index
            parts += c
        }
        if (parts.isNotEmpty()) {
            val rest = solid(BooleanArray(labels.size) { labels[it] < 0 && !clear[it] }, validW, validH, max(1, (total * minShare).toInt()))
            fill(labels, validW, validH, if (rest.count { it } >= total * 0.05f) rest else BooleanArray(labels.size))
        }
        val background = (0 until validH).any { y -> (0 until validW).any { x -> labels[y * LOW + x] < 0 } }
        return SplitPlan(labels, parts, background)
    }

    internal fun overlap(a: BooleanArray, b: BooleanArray): Float {
        var both = 0
        var either = 0
        for (i in a.indices) {
            if (a[i] && b[i]) both++
            if (a[i] || b[i]) either++
        }
        return if (either == 0) 0f else both.toFloat() / either
    }

    internal fun depth(open: BooleanArray, validW: Int, validH: Int, outside: Int): IntArray {
        val out = IntArray(open.size) { if (open[it]) LOW else 0 }
        fun at(x: Int, y: Int) = if (x in 0 until validW && y in 0 until validH) out[y * LOW + x] else outside
        for (y in 0 until validH) for (x in 0 until validW) {
            val i = y * LOW + x
            if (out[i] > 0) out[i] = minOf(out[i], 1 + minOf(minOf(at(x - 1, y), at(x, y - 1)), minOf(at(x - 1, y - 1), at(x + 1, y - 1))))
        }
        for (y in validH - 1 downTo 0) for (x in validW - 1 downTo 0) {
            val i = y * LOW + x
            if (out[i] > 0) out[i] = minOf(out[i], 1 + minOf(minOf(at(x + 1, y), at(x, y + 1)), minOf(at(x + 1, y + 1), at(x - 1, y + 1))))
        }
        return out
    }

    internal fun solid(open: BooleanArray, validW: Int, validH: Int, least: Int): BooleanArray {
        val depth = depth(open, validW, validH, LOW)
        val solid = BooleanArray(open.size)
        for (y in 0 until validH) for (x in 0 until validW) if (depth[y * LOW + x] > SPLIT_THIN) {
            for (ny in max(0, y - SPLIT_THIN)..min(validH - 1, y + SPLIT_THIN)) for (nx in max(0, x - SPLIT_THIN)..min(validW - 1, x + SPLIT_THIN)) {
                if (open[ny * LOW + nx]) solid[ny * LOW + nx] = true
            }
        }
        val seen = BooleanArray(open.size)
        val queue = IntArray(open.size)
        for (start in solid.indices) {
            if (!solid[start] || seen[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            while (head < tail) {
                val i = queue[head++]
                val x = i % LOW
                for (n in intArrayOf(if (x > 0) i - 1 else -1, if (x < LOW - 1) i + 1 else -1, i - LOW, i + LOW)) {
                    if (n in solid.indices && solid[n] && !seen[n]) { seen[n] = true; queue[tail++] = n }
                }
            }
            if (tail < least) for (k in 0 until tail) solid[queue[k]] = false
        }
        return solid
    }

    internal fun gaps(labels: IntArray, clear: BooleanArray, validW: Int, validH: Int, most: Int = 16): List<Pair<Int, Int>> {
        val open = BooleanArray(labels.size) { labels[it] < 0 && !clear[it] }
        val out = ArrayList<Pair<Int, Int>>()
        while (out.size < most) {
            val depth = depth(open, validW, validH, 0)
            var best = -1
            for (y in 0 until validH) for (x in 0 until validW) if (best < 0 || depth[y * LOW + x] > depth[best]) best = y * LOW + x
            if (best < 0 || depth[best] < SPLIT_GAP) break
            val reach = min(depth[best], LOW / 8)
            val px = best % LOW
            val py = best / LOW
            out += px to py
            for (y in max(0, py - reach)..min(validH - 1, py + reach)) for (x in max(0, px - reach)..min(validW - 1, px + reach)) open[y * LOW + x] = false
        }
        return out
    }

    private fun fill(labels: IntArray, validW: Int, validH: Int, keep: BooleanArray) {
        val queue = IntArray(labels.size)
        var head = 0
        var tail = 0
        for (i in labels.indices) if (labels[i] >= 0) queue[tail++] = i
        while (head < tail) {
            val i = queue[head++]
            val x = i % LOW
            val y = i / LOW
            for (n in intArrayOf(if (x > 0) i - 1 else -1, if (x < validW - 1) i + 1 else -1, i - LOW, if (y < validH - 1) i + LOW else -1)) {
                if (n >= 0 && labels[n] < 0 && !keep[n]) { labels[n] = labels[i]; queue[tail++] = n }
            }
        }
    }

    fun fullLabels(plan: SplitPlan, width: Int, height: Int, validW: Float, validH: Float): ByteArray {
        val out = ByteArray(width * height)
        val sx = validW / SIDE * LOW / width
        val sy = validH / SIDE * LOW / height
        val maxX = (validW / SIDE * LOW).roundToInt().coerceIn(1, LOW) - 1
        val maxY = (validH / SIDE * LOW).roundToInt().coerceIn(1, LOW) - 1
        for (y in 0 until height) {
            val ly = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, maxY.toFloat())
            val y0 = ly.toInt()
            val y1 = min(y0 + 1, maxY)
            val fy = ly - y0
            for (x in 0 until width) {
                val lx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, maxX.toFloat())
                val x0 = lx.toInt()
                val x1 = min(x0 + 1, maxX)
                val fx = lx - x0
                var best = -1
                var bestValue = 0f
                var nearBackground = false
                for (corner in 0 until 4) {
                    val label = plan.labels[(if (corner < 2) y0 else y1) * LOW + if (corner % 2 == 0) x0 else x1]
                    if (label < 0) { nearBackground = true; continue }
                    val l = plan.parts[label].logits
                    val v = (l[y0 * LOW + x0] * (1 - fx) + l[y0 * LOW + x1] * fx) * (1 - fy) + (l[y1 * LOW + x0] * (1 - fx) + l[y1 * LOW + x1] * fx) * fy
                    if (best < 0 || v > bestValue) { best = label; bestValue = v }
                }
                out[y * width + x] = (if (best < 0 || nearBackground && bestValue <= 0f) 0 else best + 1).toByte()
            }
        }
        return out
    }

    internal fun refineLabels(labels: ByteArray, argb: IntArray, width: Int, height: Int): ByteArray {
        if (width < 3 || height < 3 || labels.size != width * height || argb.size != labels.size) return labels
        val n = width * height
        var cur = labels.copyOf()
        var next = labels.copyOf()
        val boundary = BooleanArray(n)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val i = row + x
                val c = cur[i]
                if ((x > 0 && cur[i - 1] != c) || (x + 1 < width && cur[i + 1] != c) ||
                    (y > 0 && cur[i - width] != c) || (y + 1 < height && cur[i + width] != c)
                ) {
                    val y0 = max(0, y - 2)
                    val y1 = min(height - 1, y + 2)
                    val x0 = max(0, x - 2)
                    val x1 = min(width - 1, x + 2)
                    for (ny in y0..y1) {
                        val nrow = ny * width
                        for (nx in x0..x1) boundary[nrow + nx] = true
                    }
                }
            }
        }
        val active = IntArray(boundary.count { it }).also { arr ->
            var k = 0
            for (i in 0 until n) if (boundary[i]) arr[k++] = i
        }
        if (active.isEmpty()) return cur
        val weights = FloatArray(MAX_PARTS + 2)
        val spatial = FloatArray(25) { idx ->
            val dy = idx / 5 - 2
            val dx = idx % 5 - 2
            kotlin.math.exp(-(dx * dx + dy * dy) / 6f)
        }
        repeat(2) {
            for (i in active) {
                val y = i / width
                val x = i - y * width
                val p = argb[i]
                val r0 = (p ushr 16) and 0xFF
                val g0 = (p ushr 8) and 0xFF
                val b0 = p and 0xFF
                weights.fill(0f)
                val y0 = max(0, y - 2)
                val y1 = min(height - 1, y + 2)
                val x0 = max(0, x - 2)
                val x1 = min(width - 1, x + 2)
                for (ny in y0..y1) {
                    val nrow = ny * width
                    val sRow = (ny - y + 2) * 5 + (2 - x)
                    for (nx in x0..x1) {
                        val j = nrow + nx
                        val lbl = cur[j].toInt() and 0xFF
                        if (lbl >= weights.size) continue
                        val q = argb[j]
                        val dr = ((q ushr 16) and 0xFF) - r0
                        val dg = ((q ushr 8) and 0xFF) - g0
                        val db = (q and 0xFF) - b0
                        val d2 = dr * dr + dg * dg + db * db
                        val w = spatial[sRow + nx] * kotlin.math.exp(-d2 / 1450f)
                        weights[lbl] += w
                    }
                }
                var bestLbl = cur[i].toInt() and 0xFF
                var bestW = -1f
                for (l in weights.indices) {
                    if (weights[l] > bestW) {
                        bestW = weights[l]
                        bestLbl = l
                    }
                }
                next[i] = bestLbl.toByte()
            }
            val tmp = cur
            cur = next
            next = tmp
        }
        System.arraycopy(cur, 0, next, 0, n)
        for (i in active) {
            val y = i / width
            val x = i - y * width
            if (x == 0 || y == 0 || x == width - 1 || y == height - 1) continue
            val center = cur[i]
            var same = 0
            for (dy in -1..1) {
                val nrow = (y + dy) * width
                for (dx in -1..1) {
                    if (cur[nrow + x + dx] == center) same++
                }
            }
            if (same <= 2) {
                weights.fill(0f)
                for (dy in -1..1) {
                    val nrow = (y + dy) * width
                    for (dx in -1..1) {
                        val lbl = cur[nrow + x + dx].toInt() and 0xFF
                        if (lbl < weights.size && lbl != (center.toInt() and 0xFF)) weights[lbl] += 1f
                    }
                }
                var bestLbl = center.toInt() and 0xFF
                var bestCount = 0f
                for (l in weights.indices) if (weights[l] > bestCount) { bestCount = weights[l]; bestLbl = l }
                next[i] = bestLbl.toByte()
            }
        }
        return next
    }

    private fun overGrey(p: Int): Int {
        val a = p ushr 24
        if (a == 255) return p
        fun ch(shift: Int) = (((p shr shift) and 0xFF) * a + 128 * (255 - a)) / 255
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun clear(argb: IntArray, width: Int, height: Int, validW: Int, validH: Int): BooleanArray = BooleanArray(LOW * LOW) { i ->
        val x = i % LOW
        val y = i / LOW
        x < validW && y < validH && argb[min(height - 1, y * height / validH) * width + min(width - 1, x * width / validW)] ushr 24 == 0
    }

    suspend fun run(context: Context, uri: String, attempt: Int, progress: suspend (Float) -> Unit): SplitResult = withContext(Dispatchers.Default) {
        if (!model.installed(context) && !withContext(Dispatchers.IO) { BundledModels.install(context, model) }) model.download(context) { }
        val (argb, width, height) = withContext(Dispatchers.IO) { decode(context, uri) }
        val (tensor, valid) = input(IntArray(argb.size) { overGrey(argb[it]) }, width, height)
        val (rw, rh) = valid
        val validW = ((rw.toFloat() / SIDE) * LOW).roundToInt().coerceIn(1, LOW)
        val validH = ((rh.toFloat() / SIDE) * LOW).roundToInt().coerceIn(1, LOW)
        val clear = clear(argb, width, height, validW, validH)
        val found = ArrayList<SplitCandidate>()
        val embedding = AiNet.openStrict(context, model, ENCODER_PARAM, ENCODER_BIN).use { encoder ->
            encoder.forward(listOf(Tensor(tensor, SIDE, SIDE, 3)), 1, CHANNELS * EMBED * EMBED).single()
        }
        progress(0.25f)
        suspend fun ask(decoder: AiNet, x: Float, y: Float, loose: Boolean) {
            val out = decoder.forward(listOf(embedding, Tensor(floatArrayOf(x, y), 2)), 2, 3 * LOW * LOW + 8)
            val (masks, scores) = if (out[0].w == LOW) out[0] to out[1] else out[1] to out[0]
            for (c in candidates(masks.data, scores.data, masks.c, validW, validH, loose)) keep(found, c)
        }
        AiNet.openStrict(context, model, DECODER_PARAM, DECODER_BIN).use { decoder ->
            val points = points(rw.toFloat(), rh.toFloat(), attempt)
            points.forEachIndexed { i, (px, py) ->
                coroutineContext.ensureActive()
                ask(decoder, px, py, false)
                progress(0.25f + 0.5f * (i + 1) / points.size)
            }
            val gaps = gaps(plan(found, validW, validH, clear = clear).labels, clear, validW, validH)
            gaps.forEachIndexed { i, (x, y) ->
                coroutineContext.ensureActive()
                ask(decoder, (x + 0.5f) * SIDE / LOW, (y + 0.5f) * SIDE / LOW, true)
                progress(0.75f + 0.1f * (i + 1) / gaps.size)
            }
        }
        val plan = plan(found, validW, validH, clear = clear)
        val labels = refineLabels(fullLabels(plan, width, height, rw.toFloat(), rh.toFloat()), argb, width, height)
        val folder = File(context.cacheDir, "split-${System.nanoTime()}").apply { mkdirs() }
        try {
            parts(context, plan, labels, argb, width, height, folder, progress)
        } catch (t: Throwable) {
            folder.deleteRecursively()
            throw t
        }
    }

    fun keep(found: MutableList<SplitCandidate>, c: SplitCandidate) {
        val same = found.indexOfFirst { kotlin.math.abs(it.area - c.area) <= maxOf(it.area, c.area) / 4 && overlap(it.mask, c.mask) > 0.75f }
        if (same < 0) found += c else if (found[same].score < c.score) found[same] = c
    }

    private suspend fun parts(context: Context, plan: SplitPlan, labels: ByteArray, argb: IntArray, width: Int, height: Int, folder: File, progress: suspend (Float) -> Unit): SplitResult {
        val named = order(plan, labels, width, height, argb)
        val numbered = named.any { it.background }
        val parts = named.mapIndexed { n, ordered ->
            coroutineContext.ensureActive()
            val label = ordered.label
            val share = ordered.share
            val background = ordered.background
            val name = if (background) AppText.get(R.string.split_part_background) else AppText.get(R.string.split_part_n, if (numbered) n else n + 1)
            val file = File(folder, "part-$n.png")
            val pixels = IntArray(width * height) { i -> if (labels[i].toInt() == label) argb[i] else 0 }
            val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
            try {
                withContext(Dispatchers.IO) { file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
            } finally {
                bitmap.recycle()
            }
            progress(0.85f + 0.15f * (n + 1) / named.size)
            SplitPart(name, file, thumb(pixels, width, height), share, background)
        }
        return SplitResult(parts, width, height, folder, previewData(named, labels, argb, width, height), argb)
    }

    internal fun previewData(named: List<Ordered>, labels: ByteArray, argb: IntArray, width: Int, height: Int): SplitPreview {
        val maxLabel = named.maxOfOrNull { it.label } ?: 0
        val labelToPart = ByteArray(maxLabel + 1) { -1 }
        named.forEachIndexed { n, ordered -> labelToPart[ordered.label] = n.toByte() }
        val scale = min(1f, PREVIEW_SIDE.toFloat() / max(1, max(width, height)))
        val pw = max(1, (width * scale).roundToInt())
        val ph = max(1, (height * scale).roundToInt())
        val source = IntArray(pw * ph)
        val partIndex = ByteArray(pw * ph)
        for (py in 0 until ph) {
            val sy = min(height - 1, ((py + 0.5f) / scale).toInt())
            val srcRow = sy * width
            val dstRow = py * pw
            for (px in 0 until pw) {
                val sx = min(width - 1, ((px + 0.5f) / scale).toInt())
                val si = srcRow + sx
                source[dstRow + px] = argb[si]
                val l = labels[si].toInt()
                partIndex[dstRow + px] = if (l in labelToPart.indices && argb[si] ushr 24 != 0) labelToPart[l] else -1
            }
        }
        return SplitPreview(pw, ph, source, partIndex)
    }

    class Ordered(val label: Int, val share: Float, val background: Boolean)

    fun order(plan: SplitPlan, labels: ByteArray, width: Int, height: Int, argb: IntArray? = null): List<Ordered> {
        val count = IntArray(plan.parts.size + 1)
        val sumY = LongArray(plan.parts.size + 1)
        val sumX = LongArray(plan.parts.size + 1)
        val border = IntArray(plan.parts.size + 1)
        for (y in 0 until height) for (x in 0 until width) {
            if (argb != null && argb[y * width + x] ushr 24 == 0) continue
            val l = labels[y * width + x].toInt()
            count[l]++; sumY[l] += y.toLong(); sumX[l] += x.toLong()
            if (x == 0 || y == 0 || x == width - 1 || y == height - 1) border[l]++
        }
        val total = count.sum().coerceAtLeast(1).toFloat()
        val cutout = total < width * height * 0.95f
        val edge = 2 * (width + height) - 4
        val widest = border.indices.filter { count[it] > 0 }.maxByOrNull { border[it] }
        val background = widest?.takeIf { border[it] >= edge * 0.3f } ?: 0.takeIf { count[0] > 0 && !cutout }
        val rest = (0..plan.parts.size).filter { count[it] > 0 && it != background }
            .sortedWith(compareBy({ (sumY[it] / count[it]) / max(1, height / 6) }, { sumX[it] / count[it] }))
            .map { Ordered(it, count[it] / total, false) }
        return listOfNotNull(background?.let { Ordered(it, count[it] / total, true) }) + rest
    }

    internal fun thumb(pixels: IntArray, width: Int, height: Int): Bitmap {
        var left = width; var top = height; var right = -1; var bottom = -1
        for (y in 0 until height) for (x in 0 until width) if (pixels[y * width + x] ushr 24 != 0) {
            if (x < left) left = x
            if (x > right) right = x
            if (y < top) top = y
            if (y > bottom) bottom = y
        }
        if (right < 0) return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val w = right - left + 1
        val h = bottom - top + 1
        val scale = min(1f, 160f / max(w, h))
        val tw = max(1, (w * scale).roundToInt())
        val th = max(1, (h * scale).roundToInt())
        val out = IntArray(tw * th) { i ->
            val x = left + min(w - 1, ((i % tw + 0.5f) / scale).toInt())
            val y = top + min(h - 1, ((i / tw + 0.5f) / scale).toInt())
            pixels[y * width + x]
        }
        return Bitmap.createBitmap(out, tw, th, Bitmap.Config.ARGB_8888)
    }

    fun buildPreview(result: SplitResult): SplitPreview {
        result.preview?.let { return it }
        val scale = min(1f, PREVIEW_SIDE.toFloat() / max(1, max(result.width, result.height)))
        val pw = max(1, (result.width * scale).roundToInt())
        val ph = max(1, (result.height * scale).roundToInt())
        val source = IntArray(pw * ph)
        val partIndex = ByteArray(pw * ph) { -1 }
        val layer = IntArray(pw * ph)
        for (i in result.parts.indices) {
            val decoded = BitmapFactory.decodeFile(result.parts[i].file.path) ?: continue
            val small = if (decoded.width != pw || decoded.height != ph) Bitmap.createScaledBitmap(decoded, pw, ph, true).also { decoded.recycle() } else decoded
            small.getPixels(layer, 0, pw, 0, 0, pw, ph)
            small.recycle()
            for (p in layer.indices) {
                val px = layer[p]
                val a = px ushr 24
                if (a > 0) {
                    if (partIndex[p] < 0 || a >= 128) partIndex[p] = i.toByte()
                    source[p] = if (a == 255) px else over(px, source[p])
                }
            }
        }
        return SplitPreview(pw, ph, source, partIndex)
    }

    fun preview(parts: List<SplitPart>, keep: Set<Int>, width: Int, height: Int, out: File): File {
        val scale = min(1f, 1024f / max(width, height))
        val w = max(1, (width * scale).roundToInt())
        val h = max(1, (height * scale).roundToInt())
        val pixels = IntArray(w * h)
        for (i in parts.indices) {
            if (i !in keep) continue
            val decoded = BitmapFactory.decodeFile(parts[i].file.path) ?: continue
            val small = if (decoded.width != w || decoded.height != h) Bitmap.createScaledBitmap(decoded, w, h, true).also { decoded.recycle() } else decoded
            val layer = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
            small.recycle()
            for (p in layer.indices) {
                val a = layer[p] ushr 24
                if (a == 255) pixels[p] = layer[p]
                else if (a > 0) pixels[p] = over(layer[p], pixels[p])
            }
        }
        val bitmap = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        try { out.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { bitmap.recycle() }
        return out
    }

    private fun over(top: Int, bottom: Int): Int {
        val a = (top ushr 24) / 255f
        val b = (bottom ushr 24) / 255f
        val outA = a + b * (1 - a)
        if (outA <= 0f) return 0
        fun ch(shift: Int) = ((((top shr shift) and 0xFF) * a + ((bottom shr shift) and 0xFF) * b * (1 - a)) / outA).roundToInt().coerceIn(0, 255)
        return ((outA * 255).roundToInt() shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}

private const val SPLIT_THIN = 2
private const val SPLIT_GAP = 7
internal const val PREVIEW_SIDE = 1024
internal val SPLIT_PART_TINTS = intArrayOf(
    0xFF3B82F6.toInt(),
    0xFFFF5A36.toInt(),
    0xFF10B981.toInt(),
    0xFFF59E0B.toInt(),
    0xFF8B5CF6.toInt(),
    0xFFEC4899.toInt(),
    0xFF06B6D4.toInt(),
    0xFF84CC16.toInt(),
    0xFFF97316.toInt(),
    0xFF6366F1.toInt(),
    0xFF14B8A6.toInt(),
    0xFFE11D48.toInt(),
    0xFF0EA5E9.toInt(),
)
internal const val ENCODER_PARAM = "mobilesam_encoder.param"
internal const val ENCODER_BIN = "mobilesam_encoder.bin"
internal const val DECODER_PARAM = "mobilesam_decoder.param"
internal const val DECODER_BIN = "mobilesam_decoder.bin"
