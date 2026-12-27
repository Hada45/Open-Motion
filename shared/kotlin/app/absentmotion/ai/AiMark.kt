package app.absentmotion.ai

import androidx.annotation.StringRes
import app.absentmotion.R
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaFill
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.VideoTiming
import app.absentmotion.model.XmlNode
import app.absentmotion.model.remapped
import app.absentmotion.model.trimmedTo
import kotlin.math.roundToInt

const val AI_TAG = "ai"

enum class AiKind(val xml: String, @StringRes val title: Int, val attribute: String?, val ai: Boolean = true) {
    Noise("noise", R.string.ai_reduce_noise, "src"),
    Background("background", R.string.ai_remove_background, "fillImage"),
    Video("video", R.string.ai_remove_background_video, null),
    Smooth("smooth", R.string.smooth_slowmo, "fillVideo", true),
    Enhance("enhance", R.string.ai_enhance, "fillVideo"),
    Reverse("reverse", R.string.speed_reverse, null, false),
    Remove("remove", R.string.ai_remove_object, "fillVideo"),
    Fix("fix", R.string.cutout_fix_mark, null, false),
}

enum class NoiseSource(val xml: String, @StringRes val title: Int, @StringRes val hint: Int, val rumbleHz: Double, val blend: Double) {
    Voice("voice", R.string.ai_noise_voice, R.string.ai_noise_voice_hint, 0.0, 1.0),
    Wind("wind", R.string.ai_noise_wind, R.string.ai_noise_wind_hint, 150.0, 1.0),
    Mixed("mixed", R.string.ai_noise_mixed, R.string.ai_noise_mixed_hint, 0.0, 0.5),
}

class AiMark(val node: XmlNode) {
    val kind: AiKind? get() = AiKind.entries.firstOrNull { it.xml == node["type"] }
    val source: NoiseSource? get() = NoiseSource.entries.firstOrNull { it.xml == node["option"] }
    val enhance: EnhanceOptions? get() = if (kind == AiKind.Enhance) EnhanceOptions.parse(node["option"]) else null
    val attribute: String? get() = node["attribute"] ?: kind?.attribute
    val original: String? get() = node["original"]
    val result: String? get() = node["result"]
    val shift: Int get() = node["shift"]?.toIntOrNull() ?: 0
    val media: MediaDeclaration? get() = node.child("media")?.let(::MediaDeclaration)
}

val Layer.aiMarks: List<AiMark> get() = node.children.filter { it.name == AI_TAG }.map(::AiMark)

internal val Layer.isWholePicture: Boolean
    get() = mediaFill?.uri?.substringAfterLast('.')?.lowercase() !in setOf(null, "png", "webp", "svg", "gif") && aiMarks.none { it.kind == AiKind.Background || it.kind == AiKind.Video }

fun Layer.withAiMark(kind: AiKind, original: String?, result: String?, option: String? = null, media: MediaDeclaration? = null, shift: Int = 0,
                     extra: Map<String, String> = emptyMap()): Layer {
    val previous = aiMarks.firstOrNull { it.kind == kind }
    val first = previous?.original ?: original
    val attrs = linkedMapOf("type" to kind.xml)
    first?.let { attrs["original"] = it }
    result?.let { attrs["result"] = it }
    option?.let { attrs["option"] = it }
    if (shift != 0) attrs["shift"] = "$shift"
    attrs.putAll(extra)
    val kept = (if (previous?.original != null) previous.media else media)?.takeIf { it.uri == first }
    return copy(node = node.copy(children = node.children.filterNot { it.name == AI_TAG && it["type"] == kind.xml } + XmlNode(AI_TAG, attrs, listOfNotNull(kept?.node))))
}

internal val AiMark.slowmo: Boolean get() = kind == AiKind.Smooth && node["mode"] == "slowmo"

internal val AiMark.quick: Boolean get() = slowmo && smoothingOf(node["option"])?.method == app.absentmotion.export.FrameInterpolation.Flow

