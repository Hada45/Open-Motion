package app.absentmotion.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.globalState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class Folder(val id: String, val name: String, val assets: Boolean, val items: Set<String> = emptySet())

class Folders(private val file: File) {
    var all by globalState { mutableStateOf(load()) }
        private set
    var open by globalState { mutableStateOf<String?>(null) }

    fun opened(assets: Boolean): Folder? = all.firstOrNull { it.id == open && it.assets == assets }

    fun of(info: ProjectInfo): Folder? = all.firstOrNull { it.assets == info.isElement && info.id in it.items }

    fun create(name: String, assets: Boolean, ids: Collection<String>): Boolean {
        val clean = cleanName(name).ifEmpty { return false }
        return change { list -> list.adding(Folder(UUID.randomUUID().toString(), clean, assets), ids) }
    }

    fun rename(id: String, name: String): Boolean {
        val clean = cleanName(name).ifEmpty { return false }
        return change { list -> list.map { if (it.id == id) it.copy(name = clean) else it } }
    }

    fun delete(id: String): Boolean = change { list -> list.filter { it.id != id } }

    fun move(ids: Collection<String>, folder: String?): Boolean = change { list -> list.moving(ids, folder) }

    fun made(id: String, assets: Boolean) {
        opened(assets)?.let { move(listOf(id), it.id) }
    }

    fun follow(id: String, copy: String) {
        all.firstOrNull { id in it.items }?.let { move(listOf(copy), it.id) }
    }

    fun merge(text: String, present: (String) -> String?): Boolean {
        val found = runCatching { parse(text) }.getOrDefault(emptyList()).take(MAX_MERGED)
        return change { list ->
            found.fold(list) { now, folder ->
                val free = folder.items.mapNotNull(present).filter { id -> now.none { id in it.items } }
                now.adding(folder.copy(items = emptySet()), free)
            }
        }
    }

    private fun List<Folder>.adding(folder: Folder, ids: Collection<String>): List<Folder> {
        val same = firstOrNull { it.id == folder.id } ?: firstOrNull { it.assets == folder.assets && it.name.equals(folder.name, ignoreCase = true) }
        return (if (same == null) this + folder else this).moving(ids, (same ?: folder).id)
    }

    private fun List<Folder>.moving(ids: Collection<String>, folder: String?): List<Folder> =
        map { it.copy(items = if (it.id == folder) it.items + ids else it.items - ids.toSet()) }

    private fun change(next: (List<Folder>) -> List<Folder>): Boolean = synchronized(this) {
        val now = next(all)
        val saved = now == all || runCatching { writeAtomically(file, toJson(now)) }.isSuccess
        if (saved) all = now
        saved
    }

    private fun load(): List<Folder> {
        if (!file.exists()) return emptyList()
        return runCatching { parse(file.readText()) }.getOrElse {
            runCatching { replaceAtomically(file, File(file.path + ".unreadable")) }
            emptyList()
        }
    }

    companion object {
        const val FILE = "folders.json"
        const val MAX_NAME = 80
        private const val MAX_MERGED = 1000
        private val kept = HashMap<String, Folders>()

        fun at(root: File): Folders = synchronized(kept) { kept.getOrPut(root.absolutePath) { Folders(File(root, FILE)) } }

        fun cleanName(text: String): String {
            val line = text.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()
            if (line.length <= MAX_NAME) return line
            return line.take(if (line[MAX_NAME - 1].isHighSurrogate()) MAX_NAME - 1 else MAX_NAME).trim()
        }

        internal fun toJson(folders: List<Folder>): String = JSONObject().put("version", 1).put("folders", JSONArray().apply {
            for (f in folders) put(JSONObject().put("id", f.id).put("name", f.name).put("assets", f.assets).put("items", JSONArray(f.items.toList())))
        }).toString(1)

        internal fun parse(text: String): List<Folder> {
            val list = JSONObject(text).getJSONArray("folders")
            val placed = HashSet<String>()
            return (0 until list.length()).mapNotNull { i ->
                val f = list.optJSONObject(i) ?: return@mapNotNull null
                val id = f.optString("id").ifEmpty { return@mapNotNull null }
                val name = cleanName(f.optString("name")).ifEmpty { return@mapNotNull null }
                val items = f.optJSONArray("items") ?: JSONArray()
                Folder(id, name, f.optBoolean("assets"), (0 until items.length()).map { items.optString(it) }.filterTo(LinkedHashSet()) { it.isNotEmpty() && placed.add(it) })
            }.distinctBy { it.id }
        }
    }
}
