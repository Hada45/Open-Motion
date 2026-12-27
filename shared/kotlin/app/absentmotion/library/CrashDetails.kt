package app.absentmotion.library

import app.absentmotion.model.Scene
import app.absentmotion.model.effects
import org.json.JSONObject
import java.util.Locale

internal class Ring<T : Any>(private val size: Int) {
    private val items = arrayOfNulls<Any>(size)
    private var added = 0L

    @Synchronized fun add(item: T) {
        items[(added % size).toInt()] = item
        added++
    }

    @Suppress("UNCHECKED_CAST")
    @Synchronized fun toList(): List<T> = (maxOf(0L, added - size) until added).map { items[(it % size).toInt()] as T }
}

internal class Crumb(val time: Long, val text: String)

internal class MemorySample(val appMb: Long, val freeMb: Long, val low: Boolean, val graphicsMb: Long = -1)

internal class Snapshot(val pid: Int, val doing: String, val context: String)

internal fun snapshotText(pid: Int, doing: String, context: String) = "pid=$pid\ndoing=$doing\n$context"

internal fun parseSnapshot(text: String): Snapshot? {
    val lines = text.split('\n', limit = 3)
    val pid = lines.getOrNull(0)?.removePrefix("pid=")?.toIntOrNull() ?: return null
    val doing = lines.getOrNull(1)?.takeIf { it.startsWith("doing=") }?.removePrefix("doing=") ?: return null
    return Snapshot(pid, doing, lines.getOrNull(2).orEmpty())
}

internal fun memoryLine(samples: List<MemorySample>): String? {
    if (samples.isEmpty()) return null
    val low = if (samples.any { it.low }) ", low memory" else ""
    val graphics = if (samples.any { it.graphicsMb >= 0 }) "; graphics ${samples.joinToString(" ") { if (it.graphicsMb >= 0) "${it.graphicsMb}" else "?" }}" else ""
    return "Memory, last minute (MB): app ${samples.joinToString(" ") { "${it.appMb}" }}$graphics; free ${samples.joinToString(" ") { "${it.freeMb}" }}$low"
}

private fun countText(counts: Map<String, Int>): String =
    counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).joinToString(", ") { if (it.value > 1) "${it.key} x${it.value}" else it.key }

internal fun projectSummary(scene: Scene): String {
    val kinds = HashMap<String, Int>()
    val effects = HashMap<String, Int>()
    val videos = LinkedHashMap<String, String>()
    var layers = 0
    fun walk(level: Scene, media: Map<String, app.absentmotion.model.MediaDeclaration>) {
        val known = media + level.media.associateBy { it.uri }
        for (layer in level.layers) {
            layers++
            val fill = layer.mediaFill
            val kind = when {
                fill?.video == true -> "video"
                fill != null -> "image"
                layer.kind == "embedScene" -> "group"
                layer.kind == "nullobj" -> "null"
                else -> layer.kind
            }
            kinds.merge(kind, 1, Int::plus)
            layer.effects.forEach { effect -> effect["id"]?.let { effects.merge(it, 1, Int::plus) } }
            if (fill?.video == true) videos.getOrPut(fill.uri) { known[fill.uri]?.takeIf { it.width > 0 && it.height > 0 }?.let { "${it.width}x${it.height}" } ?: "unknown size" }
            layer.nested?.let { walk(it, known) }
        }
    }
    walk(scene, emptyMap())
    val seconds = scene.totalTime / 1000
    return buildString {
        append("Project: ${scene.width}x${scene.height}, ${scene.fps} fps, ${seconds / 60}:${String.format(Locale.ROOT, "%02d", seconds % 60)}, $layers layers")
        if (kinds.isNotEmpty()) append(" (").append(countText(kinds)).append(')')
        if (videos.isNotEmpty()) append("\nVideo files: ${videos.size} (").append(countText(videos.values.groupingBy { it }.eachCount())).append(')')
        if (effects.isNotEmpty()) append("\nEffects: ").append(countText(effects).let { if (it.length > 600) it.take(600).substringBeforeLast(", ") + ", …" else it })
    }
}

internal fun layerCount(scene: Scene): Int = scene.layers.sumOf { 1 + (it.nested?.let(::layerCount) ?: 0) }

