package app.absentmotion.pc

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.engine.EngineDebug
import app.absentmotion.library.CrashLogs
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Collections
import javax.swing.SwingUtilities

object PreviewBench {
    private const val END = 7999
    private const val W = 1920
    private const val H = 1080

    private fun <T> ui(block: () -> T): T {
        var out: Result<T>? = null
        SwingUtilities.invokeAndWait { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    private fun fx(key: String, vararg values: Pair<String, Number>) =
        """<effect id="absent.$key">""" + values.joinToString("") { """<property name="${it.first}" type="float" value="${it.second}"/>""" } + "</effect>"

    private fun keys(tag: String, vararg keys: Pair<Double, String>) = "<$tag>" + keys.joinToString("") { """<kf t="${it.first}" v="${it.second}"/>""" } + "</$tag>"

    private class Clip(val uri: String, val w: Int, val h: Int, val ms: Int, val fps: Int)

    private fun clip(id: Int, from: Clip, start: Int, end: Int, into: Int, x: Int, y: Int, w: Int, h: Int, extra: String = "", effects: String = "") =
        """<shape id="$id" startTime="$start" endTime="$end" fillType="media" mediaFillMode="fill" s=".rect" fillVideo="${from.uri}" inTime="$into" outTime="${into + end - start}"><transform>${if ("<location" in extra) "" else """<location value="$x,$y,0"/>"""}$extra</transform><property name="size" type="vec2" value="$w,$h"/>$effects</shape>"""

    private fun project(name: String, clips: List<Clip>, body: String, fps: Int = 60) =
        """<scene title="$name" width="$W" height="$H" fps="$fps" totalTime="$END" bgcolor="#ff101418">""" +
            clips.joinToString("") { """<media uri="${it.uri}" type="video/mp4" width="${it.w}" height="${it.h}" duration="${it.ms * 1000L}" fps="${it.fps}"/>""" } + body + "</scene>"

    private fun scenes(kit: File): Map<String, String> {
        fun c(name: String, w: Int, h: Int, fps: Int) = Clip(File(kit, name).toURI().toString().replaceFirst("file:/", "file:///"), w, h, 10_000, fps)
        val a = c("a1080p60.mp4", 1920, 1080, 60)
        val b = c("b1080p30.mp4", 1920, 1080, 30)
        val u = c("u2160p30.mp4", 3840, 2160, 30)
        val h = c("h2160p30hlg.mp4", 3840, 2160, 30)
        val m = Clip(File(kit, "h1080p24.mkv").toURI().toString().replaceFirst("file:/", "file:///"), 1920, 1080, 120_000, 24)
        val zoom = keys("scale", 0.0 to "1,1", 0.5 to "1.4,1.4", 1.0 to "1,1")
        val turn = keys("rotation", 0.0 to "-8", 1.0 to "8")
        fun cuts(effects: (Int) -> String, extra: String = "") = (0 until 8).joinToString("") { k ->
            clip(100 + k, if (k % 2 == 0) a else b, k * 1000, minOf(END, k * 1000 + 1000), (k * 1700) % 8000, W / 2, H / 2, W, H, extra, effects(k))
        }
        fun texts(n: Int) = (0 until n).joinToString("") { k ->
            """<text id="${300 + k}" startTime="0" endTime="$END" fillType="color" size="${40 + k % 5 * 14}" wrapWidth="700" align="center"><transform>""" +
                keys("location", 0.0 to "${200 + k % 5 * 380},${120 + k / 5 * 220},0", 1.0 to "${260 + k % 5 * 380},${160 + k / 5 * 220},0") +
                """</transform><fillColor value="#fff0f0f0"/><content>Layer ${k + 1}</content>${fx("dropshadow")}${if (k % 3 == 0) fx("glow", "radius" to 24) else ""}</text>"""
        }
        return linkedMapOf(
            "one-clip-60" to project("one", listOf(a), clip(1, a, 0, END, 0, W / 2, H / 2, W, H)),
            "cuts" to project("cuts", listOf(a, b), cuts({ "" })),
            "cuts-effects" to project("cutsfx", listOf(a, b), cuts({ k -> listOf(fx("glow", "radius" to 40), fx("rgbsplit"), fx("autoshake"), fx("gaussianblur"))[k % 4] + fx("motionblur") }, zoom)),
            "four-videos" to project("four", listOf(a, b), (0 until 4).joinToString("") { k -> clip(20 + k, if (k % 2 == 0) a else b, 0, END, k * 400, 480 + k % 2 * 960, 270 + k / 2 * 540, 940, 520, turn) }),
            "video-4k" to project("uhd", listOf(u), clip(1, u, 0, END, 0, W / 2, H / 2, W, H), 30),
            "phone-4k-hdr" to project("hdr", listOf(h), clip(1, h, 0, END, 0, W / 2, H / 2, W, H), 30),
            "amv" to project("amv", listOf(m), (0 until 32).joinToString("") { k -> clip(100 + k, m, k * 250, minOf(END, k * 250 + 250), (k * 7919) % 110_000, W / 2, H / 2, W, H, zoom, if (k % 4 == 0) fx("glow", "radius" to 40) + fx("motionblur") else if (k % 4 == 1) fx("autoshake") else "") }),
            "photos" to project("photos", emptyList(), (0 until 8).joinToString("") { k ->
                """<shape id="${100 + k}" startTime="${k * 1000}" endTime="${minOf(END, k * 1000 + 1000)}" fillType="media" mediaFillMode="fill" s=".rect" fillImage="${File(kit, "photo$k.jpg").toURI().toString().replaceFirst("file:/", "file:///")}"><transform><location value="${W / 2},${H / 2},0"/>$zoom</transform><property name="size" type="vec2" value="$W,$H"/>${if (k % 2 == 0) fx("motionblur") else fx("glow", "radius" to 40)}</shape>"""
            }),
            "texts" to project("texts", emptyList(), texts(20)),
            *listOf("spread", "together").mapNotNull { name -> File(kit, "$name.xml").takeIf { it.isFile }?.let { "sixty-$name" to it.readText().replace("amproj:", kit.toURI().toString().replaceFirst("file:/", "file:///").trimEnd('/') + "/") } }.toTypedArray(),
            "all" to project("all", listOf(a, b), cuts({ k -> fx("glow", "radius" to 40) + fx("motionblur") + if (k % 2 == 0) fx("huesaturation", "hue" to 30) else fx("vignette") }, zoom) + texts(10)),
        )
    }

    private fun List<Double>.at(p: Double) = if (isEmpty()) 0.0 else sorted()[((size - 1) * p).toInt()]

    private fun gaps(times: List<Long>) = times.zipWithNext { a, b -> (b - a) / 1e6 }

    @JvmStatic fun main(args: Array<String>) {
        val kit = File(args[0]).absoluteFile
        val out = File(args[1]).absoluteFile
        val mode = args.getOrElse(2) { "window" }
        if (mode == "projects") return scenes(kit).forEach { (name, xml) -> File(out.also { it.mkdirs() }, "$name.xml").writeText(xml) }
        val window = mode != "none"
        val only = args.getOrNull(3)?.split(',', '+')
        val data = File(out.parentFile, "bench-data").also { it.deleteRecursively(); it.mkdirs() }
        System.setProperty("am.data", data.absolutePath)
        for (name in listOf("am.whatsNew", "am.fontOffer", "am.shell")) System.setProperty(name, "off")
        val lines = Collections.synchronizedList(ArrayList<String>())
        fun say(text: String) { println(text); System.out.flush(); lines += text; out.writeText(lines.joinToString("\n") + "\n") }
        val app = ui { DeskAppState() }
        var picture: ImageComposeScene? = null
        val stop = java.util.concurrent.atomic.AtomicBoolean()
        val paints = Collections.synchronizedList(ArrayList<Long>())
        if (window) Thread {
            application {
                Window(onCloseRequest = {}, title = "AbsentMotion preview check", state = WindowState(placement = if (mode == "max") androidx.compose.ui.window.WindowPlacement.Maximized else androidx.compose.ui.window.WindowPlacement.Floating, width = 1600.dp, height = 900.dp)) {
                    androidx.compose.runtime.LaunchedEffect(Unit) { while (true) androidx.compose.runtime.withFrameNanos { paints += System.nanoTime() } }
                    DeskApp(app)
                }
            }
        }.start() else {
            picture = ui { ImageComposeScene(1600, 900, Density(1f), Dispatchers.Main) { DeskApp(app) } }
            Thread {
                var next = System.nanoTime()
                while (!stop.get()) {
                    ui { if (picture.hasInvalidations()) { picture.render(System.nanoTime()).close(); paints += System.nanoTime() } }
                    next += 16_666_667
                    val wait = next - System.nanoTime()
                    if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt()) else next = System.nanoTime()
                }
            }.start()
        }
        Thread.sleep(4000)
        say("AbsentMotion preview check, ${System.getProperty("os.name")} ${System.getProperty("os.version")}, ${Runtime.getRuntime().availableProcessors()} threads, $mode, screen ${runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.let { "${it.displayMode.width}x${it.displayMode.height} ${it.displayMode.refreshRate} Hz, scale ${it.defaultConfiguration.defaultTransform.scaleX}" } }.getOrDefault("none")}")
        val delays = Collections.synchronizedList(ArrayList<Double>())
        Thread {
            while (!stop.get()) {
                val from = System.nanoTime()
                runCatching { SwingUtilities.invokeAndWait { } }
                delays += (System.nanoTime() - from) / 1e6
                Thread.sleep(4)
            }
        }.apply { isDaemon = true }.start()
        for ((name, xml) in scenes(kit)) {
            if (only != null && name !in only) continue
            runCatching {
                if (app.editor != null) ui { runBlocking { app.closeEditor() } }
                Thread.sleep(500)
                val id = app.store.create(Scene.parse(xml))
                val opened = System.nanoTime()
                val renders = app.engine.renders
                ui { runBlocking { app.openNow(id) } }
                val editor = app.editor!!
                ui { editor.settings.backgroundPreview = false }
                while (app.engine.renders == renders && System.nanoTime() - opened < 60_000_000_000L) Thread.sleep(2)
                val first = (System.nanoTime() - opened) / 1e6
                runBlocking { app.engine.awaitMedia() }
                val media = (System.nanoTime() - opened) / 1e6
                if (lines.size == 1) say("graphics: ${DesktopNative.gpuName()}, state ${DesktopNative.gpuState()}")
                say("$name: first picture ${"%.0f".format(first)} ms, media ready ${"%.0f".format(media)} ms, picture ${app.engine.frame?.let { "${it.width}x${it.height}" }}")
                Thread.sleep(1500)
                for (pass in 1..2) {
                    val shown = ArrayList<Long>()
                    val steps = Collections.synchronizedList(ArrayList<FloatArray>())
                    EngineDebug.onFrame = { sync, draw, wait, read -> steps += floatArrayOf(sync, draw, wait, read) }
                    delays.clear()
                    paints.clear()
                    ui { editor.frame = 0; editor.playing = true }
                    val from = System.nanoTime()
                    var last = -1
                    var asked = -1
                    var asks = 0
                    val trace = StringBuilder()
                    while (System.nanoTime() - from < (END - 300) * 1_000_000L) {
                        val at = app.engine.rendered.value.timeMs
                        if (at != last) { last = at; shown += System.nanoTime(); if (System.getProperty("am.trace") != null) trace.append("${(System.nanoTime() - from) / 100_000 / 10.0} S${editor.scene.frameAt(at)}\n") }
                        editor.frame.let { if (it != asked) { asked = it; asks++; if (System.getProperty("am.trace") != null) trace.append("${(System.nanoTime() - from) / 100_000 / 10.0} A$it\n") } }
                        Thread.sleep(0, 500_000)
                    }
                    ui { editor.playing = false }
                    EngineDebug.onFrame = null
                    val seconds = (END - 300) / 1000.0
                    val start = shown.getOrNull(1)?.let { (it - from) / 1e6 } ?: 0.0
                    val gap = gaps(shown.drop(1))
                    fun part(i: Int) = steps.toList().map { it[i].toDouble() }.let { "%.1f/%.1f/%.0f".format(it.at(0.5), it.at(0.95), it.maxOrNull() ?: 0.0) }
                    val lag = delays.toList()
                    say("  play $pass: ${"%.1f".format(shown.size / seconds)} of ${editor.scene.fps} pictures/s (asked ${"%.1f".format(asks / seconds)}); start ${"%.0f".format(start)} ms; gap ms p50 ${"%.1f".format(gap.at(0.5))} p95 ${"%.1f".format(gap.at(0.95))} worst ${gap.sortedDescending().take(5).joinToString(" ") { "%.0f".format(it) }}; over 100 ms: ${gap.count { it > 100 }}; " +
                        "ms p50/p95/max: videos ${part(0)}, record ${part(1)}, graphics ${part(2)}, read ${part(3)}; window ${"%.0f".format(paints.size / seconds)}/s worst ${"%.0f".format(gaps(paints.toList()).maxOrNull() ?: 0.0)}; ui delay p95 ${"%.1f".format(lag.at(0.95))} max ${"%.0f".format(lag.maxOrNull() ?: 0.0)}")
                    if (trace.isNotEmpty()) File(out.parentFile, "trace-$name-$pass.txt").writeText(trace.toString())
                    Thread.sleep(700)
                }
                System.getProperty("am.settle")?.let { Thread.sleep(it.toLong()) }
                val random = java.util.Random(5)
                val waits = (0 until 40).map {
                    val frame = random.nextInt(editor.scene.lastFrame)
                    val from = System.nanoTime()
                    ui { editor.frame = frame }
                    val want = editor.scene.frameStart(frame)
                    while (app.engine.rendered.value.timeMs != want && System.nanoTime() - from < 5_000_000_000L) Thread.sleep(0, 500_000)
                    ((System.nanoTime() - from) / 1e6).also { Thread.sleep(30) }
                }
                say("  jumps: ms p50 ${"%.0f".format(waits.at(0.5))} p95 ${"%.0f".format(waits.at(0.95))} max ${"%.0f".format(waits.max())}; graphics memory ${DesktopNative.gpuState()} ")
                if (System.getProperty("am.trace") != null) say("  each jump: ${waits.joinToString(" ") { "%.0f".format(it) }}")
            }.onFailure { say("$name: failed, $it") }
        }
        say("done")
        stop.set(true)
        Runtime.getRuntime().halt(0)
    }
}
