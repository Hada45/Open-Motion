package app.absentmotion.model

private const val STYLE = "timelineStyle"
private const val TRACKS = "tracks"

val Scene.tracksTimeline: Boolean get() = node[STYLE] == TRACKS

fun Scene.withTracksTimeline(on: Boolean): Scene = if (on == tracksTimeline) this else Scene(node.with(STYLE, if (on) TRACKS else null))

internal class Track(val layers: List<Layer>) {
    val from = IntArray(layers.size) { layers[it].startTime }
    val to = IntArray(layers.size) { layers[it].endTime }
}

private class Line {
    val layers = ArrayList<Layer>()
    private val from = ArrayList<Int>()
    private val to = ArrayList<Int>()

    private fun before(frame: Int): Int = from.binarySearch(frame).let { if (it >= 0) it else -it - 2 }

    fun fits(span: IntRange): Boolean = before(span.last).let { it < 0 || to[it] < span.first }

    fun add(layer: Layer, span: IntRange) {
        val at = before(span.first) + 1
        layers.add(at, layer)
        from.add(at, span.first)
        to.add(at, span.last)
    }
}

private fun Scene.shownFrames(layer: Layer): IntRange = firstShownFrame(layer.startTime).let { it..maxOf(it, lastShownFrame(layer.endTime)) }

internal fun Scene.frameAfterClip(frame: Int, sound: Boolean): Int =
    if (layers.any { (it.kind == "audio") == sound && shownFrames(it).let { shown -> shown.last == frame && shown.first < frame } }) frame + 1 else frame

internal class TimelineTracks private constructor(val rows: List<Track>, val pictures: Int) {
    private val rowById = HashMap<Long, Int>().also { map -> rows.forEachIndexed { row, track -> track.layers.forEach { map[it.id] = row } } }

    fun rowOf(id: Long): Int? = rowById[id]

    fun section(row: Int): IntRange = if (row < pictures) 0 until pictures else pictures until rows.size

    fun number(row: Int): Int = if (row < pictures) pictures - row else row - pictures + 1

    fun refreshed(scene: Scene, subset: List<Layer> = scene.layers): TimelineTracks {
        if (subset.size != rowById.size || subset.any { it.id !in rowById }) return pack(scene, subset)
        val byId = subset.associateBy { it.id }
        return TimelineTracks(rows.map { track -> Track(track.layers.map { byId.getValue(it.id) }) }, pictures)
    }

    fun slotAbove(scene: Scene, row: Int): Int = scene.layers.indexOfLast { layer -> rowOf(layer.id)?.let { it in row until pictures } == true } + 1

    fun blocked(scene: Scene, row: Int, moving: Layer, ids: Set<Long>): Boolean {
        val span = scene.shownFrames(moving)
        return rows[row].layers.any { it.id !in ids && it.id != moving.id && scene.shownFrames(it).meets(span) }
    }

    fun landed(scene: Scene, ids: Set<Long>, shift: Int): Scene {
        val before = scene.layers
        val place = HashMap<Long, Int>()
        val spans = HashMap<Long, IntRange>()
        val target = HashMap<Long, Int>()
        before.forEachIndexed { index, layer ->
            place[layer.id] = index
            spans[layer.id] = scene.shownFrames(layer)
            val row = rowOf(layer.id) ?: 0
            target[layer.id] = if (layer.id in ids) section(row).let { (row + shift).coerceIn(it.first, it.last) } else row
        }
        val list = before.filterTo(ArrayList()) { it.id !in ids }
        for (layer in before) {
            if (layer.id !in ids) continue
            val sound = layer.kind == "audio"
            val up = if (sound) 1 else -1
            val lowered = shift * up < 0
            val row = target.getValue(layer.id)
            val span = spans.getValue(layer.id)
            fun over(other: Layer): Boolean {
                val height = (target.getValue(other.id) - row) * up
                return (other.kind == "audio") == sound && (height > 0 || height == 0 && lowered)
            }
            var low = 0
            var high = list.size
            list.forEachIndexed { index, other ->
                if ((other.kind == "audio") != sound || !spans.getValue(other.id).meets(span)) return@forEachIndexed
                if (over(other)) high = minOf(high, index) else low = index + 1
            }
            if (low > high) {
                val mixed = list.subList(high, low)
                val (above, below) = mixed.partition(::over)
                (below + above).forEachIndexed { index, other -> mixed[index] = other }
                low = high + below.size
                high = low
            }
            val kept = list.indexOfFirst { place.getValue(it.id) > place.getValue(layer.id) }.let { if (it < 0) list.size else it }
            list.add(kept.coerceIn(low, high), layer)
        }
        if (list.indices.all { list[it].id == before[it].id }) return scene
        return scene.withLayers(list.map { if (it.id in ids && it.node["pathLayer"] != null) it.copy(node = it.node.with("pathLayer", null)) else it })
    }

    companion object {
        private fun IntRange.meets(other: IntRange) = first <= other.last && other.first <= last

        fun pack(scene: Scene, subset: List<Layer> = scene.layers): TimelineTracks {
            val pictures = ArrayList<Line>()
            val sounds = ArrayList<Line>()
            for (layer in subset) {
                val span = scene.shownFrames(layer)
                val lines = if (layer.kind == "audio") sounds else pictures
                val row = lines.indexOfLast { !it.fits(span) } + 1
                (lines.getOrNull(row) ?: Line().also { lines += it }).add(layer, span)
            }
            return TimelineTracks((pictures.asReversed() + sounds).map { Track(it.layers) }, pictures.size)
        }
    }
}
