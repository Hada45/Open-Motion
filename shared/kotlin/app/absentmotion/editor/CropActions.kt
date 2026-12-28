package app.absentmotion.editor

import app.absentmotion.model.CROP_ID
import app.absentmotion.model.CropBox
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaCrop
import app.absentmotion.model.MediaFillMode
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.cropBox
import app.absentmotion.model.cropIndex
import app.absentmotion.model.withoutKeyframes
import app.absentmotion.model.effects
import app.absentmotion.model.floats
import app.absentmotion.model.formatFloats
import app.absentmotion.model.isKeyframed
import app.absentmotion.model.mediaCrop
import app.absentmotion.model.withCropBox
import app.absentmotion.model.withCropKeyframes
import app.absentmotion.model.withEffect
import app.absentmotion.model.withMediaCrop
import app.absentmotion.model.withNewCrop
import kotlin.math.abs

val Layer.canCrop: Boolean get() = kind !in Uncroppable

private val Uncroppable = setOf("audio", "camera", "nullobj", "model", "light")

private val RealCropShapes = setOf("", ".rect", ".roundrect", ".circle", ".plus", ".stamp")

val Layer.canRealCrop: Boolean
    get() = kind == "shape" && mediaFill != null && node["outlineShape"] == null && shape in RealCropShapes

fun EditorState.activeCropBox(layer: Layer?): CropBox? {
    if (layer == null) return null
    return if (cropPage == 1) realCropBox.takeIf { layer.canRealCrop } else layer.takeIf { it.cropIndex >= 0 }?.cropBox()
}

fun EditorState.openCrop() {
    val layer = selected ?: return
    val index = layer.cropIndex
    var addedNew = false
    if (index < 0) {
        val crop = engine.effects.value.find(CROP_ID)?.takeIf { it.available } ?: return
        editSelected { it.withNewCrop(crop.instance()) }
        addedNew = (selected?.cropIndex ?: -1) >= 0
    } else if (layer.effects[index]["hidden"] == "true") {
        editSelected { it.withEffect(index) { e -> e.with("hidden", null) } }
    }
    cropAddedScene = if (addedNew) scene else null
    playing = false
    keypad = null
    easingOpen = false
    valueCurveOpen = false
    cropAspect = null
    cropPage = 0
    realCropBox = CropBox()
    panel = EditorPanel.Crop
}

fun EditorState.discardUntouchedAddedCrop() {
    val added = cropAddedScene ?: return
    cropAddedScene = null
    forgetEdit(added)
}

fun EditorState.closeRealCrop() {
    discardUntouchedAddedCrop()
    realCropBox = CropBox()
    cropAspect = null
    panel = EditorPanel.Tools
}

fun EditorState.setCrop(box: CropBox, key: Any? = null) {
    val index = selected?.cropIndex?.takeIf { it >= 0 } ?: return
    editSelected(key) { it.withCropBox(index, box) }
}

fun EditorState.toggleCropKeyframes() {
    val index = selected?.cropIndex?.takeIf { it >= 0 } ?: return
    editSelected { it.withCropKeyframes(index) }
}

val EditorState.hasCropKeyframes: Boolean get() {
    val layer = selected ?: return false
    val index = layer.cropIndex.takeIf { it >= 0 } ?: return false
    return layer.effects.getOrNull(index)?.children?.any { it.name == "property" && it.isKeyframed } == true
}

fun EditorState.deleteCropKeyframes() {
    val index = selected?.cropIndex?.takeIf { it >= 0 } ?: return
    editSelected { layer -> layer.withEffect(index) { effect -> effect.copy(children = effect.children.map { if (it.name == "property") it.withoutKeyframes(layer.t) else it }) } }
}

fun uncropped(id: Long, index: Int): (Scene) -> Scene = { scene ->
    scene.update(id) { layer -> layer.withEffect(index) { it.with("hidden", "true") } }
}

private fun Layer.withScaledSize(scaleX: Float, scaleY: Float, halfW: Float, halfH: Float): Layer {
    val old = element(PropRef.shape("size"))
    if (old == null || !old.isKeyframed) return withProp("size", "vec2", halfW, halfH)
    fun scaled(text: String?): String {
        val v = floats(text, floatArrayOf(100f, 100f))
        return formatFloats(floatArrayOf(v[0] * scaleX, v[1] * scaleY))
    }
    val next = (if (old["value"] != null) old.with("value", scaled(old["value"])) else old)
        .copy(children = old.children.map { if (it.name == "kf") it.with("v", scaled(it["v"])) else it })
    return withElement(PropRef.shape("size"), next)
}

