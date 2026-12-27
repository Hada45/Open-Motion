package app.absentmotion.pc

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import javax.swing.SwingUtilities

object PreviewSoak {
    private fun <T> ui(block: () -> T): T {
        var out: Result<T>? = null
        SwingUtilities.invokeAndWait { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    private fun shell(vararg c: String) = runCatching { ProcessBuilder(*c).redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim() }.getOrDefault("")

    private fun process(): String {
        val pid = ProcessHandle.current().pid()
        return if (System.getProperty("os.name").startsWith("Windows")) shell("powershell", "-NoProfile", "-Command", "\$p=Get-Process -Id $pid; '{0} MB, {1} handles, {2} threads' -f [int](\$p.PrivateMemorySize64/1MB),\$p.HandleCount,\$p.Threads.Count")
        else "${(shell("ps", "-o", "rss=", "-p", "$pid").trim().toLongOrNull() ?: 0) / 1024} MB, ${shell("sh", "-c", "lsof -p $pid 2>/dev/null | wc -l").trim()} files, ${Thread.activeCount()} threads"
    }

    @JvmStatic fun main(args: Array<String>) {
        val folder = File(args[0]).absoluteFile
        val out = File(args[1]).absoluteFile
        val minutes = args[2].toInt()
        val names = args[3].split('+')
        val data = File(out.parentFile, "soak-data").also { it.deleteRecursively(); it.mkdirs() }
        System.setProperty("am.data", data.absolutePath)
        for (name in listOf("am.whatsNew", "am.fontOffer", "am.shell")) System.setProperty(name, "off")
        fun say(text: String) { println(text); System.out.flush(); out.appendText(text + "\n") }
        out.writeText("")
        val app = ui { DeskAppState() }
        if (args.getOrNull(4) == "window") Thread {
            application {
                Window(onCloseRequest = {}, title = "AbsentMotion long check", state = WindowState(width = 1280.dp, height = 760.dp)) { DeskApp(app) }
            }
        }.start() else {
            val picture = ui { ImageComposeScene(1280, 760, Density(1f), Dispatchers.Main) { DeskApp(app) } }
            Thread {
                while (true) {
                    ui { if (picture.hasInvalidations()) picture.render(System.nanoTime()).close() }
                    Thread.sleep(16)
                }
            }.apply { isDaemon = true }.start()
        }
        Thread.sleep(4000)
        val ids = names.map { it to app.store.create(Scene.parse(File(folder, "$it.xml").readText())) }
        val random = java.util.Random(7)
        val end = System.nanoTime() + minutes * 60_000_000_000L
        var round = 0
        say("start ${process()}")
        while (System.nanoTime() < end) {
            val (name, id) = ids[round % ids.size]
            val result = runCatching {
                val renders = app.engine.renders
                val from = System.nanoTime()
                ui { runBlocking { app.openNow(id) } }
                while (app.engine.renders == renders && System.nanoTime() - from < 30_000_000_000L) Thread.sleep(2)
                val first = (System.nanoTime() - from) / 1_000_000
                val editor = app.editor!!
                ui { editor.frame = 0; editor.playing = true }
                Thread.sleep(3000)
                ui { editor.playing = false }
                repeat(15) { ui { editor.frame = random.nextInt(editor.scene.lastFrame) }; Thread.sleep(40) }
                ui { runBlocking { app.closeEditor() } }
                first
            }
            round++
            if (result.isFailure) say("round $round $name: ${result.exceptionOrNull()}")
            if (round % ids.size == 0) {
                System.gc()
                Thread.sleep(800)
                val heap = Runtime.getRuntime().let { (it.totalMemory() - it.freeMemory()) / (1 shl 20) }
                say("round $round, opened in ${result.getOrNull()} ms, heap $heap MB, process ${process()}, graphics ${DesktopNative.gpuState()}")
            }
        }
        say("done after $round rounds")
        Runtime.getRuntime().halt(0)
    }
}
