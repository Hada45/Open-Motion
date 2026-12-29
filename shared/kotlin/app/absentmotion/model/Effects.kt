package app.absentmotion.model

val Layer.effects: List<XmlNode> get() = node.effectCache ?: node.children.filter { it.name == "effect" }.also { node.effectCache = it }

fun Layer.withEffect(index: Int, change: (XmlNode) -> XmlNode): Layer {
    var current = -1
    return copy(node = node.copy(children = node.children.map {
        if (it.name == "effect" && ++current == index) change(it) else it
    }))
}

internal const val PARTICULAR_EFFECT_ID = "absent.particular"

fun Layer.addEffect(effect: XmlNode) = copy(node = node.copy(children = node.children + effect.with("gen", null)))

fun Scene.withEffectAdded(id: Long, effect: XmlNode): Scene {
    val updated = update(id) { it.addEffect(effect) }
    return if (effect["id"] == PARTICULAR_EFFECT_ID) updated.withMixing(id, true) else updated
}

val Layer.takesEffects: Boolean get() = kind != "audio" && kind != "light"

fun Scene.effectTargets(ids: Set<Long>): List<Layer> = layers.filter { it.id in ids && it.takesEffects }

fun Scene.withEffectsPasted(ids: Set<Long>, effects: List<XmlNode>): Scene {
    val hasParticular = effects.any { it["id"] == PARTICULAR_EFFECT_ID }
    return effectTargets(ids).fold(this) { scene, target ->
        val updated = scene.update(target.id) { layer -> effects.fold(layer) { next, effect -> next.addEffect(effect) } }
        if (hasParticular) updated.withMixing(target.id, true) else updated
    }
}

fun Layer.removeEffect(index: Int): Layer {
    effects.getOrNull(index)?.let { app.absentmotion.library.CrashLogs.note("removed effect ${it["id"]}") }
    var current = -1
    return copy(node = node.copy(children = node.children.filterNot { it.name == "effect" && ++current == index }))
}

fun Scene.withoutEffect(layer: Long, effect: XmlNode, index: Int): Scene {
    val all = layer(layer)?.effects.orEmpty()
    val at = all.indexOfFirst { it === effect }.takeIf { it >= 0 } ?: index.takeIf { all.getOrNull(it)?.get("id") == effect["id"] } ?: return this
    return update(layer) { it.removeEffect(at) }
}

fun Layer.withoutEffects(): Layer {
    if (effects.isEmpty()) return this
    app.absentmotion.library.CrashLogs.note("removed all effects")
    return copy(node = node.copy(children = node.children.filterNot { it.name == "effect" }))
}

fun Layer.duplicateEffect(index: Int): Layer {
    var current = -1
    return copy(node = node.copy(children = node.children.flatMap { if (it.name == "effect" && ++current == index) listOf(it, it.with("gen", null)) else listOf(it) }))
}

fun Layer.moveEffect(from: Int, to: Int): Layer {
    val ordered = effects.toMutableList()
    if (from !in ordered.indices || to !in ordered.indices) return this
    ordered.add(to, ordered.removeAt(from))
    var current = 0
    return copy(node = node.copy(children = node.children.map { if (it.name == "effect") ordered[current++] else it }))
}

fun XmlNode.effectProperty(name: String): XmlNode? = children.firstOrNull { it.name == "property" && it["name"] == name }

fun XmlNode.withEffectProperty(name: String, type: String, value: String, t: Float, snap: ClosedFloatingPointRange<Float>): XmlNode {
    val old = effectProperty(name)
    val property = (old ?: XmlNode("property", mapOf("name" to name, "type" to type))).withValueAt(t, value, snap)
    return copy(children = if (old == null) children + property else children.map { if (it === old) property else it })
}

val XmlNode.appliesToChildren: Boolean get() = this["applyToChildren"] == "true"

fun XmlNode.applyingToChildren(on: Boolean): XmlNode = with("applyToChildren", if (on) "true" else null)

fun Scene.hasChildren(layer: Layer): Boolean = layers.any { it.id != layer.id && it.node["parent"]?.toLongOrNull() == layer.id }