private fun Scene.mediaBounds(layer: Layer, hw: Float, hh: Float, crop: MediaCrop): FloatArray {
    val fill = layer.mediaFill!!
    if (fill.mode == MediaFillMode.Stretch) return floatArrayOf(-hw, -hh, hw, hh)
    val record = media(fill.uri)
    val w = (record?.width?.takeIf { it > 0 }?.toFloat() ?: (2f * hw / crop.width)) * crop.width
    val h = (record?.height?.takeIf { it > 0 }?.toFloat() ?: (2f * hh / crop.height)) * crop.height
    val sx = 2f * hw / w.coerceAtLeast(1e-3f)
    val sy = 2f * hh / h.coerceAtLeast(1e-3f)
    val scale = if (fill.mode == MediaFillMode.Fit) minOf(sx, sy) else maxOf(sx, sy)
    val dw = w * scale / 2f
    val dh = h * scale / 2f
    return floatArrayOf(-dw, -dh, dw, dh)
}

internal fun Scene.withRealCrop(id: Long, box: CropBox, timeMs: Int, seenMs: Int = timeMs): Scene {
    val layer = layerAt(id, timeMs)?.takeIf { it.canRealCrop } ?: return this
    val b = box.clamped()
    val size = layer.prop("size")
    val hw = abs(size?.getOrNull(0) ?: 100f).coerceAtLeast(1e-3f)
    val hh = abs(size?.getOrNull(1) ?: 100f).coerceAtLeast(1e-3f)
    val oldCrop = layer.mediaCrop ?: MediaCrop()
    val dst = mediaBounds(layer, hw, hh, oldCrop)
    val dstW = (dst[2] - dst[0]).coerceAtLeast(1e-3f)
    val dstH = (dst[3] - dst[1]).coerceAtLeast(1e-3f)
    val minSpan = CropBox.MIN * 2f
    val maxX0 = (dst[2] - hw * minSpan).coerceAtLeast(dst[0])
    val maxY0 = (dst[3] - hh * minSpan).coerceAtLeast(dst[1])
    val x0 = (-hw + 2f * hw * b.left).coerceIn(dst[0], maxX0)
    val x1 = (hw - 2f * hw * b.right).coerceIn(minOf(dst[2], x0 + hw * minSpan), dst[2])
    val y0 = (-hh + 2f * hh * b.top).coerceIn(dst[1], maxY0)
    val y1 = (hh - 2f * hh * b.bottom).coerceIn(minOf(dst[3], y0 + hh * minSpan), dst[3])
    val newCrop = oldCrop.cropped(
        CropBox(
            (x0 - dst[0]) / dstW,
            (y0 - dst[1]) / dstH,
            (dst[2] - x1) / dstW,
            (dst[3] - y1) / dstH,
        ),
    )
    val newHw = (x1 - x0) / 2f
    val newHh = (y1 - y0) / 2f
    val cx = (x0 + x1) / 2f
    val cy = (y0 + y1) / 2f
    return withOriginShifted(id, cx, cy, seenMs) { current ->
        current.withMediaCrop(newCrop).withScaledSize(newHw / hw, newHh / hh, newHw, newHh)
    }
}

internal fun Scene.withoutRealCrop(id: Long, timeMs: Int, seenMs: Int = timeMs): Scene {
    val layer = layerAt(id, timeMs)?.takeIf { it.canRealCrop } ?: return this
    val oldCrop = layer.mediaCrop ?: return this
    val size = layer.prop("size")
    val hw = abs(size?.getOrNull(0) ?: 100f).coerceAtLeast(1e-3f)
    val hh = abs(size?.getOrNull(1) ?: 100f).coerceAtLeast(1e-3f)
    val scaleX = 1f / oldCrop.width.coerceAtLeast(CropBox.MIN)
    val scaleY = 1f / oldCrop.height.coerceAtLeast(CropBox.MIN)
    val fullHw = hw * scaleX
    val fullHh = hh * scaleY
    val dx = fullHw * (1f - oldCrop.left - oldCrop.right)
    val dy = fullHh * (1f - oldCrop.top - oldCrop.bottom)
    return withOriginShifted(id, dx, dy, seenMs) { current ->
        current.withMediaCrop(null).withScaledSize(scaleX, scaleY, fullHw, fullHh)
    }
}

fun EditorState.applyRealCrop(box: CropBox) {
    val layer = selected ?: return
    if (!layer.canRealCrop) return
    val b = box.clamped()
    if (b.left <= 0f && b.top <= 0f && b.right <= 0f && b.bottom <= 0f) return
    discardUntouchedAddedCrop()
    edit { it.withRealCrop(layer.id, b, sampleMs, timeMs) }
    realCropBox = CropBox()
    cropAspect = null
}

fun EditorState.resetRealCrop() {
    val layer = selected ?: return
    cropAspect = null
    realCropBox = CropBox()
    if (!layer.canRealCrop || layer.mediaCrop == null) return
    discardUntouchedAddedCrop()
    edit { it.withoutRealCrop(layer.id, sampleMs, timeMs) }
}
