package app.absentmotion.library

import app.absentmotion.platform.versionCodeLong
import androidx.annotation.RequiresApi
import android.content.SharedPreferences
import app.absentmotion.platform.readAtMost
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.os.Build
import androidx.annotation.StringRes
import app.absentmotion.R
import app.absentmotion.export.StorageFullException
import app.absentmotion.platform.Context
import app.absentmotion.platform.versionName
import app.absentmotion.BuildConfig
import app.absentmotion.media.MediaReader
import app.absentmotion.model.Scene
import app.absentmotion.platform.PlatformFeatures
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

enum class CrashReason(@StringRes val sentence: Int) {
    MemoryExport(R.string.crash_reason_memory_export),
    Memory(R.string.crash_reason_memory),
    Storage(R.string.crash_reason_storage),
    Engine(R.string.crash_reason_engine),
    NotResponding(R.string.crash_reason_not_responding),
    StartFailed(R.string.crash_reason_start),
    LowMemory(R.string.crash_reason_low_memory),
    Error(R.string.crash_reason_error),
    Unknown(R.string.crash_reason_unknown),
}

data class CrashEntry(val file: File, val time: Long, val reason: CrashReason)

internal data class Exit(val time: Long, val reason: Int, val importance: Int, val doing: String)

internal fun crashReason(error: Throwable, doing: String): CrashReason {
    val chain = generateSequence(error) { it.cause }.take(16).toList()
    return when {
        chain.any { it is OutOfMemoryError } -> if (doing.startsWith("exporting")) CrashReason.MemoryExport else CrashReason.Memory
        chain.any { it is StorageFullException || (it is IOException && it.message.orEmpty().let { m -> "ENOSPC" in m || m.contains("no space left", ignoreCase = true) }) } -> CrashReason.Storage
        else -> CrashReason.Error
    }
}

internal fun exitReason(reason: Int, importance: Int, doing: String): CrashReason? = when (reason) {
    ApplicationExitInfo.REASON_CRASH -> CrashReason.Error
    ApplicationExitInfo.REASON_CRASH_NATIVE -> CrashReason.Engine
    ApplicationExitInfo.REASON_ANR -> CrashReason.NotResponding
    ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> CrashReason.StartFailed
    ApplicationExitInfo.REASON_LOW_MEMORY -> when {
        importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> null
        doing.startsWith("exporting") -> CrashReason.MemoryExport
        else -> CrashReason.LowMemory
    }
    else -> null
}

internal fun exitsToRecord(exits: List<Exit>, seen: Long, logged: List<Long>): List<Pair<Exit, CrashReason>> =
    exits.filter { it.time > seen }.sortedBy { it.time }.mapNotNull { exit ->
        val reason = exitReason(exit.reason, exit.importance, exit.doing) ?: return@mapNotNull null
        val handled = exit.reason == ApplicationExitInfo.REASON_CRASH && logged.any { it in exit.time - 60_000..exit.time + 5_000 }
        if (handled) null else exit to reason
    }

private class ProtoField(val num: Int, val value: Long, val bytes: ByteArray?) {
    val text: String get() = bytes?.decodeToString().orEmpty()
}

private fun protoFields(b: ByteArray): List<ProtoField> {
    val out = ArrayList<ProtoField>()
    var i = 0
    fun varint(): Long {
        var r = 0L
        var shift = 0
        while (true) {
            val x = b[i++].toInt() and 255
            r = r or ((x and 127).toLong() shl shift)
            if (x < 128) return r
            shift += 7
            require(shift < 64)
        }
    }
    while (i < b.size) {
        val key = varint()
        val num = (key ushr 3).toInt()
        when ((key and 7).toInt()) {
            0 -> out += ProtoField(num, varint(), null)
            1 -> i += 8
            2 -> {
                val n = varint().toInt()
                if (n < 0 || i + n > b.size) break
                out += ProtoField(num, 0, b.copyOfRange(i, i + n))
                i += n
            }
            5 -> i += 4
            else -> error("not protobuf")
        }
    }
    return out
}

