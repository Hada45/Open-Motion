package app.absentmotion.ai

import android.content.Context
import android.net.Uri
import app.absentmotion.desk.DeskMedia
import app.absentmotion.desk.DeskProbe
import app.absentmotion.export.SmoothLevel
import app.absentmotion.export.FrameInterpolation
import app.absentmotion.export.Smoothing
import app.absentmotion.engine.EngineThread
import app.absentmotion.model.Scene
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.XmlNode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

class DeskAiPortsTest {
    private val context = object : Context() {
        override val filesDir: File get() = File("../build/ai-model-test/files").absoluteFile.also { it.mkdirs() }
    }
    private val media = File("../testdata/media").absoluteFile

    private fun tinyVideo(): Pair<Layer, MediaDeclaration> {
        val file = File("build/ai-input-small.mp4").absoluteFile
        val process = ProcessBuilder(app.absentmotion.Judge.ffmpeg, "-nostdin", "-v", "error", "-y", "-i", media.resolve("test-video.mp4").path,
            "-t", "0.8", "-vf", "scale=64:36,fps=5", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", file.path).start()
        check(process.waitFor() == 0)
        val uri = Uri.fromFile(file).toString()
        val layer = Layer(XmlNode("shape", mapOf("id" to "1", "startTime" to "0", "endTime" to "800", "fillType" to "media", "fillVideo" to uri, "outTime" to "800", "s" to ".rect")))
        return layer to MediaDeclaration(XmlNode("media", mapOf("uri" to uri, "width" to "64", "height" to "36", "fps" to "5", "duration" to "800000", "type" to "video/mp4")))
    }

    @Test fun enhanceVideoWritesUpscaledClip() = runBlocking {
        assumeTrue(AiModel.Cartoon.installed(context))
        val (layer, info) = tinyVideo()
        val output = AiEnhance.run(context, layer, info, EnhanceOptions(EnhanceMode.Upscale2, cartoon = true)) { _, _ -> }
        try {
            val stream = DeskProbe.of(output.file).streams.first { it.type == "video" }
            assertTrue(stream.width == 128 && stream.height == 72)
            assertTrue(DeskProbe.of(output.file).audio != null)
            assumeReadable(output.file)
            assertTrue(DeskMedia.frame(output.file, 200, 128) != null)
        } finally { output.file.delete() }
    }

    @Test fun theGraphicsChipCheckKnowsAWrongPicture() = runBlocking {
        val asked = probePicture(32)
        assertTrue(probeLooksRight(asked, asked))
        assertTrue(!probeLooksRight(asked, IntArray(asked.size) { if ((it % 32 / 4 + it / 32 / 4) % 4 < 2) 0xff000000.toInt() else asked[it] }))
        for (model in listOf(AiModel.Detail, AiModel.Cartoon, AiModel.DetailMax, AiModel.CartoonMax)) {
            if (model.installed(context)) AiNet.open(context, model, gpu = false).use { net ->
                val seen = net.upscale(asked, 32, 32, 1)
                println("${model.folder}: " + asked.indices.sumOf { i -> (0..2).sumOf { c -> kotlin.math.abs((asked[i] shr (c * 8) and 255) - (seen[i] shr (c * 8) and 255)) } } / (asked.size * 3.0))
                assertTrue(model.folder, probeLooksRight(asked, seen))
            }
        }
        for (level in SmoothLevel.entries) if (level.model.installed(context)) AiNet.open(context, level.model, gpu = false).use { net ->
            val input = probePicture(level.padding)
            assertTrue(level.name, probeLooksRight(input, net.interpolate(input, input, level.padding, level.padding, 0.5f, level.padding)))
            println("${level.name}: checked")
        }
    }

    @Test fun maxModelsEnhanceSmallImagesWhenInstalled() = runBlocking {
        for (model in listOf(AiModel.DetailMax, AiModel.CartoonMax)) {
            assumeTrue(model.installed(context))
            AiNet.open(context, model, gpu = false).use { net ->
                val input = IntArray(16 * 16) { 0xff6080a0.toInt() }
                val output = net.upscale(input, 16, 16, 2)
                assertTrue(output.size == 32 * 32)
                assertTrue(output.any { it and 0xffffff != 0 })
            }
        }
    }

    @Test fun stripsMatchTheWholeImageAndReportProgress() = runBlocking {
        assumeTrue(AiModel.DetailMax.installed(context))
        AiNet.open(context, AiModel.DetailMax, gpu = false).use { net ->
            val width = 40
            val height = 70
            val input = IntArray(width * height) { 0xff000000.toInt() or ((it % width) * 6 shl 16) or ((it / width) * 3 shl 8) or 90 }
            val whole = net.upscale(input, width, height, 2)
            val steps = mutableListOf<Float>()
            val strips = upscaleInStrips(net, input, width, height, 2, rows = 24) { steps += it }
            assertTrue(strips.size == whole.size)
            val diff = whole.indices.sumOf { i -> (0..2).sumOf { c -> kotlin.math.abs((whole[i] shr (c * 8) and 255) - (strips[i] shr (c * 8) and 255)) }.toLong() } / (whole.size * 3.0)
            assertTrue("mean difference $diff", diff < 2.0)
            assertTrue(steps == listOf(24f / 70, 48f / 70, 1f))
        }
    }

    @Test fun maxImageEnhanceWritesPngWhenInstalled() = runBlocking {
        assumeTrue(AiModel.DetailMax.installed(context))
        val input = File.createTempFile("enhance-input-", ".png", File("build"))
        try {
            val pixels = java.awt.image.BufferedImage(16, 12, java.awt.image.BufferedImage.TYPE_INT_RGB)
            for (y in 0 until pixels.height) for (x in 0 until pixels.width) pixels.setRGB(x, y, (x * 16 shl 16) or (y * 20 shl 8) or 80)
            ImageIO.write(pixels, "png", input)
            val uri = Uri.fromFile(input).toString()
            val info = MediaDeclaration(XmlNode("media", mapOf("uri" to uri, "width" to "16", "height" to "12")))
            val output = AiEnhance.image(context, uri, info, EnhanceOptions(max = true), { _, _ -> })
            try {
                val image = ImageIO.read(output.file)
                assertTrue(image.width == 32 && image.height == 24)
            } finally { output.file.delete() }
        } finally { input.delete() }
    }

    @Test fun aiSmoothWritesInterpolatedClip() = runBlocking {
        assumeTrue(AiModel.SmoothLow.installed(context))
        val (layer, info) = tinyVideo()
        val engine = EngineThread(0xff000000.toInt(), context)
        val result = try { ClipSmooth.run(context, engine, layer, info, 10, Smoothing(FrameInterpolation.Ai, SmoothLevel.Low)) { _, _ -> } } finally { engine.close() }
        try {
            val video = DeskProbe.of(result.file).streams.first { it.type == "video" }
            assertTrue(video.fps >= 9.0)
            assertTrue(DeskProbe.of(result.file).audio != null)
            assumeReadable(result.file)
            assertTrue(DeskMedia.frame(result.file, 300, 64) != null)
        } finally { result.file.delete() }
    }

    @Test fun flowAndBlendSmoothVideo() = runBlocking {
        val (layer, info) = tinyVideo()
        for (method in listOf(FrameInterpolation.Blend, FrameInterpolation.Flow)) {
            val result = desktopClipSmooth(context, layer, info, 10, Smoothing(method, SmoothLevel.Low)) { _, _ -> }
            try {
                val video = DeskProbe.of(result.file).streams.first { it.type == "video" }
                assertTrue(video.fps >= 9.0)
                assertTrue(video.durationUs >= 700_000)
                assumeReadable(result.file)
                assertTrue(DeskMedia.frame(result.file, 600, 64) != null)
                fun pixels(at: Long): IntArray {
                    val image = DeskMedia.frame(result.file, at, 64)!!
                    return image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
                }
                val before = pixels(0)
                val middle = pixels(100)
                val after = pixels(200)
                assertTrue(!middle.contentEquals(before) && !middle.contentEquals(after))
            } finally { result.file.delete() }
        }
    }

    @Test fun aiInterpolationChangesExportFrame() = runBlocking {
        assumeTrue(AiModel.SmoothLow.installed(context))
        val (layer, info) = tinyVideo()
        val uri = info.uri
        val xml = """<scene title="x" width="64" height="36" totalTime="800" fps="10" bgcolor="#ff000000"><media uri="$uri" type="video/mp4" width="64" height="36" duration="800000" fps="5"/><shape id="1" startTime="0" endTime="800" fillType="media" fillVideo="$uri" outTime="800" mediaFillMode="stretch" s=".rect"><transform><location value="32,18,0"/></transform><property name="size" type="vec2" value="32,18"/></shape></scene>"""
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            val plain = engine.exportSession(xml, Smoothing(), 10) { still(100, 64, 36) }!!
            val smooth = engine.exportSession(xml, Smoothing(FrameInterpolation.Ai, SmoothLevel.Low), 10) { still(100, 64, 36) }!!
            assertTrue(!plain.contentEquals(smooth))
        } finally { engine.close() }
    }

