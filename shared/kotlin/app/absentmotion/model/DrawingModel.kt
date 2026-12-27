package app.absentmotion.model

import java.util.Locale
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

enum class DrawTool(val xml: String) {
    Pen("pen"), Brush("brush"), Fill("fill"), Eraser("eraser");

    companion object {
        fun of(text: String?): DrawTool = entries.firstOrNull { it.xml.equals(text, ignoreCase = true) } ?: Pen
    }
}

data class StrokePoint(val x: Float, val y: Float, val pressure: Float)

data class BrushLook(
    val brush: String, val minSize: Float = 0f, val curve: Float = 1f, val spacing: Float = 0f,
    val flow: Float = 1f, val fade: Float = 0f, val grain: Float = 0f, val grainSize: Float = 1f,
    val tip: String? = null, val texture: String? = null,
) {
    fun size(pressure: Float) = minSize + (1f - minSize) * pressure.coerceIn(0f, 1f).pow(curve)

    val coverage: Float get() = if (spacing > 0f) (1f - (1f - flow).pow(0.6f / spacing)).coerceIn(flow, 1f) else flow
}

enum class BrushPreset(val look: BrushLook?, val hardness: Float) {
    Classic(null, 1f),
    DigitalPen(BrushLook("digitalPen", minSize = 0.25f), 1f),
    Hard(BrushLook("hard", minSize = 1f), 1f),
    Soft(BrushLook("soft", minSize = 0.6f, spacing = 0.08f, flow = 0.3f, fade = 0.6f), 0f),
    Airbrush(BrushLook("airbrush", minSize = 1f, spacing = 0.04f, flow = 0.05f, fade = 0.8f), 0f),
    DipPen(BrushLook("dipPen", minSize = 0.05f, curve = 1.8f), 1f),
    FeltTip(BrushLook("feltTip", minSize = 0.9f, flow = 0.75f), 0.9f),
    Pencil(BrushLook("pencil", minSize = 0.6f, spacing = 0.08f, flow = 0.55f, fade = 0.7f, grain = 0.5f, grainSize = 2.5f), 0.8f),
    Chalk(BrushLook("chalk", minSize = 0.85f, spacing = 0.06f, flow = 0.8f, fade = 0.4f, grain = 0.7f, grainSize = 4.5f), 0.6f),
}

private fun Float.text(digits: Int = 3) = String.format(Locale.US, "%.${digits}f", this)

data class Stroke(val points: List<StrokePoint>, val color: Int, val tool: DrawTool, val width: Float, val hardness: Float = 1f, val look: BrushLook? = null, val area: Boolean = false) {
    fun toNode(): XmlNode = XmlNode(
        "stroke",
        linkedMapOf(
            "color" to formatColor(color), "width" to String.format(Locale.US, "%.1f", width), "type" to tool.xml,
            "points" to points.joinToString(";") { String.format(Locale.US, "%.2f,%.2f,%.2f", it.x, it.y, it.pressure) },
        ).apply {
            if (hardness < 1f) put("hardness", String.format(Locale.US, "%.2f", hardness.coerceAtLeast(0f)))
            if (area && tool == DrawTool.Eraser) put("fill", "true")
            look?.let { l ->
                put("brush", l.brush)
                if (l.minSize > 0f) put("minSize", l.minSize.text())
                if (l.curve != 1f) put("curve", l.curve.text())
                if (l.spacing > 0f) put("spacing", l.spacing.text())
                if (l.flow < 1f) put("flow", l.flow.text())
                if (l.fade > 0f) put("fade", l.fade.text())
                if (l.grain > 0f) { put("grain", l.grain.text()); put("grainSize", l.grainSize.text()) }
                l.tip?.let { put("tip", it) }
                l.texture?.let { put("texture", it) }
            }
        },
    )

    fun radius(pressure: Float) = width / 2 * if (tool != DrawTool.Brush) 1f else look?.size(pressure) ?: pressure

    fun touches(x: Float, y: Float, radius: Float): Boolean {
        if (tool == DrawTool.Eraser || points.isEmpty()) return false
        if (tool == DrawTool.Fill) {
            var inside = false
            for (i in points.indices) {
                val a = points[i]
                val b = points[(i + 1) % points.size]
                if ((a.y > y) != (b.y > y) && x < a.x + (b.x - a.x) * (y - a.y) / (b.y - a.y)) inside = !inside
                if (segmentDistance(x, y, a, b) <= radius) return true
            }
            return inside
        }
        fun reach(p: StrokePoint) = radius + this.radius(p.pressure)
        if (points.size == 1) return hypot(points[0].x - x, points[0].y - y) <= reach(points[0])
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            if (segmentDistance(x, y, a, b) <= max(reach(a), reach(b))) return true
        }
        return false
    }

    companion object {
        fun parse(node: XmlNode): Stroke = Stroke(
            node["points"].orEmpty().split(';').mapNotNull { group ->
                val v = group.split(',').map { it.trim().finiteFloat() ?: return@mapNotNull null }
                if (v.size >= 3) StrokePoint(v[0], v[1], v[2]) else null
            },
            parseColor(node["color"]) ?: 0xFF0000FF.toInt(),
            DrawTool.of(node["type"]),
            node["width"]?.finiteFloat() ?: 5f,
            node["hardness"]?.finiteFloat()?.coerceIn(0f, 1f) ?: 1f,
            node["brush"]?.let { brush ->
                fun number(name: String, fallback: Float) = node[name]?.finiteFloat() ?: fallback
                BrushLook(brush, number("minSize", 0f), number("curve", 1f), number("spacing", 0f), number("flow", 1f), number("fade", 0f), number("grain", 0f), number("grainSize", 1f), node["tip"], node["texture"])
            },
            node["fill"] == "true" && DrawTool.of(node["type"]) == DrawTool.Eraser,
        )
    }
}

