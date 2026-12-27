package app.absentmotion.library

import androidx.exifinterface.media.ExifInterface
import app.absentmotion.desk.trimDeskCache
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.net.InetAddress
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class DeskLibraryFixesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aRestoredBackupKeepsLinksToOtherFilesOnlyOnTheComputerThatMadeIt() {
        val oldRoot = tmp.newFolder("old")
        val outside = File(tmp.newFolder("videos"), "clip.png").apply { writeText("pixels") }.toURI().toString()
        val store = ProjectStore(oldRoot)
        val id = store.create(Scene(XmlNode("scene", linkedMapOf("width" to "10", "height" to "10", "title" to "Linked"),
            listOf(XmlNode("shape", linkedMapOf("id" to "1", "fillType" to "media", "fillImage" to outside)))))
            .withMedia(MediaDeclaration(XmlNode("media", linkedMapOf("uri" to outside, "filename" to "clip.png")))))
        val bytes = ByteArrayOutputStream().also { Backup.write(oldRoot, it, true) }.toByteArray()
        store.delete(id)
        Backup.restore(ProjectStore(oldRoot), oldRoot, ByteArrayInputStream(bytes))
        assertEquals(outside, ProjectStore(oldRoot).load(id)!!.layers.single().node["fillImage"])
        val newRoot = tmp.newFolder("new")
        Backup.restore(ProjectStore(newRoot), newRoot, ByteArrayInputStream(bytes))
        assertEquals("blocked-$outside", ProjectStore(newRoot).load(id)!!.layers.single().node["fillImage"])
    }

    @Test fun mediaWithoutASizeIsMeasuredWhenTheProjectOpens() {
        val picture = File(tmp.root, "flower.png").also { javax.imageio.ImageIO.write(java.awt.image.BufferedImage(48, 30, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", it) }.toURI().toString()
        val video = File("../testdata/media/test-video.mp4").absoluteFile.toURI().toString()
        fun record(uri: String, type: String) = MediaDeclaration(XmlNode("media", linkedMapOf("uri" to uri, "filename" to uri.substringAfterLast('/'), "type" to type)))
        val scene = Scene(XmlNode("scene", linkedMapOf("width" to "10", "height" to "10"), listOf(
            XmlNode("shape", linkedMapOf("id" to "1", "fillType" to "media", "fillImage" to picture)),
            XmlNode("shape", linkedMapOf("id" to "2", "fillType" to "media", "fillVideo" to video)))))
            .withMedia(record(picture, "image/png")).withMedia(record(video, "video/mp4"))
        val context = android.content.Context()
        val opened = MediaRelink.relink(context, scene)
        assertEquals(48 to 30, opened.media(picture)!!.let { it.width to it.height })
        val clip = opened.media(video)!!
        assertTrue("${clip.node}", clip.width > 0 && clip.height > 0 && clip.duration > 0)
        assertEquals("video/mp4", clip.type)
        assertEquals(opened, MediaRelink.relink(context, opened))
    }

    @Test fun theOrientationOfABigPhotoIsReadFromItsHeaderOnly() {
        val image = java.awt.image.BufferedImage(1200, 1200, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val random = java.util.Random(7)
        for (y in 0 until 1200) for (x in 0 until 1200) image.setRGB(x, y, random.nextInt())
        val plain = ByteArrayOutputStream().also { javax.imageio.ImageIO.write(image, "jpg", it) }.toByteArray()
        val tiff = byteArrayOf(0x4D, 0x4D, 0, 0x2A, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0)
        val body = "Exif\u0000\u0000".toByteArray() + tiff
        val app1 = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), ((body.size + 2) shr 8).toByte(), (body.size + 2).toByte()) + body
        val jpeg = plain.copyOfRange(0, 2) + app1 + plain.copyOfRange(2, plain.size)
        assertTrue(jpeg.size > 600_000)
        var read = 0L
        val counted = object : FilterInputStream(ByteArrayInputStream(jpeg)) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, len).also { if (it > 0) read += it }
        }
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, ExifInterface(counted).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
        assertTrue("read $read of ${jpeg.size}", read < jpeg.size / 2)
        val small = plain.copyOfRange(0, 2) + app1 + ByteArrayOutputStream().also {
            javax.imageio.ImageIO.write(java.awt.image.BufferedImage(8, 8, java.awt.image.BufferedImage.TYPE_INT_RGB), "jpg", it)
        }.toByteArray().let { it.copyOfRange(2, it.size) }
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, ExifInterface(ByteArrayInputStream(small)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
    }

    @Test fun fileLinksMayMoveToAnotherSecureSiteButNeverToAnUnsafeAddress() {
        val github = URI("https://github.com/owner/repo/releases/download/v1/p.absproj")
        assertTrue(projectFileHop(github, URI("https://release-assets.githubusercontent.com/github-production-release-asset/1?sp=r&sig=abc")))
        assertTrue(projectFileHop(URI("https://www.dropbox.com/s/a/p.absproj?dl=1"), URI("https://uc1.dl.dropboxusercontent.com/cd/0/get/x/file")))
        assertTrue(projectFileHop(URI("https://files.example:8443/p.absproj"), URI("https://files.example:8443/real/p.absproj")))
        assertFalse(projectFileHop(github, URI("http://release-assets.githubusercontent.com/x")))
        assertFalse(projectFileHop(github, URI("https://user@other.example/x")))
        assertFalse(projectFileHop(github, URI("https://other.example:8443/x")))
        assertFalse(projectFileHop(github, URI("https://other.example/x#part")))
        assertFalse(projectFileHop(URI("https://alight.link/Shared"), URI("https://other.example/p.zip")))
    }

    @Test fun aReceiverWithoutRoomStopsTheSenderBeforeAnyDataIsSent() {
        val payload = tmp.newFile("p.absproj").apply { writeBytes(ByteArray(300_000) { it.toByte() }) }
        val inbox = tmp.newFolder("inbox")
        LinkServer("Computer", true, false, null, { listOf("127.0.0.1") }, System::currentTimeMillis, InetAddress.getLoopbackAddress()).use { server ->
            val (client, host) = runBlocking {
                val accepted = async(Dispatchers.IO) { server.accept() }
                withTimeout(20_000) { linkConnect(server.issue()) } to accepted.await()
            }
            val receiver = CompletableFuture.supplyAsync {
                runCatching { runBlocking { receiveProject(host, inbox, { throw LinkFailure(LinkProblem.Failed, "no room") }, {}) { _, _, _ -> "never" } } }
            }
            try {
                runBlocking { withTimeout(20_000) { sendProject(client, Offer("P", payload.length(), 0, "p1"), payload, { fail() }, {}) } }
                fail()
            } catch (e: LinkFailure) {
                assertEquals(LinkProblem.Failed, e.problem)
                assertEquals("no room", e.detail)
            }
            assertTrue(receiver.get(20, TimeUnit.SECONDS).isFailure)
            assertTrue(inbox.listFiles().orEmpty().isEmpty())
        }
        checkRoom(tmp.root, 1)
        try {
            checkRoom(tmp.root, Long.MAX_VALUE)
            fail()
        } catch (e: LinkFailure) {
            assertEquals(LinkProblem.Failed, e.problem)
        }
    }

    @Test fun theDesktopCacheDropsOnlyOldFilesOutsideTheProxyFolderAndNeverFollowsLinks() {
        val cache = tmp.newFolder("cache")
        val now = System.currentTimeMillis()
        val old = now - 31L * 24 * 60 * 60 * 1000
        fun made(path: String, time: Long) = File(cache, path).apply { parentFile.mkdirs(); writeText(path); setLastModified(time) }
        val stale = made("community/files/a.bin", old)
        val fresh = made("http/index.json", now)
        val proxy = made("proxies/clip.mp4", old)
        val elsewhere = tmp.newFolder("elsewhere")
        val outside = File(elsewhere, "keep.txt").apply { writeText("keep"); setLastModified(old) }
        val windows = System.getProperty("os.name").startsWith("Windows")
        if (windows) {
            val junction = ProcessBuilder("cmd", "/c", "mklink", "/J", File(cache, "folder-link").path, elsewhere.path).redirectErrorStream(true).start()
            assertEquals(0, junction.waitFor())
            assertTrue(File(cache, "folder-link/keep.txt").exists())
        } else Files.createSymbolicLink(File(cache, "folder-link").toPath(), elsewhere.toPath())
        runCatching { Files.createSymbolicLink(File(cache, "file-link").toPath(), outside.toPath()) }.onFailure { if (!windows) throw it }
        assertEquals(1, trimDeskCache(cache, now))
        assertFalse(stale.exists())
        assertTrue(fresh.exists())
        assertTrue(proxy.exists())
        assertTrue(outside.exists())
    }

    @Test fun savingATemplateEndsWhenItsFolderCannotBeMade() {
        val engine = app.absentmotion.engine.EngineThread(0xff000000.toInt(), android.content.Desk.context)
        try {
            val store = TemplateStore(tmp.newFile("blocked")) { null }
            val ended = CompletableFuture<Throwable?>()
            Thread {
                ended.complete(runCatching { runBlocking { store.add(Scene.parse("""<scene width="10" height="10"/>"""), 0, engine) } }.exceptionOrNull())
            }.apply { isDaemon = true }.start()
            assertTrue(ended.get(10, TimeUnit.SECONDS) is java.io.IOException)
        } finally {
            engine.close()
        }
    }
}