internal fun tombstoneText(bytes: ByteArray, maxChars: Int): String? = runCatching {
    val top = protoFields(bytes)
    val crashed = top.lastOrNull { it.num == 6 && it.bytes == null }?.value?.toInt()
    val threads = top.filter { it.num == 16 && it.bytes != null }.mapNotNull { entry -> protoFields(entry.bytes!!).firstOrNull { it.num == 2 }?.bytes?.let(::protoFields) }
    if (crashed == null || threads.isEmpty()) return null
    fun id(t: List<ProtoField>) = t.firstOrNull { it.num == 1 && it.bytes == null }?.value?.toInt()
    fun frames(t: List<ProtoField>, limit: Int, withBuild: Boolean) = buildString {
        t.filter { it.num == 4 && it.bytes != null }.take(limit).forEachIndexed { n, frame ->
            val f = protoFields(frame.bytes!!)
            fun str(k: Int) = f.firstOrNull { it.num == k && it.bytes != null }?.text.orEmpty()
            val pc = f.firstOrNull { it.num == 1 && it.bytes == null }?.value ?: 0L
            append("  #").append(n.toString().padStart(2, '0')).append(" pc 0x").append(pc.toString(16)).append(' ').append(str(6).substringAfterLast('/').ifEmpty { "<unknown>" })
            if (str(4).isNotEmpty()) append(" (").append(str(4)).append('+').append(f.firstOrNull { it.num == 5 && it.bytes == null }?.value ?: 0).append(')')
            if (withBuild && str(8).isNotEmpty()) append(" (BuildId: ").append(str(8)).append(')')
            append('\n')
        }
    }
    fun name(t: List<ProtoField>) = t.firstOrNull { it.num == 2 && it.bytes != null }?.text.orEmpty()
    buildString {
        top.firstOrNull { it.num == 10 && it.bytes != null }?.let { protoFields(it.bytes!!) }?.let { s ->
            fun str(k: Int) = s.firstOrNull { it.num == k && it.bytes != null }?.text.orEmpty()
            append(str(2)).append(" (").append(str(4)).append(')')
            if (s.any { it.num == 8 && it.value != 0L }) append(", fault address 0x").append((s.firstOrNull { it.num == 9 && it.bytes == null }?.value ?: 0L).toULong().toString(16))
            append('\n')
        }
        top.filter { it.num == 15 && it.bytes != null }.forEach { c -> protoFields(c.bytes!!).firstOrNull { it.num == 1 && it.bytes != null }?.let { append("Cause: ").append(it.text).append('\n') } }
        top.firstOrNull { it.num == 14 && it.bytes != null }?.text?.takeIf { it.isNotBlank() }?.let { append("Abort message: ").append(it).append('\n') }
        val first = threads.firstOrNull { id(it) == crashed }
        if (first != null) append("\nCrashed thread ").append(crashed).append(' ').append(name(first)).append(":\n").append(frames(first, 64, true))
        for (t in threads) if (t !== first) append("\nThread ").append(id(t)).append(' ').append(name(t)).append(":\n").append(frames(t, 12, false))
    }.take(maxChars)
}.getOrNull()

internal fun readableStrings(bytes: ByteArray, maxChars: Int, shortest: Int = 5): String {
    val out = StringBuilder()
    val run = StringBuilder()
    fun flush() {
        if (run.length >= shortest && out.length < maxChars) out.append(run).append('\n')
        run.setLength(0)
    }
    for (byte in bytes) {
        val c = byte.toInt() and 255
        if (c in 32..126) run.append(c.toChar()) else flush()
    }
    flush()
    return out.take(maxChars).toString()
}

private val ProviderAddress = Regex("""(content://[^/\s"'<>]+/)[^\s"'<>]+""")
private val FileAddress = Regex("""(file:)/[^\s"'<>]+""")
private val UserPath = Regex("""(/(?:storage|sdcard|mnt|data/user/\d+|data/data|data/media)/)[^\n"'<>]*?(?=: |\s\(|["'<>]|$)""", RegexOption.MULTILINE)

internal fun redactPaths(text: String): String {
    fun hidden(match: MatchResult): String {
        val ext = match.value.substringAfterLast('/').substringAfterLast('.', "").takeIf { it.length in 1..5 && it.all(Char::isLetterOrDigit) }
        return match.groupValues[1] + "…" + (ext?.let { ".$it" } ?: "")
    }
    return listOf(ProviderAddress, FileAddress, UserPath).fold(text) { acc, regex -> regex.replace(acc, ::hidden) }
}

