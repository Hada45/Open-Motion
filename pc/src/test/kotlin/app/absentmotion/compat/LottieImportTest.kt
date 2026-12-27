package app.absentmotion.compat

import app.absentmotion.library.ImportFailed
import app.absentmotion.library.Importer
import app.absentmotion.library.ProjectStore
import app.absentmotion.model.Scene
import app.absentmotion.model.contours
import app.absentmotion.model.isShapeAnimated
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LottieImportTest {
    @get:Rule val temp = TemporaryFolder()

    private fun ks(p: String = """{"a":0,"k":[200,150,0]}""", r: String = """{"a":0,"k":0}""", o: String = """{"a":0,"k":100}""", s: String = """{"a":0,"k":[100,100,100]}""", a: String = """{"a":0,"k":[0,0,0]}""") =
        """{"o":$o,"r":$r,"p":$p,"a":$a,"s":$s}"""

    private val rotate = """{"a":1,"k":[{"i":{"x":[0.667],"y":[1]},"o":{"x":[0.333],"y":[0]},"t":0,"s":[0]},{"t":60,"s":[360]}]}"""
    private val oldMove = """{"a":1,"k":[{"i":{"x":0.667,"y":1},"o":{"x":0.333,"y":0},"n":"0p667_1_0p333_0","t":0,"s":[0,0,0],"e":[100,0,0]},{"t":30,"s":[100,0,0],"e":[100,50,0],"h":1},{"t":45,"s":[100,50,0]}]}"""
    private val blob = """{"a":1,"k":[{"i":{"x":0.5,"y":1},"o":{"x":0.5,"y":0},"t":0,"s":[{"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"v":[[-20,20],[0,-20],[20,20]],"c":true}]},{"t":30,"s":[{"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"v":[[-40,40],[0,-40],[40,40]],"c":true}]}]}"""

    private fun shapeLayer(ind: Int, name: String, transform: String, items: String) =
        """{"ddd":0,"ind":$ind,"ty":4,"nm":"$name","sr":1,"ks":$transform,"ao":0,"shapes":[$items],"ip":0,"op":60,"st":0,"bm":0}"""

    private fun group(items: String) = """{"ty":"gr","it":[$items,{"ty":"tr","p":{"a":0,"k":[0,0]},"a":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}],"nm":"G"}"""

    private val fill = """{"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100},"r":1,"nm":"Fill"}"""

    private val lottie = """{"v":"5.7.1","fr":30,"ip":0,"op":60,"w":400,"h":300,"nm":"Comp","ddd":0,
"assets":[
 {"id":"comp_0","layers":[${shapeLayer(1, "Inner", ks(), group("""{"ty":"el","d":1,"s":{"a":0,"k":[50,50]},"p":{"a":0,"k":[0,0]}},$fill"""))}]},
 {"id":"image_0","w":10,"h":10,"u":"images/","p":"img_0.png","e":0}],
"layers":[
 ${shapeLayer(1, "Shape Layer 1", ks(r = rotate), group("""{"ty":"rc","d":1,"s":{"a":0,"k":[100,60]},"p":{"a":0,"k":[0,0]},"r":{"a":0,"k":10}},$fill,{"ty":"tm","s":{"a":0,"k":0},"e":{"a":0,"k":50},"o":{"a":0,"k":0},"m":1}"""))},
 {"ddd":0,"ind":2,"ty":0,"nm":"Pre","refId":"comp_0","sr":2,"ks":${ks()},"ef":[{"ty":5}],"w":100,"h":100,"ip":10,"op":50,"st":10,"bm":0},
 {"ddd":0,"ind":3,"ty":1,"nm":"Solid","sc":"#00ff00","sw":400,"sh":300,"ks":${ks(p = oldMove)},"ip":0,"op":60,"st":0,"bm":0},
 {"ddd":0,"ind":4,"ty":3,"nm":"Null","ks":${ks()},"ip":0,"op":60,"st":0},
 {"ddd":0,"ind":5,"ty":2,"nm":"Pic","refId":"image_0","parent":4,"ks":${ks()},"ip":0,"op":60,"st":0},
 ${shapeLayer(6, "Blob", ks(), """{"ty":"gr","it":[{"ty":"sh","ks":$blob},$fill,{"ty":"tr","p":{"a":0,"k":[0,0]},"a":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}]}""")},
 {"ddd":0,"ind":7,"ty":6,"nm":"Sound","ks":${ks()},"ip":0,"op":60,"st":0}
],
"markers":[{"tm":15,"cm":"m1","dr":0}]}"""

    @Test fun bodymovinLayersTransformsKeyframesPrecompsAndSkips() {
        val res = readLottieBytes(lottie.toByteArray(), "Comp", temp.newFolder())
        val scene = Scene(res.root)
        assertEquals(400, scene.width)
        assertEquals(300, scene.height)
        assertEquals(30, scene.fps)
        assertEquals(1999, scene.totalTime)
        assertEquals(listOf("Blob", "Pic", "Null", "Solid", "Pre", "Shape Layer 1"), scene.layers.map { it.label })
        assertEquals(listOf(500), scene.bookmarks)
        val shape = scene.layers.last()
        assertEquals("embedScene", shape.kind)
        val tr = shape.node.child("transform")!!
        assertEquals("-200.00000,-150.00000,0.00000", tr.child("pivot")!!["value"])
        assertEquals("200.00000,150.00000,0.00000", tr.child("location")!!["value"])
        val rot = tr.child("rotation")!!.children
        assertEquals(listOf("0.000000", "1.000000"), rot.map { it["t"] })
        assertEquals("cubicBezier 0.3330 0.0000 0.6670 1.0000", rot[1]["e"])
        assertEquals("0.00000", rot[0]["v"])
        assertEquals("360.00000", rot[1]["v"])
        val inner = shape.nested!!.layers.single()
        assertEquals("#ffff0000", inner.node.child("fillColor")!!["value"])
        assertEquals(8, inner.contours!!.single().knots.size)
        val pre = scene.layers[4]
        assertEquals("0.500000", pre.node["speed"])
        assertEquals(333, pre.startTime)
        assertEquals(1665, pre.endTime)
        assertEquals(100, pre.nested!!.width)
        assertEquals(4, pre.nested!!.layers.single().nested!!.layers.single().contours!!.single().knots.size)
        val solid = scene.layers[3]
        assertEquals("#ff00ff00", solid.node.child("fillColor")!!["value"])
        val moves = solid.node.child("transform")!!.child("location")!!.children
        assertEquals(3, moves.size)
        assertEquals("step 1 0", moves[2]["e"])
        assertEquals("100.00000,0.00000,0.00000", moves[1]["v"])
        assertEquals("100.00000,50.00000,0.00000", moves[2]["v"])
        val pic = scene.layers[1]
        assertEquals(scene.layers[2].id.toString(), pic.node["parent"])
        assertEquals("-5.00000,-5.00000,0.00000", pic.node.child("transform")!!.child("pivot")!!["value"])
        assertTrue(pic.node["fillImage"]!!.endsWith("images/img_0.png"))
        assertTrue(scene.media.any { it.filename == "img_0.png" })
        val blobInner = scene.layers[0].nested!!.layers.single()
        assertTrue(blobInner.isShapeAnimated)
        assertEquals(1, res.counts[LottiePart.Precomps])
        assertEquals(1, res.counts[LottiePart.Effects])
        assertEquals(1, res.counts[LottiePart.ShapeFeatures])
        assertEquals(1, res.counts[LottiePart.Unsupported])
        assertNull(res.counts[LottiePart.Expressions])
    }

    @Test fun gradientsThatFadeOutStayTransparentAndEndlessPrecompsStop() {
        val rect = """{"ty":"rc","p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[80,60]},"r":{"a":0,"k":0}}"""
        val fade = """{"ty":"gf","o":{"a":0,"k":100},"t":1,"s":{"a":0,"k":[-40,0]},"e":{"a":0,"k":[40,0]},"g":{"p":2,"k":{"a":0,"k":[0,1,0,0,1,0,0,1,0,1,1,0]}}}"""
        fun read(json: String) = readLottieBytes(json.toByteArray(), "x", kotlin.io.path.createTempDirectory("lottie").toFile())
        val faded = read("""{"v":"5.7.0","fr":25,"ip":0,"op":50,"w":400,"h":300,"layers":[${shapeLayer(1, "Fade", ks(), group("$rect,$fade"))}]}""")
        val gradient = generateSequence(listOf(faded.root)) { level -> level.flatMap { it.children }.takeIf { it.isNotEmpty() } }.flatten().first { it.name == "gradient" }
        assertEquals("#ffff0000", gradient["startColor"])
        assertEquals("#000000ff", gradient["endColor"])
        val nothing = List(20_000) { """{"ty":4,"ip":0,"op":0}""" }.joinToString(",")
        val uses = List(5_000) { """{"ty":0,"refId":"a","ip":0,"op":50,"w":10,"h":10}""" }.joinToString(",")
        val began = System.nanoTime()
        read("""{"v":"5.7.0","fr":25,"ip":0,"op":50,"w":400,"h":300,"assets":[{"id":"a","layers":[$nothing]}],"layers":[$uses,${shapeLayer(1, "Fade", ks(), group("$rect,$fade"))}]}""")
        assertTrue((System.nanoTime() - began) / 1e9 < 20)
    }

    @Test fun homeImportAndDotLottieArchive() {
        val store = ProjectStore(temp.newFolder("store"))
        val report = Importer(store).import({}, "anim.json") { lottie.byteInputStream() }.single()
        assertEquals("anim", report.title)
        assertTrue(report.sections.isNotEmpty())
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("manifest.json")); z.write("""{"version":"1","animations":[{"id":"a"}]}""".toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("animations/a.json")); z.write(lottie.toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("images/img_0.png")); z.write(byteArrayOf(1, 2, 3)); z.closeEntry()
            }
        }.toByteArray()
        val packed = Importer(store).import({}, "pack.lottie") { zip.inputStream() }.single()
        val loaded = store.load(packed.id)!!
        val uri = loaded.layers[1].node["fillImage"]!!
        assertTrue(java.io.File(java.net.URI(uri)).isFile)
        assertNotNull(loaded.media.single { it.filename == "img_0.png" })
    }

    @Test fun brokenFilesFailWithAMessage() {
        fun fails(name: String, text: String) = try {
            Importer(ProjectStore(temp.newFolder())).import({}, name) { text.byteInputStream() }
            false
        } catch (_: ImportFailed) {
            true
        }
        assertTrue(fails("a.json", lottie.take(lottie.length / 2)))
        assertTrue(fails("a.json", """{"v":"5","fr":30,"ip":0,"op":60,"w":10,"h":10}"""))
        assertTrue(fails("a.json", """{"v":"5","fr":30,"ip":0,"op":60,"w":0,"h":10,"layers":[]}"""))
        assertTrue(fails("a.json", """{"v":"5","fr":30,"ip":0,"op":60,"w":99999,"h":10,"layers":[{"ty":3,"ip":0,"op":10}]}"""))
        assertTrue(fails("a.json", """{"v":"5","fr":30,"ip":0,"op":60,"w":10,"h":10,"layers":[""" + "[".repeat(300000)))
        assertTrue(fails("a.lottie", "PK\u0003\u0004 broken"))
        assertTrue(fails("a.lottie", "{}"))
    }
}
