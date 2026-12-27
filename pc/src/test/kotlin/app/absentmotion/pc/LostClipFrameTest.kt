package app.absentmotion.pc

import android.content.Desk
import android.net.Uri
import app.absentmotion.engine.EngineThread
import app.absentmotion.export.ExportDebug
import app.absentmotion.export.ExportKind
import app.absentmotion.export.ExportSettings
import app.absentmotion.export.Exporter
import app.absentmotion.export.MediaStoreExport
import app.absentmotion.media.MediaEngine
import app.absentmotion.model.Scene
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LostClipFrameTest {
    @get:Rule val temp = TemporaryFolder()

    private fun export(engine: EngineThread, scene: String, name: String): File = runBlocking {
        val exporter = Exporter(Desk.context, engine, MediaStoreExport(Desk.context))
        checkNotNull(exporter.export(ExportKind.Video, Scene.parse(scene), ExportSettings(120, 30), 0, name) {}.uris.single().toFile())
    }

    private fun shape(attrs: String, size: String, body: String) = """<scene title="a" width="160" height="120" fps="30" totalTime="1000" bgcolor="#ff000000">
        <shape id="5" startTime="0" endTime="1000" s=".rect" $attrs><transform>$body</transform><fillColor value="#ffff8800"/><property name="size" type="vec2" value="$size"/></shape></scene>"""

    @Test fun aFrameTheDecoderLosesDoesNotEndTheExport() {
        val old = System.setProperty("am.exports", temp.newFolder("exports").absolutePath)
        val engine = EngineThread(0)
        try {
            val clip = export(engine, shape("""fillType="color"""", "20,20", """<location><kf t="0" v="20,60"/><kf t="1" v="140,60"/></location>"""), "clip").copyTo(File(temp.root, "clip.mp4"))
            val scene = shape("""fillType="media" fillVideo="${Uri.fromFile(clip)}"""", "80,60", """<location value="80,60"/>""")
            val whole = export(engine, scene, "whole").copyTo(File(temp.root, "whole.mp4"))
            ExportDebug.lostVideo.set(12)
            val spare = export(engine, scene, "spare")
            assertTrue(ExportDebug.lostVideo.get() == 0)
            for (ms in listOf(100L, 200L, 300L, 700L)) {
                val a = checkNotNull(MediaEngine.current.still(whole, ms, 160))
                val b = checkNotNull(MediaEngine.current.still(spare, ms, 160))
                val off = (0 until a.width * a.height).map { i ->
                    val (p, q) = a.getRGB(i % a.width, i / a.width) to b.getRGB(i % a.width, i / a.width)
                    abs((p shr 16 and 255) - (q shr 16 and 255)) + abs((p shr 8 and 255) - (q shr 8 and 255)) + abs((p and 255) - (q and 255))
                }.average()
                println("$ms ms: $off")
                assertTrue("$ms ms: $off", off < 4)
            }
        } finally {
            ExportDebug.lostVideo.set(0)
            engine.close()
            if (old == null) System.clearProperty("am.exports") else System.setProperty("am.exports", old)
        }
    }
}
