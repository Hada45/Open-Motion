package app.absentmotion.ui.home

import android.net.Uri
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.absentmotion.R
import app.absentmotion.export.formatBytes
import app.absentmotion.platform.LocalContext
import app.absentmotion.tools.ExtractChoice
import app.absentmotion.tools.FALLBACK_SOUND_KBPS
import app.absentmotion.tools.SoundKbps
import app.absentmotion.tools.SoundTrack
import app.absentmotion.tools.canCopySound
import app.absentmotion.tools.clockWhole
import app.absentmotion.tools.estimateAudio
import app.absentmotion.tools.extractAudio
import app.absentmotion.tools.planTracks
import app.absentmotion.tools.soundTracks

@Composable
internal fun ExtractAudioScreen(initial: Uri? = null, onClose: () -> Unit) {
    val context = LocalContext.current
    val work = rememberToolWork()
    val pick = rememberVideoPick(initial) { work.cancel(); work.reset() }
    var choice by remember { mutableStateOf(ExtractChoice()) }
    val picked = pick.picked
    val source = picked?.source
    val tracks by produceState(emptyList<SoundTrack>(), picked) {
        value = emptyList()
        if (picked != null) value = soundTracks(context, picked.uri.toString()).takeIf { it.size > 1 }.orEmpty()
    }
    var chosen by remember(tracks) { mutableIntStateOf(tracks.indexOfFirst { it.known }.coerceAtLeast(0)) }
    LaunchedEffect(picked) { choice = ExtractChoice(false, if (source?.audioAac == true) 0 else SoundKbps[1]) }
    val hasSound = source?.audio == true
    val wanted = if (chosen < tracks.size) listOf(tracks[chosen]) else tracks
    val jobs = remember(source, choice, wanted) { source?.let { planTracks(it, choice, wanted) }.orEmpty() }
    val canCopy = source != null && canCopySound(source, choice, wanted)
    val kbps = if (canCopy) listOf(0) + SoundKbps else SoundKbps
    val length = clockWhole(source?.durationUs ?: 0)
    val hint = when {
        picked == null -> stringResource(R.string.tools_choose_first)
        !hasSound -> stringResource(R.string.tools_no_sound)
        jobs.isNotEmpty() -> stringResource(R.string.tools_extract_estimate, formatBytes(jobs.sumOf { estimateAudio(it, source.durationUs) }), length)
        else -> null
    }
    val back = { if (work.running) work.cancel() else onClose() }
    ToolSheet(stringResource(R.string.tools_extract), back, bottom = {
        ToolBar(
            work, hint, picked != null && !hasSound,
            (work.step as? ToolStep.Done)?.let { done ->
                val facts = stringResource(R.string.tools_done_facts, formatBytes(done.bytes), length)
                val unread = tracks.filter { it.index in done.result.unread }.joinToString(", ") { it.title(context) }
                if (unread.isEmpty()) facts else facts + "\n" + stringResource(R.string.sound_track_unread, unread)
            }.orEmpty(),
            R.string.tools_extracting, stringResource(R.string.tools_extract_start), HomeIcons.Audio, jobs.isNotEmpty(),
        ) {
            val media = picked ?: return@ToolBar
            work.start { progress -> extractAudio(context, media, jobs, progress) }
        }
    }, side = {
        Label(stringResource(R.string.compress_format))
        Chips(listOf("M4A", "MP3"), if (choice.mp3) 1 else 0, !work.running) { i ->
            work.change { choice = choice.copy(mp3 = i == 1, kbps = if (i == 1 && choice.kbps <= 0) SoundKbps[1] else choice.kbps) }
        }
        Label(stringResource(R.string.compress_quality))
        Chips(
            kbps.map { stringResource(when (it) { 0 -> R.string.compress_original; SoundKbps[0] -> R.string.compress_quality_small; SoundKbps[1] -> R.string.compress_quality_good; else -> R.string.compress_quality_best }) },
            kbps.indexOf(if (choice.kbps > 0 || canCopy) choice.kbps else FALLBACK_SOUND_KBPS).coerceAtLeast(0), !work.running,
        ) { i -> work.change { choice = choice.copy(kbps = kbps[i]) } }
        if (tracks.isNotEmpty()) {
            Label(stringResource(R.string.tools_sound_track))
            Chips(tracks.map { it.title(context) } + stringResource(R.string.midi_all_tracks), chosen, !work.running) { i -> work.change { chosen = i } }
        }
        Spacer(Modifier.height(24.dp))
    }) {
        Spacer(Modifier.height(20.dp))
        PickCard(picked, pick.problem != null, !work.running, R.string.tools_choose_video, pick.problem ?: R.string.compress_unreadable) { pick.launch() }
        val done = work.step as? ToolStep.Done
        if (done != null) SoundResult(done.result, length)
    }
}