    @Test fun aiInterpolationUsesAdjacentThirtyFpsFrames() = runBlocking {
        assumeTrue(AiModel.SmoothLow.installed(context))
        val file = File("build/ai-input-thirty.mp4").absoluteFile
        val process = ProcessBuilder(app.absentmotion.Judge.ffmpeg, "-nostdin", "-v", "error", "-y", "-i", media.resolve("test-video.mp4").path,
            "-t", "0.2", "-vf", "scale=64:36", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-an", file.path).start()
        check(process.waitFor() == 0)
        val uri = Uri.fromFile(file).toString()
        val xml = """<scene title="x" width="64" height="36" totalTime="200" fps="60" bgcolor="#ff000000"><media uri="$uri" type="video/mp4" width="64" height="36" duration="200000" fps="30"/><shape id="1" startTime="0" endTime="200" fillType="media" fillVideo="$uri" outTime="200" mediaFillMode="stretch" s=".rect"><transform><location value="32,18,0"/></transform><property name="size" type="vec2" value="32,18"/></shape></scene>"""
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            val plain = engine.exportSession(xml, Smoothing(), 60) { still(17, 64, 36) }!!
            val smooth = engine.exportSession(xml, Smoothing(FrameInterpolation.Ai, SmoothLevel.Low), 60) { still(17, 64, 36) }!!
            assertTrue(!plain.contentEquals(smooth))
        } finally { engine.close(); file.delete() }
    }

