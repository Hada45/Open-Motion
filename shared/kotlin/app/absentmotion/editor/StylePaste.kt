package app.absentmotion.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.R
import app.absentmotion.audio.soundUri
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.effects.ModelEffects3d
import app.absentmotion.fonts.FontName
import app.absentmotion.globalState
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.txt
import app.absentmotion.model.FONT_AXIS
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.MotionRecord
import app.absentmotion.model.MotionSlot
import app.absentmotion.model.Scene
import app.absentmotion.model.TransitionKind
import app.absentmotion.model.XmlNode
import app.absentmotion.model.canAnimate
import app.absentmotion.model.effects
import app.absentmotion.model.followsBelow
import app.absentmotion.model.mediaUris
import app.absentmotion.model.motion
import app.absentmotion.model.takesEffects
import app.absentmotion.model.withAnimation
import app.absentmotion.model.withTransition
import app.absentmotion.model.withoutMotionMarks
import kotlin.math.abs

enum class StylePart(val label: Int) {
    ColorFill(R.string.style_color_fill),
    BorderShadow(R.string.style_border_shadow),
    Blending(R.string.style_blending_opacity),
    Transform(R.string.style_move_transform),
    Text(R.string.edit_panel_edit_text),
    Effects(R.string.edit_panel_effects),
    Speed(R.string.history_speed),
    Motions(R.string.animation_title),
}

val AlightStyleParts: List<StylePart> = listOf(
    StylePart.ColorFill,
    StylePart.BorderShadow,
    StylePart.Blending,
    StylePart.Transform,
    StylePart.Text,
    StylePart.Effects,
    StylePart.Speed,
)

val StyleAll: Set<StylePart> = StylePart.entries.toSet()

class PastedStyle(
    val scene: Scene,
    val layers: Int,
    val skipped: Int,
    val unpaired: Int,
    val notes: List<UiText> = emptyList(),
)

private val FillKinds = setOf("shape", "text", "drawing")
private val FillChildren = setOf("fillColor", "gradient")
private val FillAttrs = setOf("fillType", "fillImage", "fillVideo", "mediaFillMode")
private val VideoOnlyChildren = setOf("speedMap", "timeRemap", "gain")
private val VideoOnlyAttrs = setOf("inTime", "outTime", "speed", "loop", "loopIn")
private val BorderChildren = setOf("border", "shadow", "path-stroke")
private val TextAttrs = setOf("size", "align", "wrapWidth")
private val SpeedAttrs = setOf("speed", "loop")
private val LinkNodes = setOf("valueLink", "facepath", "stabpath")

private val Layer.hasMediaClock: Boolean get() = kind == "audio" || mediaFill?.video == true
private val Layer.mediaOriginMs: Double get() = node["inTime"]?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0
private fun XmlNode.isFontAxis(): Boolean = name == "property" && this["name"]?.startsWith(FONT_AXIS) == true

private fun XmlNode.detached(): XmlNode = copy(
    attrs = LinkedHashMap(attrs),
    children = children.map { it.detached() },
)

private fun XmlNode.stripLinksOrNull(): XmlNode? {
    if (name in LinkNodes) return null
    val cleaned = children.mapNotNull { it.stripLinksOrNull() }
    val result = if (cleaned == children) this else copy(children = cleaned)
    if (cleaned.isEmpty() && result.attrs.isEmpty() && result.text.isEmpty() && result.name != "effect") return null
    return result
}

private fun XmlNode.shiftSpeedMap(sourceOriginMs: Double, targetOriginMs: Double): XmlNode {
    val shift = (targetOriginMs - sourceOriginMs) * 1_000_000.0
    if (shift == 0.0 || name != "speedMap" || children.none { it.name == "kf" }) return this
    return copy(children = children.map { child ->
        if (child.name != "kf") child
        else {
            val t = child["t"]?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return@map child
            child.with("t", (t + shift).toString())
        }
    })
}

private fun XmlNode.withoutAttr(keys: Set<String>): XmlNode {
    var out = this
    for (k in keys) out = out.with(k, null)
    return out
}

