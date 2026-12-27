package app.absentmotion.pc

import android.content.Desk
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.Choreographer
import androidx.compose.ui.graphics.asSkiaBitmap
import app.absentmotion.audio.Resampler
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.FramePlayer
import app.absentmotion.editor.FrameStore
import app.absentmotion.editor.PreviewCache
import app.absentmotion.engine.GpuGuard
import app.absentmotion.engine.NativeEngine
import app.absentmotion.engine.PreviewView
import app.absentmotion.library.AppSettings
import app.absentmotion.library.PreviewQuality
import app.absentmotion.media.KeyTimes
import app.absentmotion.media.openDemuxer
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopNative
import app.absentmotion.ui.editor.tileReach
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities

class LowEndPcTest {
    private fun fresh(name: String) {
        System.setProperty("am.data", File("build/lowend-$name").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
    }

    @Test fun aComputerWithoutAGraphicsCardTwoCoresOrEightGigabytesGetsTheLighterPreviewUnlessTheUserChoseOtherwise() {
        val gib = 1L shl 30
        assertTrue(GpuGuard.weak(8, 32 * gib, gpu = false))
        assertTrue(GpuGuard.weak(2, 32 * gib, gpu = true))
        assertTrue(GpuGuard.weak(8, 8 * gib, gpu = true))
        assertTrue(GpuGuard.weak(4, 6 * gib, gpu = true))
        assertFalse(GpuGuard.weak(4, 16 * gib, gpu = true))
        fresh("settings")
        val settings = AppSettings(Desk.context)
        settings.lighterPreview = true
        assertEquals(PreviewQuality.Half, settings.previewQuality)
        assertEquals(Resampler.LOW, settings.audioResampling)
        assertFalse(settings.backgroundPreview)
        assertTrue(settings.quickerWhileMoving)
        settings.previewQuality = PreviewQuality.Full
        settings.backgroundPreview = true
        assertEquals(PreviewQuality.Full, AppSettings(Desk.context).previewQuality)
        assertTrue(AppSettings(Desk.context).backgroundPreview)
        assertFalse(AppSettings(Desk.context).quickerWhileMoving)
        settings.lighterPreview = false
        val restored = AppSettings(Desk.context)
        assertFalse(restored.lighterPreview)
        assertEquals(Resampler.ULTRA, restored.audioResampling)
        assertFalse(AppSettings.lighterPreview(Desk.context))
    }

    @Test fun draftScenesAreSentAtMostOncePerFrame() {
        val runs = AtomicInteger()
        val callback = Choreographer.FrameCallback { runs.incrementAndGet() }
        val start = System.nanoTime()
        while (System.nanoTime() - start < 400_000_000L) {
            Choreographer.getInstance().postFrameCallback(callback)
            Thread.sleep(2)
        }
        Thread.sleep(40)
        SwingUtilities.invokeAndWait {}
        assertTrue("${runs.get()} runs in 400 ms", runs.get() in 10..30)
    }

    @Test fun droppedCachedFramesFreeTheirPictures() {
        val store = FrameStore(0, Long.MAX_VALUE, raw = true)
        repeat(3) { store.put(it, ByteArray(64 * 36 * 4) { b -> (b * 7 + it).toByte() }) }
        val player = FramePlayer(store, 64, 36)
        try {
            player.want(1, playing = false)
            val waited = System.nanoTime()
            while (player.shown == null && System.nanoTime() - waited < 5_000_000_000L) Thread.sleep(5)
            val image = player.shown!!.image
            player.drop()
            SwingUtilities.invokeAndWait {}
            assertTrue(image.asSkiaBitmap().isClosed)
        } finally {
            player.close()
            store.close()
        }
    }

    @Test fun theBackgroundCacheRestsBetweenFramesOnComputersToo() = runBlocking {
        fresh("cache")
        val desk = DeskAppState()
        val scene = Scene.parse("""<scene title="Rest" width="64" height="64" fps="30" totalTime="9999" bgcolor="#ff000000"><shape id="1" label="Shape" startTime="0" endTime="9999" fillType="color" s=".rect"><transform><location><kf t="0" v="0,0,0"/><kf t="1" v="64,64,0"/></location></transform><property name="size" type="vec2" value="20,20" /></shape></scene>""")
        val state = desk.openNow(desk.store.create(scene))!!
        try {
            state.engine.awaitMedia()
            desk.settings.backgroundPreview = true
            PreviewCache.clear()
            PreviewCache.fit = 1f
            val job = launch { PreviewCache.prepare(state, desk.context) { true } }
            delay(1500)
            job.cancel()
            val cached = PreviewCache.runs().sumOf { it.last - it.first + 1 }
            assertTrue("$cached frames in 1.5 s", cached in 1..60)
        } finally {
            PreviewCache.clear()
            desk.closeEditor()
        }
    }

    @Test fun theProcessorDrawsThePreviewStraightIntoItsPictureWithTheSamePixels() {
        NativeEngine().close()
        DesktopNative.useSoftware(true)
        val engine = try { NativeEngine() } finally { DesktopNative.useSoftware(GpuGuard.processorOnly) }
        try {
            engine.setScene(Scene.parse("""<scene title="Same" width="200" height="120" fps="30" totalTime="999" bgcolor="#ff204060"><shape id="1" label="Shape" startTime="0" endTime="999" fillType="color" s=".rect"><transform><location value="100,60,0" /></transform><property name="size" type="vec2" value="80,50" /><fillColor value="#ffe0a020" /></shape></scene>""").toXml())
            fun bitmap(fill: Int) = org.jetbrains.skia.Bitmap().apply {
                allocPixels(org.jetbrains.skia.ImageInfo(200, 120, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.PREMUL, org.jetbrains.skia.ColorSpace.sRGB))
                erase(fill)
            }
            val clean = bitmap(0)
            val dirty = bitmap(0xffff00ff.toInt())
            val view = PreviewView(0, 1f, 0f, 0f)
            assertTrue(engine.renderPreview(clean, 0.0, 1f, 0f, 0f, 0xff101010.toInt(), 0L, 0, view))
            assertTrue(engine.renderPreview(dirty, 0.0, 1f, 0f, 0f, 0xff101010.toInt(), 0L, 0, view))
            assertArrayEquals(clean.readPixels(), dirty.readPixels())
        } finally {
            engine.close()
        }
    }

    @Test fun aTileTakesAKeyFrameOnlyWithinItsReach() {
        val clip = Uri.fromFile(File("../testdata/media/test-video.mp4").canonicalFile)
        val keys = KeyTimes("$clip") { openDemuxer(Desk.context, clip, "video/") }
        try {
            assertTrue(keys.within(0, 0))
            assertTrue(keys.within(200_000, 500_000))
            assertFalse(keys.within(200_000, 100_000))
        } finally { keys.release() }
        val unreadable = KeyTimes("unreadable") { error("no video") }
        assertFalse(unreadable.within(0, 1_000_000))
        unreadable.release()
    }

    @Test fun timelineTilesComeFromTheNearestKeyFrameWithinHalfATile() {
        assertEquals(500_000L, tileReach(listOf(0 to 0L, 1 to 1_000_000L, 2 to 3_000_000L), 1))
        assertEquals(0L, tileReach(listOf(0 to 0L), 0))
        val clip = File("../testdata/media/test-video.mp4").canonicalFile
        val retriever = MediaMetadataRetriever().apply { setDataSource(clip.path) }
        try {
            fun pixels(timeUs: Long, nearUs: Long) = retriever.tileAt(timeUs, nearUs, 160, 96)!!.image.let { it.getRGB(0, 0, it.width, it.height, null, 0, it.width) }
            val key = pixels(0, 0)
            assertArrayEquals(key, pixels(200_000, 500_000))
            assertArrayEquals(pixels(200_000, 0), pixels(200_000, 100_000))
            assertFalse(key.contentEquals(pixels(200_000, 0)))
            assertArrayEquals(pixels(1_000_000, 0), pixels(1_300_000, 400_000))
        } finally {
            retriever.release()
        }
    }
}
