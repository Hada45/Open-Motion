package app.absentmotion.pc

import android.content.Context
import android.content.Desk
import app.absentmotion.Judge
import app.absentmotion.desk.DeskAppState
import app.absentmotion.library.AppSettings
import app.absentmotion.media.VideoProxies
import app.absentmotion.model.Scene
import app.absentmotion.ui.editor.addPicked
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProxyAfterClearTest {
    private val context = Desk.context
    private val folder = File("build/proxy-after-clear").canonicalFile

    private fun sparse(name: String, padMb: Int): File {
        val file = File(folder, name).apply { parentFile.mkdirs() }
        val made = ProcessBuilder(Judge.ffmpeg, "-y", "-v", "error", "-f", "lavfi", "-i", "testsrc2=s=640x360:r=30:d=4", "-an", "-c:v", "libx264", "-pix_fmt", "yuv420p",
            "-g", "300", "-keyint_min", "300", "-sc_threshold", "0", file.path).redirectErrorStream(true).start()
        val said = made.inputStream.bufferedReader().readText()
        assertEquals(said, 0, made.waitFor())
        if (padMb > 0) java.io.FileOutputStream(file, true).use { out ->
            val size = (padMb shl 20) + 8
            out.write(byteArrayOf((size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte(), 'f'.code.toByte(), 'r'.code.toByte(), 'e'.code.toByte(), 'e'.code.toByte()))
            val block = ByteArray(1 shl 20)
            repeat(padMb) { out.write(block) }
        }
        return file
    }

    private fun waitFor(what: String, seconds: Int = 90, ready: () -> Boolean) {
        val until = System.currentTimeMillis() + seconds * 1000L
        while (!ready() && System.currentTimeMillis() < until) Thread.sleep(50)
        assertTrue("timed out waiting for $what", ready())
    }

    @Test fun aNewBigVideoGetsItsPreviewCopyAfterAllCopiesWereCleared() {
        folder.deleteRecursively()
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putBoolean(VideoProxies.SETTING, true).putBoolean(VideoProxies.USE, true).putInt(VideoProxies.SIZE, 360).putBoolean(AppSettings.LIGHTER_PREVIEW, false).apply()
        VideoProxies.paused = false
        VideoProxies.playing = false
        VideoProxies.forgetChecks()
        VideoProxies.settingChanged()
        val older = android.net.Uri.fromFile(sparse("older.mp4", 0)).toString()
        VideoProxies.create(context, older)
        waitFor("the first copy") { VideoProxies.has(context, older) }
        VideoProxies.clear(context)
        System.setProperty("am.data", File(folder, "data").also { it.deleteRecursively() }.absolutePath)
        val source = sparse("new big video.mp4", 40)
        val sourceUri = android.net.Uri.fromFile(source).toString()
        val app = DeskAppState()
        val state = runBlocking { app.openNow(app.store.create(Scene.parse("""<scene width="1080" height="1080" fps="30" totalTime="5000"></scene>"""))) }!!
        val copies = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        state.copyScope = copies
        try {
            runBlocking { state.addPicked(context, android.net.Uri.parse(sourceUri)) }
            waitFor("the project's own copy") { state.scene.layers.single().node["fillVideo"] != sourceUri }
            val kept = state.scene.layers.single().node["fillVideo"]!!
            assertTrue(app.store.inMediaFolder(kept))
            waitFor("the preview copy of $kept") { VideoProxies.has(context, kept) }
        } finally {
            copies.cancel()
            runBlocking { app.closeEditor() }
            app.engine.close()
        }
    }
}
