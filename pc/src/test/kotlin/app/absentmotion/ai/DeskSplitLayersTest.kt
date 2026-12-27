package app.absentmotion.ai

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.dp
import app.absentmotion.ui.home.BigButton
import app.absentmotion.ui.home.SplitPartEditor
import app.absentmotion.ui.home.SplitPartsView
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Palette
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class DeskSplitLayersTest {
    private val models: File? = System.getenv("AM_SPLIT_MODELS")?.let(::File)

    @Test fun aPhotoSplitsIntoTransparentPartsThatAddUpToThePicture() = runBlocking {
        val folder = models
        assumeTrue(folder != null && AiModel.SplitParts.files.all { File(folder, it.name).length() == it.bytes })
        if (folder == null) return@runBlocking
        val dir = java.nio.file.Files.createTempDirectory("split").toFile()
        try {
            val app = object : Context() {
                override val filesDir: File get() = File(dir, "files")
                override val cacheDir: File get() = File(dir, "cache").apply { mkdirs() }
            }
            AiModel.SplitParts.dir(app).mkdirs()
            AiModel.SplitParts.files.forEach { File(folder, it.name).copyTo(AiModel.SplitParts.file(app, it.name)) }
            assertTrue(AiModel.SplitParts.installed(app))
            val photo = File(System.getenv("AM_SPLIT_PHOTO") ?: "../testdata/media/test-image.jpg").absoluteFile
            val started = System.nanoTime()
            var last = 0f
            val result = SplitLayers.run(app, android.net.Uri.fromFile(photo).toString(), 0) { last = it }
            val seconds = (System.nanoTime() - started) / 1e9
            println("split ${result.parts.size} parts in %.1f s: ".format(seconds) + result.parts.joinToString { "${it.name} %.3f".format(it.share) })
            assertTrue(result.parts.size >= 2)
            assertEquals(1f, last, 0.001f)
            assertEquals(1f, result.parts.sumOf { it.share.toDouble() }.toFloat(), 0.01f)
            val source = ImageIO.read(photo)
            val sum = IntArray(result.width * result.height)
            for (part in result.parts) {
                val image = ImageIO.read(part.file)
                assertEquals(result.width, image.width)
                assertEquals(result.height, image.height)
                for (y in 0 until image.height) for (x in 0 until image.width) if (image.getRGB(x, y) ushr 24 != 0) sum[y * image.width + x]++
            }
            for (y in 0 until result.height) for (x in 0 until result.width) {
                assertEquals("$x $y", if (source.width == result.width && source.getRGB(x, y) ushr 24 == 0) 0 else 1, sum[y * result.width + x])
            }
            assertEquals(maxOf(source.width, source.height).coerceAtMost(SplitLayers.MAX_SIDE), maxOf(result.width, result.height))
            val preview = SplitLayers.preview(result.parts, result.parts.indices.toSet(), result.width, result.height, File(dir, "preview.png"))
            assertTrue(ImageIO.read(preview).width > 0)
            System.getenv("AM_SPLIT_OUT")?.let { out -> File(out).mkdirs(); result.folder.listFiles()!!.forEach { it.copyTo(File(out, it.name), overwrite = true) } }
            result.discard()
            assertTrue(!result.folder.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun tappingPictureOrTileSelectsPartAndDroppingGreysItOut() {
        val dir = java.nio.file.Files.createTempDirectory("split-ui").toFile()
        val previous = Am.palette
        try {
            val w = 120
            val h = 80
            val source = IntArray(w * h) { (0xFF shl 24) or (210 shl 16) or (170 shl 8) or 120 }
            val partsIdx = ByteArray(w * h) { i -> if (i % w < w / 2) 0 else 1 }
            val thumb0 = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            val thumb1 = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            val result = SplitResult(
                listOf(
                    SplitPart("Background", File(dir, "part-0.png"), thumb0, 0.5f, true),
                    SplitPart("Part 1", File(dir, "part-1.png"), thumb1, 0.5f, false),
                ),
                w, h, dir, SplitPreview(w, h, source, partsIdx),
            )
            Am.palette = Palette.Dark
            var keep by mutableStateOf(setOf(0, 1))
            var shown by mutableStateOf<Int?>(null)
            runSkikoComposeUiTest(size = Size(500f, 800f)) {
                setContent {
                    Column(Modifier.fillMaxSize().background(Am.SheetBg).padding(16.dp)) {
                        SplitPartsView(
                            result = result,
                            rotation = 0,
                            keep = keep,
                            shown = shown,
                            onKeep = { i -> keep = if (i in keep) keep - i else keep + i },
                            onSelect = { shown = it },
                        )
                    }
                }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Tap a part").fetchSemanticsNodes().isNotEmpty() }
                waitForIdle()
                onAllNodesWithText("Before").assertCountEquals(0)
                onAllNodesWithText("After").assertCountEquals(0)
                onAllNodesWithText("Compare").assertCountEquals(0)
                onNodeWithText("Tap a part").assertExists()

                val box = onNodeWithTag("split-preview")
                val size = box.fetchSemanticsNode().size
                box.performMouseInput { click(Offset(size.width * 0.75f, size.height * 0.5f)) }
                waitForIdle()
                assertEquals(1, shown)
                onNodeWithTag("split-preview").fetchSemanticsNode().let {
                    assertEquals("Part 1", it.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].first())
                }
                onNodeWithText("Part 1").assertExists()
                onAllNodesWithContentDescription("Part 1").assertCountEquals(2)

                box.performMouseInput { click(Offset(size.width * 0.25f, size.height * 0.5f)) }
                waitForIdle()
                assertEquals(0, shown)

                onAllNodesWithText("All parts").onFirst().performClick()
                waitForIdle()
                assertEquals(null, shown)

                onNodeWithContentDescription("Keep Part 1").performClick()
                waitForIdle()
                assertEquals(setOf(0), keep)
                Thread.sleep(250)
                waitForIdle()

                val img = box.captureToImage().toAwtImage()
                val keptPixel = img.getRGB((img.width * 0.25).toInt(), img.height / 2)
                val droppedPixel = img.getRGB((img.width * 0.75).toInt(), img.height / 2)
                val kr = (keptPixel shr 16) and 0xFF
                val kb = keptPixel and 0xFF
                val dr = (droppedPixel shr 16) and 0xFF
                val dg = (droppedPixel shr 8) and 0xFF
                val db = droppedPixel and 0xFF
                assertTrue(kb != kr)
                assertTrue(kotlin.math.abs(dr - dg) <= 3 && kotlin.math.abs(dg - db) <= 3)
            }
        } finally {
            Am.palette = previous
            dir.deleteRecursively()
        }
    }

    @Test fun tappingOffscreenPartScrollsBottomStripIntoView() {
        val dir = java.nio.file.Files.createTempDirectory("split-scroll").toFile()
        val previous = Am.palette
        try {
            val count = 12
            val w = 240
            val h = 80
            val source = IntArray(w * h) { (0xFF shl 24) or (180 shl 16) or (160 shl 8) or 140 }
            val partsIdx = ByteArray(w * h) { i -> ((i % w) * count / w).coerceIn(0, count - 1).toByte() }
            val parts = List(count) { i ->
                SplitPart(if (i == 0) "Background" else "Part $i", File(dir, "part-$i.png"), Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888), 1f / count, i == 0)
            }
            val result = SplitResult(parts, w, h, dir, SplitPreview(w, h, source, partsIdx))
            Am.palette = Palette.Dark
            var keep by mutableStateOf(parts.indices.toSet())
            var shown by mutableStateOf<Int?>(null)
            runSkikoComposeUiTest(size = Size(420f, 700f)) {
                setContent {
                    Column(Modifier.fillMaxSize().background(Am.SheetBg).padding(16.dp)) {
                        SplitPartsView(
                            result = result,
                            rotation = 0,
                            keep = keep,
                            shown = shown,
                            onKeep = { i -> keep = if (i in keep) keep - i else keep + i },
                            onSelect = { shown = it },
                        )
                    }
                }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Tap a part").fetchSemanticsNodes().isNotEmpty() }
                waitForIdle()
                assertTrue(onAllNodesWithContentDescription("Keep Part 10").fetchSemanticsNodes().isEmpty())

                val box = onNodeWithTag("split-preview")
                val size = box.fetchSemanticsNode().size
                box.performMouseInput { click(Offset(size.width * (10.5f / count), size.height * 0.5f)) }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Keep Part 10").fetchSemanticsNodes().isNotEmpty() }
                waitForIdle()
                assertEquals(10, shown)
                onNodeWithContentDescription("Keep Part 10").performClick()
                waitForIdle()
                assertFalse(10 in keep)
            }
        } finally {
            Am.palette = previous
            dir.deleteRecursively()
        }
    }

    @Test fun hugeMotionValuesStayInsideThePicture() {
        val dir = java.nio.file.Files.createTempDirectory("ai-warp").toFile()
        try {
            assertTrue(AiNative.loaded)
            val param = File(dir, "warp.param").apply { writeText("7767517\n3 3\nInput a 0 1 a\nInput b 0 1 b\nrife.Warp move 2 1 a b out\n") }
            val bin = File(dir, "warp.bin").apply { writeBytes(ByteArray(4)) }
            val handle = AiNative.nativeOpen(param.path, bin.path, null, 1f, false)
            assertTrue(handle != 0L)
            for (motion in floatArrayOf(3e9f, Float.POSITIVE_INFINITY, -3e9f, Float.NEGATIVE_INFINITY, Float.NaN)) {
                val numbers = FloatArray(16 * 16 * 3) { if (it < 256) 1f else motion }
                assertEquals(0, AiNative.nativeForward(handle, numbers, intArrayOf(16, 16, 1, 16, 16, 2), FloatArray(256), IntArray(3)))
            }
            AiNative.nativeClose(handle)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun missingOrCorruptModelFailsSafelyWithoutCrashing() {
        val dir = java.nio.file.Files.createTempDirectory("ai-safe").toFile()
        try {
            assertTrue(AiNative.loaded)
            assertEquals(0L, AiNative.nativeOpenStrict("", ""))
            assertEquals(0L, AiNative.nativeOpenStrict(File(dir, "missing.param").path, File(dir, "missing.bin").path))
            assertEquals(0L, AiNative.nativeOpen("", "", null, 1f, false))
            val badParam = File(dir, "bad.param").apply { writeText("7767517\n1 1\nInput in\n") }
            val badBin = File(dir, "bad.bin").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            assertEquals(0L, AiNative.nativeOpenStrict(badParam.path, badBin.path))
            assertEquals(0L, AiNative.nativeOpen(badParam.path, badBin.path, null, 1f, false))

            val app = object : Context() {
                override val filesDir: File get() = File(dir, "files")
                override val cacheDir: File get() = File(dir, "cache").apply { mkdirs() }
            }
            AiModel.SplitParts.dir(app).mkdirs()
            AiModel.SplitParts.files.forEach { f -> AiModel.SplitParts.file(app, f.name).writeText("corrupt") }
            val result = runCatching { AiNet.openStrict(app, AiModel.SplitParts, ENCODER_PARAM, ENCODER_BIN) }
            assertTrue(result.isFailure)
            assertFalse(AiModel.SplitParts.installed(app))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun rightClickingTileOrPreviewOpensEditBrushUndoRedoAndUpdatesResult() {
        val dir = java.nio.file.Files.createTempDirectory("split-edit-ui").toFile()
        val previous = Am.palette
        try {
            val w = 120
            val h = 80
            val file0 = File(dir, "part-0.png")
            val file1 = File(dir, "part-1.png")
            val px0 = IntArray(w * h) { i -> if (i % w < w / 2) (0xFF shl 24) or (200 shl 16) or (160 shl 8) or 120 else 0 }
            val px1 = IntArray(w * h) { i -> if (i % w >= w / 2) (0xFF shl 24) or (200 shl 16) or (160 shl 8) or 120 else 0 }
            fun savePng(px: IntArray, out: File) {
                val bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
                try { out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } } finally { bmp.recycle() }
            }
            savePng(px0, file0)
            savePng(px1, file1)
            val source = IntArray(w * h) { (0xFF shl 24) or (200 shl 16) or (160 shl 8) or 120 }
            val partsIdx = ByteArray(w * h) { i -> if (i % w < w / 2) 0 else 1 }
            val initial = SplitResult(
                listOf(
                    SplitPart("Background", file0, Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888), 0.5f, true),
                    SplitPart("Part 1", file1, Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888), 0.5f, false),
                ),
                w, h, dir, SplitPreview(w, h, source, partsIdx), source,
            )
            Am.palette = Palette.Dark
            var result by mutableStateOf(initial)
            var keep by mutableStateOf(setOf(0, 1))
            var shown by mutableStateOf<Int?>(null)
            var session by mutableStateOf<SplitEditSession?>(null)
            var addMode by mutableStateOf(true)
            var brushSize by mutableStateOf(0.14f)

            runSkikoComposeUiTest(size = Size(500f, 800f)) {
                setContent {
                    Column(Modifier.fillMaxSize().background(Am.SheetBg).padding(16.dp)) {
                        val active = session
                        if (active == null) {
                            SplitPartsView(
                                result = result,
                                rotation = 0,
                                keep = keep,
                                shown = shown,
                                onKeep = { i -> keep = if (i in keep) keep - i else keep + i },
                                onSelect = { shown = it },
                                onEdit = { idx ->
                                    addMode = true
                                    session = SplitEditSession.open(result, 0, idx)
                                },
                            )
                        } else {
                            SplitPartEditor(
                                session = active,
                                addMode = addMode,
                                brushSize = brushSize,
                                onAddModeChange = { addMode = it },
                                onBrushSizeChange = { brushSize = it },
                                modifier = Modifier.weight(1f).fillMaxSize(),
                            )
                            BigButton("Done", Modifier.fillMaxWidth()) {
                                result = active.commit()
                                session = null
                            }
                        }
                    }
                }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Part 1").fetchSemanticsNodes().isNotEmpty() }

                val preview = onNodeWithTag("split-preview")
                val pSize = preview.fetchSemanticsNode().size
                preview.performMouseInput { rightClick(Offset(pSize.width * 0.25f, pSize.height * 0.5f)) }
                waitForIdle()
                onNodeWithText("Edit").performClick()
                waitForIdle()
                assertEquals(0, session?.partIndex)

                val undo = onNodeWithContentDescription("Undo")
                undo.assertIsNotEnabled()
                onNodeWithText("Done").performClick()
                waitForIdle()
                assertEquals(null, session)

                onAllNodesWithContentDescription("Part 1").onFirst().performMouseInput { rightClick() }
                waitForIdle()
                onNodeWithText("Edit").performClick()
                waitForIdle()
                assertEquals(1, session?.partIndex)

                val canvas = onNodeWithTag("split-edit-canvas")
                val cSize = canvas.fetchSemanticsNode().size
                canvas.performMouseInput {
                    moveTo(Offset(cSize.width * 0.20f, cSize.height * 0.50f))
                    press()
                    moveTo(Offset(cSize.width * 0.35f, cSize.height * 0.50f))
                    release()
                }
                waitForIdle()
                onNodeWithContentDescription("Undo").assertIsEnabled()
                onNodeWithContentDescription("Undo").performClick()
                waitForIdle()
                onNodeWithContentDescription("Redo").assertIsEnabled()
                onNodeWithContentDescription("Redo").performClick()
                waitForIdle()

                onNodeWithText("Done").performClick()
                waitForIdle()
                assertEquals(null, session)
                assertTrue(result.parts[1].share > 0.52f)
                assertTrue(result.parts[0].share < 0.48f)

                val out0 = ImageIO.read(file0)
                val out1 = ImageIO.read(file1)
                var overlap = 0
                for (y in 0 until h) for (x in 0 until w) {
                    if ((out0.getRGB(x, y) ushr 24) > 0 && (out1.getRGB(x, y) ushr 24) > 0) overlap++
                }
                assertEquals(0, overlap)
            }
        } finally {
            Am.palette = previous
            dir.deleteRecursively()
        }
    }
}