class StyleSnapshot private constructor(
    val layer: Layer,
    private val bare: Layer,
    private val media: Map<String, MediaDeclaration>,
) {
    val isText: Boolean get() = layer.kind == "text"
    val hasMotions: Boolean get() = MotionSlot.entries.any { layer.motion(it) != null }
    val uris: Set<String> = media.keys
    val importedFont: String? = layer.node["font"]?.takeIf { FontName.parse(it).source == "imported" }

    fun isOffered(part: StylePart): Boolean = part != StylePart.Text || isText

    fun defaultSelection(): Set<StylePart> = StylePart.entries.filterTo(linkedSetOf()) { isOffered(it) }

    fun apply(
        scene: Scene,
        ids: Collection<Long>,
        timeMs: Int,
        parts: Set<StylePart>,
        catalog: EffectCatalog? = null,
        groupLocked: Boolean = false,
        fontMissing: Boolean = false,
    ): PastedStyle {
        val targetIds = ids.toSet()
        if (targetIds.isEmpty() || parts.isEmpty()) return PastedStyle(scene, 0, 0, 0)
        val source = layer
        val sourceEffects = bare.effects.filter { it["gen"] == null }
        val wantsVisual = source.canAnimate && (StylePart.Effects in parts || StylePart.Motions in parts)
        val notes = mutableListOf<UiText>()
        val imported = hashSetOf<String>()
        val replacements = hashMapOf<Long, XmlNode>()
        val refades = mutableListOf<Pair<Long, List<Pair<MotionSlot, MotionRecord>>>>()
        val motionTargets = mutableListOf<Long>()
        var applied = 0
        var skipped = 0
        var locked = 0
        var unpaired = 0

        for (target in scene.layers) {
            if (target.id !in targetIds) continue
            if (groupLocked || target.locked) {
                skipped++
                locked++
                continue
            }
            val ownMotions = MotionSlot.entries.mapNotNull { slot -> target.motion(slot)?.let { slot to it } }
            val keepFade = StylePart.Motions !in parts && ownMotions.any { it.second.transition }
            val pasteBlend = StylePart.Blending in parts && target.canAnimate && source.canAnimate
            val refade = pasteBlend && StylePart.Motions !in parts && ownMotions.isNotEmpty() && !keepFade
            val moved = StylePart.Transform in parts && target.kind != "audio" && source.kind != "audio" &&
                (target.kind == source.kind || target.canAnimate && source.canAnimate)
            val pasteFill = StylePart.ColorFill in parts && target.kind in FillKinds && source.kind in FillKinds
            val pasteBorder = StylePart.BorderShadow in parts && target.kind in FillKinds && source.kind in FillKinds
            val pasteText = StylePart.Text in parts && target.kind == "text" && source.kind == "text"
            val pasteSpeed = StylePart.Speed in parts && source.hasMediaClock
            val pasteEffects = StylePart.Effects in parts && source.canAnimate && target.canAnimate && target.takesEffects &&
                target.kind !in setOf("camera", "nullobj")
            val visualTarget = target.canAnimate && target.takesEffects && target.kind !in setOf("camera", "nullobj")
            if (wantsVisual && !visualTarget && !(pasteFill || pasteBorder || pasteBlend || moved || pasteText || pasteSpeed)) {
                skipped++
                continue
            }

            var node = target.node
            var changed = false

            if (pasteFill) {
                val hadVideo = target.mediaFill?.video == true
                val sourceVideo = source.mediaFill?.video == true
                val sameVideo = hadVideo && sourceVideo && target.mediaFill?.uri == source.mediaFill?.uri
                val fillNodes = source.node.children.filter { it.name in FillChildren }.mapNotNull { it.stripLinksOrNull() }
                val baseChildren = node.children.filterNot { it.name in FillChildren }
                node = node.copy(children = baseChildren + fillNodes)
                for (attr in FillAttrs) node = node.with(attr, source.node[attr])
                if (sourceVideo && !sameVideo) {
                    for (attr in setOf("inTime", "outTime", "loopIn")) node = node.with(attr, source.node[attr])
                } else if (hadVideo && !sourceVideo && target.kind != "audio") {
                    node = node.withoutAttr(VideoOnlyAttrs)
                        .copy(children = node.children.filterNot { it.name in VideoOnlyChildren })
                }
                imported += node.mediaUris().filter { it in media }
                changed = true
            }

            if (pasteBorder) {
                val borderNodes = source.node.children.filter { it.name in BorderChildren }.mapNotNull { it.stripLinksOrNull() }
                node = node.copy(children = node.children.filterNot { it.name in BorderChildren } + borderNodes)
                changed = true
            }

            if (moved) {
                val mine = node.child("transform")
                val incoming = bare.node.child("transform")?.children
                    ?.filterNot { it.name == "opacity" }
                    ?.mapNotNull { it.stripLinksOrNull() }
                    .orEmpty()
                val pasted = XmlNode("transform", children = incoming + listOfNotNull(mine?.child("opacity")))
                node = node.withChild("transform", pasted).with("scaleLinked", source.node["scaleLinked"])
                if (source.kind == "camera" && target.kind == "camera") {
                    node = node.withChild("fov", source.node.child("fov")?.stripLinksOrNull())
                }
                changed = true
            }

            if (pasteBlend) {
                node = node.with("blending", source.node["blending"])
                if (!keepFade) {
                    val opacity = bare.node.child("transform")?.child("opacity")?.stripLinksOrNull()
                    node = node.withChild("transform", (node.child("transform") ?: XmlNode("transform")).withChild("opacity", opacity))
                }
                changed = true
            }

            if (pasteText) {
                for (attr in TextAttrs) node = node.with(attr, source.node[attr])
                if (!fontMissing) node = node.with("font", source.node["font"])
                val axes = source.node.children.filter { it.isFontAxis() }.mapNotNull { it.stripLinksOrNull() }
                node = node.copy(children = node.children.filterNot { it.isFontAxis() } + axes)
                changed = true
            }

            if (pasteSpeed && Layer(node).hasMediaClock) {
                for (attr in SpeedAttrs) node = node.with(attr, source.node[attr])
                val targetOrigin = Layer(node).mediaOriginMs
                val sourceSpeed = source.node.child("speedMap")?.stripLinksOrNull()?.shiftSpeedMap(source.mediaOriginMs, targetOrigin)
                node = node.withChild("speedMap", sourceSpeed)
                if (source.mediaFill?.video == true && Layer(node).mediaFill?.video == true) {
                    node = node.withChild("timeRemap", source.node.child("timeRemap")?.stripLinksOrNull())
                }
                changed = true
            }

            if (pasteEffects) {
                val allowedEffects = sourceEffects.filter { effect ->
                    effectAllowed(effect, target, scene, catalog)
                }
                if (sourceEffects.isEmpty() || allowedEffects.isNotEmpty()) {
                    node = node.copy(children = node.children.filterNot { it.name == "effect" && it["gen"] == null } + allowedEffects)
                    for (effect in allowedEffects) imported += effect.mediaUris().filter { it in media }
                    changed = true
                }
            }

            val appliesMotions = StylePart.Motions in parts && visualTarget
            if (node != target.node) replacements[target.id] = node
            if (changed || appliesMotions) applied++
            if (refade || (moved && StylePart.Motions !in parts && ownMotions.isNotEmpty())) {
                refades += target.id to ownMotions
            }
            if (wantsVisual && !visualTarget || (!changed && !appliesMotions)) {
                skipped++
            } else if (appliesMotions) {
                motionTargets += target.id
            }
        }

        var out = if (replacements.isEmpty()) scene else Scene(scene.node.copy(children = scene.node.children.map { child ->
            if (child.name in Scene.LAYER_TAGS) replacements[child["id"]?.toLongOrNull()] ?: child else child
        }))

        for ((id, own) in refades) {
            for ((slot, record) in own) {
                out = if (record.transition) out.withPastedTransition(id, slot, record, notes) ?: out
                else out.withAnimation(id, slot, record.id, record.ms)
            }
        }

        for (id in motionTargets) {
            for (slot in MotionSlot.entries) {
                val record = source.motion(slot)
                val current = out.layer(id)?.motion(slot)
                if (record == null && current == null) continue
                if (record?.transition != true) {
                    val opposite = if (slot == MotionSlot.In) MotionSlot.Out else MotionSlot.In
                    val paired = current?.takeIf {
                        it.transition && it.partner in targetIds && source.motion(opposite)?.transition == true
                    }
                    out = if (paired != null) out.withPastedTransition(id, slot, paired, notes) ?: out
                    else out.withAnimation(id, slot, record?.id, record?.ms ?: 0)
                    continue
                }
                out = out.withPastedTransition(id, slot, record, notes) ?: out.also { unpaired++ }
            }
        }

        val withMedia = imported.fold(out) { acc, uri ->
            if (acc.media(uri) == null) media[uri]?.let(acc::withMedia) ?: acc else acc
        }
        val missingTargets = targetIds.count { scene.layer(it) == null }
        if (locked > 0) notes += txt(R.string.style_locked)
        return PastedStyle(withMedia, applied, skipped + missingTargets, unpaired, notes.distinct())
    }

    private fun effectAllowed(effect: XmlNode, target: Layer, scene: Scene, catalog: EffectCatalog?): Boolean {
        val id = effect["id"].orEmpty()
        if (catalog != null) {
            val definition = catalog.find(id) ?: return false
            if (!definition.available) return false
            if (target.kind == "model" && definition.category == "3d" && definition.id !in ModelEffects3d) return false
        }
        if (effect.with("hidden", null).followsBelow(target.kind == "text") &&
            (target.node["pathLayer"] != null || scene.layers.firstOrNull()?.id == target.id)
        ) return false
        if (effect.mediaUris().any { uri -> scene.isMissing(uri) || (scene.media(uri) == null && (media[uri] == null || media[uri]?.node?.get("missing") == "true")) }) {
            return false
        }
        return true
    }

    companion object {
        fun capture(source: Layer, declarations: List<MediaDeclaration>): StyleSnapshot {
            val detached = Layer(source.node.detached())
            val bare = MotionSlot.entries.fold(detached) { current, slot -> current.withoutMotionMarks(slot) }
            val usedUris = detached.node.mediaUris()
            val media = declarations.filter { it.uri in usedUris }
                .associate { it.uri to MediaDeclaration(it.node.detached()) }
            return StyleSnapshot(detached, bare, media)
        }
    }
}

