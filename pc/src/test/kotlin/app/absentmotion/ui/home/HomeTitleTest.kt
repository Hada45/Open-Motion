package app.absentmotion.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTitleTest {
    @Test
    fun theTitleTurnsIntoTheLogoAndComesBack() {
        val end = TitleTrick.LENGTH_MS.toFloat()
        assertEquals(TitleTrick.SHORT, TitleTrick.Kept.map { TitleTrick.WORD[it] }.joinToString("").uppercase())
        for (still in listOf(0f, end)) assertEquals(listOf(0f, 0f, 0f), listOf(TitleTrick.gathered(still), TitleTrick.folded(still), TitleTrick.drawn(still)))
        assertEquals(listOf(1f, 0f, 0f), listOf(TitleTrick.gathered(700f), TitleTrick.folded(700f), TitleTrick.drawn(700f)))
        assertEquals(listOf(1f, 1f, 0f), listOf(TitleTrick.drawn(2300f), TitleTrick.dot(2300f), TitleTrick.turn(2300f)))
    }
}
