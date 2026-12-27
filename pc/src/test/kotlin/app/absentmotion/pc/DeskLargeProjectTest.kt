package app.absentmotion.pc

import androidx.compose.ui.unit.IntSize
import app.absentmotion.desk.DeskAppState
import app.absentmotion.engine.PreviewView
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class DeskLargeProjectTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun opensPictureAndPathLayersWithA256MiBHeap() {
        val output = temp.newFile("open.log")
        val java = File(System.getProperty("java.home"), "bin/java").path
        val command = listOf(
            java, "-Xmx256m", "-XX:+UseSerialGC", "-XX:+ExitOnOutOfMemoryError", "-Djava.awt.headless=true",
            "-Dam.native=${System.getProperty("am.native")}", "-Dam.assets=${System.getProperty("am.assets")}",
            "-Dam.data=${temp.root.resolve("data").path}", "-Dam.fontOffer=off", "-Dskiko.data.path=${temp.root.resolve("skiko").path}",
            "-cp", System.getProperty("java.class.path"), OpenLargeProject::class.java.name,
        )
        val process = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output).apply {
            environment()["AM_SOFTWARE_RENDER"] = "1"
        }.start()
        try {
            val finished = process.waitFor(25, TimeUnit.SECONDS)
            assertTrue(output.readText(), finished)
            assertEquals(output.readText(), 0, process.exitValue())
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor(2, TimeUnit.SECONDS)
        }
    }
}

object OpenLargeProject {
    private const val Groups = 12
    private const val Children = 54
    private const val Pictures = 32
    private const val Keys = 910
    private const val EndMs = 39_999

    @JvmStatic fun main(args: Array<String>) {
        runBlocking {
            val app = DeskAppState()
            try {
                val id = "large-import"
                writeProject(app.store.sceneFile(id))
                val editor = checkNotNull(app.openNow(id)) { "The project could not be opened" }
                check(editor.scene.layers.size == Groups)
                check(editor.scene.layers.sumOf { it.nested?.layers?.size ?: 0 } == Groups * Children)
                app.engine.awaitMedia()
                check(app.engine.loadedMediaCount() == Pictures)
                checkNotNull(app.engine.layerBounds(1, 0)) { "The scene was not installed in the preview engine" }
                app.engine.attachDesktop(Any(), IntSize(540, 960))
                val view = app.engine.setView(PreviewView(timeMs = 0, scale = 0.5f, dx = 0f, dy = 0f))
                withTimeout(15_000) { app.engine.rendered.first { it.serial >= view } }
            } finally {
                app.engine.close()
            }
        }
    }

    private fun writeProject(target: File) {
        val sample = File("../testdata/media/test-image.jpg")
        val images = List(Pictures) { index ->
            sample.copyTo(target.parentFile.resolve("picture-$index.jpg")).toURI().toASCIIString().replace("&", "&amp;")
        }
        val times = List(Keys) { key ->
            if (key == Keys - 1) "1.00000" else "0." + (key * 100_000 / (Keys - 1)).toString().padStart(5, '0')
        }
        val frame = """width="1080" height="1920" totalTime="$EndMs" fps="30""""
        target.bufferedWriter().use { xml ->
            xml.appendLine("""<scene title="Large import" am="com.alightcreative.motion" $frame bgcolor="#ff000000">""")
            images.forEach { xml.appendLine("""<media uri="$it" type="image/jpeg"/>""") }
            var id = 0
            repeat(Groups) { group ->
                xml.appendLine("""<embedScene id="${++id}" startTime="0" endTime="$EndMs"><scene $frame>""")
                repeat(Children) { index ->
                    id++
                    val x = 100 + 108 * (id % 9)
                    val y = 120 + (id * 113) % 1670
                    val layer = """id="$id" startTime="0" endTime="$EndMs""""
                    if (index % 3 == 0) {
                        xml.appendLine("""<shape $layer fillType="media" s=".rect" fillImage="${images[id % Pictures]}"><transform><location value="$x,$y,0"/></transform><property name="size" type="vec2" value="140,100"/></shape>""")
                    } else {
                        xml.append("""<shape $layer fillType="color"><path d="M-40 -20""")
                        repeat(30) { p -> xml.append(" L${(p * 23 + index) % 80 - 40} ${(p * (5 + group) + index) % 70 - 35}") }
                        xml.append(""" Z"/><transform><location>""")
                        times.forEachIndexed { key, time -> xml.append("""<kf t="$time" v="${x + key % 6},$y,0"/>""") }
                        xml.appendLine("""</location></transform><fillColor value="#ffff8800"/></shape>""")
                    }
                }
                xml.appendLine("</scene></embedScene>")
            }
            xml.appendLine("</scene>")
        }
    }
}