internal fun crashEntries(folder: File): List<CrashEntry> = folder.listFiles { f -> f.isFile && f.name.endsWith(".txt") }.orEmpty().mapNotNull { file ->
    val parts = file.name.removeSuffix(".txt").split('_', limit = 2)
    val time = parts[0].toLongOrNull() ?: return@mapNotNull null
    CrashEntry(file, time, CrashReason.entries.firstOrNull { it.name == parts.getOrNull(1) } ?: CrashReason.Unknown)
}.sortedByDescending { it.time }

internal fun writeCrash(folder: File, time: Long, reason: CrashReason, header: String, detail: String, keep: Int = 20) {
    folder.mkdirs()
    var name = time
    while (crashEntries(folder).any { it.time == name }) name++
    val stamp = OffsetDateTime.ofInstant(Instant.ofEpochMilli(time), ZoneId.systemDefault())
    File(folder, "${name}_${reason.name}.txt").writeText("$header\nTime: $stamp\nReason: ${reason.name}\n\n$detail\n")
    crashEntries(folder).drop(keep).forEach { it.file.delete() }
}

internal fun systemName(): String = if (PlatformFeatures.desktopAi) "${System.getProperty("os.name")} ${System.getProperty("os.version")} (${System.getProperty("os.arch")})"
    else "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}"

private val HsErrName = Regex("""hs_err_pid\d+\.log""")

internal fun hsErrFiles(folders: List<File>, after: Long): List<File> =
    folders.distinct().flatMap { dir -> dir.listFiles { f -> HsErrName.matches(f.name) && f.isFile && f.lastModified() > after }.orEmpty().toList() }.sortedBy { it.lastModified() }

internal fun hsErrFolders(): List<File> = listOfNotNull(System.getProperty("user.dir"), System.getProperty("java.io.tmpdir")).map(::File)

internal fun crashedWhileDrawing(after: Long, folders: List<File> = hsErrFolders()): Boolean =
    hsErrFiles(folders, after).any { file -> runCatching { parseHsErr(file.inputStream().use { it.readAtMost(4 shl 20) }.decodeToString())?.whileDrawing() }.getOrNull() == true }

object CrashLogs {
    private const val MaxDetail = 64 * 1024
    private const val StateBytes = 32 * 1024
    @Volatile private var folder: File? = null
    @Volatile private var activities: ActivityManager? = null
    @Volatile private var app: Context? = null
    @Volatile private var about = ""
    @Volatile private var screen = "starting"
    @Volatile var gpu = ""
    @Volatile var display = ""
    @Volatile var graphicsMb: () -> Long = { -1L }
    private var graphics = -1L
    private var graphicsRss = 0L
    private var samples = 0
    @Volatile var project: () -> Scene? = { null }
    private val crumbs = Ring<Crumb>(30)
    private val memory = Ring<MemorySample>(12)
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val zone = ZoneId.systemDefault()
    @Volatile private var last = ""
    @Volatile private var summarized: Pair<Any, String>? = null
    private var state: MappedByteBuffer? = null
    private var worker: ScheduledExecutorService? = null
    private val pending = AtomicBoolean(false)
    private val previous: Snapshot? by lazy { runCatching { readPrevious() }.getOrNull() }
    private class Running(val name: String)
    private val running = ArrayList<Running>()
    private val task: String? get() = synchronized(running) { running.lastOrNull()?.name }
    @Volatile private var failedDuring: Pair<Throwable, String>? = null

    val doing: String get() = task ?: screen

