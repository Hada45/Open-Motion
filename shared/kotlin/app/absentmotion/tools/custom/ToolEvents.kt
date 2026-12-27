package app.absentmotion.tools.custom

import android.content.Context
import app.absentmotion.globalState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import app.absentmotion.platform.PlatformFeatures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Backdrop(val tool: String, val colours: List<String>, val angle: Double)

object ToolEffects {
    var backdrop by globalState { mutableStateOf<Backdrop?>(null) }
        private set
    private var loaded = false
    val badges = globalState { mutableStateMapOf<String, String>() }
    private val toasts = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun toast(key: String, text: String) { if (text.isBlank()) toasts.remove(key) else toasts[key] = text }
    fun takeToast(key: String): String? = toasts.remove(key)
    val haptics = MutableSharedFlow<HapticFeedbackType>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val recent = ArrayDeque<Long>()

    private fun file(context: Context) = File(context.filesDir, "tools/.backdrop.json")

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        backdrop = runCatching {
            val json = JSONObject(file(context).readText())
            val colours = json.getJSONArray("colours").let { a -> List(a.length()) { a.getString(it) } }
            Backdrop(json.getString("tool"), colours, json.getDouble("angle")).takeIf { colours.size in 2..4 && colours.all { Regex("#[0-9A-F]{6}").matches(it) } }
        }.getOrNull()
    }

    internal fun setBackdrop(context: Context, value: Backdrop) {
        file(context).parentFile?.mkdirs()
        app.absentmotion.library.writeAtomically(file(context), JSONObject().put("tool", value.tool).put("colours", JSONArray(value.colours)).put("angle", value.angle).toString(), sync = false)
        loaded = true
        backdrop = value
    }

    internal fun clearBackdrop(context: Context, tool: String) {
        if (backdrop?.tool != tool && backdrop != null) return
        file(context).delete()
        loaded = true
        backdrop = null
    }

    internal fun badge(tool: String, text: String) {
        if (text.isEmpty()) badges.remove(tool) else badges[tool] = text
    }

    @Synchronized
    internal fun haptic(kind: String): Boolean {
        val type = when (kind) {
            "tick" -> HapticFeedbackType.SegmentTick
            "click" -> HapticFeedbackType.ContextClick
            "heavy" -> HapticFeedbackType.LongPress
            "double" -> HapticFeedbackType.Confirm
            else -> throw ToolStop("haptics.play needs tick, click, heavy or double")
        }
        if (PlatformFeatures.desktop) return false
        val now = System.currentTimeMillis()
        while (recent.isNotEmpty() && now - recent.first() > 60_000) recent.removeFirst()
        if (recent.size >= 30 || recent.count { now - it < 1000 } >= 4) return false
        recent.addLast(now)
        return haptics.tryEmit(type)
    }

    fun forget(context: Context, tool: String) {
        badges.remove(tool)
        clearBackdrop(context, tool)
    }
}

object ToolSettings {
    private fun file(context: Context, tool: InstalledTool) = File(File(context.filesDir, "tool-data"), tool.key + "/settings.json")

    fun values(context: Context, tool: InstalledTool): Map<String, Any?> {
        val saved = runCatching { JSONObject(file(context, tool).readText()) }.getOrNull()
        return tool.manifest.settings.associate { field ->
            val raw = saved?.opt(field.id)
            field.id to when (field.type) {
                "number" -> (raw as? Number)?.toDouble()?.takeIf { it.isFinite() }?.coerceIn(field.min, field.max) ?: field.default
                "choice" -> (raw as? Number)?.toInt()?.takeIf { it in field.options.indices } ?: field.default
                "switch" -> raw as? Boolean ?: field.default
                "text" -> (raw as? String)?.take(500) ?: field.default
                "colour" -> (raw as? String)?.takeIf { Regex("#[0-9A-F]{6}").matches(it) } ?: field.default
                else -> field.default
            }
        }
    }

    fun save(context: Context, tool: InstalledTool, values: Map<String, Any?>) {
        val target = file(context, tool)
        target.parentFile?.mkdirs()
        app.absentmotion.library.writeAtomically(target, JSONObject(values.filterKeys { k -> tool.manifest.settings.any { it.id == k } }).toString(), sync = false)
    }
}

sealed interface EventEnd {
    data object Done : EventEnd
    data class Failed(val message: String) : EventEnd
}

internal object ToolFailures {
    private val count = HashMap<String, Int>()

    @Synchronized
    fun record(tool: String, failed: Boolean): Boolean {
        val n = if (failed) (count[tool] ?: 0) + 1 else 0
        count[tool] = n
        return n >= 3
    }
}

suspend fun runToolEvent(context: Context, tool: InstalledTool, function: String, args: JSONArray, project: ToolProject?, store: ToolStore = ToolStore(context)): EventEnd = withContext(Dispatchers.IO) {
    val fresh = try { usableTool(store, tool) } catch (e: ToolProblem) { return@withContext EventEnd.Failed(e.text.resolve(context)) }
    val session = ToolSession(context, fresh, File(context.filesDir, "tool-data"), project, {}, {}, function == "onTick", coroutineContext[Job])
    val end = try {
        when (val outcome = ToolJs.call(fresh.script, function, args.toString(), session.calls, session.host, JsLimits.Event.forTool(fresh.signed, app.absentmotion.ai.aiRam(context)))) {
            is JsOutcome.Done -> {
                session.commit()
                EventEnd.Done
            }
            is JsOutcome.Failed -> EventEnd.Failed(outcome.message.lineSequence().first())
            is JsOutcome.Limit -> EventEnd.Failed(outcome.message)
            JsOutcome.Stopped -> EventEnd.Failed("stopped")
        }
    } finally {
        session.close()
    }
    if (end is EventEnd.Failed) ensureActive()
    if (ToolFailures.record(fresh.key, end is EventEnd.Failed)) {
        store.setEnabled(fresh, false)
        ToolEffects.badge(fresh.key, "")
        withContext(Dispatchers.Main) { ToolsChanged.bump() }
    }
    end
}

object ToolsChanged {
    var revision by globalState { mutableStateOf(0) }
        private set

    fun bump() { revision++ }
}
