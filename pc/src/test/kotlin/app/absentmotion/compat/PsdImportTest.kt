package app.absentmotion.compat

import app.absentmotion.R
import app.absentmotion.library.ImportFailed
import app.absentmotion.library.Importer
import app.absentmotion.library.ProjectStore
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.blend
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PsdImportTest {
    @get:Rule val temp = TemporaryFolder()

    private class TestLayer(
        val name: String,
        val unicodeName: String? = null,
        val top: Int = 0,
        val left: Int = 0,
        val bottom: Int = 0,
        val right: Int = 0,
        val opacity: Int = 255,
        val visible: Boolean = true,
        val clipping: Boolean = false,
        val blendKey: String = "norm",
        val sectionType: Int = 0,
        val compression: Int = 0,
        val channels: Map<Int, ByteArray> = emptyMap(),
        val mask: TestMask? = null,
    )

    private class TestMask(
        val top: Int,
        val left: Int,
        val bottom: Int,
        val right: Int,
        val defaultColor: Int = 0,
        val flags: Int = 0,
    )

    private fun ByteArrayOutputStream.u8(v: Int) = write(v and 0xFF)
    private fun ByteArrayOutputStream.u16(v: Int) {
        u8(v ushr 8)
        u8(v)
    }

    private fun ByteArrayOutputStream.i32(v: Int) {
        u8(v ushr 24)
        u8(v ushr 16)
        u8(v ushr 8)
        u8(v)
    }

    private fun ByteArrayOutputStream.i64(v: Long) {
        i32((v ushr 32).toInt())
        i32(v.toInt())
    }

    private fun ByteArrayOutputStream.len(v: Long, psb: Boolean) {
        if (psb) i64(v) else i32(v.toInt())
    }

    private fun ByteArrayOutputStream.ascii(s: String) = write(s.toByteArray(Charsets.ISO_8859_1))

    private fun packBitsRow(row: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < row.size) {
            var run = 1
            while (i + run < row.size && run < 128 && row[i + run] == row[i]) run++
            if (run >= 3) {
                out.write((257 - run) and 0xFF)
                out.write(row[i].toInt() and 0xFF)
                i += run
            } else {
                val start = i
                var count = 0
                while (i < row.size && count < 128) {
                    var ahead = 1
                    while (i + ahead < row.size && ahead < 3 && row[i + ahead] == row[i]) ahead++
                    if (ahead >= 3 && count > 0) break
                    i++
                    count++
                }
                out.write(count - 1)
                out.write(row, start, count)
            }
        }
        return out.toByteArray()
    }

    private fun predictRow(row: ByteArray, w: Int, depth: Int): ByteArray {
        val out = row.copyOf()
        if (depth == 8) {
            for (x in w - 1 downTo 1) {
                out[x] = ((out[x].toInt() and 0xFF) - (out[x - 1].toInt() and 0xFF)).toByte()
            }
        } else {
            for (x in w - 1 downTo 1) {
                val cur = ((row[x * 2].toInt() and 0xFF) shl 8) or (row[x * 2 + 1].toInt() and 0xFF)
                val prev = ((row[(x - 1) * 2].toInt() and 0xFF) shl 8) or (row[(x - 1) * 2 + 1].toInt() and 0xFF)
                val d = (cur - prev) and 0xFFFF
                out[x * 2] = (d ushr 8).toByte()
                out[x * 2 + 1] = d.toByte()
            }
        }
        return out
    }

    private fun zipBytes(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val def = Deflater()
        DeflaterOutputStream(out, def).use { it.write(data) }
        def.end()
        return out.toByteArray()
    }

    private fun encodeChannel(data: ByteArray, w: Int, h: Int, depth: Int, compression: Int, psb: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        out.u16(compression)
        val rowBytes = w * (depth / 8)
        when (compression) {
            0 -> out.write(data)
            1 -> {
                val rows = Array(h) { y -> packBitsRow(data.copyOfRange(y * rowBytes, (y + 1) * rowBytes)) }
                for (r in rows) {
                    if (psb) out.i32(r.size) else out.u16(r.size)
                }
                for (r in rows) out.write(r)
            }
            2 -> out.write(zipBytes(data))
            3 -> {
                val predicted = ByteArrayOutputStream()
                for (y in 0 until h) {
                    predicted.write(predictRow(data.copyOfRange(y * rowBytes, (y + 1) * rowBytes), w, depth))
                }
                out.write(zipBytes(predicted.toByteArray()))
            }
        }
        return out.toByteArray()
    }

    private fun buildPsd(
        w: Int,
        h: Int,
        depth: Int = 8,
        colorMode: Int = 3,
        headerChannels: Int = when (colorMode) { 1 -> 1; 4 -> 4; else -> 3 },
        layers: List<TestLayer> = emptyList(),
        mergedCompression: Int = 0,
        mergedChannels: List<ByteArray> = List(headerChannels) { ByteArray(w * h * (depth / 8)) },
        psb: Boolean = false,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.ascii("8BPS")
        out.u16(if (psb) 2 else 1)
        out.write(ByteArray(6))
        out.u16(headerChannels)
        out.i32(h)
        out.i32(w)
        out.u16(depth)
        out.u16(colorMode)
        out.i32(0)
        out.i32(0)
        if (layers.isEmpty()) {
            out.len(0L, psb)
        } else {
            val layerInfo = ByteArrayOutputStream()
            layerInfo.u16(layers.size and 0xFFFF)
            val channelBlobs = ArrayList<ByteArray>()
            for (l in layers) {
                layerInfo.i32(l.top)
                layerInfo.i32(l.left)
                layerInfo.i32(l.bottom)
                layerInfo.i32(l.right)
                layerInfo.u16(l.channels.size)
                val lw = (l.right - l.left).coerceAtLeast(0)
                val lh = (l.bottom - l.top).coerceAtLeast(0)
                for ((id, data) in l.channels) {
                    val cw = if (id == -2 && l.mask != null) (l.mask.right - l.mask.left) else lw
                    val ch = if (id == -2 && l.mask != null) (l.mask.bottom - l.mask.top) else lh
                    val blob = if (cw > 0 && ch > 0) encodeChannel(data, cw, ch, depth, l.compression, psb) else byteArrayOf(0, 0)
                    layerInfo.u16(id and 0xFFFF)
                    layerInfo.len(blob.size.toLong(), psb)
                    channelBlobs += blob
                }
                layerInfo.ascii("8BIM")
                layerInfo.ascii(l.blendKey)
                layerInfo.u8(l.opacity)
                layerInfo.u8(if (l.clipping) 1 else 0)
                layerInfo.u8(if (l.visible) 0 else 2)
                layerInfo.u8(0)
                val extra = ByteArrayOutputStream()
                if (l.mask != null) {
                    extra.i32(20)
                    extra.i32(l.mask.top)
                    extra.i32(l.mask.left)
                    extra.i32(l.mask.bottom)
                    extra.i32(l.mask.right)
                    extra.u8(l.mask.defaultColor)
                    extra.u8(l.mask.flags)
                    extra.u16(0)
                } else {
                    extra.i32(0)
                }
                extra.i32(0)
                val nameBytes = l.name.toByteArray(Charsets.ISO_8859_1)
                extra.u8(nameBytes.size)
                extra.write(nameBytes)
                val pad = (4 - ((nameBytes.size + 1) % 4)) % 4
                extra.write(ByteArray(pad))
                if (l.unicodeName != null) {
                    val u = l.unicodeName.toByteArray(Charsets.UTF_16BE)
                    val len = 4 + u.size
                    extra.ascii("8BIM")
                    extra.ascii("luni")
                    extra.i32(len)
                    extra.i32(l.unicodeName.length)
                    extra.write(u)
                    if (len % 2 != 0) extra.u8(0)
                }
                if (l.sectionType != 0) {
                    extra.ascii("8BIM")
                    extra.ascii("lsct")
                    extra.i32(12)
                    extra.i32(l.sectionType)
                    extra.ascii("8BIM")
                    extra.ascii(l.blendKey)
                }
                val extraBytes = extra.toByteArray()
                layerInfo.i32(extraBytes.size)
                layerInfo.write(extraBytes)
            }
            for (b in channelBlobs) layerInfo.write(b)
            if (layerInfo.size() % 2 != 0) layerInfo.u8(0)
            val liBytes = layerInfo.toByteArray()
            val lm = ByteArrayOutputStream()
            lm.len(liBytes.size.toLong(), psb)
            lm.write(liBytes)
            val lmBytes = lm.toByteArray()
            out.len(lmBytes.size.toLong(), psb)
            out.write(lmBytes)
        }
        out.u16(mergedCompression)
        val rowBytes = w * (depth / 8)
        when (mergedCompression) {
            0 -> for (ch in mergedChannels) out.write(ch)
            1 -> {
                val allRows = ArrayList<ByteArray>()
                for (ch in mergedChannels) {
                    for (y in 0 until h) allRows += packBitsRow(ch.copyOfRange(y * rowBytes, (y + 1) * rowBytes))
                }
                for (r in allRows) if (psb) out.i32(r.size) else out.u16(r.size)
                for (r in allRows) out.write(r)
            }
        }
        return out.toByteArray()
    }

    private fun solid(w: Int, h: Int, v: Int): ByteArray = ByteArray(w * h) { v.toByte() }
    private fun solid16(w: Int, h: Int, hi: Int, lo: Int = 0): ByteArray = ByteArray(w * h * 2) { if (it % 2 == 0) hi.toByte() else lo.toByte() }

    private fun readPng(uri: String): BufferedImage = ImageIO.read(File(java.net.URI(uri)))

    @Test fun aHiddenBaseHidesWhatIsClippedToIt() {
        fun square(name: String, clipping: Boolean, visible: Boolean) = TestLayer(name = name, top = 0, left = 0, bottom = 4, right = 4, visible = visible, clipping = clipping, compression = 0,
            channels = mapOf(0 to solid(4, 4, 200), 1 to solid(4, 4, 0), 2 to solid(4, 4, 0), -1 to solid(4, 4, 255)))
        val psd = buildPsd(8, 8, layers = listOf(square("Base", false, false), square("Clip", true, true), square("Next", false, true), square("Shown", true, true)))
        val hidden = Scene(readPsdBytes(psd, "Clips", temp.newFolder("psdClip")).root).layers.associate { it.label to it.hidden }
        assertEquals(mapOf("Base" to true, "Clip" to true, "Next" to false, "Shown" to false), hidden)
    }

    @Test fun importsRawRleGroupsMaskClipAndUnicodeNames() {
        val w = 20
        val h = 16
        val baseMask = ByteArray(4 * 4) { i -> if (i % 4 < 2) 255.toByte() else 0 }
        val baseLayer = TestLayer(
            name = "Base",
            unicodeName = "Base ★",
            top = 2, left = 4, bottom = 6, right = 8,
            opacity = 128,
            visible = true,
            blendKey = "mul ",
            compression = 0,
            channels = mapOf(
                0 to solid(4, 4, 255),
                1 to solid(4, 4, 0),
                2 to solid(4, 4, 0),
                -1 to solid(4, 4, 255),
                -2 to baseMask,
            ),
            mask = TestMask(top = 2, left = 4, bottom = 6, right = 8, defaultColor = 0, flags = 0),
        )
        val clipLayer = TestLayer(
            name = "Clip",
            top = 2, left = 4, bottom = 6, right = 8,
            clipping = true,
            compression = 1,
            channels = mapOf(
                0 to solid(4, 4, 0),
                1 to solid(4, 4, 255),
                2 to solid(4, 4, 0),
                -1 to solid(4, 4, 255),
            ),
        )
        val hiddenGroupLayer = TestLayer(
            name = "Inside",
            top = 0, left = 0, bottom = 4, right = 4,
            visible = false,
            blendKey = "zzzz",
            compression = 1,
            channels = mapOf(
                0 to solid(4, 4, 0),
                1 to solid(4, 4, 0),
                2 to solid(4, 4, 255),
            ),
        )
        val dividerStart = TestLayer(name = "</Layer group>", sectionType = 3, channels = mapOf(0 to ByteArray(0), 1 to ByteArray(0), 2 to ByteArray(0), -1 to ByteArray(0)))
        val groupEnd = TestLayer(name = "Folder", opacity = 200, visible = true, blendKey = "scrn", sectionType = 1, channels = mapOf(0 to ByteArray(0), 1 to ByteArray(0), 2 to ByteArray(0), -1 to ByteArray(0)))
        val psd = buildPsd(w, h, layers = listOf(baseLayer, clipLayer, dividerStart, hiddenGroupLayer, groupEnd))

        val outDir = temp.newFolder("psd1")
        val res = readPsdBytes(psd, "Artwork", outDir)
        val scene = Scene(res.root)
        assertEquals(20, scene.width)
        assertEquals(16, scene.height)
        assertEquals(3, scene.layers.size)
        assertEquals("Base ★", scene.layers[0].label)
        assertEquals("multiply", scene.layers[0].blend)
        assertEquals(128f / 255f, scene.layers[0].opacity, 0.01f)
        assertEquals(5f, scene.layers[0].location[0], 0.01f)
        assertEquals(4f, scene.layers[0].location[1], 0.01f)
        val basePng = readPng(scene.layers[0].node["fillImage"]!!)
        assertEquals(2, basePng.width)
        assertEquals(4, basePng.height)
        assertEquals(0xFFFF0000.toInt(), basePng.getRGB(0, 0))

        assertEquals("Clip", scene.layers[1].label)
        val clipPng = readPng(scene.layers[1].node["fillImage"]!!)
        assertEquals(2, clipPng.width)
        assertEquals(4, clipPng.height)
        assertEquals(0xFF00FF00.toInt(), clipPng.getRGB(0, 0))

        val folder = scene.layers[2]
        assertEquals("embedScene", folder.kind)
        assertEquals("Folder", folder.label)
        assertEquals("screen", folder.blend)
        assertEquals(200f / 255f, folder.opacity, 0.01f)
        val inner = folder.nested!!
        assertEquals(1, inner.layers.size)
        assertTrue(inner.layers[0].hidden)
        assertEquals("normal", inner.layers[0].blend)
        assertEquals(1, res.counts[PsdPart.BlendModes])
        assertEquals(1, res.counts[PsdPart.Masks])
        assertEquals(1, res.counts[PsdPart.Clipped])
        assertEquals(1, res.counts[PsdPart.Groups])

        val host = Scene.create("Host", 10, 8, 30, 0xFF000000.toInt())
        val wrapped = psdLayerGroup(res, "Artwork", host, 0, 1999)
        assertEquals("embedScene", wrapped.kind)
        assertEquals(5f, wrapped.location[0], 0.01f)
        assertEquals(4f, wrapped.location[1], 0.01f)
        assertEquals(0.5f, wrapped.scale[0], 0.01f)
    }

    @Test fun aMaskOnAGroupHidesWhatItHidesInPhotoshopAndPassThroughGroupsLetBlendingReachBelow() {
        val empty = mapOf(0 to ByteArray(0), 1 to ByteArray(0), 2 to ByteArray(0), -1 to ByteArray(0))
        fun paint(name: String, blend: String = "norm") = TestLayer(name = name, bottom = 4, right = 4, blendKey = blend, channels = mapOf(0 to solid(4, 4, 255), 1 to solid(4, 4, 0), 2 to solid(4, 4, 0), -1 to solid(4, 4, 255)))
        val start = TestLayer(name = "</Layer group>", sectionType = 3, channels = empty)
        fun end(name: String, blend: String, opacity: Int = 255, mask: Boolean = false) = TestLayer(name = name, blendKey = blend, opacity = opacity, sectionType = 1,
            channels = if (mask) empty + (-2 to ByteArray(16) { i -> if (i % 4 < 2) 255.toByte() else 0 }) else empty, mask = if (mask) TestMask(0, 0, 4, 4) else null)
        val res = readPsdBytes(buildPsd(8, 8, layers = listOf(
            start, start, paint("Deep"), end("Inner", "norm"), end("Masked", "pass", mask = true),
            start, paint("Shadow", "mul "), end("Loose", "pass"),
            start, paint("Faint", "mul "), end("Half", "pass", opacity = 100),
        )), "Groups", temp.newFolder("psdgroups"))
        val layers = Scene(res.root).layers
        assertEquals(listOf("Masked", "Shadow", "Half"), layers.map { it.label })
        val deep = readPng(layers[0].nested!!.layers.single().nested!!.layers.single().node["fillImage"]!!)
        assertEquals(2, deep.width)
        assertEquals("multiply", layers[1].blend)
        assertEquals(4, readPng(layers[1].node["fillImage"]!!).width)
        assertEquals("multiply", layers[2].nested!!.layers.single().blend)
        assertEquals(1, res.counts[PsdPart.Masks])
        assertEquals(1, res.counts[PsdPart.BlendModes])
    }

    @Test fun imports16BitZipPredictionGrayscaleCmykPsbAndMergedFallback() {
        val grad16 = ByteArray(8 * 2 * 2)
        for (y in 0 until 2) {
            for (x in 0 until 8) {
                val idx = (y * 8 + x) * 2
                grad16[idx] = (x * 30).toByte()
                grad16[idx + 1] = 0x55
            }
        }
        val zipLayer = TestLayer(
            name = "Zip16",
            top = 0, left = 0, bottom = 2, right = 8,
            compression = 3,
            channels = mapOf(0 to grad16, 1 to solid16(8, 2, 100), 2 to solid16(8, 2, 200)),
        )
        val psd16 = buildPsd(8, 2, depth = 16, layers = listOf(zipLayer))
        val res16 = readPsdBytes(psd16, "Deep", temp.newFolder("psd16"))
        val png16 = readPng(Scene(res16.root).layers[0].node["fillImage"]!!)
        assertEquals(210, (png16.getRGB(7, 0) ushr 16) and 0xFF)
        assertEquals(100, (png16.getRGB(7, 0) ushr 8) and 0xFF)
        assertEquals(200, png16.getRGB(7, 0) and 0xFF)

        val gray = buildPsd(4, 3, colorMode = 1, mergedCompression = 1, mergedChannels = listOf(solid(4, 3, 120)))
        val resGray = readPsdBytes(gray, "Gray", temp.newFolder("gray"))
        assertEquals(1, resGray.counts[PsdPart.Merged])
        val grayPng = readPng(Scene(resGray.root).layers[0].node["fillImage"]!!)
        assertEquals(0xFF787878.toInt(), grayPng.getRGB(0, 0))

        val cmyk = buildPsd(
            2, 2, colorMode = 4,
            mergedChannels = listOf(solid(2, 2, 255), solid(2, 2, 0), solid(2, 2, 0), solid(2, 2, 255)),
        )
        val resCmyk = readPsdBytes(cmyk, "Print", temp.newFolder("cmyk"))
        val cmykPng = readPng(Scene(resCmyk.root).layers[0].node["fillImage"]!!)
        assertEquals(0xFFFF0000.toInt(), cmykPng.getRGB(0, 0))

        val psb = buildPsd(
            4, 4, psb = true,
            layers = listOf(TestLayer("Big", top = 0, left = 0, bottom = 4, right = 4, compression = 1, channels = mapOf(0 to solid(4, 4, 10), 1 to solid(4, 4, 20), 2 to solid(4, 4, 30)))),
        )
        val resPsb = readPsdBytes(psb, "Large", temp.newFolder("psb"))
        val psbScene = Scene(resPsb.root)
        assertEquals(1, psbScene.layers.size)
        assertEquals("Big", psbScene.layers[0].label)
    }

    @Test fun homeImporterSavesPsdProjectAndRejectsBadFiles() {
        val store = ProjectStore(temp.newFolder("store"))
        val importer = Importer(store)
        val psd = buildPsd(6, 5, mergedChannels = listOf(solid(6, 5, 255), solid(6, 5, 128), solid(6, 5, 0)))
        val reports = importer.import({}, "Poster.psd") { psd.inputStream() }
        assertEquals(1, reports.size)
        assertEquals("Poster", reports[0].title)
        val loaded = store.load(reports[0].id)
        assertNotNull(loaded)
        assertEquals(6, loaded!!.width)
        assertEquals(5, loaded.height)
        assertEquals(1, loaded.layers.size)
        assertFalse(loaded.isMissing(loaded.layers[0].node["fillImage"]!!))

        val badInputs = listOf(
            "not a psd at all".toByteArray(),
            byteArrayOf('8'.code.toByte(), 'B'.code.toByte(), 'P'.code.toByte(), 'S'.code.toByte(), 0, 1),
            buildPsd(2, 2, depth = 32),
            buildPsd(2, 2, colorMode = 2),
        )
        for (bad in badInputs) {
            var failed = false
            try {
                importer.import({}, "bad.psd") { bad.inputStream() }
            } catch (_: ImportFailed) {
                failed = true
            }
            assertTrue(failed)
        }

        val hugeLayerCount = ByteArrayOutputStream().apply {
            ascii("8BPS")
            u16(1)
            write(ByteArray(6))
            u16(3)
            i32(4)
            i32(4)
            u16(8)
            u16(3)
            i32(0)
            i32(0)
            i32(8)
            i32(4)
            u16(30000)
            u16(0)
        }.toByteArray()
        var threwCount = false
        try {
            readPsdBytes(hugeLayerCount, "Boom", temp.newFolder("boom"))
        } catch (e: PsdError) {
            threwCount = e.text.id == R.string.psd_err_too_many_layers
        }
        assertTrue(threwCount)

        val zip2Layer = TestLayer(
            name = "Zip2",
            top = 0, left = 0, bottom = 2, right = 4,
            compression = 2,
            channels = mapOf(0 to solid(4, 2, 12), 1 to solid(4, 2, 34), 2 to solid(4, 2, 56), -1 to solid(4, 2, 255)),
        )
        val resZip2 = readPsdBytes(buildPsd(4, 2, layers = listOf(zip2Layer)), "Zip2Doc", temp.newFolder("zip2"))
        val zip2Png = readPng(Scene(resZip2.root).layers[0].node["fillImage"]!!)
        assertEquals(0xFF0C2238.toInt(), zip2Png.getRGB(0, 0))

        val truncatedRle = buildPsd(
            8, 4,
            layers = listOf(TestLayer("Cut", top = 0, left = 0, bottom = 4, right = 8, compression = 1, channels = mapOf(0 to solid(8, 4, 255), 1 to solid(8, 4, 0), 2 to solid(8, 4, 0)))),
        )
        var threwTrunc = false
        try {
            readPsdBytes(truncatedRle.copyOf(truncatedRle.size - 110), "Cut", temp.newFolder("cut"))
        } catch (e: PsdError) {
            threwTrunc = e.text.id == R.string.psd_err_damaged
        }
        assertTrue(threwTrunc)

        val resScaled = readPsdBytes(
            buildPsd(32, 16, mergedChannels = listOf(solid(32, 16, 200), solid(32, 16, 100), solid(32, 16, 50))),
            "Big",
            temp.newFolder("scaled"),
            limits = PsdLimits(maxSide = 16),
        )
        assertEquals(16, resScaled.width)
        assertEquals(8, resScaled.height)
        assertEquals(1, resScaled.counts[PsdPart.Scaled])
    }
}
