package app.absentmotion.pc.mcp

import android.content.Context
import androidx.compose.ui.graphics.toArgb
import app.absentmotion.engine.EngineThread
import app.absentmotion.library.ProjectId
import app.absentmotion.library.ProjectStore
import app.absentmotion.model.Scene
import app.absentmotion.ui.theme.Am
import java.io.File
import java.util.Properties
import java.util.concurrent.Executors

object McpSwitch {
    const val KEY = "mcpEnabled"

    fun enabled(data: File = android.content.Desk.dataDir): Boolean = runCatching {
        Properties().also { p -> data.resolve("prefs/settings.properties").inputStream().use(p::load) }.getProperty(KEY) == "true"
    }.getOrDefault(false)
}

object McpLocks {
    private fun dir(data: File) = data.resolve("open-projects")

    fun hold(id: String?, data: File = android.content.Desk.dataDir) {
        val folder = dir(data)
        folder.listFiles()?.forEach { f -> if (f.readText().trim() == "${ProcessHandle.current().pid()}") f.delete() }
        if (id == null || !ProjectId.matches(id)) return
        folder.mkdirs()
        folder.resolve(id).writeText("${ProcessHandle.current().pid()}\n")
    }

    fun openElsewhere(id: String, data: File = android.content.Desk.dataDir): Boolean {
        val file = dir(data).resolve(id).takeIf { it.isFile } ?: return false
        val pid = runCatching { file.readText().trim().toLong() }.getOrNull() ?: return false
        if (pid == ProcessHandle.current().pid()) return false
        val written = file.lastModified()
        return ProcessHandle.of(pid).map { p -> p.isAlive && p.info().startInstant().map { it.toEpochMilli() <= written + 2000 }.orElse(true) }.orElse(false)
    }
}

class McpProjects(val context: Context, val store: ProjectStore = ProjectStore(context), private val thumbnails: Boolean = true) {
    private val history = HashMap<String, ArrayDeque<String>>()
    private val saved = HashMap<String, String>()
    private val engineLock = Any()
    private var engineNow: EngineThread? = null
    private val painter = Executors.newSingleThreadExecutor { Thread(it, "mcp-pictures").apply { isDaemon = true } }
    private val painting = HashSet<String>()

    val engine: EngineThread get() = synchronized(engineLock) { engineNow ?: EngineThread(background = Am.PreviewBg.toArgb(), context = context).also { engineNow = it } }

    fun check(id: String): String {
        if (!ProjectId.matches(id)) throw ToolError("That is not a project id. Use list_projects to see the ids.")
        if (!store.exists(id)) throw ToolError("There is no project with the id $id.")
        return id
    }

    fun scene(id: String): Scene = store.load(check(id)) ?: throw ToolError("The project could not be read. It may be damaged.")

    fun assertClosed(id: String) {
        if (McpLocks.openElsewhere(id)) throw ToolError("This project is open in AbsentMotion. Close it first.")
    }

    @Synchronized
    fun edit(id: String, change: (Scene) -> Scene): Scene {
        assertClosed(id)
        val scene = scene(id)
        val next = change(scene)
        if (next.node === scene.node) return scene
        val before = store.text(id).orEmpty()
        val stack = history.getOrPut(id) { ArrayDeque() }
        if (saved[id] != null && saved[id] != before) stack.clear()
        store.save(id, next)
        stack.addLast(before)
        while (stack.size > MAX_HISTORY || stack.sumOf { it.length.toLong() } > MAX_HISTORY_CHARS && stack.size > 1) stack.removeFirst()
        saved[id] = store.text(id).orEmpty()
        refreshPicture(id)
        return next
    }

    @Synchronized
    fun undo(id: String): Int {
        check(id)
        assertClosed(id)
        val stack = history[id]
        if (stack != null && saved[id] != null && saved[id] != store.text(id)) stack.clear()
        val previous = stack?.removeLastOrNull() ?: throw ToolError("There is nothing to undo in this project.")
        store.save(id, previous)
        saved[id] = store.text(id).orEmpty()
        refreshPicture(id)
        return stack.size
    }

    private fun refreshPicture(id: String) {
        if (!thumbnails) return
        synchronized(painting) { if (!painting.add(id)) return }
        painter.execute {
            try {
                synchronized(painting) { painting.remove(id) }
                val scene = store.load(id) ?: return@execute
                val side = maxOf(scene.width, scene.height, 1)
                kotlinx.coroutines.runBlocking { engine.stillPng(scene, 0, (256 * scene.width / side).coerceAtLeast(1), (256 * scene.height / side).coerceAtLeast(1), store.thumbnailFile(id)) }
            } catch (e: Throwable) {
                System.err.println("mcp picture: $e")
            }
        }
    }

    fun finish() {
        painter.shutdown()
        painter.awaitTermination(60, java.util.concurrent.TimeUnit.SECONDS)
        synchronized(engineLock) { engineNow?.close(); engineNow = null }
    }

    private companion object {
        const val MAX_HISTORY = 50
        const val MAX_HISTORY_CHARS = 96L shl 20
    }
}
