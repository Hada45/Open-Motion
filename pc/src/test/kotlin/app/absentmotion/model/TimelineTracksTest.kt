package app.absentmotion.model

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineTracksTest {
    private fun clip(id: Long, from: Int, to: Int, kind: String = "shape") = """<$kind id="$id" label="L$id" startTime="$from" endTime="$to" />"""

    private fun scene(vararg clips: String) = Scene.parse("""<scene title="T" width="100" height="100" totalTime="9999" fps="30" bgcolor="#ff000000">${clips.joinToString("")}</scene>""")

    private fun rows(scene: Scene) = TimelineTracks.pack(scene).rows.map { row -> row.layers.map { it.id } }

    private fun random(seed: Int, count: Int = 60) = Random(seed).let { r ->
        scene(*Array(count) { i -> r.nextInt(9000).let { clip(100L + i, it, it + r.nextInt(33, 2500), if (r.nextInt(4) == 0) "audio" else "shape") } })
    }

    private fun check(scene: Scene) {
        val tracks = TimelineTracks.pack(scene)
        assertEquals(scene.layers.map { it.id }.sorted(), tracks.rows.flatMap { row -> row.layers.map { it.id } }.sorted())
        tracks.rows.forEachIndexed { row, track ->
            assertTrue(track.layers.isNotEmpty())
            assertTrue(track.layers.all { (it.kind == "audio") == (row >= tracks.pictures) })
            track.layers.zipWithNext { a, b -> assertTrue("$a $b", scene.lastShownFrame(a.endTime) < scene.firstShownFrame(b.startTime)) }
        }
        for (pictures in scene.layers.partition { it.kind != "audio" }.toList()) for (low in pictures.indices) for (high in low + 1 until pictures.size) if (scene.lastShownFrame(pictures[low].endTime) >= scene.firstShownFrame(pictures[high].startTime) && scene.lastShownFrame(pictures[high].endTime) >= scene.firstShownFrame(pictures[low].startTime))
            assertEquals(pictures[low].kind != "audio", tracks.rowOf(pictures[high].id)!! < tracks.rowOf(pictures[low].id)!!)
    }

    @Test fun clipsInARowShareOneLine() {
        assertEquals(listOf(listOf(2L, 4L), listOf(1L, 3L, 5L)), rows(scene(clip(1, 0, 999), clip(2, 500, 799), clip(3, 1000, 1999), clip(4, 1200, 1500), clip(5, 5000, 5999))))
    }

    @Test fun soundGetsItsOwnLinesAtTheBottom() {
        assertEquals(listOf(listOf(2L), listOf(1L, 4L), listOf(3L)), rows(scene(clip(1, 0, 999, "audio"), clip(2, 0, 999), clip(3, 500, 1500, "audio"), clip(4, 2000, 3000, "audio"))))
    }

    @Test fun stackingAndLinesHoldForAnyProject() = repeat(40) { check(random(it)) }

    @Test fun heldLinesStayWhileTimesChange() {
        val before = random(7)
        val held = TimelineTracks.pack(before)
        val id = before.layers[20].id
        val moved = before.update(id) { it.movedTo(8000) }
        val shown = held.refreshed(moved)
        assertEquals(held.rows.map { row -> row.layers.map { it.id } }, shown.rows.map { row -> row.layers.map { it.id } })
        assertEquals(8000, shown.rows[shown.rowOf(id)!!].layers.first { it.id == id }.startTime)
    }

    @Test fun landingInPlaceKeepsTheOrder() {
        val scene = random(3)
        val tracks = TimelineTracks.pack(scene)
        for (layer in scene.layers) assertSame(scene.node, tracks.landed(scene, setOf(layer.id), 0).node)
        assertSame(scene.node, tracks.landed(scene, scene.layers.map { it.id }.toSet(), 0).node)
    }

    @Test fun droppingOnAFullLineSwapsWithIt() {
        val scene = scene(clip(1, 0, 999), clip(2, 1000, 1999), clip(3, 0, 1999))
        val tracks = TimelineTracks.pack(scene)
        assertEquals(listOf(listOf(3L), listOf(1L, 2L)), rows(scene))
        assertEquals(listOf(listOf(1L, 2L), listOf(3L)), rows(tracks.landed(scene, setOf(3L), 1)))
        assertEquals(listOf(listOf(1L), listOf(3L), listOf(2L)), rows(tracks.landed(scene, setOf(1L), -1)))
    }

    @Test fun movingOntoANeighbourOpensItsOwnLine() {
        val scene = scene(clip(1, 0, 999), clip(2, 1000, 1999))
        val held = TimelineTracks.pack(scene)
        val moved = scene.update(2) { it.movedTo(500) }
        assertEquals(listOf(listOf(2L), listOf(1L)), rows(held.landed(moved, setOf(2L), 0)))
        val first = scene.update(1) { it.movedTo(1500) }
        assertEquals(listOf(listOf(1L), listOf(2L)), rows(held.landed(first, setOf(1L), 0)))
    }

    @Test fun landingMovesOnlyTheDraggedClips() = repeat(40) { seed ->
        val scene = random(seed)
        val random = Random(seed)
        val tracks = TimelineTracks.pack(scene)
        val ids = scene.layers.shuffled(random).take(1 + seed % 4).map { it.id }.toSet()
        val landed = tracks.landed(scene, ids, random.nextInt(-4, 5))
        assertEquals(scene.layers.filter { it.id !in ids }, landed.layers.filter { it.id !in ids })
        check(landed)
    }

    @Test fun aDraggedClipReachesTheLineItWasDroppedOn() {
        val scene = scene(clip(1, 0, 999), clip(2, 0, 2999), clip(3, 0, 2999), clip(4, 2000, 2999))
        val tracks = TimelineTracks.pack(scene)
        assertEquals(3, tracks.rowOf(1))
        assertEquals(0, tracks.rowOf(4))
        val landed = tracks.landed(scene.update(1) { it.movedTo(1000) }, setOf(1L), -3)
        assertEquals(0, TimelineTracks.pack(landed).rowOf(1))
    }

    @Test fun theStyleIsSavedAndAbsentByDefault() {
        val plain = Scene.create("T", 100, 100, 30, 0)
        assertFalse(plain.tracksTimeline)
        assertNull(plain.node["timelineStyle"])
        val tracks = plain.withTracksTimeline(true)
        assertTrue(Scene.parse(tracks.toXml()).tracksTimeline)
        assertEquals(plain, tracks.withTracksTimeline(false))
        assertSame(plain.node, plain.withTracksTimeline(false).node)
    }

    @Test fun bigProjectsPackQuickly() {
        val scene = random(1, 3000)
        val start = System.nanoTime()
        repeat(5) { TimelineTracks.pack(scene) }
        val ms = (System.nanoTime() - start) / 5_000_000
        assertTrue("$ms ms", ms < 200)
        check(random(2, 400))
    }
}