private fun segmentDistance(x: Float, y: Float, a: StrokePoint, b: StrokePoint): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val span = dx * dx + dy * dy
    val t = if (span <= 0f) 0f else (((x - a.x) * dx + (y - a.y) * dy) / span).coerceIn(0f, 1f)
    return hypot(a.x + dx * t - x, a.y + dy * t - y)
}

fun MutableList<StrokePoint>.smoothTo(raw: List<StrokePoint>, amount: Float) {
    val follow = 1f - 0.95f * sqrt(amount.coerceIn(0f, 1f))
    for (i in size until raw.size) {
        val p = raw[i]
        val prev = lastOrNull()
        add(if (prev == null) p else StrokePoint(prev.x + (p.x - prev.x) * follow, prev.y + (p.y - prev.y) * follow, p.pressure))
    }
}

fun List<StrokePoint>.caughtUp(end: StrokePoint): List<StrokePoint> {
    val from = lastOrNull() ?: return listOf(end)
    if (hypot(end.x - from.x, end.y - from.y) <= 0.01f) return this
    return this + (1..6).map { k -> StrokePoint(from.x + (end.x - from.x) * k / 6, from.y + (end.y - from.y) * k / 6, end.pressure) }
}

fun speedPressure(previous: Float, distanceDp: Float, millis: Long): Float {
    val target = (1.15f - distanceDp / max(1L, millis) * 0.45f).coerceIn(0.2f, 1f)
    return previous + (target - previous) * 0.3f
}

fun List<Stroke>.touchedBy(path: List<StrokePoint>, radius: Float): Set<Int> {
    if (path.isEmpty()) return emptySet()
    val hit = HashSet<Int>()
    val step = max(radius / 2, 0.5f)
    fun test(x: Float, y: Float) { forEachIndexed { i, s -> if (i !in hit && s.touches(x, y, radius)) hit += i } }
    test(path[0].x, path[0].y)
    for (k in 1 until path.size) {
        val a = path[k - 1]
        val b = path[k]
        val pieces = ceil(hypot(b.x - a.x, b.y - a.y) / step).toInt().coerceIn(1, 10_000)
        for (j in 1..pieces) test(a.x + (b.x - a.x) * j / pieces, a.y + (b.y - a.y) * j / pieces)
    }
    return hit
}

enum class StrokeTarget(val holder: String?) { Drawing(null), Paint("paint"), Mask("brushMask") }

val Layer.strokes: List<Stroke> get() = strokesIn(StrokeTarget.Drawing)

fun Layer.strokesIn(target: StrokeTarget): List<Stroke> =
    (if (target.holder == null) node else node.child(target.holder))?.children.orEmpty().filter { it.name == "stroke" }.map(Stroke::parse)

private fun Layer.withHolder(target: StrokeTarget, change: (XmlNode) -> XmlNode): Layer {
    val holder = target.holder ?: return copy(node = change(node))
    return copy(node = node.withChild(holder, change(node.child(holder) ?: XmlNode(holder))))
}

fun Layer.withStroke(stroke: Stroke, target: StrokeTarget = StrokeTarget.Drawing): Layer =
    withHolder(target) { it.copy(children = it.children + stroke.toNode()) }

fun Layer.withoutStrokes(drop: Set<Int>, target: StrokeTarget = StrokeTarget.Drawing): Layer {
    var i = -1
    return withHolder(target) { h ->
        val kept = h.children.filter { it.name != "stroke" || ++i !in drop }
        val used = kept.filter { it.name == "stroke" }.flatMap { listOfNotNull(it["tip"], it["texture"]) }.toSet()
        h.copy(children = kept.filter { it.name != "brushImage" || it["key"] in used })
    }
}

fun Layer.withBrushImages(images: Map<String, String>, target: StrokeTarget = StrokeTarget.Drawing): Layer {
    if (images.isEmpty()) return this
    return withHolder(target) { h ->
        val have = h.children.filter { it.name == "brushImage" }.mapNotNull { it["key"] }.toSet()
        val added = images.filterKeys { it !in have }.map { (key, png) -> XmlNode("brushImage", linkedMapOf("key" to key, "png" to png)) }
        if (added.isEmpty()) h else h.copy(children = h.children + added)
    }
}

val Layer.paintable: Boolean get() = kind == "text" || kind == "shape"

val Layer.paintSpills: Boolean get() = node.child("paint")?.get("spill") == "true"

fun Layer.withPaintSpill(on: Boolean): Layer = withHolder(StrokeTarget.Paint) { it.with("spill", if (on) "true" else null) }

val Layer.maskable: Boolean get() = paintable || kind == "drawing" || kind == "embedScene"

val Layer.brushMaskOn: Boolean get() = node.child("brushMask")?.get("on") != "false"

val Layer.brushMaskInverted: Boolean get() = node.child("brushMask")?.get("invert") == "true"

val Layer.hasBrushMask: Boolean get() = strokesIn(StrokeTarget.Mask).isNotEmpty()

fun Layer.withBrushMask(on: Boolean = brushMaskOn, invert: Boolean = brushMaskInverted): Layer =
    withHolder(StrokeTarget.Mask) { it.with("on", if (on) null else "false").with("invert", if (invert) "true" else null) }