    @Test fun macFacesHandlesImageWithoutFaces() {
        assumeTrue(app.absentmotion.platform.PlatformFeatures.aiFaces)
        val image = ImageIO.read(media.resolve("test-image.jpg"))
        val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        assertTrue(desktopFaces(pixels, image.width, image.height, 0).isEmpty())
    }

    @Test fun videoMatteEncodesMask() = runBlocking {
        val file = media.resolve("test-video.mp4")
        val uri = Uri.fromFile(file).toString()
        val info = DeskProbe.of(file).streams.first { it.type == "video" }
        val layer = Layer(XmlNode("shape", mapOf("id" to "1", "startTime" to "0", "endTime" to "500", "fillType" to "media", "fillVideo" to uri, "inTime" to "200", "outTime" to "600", "s" to ".rect")))
        val declaration = MediaDeclaration(XmlNode("media", mapOf("uri" to uri, "width" to "${info.width}", "height" to "${info.height}", "fps" to "${info.fps}", "duration" to "${info.durationUs}")))
        val matte = VideoBackground.run(context, layer, declaration, 64, emptyList()) { _, _ -> }
        try {
            assumeReadable(matte.media.file)
            val frame = DeskMedia.frame(matte.media.file, 300, 128)!!
            val values = frame.getRGB(0, 0, frame.width, frame.height, null, 0, frame.width).map { it and 255 }
            assertTrue(values.max() - values.min() > 8)
        } finally { matte.media.file.delete() }
    }

    @Test fun bestCutoutProducesAlpha() = runBlocking {
        assumeTrue(AiModel.Cutout.installed(context))
        val result = BestCutout.run(context, Uri.fromFile(media.resolve("test-image.jpg")).toString(), null, 256) { _, _ -> }
        try {
            val image = ImageIO.read(result.file)
            val values = image.getRGB(0, 0, image.width, image.height, null, 0, image.width).map { it ushr 24 }
            assertTrue(values.max() - values.min() > 8)
        } finally { result.file.delete() }
    }

