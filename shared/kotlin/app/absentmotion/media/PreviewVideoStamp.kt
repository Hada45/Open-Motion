package app.absentmotion.media

import app.absentmotion.model.LayerTrack
import app.absentmotion.model.Scene
import app.absentmotion.model.layerTracks

internal data class PreviewVideoStamp(val scene: Scene, val timeMs: Int, val playing: Boolean, val uri: String? = null) {
    fun matches(scene: Scene, timeMs: Int, playing: Boolean): Boolean =
        this.scene == scene && if (playing) this.playing || this.timeMs == timeMs else this.timeMs == timeMs
}

internal data class VideoSample(val track: LayerTrack, val timeMs: Double) {
    val layer get() = track.layer
    val scene get() = track.scene
}

private const val WARM_MS = 1000

internal fun Scene.videoSamples(timeMs: Int, playing: Boolean, warm: Boolean, cuts: Int = 1): List<VideoSample> {
    val tracks = layerTracks().filter { track -> track.layer.mediaFill?.let { it.video && !isMissing(it.uri) } == true }
    fun at(ms: Int, among: List<LayerTrack>) = among.mapNotNull { track -> track.timeAt(ms.toDouble(), true)?.let { VideoSample(track, it.ms) } }
    val now = at(timeMs, tracks)
    if (!warm) return now
    val rest = tracks.filter { track -> now.none { it.track === track } && track.endMs > timeMs - WARM_MS && track.startMs <= timeMs + WARM_MS }
    if (rest.isEmpty()) return now
    val frame = frameAt(timeMs)
    val steps = if (playing) listOf(1) else listOf(1, -1)
    val near = steps.flatMap { step ->
        (1..fps * WARM_MS / 1000).asSequence().map { frame + step * it }.takeWhile { it >= 0 }
            .map { at(frameStart(it), rest) }.filter { it.isNotEmpty() }.distinctBy { found -> found.map { it.layer.id } }.take(cuts).flatten().toList()
    }
    return now + near.distinctBy { it.layer.id }.filter { sample -> now.none { it.layer.id == sample.layer.id } }
}

internal fun List<VideoSample>.oneAt(timeMs: Int): Boolean = count { it.track.timeAt(timeMs.toDouble(), true) != null } == 1
