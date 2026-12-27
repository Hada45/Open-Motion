package app.absentmotion.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.absentmotion.editor.EditorState
import app.absentmotion.model.Layer
import app.absentmotion.platform.Context
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.Toast
import app.absentmotion.tools.custom.EventEnd
import app.absentmotion.tools.custom.InstalledTool
import app.absentmotion.tools.custom.Perm
import app.absentmotion.tools.custom.ToolEffects
import app.absentmotion.tools.custom.ToolSettings
import app.absentmotion.tools.custom.runToolEvent
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal class ToolButtonUi(val label: String, val icon: ImageVector, val busy: Boolean, val press: () -> Unit)

private fun jsonOfValue(value: Any?): Any? = when (value) {
    null -> JSONObject.NULL
    is Map<*, *> -> JSONObject().also { o -> value.forEach { (k, v) -> o.put(k.toString(), jsonOfValue(v)) } }
    is List<*> -> JSONArray(value.map(::jsonOfValue))
    is Float -> if (value.isFinite()) value.toDouble() else JSONObject.NULL
    is Double -> if (value.isFinite()) value else JSONObject.NULL
    else -> value
}

internal suspend fun toolEvent(state: EditorState, context: Context, tool: InstalledTool, extra: Map<String, Any?> = emptyMap(), layers: Boolean = true): JSONObject = withContext(Dispatchers.IO) {
    val project = state.toolProject(context)
    val event = JSONObject()
    val head = if (Perm.Project in tool.manifest.perms) project.info() else mapOf("id" to state.projectId, "name" to state.project.title)
    event.put("project", jsonOfValue(head))
    if (layers && Perm.Project in tool.manifest.perms) {
        event.put("layers", jsonOfValue(project.layers()))
        event.put("selected", JSONArray(listOfNotNull(state.selectedId?.toString())))
    }
    event.put("settings", jsonOfValue(ToolSettings.values(context, tool)))
    extra.forEach { (k, v) -> event.put(k, jsonOfValue(v)) }
    event
}

@Composable
internal fun rememberToolButtons(state: EditorState, layer: Layer?): List<ToolButtonUi> {
    if (layer == null) return emptyList()
    val context = LocalContext.current
    val scope = LocalEditorScope.current
    val tools = app.absentmotion.ui.home.rememberUserTools().filter { it.usable && it.manifest.buttons.isNotEmpty() }
    val busy = remember { mutableStateMapOf<String, Boolean>() }
    val logos = remember(tools) { tools.associate { it.key to app.absentmotion.ui.home.toolLogo(it) } }
    val kind = layer.publicKind()
    return tools.flatMap { tool ->
        val logo = logos[tool.key] ?: app.absentmotion.ui.home.HomeIcons.ToolsTab
        tool.manifest.buttons.filter { it.kinds.isEmpty() || kind in it.kinds }.map { button ->
            val key = tool.key + "/" + button.id
            ToolButtonUi(button.label, logo, busy[key] == true) {
                state.playing = false
                busy[key] = true
                scope.launch {
                    try {
                        val event = toolEvent(state, context, tool)
                        val end = runToolEvent(context, tool, "onButton", JSONArray().put(button.id).put(event), state.toolProject(context))
                        if (end is EventEnd.Failed) Toast.makeText(context, tool.manifest.name + ": " + end.message.take(200), Toast.LENGTH_LONG).show()
                        else app.absentmotion.tools.custom.ToolEffects.takeToast(tool.key)?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
                    } finally {
                        busy.remove(key)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ToolTicks(state: EditorState) {
    val context = LocalContext.current
    val tools = app.absentmotion.ui.home.rememberUserTools().filter { it.usable && it.manifest.ticks }
    if (tools.isEmpty()) return
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val front = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    val opened = remember { System.currentTimeMillis() }
    val edited = remember { longArrayOf(System.currentTimeMillis()) }
    LaunchedEffect(state) { snapshotFlow { state.project.node }.collect { edited[0] = System.currentTimeMillis() } }
    LaunchedEffect(tools, front) {
        if (!front) return@LaunchedEffect
        while (true) {
            delay(1000)
            for (tool in tools) {
                val now = System.currentTimeMillis()
                val event = toolEvent(state, context, tool, mapOf("openMs" to now - opened, "idleMs" to now - edited[0], "playing" to state.playing), layers = false)
                runToolEvent(context, tool, "onTick", JSONArray().put(event), null)
            }
        }
    }
}

@Composable
internal fun rememberToolBadges(): List<String> {
    val badges = ToolEffects.badges
    if (badges.isEmpty()) return emptyList()
    val tools = app.absentmotion.ui.home.rememberUserTools().filter { it.usable && it.manifest.badge }.map { it.key }.toSet()
    return badges.filterKeys { it in tools }.values.take(2)
}

@Composable
internal fun ToolBadges() {
    val badges = rememberToolBadges()
    if (badges.isEmpty()) return
    Row(Modifier.padding(horizontal = 4.dp)) {
        badges.forEach { text ->
            Text(text, Modifier.padding(horizontal = 2.dp).clip(RoundedCornerShape(6.dp)).background(Am.Field).padding(horizontal = 6.dp, vertical = 3.dp),
                color = Am.OnDark, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}
