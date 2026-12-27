package app.absentmotion.pc

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EditorPanel
import app.absentmotion.model.Scene
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.lang.management.ManagementFactory
import javax.swing.SwingUtilities

class DeskIdleTest {
    private val cpu = ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean

    private val clipMaker = app.absentmotion.Judge.ffmpeg

    private class Reading(val name: String, val paints: Int, val redraws: Int, val cpuShare: Double)

    private fun <T> ui(block: () -> T): T {
        var out: Result<T>? = null
        SwingUtilities.invokeAndWait { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    private fun ImageComposeScene.run(ms: Long, paint: () -> Unit = {}) {
        val until = System.nanoTime() + ms * 1_000_000
        var next = System.nanoTime()
        while (System.nanoTime() < until) {
            ui { if (hasInvalidations()) { render(System.nanoTime()).close(); paint() } }
            next += 16_666_667
            val wait = next - System.nanoTime()
            if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt()) else next = System.nanoTime()
        }
    }

    @Test fun nothingKeepsWorkingWhileTheAppIsIdle() {
        assumeTrue(System.getProperty("am.idle") != "off")
        val data = File("build/idle-data").also { it.deleteRecursively(); it.mkdirs() }
        System.setProperty("am.data", data.absolutePath)
        val clip = File("build/idle-clip.mp4").absoluteFile
        ProcessBuilder(clipMaker, "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=s=640x360:r=30:d=2", "-pix_fmt", "yuv420p", "-c:v", "libx264", "-g", "30", clip.path)
            .redirectErrorStream(true).start().waitFor()
        val uri = clip.toURI().toString().replaceFirst("file:/", "file:///")
        fun video(id: Int, from: String, end: Int, out: Int) = """<shape id="$id" startTime="0" endTime="$end" fillType="media" mediaFillMode="fit" s=".rect" fillVideo="$from" inTime="0" outTime="$out">
<transform><location value="320,180,0"/></transform><property name="size" type="vec2" value="320,180"/></shape>"""
        fun project(body: String) = Scene.parse("""<scene title="idle" width="640" height="360" fps="30" totalTime="6000" bgcolor="#ff101010"><media uri="$uri" type="video/mp4" width="640" height="360" duration="2000"/>$body</scene>""")
        val readings = ArrayList<Reading>()
        val app = ui { DeskAppState() }
        val scene = ui { ImageComposeScene(1440, 900, Density(1f), Dispatchers.Main) { DeskApp(app) } }
        fun measure(name: String, settle: Long = 9000) {
            scene.run(settle)
            var paints = 0
            val redraws = app.engine.renders
            val used = cpu.processCpuTime
            val from = System.nanoTime()
            scene.run(5000) { paints++ }
            val share = 100.0 * (cpu.processCpuTime - used) / (System.nanoTime() - from)
            readings += Reading(name, paints, (app.engine.renders - redraws).toInt(), share)
            println("IDLE %-34s repaints %4d  preview redraws %4d  cpu %5.1f%% of one core".format(name, paints, app.engine.renders - redraws, share))
        }
        fun open(document: Scene) {
            if (app.editor != null) ui { runBlocking { app.closeEditor() } }
            val id = app.store.create(document)
            ui { runBlocking { app.openNow(id) } }
        }
        try {
            measure("home")
            open(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
            measure("project, nothing selected")
            val editor = app.editor!!
            ui { editor.selectedId = editor.scene.layers.first().id; editor.panel = EditorPanel.Effects }
            measure("effects panel")
            ui { editor.effectCategory = null; editor.effectBrowserOpen = true }
            measure("effect browser", 16_000)
            ui { editor.effectCategory = "distort" }
            measure("moving effect pictures")
            ui { editor.effectBrowserOpen = false }
            open(project(video(1, uri, 1999, 2000)))
            measure("paused on a video")
            val long = File("build/idle-long.mp4").absoluteFile
            ProcessBuilder(clipMaker, "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=s=1920x1080:r=30:d=8", "-pix_fmt", "yuv420p", "-c:v", "libx264", "-g", "60", long.path)
                .redirectErrorStream(true).start().waitFor()
            open(project(video(1, long.toURI().toString().replaceFirst("file:/", "file:///"), 5999, 8000)))
            ui { app.editor!!.settings.backgroundPreview = false }
            scene.run(3000)
            ui { app.editor!!.frame = 37 }
            scene.run(1000)
            ui { app.editor!!.frame = 67 }
            measure("stopped after moving in big steps", 1000)
            ui { app.editor!!.settings.backgroundPreview = true }
            open(project(video(1, uri, 5999, 2000)))
            ui { app.editor!!.frame = 150 }
            measure("paused past the end of the clip")
            open(project(video(1, "file:///nowhere/lost.mp4", 1999, 2000)))
            measure("paused on a missing video")
            val broken = File("build/idle-broken.mp4").absoluteFile.also { it.writeBytes(clip.readBytes().let { b -> b.copyOf(b.size).also { c -> for (i in c.size / 3 until c.size * 2 / 3) c[i] = 0x55 } }) }
            open(project(video(1, broken.toURI().toString().replaceFirst("file:/", "file:///"), 1999, 2000)))
            ui { app.editor!!.frame = 30 }
            measure("paused on a damaged video")
        } finally {
            ui { runBlocking { app.closeEditor() } }
            ui { scene.close() }
        }
        val busy = readings.filter { it.paints > (if ("pictures" in it.name || "browser" in it.name) 110 else 30) || it.redraws > 15 }
        val hot = readings.filter { "browser" !in it.name && "pictures" !in it.name && it.cpuShare > 25 }
        assertTrue("processor busy while idle: " + hot.joinToString { "${it.name} (%.0f%% of a core)".format(it.cpuShare) }, hot.isEmpty())
        assertTrue("still working while idle: " + busy.joinToString { "${it.name} (${it.paints} repaints, ${it.redraws} redraws)" }, busy.isEmpty())
    }
}
