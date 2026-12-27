package app.absentmotion.ai

import app.absentmotion.editor.Sim
import app.absentmotion.media.LumaFrame
import app.absentmotion.media.MotionFrame
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Pt
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.storedMediaUris
import app.absentmotion.model.trimmedTo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class CutoutFixTest {
    private val w = 120
    private val h = 80
    private val grey = IntArray(w * h) { 0xFF808080.toInt() }

    private fun frame(time: Long = 0, base: (Int, Int) -> Int = { x, _ -> if (x >= 60) 255 else 0 }) = FixFrame(time, grey, ByteArray(w * h) { base(it % w, it / w).toByte() })

    private fun FixSession.dab(add: Boolean, x: Float, y: Float, r: Float = 10f, span: FixSpan = FixSpan.Onward, next: Long = Long.MAX_VALUE) {
        begin(add, 0f, false)
        leg(x, y, r, x, y, r)
        end(span, next)
    }

    private fun FixSession.at(x: Int, y: Int) = shown(y * w + x)

    @Test fun aBroughtBackSpotIsKeptAndARemovedSpotIsGone() {
        val session = FixSession(w, h, true, frame())
        assertEquals(0, session.at(30, 40))
        assertEquals(255, session.at(90, 40))
        session.dab(true, 30f, 40f)
        session.dab(false, 90f, 40f)
        assertEquals(255, session.at(30, 40))
        assertEquals(0, session.at(90, 40))
        assertEquals("nothing else changes", 0, session.at(50, 40))
        assertEquals(255, session.at(70, 40))
        assertTrue(session.undo())
        assertEquals(255, session.at(90, 40))
        assertEquals(255, session.at(30, 40))
        assertTrue(session.undo())
        assertEquals(0, session.at(30, 40))
        assertFalse(session.undo())
        assertTrue(session.redo() && session.redo())
        assertEquals(255, session.at(30, 40))
        assertEquals(0, session.at(90, 40))
        session.clear()
        assertTrue(session.pieces.isEmpty())
        assertEquals(0, session.at(30, 40))
        assertTrue("clearing can be undone", session.undo())
        assertEquals(255, session.at(30, 40))
    }

    @Test fun aStrokeThatIsGivenUpLeavesNothingBehind() {
        val session = FixSession(w, h, true, frame())
        session.begin(true, 0.3f, false)
        session.leg(20f, 20f, 8f, 40f, 40f, 8f)
        assertTrue(session.at(30, 30) > 200)
        session.abort()
        assertEquals(0, session.at(30, 30))
        assertTrue(session.pieces.isEmpty())
        assertFalse(session.canUndo)
    }

    @Test fun trimmingABroughtBackSpotCutsItInsteadOfRemovingTheVideoThere() {
        val session = FixSession(w, h, false, frame())
        session.dab(true, 30f, 40f, 12f)
        session.dab(false, 38f, 40f, 6f)
        assertEquals(255, session.at(24, 40))
        assertEquals(0, session.at(38, 40))
        assertTrue(session.pieces.all { it.add })
    }

    @Test fun aCorrectionCountsForOneFrameFromHereOnOrTheWholeClip() {
        val times = listOf(0L, 100L, 200L, 300L)
        fun shownAt(span: FixSpan): List<Int> {
            val session = FixSession(w, h, false, frame(100))
            session.dab(true, 30f, 40f, span = span, next = 200)
            return times.map { t -> session.show(frame(t)); session.at(30, 40) }
        }
        assertEquals(listOf(0, 255, 0, 0), shownAt(FixSpan.Frame))
        assertEquals(listOf(0, 255, 255, 255), shownAt(FixSpan.Onward))
        assertEquals(listOf(255, 255, 255, 255), shownAt(FixSpan.Whole))
    }

    @Test fun paintingAgainOnALaterFrameCorrectsItFromThere() {
        val session = FixSession(w, h, false, frame(0))
        session.dab(true, 30f, 40f)
        session.show(frame(200))
        session.dab(false, 30f, 40f, 14f)
        session.dab(true, 20f, 20f)
        fun seen(t: Long): Pair<Int, Int> { session.show(frame(t)); return session.at(30, 40) to session.at(20, 20) }
        assertEquals(255 to 0, seen(0))
        assertEquals(255 to 0, seen(100))
        assertEquals(0 to 255, seen(200))
        assertEquals(0 to 255, seen(300))
    }

    @Test fun oneFrameCanBeLeftOutOfACorrection() {
        val session = FixSession(w, h, false, frame(0))
        session.dab(true, 30f, 40f)
        session.show(frame(100))
        session.dab(false, 30f, 40f, 14f, FixSpan.Frame, 200)
        assertEquals(listOf(255, 0, 255), listOf(0L, 100L, 200L).map { t -> session.show(frame(t)); session.at(30, 40) })
    }

    @Test fun theAreaMovesWithWhatItWasPaintedOn() {
        val session = FixSession(w, h, false, frame(0))
        session.dab(true, 30f, 40f)
        session.pieces.single().track.put(100, Sim(tx = 20.0 / w, ty = -10.0 / w))
        session.show(frame(100))
        assertEquals(0, session.at(30, 48))
        assertEquals(255, session.at(50, 30))
        session.show(frame(50))
        assertEquals("half way between two known places", 255, session.at(40, 35))
    }

    @Test fun strokesOnTheSameThingBecomeOneArea() {
        val session = FixSession(w, h, false, frame(0))
        session.dab(true, 20f, 40f)
        session.dab(true, 34f, 40f)
        assertEquals(1, session.pieces.size)
        session.dab(true, 20f, 10f, 5f)
        assertEquals(2, session.pieces.size)
        session.undo()
        session.undo()
        assertEquals(0, session.at(40, 40))
        assertEquals(255, session.at(20, 40))
    }

    @Test fun theBrushStopsAtOutlines() {
        val picture = IntArray(w * h) { if (it % w < 40) 0xFFC08060.toInt() + (it * 7 % 9) else 0xFF3050A0.toInt() + (it * 5 % 9) }
        val base = FixFrame(0, picture, ByteArray(w * h))
        fun painted(cling: Boolean): FixSession = FixSession(w, h, true, base).apply {
            begin(true, 0.1f, cling)
            leg(30f, 20f, 18f, 30f, 60f, 18f)
            end(FixSpan.Whole)
        }
        assertEquals(255, painted(false).at(44, 40))
        val held = painted(true)
        assertTrue("${held.at(34, 40)}", held.at(34, 40) > 240)
        assertTrue("${held.at(44, 40)}", held.at(44, 40) < 20)
        assertEquals("the middle of the brush always counts", 255, held.at(30, 40))
        val even = FixSession(w, h, true, FixFrame(0, IntArray(w * h) { 0xFF101010.toInt() + it * 7 % 5 }, ByteArray(w * h))).apply {
            begin(true, 0.1f, true)
            leg(40f, 40f, 18f, 60f, 40f, 18f)
            end(FixSpan.Whole)
        }
        assertEquals("one colour everywhere: the stroke stays as it was painted", 255, even.at(50, 52))
    }

    private fun disc(r: Int) = IntArray(w * h) {
        val x = it % w - 60
        val y = it / w - 40
        if (x * x + y * y <= r * r) 0xFFC04030.toInt() + it * 7 % 9 else 0xFF2060A0.toInt() + it * 5 % 9
    }

    private fun discPainted(cling: Boolean) = FixSession(w, h, false, FixFrame(0, disc(18), ByteArray(w * h))).apply {
        begin(true, 0.1f, cling)
        leg(60f, 40f, if (cling) 24f else 18f, 60f, 40f, if (cling) 24f else 18f)
        end(FixSpan.Onward)
        assertEquals(255, at(74, 40))
        assertTrue("${at(82, 40)}", at(82, 40) < 20)
        show(FixFrame(400_000, disc(22), ByteArray(w * h)))
    }

    @Test fun theAreaKeepsToTheOutlineOfAThingThatChangesItsShape() {
        val session = discPainted(true)
        assertTrue("${session.at(80, 40)}", session.at(80, 40) > 235)
        assertTrue("${session.at(87, 40)}", session.at(87, 40) < 20)
        assertTrue("without Stop at outlines the painted shape stays", discPainted(false).at(80, 40) < 20)
        session.dab(false, 80f, 40f, 5f)
        assertTrue("what the outline added can be removed", session.at(80, 40) < 20)
        assertTrue(session.at(40, 40) > 235)
        session.show(FixFrame(0, disc(18), ByteArray(w * h)))
        assertEquals("the painted frame stays as it was", 255, session.at(74, 40))
    }

    @Test fun removingOnALaterFrameForTheWholeClipAlsoCountsBefore() {
        val session = FixSession(w, h, false, frame(0))
        session.dab(true, 30f, 40f)
        session.pieces.single().track.put(100, Sim(tx = 20.0 / w))
        session.show(frame(100))
        session.dab(false, 54f, 40f, 4f, FixSpan.Whole)
        assertEquals(255 to 0, session.at(46, 40) to session.at(54, 40))
        session.show(frame(0))
        assertEquals("moved back with it", 255 to 0, session.at(26, 40) to session.at(34, 40))
    }

    private fun decided(add: Boolean, early: Pair<Float, Float>, later: Pair<Float, Float>): String {
        val track = FixTrack(1000, lean = FixTrack.lean(add))
        for (k in 1..30) (if (k <= 12) early else later).let { (own, beside) -> track.put(1000L + k * 10, Sim(tx = 1.0), Sim(tx = 2.0), own, beside) }
        return (1..30).joinToString("") { if (track.move(1000L + it * 10).tx == 2.0) "b" else "o" }
    }

    @Test fun anAreaMovesWithTheThingOrWithItsNeighbour() {
        val own = "o".repeat(30)
        val beside = "b".repeat(30)
        assertEquals("a gap that is removed belongs to what is next to it", beside, decided(false, 0.1f to 0.1f, 0.1f to 0.1f))
        assertEquals("a thing that is brought back moves on its own", own, decided(true, 0.6f to 0.6f, 0.6f to 0.6f))
        assertEquals("a thing seen at its own place goes with it", own, decided(false, 1.5f to -0.5f, 1.5f to -0.5f))
        assertEquals("a slipped area goes back to the neighbour", beside, decided(true, -0.4f to 0.5f, -0.4f to 0.5f))
        assertEquals("a clear start stays", beside, decided(false, -0.2f to 0.3f, 1.2f to -0.8f))
        assertEquals("someone sat next to a chair and leaves", "b".repeat(12) + "o".repeat(18), decided(false, 1f to 1f, 1.2f to -0.8f))
        assertEquals("the other place must be of use", beside, decided(false, 1f to 1f, 0.1f to -0.8f))
    }

    private val texture = run {
        val random = java.util.Random(5)
        val side = 260
        val v = FloatArray(side * side) { random.nextFloat() * 255 }
        repeat(2) { boxed(v, side, side, 2).copyInto(v) }
        val lo = v.min()
        val hi = v.max()
        side to FloatArray(v.size) { (v[it] - lo) / (hi - lo) * 255 }
    }

    private fun moving(k: Int): Sim {
        val angle = k * 0.012
        val scale = 1 + k * 0.004
        return Sim(scale * cos(angle), scale * sin(angle), 0.18 + k * 0.006, 0.12 + k * 0.003)
    }

    private fun scene(k: Int): LumaFrame {
        val width = 320
        val height = 180
        val back = moving(k).inverse()
        val (side, v) = texture
        return LumaFrame(width, height, ByteArray(width * height) { i ->
            val x = i % width
            val y = i / width
            val p = back.map(Pt((x + 0.5f) / width, (y + 0.5f) / width))
            val inside = p.x in 0f..0.25f && p.y in 0f..0.25f
            val tx = if (inside) (p.x * 700).toInt() else (x + 60) * 3 / 4
            val ty = if (inside) (p.y * 700).toInt() else 255 - y
            v[(ty.coerceIn(0, side - 1)) * side + tx.coerceIn(0, side - 1)].toInt().toByte()
        })
    }

    @Test fun theFollowerKeepsUpWithMovingTurningAndGrowingThings() {
        val width = 640
        val height = 360
        val first = moving(0)
        val a = first.map(Pt(0.03f, 0.03f))
        val b = first.map(Pt(0.22f, 0.22f))
        val area = FixArea((a.x * width).toInt(), (a.y * width).toInt(), (b.x * width).toInt(), (b.y * width).toInt())
        val follower = FixPiece(true, area, ByteArray(area.w * area.h) { -1 }, FixTrack(0)).follower(width, height)
        var move = Sim()
        for (k in 0..40) move = follower.next(MotionFrame(scene(k)))
        val back = first.inverse()
        for (corner in listOf(Pt(0.05f, 0.05f), Pt(0.2f, 0.05f), Pt(0.05f, 0.2f), Pt(0.2f, 0.2f))) {
            val wanted = moving(40).map(corner)
            val found = move.map(first.map(back.map(first.map(corner))))
            assertTrue("$wanted $found", hypot(wanted.x - found.x, wanted.y - found.y) < 0.008f)
        }
    }

    private fun picture(): Pair<Scene, FixTarget> {
        val photo = MediaDeclaration(XmlNode("media", linkedMapOf("uri" to "file:///photo.jpg", "orientation" to "0")))
        val cut = MediaDeclaration(XmlNode("media", linkedMapOf("uri" to "file:///cut.png", "type" to "image/png")))
        val layer = Layer(XmlNode("shape", linkedMapOf("id" to "1", "startTime" to "0", "endTime" to "3000", "fillType" to "media", "fillImage" to "file:///cut.png", "s" to ".rect")))
            .withAiMark(AiKind.Background, "file:///photo.jpg", "file:///cut.png", null, photo)
        val scene = Scene(Scene.create("t", 100, 100, 30, 0).withMedia(cut).node.let { it.copy(children = it.children + layer.node) })
        return scene to scene.layer(1)!!.fixTarget!!
    }

    private fun declared(uri: String) = MediaDeclaration(XmlNode("media", linkedMapOf("uri" to uri)))

    private fun Scene.corrected(target: FixTarget, uri: String, pieces: List<FixPiece>) =
        fixing(target, declared(uri)) { it.withFix(target.attribute, target.uri, uri, w, h, pieces.patches(), media(target.uri) ?: target.mark?.media) }

    private fun pieces(): List<FixPiece> {
        val session = FixSession(w, h, false, frame(100))
        session.dab(true, 30f, 40f)
        session.pieces.single().track.apply { for (k in 1..30) put(100L + k * 40, Sim(1 + k * 0.001, k * 0.002, k * 0.003, k * k * 0.0001)); put(60, Sim(tx = 0.01)) }
        session.dab(false, 100f, 20f, 6f, FixSpan.Whole)
        session.begin(false, 0.2f, true)
        session.leg(80f, 60f, 7f, 90f, 60f, 7f)
        session.end(FixSpan.Onward)
        session.begin(true, 0.2f, true)
        session.leg(20f, 70f, 5f, 26f, 70f, 5f)
        session.end(FixSpan.Frame, 150)
        assertEquals("one frame needs no following", listOf(false, false, true, false), session.pieces.map { it.track.snap })
        assertEquals(listOf(true, true, true, false), session.pieces.map { it.track.near != null })
        return session.pieces
    }

    @Test fun aCorrectedPictureKeepsTheAiResultAndGoesBackToIt() {
        val (scene, target) = picture()
        assertNull(target.mark)
        val fixed = scene.corrected(target, "file:///fixed.png", pieces())
        val layer = fixed.layer(1)!!
        assertEquals("file:///fixed.png", layer.node["fillImage"])
        assertEquals(setOf("file:///fixed.png", "file:///cut.png", "file:///photo.jpg"), layer.node.storedMediaUris())
        assertNotNull(fixed.media("file:///fixed.png"))
        assertNull("the AI file is kept by the mark", fixed.media("file:///cut.png"))
        assertFalse("the cut-out can be made again", layer.aiBuried(AiKind.Background))
        assertEquals("file:///photo.jpg", layer.backgroundMark!!.original)
        val again = layer.fixTarget!!
        assertEquals("a second visit starts from the AI file", "file:///cut.png", again.uri)
        val twice = fixed.corrected(again, "file:///fixed-2.png", pieces())
        assertEquals(1, twice.layer(1)!!.aiMarks.count { it.kind == AiKind.Fix })
        assertEquals("file:///cut.png", twice.layer(1)!!.fixMark!!.original)
        val back = twice.withoutFix(twice.layer(1)!!.fixTarget!!)
        assertEquals(scene.layer(1)!!.node, back.layer(1)!!.node)
        assertNotNull(back.media("file:///cut.png"))
        val undone = twice.withoutAiMark(1, AiKind.Background).layer(1)!!
        assertEquals("file:///photo.jpg", undone.node["fillImage"])
        assertTrue(undone.aiMarks.isEmpty())
    }

    @Test fun aNewerAiStepOnTopHidesTheBrush() {
        val (scene, _) = picture()
        val better = scene.update(1) { it.copy(node = it.node.with("fillImage", "file:///better.png")).withAiMark(AiKind.Enhance, "file:///cut.png", "file:///better.png", null, null, extra = mapOf("attribute" to "fillImage")) }
        assertNull(better.layer(1)!!.fixTarget)
        assertNull(Layer(XmlNode("shape", linkedMapOf("id" to "1", "fillType" to "media", "fillImage" to "file:///plain.png"))).fixTarget)
    }

    @Test fun paintedAreasSurviveSaving() {
        val (scene, target) = picture()
        val made = pieces()
        val saved = Scene.parse(scene.corrected(target, "file:///fixed.png", made).toXml())
        val fixes = saved.layer(1)!!.fixMark!!.fixes()!!
        assertEquals(w to h, fixes.width to fixes.height)
        assertEquals(made.size, fixes.pieces.size)
        for ((a, b) in made.zip(fixes.pieces)) {
            assertEquals(a.add, b.add)
            assertEquals(listOf(a.area.x0, a.area.y0, a.area.x1, a.area.y1), listOf(b.area.x0, b.area.y0, b.area.x1, b.area.y1))
            assertArrayEquals(a.cover, b.cover)
            assertEquals(listOf(a.from, a.until, a.track.at, a.track.snap), listOf(b.from, b.until, b.track.at, b.track.snap))
            for (t in listOf(60L, 80L, 100L, 420L, 1300L)) {
                val p = a.track.move(t).map(Pt(0.3f, 0.3f))
                val q = b.track.move(t).map(Pt(0.3f, 0.3f))
                assertTrue("$t $p $q", hypot(p.x - q.x, p.y - q.y) < 0.001f)
            }
        }
    }

    @Test fun damagedAreasAreLeftOut() {
        val (scene, target) = picture()
        val layer = scene.corrected(target, "file:///fixed.png", pieces()).layer(1)!!
        fun broken(change: (XmlNode) -> XmlNode) = Layer(layer.node.copy(children = layer.node.children.map { m ->
            if (m["type"] != "fix") m else m.copy(children = m.children.mapIndexed { i, p -> if (p.name == "patch" && i == m.children.indexOfFirst { it.name == "patch" }) change(p) else p })
        })).fixMark!!.fixes()!!.pieces.size
        assertEquals(3, broken { it.with("cover", "???") })
        assertEquals(3, broken { it.with("w", "9999") })
        assertEquals(3, broken { it.with("x", "-4") })
        assertEquals(3, broken { it.with("cover", packed(ByteArray(3))) })
        assertEquals("a damaged path only stops the area from moving", 4, broken { it.with("path", "1,2 x,y,z,1,2 9") })
    }

    private fun video(coded: Boolean): Scene {
        val clip = Layer(XmlNode("shape", linkedMapOf("id" to "1", "label" to "Clip", "startTime" to "0", "endTime" to "2000", "fillType" to "media", "fillVideo" to "file:///clip.mp4", "outTime" to "2000", "s" to ".rect")))
        val plain = Scene(Scene.create("t", 100, 100, 30, 0).withMedia(declared("file:///clip.mp4")).node.let { it.copy(children = it.children + clip.node) })
        val cut = plain.withVideoMatte(plain.layer(1)!!, declared("file:///matte.mp4"), 100, 100, 2, 3)!!.update(3) { it.withAiMark(AiKind.Video, null, null) }
        return if (coded) cut else cut.update(3) { g -> g.copy(node = g.node.withChild("scene", g.nested!!.update(2) { it.copy(node = it.node.with("matteEdge", null)) }.node)) }
    }

    @Test fun oldAndNewVideoCutOutsCanBeCorrectedAndKeepTheirEdgeAndCuts() {
        for (coded in listOf(true, false)) {
            val scene = video(coded)
            val target = scene.layer(3)!!.fixTarget!!
            assertEquals("file:///matte.mp4", target.uri)
            assertEquals(coded, target.cut.codedMatte)
            val fixed = scene.corrected(target, "file:///matte-2.mp4", pieces())
            val group = fixed.layer(3)!!
            assertEquals("file:///matte-2.mp4", group.nested!!.layers[1].node["fillVideo"])
            assertEquals(scene.layer(3)!!.nested!!.node["totalTime"], group.nested!!.node["totalTime"])
            assertNotNull(fixed.media("file:///matte-2.mp4"))
            assertTrue("file:///matte.mp4" in fixed.node.storedMediaUris())
            if (coded) assertEquals(MatteEdge(4, -3), fixed.update(3) { it.withCutoutEdge(MatteEdge(4, -3)) }.layer(3)!!.let { assertNotNull(it.fixTarget!!.mark); it.cutoutEdge })
            val part = Scene(fixed.node).update(3) { it.trimmedTo(500, 1500) }.layer(3)!!
            assertEquals(4, part.fixTarget!!.mark!!.fixes()!!.pieces.size)
            val moved = fixed.update(3) { g -> g.copy(node = g.node.withChild("scene", g.nested!!.update(1) { it.withTransform("location", 10f, 20f, 0f) }.node)) }.withMattesFollowing(fixed)
            assertNotNull(moved.layer(3)!!.fixTarget!!.mark)
            assertEquals(scene.layer(3)!!.node, fixed.withoutFix(fixed.layer(3)!!.fixTarget!!).layer(3)!!.node)
        }
        assertNull(video(true).layer(3)!!.let { g -> g.copy(node = g.node.copy(children = g.node.children.filterNot { it.name == "ai" })) }.fixTarget)
    }

    @Test fun theBlackFrameBeforeATrimmedMaskIsNotAFrame() {
        assertArrayEquals(longArrayOf(1_000_000, 1_033_333, 1_066_666), matteTimes(longArrayOf(0, 1_000_000, 1_033_333, 1_066_666)))
        assertArrayEquals(longArrayOf(0, 33_333, 66_666), matteTimes(longArrayOf(0, 33_333, 66_666)))
        assertArrayEquals(longArrayOf(0), matteTimes(longArrayOf(0)))
    }

    @Test fun mixingKeepsTheCutOutsOwnColoursWhereNothingWasPainted() {
        val cut = 0x80204060.toInt()
        val photo = 0xFFFFFFFF.toInt()
        assertEquals(cut, mixed(cut, photo, 0, 0))
        assertEquals(photo, mixed(cut, photo, 255, 0))
        assertEquals(0, mixed(cut, photo, 0, 255) ushr 24)
        assertEquals("bringing back wins where both meet", photo, mixed(cut, photo, 255, 255))
        assertEquals(0xC0, mixed(cut, photo, 128, 0) ushr 24, 1)
    }

    private fun assertEquals(wanted: Int, found: Int, by: Int) = assertTrue("$wanted $found", kotlin.math.abs(wanted - found) <= by)

    @Test fun smallPhonesWorkOnASmallerPicture() {
        assertEquals(1280, fixSide(2_000_000_000))
        assertEquals(1600, fixSide(4_000_000_000))
        assertEquals(2048, fixSide(8_000_000_000))
        assertEquals("unknown memory", 2048, fixSide(0))
    }

    @Test fun manyLargeStrokesDoNotFillTheMemory() {
        val session = FixSession(w, h, true, frame(), keptBytes = 60_000)
        repeat(40) { k -> session.dab(k % 2 == 0, 20f + k * 2, 40f, 20f) }
        val seen = java.util.IdentityHashMap<ByteArray, Boolean>()
        session.pieces.forEach { seen[it.cover] = true }
        assertTrue("${seen.keys.sumOf { it.size }}", seen.keys.sumOf { it.size } <= 60_000)
        val flat = session.flat()
        assertTrue(flat.size <= 2)
        val copy = FixSession(w, h, true, frame(), flat)
        for (i in 0 until w * h) assertEquals(session.shown(i), copy.shown(i), 2)
    }
}