internal fun Layer.withoutSlowmo(mark: AiMark): Layer {
    val old = mark.node
    fun number(name: String) = old[name]?.toIntOrNull()
    val length = number("origEnd")?.let { it - (number("origStart") ?: startTime) }?.takeIf { it > 0 } ?: (endTime - startTime)
    var whole = node.with("endTime", "${startTime + length}").with("outTime", old["origOut"]).with("speed", old["origSpeed"]?.takeIf { it.isNotEmpty() })
    old["origIn"]?.let { whole = whole.with("inTime", it) }
    for (name in SLOWMO_KEPT) whole = whole.withChild(name, old["orig-$name"]?.let { runCatching { XmlNode.parse(it) }.getOrNull() })
    val restored = Layer(whole)
    val slowMs = number("slowMs")?.takeIf { it > 0 } ?: return restored
    val from = number("origFrom") ?: return restored
    val span = number("origSpan") ?: return restored
    val shown = mediaFill ?: return restored
    val first = shown.inTime.toDouble() / slowMs
    val last = minOf(shown.outTime, slowMs).toDouble() / slowMs
    if (first * length < 1 && (1 - last) * length < 1 || last <= first) return restored
    val timing = VideoTiming(restored)
    fun local(share: Double) = if (restored.remapped) length * share else timing.localMs(from + span * share)
    val start = startTime + local(first).roundToInt().coerceIn(0, length - 1)
    val part = restored.trimmedTo(start, (startTime + local(last).roundToInt()).coerceIn(start + 1, startTime + length))
    var kept = whole.with("endTime", "${startTime + part.endTime - part.startTime}")
    for (name in listOf("inTime", "outTime", "speed")) kept = kept.with(name, part.node[name])
    for (name in SLOWMO_KEPT) kept = kept.withChild(name, part.node.child(name))
    return Layer(kept)
}

internal val SLOWMO_KEPT = listOf("speedMap", "timeRemap")

val AiMark.restorable: Boolean get() = attribute != null && original != null

internal fun Layer.aiStack(kind: AiKind): List<AiMark> {
    val first = aiMarks.firstOrNull { it.kind == kind } ?: return emptyList()
    val key = first.attribute ?: return emptyList()
    val marks = aiMarks.filter { it.attribute == key }
    var top = first
    val stack = mutableListOf(top)
    while (top.result != node[key]) {
        val built = top
        top = marks.firstOrNull { next -> next !in stack && next.original == built.result } ?: return emptyList()
        stack += top
    }
    return stack
}

internal fun Layer.aiBuried(kind: AiKind): Boolean = aiStack(kind).count { it.kind != AiKind.Fix } > 1

internal val Layer.backgroundMark: AiMark? get() = aiMarks.firstOrNull { it.kind == AiKind.Background }?.takeIf { aiStack(AiKind.Background).isNotEmpty() }

internal fun Layer.shiftedMedia(by: Int): Layer {
    val fill = mediaFill ?: node["src"]?.let { MediaFill(it, inTime = node["inTime"]?.toIntOrNull() ?: 0, outTime = node["outTime"]?.toIntOrNull() ?: Int.MAX_VALUE) }
    if (by == 0 || fill == null) return this
    val inTime = (fill.inTime.toLong() + by).coerceAtLeast(0)
    val looped = node["loopIn"]?.toLongOrNull()?.takeIf { it <= fill.inTime && node["loop"] == "true" }?.let { node.with("loopIn", "${(it + inTime - fill.inTime).coerceAtLeast(0)}") } ?: node
    val moved = looped.with("inTime", "$inTime").let { n ->
        val delta = (inTime - fill.inTime) * 1_000_000.0
        val map = n.child("speedMap")
        if (map == null || delta == 0.0) n
        else n.withChild("speedMap", map.copy(children = map.children.map { k ->
            k["t"]?.toDoubleOrNull()?.takeIf { k.name == "kf" && it.isFinite() }?.let { k.with("t", String.format(java.util.Locale.US, "%.6f", it + delta)) } ?: k
        }))
    }
    val seconds = (inTime - fill.inTime) / 1000.0
    val remap = moved.child("timeRemap")
    fun later(value: String?): String? = value?.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { String.format(java.util.Locale.US, "%.6f", it + seconds) }
    val timed = if (remap == null || seconds == 0.0) moved else moved.withChild("timeRemap", remap.copy(children = remap.children.map { k ->
        later(k["v"].takeIf { k.name == "kf" })?.let { k.with("v", it) } ?: k
    }).let { r -> later(r["value"])?.let { r.with("value", it) } ?: r })
    return copy(node = if (fill.outTime == Int.MAX_VALUE) timed else timed.with("outTime", "${(fill.outTime.toLong() + by).coerceIn(0L, Int.MAX_VALUE - 1L)}"))
}

fun Layer.withoutAiMark(kind: AiKind): Layer {
    val mark = aiMarks.firstOrNull { it.kind == kind } ?: return this
    val key = mark.attribute
    val stack = aiStack(kind)
    val back = if (key != null && mark.original != null && stack.isNotEmpty()) {
        val base = Layer(node.with(key, mark.original)).shiftedMedia(stack.sumOf { it.shift })
        (if (mark.slowmo) base.withoutSlowmo(mark) else base).node
    } else node
    val gone = (stack.ifEmpty { listOf(mark) }).map { it.node }.toSet()
    return copy(node = back.copy(children = back.children.filterNot { it.name == AI_TAG && it in gone }))
}

fun Scene.withoutAiMark(id: Long, kind: AiKind): Scene {
    val mark = layer(id)?.aiMarks?.firstOrNull { it.kind == kind } ?: return this
    return (mark.media?.let(::withMedia) ?: this).update(id) { it.withoutAiMark(kind) }
}
