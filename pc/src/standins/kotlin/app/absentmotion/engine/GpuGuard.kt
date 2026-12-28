package app.absentmotion.engine

import androidx.compose.runtime.getValue
import app.absentmotion.globalState
import androidx.compose.runtime.setValue
import app.absentmotion.R
import app.absentmotion.pc.engine.DesktopNative
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

object GpuGuard {
    const val PROBE = "--gpu-probe"
    @Volatile private var checked = false
    @Volatile private var pending: CompletableFuture<Boolean?>? = null
    @Volatile var software = false
        private set
    @Volatile var processorOnly = false
        private set
    var noGpu by globalState { androidx.compose.runtime.mutableStateOf(System.getenv("AM_SOFTWARE_RENDER") != null) }
        private set

    @Synchronized fun useProcessor(on: Boolean) {
        processorOnly = on
        if (on) noGpu = true
        DesktopNative.useSoftware(on)
    }

    fun weak(): Boolean = weak(Runtime.getRuntime().availableProcessors(), android.app.ActivityManager.MemoryInfo().totalMem, !noGpu)

    fun weak(cores: Int, ram: Long, gpu: Boolean): Boolean = !gpu || cores <= 2 || ram in 1..app.absentmotion.editor.LOW_RAM_BYTES

    fun softwareFor(dir: File, version: String, probe: Boolean? = null): Pair<Boolean, Boolean> {
        val again = File(dir, "gpu-crashed")
        val left = File(dir, "gpu-starting").isFile
        val twice = left && again.isFile
        runCatching { if (twice) again.delete() else if (left) again.writeText(version) }
        if (twice) record(dir, version, false)
        val crashed = left && (twice || probe != true)
        val cpu = crashed || runCatching { File(dir, "gpu-software").readText().trim() == version }.getOrDefault(false)
        return cpu to crashed
    }

    fun crashedDrawing(dir: File, version: String, folders: List<File>? = null): Boolean {
        val drawing = File(dir, "gpu-drawing")
        if (File(dir, "gpu-starting").isFile || runCatching { drawing.readText().trim() != version }.getOrDefault(true)) return false
        val since = drawing.lastModified()
        val crashed = if (folders == null) app.absentmotion.library.crashedWhileDrawing(since) else app.absentmotion.library.crashedWhileDrawing(since, folders)
        if (crashed) {
            val before = File(dir, "gpu-drawing-crashed")
            if (runCatching { before.readText().trim() == version }.getOrDefault(false)) record(dir, version, false)
            runCatching { before.writeText(version) }
        }
        return crashed
    }

    fun probed(dir: File, version: String): Boolean = !File(dir, "gpu-starting").isFile && runCatching { File(dir, "gpu-probe").readText().trim() == version }.getOrDefault(false)

    fun allow(on: Boolean, dir: File = android.content.Desk.dataDir, version: String = app.absentmotion.desk.DeskInfo.version) {
        if (on) listOf("gpu-software", "gpu-probe", "gpu-crashed", "gpu-drawing-crashed").forEach { runCatching { File(dir, it).delete() } } else record(dir, version, false)
    }

    fun switch(on: Boolean) {
        allow(on)
        useProcessor(!on)
        if (on) noGpu = false
    }

    fun started() {
        if (!processorOnly && DesktopNative.gpuState() != 1) noGpu = true
    }

    fun record(dir: File, version: String, ok: Boolean) {
        runCatching {
            dir.mkdirs()
            if (!ok) File(dir, "gpu-software").writeText(version)
            File(dir, "gpu-probe").writeText(version)
        }
    }

    fun command(flag: String = PROBE): List<String>? {
        val command = ProcessHandle.current().info().command().orElse(null) ?: return null
        val name = File(command).name.lowercase().removeSuffix(".exe")
        if (name != "java" && name != "javaw") return listOf(command, flag)
        val classes = System.getProperty("java.class.path")?.takeIf { it.isNotEmpty() } ?: return null
        val options = java.lang.management.ManagementFactory.getRuntimeMXBean().inputArguments.filter { it.startsWith("-D") }
        return listOf(command) + options + listOf("-cp", classes, "app.absentmotion.pc.MainKt", flag)
    }

    internal fun probeEnvironment(env: MutableMap<String, String>, extra: Map<String, String> = emptyMap()) {
        env.remove("_JPACKAGE_LAUNCHER")
        env.putAll(extra)
    }

    fun probe(command: List<String>, dir: File, timeoutMs: Long, environment: Map<String, String> = emptyMap()): Boolean? {
        val process = try {
            ProcessBuilder(command).directory(dir.takeIf { it.isDirectory }).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .apply { probeEnvironment(environment(), environment) }.start()
        } catch (e: Exception) {
            return null
        }
        process.outputStream.close()
        if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
            process.destroyForcibly()
            return null
        }
        return process.exitValue() == 0
    }

    fun start() {
        val desk = app.absentmotion.desk.DeskOs
        if (desk.mac || pending != null) return
        val dir = android.content.Desk.dataDir
        val version = app.absentmotion.desk.DeskInfo.version
        if (probed(dir, version) || System.getenv("AM_SOFTWARE_RENDER") != null) return
        val command = command() ?: return
        pending = CompletableFuture.supplyAsync {
            DesktopNative.gpuState()
            probe(command, dir, 8000)?.also { record(dir, version, it) }
        }
    }

    fun probeChild() {
        try {
            if (System.getenv("AM_GPU_PROBE_CRASH") == "1") {
                val field = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }
                (field.get(null) as sun.misc.Unsafe).getLong(0L)
                Runtime.getRuntime().halt(134)
            }
            DesktopNative.create()
            println("gpu ${DesktopNative.gpuState()}")
            System.out.flush()
            Runtime.getRuntime().halt(0)
        } catch (t: Throwable) {
            Runtime.getRuntime().halt(3)
        }
    }

    @Synchronized fun create(processor: Boolean = false): Long {
        if (processor) {
            DesktopNative.useSoftware(true)
            try { return DesktopNative.create() } finally { DesktopNative.useSoftware(processorOnly) }
        }
        if (checked) return DesktopNative.create()
        checked = true
        val probe = pending?.let { future -> runCatching { future.get() }.getOrElse { e -> (e as? java.util.concurrent.ExecutionException)?.cause?.let { throw it }; null } }
        val dir = android.content.Desk.dataDir
        val starting = File(dir, "gpu-starting")
        val drawing = File(dir, "gpu-drawing")
        val version = app.absentmotion.desk.DeskInfo.version
        val stopped = crashedDrawing(dir, version)
        val (cpu, failed) = softwareFor(dir, version, probe)
        val crashed = failed || stopped
        runCatching { drawing.delete() }
        runCatching {
            val shaders = File(dir, "cache/shaders")
            if (crashed) shaders.listFiles()?.forEach { it.delete() }
            DesktopNative.shaderFolder(shaders.path, version)
            DesktopNative.watchDrawing(File(dir, "files/${app.absentmotion.library.DRAWING_CRASH}").path)
        }
        if (cpu) {
            software = true
            useProcessor(true)
            runCatching { starting.delete() }
            if (crashed || probe == false) runCatching { app.absentmotion.desk.DeskNotify.show("AbsentMotion", app.absentmotion.i18n.AppText.get(R.string.gpu_software_fallback)) }
            return DesktopNative.create()
        }
        runCatching { dir.mkdirs(); starting.writeText("1") }
        return DesktopNative.create().also {
            if (DesktopNative.gpuState() != 1) noGpu = true else runCatching { drawing.writeText(version) }
            runCatching { starting.delete(); File(dir, "gpu-crashed").delete() }
        }
    }
}
