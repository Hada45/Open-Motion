package app.absentmotion.editor

import app.absentmotion.ai.SPLIT_PART_TINTS
import app.absentmotion.ai.SplitCandidate
import app.absentmotion.ai.SplitEditSession
import app.absentmotion.ai.SplitLayers
import app.absentmotion.ai.SplitPreview
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitPartsTest {
    private fun media(name: String) = MediaDeclaration(XmlNode("media", linkedMapOf("uri" to "file:///parts/$name.png", "filename" to "$name.png", "type" to "image/png", "width" to "400", "height" to "300")))

    private val scene = Scene.parse(
        """<scene width="1920" height="1080" fps="30" totalTime="10000">""" +
            """<shape id="1" label="Photo" startTime="1000" endTime="6000" fillType="media" fillImage="file:///photo.jpg" mediaFillMode="fill" s=".rect">""" +
            """<transform><location value="500,400,0"/><rotation value="90"/><scale value="1.5,1.5"/></transform><property name="size" type="vec2" value="200,150"/>""" +
            """<ai type="background" original="file:///photo.jpg" result="file:///cut.png"/></shape>""" +
            """<text id="2" label="Title" startTime="0" endTime="10000"><content>Hi</content></text></scene>""",
    )

    @Test fun partsOfAPictureLayerLandAsOneGroupRightAboveItInTheSamePlace() {
        val out = scene.withSplitParts(scene.layer(1), listOf("Background" to media("p0"), "Part 1" to media("p1"), "Part 2" to media("p2")), 99L, "Photo parts", 30, 5, 1000)
        assertEquals(listOf(1L, 99L, 2L), out.layers.map { it.id })
        val group = out.layer(99L)!!
        assertEquals("Photo parts", group.label)
        assertEquals(1000, group.startTime)
        assertEquals(6000, group.endTime)
        val inside = group.nested!!.layers
        assertEquals(listOf("Background", "Part 1", "Part 2"), inside.map { it.label })
        assertEquals(listOf("file:///parts/p0.png", "file:///parts/p1.png", "file:///parts/p2.png"), inside.map { it.mediaFill?.uri })
        for (part in inside) {
            assertEquals("200,150", part.node.child("property")?.get("value"))
            assertEquals("500,400,0", part.node.child("transform")?.child("location")?.get("value"))
            assertEquals("90", part.node.child("transform")?.child("rotation")?.get("value"))
            assertFalse(part.node.children.any { it.name == "ai" })
            assertTrue(part.id != 1L)
        }
        assertEquals(3, inside.map { it.id }.toSet().size)
        assertNotNull(out.media("file:///parts/p1.png"))
        assertEquals("file:///photo.jpg", out.layer(1)!!.mediaFill?.uri)
    }

    @Test fun partsOfAPickedFileBecomePictureLayersInAGroupOnTop() {
        val out = scene.withSplitParts(null, listOf("Background" to media("p0"), "Part 1" to media("p1")), 77L, "Picture parts", 0, 5, 0)
        assertEquals(listOf(1L, 2L, 77L), out.layers.map { it.id })
        val inside = out.layer(77L)!!.nested!!.layers
        assertEquals(listOf("Background", "Part 1"), inside.map { it.label })
        assertTrue(inside.all { it.mediaFill != null && !it.mediaFill!!.video })
        assertEquals(scene, scene.withSplitParts(null, emptyList(), 5L, "x", 0, 5, 0))
    }

    private fun candidate(score: Float, inside: (Int, Int) -> Boolean): SplitCandidate {
        val logits = FloatArray(SplitLayers.LOW * SplitLayers.LOW) { -5f }
        val mask = BooleanArray(logits.size)
        var area = 0
        for (y in 0 until 100) for (x in 0 until 100) if (inside(x, y)) { logits[y * SplitLayers.LOW + x] = 5f; mask[y * SplitLayers.LOW + x] = true; area++ }
        return SplitCandidate(logits, mask, score, area)
    }

    @Test fun thePlanPrefersPartsOverTheWholeAndLeavesTheRestAsBackground() {
        val left = candidate(0.9f) { x, _ -> x < 50 }
        val corner = candidate(0.95f) { x, y -> x >= 50 && y < 30 }
        val whole = candidate(0.99f) { x, y -> x in 2..97 && y in 2..97 }
        val twin = candidate(0.8f) { x, _ -> x < 49 }
        val crumb = candidate(0.99f) { x, y -> x < 5 && y < 2 }
        val plan = SplitLayers.plan(listOf(left, corner, whole, twin, crumb), 100, 100)
        assertEquals(listOf(corner, left), plan.parts)
        assertTrue(plan.background)
        assertEquals(0, plan.labels[10 * SplitLayers.LOW + 70])
        assertEquals(1, plan.labels[50 * SplitLayers.LOW + 10])
        assertEquals(-1, plan.labels[80 * SplitLayers.LOW + 80])
        val labels = SplitLayers.fullLabels(plan, 400, 400, 400f, 400f)
        assertEquals(0, labels[350 * 400 + 350].toInt())
        assertEquals(1, labels[40 * 400 + 300].toInt())
        assertEquals(2, labels[200 * 400 + 40].toInt())
        val order = SplitLayers.order(plan, labels, 400, 400)
        assertEquals(listOf(2, 1, 0), order.map { it.label })
        assertEquals(listOf(true, false, false), order.map { it.background })
        assertEquals(1f, order.sumOf { it.share.toDouble() }.toFloat(), 0.001f)
    }

    @Test fun withoutABackgroundEveryPixelBelongsToAPart() {
        val left = candidate(0.9f) { x, _ -> x < 50 }
        val right = candidate(0.9f) { x, y -> x >= 50 && !(x == 99 && y < 20) }
        val plan = SplitLayers.plan(listOf(left, right), 100, 100)
        assertFalse(plan.background)
        for (y in 0 until 100) for (x in 0 until 100) assertTrue(plan.labels[y * SplitLayers.LOW + x] >= 0)
        assertEquals(100, SplitLayers.points(1024f, 768f, 0).size)
        assertEquals(144, SplitLayers.points(1024f, 768f, 1).size)
        assertTrue(SplitLayers.points(1024f, 768f, 2).all { (x, y) -> x in 0f..1024f && y in 0f..768f })
    }

    @Test fun outlinesAndSpecksJoinTheNearestPartAndSeeThroughAreasNeverBecomeAPart() {
        val inner = candidate(0.9f) { x, y -> x in 20..49 && y in 20..79 }
        val outer = candidate(0.9f) { x, y -> x in 52..90 && y in 20..79 }
        val plan = SplitLayers.plan(listOf(inner, outer), 100, 100)
        assertTrue(plan.background)
        assertEquals(-1, plan.labels[5 * SplitLayers.LOW + 5])
        for (y in 25..75) for (x in 50..51) assertTrue(plan.labels[y * SplitLayers.LOW + x] >= 0)
        val clear = BooleanArray(SplitLayers.LOW * SplitLayers.LOW) { it % SplitLayers.LOW !in 20..90 || it / SplitLayers.LOW !in 20..79 }
        val empty = candidate(0.99f) { x, _ -> x < 20 }
        val cut = SplitLayers.plan(listOf(inner, outer, empty), 100, 100, clear = clear)
        assertEquals(listOf(inner, outer), cut.parts)
        assertFalse(cut.background)
        val open = IntArray(SplitLayers.LOW * SplitLayers.LOW) { if (it % SplitLayers.LOW in 0..20 && it / SplitLayers.LOW in 40..60) -1 else 0 }
        assertEquals(listOf(10 to 50), SplitLayers.gaps(open, BooleanArray(open.size), 100, 100))
    }

    @Test fun overviewMarksKeptPartsAndGreysDroppedOnesWhileTappingPicksThePart() {
        val w = 12
        val h = 12
        val source = IntArray(w * h) { (0xFF shl 24) or (200 shl 16) or (160 shl 8) or 120 }
        val parts = ByteArray(w * h) { i ->
            val x = i % w
            val y = i / w
            when {
                x < 6 -> 0
                y < 6 -> 1
                else -> 2
            }.toByte()
        }
        val preview = SplitPreview(w, h, source, parts)
        val overview = preview.overviewPixels(keep = setOf(0, 1), strokePx = 1)

        val p0Inside = overview[2 * w + 2]
        val p0Edge = overview[2 * w + 5]
        val p1Inside = overview[2 * w + 9]
        val p2Dropped = overview[9 * w + 9]

        fun rgb(c: Int) = Triple((c ushr 16) and 0xFF, (c ushr 8) and 0xFF, c and 0xFF)
        fun dist(a: Int, b: Int): Int {
            val (r1, g1, b1) = rgb(a)
            val (r2, g2, b2) = rgb(b)
            return kotlin.math.abs(r1 - r2) + kotlin.math.abs(g1 - g2) + kotlin.math.abs(b1 - b2)
        }

        assertTrue(dist(p0Inside, SPLIT_PART_TINTS[0]) < dist(source[0], SPLIT_PART_TINTS[0]))
        assertTrue(dist(p0Edge, SPLIT_PART_TINTS[0]) < dist(p0Inside, SPLIT_PART_TINTS[0]))
        assertTrue(dist(p1Inside, SPLIT_PART_TINTS[1]) < dist(source[0], SPLIT_PART_TINTS[1]))
        assertTrue(p0Inside != p1Inside)

        val (dr, dg, db) = rgb(p2Dropped)
        assertEquals(dr, dg)
        assertEquals(dg, db)
        assertTrue(dr < 120)

        val single = preview.partPixels(1)
        assertEquals(source[2 * w + 9], single[2 * w + 9])
        assertTrue((single[2 * w + 2] ushr 24) in 1..60)
        assertEquals(source[2 * w + 2] and 0x00FFFFFF, single[2 * w + 2] and 0x00FFFFFF)

        assertEquals(0, preview.partAt(0.2f, 0.5f))
        assertEquals(1, preview.partAt(0.8f, 0.2f))
        assertEquals(2, preview.partAt(0.8f, 0.8f))
        assertEquals(null, preview.partAt(-0.1f, 0.5f))

        val turned = preview.turned(90)
        assertEquals(0, turned.partAt(0.5f, 0.2f))
        assertEquals(1, turned.partAt(0.8f, 0.8f))
        assertEquals(2, turned.partAt(0.2f, 0.8f))
    }

    @Test fun partEditSessionTransfersPixelsWithoutOverlapAndSupportsUndoRedoAndFeather() {
        val w = 60
        val h = 60
        val source = IntArray(w * h) { (0xFF shl 24) or (200 shl 16) or (150 shl 8) or 100 }
        val parts = ByteArray(w * h) { i -> (if (i % w < 30) 0 else 1).toByte() }
        val preview = SplitPreview(w, h, source, parts)
        val session = SplitEditSession.forPreview(preview, partIndex = 1, partCount = 2, backgroundPart = 0, rotation = 0)

        assertFalse(session.canUndo)
        assertFalse(session.canRedo)

        session.beginStroke()
        session.paintSegment(0.20f, 0.50f, 0.20f, 0.50f, brushSize = 0.20f, add = true)
        session.finishStroke()

        assertTrue(session.canUndo)
        assertFalse(session.canRedo)
        assertEquals(1, session.owner[30 * w + 12].toInt())
        assertEquals(255, session.alpha[30 * w + 12].toInt() and 0xFF)
        val hasSoftEdge = (0 until w * h).any { i ->
            session.owner[i].toInt() == 1 && (session.alpha[i].toInt() and 0xFF) in 16..245
        }
        assertTrue(hasSoftEdge)

        assertTrue(session.undo())
        assertFalse(session.canUndo)
        assertTrue(session.canRedo)
        assertEquals(0, session.owner[30 * w + 12].toInt())

        assertTrue(session.redo())
        assertEquals(1, session.owner[30 * w + 12].toInt())

        session.beginStroke()
        session.paintSegment(0.80f, 0.50f, 0.80f, 0.50f, brushSize = 0.20f, add = false)
        session.finishStroke()
        assertEquals(0, session.owner[30 * w + 48].toInt())
        assertEquals(255, session.alpha[30 * w + 48].toInt() and 0xFF)

        session.beginStroke()
        session.paintSegment(0.85f, 0.85f, 0.85f, 0.85f, brushSize = 0.15f, add = false)
        session.abortStroke()
        assertEquals(1, session.owner[51 * w + 51].toInt())

        val displayMid = session.displayPixels[30 * w + 12]
        assertTrue(displayMid ushr 24 > 200)
        val displayBg = session.displayPixels[5 * w + 5]
        assertTrue((displayBg ushr 24) in 1..100)
    }

    @Test fun refineLabelsSnapsBoundaryToSharpRgbEdge() {
        val w = 24
        val h = 24
        val argb = IntArray(w * h) { i ->
            val x = i % w
            if (x < 12) (0xFF shl 24) or (20 shl 16) or (40 shl 8) or 220
            else (0xFF shl 24) or (230 shl 16) or (220 shl 8) or 40
        }
        val coarse = ByteArray(w * h) { i ->
            val x = i % w
            if (x < 11) 1 else 0
        }
        val refined = SplitLayers.refineLabels(coarse, argb, w, h)
        assertEquals(1, refined[12 * w + 11].toInt())
        assertEquals(0, refined[12 * w + 12].toInt())
    }
}