    @Test fun smallCutoutProducesAlpha() = runBlocking {
        assumeTrue(AiModel.CutoutSmall.installed(context))
        AiModel.CutoutSmall.verify(context, fresh = true)
        val result = BestCutout.runSmall(context, Uri.fromFile(media.resolve("test-image.jpg")).toString(), null, 256) { _, _ -> }
        try {
            val image = ImageIO.read(result.file)
            val values = image.getRGB(0, 0, image.width, image.height, null, 0, image.width).map { it ushr 24 }
            assertTrue(values.max() - values.min() > 8)
        } finally { result.file.delete() }
    }

    @Test fun rifeInterpolatesFrames() = runBlocking {
        assumeTrue(AiModel.SmoothLow.installed(context))
        val input = media.resolve("test-video.mp4")
        fun frame(ms: Long): IntArray {
            val image = DeskMedia.frame(input, ms, 64)!!
            return image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        }
        val a = frame(0)
        val b = frame(200)
        val image = DeskMedia.frame(input, 0, 64)!!
        AiSmooth.open(context, SmoothLevel.Low, false).use { net ->
            val output = net.between(a, b, image.width, image.height, 0.5f)
            assertTrue(output.size == a.size)
            assertTrue(output.indices.any { output[it] != a[it] && output[it] != b[it] })
        }
    }

    @Test fun rifeMediumAndHighRun() = runBlocking {
        assumeTrue(AiModel.SmoothMedium.installed(context) && AiModel.SmoothHigh.installed(context))
        val image = DeskMedia.frame(media.resolve("test-video.mp4"), 0, 32)!!
        val first = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        val nextImage = DeskMedia.frame(media.resolve("test-video.mp4"), 200, 32)!!
        val second = nextImage.getRGB(0, 0, nextImage.width, nextImage.height, null, 0, nextImage.width)
        for (level in listOf(SmoothLevel.Medium, SmoothLevel.High)) AiSmooth.open(context, level, false).use { net ->
            val output = net.between(first, second, image.width, image.height, 0.5f)
            assertTrue(output.size == first.size && output.indices.any { output[it] != first[it] && output[it] != second[it] })
        }
    }

    @Test fun enhanceDetailAndGrainRun() = runBlocking {
        assumeTrue(AiModel.Detail.installed(context) && AiModel.Grain.installed(context))
        val image = DeskMedia.frame(media.resolve("test-video.mp4"), 0, 32)!!
        val input = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        AiNet.open(context, AiModel.Detail, AiModel.Grain, 0.5f, false).use { net ->
            val output = net.upscale(input, image.width, image.height, 1)
            assertTrue(output.size == input.size && output.toSet().size > 8)
        }
    }

    @Test fun enhanceUpscalesFrame() = runBlocking {
        assumeTrue(AiModel.Cartoon.installed(context))
        val image = DeskMedia.frame(media.resolve("test-video.mp4"), 0, 32)!!
        val input = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        AiNet.open(context, AiModel.Cartoon, gpu = false).use { net ->
            val output = net.upscale(input, image.width, image.height, 2)
            assertTrue(output.size == input.size * 4)
            assertTrue(output.toSet().size > 8)
        }
    }

    @Test fun smoothSlowmoProducesSlowMotionWithBothModels() = runBlocking {
        val (_, info) = tinyVideo()
        for (model in SlowmoModel.entries) {
            val opts = SlowmoOptions(speed = 0.25f, fps = 20, model = model)
            val result = desktopSlowmo(context, info.uri, info, 0, 400, opts, upright = true) { _, _ -> }
            try {
                val video = DeskProbe.of(result.file).streams.first { it.type == "video" }
                assertTrue(video.fps >= 19.0)
                assertTrue(video.durationUs >= 1_400_000)
                assumeReadable(result.file)
                fun pixels(at: Long): IntArray {
                    val img = DeskMedia.frame(result.file, at, 64)!!
                    return img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
                }
                val start = pixels(0)
                val mid = pixels(400)
                val end = pixels(1200)
                assertTrue(!mid.contentEquals(start) && !mid.contentEquals(end))
            } finally { result.file.delete() }
        }
    }
}

internal fun assumeReadable(file: File) = assumeTrue("this tool still writes MPEG-4 part 2, which the Mac media engine cannot read yet", DeskMedia.frame(file, 0, 64) != null)