private fun Scene.withPastedTransition(id: Long, slot: MotionSlot, record: MotionRecord, notes: MutableList<UiText>): Scene? {
    val kind = TransitionKind.of(record.id) ?: return null
    val target = layer(id) ?: return null
    val out = slot == MotionSlot.Out
    val other = if (out) MotionSlot.In else MotionSlot.Out
    val mine = target.motion(slot)?.takeIf { it.transition }?.partner
    val near = (1000 / fps.coerceAtLeast(1)).coerceAtLeast(1)
    fun gap(p: Layer) = if (out) p.startTime - target.endTime else target.startTime - p.endTime
    fun cut(p: Layer) = p.canAnimate && if (out) p.startTime > target.startTime && p.endTime > target.endTime
    else p.startTime < target.startTime && p.endTime < target.endTime
    val partner = layers.filter { p ->
        p.id != id && cut(p) && p.motion(other)?.let { !it.transition || it.partner == id } != false &&
            (p.id == mine || !p.hidden && gap(p) <= near)
    }.minWithOrNull(compareBy<Layer>({ it.id != mine }, { abs(gap(it)) })) ?: return null
    val result = withTransition(if (out) id else partner.id, if (out) partner.id else id, kind, record.ms)
    return result.scene.takeIf { it.node !== node }?.also { result.note?.let(notes::add) }
}

