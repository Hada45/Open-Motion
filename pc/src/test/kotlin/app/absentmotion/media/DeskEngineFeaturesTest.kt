package app.absentmotion.media

import android.content.Context
import android.net.Uri
import app.absentmotion.desk.DeskMedia
import app.absentmotion.engine.EngineThread
import app.absentmotion.engine.variableRate
import app.absentmotion.export.Smoothing
import app.absentmotion.export.FrameInterpolation
import app.absentmotion.export.MotionBlur
import app.absentmotion.model.Pt
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.metadata.IIOMetadataNode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskEngineFeaturesTest {
    private val out = File("build/engine-features").absoluteFile.also { it.mkdirs() }
    private val context = object : Context() {
        override fun getExternalFilesDir(type: String?): File = out
    }

    @Test fun modelFileDraws() = runBlocking {
        val model = out.resolve("triangle.obj").apply { writeText("v -1 -1 0\nv 1 -1 0\nv 0 1 0\nf 1 2 3\n") }
        val uri = Uri.fromFile(model).toString()
        val xml = """<scene title="Model" width="128" height="128" totalTime="1000" fps="30" bgcolor="#ff000000"><model id="1" startTime="0" endTime="1000" src="$uri"><transform><location value="64,64,0"/></transform><property name="size" type="float" value="48"/><property name="ambient" type="float" value="1"/></model></scene>"""
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            val pixels = engine.exportSession(xml) { still(0, 128, 128) }
            assertNotNull(pixels)
            assertTrue(pixels!!.indices.step(4).count { (pixels[it].toInt() and 255) > 20 } > 100)
        } finally { engine.close() }
    }

    @Test fun modelTextureDraws() = runBlocking {
        val texture = BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 4) for (x in 0 until 4) texture.setRGB(x, y, 0xff0000)
        ImageIO.write(texture, "png", out.resolve("texture.png"))
        out.resolve("triangle.mtl").writeText("newmtl paint\nKd 1 1 1\nmap_Kd texture.png\n")
        val model = out.resolve("textured.obj").apply {
            writeText("mtllib triangle.mtl\nv -1 -1 0\nv 1 -1 0\nv 0 1 0\nvt 0 0\nvt 1 0\nvt 0.5 1\nusemtl paint\nf 1/1 2/2 3/3\n")
        }
        val uri = Uri.fromFile(model).toString()
        val xml = """<scene title="Model" width="128" height="128" totalTime="1000" fps="30" bgcolor="#ff000000"><model id="1" startTime="0" endTime="1000" src="$uri"><transform><location value="64,64,0"/></transform><property name="size" type="float" value="48"/><property name="ambient" type="float" value="1"/></model></scene>"""
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            val pixels = engine.exportSession(xml) { still(0, 128, 128) }!!
            assertTrue(pixels.indices.step(4).count { (pixels[it].toInt() and 255) > 100 && (pixels[it + 1].toInt() and 255) < 30 } > 100)
        } finally { engine.close() }
    }

    @Test fun exportBlendFlowAndBlurChangeVideo() = runBlocking {
        val video = out.resolve("smooth.mp4")
        val process = ProcessBuilder(app.absentmotion.Judge.ffmpeg, "-nostdin", "-v", "error", "-y", "-i", "../testdata/media/test-video.mp4",
            "-t", "0.8", "-vf", "scale=64:36,fps=5", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-an", video.path).start()
        assertEquals(0, process.waitFor())
        val uri = Uri.fromFile(video).toString()
        val xml = """<scene title="x" width="64" height="36" totalTime="800" fps="10" bgcolor="#ff000000"><media uri="$uri" type="video/mp4" width="64" height="36" duration="800000" fps="5"/><shape id="1" startTime="0" endTime="800" fillType="media" fillVideo="$uri" outTime="800" mediaFillMode="stretch" s=".rect"><transform><location value="32,18,0"/></transform><property name="size" type="vec2" value="32,18"/></shape></scene>"""
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            val plain = engine.exportSession(xml, Smoothing(), 10) { still(100, 64, 36) }!!
            for (setting in listOf(Smoothing(FrameInterpolation.Blend), Smoothing(FrameInterpolation.Flow), Smoothing(blur = MotionBlur.High))) {
                val smooth = engine.exportSession(xml, setting, 10) { still(100, 64, 36) }!!
                assertTrue("$setting", !plain.contentEquals(smooth))
            }
        } finally { engine.close() }
    }

    private fun movingBox(name: String, frames: Int, box: (Int) -> Int?): String {
        val folder = out.resolve(name).also { it.deleteRecursively(); it.mkdirs() }
        for (k in 0 until frames) {
            val image = BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB)
            for (y in 0 until 180) for (x in 0 until 320) image.setRGB(x, y, if (box(k) == null) 0xe0c040 + (x / 20 + y / 20) % 2 * 0x100030 else 0x102030 + (x / 9 * 7 + y / 11 * 13) % 5 * 0x060606)
            box(k)?.let { left -> for (y in 70 until 110) for (x in left until left + 40) image.setRGB(x, y, if ((x - left) / 8 % 2 == 0) 0xffffff else 0xd0d0d0) }
            ImageIO.write(image, "png", folder.resolve("%02d.png".format(k)))
        }
        val video = out.resolve("$name.mp4")
        val process = ProcessBuilder(app.absentmotion.Judge.ffmpeg, "-nostdin", "-v", "error", "-y", "-framerate", "10", "-i", folder.resolve("%02d.png").path,
            "-c:v", "libx264", "-crf", "6", "-pix_fmt", "yuv420p", video.path).start()
        assertEquals(0, process.waitFor())
        val uri = Uri.fromFile(video).toString()
        val length = frames * 100
        return """<scene title="x" width="320" height="180" totalTime="${length * 4}" fps="40" bgcolor="#ff000000"><media uri="$uri" type="video/mp4" width="320" height="180" duration="${length * 1000}" fps="10"/><shape id="1" startTime="0" endTime="${length * 4}" fillType="media" fillVideo="$uri" outTime="$length" speed="0.25" mediaFillMode="stretch" s=".rect"><transform><location value="160,90,0"/></transform><property name="size" type="vec2" value="160,90"/></shape></scene>"""
    }

    private val slow = Smoothing(FrameInterpolation.Flow, slow = true)

    @Test fun quickSlowMotionMovesTheBoxInsteadOfMixingTwoPictures() = runBlocking {
        val xml = movingBox("box", 5) { 60 + it * 32 }
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            for (step in listOf(5, 6, 7, 9, 10, 11)) {
                val pixels = engine.exportSession(xml, slow, 40) { still(step * 100, 320, 180) }!!
                fun light(x: Int) = pixels[(90 * 320 + x) * 4 + 1].toInt() and 255
                val left = 60 + step * 8
                assertTrue("step $step: the box is drawn at $left", (left + 4 until left + 36).all { light(it) > 180 })
                assertTrue("step $step: nothing is left beside it", ((0 until left - 4) + (left + 44 until 320)).count { light(it) >= 90 } <= 3)
            }
        } finally { engine.close() }
    }

    @Test fun quickSlowMotionShowsNoPictureBetweenTwoShots() = runBlocking {
        val xml = movingBox("cut", 4) { if (it < 2) 60 + it * 32 else null }
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            val (before, first, second, third, after) = engine.exportSession(xml, slow, 40) { listOf(400, 500, 600, 700, 800).map { still(it, 320, 180)!! } }
            assertTrue("the first quarter still shows the old shot", first.contentEquals(before))
            assertTrue("from the middle on the new shot is shown", second.contentEquals(after) && third.contentEquals(after))
            assertTrue(!before.contentEquals(after))
        } finally { engine.close() }
    }

    @Test fun picturesOfOnePairAreTheSameInAnyOrder() = runBlocking {
        val xml = movingBox("order", 4) { 40 + it * 24 }
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            for (setting in listOf(slow, Smoothing(FrameInterpolation.Flow), slow.copy(blur = MotionBlur.High))) {
                val times = listOf(100, 200, 300, 500, 600)
                val together = engine.exportSession(xml, setting, 40) { times.map { still(it, 320, 180)!! } }
                for ((k, time) in times.withIndex()) {
                    val alone = engine.exportSession(xml, setting, 40) { still(time, 320, 180) }!!
                    assertTrue("$setting at $time", alone.contentEquals(together[k]))
                }
            }
        } finally { engine.close() }
    }

    @Test fun fastMotionBlurIsOneSmoothStreak() = runBlocking {
        val xml = """<scene title="mb" width="640" height="120" totalTime="1000" fps="30" bgcolor="#ff000000"><shape id="1" startTime="0" endTime="999" fillType="color" mediaFillMode="fill" s=".rect"><transform><location><kf t="0" v="-300,60,0"/><kf t="1" v="7000,60,0"/></location></transform><fillColor value="#ffffffff"/><property name="size" type="vec2" value="20,40"/><effect id="absent.motionblur" hidden="false"/></shape></scene>"""
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            val pixels = engine.exportSession(xml, Smoothing(), 30) { still(60, 640, 120) }!!
            val steps = (0 until 639).map { x -> (pixels[(60 * 640 + x + 1) * 4].toInt() and 0xff) - (pixels[(60 * 640 + x) * 4].toInt() and 0xff) }.filter { kotlin.math.abs(it) > 1 }
            val stripes = steps.zipWithNext().count { (a, b) -> a * b < 0 }
            assertTrue("the streak shows $stripes stripes", stripes <= 2)
            fun lit(x: Int) = pixels[(60 * 640 + x) * 4].toInt() and 0xff
            assertTrue("the blur is centred on the layer like Alight's", lit(100) > 20 && lit(190) > 20 && lit(320) < 8)
        } finally { engine.close() }
    }

    @Test fun smoothingKeepsHigherRateSourceFrames() = runBlocking {
        val video = out.resolve("thirty.mp4")
        val process = ProcessBuilder(app.absentmotion.Judge.ffmpeg, "-nostdin", "-v", "error", "-y", "-i", "../testdata/media/test-video.mp4",
            "-t", "0.5", "-vf", "scale=64:36", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-an", video.path).start()
        assertEquals(0, process.waitFor())
        val uri = Uri.fromFile(video).toString()
        val xml = """<scene title="x" width="64" height="36" totalTime="500" fps="10" bgcolor="#ff000000"><media uri="$uri" type="video/mp4" width="64" height="36" duration="500000" fps="30"/><shape id="1" startTime="0" endTime="500" fillType="media" fillVideo="$uri" outTime="500" mediaFillMode="stretch" s=".rect"><transform><location value="32,18,0"/></transform><property name="size" type="vec2" value="32,18"/></shape></scene>"""
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            val plain = engine.exportSession(xml, Smoothing(), 30) { still(67, 64, 36) }!!
            val smooth = engine.exportSession(xml, Smoothing(FrameInterpolation.Blend), 30) { still(67, 64, 36) }!!
            assertTrue(!plain.contentEquals(smooth))
        } finally { engine.close() }
    }

    @Test fun nestedVideoIsDrawnAndSmoothed() = runBlocking {
        val video = out.resolve("nested.mp4")
        val process = ProcessBuilder(app.absentmotion.Judge.ffmpeg, "-nostdin", "-v", "error", "-y", "-i", "../testdata/media/test-video.mp4",
            "-t", "0.8", "-vf", "scale=64:36,fps=5", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-an", video.path).start()
        assertEquals(0, process.waitFor())
        val uri = Uri.fromFile(video).toString()
        val xml = """<scene title="x" width="64" height="36" totalTime="800" fps="10" bgcolor="#ff000000"><media uri="$uri" type="video/mp4" width="64" height="36" duration="800000" fps="5"/><embedScene id="2" startTime="0" endTime="800"><transform><location value="32,18,0"/></transform><scene width="64" height="36" totalTime="800" fps="10" retime="off" bgcolor="#00000000"><shape id="1" startTime="0" endTime="800" fillType="media" fillVideo="$uri" outTime="800" mediaFillMode="stretch" s=".rect"><transform><location value="32,18,0"/></transform><property name="size" type="vec2" value="32,18"/></shape></scene></embedScene></scene>"""
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            val plain = engine.exportSession(xml, Smoothing(), 10) { still(100, 64, 36) }!!
            val blend = engine.exportSession(xml, Smoothing(FrameInterpolation.Blend), 10) { still(100, 64, 36) }!!
            assertTrue(plain.indices.step(4).any { (plain[it].toInt() and 255) > 10 })
            assertTrue(!plain.contentEquals(blend))
        } finally { engine.close() }
    }

    @Test fun variableRateFramesAreDecodedAtTheirTimestamps() = runBlocking {
        val source = File("../testdata/media/test-video.mp4").absoluteFile
        val video = out.resolve("variable.mkv")
        val process = ProcessBuilder(app.absentmotion.Judge.ffmpeg, "-nostdin", "-v", "error", "-y", "-i", source.path, "-vf",
            "select=eq(n\\,0)+eq(n\\,3)+eq(n\\,12),scale=64:36", "-fps_mode", "vfr", "-c:v", "libx264", "-pix_fmt", "yuv420p", video.path).start()
        assertEquals(0, process.waitFor())
        val uri = Uri.fromFile(video).toString()
        val timestamps = VideoSources.timestamps(context, uri)
        assertEquals(3, timestamps.size)
        assertTrue(timestamps.variableRate())
        MediaEngine.current.videoSource(video).use { reader ->
            val first = reader.frameExact(timestamps[0])!!.rgba
            val second = reader.frameExact(timestamps[1])!!.rgba
            val third = reader.frameExact(timestamps[2])!!.rgba
            assertTrue(!first.contentEquals(second) && !second.contentEquals(third))
        }
        val xml = """<scene title="x" width="64" height="36" totalTime="500" fps="20" bgcolor="#ff000000"><media uri="$uri" type="video/mp4" width="64" height="36" duration="500000" fps="6"/><shape id="1" startTime="0" endTime="500" fillType="media" fillVideo="$uri" outTime="500" mediaFillMode="stretch" s=".rect"><transform><location value="32,18,0"/></transform><property name="size" type="vec2" value="32,18"/></shape></scene>"""
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            val plain = engine.exportSession(xml, Smoothing(), 20) { still(250, 64, 36) }!!
            val blend = engine.exportSession(xml, Smoothing(FrameInterpolation.Blend), 20) { still(250, 64, 36) }!!
            assertTrue(!plain.contentEquals(blend))
        } finally { engine.close() }
    }

    @Test fun lateVideoStreamsAreReadOnTheirOwnClock() = runBlocking {
        val video = out.resolve("late-video.mkv").also { it.delete() }
        val process = ProcessBuilder(app.absentmotion.Judge.ffmpeg, "-nostdin", "-v", "error", "-y", "-itsoffset", "0.5", "-f", "lavfi", "-i", "testsrc=size=64x48:rate=10:duration=2",
            "-f", "lavfi", "-i", "sine=duration=2.5", "-c:v", "ffv1", "-c:a", "pcm_s16le", video.path).start()
        assertEquals(0, process.waitFor())
        val stamps = VideoSources.timestamps(context, Uri.fromFile(video).toString())
        assertEquals(0L, stamps[0])
        MediaEngine.current.videoSource(video).use { reader ->
            val first = reader.frameExact(stamps[0])!!.rgba.copyOf()
            val fifth = reader.frameExact(stamps[5])!!.rgba.copyOf()
            assertTrue(!first.contentEquals(fifth))
            assertTrue(reader.frame(0)!!.rgba.contentEquals(first))
            assertTrue(reader.frame(500)!!.rgba.contentEquals(fifth))
        }
    }

    @Test fun hdrClipsAreNotCompressedAsSdr() {
        val hlg = out.resolve("hlg.mp4").also { it.delete() }
        val made = ProcessBuilder(app.absentmotion.Judge.ffmpeg, "-nostdin", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc=size=64x48:rate=10:duration=1",
            "-vf", "format=yuv420p10le,setparams=color_trc=arib-std-b67:color_primaries=bt2020:colorspace=bt2020nc", "-c:v", "libx264", hlg.path).start()
        assertEquals(0, made.waitFor())
        val small = out.resolve("hlg-small.mp4").also { it.delete() }
        MediaEngine.current.compress(hlg, app.absentmotion.tools.VideoJob(64, 48, 10, 200_000, 0, false, 0), false, 1_000_000, small, 0, 0, {}) { true }
        val color = ProcessBuilder(app.absentmotion.Judge.ffprobe, "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=color_space,color_transfer,color_primaries", "-of", "csv=p=0", small.path)
            .start().inputStream.bufferedReader().readText().trim()
        assertEquals("bt2020nc,arib-std-b67,bt2020", color)
    }

    @Test fun highRateVideoKeepsItsFrameRate() {
        val video = out.resolve("high-rate.mkv")
        val process = ProcessBuilder(app.absentmotion.Judge.ffmpeg, "-nostdin", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc=size=64x48:rate=240",
            "-frames:v", "24", "-c:v", "ffv1", video.path).start()
        assertEquals(0, process.waitFor())
        MediaEngine.current.videoSource(video).use { reader ->
            assertTrue(reader.info.fps > 200)
            val first = reader.frame(0)!!.rgba.copyOf()
            val later = reader.frame(25)!!.rgba.copyOf()
            assertTrue(!first.contentEquals(later))
        }
    }

    @Test fun datamoshChangesVideoAcrossFrames() = runBlocking {
        val source = File("../testdata/media/test-video.mp4").absoluteFile
        val uri = Uri.fromFile(source).toString()
        val prefix = """<scene title="x" width="64" height="36" totalTime="1000" fps="10" bgcolor="#ff000000"><media uri="$uri" type="video/mp4" width="1280" height="720" duration="5000000" fps="30"/><shape id="4" startTime="0" endTime="1000" fillType="media" fillVideo="$uri" outTime="1000" mediaFillMode="stretch" s=".rect"><transform><location value="32,18,0"/></transform><property name="size" type="vec2" value="32,18"/>"""
        val effect = """<effect id="absent.datamosh"><property name="start" type="float" value="0"/><property name="end" type="float" value="1"/><property name="decay" type="float" value="0"/></effect>"""
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            val plain = engine.exportSession(prefix + "</shape></scene>") { still(500, 64, 36) }!!
            val altered = engine.exportSession(prefix + effect + "</shape></scene>") { still(500, 64, 36) }!!
            assertTrue(!plain.contentEquals(altered))
        } finally { engine.close() }
    }

    @Test fun trackerFollowsDecodedMovingPatch() = runBlocking {
        repeat(5) { frame ->
            val image = BufferedImage(128, 96, BufferedImage.TYPE_INT_RGB)
            for (y in 20 until 76) for (x in 20 until 76) {
                val v = if ((x * 13 + y * 17 + (x * y) % 31) % 19 < 9) 0xffffff else 0x202020
                image.setRGB(x + frame * 4, y, v)
            }
            ImageIO.write(image, "png", out.resolve("track-$frame.png"))
        }
        val video = out.resolve("track.mkv")
        val process = ProcessBuilder(app.absentmotion.Judge.ffmpeg, "-nostdin", "-v", "error", "-y", "-framerate", "5", "-i", out.resolve("track-%d.png").path,
            "-c:v", "libx264", "-crf", "10", "-pix_fmt", "yuv420p", video.path).start()
        assertEquals(0, process.waitFor())
        FrameReader(context, Uri.fromFile(video).toString()).use { reader ->
            MotionTracker(listOf(Pt(48f, 48f)), MotionTracker.model(context)).use { tracker ->
                var end: TrackResult? = null
                assertEquals(5, reader.read(reader.timestamps.toList()) { _, frame -> end = tracker.track(frame.luma(1)) })
                assertTrue(end != null && !end!!.lost)
                assertTrue("tracked ${end!!.points[0].x}", kotlin.math.abs(end!!.points[0].x - 64f) < 3f)
            }
        }
    }

    @Test fun transparentGifProducesAnimatedColourAndMatte() = runBlocking {
        val file = out.resolve("transparent.gif")
        val writer = ImageIO.getImageWritersByFormatName("gif").next()
        ImageIO.createImageOutputStream(file).use { stream ->
            writer.output = stream
            writer.prepareWriteSequence(null)
            repeat(3) { frame ->
                val image = BufferedImage(64, 48, BufferedImage.TYPE_INT_ARGB)
                for (y in 12 until 36) for (x in 0 until 16) image.setRGB(x + 8 + frame * 16, y, 0xffff3300.toInt())
                val metadata = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image), null)
                val root = metadata.getAsTree(metadata.nativeMetadataFormatName) as IIOMetadataNode
                (root.getElementsByTagName("GraphicControlExtension").item(0) as IIOMetadataNode).apply {
                    setAttribute("delayTime", "10")
                    setAttribute("disposalMethod", "restoreToBackgroundColor")
                }
                metadata.setFromTree(metadata.nativeMetadataFormatName, root)
                writer.writeToSequence(IIOImage(image, null, metadata), null)
            }
            writer.endWriteSequence()
        }
        writer.dispose()
        val result = gifVideo(context, Uri.fromFile(file))!!
        try {
            assertNotNull(result.matte)
            val first = DeskMedia.frame(result.files[0], 0, 64)!!
            val second = DeskMedia.frame(result.files[0], 200, 64)!!
            assertTrue(first.getRGB(16, 24) != second.getRGB(16, 24))
            val mask = DeskMedia.frame(result.files[1], 0, 64)!!
            assertTrue((mask.getRGB(16, 24) and 255) > 200)
            assertTrue((mask.getRGB(60, 0) and 255) < 30)
        } finally { result.files.forEach { it.delete() } }
    }
}
