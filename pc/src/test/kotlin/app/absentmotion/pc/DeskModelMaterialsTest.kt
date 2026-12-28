package app.absentmotion.pc

import android.content.Desk
import app.absentmotion.engine.EngineThread
import app.absentmotion.engine.NativeEngine
import app.absentmotion.media.Mesh
import app.absentmotion.media.ModelSurface
import app.absentmotion.media.parseModel
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopNative
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

class DeskModelMaterialsTest {
    private val out = File("build/model-materials").canonicalFile

    private fun data(type: String, bytes: ByteArray) = "data:$type;base64," + Base64.getEncoder().encodeToString(bytes)

    private fun picture(paint: (Int, Int) -> Int): String {
        val image = BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until 128) for (x in 0 until 128) image.setRGB(x, y, paint(x, y))
        return data("image/png", ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray())
    }

    private fun gltf(): String {
        val bytes = ByteBuffer.allocate(1 shl 20).order(ByteOrder.LITTLE_ENDIAN)
        val views = ArrayList<String>(); val accessors = ArrayList<String>()
        fun floats(values: List<Float>, type: String, size: Int): Int {
            views += """{"buffer":0,"byteOffset":${bytes.position()},"byteLength":${values.size * 4}}"""
            values.forEach { bytes.putFloat(it) }
            accessors += """{"bufferView":${views.size - 1},"componentType":5126,"count":${values.size / size},"type":"$type"}"""
            return accessors.size - 1
        }
        fun indices(values: List<Int>): Int {
            views += """{"buffer":0,"byteOffset":${bytes.position()},"byteLength":${values.size * 2}}"""
            values.forEach { bytes.putShort(it.toShort()) }
            while (bytes.position() % 4 != 0) bytes.put(0)
            accessors += """{"bufferView":${views.size - 1},"componentType":5123,"count":${values.size},"type":"SCALAR"}"""
            return accessors.size - 1
        }
        val rows = 24; val columns = 48
        val ball = (0..rows).flatMap { r -> (0..columns).flatMap { c ->
            val a = PI * r / rows; val b = 2 * PI * c / columns
            listOf((sin(a) * sin(b)).toFloat(), cos(a).toFloat(), (sin(a) * cos(b)).toFloat())
        } }
        val ballUv = (0..rows).flatMap { r -> (0..columns).flatMap { c -> listOf(2f * c / columns, r.toFloat() / rows) } }
        val ballFaces = (0 until rows).flatMap { r -> (0 until columns).flatMap { c ->
            val i = r * (columns + 1) + c
            listOf(i, i + columns + 1, i + 1, i + 1, i + columns + 1, i + columns + 2)
        } }
        val sphere = """"attributes":{"POSITION":${floats(ball, "VEC3", 3)},"NORMAL":${accessors.size - 1},"TEXCOORD_0":${floats(ballUv, "VEC2", 2)}},"indices":${indices(ballFaces)}"""
        val panel = """"attributes":{"POSITION":${floats(listOf(-1f, -1f, 0f, 1f, -1f, 0f, 1f, 1f, 0f, -1f, 1f, 0f), "VEC3", 3)},"NORMAL":${floats(List(12) { if (it % 3 == 2) 1f else 0f }, "VEC3", 3)},"TEXCOORD_0":${
            floats(listOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f), "VEC2", 2)}},"indices":${indices(listOf(0, 1, 2, 0, 2, 3))}"""
        val materials = ArrayList<String>(); val nodes = ArrayList<String>(); val meshes = ArrayList<String>()
        fun add(shape: String, material: String, x: Float, y: Float, z: Float = 0f, scale: Float = 0.9f) {
            materials += material
            meshes += """{"primitives":[{$shape,"material":${materials.size - 1}}]}"""
            nodes += """{"mesh":${meshes.size - 1},"translation":[$x,$y,$z],"scale":[$scale,$scale,$scale]}"""
        }
        for (k in 0..4) {
            add(sphere, """{"pbrMetallicRoughness":{"baseColorFactor":[0.95,0.7,0.3,1],"metallicFactor":1,"roughnessFactor":${k / 4f}}}""", k * 2f - 4f, 3f)
            add(sphere, """{"pbrMetallicRoughness":{"baseColorFactor":[0.6,0.05,0.05,1],"metallicFactor":0,"roughnessFactor":${k / 4f}}}""", k * 2f - 4f, 1f)
        }
        add(panel, """{"pbrMetallicRoughness":{"baseColorFactor":[0.6,0.6,0.6,1],"metallicFactor":0,"roughnessFactor":0.5},"normalTexture":{"index":0}}""", -4f, -1f)
        add(sphere, """{"pbrMetallicRoughness":{"baseColorTexture":{"index":1},"metallicRoughnessTexture":{"index":2}}}""", -2f, -1f)
        add(panel, """{"pbrMetallicRoughness":{"baseColorFactor":[0,0,0,1],"roughnessFactor":1,"metallicFactor":0},"emissiveFactor":[1,1,1],"emissiveTexture":{"index":1}}""", 0f, -1f)
        add(panel, """{"pbrMetallicRoughness":{"baseColorTexture":{"index":1},"roughnessFactor":1,"metallicFactor":0}}""", 2f, -1f, -1f)
        add(sphere, """{"alphaMode":"BLEND","pbrMetallicRoughness":{"baseColorFactor":[1,1,1,0.1],"roughnessFactor":0,"metallicFactor":0}}""", 2f, -1f, 0f, 0.7f)
        add(panel, """{"extensions":{"KHR_materials_unlit":{}},"pbrMetallicRoughness":{"baseColorTexture":{"index":1}}}""", 4f, -1f)
        val bumps = picture { x, y ->
            val dx = (x % 32 - 15.5) / 14; val dy = (y % 32 - 15.5) / 14; val r = hypot(dx, dy)
            val nx = if (r < 1) dx * 0.8 else 0.0; val ny = if (r < 1) -dy * 0.8 else 0.0
            Color(((nx * 0.5 + 0.5) * 255).toInt(), ((ny * 0.5 + 0.5) * 255).toInt(), ((sqrt(1 - nx * nx - ny * ny) * 0.5 + 0.5) * 255).toInt()).rgb
        }
        val checks = picture { x, y -> if ((x / 16 + y / 16) % 2 == 0) Color(30, 90, 220).rgb else Color(240, 240, 240).rgb }
        val shine = picture { x, y -> if ((x / 16 + y / 16) % 2 == 0) Color(255, 20, 255).rgb else Color(255, 200, 0).rgb }
        val body = bytes.array().copyOf(bytes.position())
        return """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[${nodes.indices.joinToString(",")}]}],"nodes":[${nodes.joinToString(",")}],"meshes":[${meshes.joinToString(",")}],
            "materials":[${materials.joinToString(",")}],"textures":[{"source":0},{"source":1},{"source":2}],"images":[{"uri":"$bumps"},{"uri":"$checks"},{"uri":"$shine"}],
            "buffers":[{"byteLength":${body.size},"uri":"${data("application/octet-stream", body)}"}],"bufferViews":[${views.joinToString(",")}],"accessors":[${accessors.joinToString(",")}]}"""
    }

    private fun scene(src: String, attributes: String, extra: String = "", before: String = "", turn: Int = 0, size: Int = 520) = Scene.parse("""<scene title="m" width="1000" height="720" fps="30" totalTime="999" bgcolor="#ff303438">$before
<model id="1" startTime="0" endTime="999" src="$src" pose="skin" $attributes><transform><location value="500,360,0"/><tilt value="-15,$turn"/></transform>
<property name="size" type="float" value="$size"/><property name="lightAngle" type="float" value="135"/><property name="ambient" type="float" value="0.35"/><property name="intensity" type="float" value="1"/>$extra</model></scene>""")

    @Test fun aPlainModelLooksAsItDidBeforeRealMaterials() {
        val points = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN).apply { for (v in listOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)) putFloat(v) }.array()
        fun file(material: String) = """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":0},"material":0}]}],"materials":[$material],
            "textures":[{"extensions":{"EXT_texture_webp":{"source":0}}}],"images":[{"uri":"${picture { _, _ -> -1 }}"}],
            "buffers":[{"byteLength":36,"uri":"${data("application/octet-stream", points)}"}],"bufferViews":[{"buffer":0,"byteLength":36}],"accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}]}""".toByteArray()
        val gloss = file("""{"extensions":{"KHR_materials_pbrSpecularGlossiness":{"diffuseFactor":[0,0,1,1]}}}""")
        assertEquals(setOf(-1), parseModel("a.gltf", gloss, { null }).colors.toSet())
        assertEquals(setOf(0xff0000ff.toInt()), parseModel("a.gltf", gloss, { null }, real = true).colors.toSet())
        val webp = file("""{"pbrMetallicRoughness":{"baseColorTexture":{"index":0}}}""")
        assertEquals(listOf(0, 1), listOf(false, true).map { parseModel("a.gltf", webp, { null }, real = it).textures.size })
    }

    @Test fun realMaterialsShineBumpGlowAndLetLightThrough(): Unit = runBlocking {
        out.mkdirs()
        System.setProperty("am.data", out.resolve("data").path)
        val file = File(out, "m/balls.gltf").apply { parentFile.mkdirs(); writeText(gltf()) }
        val src = file.toURI().toString().replaceFirst("file:/", "file:///")
        val plain = parseModel("balls.gltf", file.readBytes(), { null })
        assertEquals(0, plain.surfaces.size)
        val real = parseModel("balls.gltf", file.readBytes(), { null }, real = true)
        assertEquals(16 * 14, real.surfaces.size)
        assertEquals(listOf(1f, 0.25f), real.surfaces.slice(2 * 14 until 2 * 14 + 2))
        val engine = EngineThread(0xff000000.toInt(), Desk.context)
        try {
            engine.effects.first { it.definitions.isNotEmpty() }
            suspend fun shot(name: String, s: Scene): BufferedImage {
                engine.setScene(s)
                engine.awaitMedia()
                val at = System.nanoTime()
                val pixels = checkNotNull(engine.exportSession(s.toXml()) { still(0, 1000, 720) })
                out.resolve("times.txt").appendText("$name ${(System.nanoTime() - at) / 1000000} ms\n")
                val image = BufferedImage(1000, 720, BufferedImage.TYPE_INT_RGB)
                for (y in 0 until 720) for (x in 0 until 1000) { val k = (y * 1000 + x) * 4; image.setRGB(x, y, Color(pixels[k].toInt() and 255, pixels[k + 1].toInt() and 255, pixels[k + 2].toInt() and 255).rgb) }
                ImageIO.write(image, "png", out.resolve("$name.png"))
                return image
            }
            val old = shot("old", scene(src, ""))
            val new = shot("real", scene(src, """look="real""""))
            shot("lamp", scene(src, """look="real"""", before = """<light id="5" type="point" startTime="0" endTime="999"><transform><location value="300,200,-300"/></transform><property name="color" type="color" value="#ffffd0a0"/><property name="intensity" type="float" value="1.5"/></light>"""))
            assertTrue(old.getRGB(5, 5) == new.getRGB(5, 5))
            fun crossed(look: String, size: Int = 300) = Scene.parse(scene(src, look, turn = 20, size = size).toXml().replaceFirst("<scene ", "<scene depthOrder=\"true\" depthSort=\"piece\" ").replace("</scene>",
                """<shape id="7" startTime="0" endTime="999" fillType="color" s=".rect"><transform><location value="500,360,0"/><tilt value="0,35"/></transform><property name="size" type="vec2" value="200,110"/><fillColor value="#ff20c040"/></shape></scene>"""))
            shot("crossed-old", crossed(""))
            val cut = shot("crossed-real", crossed("""look="real""""))
            val green = (0 until 1000 step 4).count { x -> val c = Color(cut.getRGB(x, 360)); c.green > 150 && c.red < 80 }
            assertTrue("$green", green in 5..120)
            val dim = shot("half", scene(src, """look="real"""").let { Scene.parse(it.toXml().replace("</transform>", "<opacity value=\"0.5\"/></transform>")) })
            assertTrue(Color(dim.getRGB(500, 360)).red < Color(new.getRGB(500, 360)).red - 20)
            System.getenv("AM_MODELS")?.split(";")?.forEach { path ->
                val model = File(path); val uri = model.toURI().toString().replaceFirst("file:/", "file:///")
                for ((tag, look) in listOf("old" to "", "real" to """look="real"""")) for (turn in listOf(30, 200))
                    shot("${model.name.substringBeforeLast('.').replace(' ', '_')}-$tag-$turn", scene(uri, look, turn = turn, size = 330))
            }
        } finally { engine.close() }
    }

    @Test fun aPhotoLightsModelsAndALightThrowsTheirShadow(): Unit = runBlocking {
        out.mkdirs()
        System.setProperty("am.data", out.resolve("data").path)
        fun uri(file: File) = file.toURI().toString().replaceFirst("file:/", "file:///")
        val src = uri(File(out, "m/lit.gltf").apply { parentFile.mkdirs(); writeText(gltf()) })
        val room = File(out, "m/room.png")
        ImageIO.write(BufferedImage(512, 256, BufferedImage.TYPE_INT_RGB).also { for (y in 0 until 256) for (x in 0 until 512) it.setRGB(x, y, (if (x < 256) Color(250, 120, 40) else Color(40, 90, 250)).rgb) }, "png", room)
        fun photo(turn: Int) = """<light id="5" type="photo" fillType="media" fillImage="${uri(room)}" startTime="0" endTime="999"><property name="photoTurn" type="float" value="$turn"/></light>"""
        val engine = EngineThread(0xff000000.toInt(), Desk.context)
        try {
            engine.effects.first { it.definitions.isNotEmpty() }
            suspend fun shot(name: String, s: Scene): BufferedImage {
                engine.setScene(s)
                engine.awaitMedia()
                val pixels = checkNotNull(engine.exportSession(s.toXml()) { still(0, 1000, 720) })
                val image = BufferedImage(1000, 720, BufferedImage.TYPE_INT_RGB)
                for (y in 0 until 720) for (x in 0 until 1000) { val k = (y * 1000 + x) * 4; image.setRGB(x, y, Color(pixels[k].toInt() and 255, pixels[k + 1].toInt() and 255, pixels[k + 2].toInt() and 255).rgb) }
                ImageIO.write(image, "png", out.resolve("$name.png"))
                return image
            }
            fun BufferedImage.warmth(): Int { var sum = 0L; for (y in 200 until 520 step 4) for (x in 200 until 800 step 4) { val c = Color(getRGB(x, y)); sum += c.red - c.blue }; return (sum / 12000).toInt() }
            for (look in listOf("", """look="real"""")) {
                val warm = shot("photo-warm-${look.length}", scene(src, look, before = photo(-90))).warmth()
                val cold = shot("photo-cold-${look.length}", scene(src, look, before = photo(90))).warmth()
                assertTrue("$look $warm $cold", warm > cold + 15)
            }
            fun wall(shadows: String) = """<light id="5" type="directional" $shadows startTime="0" endTime="999"><transform><location value="500,360,-800"/><tilt value="35,-35"/></transform></light>
<shape id="8" startTime="0" endTime="999" fillType="color" s=".rect" threeD="true"><transform><location value="500,360,260"/></transform><fillColor value="#ffd8d2c4"/><property name="size" type="vec2" value="900,700"/></shape>"""
            fun dark(image: BufferedImage) = (0 until 720 step 4).sumOf { y -> (0 until 1000 step 4).count { x -> Color(image.getRGB(x, y)).let { it.red < 150 && it.red - it.blue in 2..20 && it.red >= it.green } } }
            val off = shot("shadow-off", scene(src, """look="real"""", before = wall("")))
            val on = shot("shadow-on", scene(src, """look="real"""", before = wall("shadows=\"true\"")))
            assertTrue("${dark(off)} ${dark(on)}", dark(on) > dark(off) + 1500)
        } finally { engine.close() }
    }

    @Test fun whatLiesBehindGlassKeepsItsOwnLightAndAHiddenPartLeavesNothing() {
        val roof = floatArrayOf(-0.5f, -0.5f, 0f, 0f, -0.5f, 0f, 0f, 0.5f, 0f, -0.5f, 0.5f, 0f, 0f, -0.5f, 0f, 0.5f, -0.5f, 0f, 0.5f, 0.5f, 0f, 0f, 0.5f, 0f, -0.8f, -0.8f, -0.4f, 0.8f, -0.8f, -0.4f, 0.8f, 0.8f, -0.4f, -0.8f, 0.8f, -0.4f)
        val normals = FloatArray(36) { val side = it / 12; if (it % 3 == 0) floatArrayOf(-0.8f, 0.8f, 0f)[side] else if (it % 3 == 2) floatArrayOf(-0.6f, -0.6f, -1f)[side] else 0f }
        val mesh = Mesh(roof, normals, FloatArray(24), IntArray(12) { if (it < 8) 0xffc06040.toInt() else 0x40ffffff }, intArrayOf(0, 2, 1, 0, 3, 2, 4, 6, 5, 4, 7, 6, 8, 10, 9, 8, 11, 10), IntArray(6) { -1 }, emptyList(), true,
            intArrayOf(0, 0, 0, 0, 1, 1), surfaces = ModelSurface().floats() + ModelSurface(see = ModelSurface.CLEAR).floats())
        for (processor in listOf(false, true)) NativeEngine(processor = processor).use { engine ->
            engine.setModel("real:roof", mesh)
            fun shot(tint: String): (Int, Int) -> Int {
                engine.setScene("""<scene width="400" height="300" fps="30" totalTime="999" bgcolor="#ff203040"><model id="1" startTime="0" endTime="999" src="roof" look="real"><transform><location value="200,150,0"/></transform>
<property name="size" type="float" value="100"/>$tint</model></scene>""")
                val px = engine.still(0.0, 400, 300)!!
                return { x, y -> px[(y * 400 + x) * 4].toInt() and 255 }
            }
            val glass = shot("")
            assertTrue("${glass(175, 150)} ${glass(225, 150)}", glass(175, 150) > glass(225, 150) + 15)
            assertTrue("${glass(130, 150)}", glass(130, 150) > 0x20 + 15)
            val hidden = shot("""<material index="1" tint="#00ffffff"/>""")
            assertEquals(0x20, hidden(130, 150))
            engine.setModel("real:roof", null)
        }
    }

    @Test fun glassLooksTheSameSortedByLayerAndByPiece() {
        val corners = listOf(-0.4f, 0.4f).flatMap { z -> listOf(-0.8f, -0.8f, z, 0.8f, -0.8f, z, 0.8f, 0.8f, z, -0.8f, 0.8f, z) }.toFloatArray()
        val panes = Mesh(corners, FloatArray(24) { if (it % 3 == 2) -1f else 0f }, FloatArray(16), IntArray(8) { 0x40ffffff }, intArrayOf(0, 2, 1, 0, 3, 2, 4, 6, 5, 4, 7, 6), IntArray(4) { -1 }, emptyList(), true,
            IntArray(4), surfaces = ModelSurface(see = ModelSurface.CLEAR).floats())
        for (processor in listOf(false, true)) NativeEngine(processor = processor).use { engine ->
            engine.setModel("real:panes", panes)
            val (layer, piece) = listOf("layer", "piece").map { sort ->
                engine.setScene("""<scene width="400" height="300" fps="30" totalTime="999" bgcolor="#ff203040" depthOrder="true" depthSort="$sort"><model id="1" startTime="0" endTime="999" src="panes" look="real"><transform><location value="200,150,0"/></transform>
<property name="size" type="float" value="100"/></model></scene>""")
                engine.still(0.0, 400, 300)!![(150 * 400 + 200) * 4].toInt() and 255
            }
            assertTrue("$layer by layer, $piece by piece", layer > 0x20 + 15 && kotlin.math.abs(layer - piece) <= 4)
            engine.setModel("real:panes", null)
        }
    }

    @Test fun realisticModelsStayOnTheGraphicsChipWithAShadowOpacityBlendingGlowAndMotionBlur() {
        val corners = floatArrayOf(-0.8f, -0.8f, 0f, 0f, -0.8f, -0.4f, 0f, 0.8f, -0.4f, -0.8f, 0.8f, 0f, 0.8f, -0.8f, 0f, 0.8f, 0.8f, 0f)
        val normals = FloatArray(18) { if (it % 3 == 2) -0.8f else if (it % 3 == 1) 0f else floatArrayOf(-0.6f, 0f, 0f, -0.6f, 0.6f, 0.6f)[it / 3] }
        val book = Mesh(corners, normals, FloatArray(12), IntArray(6) { 0xffc06040.toInt() }, intArrayOf(0, 2, 1, 0, 3, 2, 1, 5, 4, 1, 2, 5), IntArray(4) { -1 }, emptyList(), true, IntArray(4), surfaces = ModelSurface().floats())
        val shadow = """<shadow direction="outside"><color value="#ff000000"/><opacity value="0.8"/><size value="30"/><hardness value="0"/><offset value="60,40"/></shadow>"""
        fun effect(id: String) = """<effect id="absent.$id"/>"""
        val styles = listOf(Triple("shadow", "", shadow), Triple("opacity", "", ""), Triple("Multiply", "blending=\"multiply\"", ""), Triple("Glow", "", effect("glow")), Triple("Motion Blur", "", effect("motionblur")))
        fun draw(processor: Boolean) = NativeEngine(processor = processor).use { engine ->
            assumeTrue(processor || DesktopNative.gpuState() == 1)
            engine.loadEffect("""<effect id="absent.glow"/>""")
            engine.setModel("real:book", book)
            styles.associate { (name, attribute, style) ->
                engine.setScene("""<scene width="1920" height="1080" fps="30" totalTime="1000" bgcolor="#ff507890"><model id="1" startTime="0" endTime="1000" src="book" look="real" $attribute><transform><location><kf t="0" v="700,540,0"/><kf t="1" v="1200,540,0"/></location>
<opacity value="${if (name == "opacity") 0.5f else 1f}"/></transform><property name="size" type="float" value="500"/>$style</model></scene>""")
                engine.still(100.0, 1920, 1080)
                var best = Long.MAX_VALUE
                val pictures = listOf(300.0, 500.0, 700.0).map { at -> val from = System.nanoTime(); engine.still(at, 1920, 1080)!!.also { best = minOf(best, System.nanoTime() - from) } }
                name to (best / 1e6 to pictures[1])
            }.also { engine.setModel("real:book", null) }
        }
        val chip = draw(false)
        val processor = draw(true)
        for ((name) in styles) {
            val (fast, seen) = chip.getValue(name)
            val (slow, same) = processor.getValue(name)
            val apart = seen.indices.sumOf { kotlin.math.abs((seen[it].toInt() and 255) - (same[it].toInt() and 255)).toLong() }.toDouble() / seen.size
            assertTrue("$name: $apart apart", apart < 1)
            assertTrue("$name: $fast ms on the graphics chip, $slow ms on the processor", fast * 2.5 < slow)
        }
    }
}
