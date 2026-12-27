package app.absentmotion.model

fun copyLayers(
    layers: List<Layer>, startTime: Int? = null, preserveOutsideParents: Boolean = false,
    move: (Layer, Int) -> Layer = { layer, start -> layer.movedTo(start) }, newId: () -> Long = Layer::newId,
): List<Layer> {
    val ids = mutableMapOf<Long, Long>()
    fun collect(node: XmlNode) {
        if (node.name in Scene.LAYER_TAGS) node["id"]?.toLongOrNull()?.let { ids.getOrPut(it, newId) }
        node.children.forEach(::collect)
    }
    layers.forEach { collect(it.node) }
    fun remap(node: XmlNode): XmlNode {
        var result = node
        if (node.name in Scene.LAYER_TAGS) {
            node["id"]?.toLongOrNull()?.let { result = result.with("id", ids[it]?.toString()) }
            node["parent"]?.toLongOrNull()?.let { result = result.with("parent", ids[it]?.toString() ?: node["parent"].takeIf { preserveOutsideParents }) }
            result = result.withSiblingRefs(ids::get)
        }
        if (node.name == "valueLink") node["layer"]?.toLongOrNull()?.let { id -> ids[id]?.let { result = result.with("layer", "$it") } }
        if (node.name == "beatLink") node["target"]?.toLongOrNull()?.let { id -> ids[id]?.let { result = result.with("target", "$it") } }
        if (node.name == "kf") node["gen"]?.let { retaggedBeatKey(it, ids) }?.let { result = result.with("gen", it) }
        val children = node.children.filterNot { it.name == "beatLink" && it["target"]?.toLongOrNull()?.let(ids::containsKey) != true }
        return result.copy(children = children.map(::remap))
    }
    val shift = if (startTime == null || layers.isEmpty()) 0 else startTime - layers.minOf { it.startTime }
    return layers.map { move(Layer(remap(it.node)), it.startTime + shift) }
}

internal fun retaggedBeatKey(gen: String, ids: Map<Long, Long>): String? {
    val parts = gen.split(':')
    if (parts.size < 2 || parts[0] != "beatlink") return null
    val source = parts[1].toLongOrNull()?.let(ids::get) ?: return null
    val target = parts.getOrNull(3)?.let { it.toLongOrNull()?.let(ids::get)?.toString() ?: it }
    return (listOf("beatlink", "$source") + parts.subList(2, minOf(parts.size, 3)) + listOfNotNull(target)).joinToString(":")
}

internal fun Scene.withCopiedLayerIds(): Scene {
    val copies = copyLayers(layers).iterator()
    return Scene(node.copy(children = node.children.map { if (it.name in Scene.LAYER_TAGS) copies.next().node else it }))
}

internal fun XmlNode.collectLayerIds(into: MutableCollection<Long>) {
    if (name in Scene.LAYER_TAGS) this["id"]?.toLongOrNull()?.let(into::add)
    for (child in children) child.collectLayerIds(into)
}

internal fun XmlNode.layerIds(): List<Long> = ArrayList<Long>().also { collectLayerIds(it) }

internal fun XmlNode.layerIdSet(): Set<Long> = HashSet<Long>().also { collectLayerIds(it) }

internal fun XmlNode.duplicateLayerIds(): Boolean {
    val seen = HashSet<Long>()
    val stack = ArrayDeque<XmlNode>()
    stack.addLast(this)
    while (stack.isNotEmpty()) {
        val node = stack.removeLast()
        if (node.name in Scene.LAYER_TAGS) {
            val id = node["id"]?.toLongOrNull()
            if (id != null && id != 0L && !seen.add(id)) return true
        }
        for (child in node.children) stack.addLast(child)
    }
    return false
}

internal fun XmlNode.withUniqueLayerIds(taken: Set<Long> = emptySet()): XmlNode {
    val used = HashSet(taken).also { collectLayerIds(it) }
    val seen = HashSet(taken)
    var next = used.maxOrNull() ?: 9_999_999L
    fun scene(node: XmlNode): XmlNode {
        val owners = HashMap<Long, Long>()
        val was = HashMap<Long, Long>()
        val renumbered = node.children.map { child ->
            if (child.name !in Scene.LAYER_TAGS) return@map child
            val old = child["id"]?.toLongOrNull()?.takeIf { it != 0L }
            val id = if (old != null && seen.add(old)) old else generateSequence { ++next }.first { used.add(it) }
            if (old != null) owners.putIfAbsent(old, id)
            if (old != null && id != old) was[id] = old
            if (id == old) child else child.with("id", "$id")
        }
        return node.copy(children = renumbered.map { child ->
            if (child.name !in Scene.LAYER_TAGS) return@map child
            val parent = child["parent"]?.toLongOrNull()?.let(owners::get)
            val linked = (if (parent == null || child["parent"] == "$parent") child else child.with("parent", "$parent")).withSiblingRefs(owners::get)
                .with("noiseId", child["noiseId"] ?: child["id"]?.toLongOrNull()?.let(was::get)?.toString())
            if (linked.name == "embedScene") linked.child("scene")?.let { linked.withChild("scene", scene(it)) } ?: linked else linked
        })
    }
    return scene(this)
}

internal fun XmlNode.withSiblingRefs(map: (Long) -> Long?): XmlNode {
    var result = this
    for (name in listOf("noiseId", "pathLayer", "lookAt")) this[name]?.toLongOrNull()?.let(map)?.let { result = result.with(name, it.toString()) }
    for (slot in MotionSlot.entries) MotionRecord.parse(this[slot.attr])?.takeIf { it.transition }?.let { record ->
        map(record.partner)?.let { result = result.with(slot.attr, record.copy(partner = it).toString()) }
    }
    return result
}
