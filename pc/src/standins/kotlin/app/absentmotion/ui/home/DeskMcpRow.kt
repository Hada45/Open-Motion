package app.absentmotion.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.pc.mcp.McpSetup
import app.absentmotion.pc.mcp.McpSwitch
import app.absentmotion.ui.theme.Am

@Composable
internal fun DeskMcpRow() {
    val prefs = remember { android.content.SharedPreferences.named("settings") }
    var on by remember { mutableStateOf(prefs.getBoolean(McpSwitch.KEY, false)) }
    var copied by remember { mutableStateOf(false) }
    @Suppress("DEPRECATION") val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(2000); copied = false } }
    Divider(10.dp)
    SwitchRow(stringResource(R.string.desk_mcp_switch), on, enabled = true) { on = it; prefs.edit().putBoolean(McpSwitch.KEY, it).apply() }
    Column(Modifier.padding(start = 15.dp, end = 15.dp, bottom = 8.dp)) {
        Text(stringResource(R.string.desk_mcp_note), color = Am.HomeMid, fontSize = 12.sp, lineHeight = 16.sp)
        DialogPill(stringResource(if (copied) R.string.desk_mcp_copied else R.string.desk_mcp_copy), Modifier.padding(top = 8.dp), primary = false) {
            clipboard.setText(AnnotatedString(McpSetup.snippet()))
            copied = true
        }
    }
}
