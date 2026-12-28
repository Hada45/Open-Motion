package app.absentmotion.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.export.MediaStoreExport
import app.absentmotion.globalState
import app.absentmotion.library.Backup
import app.absentmotion.library.MediaAccess
import app.absentmotion.library.ProjectStore
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.platform.ActivityResultContracts
import app.absentmotion.platform.Context
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.Log
import app.absentmotion.platform.Toast
import app.absentmotion.platform.Uri
import app.absentmotion.platform.rememberLauncherForActivityResult
import app.absentmotion.platform.rememberStorageAccess
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

internal object PresetPreview {
    var media by globalState { mutableStateOf<MediaDeclaration?>(null) }
}

internal suspend fun loadPresetsReported(context: Context, uri: Uri, onLoaded: () -> Unit) {
    val count = try {
        withContext(Dispatchers.IO) { loadPresets(context, uri) }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("AMPresets", "cannot load presets", e)
        -1
    }
    Toast.makeText(context, if (count < 0) context.getString(R.string.presets_load_failed) else context.getString(R.string.presets_loaded, count.toString()), Toast.LENGTH_SHORT).show()
    if (count > 0) { app.absentmotion.ui.export.PresetSharing.revision++; onLoaded() }
}

@Composable
internal fun rememberPresetLoader(onLoaded: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                loadPresetsReported(context, uri, onLoaded)
            } finally {
                busy = false
            }
        }
    }
    return { picker.launch(arrayOf("*/*")) }
}

private fun loadPresets(context: Context, uri: Uri): Int {
    val file = File.createTempFile("presets-", ".load", context.cacheDir)
    try {
        (context.contentResolver.openInputStream(uri) ?: return -1).use { input -> file.outputStream().use { input.copyTo(it) } }
        if (!Backup.isBackup(file)) return if (runCatching { app.absentmotion.library.addPresetBundle(context, file) }.isSuccess) 1 else -1
        val external = context.getExternalFilesDir(null)
        return Backup.restorePresets(ProjectStore(context), context.filesDir, file, MediaAccess.forPhone(context.filesDir, external))
    } finally {
        file.delete()
    }
}

internal suspend fun savePresets(context: Context): String = try {
    withContext(Dispatchers.IO) {
        val name = "OpenMotionNative-presets-${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm"))}.${Backup.EXTENSION}"
        MediaStoreExport(context).save(null, name, "application/octet-stream") { Backup.writePresets(context.filesDir, it) }
        context.getString(R.string.presets_backed_up, name)
    }
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Exception) {
    Log.w("AMPresets", "cannot back up presets", e)
    context.getString(R.string.backup_error_generic, e.message ?: e.javaClass.simpleName)
}

@Composable
internal fun PresetTools(hasPresets: Boolean, onLoaded: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val load = rememberPresetLoader(onLoaded)
    val storage = rememberStorageAccess()
    val picker = app.absentmotion.platform.rememberMediaPicker { uri ->
        if (uri != null) runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        if (uri != null) scope.launch {
            val media = app.absentmotion.media.mediaDeclaration(context, uri)
            if (media != null) PresetPreview.media = media
            else Toast.makeText(context, context.getString(R.string.library_err_unsupported_type), Toast.LENGTH_SHORT).show()
        }
    }
    fun backUp() {
        if (!storage.ready(::backUp)) return
        scope.launch {
            val message = savePresets(context)
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
    val chosen = PresetPreview.media
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(Am.Card)
                .clickable(role = Role.Button) { picker.launch() }.padding(start = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(HomeIcons.Picture, null, Modifier.size(22.dp), tint = Am.Navy)
            Text(
                chosen?.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.presets_preview_on), Modifier.weight(1f).padding(vertical = 8.dp),
                color = Am.Navy, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (chosen != null) Box(Modifier.size(48.dp).clickable(role = Role.Button) { PresetPreview.media = null }, Alignment.Center) {
                Icon(HomeIcons.Close, stringResource(R.string.presets_preview_clear), Modifier.size(20.dp), tint = Am.HomeMid)
            } else Icon(HomeIcons.ChevronRight, null, Modifier.padding(end = 14.dp).size(18.dp), tint = Am.HomeMid)
        }
        val save = stringResource(R.string.presets_back_up)
        val get = stringResource(R.string.presets_load)
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val size = importTextSize(listOf(save, get), (maxWidth - 8.dp) / 2 - 60.dp)
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PresetToolButton(HomeIcons.Download, save, size, Modifier.weight(1f), hasPresets, ::backUp)
                PresetToolButton(HomeIcons.ImportFile, get, size, Modifier.weight(1f), true, load)
            }
        }
    }
}

@Composable
private fun PresetToolButton(icon: ImageVector, label: String, size: androidx.compose.ui.unit.TextUnit, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier.fillMaxHeight().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(Am.Card)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = if (enabled) Am.Navy else Am.HomeDim)
        Text(label, Modifier.weight(1f), color = if (enabled) Am.Navy else Am.HomeDim, fontSize = size, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 2)
    }
}
