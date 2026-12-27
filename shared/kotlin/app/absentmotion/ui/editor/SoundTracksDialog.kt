package app.absentmotion.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import app.absentmotion.R
import app.absentmotion.editor.SoundTrackPick
import app.absentmotion.platform.LocalContext
import app.absentmotion.ui.AppDialog
import app.absentmotion.ui.home.DialogPill
import app.absentmotion.ui.theme.Am

@Composable
internal fun SoundTracksDialog(pick: SoundTrackPick) {
    val context = LocalContext.current
    val scope = LocalEditorScope.current
    val percent = pick.percent
    app.absentmotion.ui.theme.ThemeFade.Hold(percent != null)
    AppDialog(
        onDismissRequest = pick::cancel,
        properties = DialogProperties(dismissOnClickOutside = percent == null),
        title = { Text(stringResource(R.string.menu_extract_audio)) },
        text = {
            Column(if (percent != null) Modifier.keepScreenOn() else Modifier) {
                Column(Modifier.weight(1f, fill = false).heightIn(max = 280.dp).deskVerticalScroll()) {
                    TrackRow(stringResource(R.string.midi_all_tracks), pick.all, percent == null, pick::tickAll)
                    for (track in pick.tracks) TrackRow(track.details(context), track.index in pick.ticked, percent == null) { pick.tick(track.index) }
                }
                Box(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = with(LocalDensity.current) { 40.sp.toDp() }), contentAlignment = Alignment.CenterStart) {
                    Text(stringResource(R.string.sound_tracks_about), if (percent == null) Modifier else Modifier.alpha(0f).clearAndSetSemantics { }, color = Am.Caption, fontSize = 12.sp, lineHeight = 17.sp)
                    if (percent != null) Column {
                        Text(stringResource(R.string.tools_extracting, percent), color = Am.OnDark, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        LinearProgressIndicator(progress = { percent / 100f }, Modifier.fillMaxWidth().padding(top = 8.dp), color = Am.Accent)
                    }
                }
            }
        },
        confirmButton = { DialogPill(stringResource(R.string.menu_extract_audio), enabled = percent == null && pick.ticked.isNotEmpty()) { pick.start(context, scope) } },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true, onClick = pick::cancel) },
        containerColor = Am.Field, titleContentColor = Am.OnDark, textContentColor = Am.OnDark,
    )
}

@Composable
private fun TrackRow(text: String, on: Boolean, enabled: Boolean, onTick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).alpha(if (enabled) 1f else DimAlpha).toggleable(on, enabled = enabled, role = Role.Checkbox) { onTick() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(on, null, colors = CheckboxDefaults.colors(checkedColor = Am.Accent, uncheckedColor = Am.OnDark, checkmarkColor = Am.OnAccent))
        Text(text, Modifier.padding(start = 8.dp), color = Am.OnDark, fontSize = 15.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
