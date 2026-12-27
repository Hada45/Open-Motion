package app.absentmotion.editor

import app.absentmotion.R
import app.absentmotion.ai.BeatModel
import app.absentmotion.audio.AttackMeter
import app.absentmotion.audio.BeatAnalysis
import app.absentmotion.audio.BeatBand
import app.absentmotion.audio.BeatHit
import app.absentmotion.audio.BeatMode
import app.absentmotion.audio.Beats
import app.absentmotion.audio.MidiSong
import app.absentmotion.audio.OfflineMix
import app.absentmotion.audio.Resampler
import app.absentmotion.audio.soundUri
import app.absentmotion.export.FloatMix
import app.absentmotion.i18n.AppText
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.platform.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

fun EditorState.toggleBookmark() = edit { it.withBookmarkToggled(frame) }

fun EditorState.setBookmark(t: Int, name: String?, colour: String?) = edit { it.withBookmarkDetails(t, name, colour) }

fun EditorState.removeBookmark(t: Int) = edit { it.withBookmarkRemoved(t) }

fun EditorState.setRangeIn() {
    val ms = scene.frameStart(frame)
    app.absentmotion.export.ExportMarks.inMs = ms
    app.absentmotion.export.ExportMarks.outMs = app.absentmotion.export.ExportMarks.outMs?.takeIf { it > ms }
}

fun EditorState.setRangeOut() {
    val ms = if (frame >= scene.lastFrame) scene.totalTime + 1 else scene.frameStart(frame)
    app.absentmotion.export.ExportMarks.outMs = ms
    app.absentmotion.export.ExportMarks.inMs = app.absentmotion.export.ExportMarks.inMs?.takeIf { it < ms }
}

fun EditorState.clearRange() = app.absentmotion.export.ExportMarks.clear()

fun EditorState.removeAllBookmarks() = edit { it.withoutBookmarks() }

internal fun hasBookmarkNear(sorted: List<Int>, time: Int, tolerance: Double): Boolean {
    val at = sorted.binarySearch(time)
    if (at >= 0) return true
    val next = -at - 1
    return next < sorted.size && abs(sorted[next] - time) <= tolerance || next > 0 && abs(sorted[next - 1] - time) <= tolerance
}

internal fun Scene.isClipBeat(layer: Layer, t: Int): Boolean = frameAt(t) in frameAt(layer.startTime)..frameAt(layer.endTime)

private const val READING_SHARE = 0.25f

private class HeardBeats(val layer: XmlNode, val bands: Boolean, val beats: BeatAnalysis)

@Volatile private var lastHeard: HeardBeats? = null

internal suspend fun analyzeLayerBeats(context: Context, scene: Scene, layer: Layer, bands: Boolean = false, progress: (Float) -> Unit = {}): BeatAnalysis {
    if (layer.soundUri == null) error(AppText.get(R.string.edit_beats_select_layer))
    val lengthMs = layer.endTime - layer.startTime
    if (lengthMs <= 0) error(AppText.get(R.string.edit_beats_no_sound))
    val own = layer.node.with("hidden", null).let { node -> node.copy(children = node.children.filterNot { it.name == "gain" }) }
    lastHeard?.takeIf { it.bands == bands && it.layer == own }?.let { return it.beats }
    val alone = Scene(scene.node.copy(children = scene.node.children.filter { it.name !in Scene.LAYER_TAGS } + own))
    var told = 0f
    fun tell(share: Float) {
        if (share <= told) return
        told = share
        progress(share)
    }
    suspend fun listen(rate: Int, quality: Int, hear: suspend (FloatArray, Int) -> Unit) {
        val mix = withContext(Dispatchers.IO) { OfflineMix.of(context, alone, quality, rate = rate) }
            ?: error(AppText.get(R.string.edit_beats_no_sound))
        val floatMix = mix as? FloatMix
        try {
            withContext(Dispatchers.IO) {
                val stepMs = 1000
                var cursor = layer.startTime
                val end = layer.endTime
                var mono = FloatArray(rate + 256)
                while (cursor < end) {
                    coroutineContext.ensureActive()
                    val next = min(end, cursor + stepMs)
                    val startUs = cursor * 1000L
                    val endUs = next * 1000L
                    if (floatMix != null) {
                        val stereo = floatMix.floats(startUs, endUs)
                        val frames = stereo.size / 2
                        if (frames > mono.size) mono = FloatArray(frames)
                        for (i in 0 until frames) mono[i] = 0.5f * (stereo[2 * i] + stereo[2 * i + 1])
                        if (frames > 0) hear(mono, frames)
                    } else {
                        val stereo = mix(startUs, endUs)
                        val frames = stereo.size / 2
                        if (frames > mono.size) mono = FloatArray(frames)
                        for (i in 0 until frames) mono[i] = (stereo[2 * i] + stereo[2 * i + 1]) / 65536f
                        if (frames > 0) hear(mono, frames)
                    }
                    cursor = next
                    tell((cursor - layer.startTime) * READING_SHARE / lengthMs)
                }
            }
        } finally {
            (mix as? Closeable)?.close()
        }
    }
    val found = withContext(Dispatchers.IO) {
        BeatModel.open(context)?.use { model ->
            val stream = Beats.Stream(BeatModel.RATE, bands)
            val meter = AttackMeter(BeatModel.RATE)
            try {
                listen(BeatModel.RATE, Resampler.ULTRA) { pcm, count ->
                    stream.add(pcm, count)
                    meter.add(pcm, count)
                    model.add(pcm, count)
                }
                withContext(Dispatchers.Default) {
                    val attacks = meter.attacks()
                    val grid = model.find(attacks, lengthMs / 1000.0) { tell(READING_SHARE + it * (1 - READING_SHARE)) }
                    stream.analyze(grid, attacks::singles)
                }
            } catch (e: IllegalStateException) {
                if (e is CancellationException) throw e
                null
            } catch (_: OutOfMemoryError) {
                null
            }
        }
    }
    val beats = if (found != null && (bands || found.bpm > 0)) found else {
        val stream = Beats.Stream(Beats.ANALYSIS_RATE)
        listen(Beats.ANALYSIS_RATE, Resampler.HIGH, stream::add)
        withContext(Dispatchers.Default) { stream.analyze().takeIf { found == null || it.even } } ?: found!!
    }
    lastHeard = HeardBeats(own, bands, beats)
    return beats
}