internal fun likelyCause(layers: Int, totalMb: Long, freeMb: Long, lowMemory: Boolean): String? {
    fun gb(mb: Long) = String.format(Locale.ROOT, "%.1f GB", mb / 1024.0)
    val heavy = layers >= HEAVY_LAYERS
    val starved = lowMemory || freeMb in 0 until 800
    val weak = totalMb in 1 until 4 * 1024
    val device = "this device (${gb(totalMb)} RAM, ${gb(freeMb)} free)"
    return when {
        heavy && (starved || weak || totalMb in 1 until 8 * 1024) -> "Likely cause: this project is very heavy ($layers layers) for $device. It might be because of your device: big projects can freeze or close on phones with less memory. Splitting the project into smaller ones or groups, and closing other apps, can help."
        heavy -> "Likely cause: this project is very heavy ($layers layers). It might be because of your device not keeping up with that many layers. Splitting the project into smaller ones or groups can help."
        starved -> "Likely cause: $device was almost out of memory. It might be because of your device. Closing other apps can help."
        weak -> "Likely cause: $device has little memory. It might be because of your device."
        else -> null
    }
}

private const val HEAVY_LAYERS = 1000

internal fun projectBrief(scene: Scene): String = runCatching { projectSummary(scene).substringBefore('\n').removePrefix("Project: ").substringBefore(" (") }.getOrDefault("")

internal fun gpuText(info: String): String = runCatching {
    val json = JSONObject(info)
    val device = json.optString("device").ifEmpty { return "" }
    when (json.optString("backend")) {
        "gl" -> "$device (${json.optString("api")})"
        else -> {
            val v = json.optLong("driverVersion")
            "$device (Vulkan ${json.optString("api")}, driver ${v shr 22}.${(v shr 12) and 0x3ff}.${v and 0xfff}, ${json.optString("backend")})"
        }
    }
}.getOrDefault("")

internal fun errorLines(trace: String): String {
    val lines = trace.lineSequence().map { it.trim() }.toList()
    return listOfNotNull(
        lines.firstOrNull()?.let { "Error: $it" },
        lines.firstOrNull { it.startsWith("at app.absentmotion.") }?.let { "At: ${it.removePrefix("at ")}" },
        lines.lastOrNull { it.startsWith("Caused by: ") }?.let { "Cause: ${it.removePrefix("Caused by: ")}" },
    ).joinToString("\n")
}

internal fun fitReport(text: String, limit: Int = 3900): String {
    if (text.length <= limit) return text
    val cut = text.lastIndexOf('\n', limit - 2).takeIf { it > limit / 2 } ?: (limit - 2)
    return text.take(cut).trimEnd() + "\n…"
}

private val HomeFolders = Regex("""(?i)(?:\b[a-z]:)?[\\/]+(?:users|home)[\\/]+[^\\/\s"'<>;]+""")

internal fun redactHome(text: String, home: String? = System.getProperty("user.home")): String {
    var out = text
    if (!home.isNullOrBlank() && home.length > 1) out = out.replace(home, "~").replace(home.replace('\\', '/'), "~")
    return HomeFolders.replace(out, "~")
}

internal const val DRAWING_CRASH = "drawing-crash.txt"

internal fun drawingCrash(file: java.io.File, pid: Int?): String? = runCatching { file.readText() }.getOrNull()?.trim()
    ?.takeIf { pid != null && it.lineSequence().first() == "pid=$pid" }?.substringAfter('\n')

internal class HsErr(
    val pid: Int?, val version: String?, val problem: String, val pc: Long?, val module: String?, val thread: String?,
    val javaFrames: List<String>, val nativeFrames: List<String>, val seconds: Long?, val drivers: List<String>, val others: List<String>,
    val host: String?, val memory: String?, val forProbe: Boolean, val ours: Boolean,
)

