package app.absentmotion.editor

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.R
import app.absentmotion.ai.aiFile
import app.absentmotion.ai.aiMedia
import app.absentmotion.audio.audioDeclaration
import app.absentmotion.library.openableUri
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.platform.Context
import app.absentmotion.platform.Log
import app.absentmotion.platform.Toast
import app.absentmotion.platform.extractSoundTrack
import app.absentmotion.tools.AudioJob
import app.absentmotion.tools.SoundKbps
import app.absentmotion.tools.SoundTrack
import app.absentmotion.tools.soundTracks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

suspend fun EditorState.askExtractAudio(context: Context) {
    val video = selected ?: return
    val fill = video.mediaFill?.takeIf { it.video } ?: return
    val tracks = soundTracks(context, fill.uri)
    if (tracks.size < 2) return extractAudio(video.id)
    if (scene.layer(video.id) == null) return
    playing = false
    soundTrackPick = SoundTrackPick(this, video.id, tracks)
}

class SoundTrackPick internal constructor(private val state: EditorState, private val videoId: Long, val tracks: List<SoundTrack>) {
    var ticked by mutableStateOf(tracks.indices.toSet())
        private set
    var percent by mutableStateOf<Int?>(null)
        private set
    private var job: Job? = null

    val all: Boolean get() = ticked.size == tracks.size

    fun tickAll() { ticked = if (all) emptySet() else tracks.indices.toSet() }

    fun tick(index: Int) { ticked = if (index in ticked) ticked - index else ticked + index }

    fun cancel() { job?.cancel() ?: close() }

    private fun close() { if (state.soundTrackPick === this) state.soundTrackPick = null }

    fun start(context: Context, scope: CoroutineScope) {
        if (percent != null || ticked.isEmpty()) return
        percent = 0
        job = scope.launch {
            val files = ArrayList<File>()
            var kept = false
            try {
                kept = extract(context, files)
            } finally {
                if (!kept) files.forEach { it.delete() }
                close()
            }
        }
    }

    private suspend fun extract(context: Context, files: MutableList<File>): Boolean {
        val video = state.scene.layer(videoId) ?: return false
        val uri = openableUri(video.mediaFill?.uri ?: return false)
        val durationUs = state.scene.media(uri)?.duration ?: 0
        val chosen = tracks.filter { it.index in ticked }
        val written = chosen.count { !it.played }
        val sounds = ArrayList<Pair<String, MediaDeclaration?>>()
        val unread = ArrayList<SoundTrack>()
        for (track in chosen) {
            val name = listOf(video.label, track.title(context)).filter { it.isNotBlank() }.joinToString(" - ")
            if (track.played) {
                sounds += name to null
                continue
            }
            val before = files.size
            val file = withContext(Dispatchers.IO) { aiFile(context, "m4a") }.also { files += it }
            try {
                val media = withContext(Dispatchers.IO) {
                    extractSoundTrack(context, uri, AudioJob(false, SoundKbps.last(), track.aac, track.index), durationUs, file) {
                        val now = ((before + it) * 100 / written).toInt().coerceIn(0, 100)
                        if (percent != now) percent = now
                    }
                    val length = checkNotNull(audioDeclaration(context, Uri.fromFile(file))?.duration?.takeIf { it > 0 })
                    aiMedia(context, file, "audio/mp4", mapOf("duration" to "$length")).declaration
                }
                sounds += name to MediaDeclaration(media.node.with("title", name))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AMAudio", "cannot extract sound track ${track.index + 1} of $uri", e)
                file.delete()
                unread += track
            }
        }
        if (unread.isNotEmpty()) Toast.makeText(context, context.getString(R.string.sound_track_unread, unread.joinToString(", ") { it.title(context) }), Toast.LENGTH_LONG).show()
        val layer = state.scene.layer(videoId)
        if (sounds.isEmpty() || layer == null) return false
        state.edit { it.withExtracted(layer, sounds) }
        state.panel = EditorPanel.Tools
        return sounds.all { (_, media) -> media == null || state.scene.media(media.uri) != null }
    }
}
