package app.absentmotion.pc

import android.content.Desk
import app.absentmotion.engine.EngineThread
import app.absentmotion.export.ExportError
import app.absentmotion.export.ExportStalled
import app.absentmotion.export.watched
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopNative
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DeskExportStallTest {
    private val video = File("../testdata/media/test-video.mp4").canonicalFile.toURI().toString().replaceFirst("file:/", "file:///")

    private fun scene(layers: Int): Scene = Scene.parse(buildString {
        append("""<scene width="640" height="360" fps="30" totalTime="999" bgcolor="#ff000000"><media uri="$video" type="video/mp4" width="1280" height="720" duration="5000000" fps="30"/>""")
        for (i in 0 until layers) {
            append("""<embedScene id="${i + 100}" startTime="0" endTime="999"><scene width="640" height="360" fps="30" totalTime="999">""")
            val from = 500 + i * 1000
            append("""<shape id="${i + 1}" startTime="0" endTime="999" fillType="media" fillVideo="$video" inTime="$from" outTime="${from + 1000}" mediaFillMode="fill" s=".rect">""")
            append("""<transform><location value="${160 + (i % 2) * 320},${90 + (i / 2) * 180},0"/></transform><property name="size" type="vec2" value="320,180"/></shape></scene></embedScene>""")
        }
        append("</scene>")
    })

    @Test fun fourNestedAssetsOfOneVideoExportWithoutRepeatedSeeksOrWatchdogTimeout() = runBlocking {
        val engine = EngineThread(0xff000000.toInt(), Desk.context)
        try {
            engine.effects.first { it.definitions.isNotEmpty() }
            val scene = scene(4)
            val buffer = ByteArray(640 * 360 * 4)
            var work = 0L
            engine.exportSession(scene) {
                for (k in 0 until 25) {
                    if (k == 5) work = DesktopNative.worked()
                    assertEquals("frame $k", if (k == 0) 0 else 1, frameInto(k * 1000 / 30, 640, 360, buffer))
                }
                work = DesktopNative.worked() - work
                lastFrameInto(buffer)
            }
            assertTrue("20 frames of four layers took $work decodes and draws", work < 480)

            val drawn = watched(stallMs = 500) { _ ->
                engine.exportSession(scene) {
                    var frames = 0
                    val until = System.nanoTime() + 2_500_000_000L
                    while (System.nanoTime() < until) assertTrue(stillInto(frames++ % 30 * 1000 / 30, 640, 360, buffer))
                    frames
                }
            }
            assertTrue(drawn > 0)
            val hung = runCatching { watched(stallMs = 500) { _ -> delay(2_500) } }.exceptionOrNull()
            assertTrue("$hung", hung is ExportError && hung.cause is ExportStalled && "computer" in hung.message)
        } finally {
            engine.close()
        }
    }
}