private val PcAt = Regex("""\bpc=(0x[0-9a-fA-F]+)""")
private val FrameModule = Regex("""\[(?!0x)([^\]\s+]+)\+0x[0-9a-fA-F]+]""")
private val WindowsRange = Regex("""^0x([0-9a-fA-F]+) - 0x([0-9a-fA-F]+)\s+(.+)$""")
private val LinuxRange = Regex("""^([0-9a-fA-F]+)-([0-9a-fA-F]+)\s+\S+\s+\S+\s+\S+\s+\S+\s+(/.+)$""")
private val JavaMethod = Regex("""([\w$]+(?:[.$/][\w$<>]+)+)\(""")
private val ThreadName = Regex("""Current thread \([^)]*\):\s+\w+\s+"([^"]*)"""")
private val Elapsed = Regex("""elapsed time: ([0-9.]+) seconds""")
private val Pid = Regex("""\bpid=(\d+)""")
private val AppVersion = Regex("""-Djpackage\.app-version=(\S+)""")

private fun leaf(path: String) = path.trim().substringAfterLast('/').substringAfterLast('\\')

internal fun graphicsVendor(name: String): String? {
    val n = name.lowercase(Locale.ROOT)
    return when {
        listOf("igd", "igc", "igvk", "ig4icd", "ig7icd", "ig8icd", "ig9icd", "ig75icd", "iigd", "libvulkan_intel", "libigdgmm", "libigc").any(n::startsWith) -> "Intel"
        listOf("nvoglv", "nvwgf2um", "nvd3dum", "nvldumd", "nvgpucomp", "nvcuda", "nvapi", "libnvidia", "nvmii", "nv_disp", "nvlt", "nvdm", "nvami", "nvhm").any(n::startsWith) -> "NVIDIA"
        listOf("atio6axx", "atig6pxx", "atiumd", "aticfx", "atidxx", "amdvlk", "amdxc", "amdxn", "amdihk", "amdenc", "libvulkan_radeon", "u0").any(n::startsWith) -> "AMD"
        else -> null
    }
}

internal fun moduleDescription(name: String): String? {
    val n = name.lowercase(Locale.ROOT)
    graphicsVendor(n)?.let { return "$it graphics driver" }
    return when {
        n.startsWith("amdesktop") || n.startsWith("libamdesktop") -> "AbsentMotion engine"
        n.startsWith("skiko") || n.startsWith("libskiko") -> "window drawing"
        n.startsWith("jvm.") || n.startsWith("libjvm") -> "Java runtime"
        n.startsWith("vulkan-1") || n.startsWith("libvulkan") -> "Vulkan loader"
        n == "opengl32.dll" -> "Windows OpenGL"
        listOf("d3d12", "d3d11", "dxgi").any(n::startsWith) -> "Direct3D"
        n in setOf("ntdll.dll", "kernelbase.dll", "kernel32.dll", "ucrtbase.dll") -> "Windows"
        else -> null
    }
}

private val ProgramRoots = listOf("program files (x86)", "program files", "programdata", "appdata\\local", "appdata\\roaming", "appdata\\locallow")

private fun otherProgram(folder: String): String? {
    val parts = folder.replace('/', '\\').split('\\').filter { it.isNotEmpty() }
    val lower = parts.map { it.lowercase(Locale.ROOT) }
    if (lower.any { it == "absentmotion" } || lower.getOrNull(1) == "windows") return null
    for (root in ProgramRoots) {
        val segments = root.split('\\')
        val at = lower.windowed(segments.size).indexOfFirst { it == segments }
        if (at >= 0) return parts.getOrNull(at + segments.size)
    }
    return null
}

internal fun parseHsErr(text: String): HsErr? {
    if (!text.contains("A fatal error has been detected by the Java Runtime Environment")) return null
    val lines = text.lines()
    val header = lines.takeWhile { !it.startsWith("---------------") }
    val problem = (header.firstOrNull { it.contains(" at pc=") } ?: header.firstOrNull { it.startsWith("# ") && it.length > 3 && !it.contains("fatal error has been detected") })
        ?.removePrefix("#")?.trim()?.substringBefore(", pid=")?.substringBefore(" at pc=") ?: "unknown"
    val pc = header.firstNotNullOfOrNull { PcAt.find(it) }?.groupValues?.get(1)?.removePrefix("0x")?.toULongOrNull(16)?.toLong()
    val frame = header.indexOfFirst { it.startsWith("# Problematic frame:") }.takeIf { it >= 0 }?.let { header.getOrNull(it + 1) }.orEmpty()
    val siginfo = lines.firstOrNull { it.startsWith("siginfo: ") }?.removePrefix("siginfo: ")?.trim()
    val modules = ArrayList<Triple<Long, Long, String>>()
    val table = lines.indexOf("Dynamic libraries:")
    if (table >= 0) for (line in lines.drop(table + 1)) {
        val m = WindowsRange.find(line.trim()) ?: LinuxRange.find(line.trim()) ?: if (line.isBlank()) break else continue
        val start = m.groupValues[1].toULongOrNull(16)?.toLong() ?: continue
        val end = m.groupValues[2].toULongOrNull(16)?.toLong() ?: continue
        modules += Triple(start, end, m.groupValues[3].trim())
    }
    val module = FrameModule.find(frame)?.groupValues?.get(1)
        ?: pc?.let { address -> modules.firstOrNull { address.toULong() >= it.first.toULong() && address.toULong() < it.second.toULong() }?.let { leaf(it.third) } }
    fun section(title: String) = lines.indexOfFirst { it.startsWith(title) }.takeIf { it >= 0 }?.let { start -> lines.drop(start + 1).takeWhile { it.isNotBlank() } }.orEmpty()
    val javaFrames = section("Java frames:").mapNotNull { JavaMethod.find(it)?.groupValues?.get(1) }
    val nativeFrames = section("Native frames:").map { it.trim() }.filter { it.startsWith("C ") || it.startsWith("V ") }
    val folders = lines.firstOrNull { it.contains("pdb path: ") }?.substringAfter("pdb path: ")?.split(';').orEmpty() +
        modules.map { it.third.substringBeforeLast('\\').substringBeforeLast('/') }
    val drivers = (modules.map { leaf(it.third) } + folders.filter { it.contains("DriverStore", ignoreCase = true) }.map(::leaf)).mapNotNull(::graphicsVendor).distinct()
    val command = lines.firstOrNull { it.startsWith("java_command: ") }.orEmpty()
    return HsErr(
        pid = header.firstNotNullOfOrNull { Pid.find(it) }?.groupValues?.get(1)?.toIntOrNull(),
        version = lines.firstOrNull { it.startsWith("Command Line: ") || it.startsWith("jvm_args: ") }?.let { AppVersion.find(it)?.groupValues?.get(1) },
        problem = listOfNotNull(problem, siginfo?.takeIf { it.contains("), ") }?.substringAfter("), ")).joinToString(", "),
        pc = pc,
        module = module,
        thread = lines.firstNotNullOfOrNull { ThreadName.find(it) }?.groupValues?.get(1),
        javaFrames = javaFrames,
        nativeFrames = nativeFrames,
        seconds = lines.firstNotNullOfOrNull { Elapsed.find(it) }?.groupValues?.get(1)?.toDoubleOrNull()?.toLong(),
        drivers = drivers,
        others = folders.filter { it.isNotBlank() }.mapNotNull(::otherProgram).distinct(),
        host = lines.firstOrNull { it.startsWith("Host: ") }?.removePrefix("Host: ")?.replace(Regex("\\s+,"), ",")?.replace(Regex("\\s{2,}"), " ")?.trim(),
        memory = lines.firstOrNull { it.startsWith("Memory: ") && it.contains("physical") }?.substringAfter("system-wide ")?.trim(),
        forProbe = command.contains("--gpu-probe"),
        ours = command.contains("app.absentmotion.") || text.contains("app.absentmotion.pc.MainKt"),
    )
}

private val DrawingDrivers = listOf("nvoglv", "nvgpucomp", "libnvidia-gl", "libnvidia-egl", "libglx_nvidia", "amdvlk", "atio6axx", "igvk", "ig4icd", "ig7icd", "ig8icd", "ig9icd", "ig75icd", "vulkan-1", "libvulkan", "libgallium")

internal fun HsErr.whileDrawing(): Boolean {
    if (!ours || forProbe || nativeFrames.any { it.contains("skiko", ignoreCase = true) } || javaFrames.any { it.contains("skiko") }) return false
    return (listOfNotNull(module) + nativeFrames.mapNotNull { FrameModule.find(it)?.groupValues?.get(1) }).any { name -> DrawingDrivers.any { name.startsWith(it, ignoreCase = true) } }
}

internal fun HsErr.sentence(): String {
    val where = module?.let { name -> moduleDescription(name)?.let { "in $name ($it)" } ?: "in $name" }
        ?: "at ${pc?.let { "0x" + it.toULong().toString(16).padStart(16, '0') } ?: "an unknown address"}, not in a listed module,"
    val during = when {
        javaFrames.any { it.endsWith("DesktopNative.create") } -> " while starting the engine"
        else -> javaFrames.firstOrNull { it.startsWith("app.absentmotion.") }?.let { " in " + it.split('.').takeLast(2).joinToString(".") }.orEmpty()
    }
    return "Crashed $where$during".removeSuffix(",") + (seconds?.let { ", $it s after the app started" } ?: "")
}

internal fun HsErr.text(): String = buildString {
    append(sentence()).append('\n')
    append("Problem: ").append(problem).append('\n')
    version?.let { append("Version that crashed: ").append(it).append('\n') }
    thread?.let { append("Thread: ").append(it).append('\n') }
    if (drivers.isNotEmpty()) append("Graphics drivers loaded: ").append(drivers.joinToString(", ")).append('\n')
    if (others.isNotEmpty()) append("Other programs loaded into the app: ").append(others.joinToString(", ")).append('\n')
    host?.let { append("Computer: ").append(it).append('\n') }
    memory?.let { append("Memory: ").append(it).append('\n') }
    if (javaFrames.isNotEmpty()) append("Java stack:\n").append(javaFrames.take(8).joinToString("\n") { "  $it" }).append('\n')
    val symbols = nativeFrames.filter { FrameModule.containsMatchIn(it) }
    if (symbols.isNotEmpty()) append("Native stack:\n").append(symbols.take(6).joinToString("\n") { "  $it" }).append('\n')
}.trimEnd()
