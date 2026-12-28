package app.absentmotion.pc

import android.content.Desk
import android.content.SharedPreferences
import android.content.mime
import android.net.Uri
import android.widget.Toast
import app.absentmotion.audio.audioDeclaration
import app.absentmotion.desk.DeskAppState
import app.absentmotion.desk.DeskFiles
import app.absentmotion.desk.DeskGallery
import app.absentmotion.desk.DeskLibrary
import app.absentmotion.desk.DeskSounds
import app.absentmotion.engine.EngineDebug
import app.absentmotion.engine.EngineThread
import app.absentmotion.export.MediaStoreExport
import app.absentmotion.export.adoptExport
import app.absentmotion.export.exportTemp
import app.absentmotion.media.videoDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.ui.home.DefaultNames
import app.absentmotion.ui.home.Form
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import javax.imageio.ImageIO
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem

class DeskReviewFixesTest {
    private val repo = File("..").canonicalFile
    private val saved = listOf("am.data", "user.home", "am.exports").associateWith { System.getProperty(it) }

    @After fun restoreProperties() {
        saved.forEach { (key, value) -> if (value == null) System.clearProperty(key) else System.setProperty(key, value) }
    }

    private fun prepare(name: String): File {
        System.setProperty("am.data", File("build/$name-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        System.setProperty("user.home", File("build/$name-home").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        return File("build/$name-files").also { it.deleteRecursively(); it.mkdirs() }.absoluteFile
    }

    private fun mediaScene(folder: File? = null): Scene {
        val media = folder?.also { repo.resolve("testdata/media").copyRecursively(it.resolve("media"), overwrite = true) } ?: repo.resolve("testdata")
        return Scene.parse(repo.resolve("testdata/scenes/media.xml").readText().replace("\"testdata/", "\"" + media.toURI().toString().replaceFirst("file:/", "file:///").trimEnd('/') + "/"))
    }

    private suspend fun engine(): EngineThread = EngineThread(0xff000000.toInt(), Desk.context).also { it.effects.first { e -> e.definitions.isNotEmpty() } }

    @Test fun aClosedEngineIsFreed() {
        val ref = runBlocking {
            val engine = engine()
            engine.setScene(mediaScene())
            engine.awaitMedia()
            engine.close()
            java.lang.ref.WeakReference(engine)
        }
        repeat(100) { if (ref.get() == null) return; System.gc(); Thread.sleep(100) }
        assertNull("a closed engine is still held after the export that made it", ref.get())
    }

    @Test fun forgettingTheProjectUnloadsItsMediaAndFreesItsFiles() = runBlocking {
        val folder = prepare("forget")
        val scene = mediaScene(folder)
        val engine = engine()
        try {
            engine.setScene(scene)
            engine.awaitMedia()
            assertTrue("video and pictures load", engine.loadedMediaCount() >= 3)
            engine.forgetMedia()
            assertEquals(0, engine.loadedMediaCount())
            assertTrue(folder.resolve("media/test-video.mp4").renameTo(folder.resolve("media/moved.mp4")))
            assertTrue(folder.resolve("media/moved.mp4").renameTo(folder.resolve("media/test-video.mp4")))
            assertTrue(engine.stillPng(scene.toXml(), 0, 64, 36, folder.resolve("still.png")))
            assertEquals("a still drawn on the home screen leaves nothing loaded", 0, engine.loadedMediaCount())
        } finally { engine.close() }
    }

    @Test fun forgettingTheProjectGivesItsGraphicsMemoryBack() = runBlocking {
        val folder = prepare("forget-graphics")
        val scene = mediaScene(folder)
        val engine = engine()
        try {
            engine.setScene(scene)
            engine.awaitMedia()
            assertTrue(engine.stillPng(scene.toXml(), 0, 1920, 1080, folder.resolve("still.png")))
            val before = engine.heldGraphics()
            org.junit.Assume.assumeTrue("no graphics card", before > 0)
            engine.forgetMedia()
            assertTrue("$before -> ${engine.heldGraphics()}", engine.heldGraphics() < before / 4)
        } finally { engine.close() }
    }

    @Test fun picturesAreReadAgainOnlyWhenTheyChange() = runBlocking {
        val folder = prepare("pictures")
        val scene = mediaScene(folder)
        val engine = engine()
        try {
            val start = EngineDebug.pictureReads
            engine.setScene(scene)
            engine.awaitMedia()
            val first = EngineDebug.pictureReads - start
            assertEquals("the two pictures are read once", 2, first)
            assertTrue(engine.stillPng(scene.toXml(), 0, 64, 36, folder.resolve("still.png")))
            engine.refreshMedia()
            engine.awaitMedia()
            assertEquals("a still and a media refresh read nothing again", first, EngineDebug.pictureReads - start)
            val png = folder.resolve("media/test-alpha.png")
            png.setLastModified(png.lastModified() + 5_000)
            engine.refreshMedia()
            engine.awaitMedia()
            assertEquals("only the changed picture is read again", first + 1, EngineDebug.pictureReads - start)
        } finally { engine.close() }
    }

    @Test fun aFinishedExportIsMovedIntoPlaceInsteadOfCopied() {
        val folder = prepare("adopt")
        System.setProperty("am.exports", folder.resolve("exports").absolutePath)
        val bytes = ByteArray(1 shl 20) { (it * 31).toByte() }
        val open = MediaStoreExport(Desk.context).open(null, "clip.mp4", "video/mp4")
        val finished = exportTemp("mp4").apply { writeBytes(bytes) }
        assertTrue(adoptExport(open.fd, finished))
        assertFalse("the encoded file is moved, not copied", finished.exists())
        val published = open.publish().toFile()!!
        assertEquals("clip.mp4", published.name)
        assertArrayEquals(bytes, published.readBytes())
        val other = exportTemp("mp4").apply { writeBytes(bytes) }
        RandomAccessFile(folder.resolve("plain.mp4"), "rw").use { assertFalse("an export the stores did not open is copied", adoptExport(it.fd, other)) }
        assertTrue(other.delete())
    }

    @Test fun aFinishedExportThatCannotBeMovedIntoPlaceIsCopiedIn() {
        val held = prepare("adoptcopy").resolve("held").apply { mkdirs() }
        val bytes = ByteArray(1 shl 16) { (it * 7).toByte() }
        val open = app.absentmotion.export.FolderExport(held).open(null, "clip.mp4", "video/mp4")
        val finished = exportTemp("mp4").apply { writeBytes(bytes) }
        held.setWritable(false)
        try { assertTrue(adoptExport(open.fd, finished)) } finally { held.setWritable(true) }
        assertArrayEquals(bytes, open.publish().toFile()!!.readBytes())
        finished.delete()
    }

    @Test fun aProjectMadeFromDroppedMediaTakesTheMediaSize() = runBlocking {
        val folder = prepare("dropped")
        val state = DeskAppState()
        val tall = folder.resolve("tall.png").also { ImageIO.write(BufferedImage(1080, 1920, BufferedImage.TYPE_INT_RGB), "png", it) }
        state.newProjectFor(listOf(tall), "tall").let { assertEquals(listOf(1080, 1920), listOf(it.width, it.height)) }
        state.newProjectFor(listOf(repo.resolve("testdata/media/test-video.mp4")), "clip").let { assertEquals(listOf(1280, 720, 30), listOf(it.width, it.height, it.fps)) }
        val defaults = Form(state.settings.newProject, emptyList(), DefaultNames(state.context), false).scene()
        state.newProjectFor(listOf(repo.resolve("testdata/media/test-audio.m4a")), "song").let {
            assertEquals(listOf(defaults.width, defaults.height, defaults.fps), listOf(it.width, it.height, it.fps))
            assertEquals("song", it.title)
        }
    }

    @Test fun soundAndVideoTypesTheLibraryListsCanBeAdded() = runBlocking {
        val folder = prepare("types")
        for (ext in DeskFiles.soundExtensions) assertEquals(ext, "audio", Desk.mime("x.$ext")?.substringBefore('/'))
        for (ext in DeskFiles.videoExtensions) assertEquals(ext, "video", Desk.mime("x.$ext")?.substringBefore('/'))
        assertTrue(DeskFiles.mediaExtensions.containsAll(DeskFiles.soundExtensions + DeskFiles.videoExtensions + DeskFiles.imageExtensions))
        val tone = ByteArray(16000) { i -> if (i % 2 == 0) (kotlin.math.sin(i / 2 * 2 * Math.PI * 440 / 8000) * 90).toInt().toByte() else 0 }
        val format = AudioFormat(8000f, 16, 1, true, true)
        val sounds = listOf("aif", "aiff", "aifc").map { ext ->
            folder.resolve("tone.$ext").also { AudioSystem.write(AudioInputStream(ByteArrayInputStream(tone), format, 8000), AudioFileFormat.Type.AIFF, it) }
        } + folder.resolve("book.m4b").also { repo.resolve("testdata/media/test-audio.m4a").copyTo(it) }
        for (file in sounds) {
            val uri = Uri.fromFile(file)
            assertEquals(file.name, "audio", Desk.context.contentResolver.getType(uri)?.substringBefore('/'))
            assertTrue(file.name, (audioDeclaration(Desk.context, uri)?.duration ?: 0) > 0)
        }
        val old = folder.resolve("phone.3gp").also { repo.resolve("testdata/media/test-video.mp4").copyTo(it) }
        assertTrue((videoDeclaration(Desk.context, Uri.fromFile(old))?.duration ?: 0) > 0)
    }

    @Test fun libraryListsOfDeletedProjectsAreForgotten() {
        val folder = prepare("library")
        val file = folder.resolve("a.png").also { ImageIO.write(BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "png", it) }
        for (id in listOf("keep", "gone")) {
            DeskLibrary.open(id, emptyList())
            DeskLibrary.remember(listOf(file))
            DeskLibrary.close()
        }
        DeskLibrary.forgetProjects(setOf("keep"))
        val keys = SharedPreferences.named("desk_library").all.keys
        assertTrue("recent:keep" in keys)
        assertFalse("recent:gone" in keys)
    }

    @Test fun aSoundFileThatCannotBeReadIsNotProbedOnEveryScan() {
        val folder = prepare("sounds")
        val broken = folder.resolve("broken.mp3").apply { writeText("not a sound") }
        val cache = folder.resolve("sounds.json")
        assertTrue(DeskSounds.scan(listOf(broken), folder, cache).isEmpty())
        val entry = org.json.JSONObject(cache.readText()).optJSONObject(broken.path)
        assertEquals(0L, entry?.optLong("ms", -1))
        assertTrue(DeskSounds.scan(listOf(broken), folder, cache).isEmpty())
    }

    @Test fun aSecondToastWaitsForTheFirst() {
        Toast.current.value = null
        val first = Toast.makeText(null, "one", Toast.LENGTH_SHORT)
        val second = Toast.makeText(null, "two", Toast.LENGTH_SHORT)
        first.show()
        second.show()
        Toast.makeText(null, "two", Toast.LENGTH_SHORT).show()
        assertSame(first, Toast.current.value)
        Toast.done(first)
        assertSame(second, Toast.current.value)
        Toast.done(second)
        assertNull(Toast.current.value)
    }

    @Test fun videoLengthsInLinkedFoldersAreRememberedBetweenStarts() {
        val folder = prepare("gallery")
        val videos = folder.resolve("videos").also { it.mkdirs() }
        val clip = videos.resolve("clip.mp4").also { repo.resolve("testdata/media/test-video.mp4").copyTo(it) }
        DeskLibrary.pin(videos, true)
        try {
            DeskGallery.query(Uri.parse("content://media/external/video/media"), arrayOf("_id", "duration"))!!.close()
            val remembered = org.json.JSONObject(File(Desk.context.cacheDir, "device-media.json").readText())
            assertTrue(remembered.keys().asSequence().any { it.startsWith(clip.absolutePath + ":") && remembered.optLong(it) > 0 })
        } finally { DeskLibrary.pin(videos, false) }
    }
}