    fun install(context: Context) {
        if (folder != null) return
        val app = context.applicationContext
        this.app = app
        activities = app.getSystemService(ActivityManager::class.java)
        val code = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionCodeLong }.getOrDefault(0L)
        about = "AbsentMotion ${versionName(app)} ($code)\n${systemName()}"
        folder = File(app.filesDir, "crashlogs")
        publish()
        val chained = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            folder?.let { dir ->
                val now = System.currentTimeMillis()
                val oom = generateSequence(error) { it.cause }.any { it is OutOfMemoryError }
                val what = runCatching { failedDuring?.takeIf { (failed, _) -> generateSequence(error) { it.cause }.any { it === failed } }?.second ?: doing }.getOrDefault(doing)
                val reason = runCatching { crashReason(error, what) }.getOrDefault(if (oom) CrashReason.Memory else CrashReason.Error)
                val header = "$about\nKind: Java exception on thread ${thread.name}\nDoing: $what"
                val wrote = runCatching {
                    val trace = runCatching { error.stackTraceToString() }.getOrElse { "${error.javaClass.name}: ${error.message.orEmpty()}" }
                    val facts = if (oom) last else runCatching { snapshot() }.getOrElse { last }
                    writeCrash(dir, now, reason, header, "${errorLines(trace)}\n\n$facts\n\n${trace.take(MaxDetail)}")
                }.isSuccess
                if (!wrote) runCatching {
                    writeCrash(dir, now, reason, header, "${error.javaClass.name}: ${error.message.orEmpty()}\n\n$last")
                }
            }
            chained?.uncaughtException(thread, error)
        }
        worker = runCatching {
            Executors.newSingleThreadScheduledExecutor { Thread(it, "am-crash-notes").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }.also { pool ->
                pool.execute {
                    runCatching { previous }
                    state = runCatching { RandomAccessFile(File(app.filesDir, "crash-state"), "rw").use { it.channel.map(FileChannel.MapMode.READ_WRITE, 0, StateBytes.toLong()) } }.getOrNull()
                    if (PlatformFeatures.desktop) runCatching { recordHsErr(app) }
                }
                pool.scheduleWithFixedDelay({ runCatching { sample(); persist() } }, 5, 5, TimeUnit.SECONDS)
            }
        }.getOrNull()
    }

    fun onScreen(name: String) {
        if (screen == name) return
        screen = name
        note("screen: $name")
        publish()
    }

    fun note(text: String) {
        crumbs.add(Crumb(System.currentTimeMillis(), text))
        save()
    }

    private fun save() {
        val pool = worker ?: return
        if (pending.compareAndSet(false, true)) runCatching { pool.execute { pending.set(false); runCatching { persist() } } }.onFailure { pending.set(false) }
    }

    fun memoryWarning(level: Int) = note(if (level == 20) "app hidden" else "low memory warning (level $level)")

    fun opened(scene: Scene) = note("opened project ${projectBrief(scene)}")

    fun closed(scene: Scene) = note("closed project ${projectBrief(scene)}")

    private fun sample() {
        val info = ActivityManager.MemoryInfo()
        activities?.getMemoryInfo(info)
        val rss = runCatching { File("/proc/self/status").useLines { lines -> lines.first { it.startsWith("VmRSS:") }.filter(Char::isDigit).toLong() / 1024 } }
            .getOrElse { Runtime.getRuntime().run { totalMemory() - freeMemory() } shr 20 }
        if (task != null || samples++ % 6 == 0 || kotlin.math.abs(rss - graphicsRss) > 64) {
            graphics = runCatching { graphicsMb() }.getOrDefault(-1L)
            graphicsRss = rss
        }
        memory.add(MemorySample(rss, info.availMem shr 20, info.lowMemory, graphics))
    }

    private fun gb(bytes: Long) = String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1073741824.0)

    internal fun snapshot(): String {
        val app = app
        val lines = ArrayList<String>()
        if (app != null) {
            val info = ActivityManager.MemoryInfo()
            runCatching { activities?.getMemoryInfo(info) }
            val storage = runCatching { android.os.StatFs(app.filesDir.path).availableBytes }.getOrNull()?.takeIf { it != Long.MAX_VALUE }
            val screen = display.ifEmpty { runCatching { app.resources.displayMetrics.let { "${it.widthPixels}x${it.heightPixels}" } }.getOrDefault("") }
            lines += listOfNotNull(
                "RAM ${gb(info.totalMem)} (${gb(info.availMem)} free${if (info.lowMemory) ", low" else ""})",
                storage?.let { "storage ${gb(it)} free" },
                screen.takeIf { it.isNotEmpty() }?.let { "screen $it" },
            ).joinToString(", ", "Device: ")
            lines += "GPU: ${gpu.ifEmpty { "not started yet" }}"
            val settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
            val flavour = when (BuildConfig.FLAVOR) { "foss" -> "Latest"; "compat" -> "Compatible"; "compat32" -> "Compatible 32-bit"; else -> BuildConfig.FLAVOR }
            val reader = if (runCatching { MediaReader.ffamp(app) }.getOrDefault(false)) "FFamp" else "system decoder"
            lines += "App: $flavour, media reader $reader, preview ${PreviewQuality.of(settings.getString("previewQuality", null), settings.getBoolean("lowQualityPreview", false)).name}"
        }
        memoryLine(memory.toList())?.let { lines += it }
        runCatching { project() }.getOrNull()?.let { scene ->
            val known = summarized
            lines += if (known != null && known.first === scene.node) known.second else projectSummary(scene).also { summarized = scene.node to it }
            if (app != null) runCatching {
                val info = ActivityManager.MemoryInfo().also { activities?.getMemoryInfo(it) }
                likelyCause(layerCount(scene), info.totalMem shr 20, info.availMem shr 20, info.lowMemory)?.let { lines += it }
            }
        }
        val actions = crumbs.toList()
        if (actions.isNotEmpty()) {
            lines += "Last actions:"
            actions.mapTo(lines) { clock.format(Instant.ofEpochMilli(it.time).atZone(zone)) + " " + it.text }
        }
        return lines.joinToString("\n")
    }

    private fun persist() {
        val text = snapshot()
        last = text
        val map = state ?: return
        val bytes = snapshotText(android.os.Process.myPid(), doing, text).encodeToByteArray()
        val n = minOf(bytes.size, StateBytes - 4)
        synchronized(map) {
            map.putInt(0, 0)
            (map.duplicate().position(4) as java.nio.ByteBuffer).put(bytes, 0, n)
            map.putInt(0, n)
        }
    }

    private fun readPrevious(): Snapshot? {
        val file = File((app ?: return null).filesDir, "crash-state")
        if (!file.isFile) return null
        val bytes = RandomAccessFile(file, "r").use { f ->
            val n = f.readInt().takeIf { it in 1..StateBytes - 4 } ?: return null
            ByteArray(n).also(f::readFully)
        }
        return parseSnapshot(bytes.decodeToString())
    }

    private fun recordHsErr(app: Context) {
        val prefs = app.getSharedPreferences("crashlogs", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val seen = prefs.getLong("hsErrSeen", now - 7 * 24 * 3600_000L)
        val dir = folder ?: return
        for (file in hsErrFiles(hsErrFolders(), seen)) runCatching {
            val text = file.inputStream().use { it.readAtMost(4 shl 20) }.decodeToString()
            val crash = parseHsErr(text)?.takeIf { it.ours && !it.forProbe } ?: return@runCatching
            val before = previous?.takeIf { it.pid == crash.pid }
            val head = text.substringBefore("\nRegisters:").take(8 * 1024)
            writeCrash(dir, file.lastModified(), CrashReason.Engine, "$about\nKind: Native crash\nDoing: ${before?.doing ?: "unknown"}",
                listOfNotNull(crash.text(), drawingCrash(File(app.filesDir, DRAWING_CRASH), crash.pid), before?.context?.takeIf { it.isNotBlank() }, head).joinToString("\n\n"))
        }
        File(app.filesDir, DRAWING_CRASH).delete()
        prefs.edit().putLong("hsErrSeen", now).apply()
    }

    suspend fun <T> during(name: String, block: suspend () -> T): T {
        val mine = Running(name)
        synchronized(running) { running += mine }
        publish()
        try {
            return block()
        } catch (t: Throwable) {
            failedDuring = t to name
            throw t
        } finally {
            synchronized(running) { running.remove(mine) }
            publish()
        }
    }

    private fun publish() {
        save()
        if (Build.VERSION.SDK_INT >= 30) runCatching { activities?.setProcessStateSummary(doing.take(100).encodeToByteArray()) }
    }

    fun list(context: Context): List<CrashEntry> = crashEntries(File(context.filesDir, "crashlogs"))

    fun text(entry: CrashEntry): String = runCatching { redactPaths(redactHome(entry.file.readText())) }.getOrDefault("")

    fun clear(context: Context) {
        crashEntries(File(context.filesDir, "crashlogs")).forEach { it.file.delete() }
    }

    fun collect(context: Context): CrashEntry? {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("crashlogs", Context.MODE_PRIVATE)
        val dir = File(app.filesDir, "crashlogs")
        stallFile = File(dir, "stall.txt")
        if (Build.VERSION.SDK_INT >= 30) recordExits(app, prefs, dir)
        val shown = prefs.getLong("shown", 0L)
        return crashEntries(dir).firstOrNull { it.time > shown }
    }

    @RequiresApi(30)
    private fun recordExits(app: Context, prefs: SharedPreferences, dir: File) {
        val infos = runCatching { app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(app.packageName, 0, 0) }.getOrDefault(emptyList()).filter { it.processName == app.packageName }
        val seen = prefs.getLong("exitsSeen", -1L)
        if (seen >= 0) {
            val exits = infos.map { Exit(it.timestamp, it.reason, it.importance, it.processStateSummary?.decodeToString().orEmpty()) }
            for ((exit, reason) in exitsToRecord(exits, seen, crashEntries(dir).map { it.time })) {
                val info = infos.firstOrNull { it.timestamp == exit.time && it.reason == exit.reason } ?: continue
                val before = previous?.takeIf { it.pid == info.pid }?.context
                runCatching { writeCrash(dir, exit.time, reason, "$about\nKind: ${kindOf(info.reason)}\nDoing: ${exit.doing.ifEmpty { "unknown" }}", details(info, before)) }
            }
        }
        prefs.edit().putLong("exitsSeen", maxOf(seen, infos.maxOfOrNull { it.timestamp } ?: 0L, if (seen < 0) System.currentTimeMillis() else 0L)).apply()
    }

    fun markShown(context: Context, time: Long) {
        val prefs = context.applicationContext.getSharedPreferences("crashlogs", Context.MODE_PRIVATE)
        prefs.edit().putLong("shown", maxOf(time, prefs.getLong("shown", 0L))).apply()
    }

    private fun kindOf(reason: Int) = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "Java exception"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
        ApplicationExitInfo.REASON_ANR -> "Not responding (ANR)"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Start failure"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "Closed by Android for low memory"
        else -> "Exit $reason"
    }

    private var stallFile: File? = null

    private fun stallBefore(exitTime: Long): String? = runCatching {
        val file = stallFile?.takeIf { it.isFile } ?: return null
        val text = file.readText()
        val time = text.substringBefore('\n').trim().toLongOrNull() ?: return null
        text.substringAfter('\n').takeIf { time in exitTime - 60_000..exitTime + 5_000 }?.take(MaxDetail)
    }.getOrNull()

    @RequiresApi(30)
    private fun details(info: ApplicationExitInfo, before: String?): String = buildString {
        append("Exit: ").append(kindOf(info.reason)).append(", importance ").append(info.importance).append('\n')
        info.description?.takeIf { it.isNotBlank() }?.let { append("Description: ").append(it).append('\n') }
        if (info.pss > 0 || info.rss > 0) append("Memory: pss ").append(info.pss / 1024).append(" MB, rss ").append(info.rss / 1024).append(" MB\n")
        if (!before.isNullOrBlank()) append('\n').append(before).append('\n')
        if (info.reason == ApplicationExitInfo.REASON_ANR) stallBefore(info.timestamp)?.let { append('\n').append(it) }
        val trace = runCatching { info.traceInputStream?.use { it.readAtMost(4 * MaxDetail) } }.getOrNull()
        if (trace != null && trace.isNotEmpty()) {
            append('\n')
            append(when (info.reason) {
                ApplicationExitInfo.REASON_ANR -> trace.decodeToString().take(MaxDetail)
                ApplicationExitInfo.REASON_CRASH_NATIVE -> tombstoneText(trace, MaxDetail) ?: readableStrings(trace, MaxDetail)
                else -> readableStrings(trace, MaxDetail)
            })
        }
    }
}
