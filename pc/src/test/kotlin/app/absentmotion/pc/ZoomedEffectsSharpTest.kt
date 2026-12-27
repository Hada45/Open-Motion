package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import app.absentmotion.pc.engine.DesktopNative
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.hypot

class ZoomedEffectsSharpTest {
    private val root = File("..").canonicalFile

    private val smooth: String by lazy { picture(false) }
    private val detailed: String by lazy { picture(true) }

    private fun picture(lines: Boolean): String {
        val image = BufferedImage(480, 360, BufferedImage.TYPE_INT_ARGB)
        val blobs = listOf(Triple(150.0, 130.0, 70.0), Triple(330.0, 220.0, 90.0), Triple(260.0, 90.0, 40.0))
        for (y in 0 until 360) for (x in 0 until 480) {
            val blob = blobs.sumOf { (cx, cy, r) -> 1 - ((hypot(x - cx, y - cy) - r) / 10).coerceIn(0.0, 1.0) }.coerceAtMost(1.0)
            val line = if (lines && (x / 2) % 2 == 0) 180 else 0
            val r = (x * 255 / 480 * (1 - blob) + 250 * blob).toInt().coerceIn(0, 255)
            val g = (y * 255 / 360 - line).coerceIn(0, 255)
            val b = (128 + 100 * Math.sin(x / 60.0) * (1 - blob)).toInt().coerceIn(0, 255)
            val a = (60 + 195 * blob).toInt().coerceAtLeast(if (line > 0) 255 else 0)
            image.setRGB(x, y, (a shl 24) or (r shl 16) or (g shl 8) or b)
        }
        return File.createTempFile("zoomed-effects", ".png").also { ImageIO.write(image, "png", it); it.deleteOnExit() }.toURI().toString().replaceFirst("file:/", "file:///")
    }

    private val grainy: String by lazy {
        val image = BufferedImage(480, 360, BufferedImage.TYPE_INT_ARGB)
        val random = java.util.Random(5)
        val cells = Array(47) { IntArray(62) { random.nextInt(256) } }
        for (y in 0 until 360) for (x in 0 until 480) {
            val u = x / 8f; val v = y / 8f; val i = u.toInt(); val j = v.toInt(); val a = u - i; val b = v - j
            fun mix(k: Int): Int { val c = { q: Int, r: Int -> (cells[q][r] * (k + 3) * 37) % 256 }; return ((c(j, i) * (1 - a) + c(j, i + 1) * a) * (1 - b) + (c(j + 1, i) * (1 - a) + c(j + 1, i + 1) * a) * b).toInt() }
            image.setRGB(x, y, (255 shl 24) or (mix(0) shl 16) or (mix(1) shl 8) or mix(2))
        }
        File.createTempFile("zoomed-effects", ".png").also { ImageIO.write(image, "png", it); it.deleteOnExit() }.toURI().toString().replaceFirst("file:/", "file:///")
    }

    private fun scene(effects: String, behind: Boolean, picture: String = smooth) = Scene.parse("""<scene width="200" height="150" fps="30" totalTime="1000" bgcolor="#ff000000">""" +
        (if (behind) """<shape id="1" startTime="0" endTime="1000" fillType="media" mediaFillMode="stretch" s=".rect" fillImage="$picture"><transform><location value="100,75,0"/><rotation value="180"/></transform><property name="size" type="vec2" value="200,150"/></shape>""" else "") +
        """<shape id="2" startTime="0" endTime="1000" fillType="media" mediaFillMode="stretch" s=".rect" fillImage="$picture"><transform><location value="100,75,0"/><rotation value="12"/></transform><property name="size" type="vec2" value="120,90"/>$effects</shape></scene>""")

    private fun pixels(image: BufferedImage) = (image.raster.dataBuffer as java.awt.image.DataBufferInt).data.copyOf()

