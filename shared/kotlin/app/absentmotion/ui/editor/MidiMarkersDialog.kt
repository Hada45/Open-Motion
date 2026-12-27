package app.absentmotion.ui.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.audio.MidiException
import app.absentmotion.audio.MidiFile
import app.absentmotion.audio.MidiProblem
import app.absentmotion.audio.MidiSong
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.markMidi
import app.absentmotion.platform.Toast
import app.absentmotion.ui.AppDialog
import app.absentmotion.ui.home.DialogPill
import app.absentmotion.ui.theme.Am
import app.absentmotion.library.readUpTo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class MidiLoad(val song: MidiSong?, val message: Int?)

internal suspend fun loadMidi(context: android.content.Context, uri: android.net.Uri): MidiLoad = try {
    val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readUpTo(MidiFile.MAX_BYTES + 1) } }
    if (bytes == null) MidiLoad(null, R.string.midi_unreadable)
    else MidiLoad(withContext(Dispatchers.Default) { MidiFile.parse(bytes) }, null)
} catch (e: MidiException) {
    MidiLoad(null, when (e.problem) {
        MidiProblem.NotMidi -> R.string.midi_not_midi
        MidiProblem.TooBig -> R.string.midi_too_big
        MidiProblem.TooMany -> R.string.midi_too_many
        MidiProblem.NoNotes -> R.string.midi_no_notes
    })
} catch (_: java.io.IOException) {
    MidiLoad(null, R.string.midi_unreadable)
}

@Composable
internal fun MidiMarkersDialog(state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var song by remember { mutableStateOf<MidiSong?>(null) }
    var choice by remember { mutableStateOf<Int?>(null) }
    var message by remember { mutableStateOf<Int?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            message = null
            song = null
            val loaded = loadMidi(context, uri)
            song = loaded.song
            message = loaded.message
            choice = null
        }
    }
    val loaded = song
    AppDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.midi_markers_title)) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                if (loaded == null) {
                    Text(stringResource(message ?: R.string.midi_from_playhead), color = Am.OnDark, fontSize = 14.sp)
                } else {
                    val rows = listOf<Int?>(null) + loaded.tracks.map { it.index }
                    for (row in rows) {
                        val label = if (row == null) stringResource(R.string.midi_all_tracks) else loaded.tracks.first { it.index == row }.let { t ->
                            stringResource(R.string.midi_track_row, t.name.ifEmpty { stringResource(R.string.midi_track_name, t.index + 1) }, t.notes)
                        }
                        Text(label, color = if (row == choice) Am.Accent else Am.OnDark, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable { choice = row }.padding(vertical = 10.dp))
                    }
                }
            }
        },
        confirmButton = {
            if (loaded == null) DialogPill(stringResource(R.string.midi_choose_file)) { pick.launch(arrayOf("*/*")) }
            else DialogPill(stringResource(R.string.midi_place)) {
                val added = state.markMidi(loaded, choice)
                Toast.makeText(context, context.resources.getQuantityString(R.plurals.midi_markers_added, added, added.toString()), Toast.LENGTH_SHORT).show()
                onClose()
            }
        },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true, onClick = onClose) },
        containerColor = Am.Field, titleContentColor = Am.OnDark, textContentColor = Am.OnDark,
    )
}
