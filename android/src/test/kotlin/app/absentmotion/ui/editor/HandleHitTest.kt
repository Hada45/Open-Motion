package app.absentmotion.ui.editor

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandleHitTest {
    private fun square(side: Float) = listOf(Offset(0f, 0f), Offset(side, 0f), Offset(side, side), Offset(0f, side))
    private fun handles(c: List<Offset>) = c + List(4) { (c[it] + c[(it + 1) % 4]) / 2f }
    private fun handles(side: Float) = handles(square(side))

    @Test fun aTouchTwentyFivePixelsAwayNowCatchesTheCorner() {
        val reach = HandleHit.reach(square(400f), 1f)
        assertEquals(30f, reach, 0f)
        assertEquals(0, HandleHit.at(handles(400f), Offset(-25f, 0f), reach))
    }

    @Test fun aTouchBeyondTheReachMissesAndMovesTheLayer() {
        assertEquals(-1, HandleHit.at(handles(400f), Offset(-35f, 0f), HandleHit.reach(square(400f), 1f)))
    }

    @Test fun theNearestHandleWinsWhereZonesOverlap() {
        val side = 100f
        val reach = HandleHit.reach(square(side), 1f)
        assertEquals(4, HandleHit.at(handles(side), Offset(30f, 0f), reach))
        assertEquals(0, HandleHit.at(handles(side), Offset(10f, 0f), reach))
    }

    @Test fun smallLayersKeepTheOldReachSoTheyCanStillBeMoved() {
        assertEquals(20f, HandleHit.reach(square(40f), 1f), 0f)
        assertEquals(-1, HandleHit.at(handles(40f), Offset(20f, 20f), HandleHit.reach(square(40f), 1f)))
    }

    @Test fun reachScalesWithScreenDensity() {
        assertEquals(90f, HandleHit.reach(square(900f), 3f), 0f)
    }

    @Test fun aLayerShrunkToAPointHasNoHandleSoATouchOnItMovesOrPinchesIt() {
        val point = List(8) { Offset(50f, 50f) }
        assertEquals(-1, HandleHit.at(point, Offset(50f, 50f), HandleHit.reach(point.take(4), 1f)))
        assertEquals(-1, HandleHit.at(emptyList(), Offset(50f, 50f), 20f))
    }

    @Test fun aFlatTextDraggedByItsMiddleMovesBecauseItsUpperAndLowerHandleCannotScaleIt() {
        val text = listOf(Offset(0f, 0f), Offset(104f, 0f), Offset(104f, 15f), Offset(0f, 15f))
        val middle = Offset(52f, 7.5f)
        val touched = HandleHit.at(handles(text), Offset(52f, 7f), HandleHit.reach(text, 1f))
        assertEquals(4, touched)
        assertTrue(handleStuck(touched, text, middle, 8f))
        for (usable in listOf(0, 1, 2, 3, 5, 7)) assertFalse("$usable", handleStuck(usable, text, middle, 8f))
        for (side in 4..7) assertFalse("$side", handleStuck(side, square(40f), Offset(20f, 20f), 8f))
        assertFalse(handleStuck(-1, text, middle, 8f))
        assertFalse(handleStuck(9, text, middle, 8f))
    }
}
