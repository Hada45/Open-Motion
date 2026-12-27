package app.absentmotion.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.library.ProjectStore
import app.absentmotion.ui.AppDialog
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun RecentlyDeletedDialog(store: ProjectStore, onClose: () -> Unit, onChanged: () -> Unit) {
    var rev by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val ai = androidx.compose.ui.platform.LocalContext.current.getExternalFilesDir(null)?.resolve("ai")
    val items by produceState<List<ProjectStore.Trashed>?>(null, rev) { value = withContext(Dispatchers.IO) { store.trashed() } }
    var busy by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    fun act(work: () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            val failed = withContext(Dispatchers.IO) { runCatching(work).exceptionOrNull() }
            if (failed != null) android.widget.Toast.makeText(context, failed.message ?: failed.javaClass.simpleName, android.widget.Toast.LENGTH_LONG).show()
            busy = false
            rev++
            onChanged()
        }
    }
    AppDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.home_recently_deleted), color = Am.Navy) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val list = items.orEmpty()
                if (items != null && list.isEmpty()) Text(stringResource(R.string.home_recently_deleted_empty), color = Am.Navy, fontSize = 15.sp)
                for (item in list) Column(Modifier.fillMaxWidth()) {
                    Text(item.title, color = Am.Navy, fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        DialogPill(stringResource(R.string.restore)) { act { store.restoreTrashed(item.id) } }
                        DialogPill(stringResource(R.string.home_delete_now), primary = false) { act { store.deleteNow(item.id, ai) } }
                    }
                }
            }
        },
        confirmButton = { DialogPill(stringResource(R.string.done), primary = false, onClick = onClose) },
        containerColor = Am.Card,
    )
}

@Composable
internal fun deleteNote(users: List<String>): String = listOfNotNull(
    if (users.isEmpty()) null else stringResource(R.string.home_delete_asset_used, users.take(6).joinToString(", ") + if (users.size > 6) ", …" else ""),
    stringResource(R.string.home_delete_kept),
).joinToString("\n\n")

internal suspend fun discard(context: app.absentmotion.platform.Context, store: ProjectStore, ids: Set<String>) {
    val failed = withContext(Dispatchers.IO) { runCatching { store.delete(ids, context.getExternalFilesDir(null)?.resolve("ai"), keep = true) }.exceptionOrNull() } ?: return
    app.absentmotion.platform.Log.w("AMStore", "cannot delete", failed)
    app.absentmotion.platform.Toast.makeText(context, context.getString(R.string.backup_error_generic, failed.message.orEmpty().take(80)), app.absentmotion.platform.Toast.LENGTH_LONG).show()
}