internal fun Scene.beatFrame(layer: Layer, atMs: Double): Int? =
    ((layer.startTime + atMs) * fps / 1000.0).roundToInt().takeIf { it in frameAt(layer.startTime)..frameAt(layer.endTime) }

internal fun EditorState.applyBeatMarkers(
    layer: Layer,
    hits: List<BeatHit>,
    replaceInClip: Boolean = true,
): Int {
    val fps = scene.fps
    val frames = hits.mapNotNull { scene.beatFrame(layer, it.atMs) }.distinct()
    var added = 0
    edit { s ->
        val base = if (replaceInClip) {
            Scene(
                s.node.copy(
                    children = s.node.children.filterNot { c ->
                        c.name == "bookmark" && c["beat"] == "1" && c["t"]?.toIntOrNull()?.let { s.isClipBeat(layer, it) } == true
                    },
                ),
            )
        } else s
        val existing = base.bookmarks
        val times = frames.map(base::frameStart).filter { t -> !hasBookmarkNear(existing, t, 1000.0 / fps) }
        added = if (times.isEmpty()) 0 else frames.size
        s.bookmarkMarks.filter { it.name.isNotBlank() || it.colour != null }.fold(base.withBookmarks(times, beat = true)) { done, mark ->
            val same = times.minByOrNull { abs(it - mark.t) }?.takeIf { abs(it - mark.t) <= 1000.0 / fps }
            if (same == null) done else done.withBookmarkDetails(same, mark.name, mark.colour)
        }
    }
    return added
}

internal fun EditorState.clearClipBookmarks(layer: Layer): Int {
    var removed = 0
    edit { s ->
        val filtered = s.node.children.filterNot { c ->
            val drop = c.name == "bookmark" && c["beat"] == "1" && c["t"]?.toIntOrNull()?.let { s.isClipBeat(layer, it) } == true
            if (drop) removed++
            drop
        }
        if (removed == 0) s else Scene(s.node.copy(children = filtered))
    }
    return removed
}

suspend fun EditorState.markBeats(
    context: Context,
    band: BeatBand = BeatBand.All,
    mode: BeatMode = BeatMode.Beats,
    sensitivity: Float = 0.5f,
): Int {
    val layer = selectedId?.let(scene::layer)?.takeIf { it.soundUri != null } ?: error(AppText.get(R.string.edit_beats_select_layer))
    val path = groupPath
    val analysis = analyzeLayerBeats(context, scene, layer, bands = true)
    val hits = analysis.pick(band, mode, sensitivity)
    if (groupPath != path) return 0
    return applyBeatMarkers(scene.layer(layer.id) ?: return 0, hits, replaceInClip = false)
}

fun EditorState.markMidi(song: MidiSong, track: Int?): Int {
    val first = playheadFrame
    val from = scene.frameStart(first)
    val fps = scene.fps
    val times = song.starts(track).map { ((from + it) * fps / 1000.0).roundToInt() }.filter { it in first..scene.lastFrame }.distinct().map(scene::frameStart)
        .filter { it !in scene.bookmarks }
    if (times.isNotEmpty()) edit { it.withBookmarks(times) }
    return times.size
}
