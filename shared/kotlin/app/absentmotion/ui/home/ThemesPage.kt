package app.absentmotion.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.i18n.text
import app.absentmotion.library.AppSettings
import app.absentmotion.ui.AppDialog
import app.absentmotion.ui.onboarding.LookCard
import app.absentmotion.ui.onboarding.SystemLook
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.ThemeFade
import app.absentmotion.ui.theme.Themes

@Composable
internal fun ThemesPage(settings: AppSettings, onImport: () -> Unit, onClose: () -> Unit) {
    var deleting by remember { mutableStateOf<String?>(null) }
    ToolSheet(stringResource(R.string.community_filter_themes), onClose, closeButton = true, bottom = {
        BigButton(stringResource(R.string.settings_import_theme), Modifier.fillMaxWidth().padding(16.dp), onClick = onImport)
    }) {
        SystemLook(settings, Modifier.fillMaxWidth().padding(top = 12.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            val columns = (maxWidth / 172.dp).toInt().coerceIn(2, 5)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (line in settings.themes.filter { it.first != Themes.SYSTEM }.chunked(columns)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for ((id, label) in line) key(id) {
                        LookCard(settings, id, remember(id) { settings.palette(id) }, settings.themeName(id) ?: label.text(), Modifier.weight(1f), if (Themes.canDelete(id)) ({ deleting = id }) else null)
                    }
                    repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        for ((id, label) in settings.removedThemes) Row(
            Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(12.dp)).background(Am.Card).heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label.text(), Modifier.weight(1f), color = Am.HomeDim, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            DialogPill(stringResource(R.string.restore), primary = false) { settings.restoreTheme(id) }
        }
        Spacer(Modifier.padding(top = 16.dp))
    }
    val doomed = settings.themes.firstOrNull { it.first == deleting }
    if (doomed != null) AppDialog(
        onDismissRequest = { deleting = null },
        title = { Text(stringResource(R.string.settings_delete_model_title, settings.themeName(doomed.first) ?: doomed.second.text()), color = Am.Navy) },
        confirmButton = {
            DialogPill(stringResource(R.string.delete)) {
                deleting = null
                if (doomed.first == settings.theme) ThemeFade.change { settings.deleteTheme(doomed.first) } else settings.deleteTheme(doomed.first)
            }
        },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false) { deleting = null } },
    )
}
