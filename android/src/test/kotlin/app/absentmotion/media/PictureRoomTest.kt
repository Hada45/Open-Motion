package app.absentmotion.media

import app.absentmotion.engine.memoryStep
import app.absentmotion.model.Scene
import app.absentmotion.model.imageUris
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureRoomTest {
    private val mb = 1L shl 20

    private fun shape(id: Int, picture: String, from: Int, until: Int, more: String = "") =
        """<shape id="$id" s=".rect" fillType="media" fillImage="$picture" startTime="$from" endTime="$until"$more/>"""

    private fun scene(vararg layers: String) = Scene.parse("""<scene width="1080" height="1920" fps="30" totalTime="60000">${layers.joinToString("")}</scene>""")

    private val long = scene(*(0 until 30).map { shape(it + 1, "p$it", it * 2000, it * 2000 + 1999) }.toTypedArray())

    @Test fun everythingStaysSharpWhenItFits() {
        val room = pictureRoom(long, long.node.imageUris(), 0, null, 300 * mb) { 10 * mb }
        assertTrue(room.roomy)
        assertEquals(30, room.sharp.size)
        assertTrue(room.follows(long.node, 59_000))
    }

    @Test fun onlyThePicturesNearThePlayheadStaySharp() {
        val room = pictureRoom(long, long.node.imageUris(), 20_500, null, 60 * mb) { 10 * mb }
        assertFalse(room.roomy)
        assertEquals(6, room.sharp.size)
        assertTrue(room.sharp.containsAll(listOf("p10", "p11", "p12")))
        assertTrue(room.sharp.none { it in listOf("p0", "p20", "p29") })
    }

    @Test fun whatIsVisibleIsAlwaysSharpEvenAboveTheLimit() {
        val crowded = scene(*(0 until 20).map { shape(it + 1, "p$it", 0, 5000) }.toTypedArray(), shape(99, "later", 30_000, 40_000))
        val room = pictureRoom(crowded, crowded.node.imageUris(), 1000, null, 50 * mb) { 10 * mb }
        assertEquals((0 until 20).map { "p$it" }.toSet(), room.sharp)
        assertTrue(room.fits(crowded.node, 4000))
        assertFalse(room.fits(crowded.node, 31_000))
    }

    @Test fun thePlanIsMadeAgainWhenThePlayheadMovedOrTheProjectChanged() {
        val room = pictureRoom(long, long.node.imageUris(), 20_500, null, 60 * mb) { 10 * mb }
        assertTrue(room.follows(long.node, 20_900))
        assertFalse(room.follows(long.node, 21_200))
        assertTrue(room.fits(long.node, 21_200))
        assertFalse(room.fits(long.node, 50_000))
        assertFalse(room.fits(scene().node, 20_500))
    }

    @Test fun aPreRenderFarAwayKeepsThePicturesAtThePlayhead() {
        val room = pictureRoom(long, long.node.imageUris(), 50_500, 2_500, 60 * mb) { 10 * mb }
        assertTrue(room.sharp.containsAll(listOf("p25", "p1")))
    }

    @Test fun picturesInGroupsCountAtTheTimeOfTheGroup() {
        val grouped = scene("""<embedScene id="1" startTime="10000" endTime="20000"><scene width="1080" height="1920" fps="30" totalTime="10000">${shape(2, "early", 0, 1000)}${shape(3, "late", 8000, 9999)}</scene></embedScene>""")
        val spans = grouped.pictureSpans()
        assertEquals(0.0, spans.getValue("early").single().away(10_500), 0.0)
        assertTrue(spans.getValue("late").single().away(10_500) > 7000)
        assertTrue(spans.getValue("early").single().away(0) >= 9900)
    }

    @Test fun aPictureUsedTwiceIsNeededAtBothPlaces() {
        val twice = scene(shape(1, "a", 0, 1000), shape(2, "a", 50_000, 51_000), shape(3, "b", 20_000, 21_000), shape(4, "c", 40_000, 41_000))
        val room = pictureRoom(twice, twice.node.imageUris(), 50_500, null, 20 * mb) { 10 * mb }
        assertEquals(setOf("a", "c"), room.sharp)
    }

    @Test fun hiddenLayersKeepTheirPicturesBecauseEffectsMayUseThem() {
        val hidden = scene(shape(1, "map", 0, 60_000, """ hidden="true""""), *(0 until 10).map { shape(it + 2, "p$it", it * 5000, it * 5000 + 4999) }.toTypedArray())
        assertTrue("map" in pictureRoom(hidden, hidden.node.imageUris(), 30_000, null, 30 * mb) { 10 * mb }.sharp)
    }

    @Test fun aPictureCountsWithItsSmallerCopies() {
        assertEquals(1000L * 500 * 16 / 3, pictureBytes(1000, 500, 4096))
        assertEquals(4096L * 2048 * 16 / 3, pictureBytes(8192, 4096, 4096))
    }

    @Test fun theLimitFollowsTheFreeMemory() {
        val gb = 1L shl 30
        assertEquals(8 * gb / 10, pictureBudget(8 * gb, 6 * gb, 0))
        assertEquals(gb * 35 / 100, pictureBudget(8 * gb, gb, 0))
        assertEquals(96 * mb, pictureBudget(3 * gb, 100 * mb, 0))
        assertEquals(gb, pictureBudget(24 * gb, 20 * gb, 0))
        assertEquals(4 * gb / 16, pictureBudget(4 * gb, 3 * gb, 0))
    }

    @Test fun thePreviewGetsSmallerOnlyWhenMemoryIsNearlyGoneAndRecovers() {
        assertEquals(1, memoryStep(1, 1, 60_000))
        assertEquals(2, memoryStep(1, 2, 60_000))
        assertEquals(2, memoryStep(2, 2, 1000))
        assertEquals(4, memoryStep(2, 2, 2000))
        assertEquals(4, memoryStep(4, 2, 60_000))
        assertEquals(4, memoryStep(4, 0, 2000))
        assertEquals(2, memoryStep(4, 0, 9000))
    }
}
