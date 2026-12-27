package app.absentmotion.pc

import app.absentmotion.editor.inARow
import app.absentmotion.editor.withoutGaps
import app.absentmotion.model.frameAfterClip
import app.absentmotion.model.Scene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmptyGapsTest {
    private fun scene(vararg spans: Triple<Int, Int, String?>): Scene {
        val layers = spans.mapIndexed { i, (a, b, lock) ->
            """<shape id="${i + 1}" startTime="$a" endTime="$b" fillType="color" s=".circle"${lock?.let { " lock=\"$it\"" } ?: ""}><transform><location value="1,2,0"><keyframe t="0.5" value="3,4,0"/></location></transform></shape>"""
        }
        return Scene.parse("""<scene title="T" width="100" height="100" fps="30" totalTime="0">${layers.joinToString("")}</scene>""")
    }

    private fun spans(s: Scene) = s.layers.sortedBy { it.id }.map { it.startTime to it.endTime }

    @Test fun clipsSlideTogetherAndKeepTheirLengths() {
        val closed = scene(Triple(0, 999, null), Triple(2000, 2999, null), Triple(5000, 5499, null)).withoutGaps()!!
        assertEquals(listOf(0 to 999, 1000 to 1999, 2000 to 2499), spans(closed))
        assertEquals(2499, closed.totalTime)
    }

    @Test fun aClipAddedOnTheLastFrameOfAnotherStartsRightAfterIt() {
        val one = scene(Triple(0, 999, null))
        assertEquals(listOf(28, 30, 30), listOf(28, 29, 30).map { one.frameAfterClip(it, sound = false) })
        assertEquals("sounds have their own lines", 29, one.frameAfterClip(29, sound = true))
        assertEquals("the first frame of a clip is no end", 0, scene(Triple(0, 32, null)).frameAfterClip(0, sound = false))
    }

    @Test fun clipsAddedTogetherStandOneAfterTheOther() {
        val stacked = scene(Triple(500, 1499, null), Triple(500, 2499, null), Triple(500, 999, null), Triple(0, 99, null))
        assertEquals(listOf(500 to 1499, 1500 to 3499, 3500 to 3999, 0 to 99), spans(stacked.inARow(listOf(1, 2, 3))))
    }

    @Test fun overlappingClipsKeepTheirOffsetsToEachOther() {
        val closed = scene(Triple(0, 999, null), Triple(3000, 3999, null), Triple(3500, 4499, null), Triple(8000, 8999, null)).withoutGaps()!!
        assertEquals(listOf(0 to 999, 1000 to 1999, 1500 to 2499, 2500 to 3499), spans(closed))
    }

    @Test fun keyframesTravelWithTheirClip() {
        val before = scene(Triple(0, 999, null), Triple(2000, 2999, null))
        val after = before.withoutGaps()!!
        assertEquals(before.layers[1].node.children, after.layers[1].node.children)
    }

    @Test fun nothingToDoWithoutGapsAndLockedTimingStays() {
        assertNull(scene(Triple(0, 999, null), Triple(1000, 1999, null)).withoutGaps())
        assertNull(scene(Triple(0, 999, null)).withoutGaps())
        assertNull(Scene.parse("""<scene title="T" width="100" height="100" fps="30"></scene>""").withoutGaps())
        val closed = scene(Triple(0, 999, null), Triple(2000, 2999, "timing"), Triple(5000, 5499, null)).withoutGaps()!!
        assertEquals(listOf(0 to 999, 2000 to 2999, 3000 to 3499), spans(closed))
    }
}
