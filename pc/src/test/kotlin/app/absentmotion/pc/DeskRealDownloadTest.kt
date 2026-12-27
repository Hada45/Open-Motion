package app.absentmotion.pc

import android.content.Context
import app.absentmotion.media.MediaEngine
import app.absentmotion.tools.DeskVideoDownloader
import app.absentmotion.tools.SaveMode
import app.absentmotion.tools.qualities
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class DeskRealDownloadTest {
    @Test fun aRealLinkIsSavedWithPictureAndSound() = runBlocking {
        val links = System.getenv("AM_REAL_DOWNLOADS").orEmpty().split(' ').filter { it.isNotBlank() }
        assumeTrue("set AM_REAL_DOWNLOADS to one or more links", links.isNotEmpty())
        val out = File("build/real-downloads").also { it.deleteRecursively(); it.mkdirs() }.canonicalFile
        val before = System.getProperty("am.exports")
        System.setProperty("am.exports", out.path)
        val context = Context()
        try {
            if (!DeskVideoDownloader.installed(context)) DeskVideoDownloader.install(context) {}
            assertTrue(DeskVideoDownloader.installed(context))
            for (link in links) {
                val info = DeskVideoDownloader.check(context, link)
                val item = info.items.first()
                for (mode in listOf(SaveMode.Both, SaveMode.VideoOnly, SaveMode.AudioOnly)) {
                    val options = qualities(item, mode, DeskVideoDownloader.av1Hardware)
                    if (options.isEmpty()) { println("${info.site} $mode: not offered"); continue }
                    val seen = ArrayList<Float>()
                    DeskVideoDownloader.download(context, link, info, mode, options.lastIndex) { seen += it }
                    val file = out.walkTopDown().filter { it.isFile }.maxBy { it.lastModified() }
                    val probe = MediaEngine.current.probe(file)
                    println("${info.site} \"${info.title}\" $mode ${options.last().side}p -> ${file.name} ${file.length()} bytes, ${seen.size} progress steps")
                    assertEquals("picture in $mode", mode != SaveMode.AudioOnly, "\"video\"" in probe)
                    assertEquals("sound in $mode", mode != SaveMode.VideoOnly, "\"audio\"" in probe)
                    assertEquals("whole bar", 1f, seen.last(), 0.01f)
                }
            }
        } finally {
            if (before == null) System.clearProperty("am.exports") else System.setProperty("am.exports", before)
        }
    }
}