    private fun shrink(big: IntArray, w: Int, h: Int, k: Int) = IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        IntArray(4) { c -> (0 until k * k).sumOf { j -> big[(y * k + j / k) * w * k + x * k + j % k] shr (c * 8) and 255 } }.let { s ->
            (0 until 4).fold(0) { acc, c -> acc or ((s[c] + k * k / 2) / (k * k) shl (c * 8)) }
        }
    }

    private fun stretch(small: IntArray, w: Int, h: Int, k: Int): IntArray {
        val from = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE).also { it.raster.setDataElements(0, 0, w, h, small) }
        val to = BufferedImage(w * k, h * k, BufferedImage.TYPE_INT_ARGB_PRE)
        to.createGraphics().apply { setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); drawImage(from, 0, 0, w * k, h * k, null); dispose() }
        return pixels(to)
    }

    private fun difference(a: IntArray, b: IntArray): Pair<Double, Int> {
        val d = IntArray(a.size * 4) { abs((a[it / 4] shr (it % 4 * 8) and 255) - (b[it / 4] shr (it % 4 * 8) and 255)) }
        return d.average() to d.sorted()[(d.size * 0.99).toInt()]
    }

    private fun edges(p: IntArray, w: Int, h: Int): Double {
        fun luma(i: Int) = 0.3 * (p[i] shr 16 and 255) + 0.59 * (p[i] shr 8 and 255) + 0.11 * (p[i] and 255)
        var sum = 0.0
        for (y in 0 until h - 1) for (x in 0 until w - 1) {
            val i = y * w + x
            val dx = luma(i + 1) - luma(i)
            val dy = luma(i + w) - luma(i)
            sum += dx * dx + dy * dy
        }
        return sum / ((w - 1) * (h - 1))
    }

    private fun effect(id: String, vararg values: Pair<String, Any>) = """<effect id="$id" hidden="false">""" +
        values.joinToString("") { (name, v) -> """<property name="$name" type="${if (v is Boolean) "bool" else "float"}" value="$v"/>""" } + "</effect>"

    private val steppedAtOneX = setOf("glow", "cube")

    private val cases = listOf(
        "blur" to effect("absent.blur", "strength" to 0.5),
        "glow" to effect("absent.glow"),
        "shadow" to effect("absent.dropshadow"),
        "wave warp" to effect("absent.wavewarp", "magnitude" to 6),
        "tiles" to effect("absent.tiles", "zoom" to 0.6),
        "hue/saturation" to effect("absent.huesaturation"),
        "copy background" to effect("absent.backdrop") + effect("absent.blur", "strength" to 0.5),
        "crop with feather" to effect("absent.crop", "left" to 0.15, "top" to 0.1, "right" to 0.1, "bottom" to 0.2, "radius" to 0.3, "feather" to 4),
        "cube" to effect("absent.cube"),
    )

    @Test fun effectsDrawnFourTimesLargerAreSharperAndLookTheSameWhenShrunkBack() {
        val out = File("build/zoomed-effects").also { it.mkdirs() }
        val found = buildList {
            DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
                fun shot(effects: String, behind: Boolean, k: Int, picture: String = smooth): IntArray {
                    engine.setScene(scene(effects, behind, picture), null)
                    return pixels(engine.render(500, 200 * k, 150 * k))
                }
                for ((name, effects) in cases) {
                    val behind = name == "copy background"
                    val one = shot(effects, behind, 1)
                    val four = shot(effects, behind, 4)
                    val (mean, p99) = difference(shrink(one, 100, 75, 2), shrink(four, 100, 75, 8))
                    val plain = difference(shrink(shot("", behind, 1), 100, 75, 2), shrink(shot("", behind, 4), 100, 75, 8))
                    val (full, _) = difference(one, shrink(four, 200, 150, 4))
                    val sharp = edges(shot(effects, behind, 4, detailed), 800, 600)
                    val soft = edges(stretch(shot(effects, behind, 1, detailed), 200, 150, 4), 800, 600)
                    ImageIO.write(BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB_PRE).also { it.raster.setDataElements(0, 0, 800, 600, four) }, "png", out.resolve("${name.replace(Regex("\\W+"), "-")}.png"))
                    val line = "%s: half size mean %.3f (plain %.3f), p99 %d (plain %d), full size mean %.3f, edges %.1f vs stretched %.1f".format(name, mean, plain.first, p99, plain.second, full, sharp, soft)
                    println(line)
                    val stepped = name in steppedAtOneX
                    if (mean > plain.first + (if (stepped) 0.6 else 0.35) || p99 > plain.second + (if (stepped) 12 else 4) || full > 1.0 || sharp < soft * 1.25) add(line)
                }
            }
        }
        assertTrue(found.joinToString("\n"), found.isEmpty())
    }

    @Test fun aZoomedInPreviewShowsTheSamePixelsAsTheWholeFrameDrawnAtThatSize() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val handle = DesktopEngine::class.java.getDeclaredField("handle").apply { isAccessible = true }.getLong(engine)
            val w = 300
            val h = 200
            val bitmap = org.jetbrains.skia.Bitmap().apply { allocPixels(org.jetbrains.skia.ImageInfo(w, h, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.PREMUL, org.jetbrains.skia.ColorSpace.sRGB)) }
            for ((name, effects) in cases.filter { it.first in setOf("blur", "shadow", "glow", "hue/saturation") }) {
                engine.setScene(scene(effects, false), null)
                val whole = pixels(engine.render(500, 800, 600))
                val dx = -250f
                val dy = -180f
                val px = bitmap.peekPixels()!!
                assertTrue(DesktopNative.renderPreview(handle, 500.0, w, h, px.addr, px.rowBytes.toLong(), 4f, dx, dy, 0xff000000.toInt(), 0L, 0, false, 1, 0f, 0, null, floatArrayOf(), 1f))
                val bytes = bitmap.readPixels()!!
                var diff = 0L
                for (y in 0 until h) for (x in 0 until w) {
                    val p = whole[(y - dy.toInt()) * 800 + x - dx.toInt()]
                    val i = (y * w + x) * 4
                    diff += abs((bytes[i + 2].toInt() and 255) - (p shr 16 and 255)) + abs((bytes[i + 1].toInt() and 255) - (p shr 8 and 255)) + abs((bytes[i].toInt() and 255) - (p and 255))
                }
                val mean = diff.toDouble() / (w * h * 3)
                assertTrue("$name: zoomed preview differs from the whole frame by $mean", mean < 1.0)
            }
        }
    }

    @Test fun everySettingInPixelsKeepsItsPlaceWhenTheEffectIsDrawnLarger() {
        val found = mutableListOf<Pair<Double, String>>()
        var tried = 0
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            fun shot(effects: String, k: Int): IntArray {
                engine.setScene(scene(effects, true), null)
                return pixels(engine.render(500, 200 * k, 150 * k))
            }
            fun apart(effects: String) = difference(shrink(shot(effects, 1), 100, 75, 2), shrink(shot(effects, 4), 100, 75, 8)).first
            for (file in root.resolve("shared/assets/effects").listFiles()!!.sortedBy { it.name }) {
                val json = runCatching { org.json.JSONObject(file.readText()) }.getOrNull()?.takeIf { it.has("params") && it.has("id") } ?: continue
                val id = "absent." + json.getString("id")
                val usual = apart("""<effect id="$id" hidden="false"/>""")
                val params = json.getJSONArray("params")
                for (n in 0 until params.length()) {
                    val param = params.getJSONObject(n)
                    val name = param.getString("id")
                    if (!param.optBoolean("pixels")) continue
                    val point = param.optString("type") == "point"
                    val value = if (point) "30,-18" else "${param.optDouble("default", 0.0).let { if (it == 0.0) minOf(param.optDouble("max", 20.0), 20.0) else it * 1.5 }}"
                    val styled = listOf("") + listOf("style", "alight").filter { json.toString().contains("\"id\":\"$it\"") }.map { """<property name="$it" type="float" value="1"/>""" }
                    for (style in styled) {
                        val mean = apart("""<effect id="$id" hidden="false"><property name="$name" type="${if (point) "vec2" else "float"}" value="$value"/>$style</effect>""")
                        tried++
                        if (mean > usual + 1.5) found += mean to "%s %s=%s %s: %.2f, with defaults %.2f".format(id, name, value, style, mean, usual)
                    }
                }
            }
        }
        println("$tried settings tried")
        assertTrue(found.sortedByDescending { it.first }.joinToString("\n") { it.second }, tried > 100 && found.isEmpty())
    }

    @Test fun denoiseReachesEquallyFarWhenTheEffectIsDrawnLarger() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            fun shot(k: Int): IntArray {
                engine.setScene(scene(effect("absent.denoise", "radius" to 6, "strength" to 1), true, grainy), null)
                return pixels(engine.render(500, 200 * k, 150 * k))
            }
            val (mean, _) = difference(shrink(shot(1), 100, 75, 2), shrink(shot(4), 100, 75, 8))
            println("denoise: mean %.2f".format(mean))
            assertTrue("denoise: mean $mean", mean < 1.5)
        }
    }

    private val placed = mapOf(
        "standard cube" to """<effect id="absent.cube" hidden="false"><property name="alight" type="float" value="1"/><property name="position" type="vec2" value="20,130"/></effect>""",
        "standard cylinder" to """<effect id="absent.cylinder" hidden="false"><property name="alight" type="float" value="1"/><property name="position" type="vec2" value="20,30"/></effect>""",
        "fractal warp" to """<effect id="absent.fractalwarp" hidden="false"><property name="offset" type="vec2" value="40,-25"/></effect>""",
        "spill cleaner" to effect("absent.spillclean", "blur" to 30, "strength" to 1),
        "fill behind with Alight's edge" to effect("absent.fillbehind", "edgeStyle" to 1, "blur" to 200),
        "wide glow" to effect("absent.glow", "radius" to 60, "hardness" to 0.7),
    )

    @Test fun effectsStayInPlaceAndWholeWhenTheExportIsLarger() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            fun shot(effects: String, k: Int): IntArray {
                engine.setScene(scene(effects, true), null)
                return pixels(engine.render(500, 200 * k, 150 * k))
            }
            val found = placed.mapNotNull { (name, effects) ->
                val (mean, p99) = difference(shrink(shot(effects, 1), 100, 75, 2), shrink(shot(effects, 4), 100, 75, 8))
                println("$name: mean %.2f, p99 %d".format(mean, p99))
                "$name: mean %.2f, p99 %d".format(mean, p99).takeIf { mean > 1.0 || p99 > 14 }
            }
            assertTrue(found.joinToString("\n"), found.isEmpty())
        }
    }

    @Test fun effectsWorkedOutAtTheShownSizeWhileMovingLookLikeTheStillPicture() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val handle = DesktopEngine::class.java.getDeclaredField("handle").apply { isAccessible = true }.getLong(engine)
            val w = 100
            val h = 75
            val bitmap = org.jetbrains.skia.Bitmap().apply { allocPixels(org.jetbrains.skia.ImageInfo(w, h, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.PREMUL, org.jetbrains.skia.ColorSpace.sRGB)) }
            fun shown(moving: Boolean): IntArray {
                DesktopNative.setMoving(handle, moving)
                val px = bitmap.peekPixels()!!
                assertTrue(DesktopNative.renderPreview(handle, 500.0, w, h, px.addr, px.rowBytes.toLong(), 0.5f, 0f, 0f, 0xff000000.toInt(), 0L, 0, false, 1, 0f, 0, null, floatArrayOf(), 1f))
                DesktopNative.setMoving(handle, false)
                val b = bitmap.readPixels()!!
                return IntArray(w * h) { i -> (0 until 4).fold(0) { acc, c -> acc or ((b[i * 4 + c].toInt() and 255) shl (c * 8)) } }
            }
            var smaller = 0
            val found = (cases.toMap() + placed).mapNotNull { (name, effects) ->
                engine.setScene(scene(effects, true), null)
                val paused = shown(false)
                val moving = shown(true)
                assertTrue("$name: stopping gives the full picture", paused.contentEquals(shown(false)))
                if (!paused.contentEquals(moving)) smaller++
                val (mean, p99) = difference(paused, moving)
                println("$name while moving: mean %.2f, p99 %d".format(mean, p99))
                "$name: mean %.2f, p99 %d".format(mean, p99).takeIf { mean > 1.5 || p99 > 24 }
            }
            assertTrue(found.joinToString("\n"), found.isEmpty())
            assertTrue("effects are worked out at the shown size while moving: $smaller", smaller >= 5)
        }
    }

    private fun stairStep(effects: String, side: Int): Double {
        val ramp = BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 256) for (x in 0 until 256) ramp.setRGB(x, y, (x + y) / 2 * 0x010101)
        val uri = File.createTempFile("ramp", ".png").also { ImageIO.write(ramp, "png", it); it.deleteOnExit() }.toURI().toString().replaceFirst("file:/", "file:///")
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val handle = DesktopEngine::class.java.getDeclaredField("handle").apply { isAccessible = true }.getLong(engine)
            engine.setScene(Scene.parse("""<scene width="$side" height="$side" fps="30" totalTime="1000" bgcolor="#ff000000"><shape id="1" startTime="0" endTime="1000" fillType="media" mediaFillMode="stretch" s=".rect" fillImage="$uri"><transform><location value="${side / 2},${side / 2},0"/></transform><property name="size" type="vec2" value="$side,$side"/>$effects</shape></scene>"""), null)
            val row = engine.render(500, 1024, 1024)
            val edgeX = (0 until 1024).first { (row.getRGB(it, 512) and 255) > 127 } * side / 1024f
            val w = 400
            val h = 40
            val zoom = 9f
            val bitmap = org.jetbrains.skia.Bitmap().apply { allocPixels(org.jetbrains.skia.ImageInfo(w, h, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.PREMUL, org.jetbrains.skia.ColorSpace.sRGB)) }
            val px = bitmap.peekPixels()!!
            assertTrue(DesktopNative.renderPreview(handle, 500.0, w, h, px.addr, px.rowBytes.toLong(), zoom, w / 2f - edgeX * zoom, h / 2f - side / 2f * zoom, 0xff000000.toInt(), 0L, 0, false, 1, 0f, 0, null, floatArrayOf(), 1f))
            val bytes = bitmap.readPixels()!!
            val at = (0 until h).map { y -> (0 until w).firstOrNull { x -> (bytes[(y * w + x) * 4 + 1].toInt() and 255) > 127 } ?: -1 }
            val runs = mutableListOf(1)
            for (i in 1 until h) if (at[i] == at[i - 1]) runs[runs.size - 1]++ else runs.add(1)
            return runs.drop(1).dropLast(1).maxOrNull()?.toDouble() ?: h.toDouble()
        }
    }

    @Test fun atNineTimesZoomTheEffectIsDrawnAtFullSizeWhenOnlyTheVisiblePartIsNeededAndCappedOtherwise() {
        val threshold = effect("absent.threshold", "level" to 0.4)
        val whole = effect("absent.reorient360") + threshold
        val visible = stairStep(threshold, 2048)
        val side = if (DesktopNative.gpuState() == 1) 1024 else 512
        val small = stairStep(whole, side / 4)
        val capped = stairStep(whole, side)
        val huge = stairStep(whole, 2048)
        println("staircase steps at 9x: visible part only $visible, whole ${side / 4} layer $small, whole $side layer $capped, whole 2048 layer $huge")
        assertTrue("only the visible part is needed, so it is drawn at 9x: steps of $visible rows", visible <= 2)
        assertTrue("a ${side / 4} px layer is drawn at about 8x: steps of $small rows", small <= 3 && small < capped)
        assertTrue("a $side px layer that needs all of itself is capped at about 2x: steps of $capped rows", capped in 3.0..6.0)
        assertTrue("a 2048 px layer that needs all of itself is not drawn larger: steps of $huge rows", huge >= 6)
    }
}
