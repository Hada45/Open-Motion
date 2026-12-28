package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.*
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.model.Scene
import app.absentmotion.ui.editor.svgPicture
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class DeskSvgFillTest {
    @Test fun anSvgBecomesASharpPictureForAMediaFill() {
        System.setProperty("am.data", File("build/svg-fill-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val id = app.store.create(Scene.parse("""<scene width="1000" height="1000" fps="30" totalTime="3000" bgcolor="#ff202020"/>"""))
            runBlocking { app.openNow(id) }
            waitUntil(timeoutMillis = 30_000) { app.engine.effects.value.definitions.isNotEmpty() && app.engine.frame != null }
            mainClock.advanceTimeBy(1000)
            val svg = File("build/svg-fill-data/half.svg").apply { writeText("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 20 10" width="20" height="10"><rect x="0" y="0" width="10" height="10" fill="#00ff00"/></svg>""") }
            val png = runBlocking { app.editor!!.svgPicture(android.content.Context(), android.net.Uri.fromFile(svg))!! }
            val picture = ImageIO.read(File(png.path!!))
            assertEquals(2048, picture.width)
            assertEquals(1024, picture.height)
            assertEquals(0xFF00FF00.toInt(), picture.getRGB(10, 512))
            assertEquals(0, picture.getRGB(2000, 512) ushr 24)
            runBlocking { app.closeEditor() }
        }
    }
}
