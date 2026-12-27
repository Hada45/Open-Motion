package app.absentmotion.editor

import app.absentmotion.audio.BeatBand
import app.absentmotion.audio.BeatHit
import app.absentmotion.audio.BeatMode
import app.absentmotion.audio.soundUri
import kotlin.math.roundToInt

internal fun EditorState.applyBeatLinkHits(
    sourceId: Long,
    targetId: Long,
    hits: List<BeatHit>,
    band: BeatBand,
    mode: BeatMode,
    sensitivity: Float,
    property: BeatProperty,
    strength: Float,
    markers: Boolean,
): Int {
    val source = scene.layer(sourceId)?.takeIf { it.soundUri != null } ?: return 0
    if (scene.layer(targetId) == null || hits.isEmpty()) return 0
    val fps = scene.fps
    val project = hits.map { hit ->
        Beat(scene.frameStart(((source.startTime + hit.atMs) * fps / 1000.0).roundToInt()), hit.strength)
    }.distinctBy { it.atMs }
    var applied = 0
    edit { s ->
        var next = s
        val existing = next.layer(sourceId) ?: return@edit s
        for (record in existing.beatLinks) {
            if (record.targetId == targetId && record.property == property) {
                next = next.unlinkBeatLink(sourceId, record)
            }
        }
        val target = next.layer(targetId) ?: return@edit next
        val keyedBefore = target.hasBeatKeys(property)
        val base = if (keyedBefore) null else target.beatBase(property) ?: return@edit next
        val linked = next.withBeatLink(targetId, project, property, strength, tag = beatTag(sourceId, property, targetId))
        if (linked.layer(targetId)?.node === target.node || linked.layer(targetId)?.hasBeatKeys(property) != true) return@edit next
        next = linked
        val times = project.map { it.atMs }
        val had = next.bookmarks.toHashSet()
        val markerTimes = times
        val owned = if (markers) markerTimes.filter { it !in had } else markerTimes
        val record = BeatLinkRecord(
            targetId = targetId,
            property = property,
            band = band,
            strength = strength,
            markers = markers,
            beats = owned,
            base = base,
            mode = mode,
            sensitivity = sensitivity,
        )
        next = next.update(sourceId) { layer -> layer.withBeatLinkRecord(record) }
        if (markers) next = next.withBookmarks(markerTimes)
        applied = project.size
        next
    }
    return applied
}

internal fun EditorState.unlinkBeatLink(sourceId: Long, record: BeatLinkRecord) {
    edit { it.unlinkBeatLink(sourceId, record) }
}

internal fun EditorState.unlinkAllBeatLinks(sourceId: Long): Int {
    val records = scene.layer(sourceId)?.beatLinks.orEmpty()
    if (records.isEmpty()) return 0
    edit { s ->
        var next = s
        for (record in records) next = next.unlinkBeatLink(sourceId, record)
        next
    }
    return records.size
}
