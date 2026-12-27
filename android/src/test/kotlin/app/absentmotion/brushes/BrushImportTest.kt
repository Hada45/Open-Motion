package app.absentmotion.brushes

import app.absentmotion.model.BrushLook
import app.absentmotion.model.DrawTool
import app.absentmotion.model.Layer
import app.absentmotion.model.Stroke
import app.absentmotion.model.StrokePoint
import app.absentmotion.model.StrokeTarget
import app.absentmotion.model.XmlNode
import app.absentmotion.model.strokesIn
import app.absentmotion.model.withBrushImages
import app.absentmotion.model.withStroke
import app.absentmotion.model.withoutStrokes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BrushImportTest {
    private fun be16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
    private fun be32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

    private fun disc(side: Int) = ByteArray(side * side) { i ->
        val dx = i % side - side / 2 + 0.5f
        val dy = i / side - side / 2 + 0.5f
        if (dx * dx + dy * dy < side * side / 4f) -1 else 0
    }

    private fun gbr(name: String, side: Int, spacing: Int, version: Int = 2): ByteArray {
        val title = name.toByteArray() + 0
        val header = (if (version == 1) 20 else 28) + title.size
        val out = ByteArrayOutputStream()
        out.write(be32(header)); out.write(be32(version)); out.write(be32(side)); out.write(be32(side)); out.write(be32(1))
        if (version != 1) { out.write("GIMP".toByteArray()); out.write(be32(spacing)) }
        out.write(title)
        out.write(disc(side))
        return out.toByteArray()
    }

    @Test fun packsInsidePacksWithoutEndAreRefused() {
        fun zipped(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip -> for ((name, data) in files) { zip.putNextEntry(ZipEntry(name)); zip.write(data) } }
        }.toByteArray()
        fun wrapped(data: ByteArray, times: Int) = (0 until times).fold(data) { inner, i -> zipped("mimetype" to "application/x-krita".toByteArray(), "brushes/x$i.${if (i == 0) "gbr" else "zip"}" to inner) }
        assertEquals(1, importBrushes("pack.bundle", wrapped(gbr("round", 16, 20), 1)) { null }.brushes.size)
        assertTrue(importBrushes("pack.bundle", wrapped(gbr("round", 16, 20), 40)) { null }.brushes.isEmpty())
    }

    private fun packBits(row: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < row.size) {
            var run = 1
            while (i + run < row.size && run < 128 && row[i + run] == row[i]) run++
            if (run >= 2) { out.write(1 - run); out.write(row[i].toInt()); i += run; continue }
            var literal = 1
            while (i + literal < row.size && literal < 128 && (i + literal + 1 >= row.size || row[i + literal] != row[i + literal + 1])) literal++
            out.write(literal - 1)
            out.write(row, i, literal)
            i += literal
        }
        return out.toByteArray()
    }

    private fun abr6(sides: List<Int>, subversion: Int = 1): ByteArray {
        val samples = ByteArrayOutputStream()
        for (side in sides) {
            val body = ByteArrayOutputStream()
            body.write(ByteArray(if (subversion == 1) 47 else 301))
            body.write(be32(0)); body.write(be32(0)); body.write(be32(side)); body.write(be32(side))
            body.write(be16(8)); body.write(1)
            val pixels = disc(side)
            val rows = (0 until side).map { packBits(pixels.copyOfRange(it * side, (it + 1) * side)) }
            rows.forEach { body.write(be16(it.size)) }
            rows.forEach { body.write(it) }
            val bytes = body.toByteArray()
            samples.write(be32(bytes.size)); samples.write(bytes)
            repeat((4 - bytes.size % 4) % 4) { samples.write(0) }
        }
        val out = ByteArrayOutputStream()
        out.write(be16(6)); out.write(be16(subversion))
        out.write("8BIMdesc".toByteArray()); out.write(be32(4)); out.write(ByteArray(4))
        out.write("8BIMsamp".toByteArray()); out.write(be32(samples.size())); out.write(samples.toByteArray())
        return out.toByteArray()
    }

    private fun abr2(): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(be32(0)); body.write(be16(40))
        val name = "Sponge"
        body.write(be32(name.length)); body.write(name.toByteArray(Charsets.UTF_16BE))
        body.write(ByteArray(9))
        body.write(be32(0)); body.write(be32(0)); body.write(be32(16)); body.write(be32(16)); body.write(be16(8)); body.write(0)
        body.write(disc(16))
        val computed = ByteArrayOutputStream().apply { write(be32(0)); write(be16(25)); write(be16(30)); write(be16(100)); write(be16(0)); write(be16(60)) }.toByteArray()
        val out = ByteArrayOutputStream()
        out.write(be16(2)); out.write(be16(2))
        out.write(be16(1)); out.write(be32(computed.size)); out.write(computed)
        out.write(be16(2)); out.write(be32(body.size())); out.write(body.toByteArray())
        return out.toByteArray()
    }

    private fun alphaOf(png: ByteArray): Pair<Int, Int> = (png.copyOfRange(16, 20).fold(0) { a, b -> a shl 8 or (b.toInt() and 255) }) to
        (png.copyOfRange(20, 24).fold(0) { a, b -> a shl 8 or (b.toInt() and 255) })

    @Test fun gimpBrushesKeepTheirTipSpacingAndName() {
        val result = importBrushes("dots.gbr", gbr("Dots", 20, 40))
        assertEquals(emptyList<Any>(), result.failures)
        val brush = result.brushes.single()
        assertEquals("Dots", brush.name)
        assertEquals(0.4f, brush.spacing, 1e-4f)
        assertEquals("GIMP", brush.format)
        val tip = brush.tip!!
        assertTrue(pngFits(tip))
        val (w, h) = alphaOf(tip)
        assertTrue("the empty border is cropped: $w x $h", w in 18..20 && h in 18..20)
        assertEquals("Old", importBrushes("old.gbr", gbr("Old", 8, 0, version = 1)).brushes.single().name)
        val pipe = "Confetti\n1 ncells:1 cellwidth:20 cellheight:20 step:1 dim:1 rank0:1 placement:constant\n".toByteArray() + gbr("cell", 20, 25)
        assertEquals("Confetti", importBrushes("confetti.gih", pipe).brushes.single().name)
        val round = importBrushes("soft.vbr", "GIMP-VBR\n1.0\nSoft Round\n25.0\n10.0\n0.3\n1.0\n0.0\n".toByteArray()).brushes.single()
        assertEquals("Soft Round", round.name)
        assertEquals(0.3f, round.hardness, 1e-4f)
        assertNull("a parametric brush is the round tip", round.tip)
    }

    @Test fun photoshopSampledTipsComeInAndComputedOnesBecomeRound() {
        val six = importBrushes("set.abr", abr6(listOf(24, 40)))
        assertEquals(emptyList<Any>(), six.failures)
        assertEquals(listOf("set 1", "set 2"), six.brushes.map { it.name })
        assertTrue(six.brushes.all { it.tip != null && it.format == "Photoshop" && it.spacing == 0.25f })
        assertEquals(2, importBrushes("two.abr", abr6(listOf(12, 12), subversion = 2)).brushes.size)
        val two = importBrushes("old.abr", abr2()).brushes
        assertEquals(2, two.size)
        assertNull(two[0].tip)
        assertEquals(0.6f, two[0].hardness, 1e-4f)
        assertEquals("Sponge", two[1].name)
        assertEquals(0.4f, two[1].spacing, 1e-4f)
        val broken = importBrushes("cut.abr", abr6(listOf(24)).copyOf(40))
        assertTrue(broken.brushes.isEmpty())
        assertTrue(broken.failures.single().second in setOf(BrushProblem.Damaged, BrushProblem.Empty))
        assertEquals(BrushProblem.NotBrush, importBrushes("x.abr", be16(99) + be16(1)).failures.single().second)
    }

    @Test fun myPaintSettingsBecomeOurs() {
        val json = """{"version":3,"settings":{"hardness":{"base_value":0.4,"inputs":{}},"opaque":{"base_value":0.7,"inputs":{}},
            "dabs_per_actual_radius":{"base_value":4.0,"inputs":{}},"radius_logarithmic":{"base_value":2.0,"inputs":{"pressure":[[0,-1],[1,0]]}},
            "opaque_multiply":{"base_value":0,"inputs":{"pressure":[[0,0],[1,1]]}}}}"""
        val brush = importBrushes("Charcoal.myb", json.toByteArray()).brushes.single()
        assertEquals("Charcoal", brush.name)
        assertEquals(0.4f, brush.hardness, 1e-4f)
        assertEquals(0.7f, brush.flow, 1e-4f)
        assertEquals(0.125f, brush.spacing, 1e-4f)
        assertEquals(0.3679f, brush.minSize, 1e-3f)
        assertEquals(1f, brush.fade, 1e-4f)
        val text = "version 2\nhardness 0.6\nopaque 0.9\ndabs_per_actual_radius 1.0\nradius_logarithmic 1.0 | pressure (0.0 -0.5), (1.0 0.0)\n"
        val old = importBrushes("old_pen.myb", text.toByteArray()).brushes.single()
        assertEquals("old pen", old.name)
        assertEquals(0.6f, old.hardness, 1e-4f)
        assertEquals(0.5f, old.spacing, 1e-4f)
        assertEquals(0.6065f, old.minSize, 1e-3f)
    }

    private fun plist(objects: List<ByteArray>, top: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("bplist00".toByteArray())
        val offsets = objects.map { o -> out.size().also { out.write(o) } }
        val table = out.size()
        offsets.forEach { out.write(be16(it)) }
        out.write(ByteArray(6)); out.write(2); out.write(1)
        out.write(ByteArray(7)); out.write(objects.size)
        out.write(ByteArray(7)); out.write(top)
        out.write(ByteArray(6)); out.write(be16(table))
        return out.toByteArray()
    }

    @Test fun procreateArchivesAreRead() {
        fun ascii(s: String) = (if (s.length < 15) byteArrayOf((0x50 or s.length).toByte()) else byteArrayOf(0x5F, 0x10, s.length.toByte())) + s.toByteArray()
        fun real(v: Double) = byteArrayOf(0x23) + java.lang.Double.doubleToLongBits(v).let { bits -> ByteArray(8) { (bits ushr (56 - it * 8)).toByte() } }
        fun uid(i: Int) = byteArrayOf(0x80.toByte(), i.toByte())
        fun refs(marker: Int, vararg r: Int) = byteArrayOf((marker or (if (marker == 0xD0) r.size / 2 else r.size)).toByte()) + r.map { it.toByte() }.toByteArray()
        val objects = listOf(
            ascii("\$null"), ascii("Ink Pen"), ascii("name"), ascii("plotSpacing"), ascii("dynamicsPressureSize"),
            uid(3), real(0.2), real(0.6), refs(0xD0, 2, 3, 4, 5, 6, 7), refs(0xA0, 0, 8, 0, 1),
            uid(1), ascii("root"), refs(0xD0, 11, 10), ascii("\$objects"), ascii("\$top"), refs(0xD0, 13, 14, 9, 12),
        )
        val settings = keyedArchive(plist(objects, 15))
        assertEquals("Ink Pen", settings["name"])
        assertEquals(0.2, settings["plotSpacing"] as Double, 1e-9)
        assertEquals(0.6, settings["dynamicsPressureSize"] as Double, 1e-9)
    }

    private fun zip(vararg entries: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> for ((name, data) in entries) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() } }
    }.toByteArray()

    private fun pngWithText(key: String, text: String): ByteArray {
        val out = ByteArrayOutputStream()
        fun chunk(type: String, body: ByteArray) {
            out.write(be32(body.size)); out.write(type.toByteArray()); out.write(body)
            out.write(be32(CRC32().apply { update(type.toByteArray()); update(body) }.value.toInt()))
        }
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        chunk("IHDR", be32(1) + be32(1) + byteArrayOf(8, 6, 0, 0, 0))
        val packed = ByteArrayOutputStream().also { o -> java.util.zip.DeflaterOutputStream(o, Deflater()).use { it.write(text.toByteArray()) } }.toByteArray()
        chunk("zTXt", key.toByteArray() + 0 + 0 + packed)
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun preset(engine: String, brush: String, extra: String = "") = pngWithText("preset", """<Preset paintopid="$engine" name="Ink $engine">
<param name="brush_definition" type="string"><![CDATA[$brush]]></param><param name="PressureSize" type="bool">true</param>$extra</Preset>""")

    @Test fun kritaPresetsUseTheirTipOrSayWhy() {
        val auto = importBrushes("round.kpp", preset("paintbrush", """<Brush type="auto_brush" spacing="0.05"><MaskGenerator type="circle" ratio="1" hfade="0.25" vfade="0.25" diameter="40"/></Brush>""")).brushes.single()
        assertEquals("Ink paintbrush", auto.name)
        assertEquals(0.05f, auto.spacing, 1e-4f)
        assertEquals(0.75f, auto.hardness, 1e-4f)
        assertEquals(0f, auto.minSize, 1e-4f)
        assertNull(auto.tip)
        val flat = importBrushes("flat.kpp", preset("paintbrush", """<Brush type="auto_brush" spacing="0.1"><MaskGenerator type="rect" ratio="0.3" hfade="0.1" vfade="0.1"/></Brush>""")).brushes.single()
        assertNotNull("a flat tip is drawn as a picture", flat.tip)
        val missing = importBrushes("tip.kpp", preset("paintbrush", """<Brush type="gbr_brush" filename="chalk.gbr" spacing="0.2"/>"""))
        assertEquals(BrushProblem.NoTip, missing.failures.single().second)
        assertEquals(BrushProblem.Unsupported, importBrushes("hairy.kpp", preset("hairybrush", "<Brush/>")).failures.single().second)
        val bundle = zip("mimetype" to "application/x-krita-resourcebundle".toByteArray(), "brushes/chalk.gbr" to gbr("Chalk", 16, 30),
            "paintoppresets/tip.kpp" to preset("paintbrush", """<Brush type="gbr_brush" filename="chalk.gbr" spacing="0.2"/>"""),
            "paintoppresets/hairy.kpp" to preset("hairybrush", "<Brush/>"))
        val both = importBrushes("pack.bundle", bundle)
        assertEquals(listOf("Ink paintbrush"), both.brushes.map { it.name })
        assertNotNull(both.brushes.single().tip)
        assertEquals(listOf("hairy.kpp" to BrushProblem.Unsupported), both.failures)
    }

    @Test fun ourOwnFilesRoundTripAndUnknownFilesAreRefused() {
        val tip = tipPng(Gray(16, 16, disc(16)))!!
        val brush = CustomBrush("Dry Ink", "Someone", 0.9f, 0.3f, 1.2f, 0.12f, 0.8f, 0.2f, 0.6f, 1.5f, tip, null)
        val back = CustomBrush.decode(brush.encode())
        assertEquals(brush.id, back.id)
        assertEquals(listOf("Dry Ink", "Someone"), listOf(back.name, back.creator))
        assertEquals(BrushLook("custom", 0.3f, 1.2f, 0.12f, 0.8f, 0.2f, 0.6f, 1.5f, brush.tipKey, null), back.look)
        assertEquals(brush.id, importBrushes("dry.ambrush", brush.encode()).brushes.single().id)
        assertEquals(BrushProblem.NotBrush, importBrushes("notes.txt", "hello".toByteArray(), decode = { null }).failures.single().second)
        val generic = importBrushes("mixed.zip", zip("a.gbr" to gbr("A", 8, 25), "readme.txt" to "x".toByteArray(), "b.gbr" to ByteArray(30)))
        assertEquals(listOf("A"), generic.brushes.map { it.name })
        assertEquals("b.gbr", generic.failures.single().first)
        assertEquals(BrushProblem.NotBrush, runCatching { CustomBrush.decode("PK junk".toByteArray()) }.exceptionOrNull().let { (it as BrushImportError).problem })
    }

    @Test fun theCommunityIndexListsBrushes() {
        val sha = "a".repeat(64)
        fun item(kind: String, name: String, file: String) = """{"kind":"$kind","name":"$name","title":"$name","added":"2026-12-04T12:00:00Z","file":"$file","bytes":1000,"sha256":"$sha"}"""
        val index = app.absentmotion.library.parseCommunityIndex("""{"format":"absentmotion-community","version":2,"items":[
            ${item("brush", "dry-ink", "brushes/dry-ink/dry-ink.ambrush")}, ${item("brush", "sneaky", "brushes/sneaky/sneaky.exe")},
            ${item("brush", "elsewhere", "effects/elsewhere/elsewhere.ambrush")}, ${item("sticker", "later", "stickers/later/later.png")}]}""", 68)
        assertEquals(listOf("dry-ink"), index.items.map { it.name })
        assertEquals(app.absentmotion.library.CommunityKind.Brush, index.items.single().kind)
    }

    @Test fun strokesCarryTheirTipPictureInsideTheLayer() {
        val tip = tipPng(Gray(16, 16, disc(16)))!!
        val brush = CustomBrush("Stamp", tip = tip)
        val stroke = Stroke(listOf(StrokePoint(0f, 0f, 1f), StrokePoint(10f, 0f, 1f)), -1, DrawTool.Brush, 12f, 1f, brush.look)
        assertEquals(stroke, Stroke.parse(stroke.toNode()))
        assertEquals(brush.tipKey, stroke.toNode()["tip"])
        val base = Layer(XmlNode("drawing", mapOf("id" to "1"), listOf(XmlNode("transform"))))
        val drawn = base.withStroke(stroke).withBrushImages(brush.images).withStroke(stroke).withBrushImages(brush.images)
        val pictures = drawn.node.children.filter { it.name == "brushImage" }
        assertEquals("one picture however many strokes use it", 1, pictures.size)
        assertEquals(brush.tipKey, pictures.single()["key"])
        assertEquals(2, drawn.strokesIn(StrokeTarget.Drawing).size)
        assertEquals(1, drawn.withoutStrokes(setOf(0)).node.children.count { it.name == "brushImage" })
        assertEquals("the picture goes with the last stroke that used it", 0, drawn.withoutStrokes(setOf(0, 1)).node.children.count { it.name == "brushImage" })
        val masked = base.withStroke(stroke, StrokeTarget.Mask).withBrushImages(brush.images, StrokeTarget.Mask)
        assertEquals(1, masked.node.child("brushMask")!!.children.count { it.name == "brushImage" })
    }
}