internal object StyleClipboard {
    var snapshot by globalState { mutableStateOf<StyleSnapshot?>(null) }
        private set
    var selection by globalState { mutableStateOf(StyleAll) }
        private set

    fun capture(source: Layer, media: List<MediaDeclaration>) {
        val next = StyleSnapshot.capture(source, media)
        snapshot = next
        selection = next.defaultSelection()
    }

    fun toggle(part: StylePart) {
        val current = snapshot ?: return
        if (!current.isOffered(part)) return
        selection = if (part in selection) selection - part else selection + part
    }

    fun activeSelection(): Set<StylePart> {
        val current = snapshot ?: return emptySet()
        return selection.filterTo(linkedSetOf()) { current.isOffered(it) }
    }

    fun clear() {
        snapshot = null
        selection = StyleAll
    }
}

internal val EditorState.canPasteStyle: Boolean get() = StyleClipboard.snapshot != null && chosenLayers.isNotEmpty()
internal val EditorState.styleGroupLocked: Boolean
    get() = groupPath.indices.any { project.focused(groupPath.take(it))?.layer(groupPath[it])?.locked == true }

internal fun EditorState.styleFontMissing(snapshot: StyleSnapshot): Boolean =
    snapshot.importedFont?.let { font -> engine.fonts?.let { it.localFile(font) == null } } == true

internal fun EditorState.openStylePaste() {
    if (canPasteStyle) stylePasteOpen = true
}

fun EditorState.pasteStyle(parts: Set<StylePart> = StyleClipboard.activeSelection()): PastedStyle? =
    pasteStyleOn(listOfNotNull(selectedId), parts)

fun EditorState.pasteStyleOnChosen(parts: Set<StylePart> = StyleClipboard.activeSelection()): PastedStyle? =
    pasteStyleOn(chosenLayers.map { it.id }, parts)

internal fun EditorState.pasteStyleOn(ids: List<Long>, parts: Set<StylePart>): PastedStyle? {
    val snapshot = StyleClipboard.snapshot ?: return null
    if (lookOnly || ids.isEmpty() || parts.isEmpty()) return null
    playing = false
    endGesture()
    var result: PastedStyle? = null
    edit { current ->
        snapshot.apply(current, ids, sampleMs, parts, engine.effects.value, styleGroupLocked, styleFontMissing(snapshot))
            .also { result = it }.scene
    }
    return result
}

internal fun Scene.withPastedStyle(
    ids: List<Long>,
    timeMs: Int,
    from: Layer,
    media: List<MediaDeclaration>,
    parts: Set<StylePart>,
): PastedStyle = StyleSnapshot.capture(from, media).apply(this, ids, timeMs, parts)
