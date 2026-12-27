package app.absentmotion.pc

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.absentmotion.ui.home.HeadFit
import app.absentmotion.ui.home.headFit
import app.absentmotion.ui.theme.OneLineFirst
import app.absentmotion.ui.theme.WholeWords
import app.absentmotion.ui.theme.tornAt
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LongWordsTest {
    private val english = listOf(52, 41, 48, 78, 69, 35, 43, 57, 78)
    private val german = listOf(53, 41, 108, 75, 57, 72, 76, 86, 89)
    private val tamil = listOf(82, 52, 85, 88, 87, 45, 82, 99, 113)
    private val densities = listOf(1f, 1.25f, 1.5f, 2f)

    private fun needed(fit: HeadFit, width: Int, notes: Boolean, words: List<Int>, density: Float): Int {
        fun px(dp: Int) = (dp * density).roundToInt()
        val tight = width < 1000
        val button = 2 * px(14) + px(18) + px(8)
        return 2 * px(if (tight) 16 else 24) + (if (notes) 11 else 10) * px(if (tight) 6 else 8) + (if (notes) px(36) else 0) + px(28) + words.take(6).sumOf { it + 2 * px(if (fit.close) 8 else 16) } +
            (if (fit.icons) 2 * px(36) else words[6] + words[7] + 2 * button) + (if (fit.iconNew) px(36) else words[8] + button) + (fit.search.value * density).roundToInt()
    }

    private fun before(width: Int, notes: Boolean): HeadFit {
        val (compact, iconNew, tight) = Triple(width < 1240, width < 1100, width < 1000)
        val fixed = (if (tight) 680 else 662 + (if (compact) 72 else 216) + (if (iconNew) 36 else 150) + 32) + (if (notes) 44 else 0) + 30
        return HeadFit((width - fixed).coerceIn(if (tight) 110 else 140, 300).dp, tight, compact, iconNew)
    }

    @Test fun nothingMovesWhereTheHomeRowFitsToday() {
        var same = 0
        for (density in densities) for (notes in listOf(true, false)) for (words in listOf(english, german, tamil)) for (width in 880..1920) {
            val scaled = words.map { (it * density).roundToInt() }
            val old = before(width, notes)
            if (needed(old, width, notes, scaled, density) > (width * density).roundToInt()) continue
            assertEquals("$width", old, Density(density).headFit(width.dp, notes, scaled))
            if (words === english) same++
        }
        assertTrue("$same", same > 7000)
    }

    @Test fun noButtonOfTheHomeRowIsSqueezed() {
        for (density in densities) for (notes in listOf(true, false)) for (words in listOf(english, german, tamil)) for (width in 880..1920) {
            val scaled = words.map { (it * density).roundToInt() }
            val fit = Density(density).headFit(width.dp, notes, scaled)
            assertTrue("$width $fit", needed(fit, width, notes, scaled, density) <= (width * density).roundToInt())
            assertTrue("$width $fit", fit.search >= 70.dp)
        }
    }

    @Test fun theSearchFieldGivesWayBeforeTheWordsDo() {
        val fit = Density(1f).headFit(1280.dp, true, german)
        assertFalse("$fit", fit.icons)
        assertTrue("$fit", Density(1f).headFit(1280.dp, true, tamil).icons)
        assertFalse(Density(1f).headFit(1440.dp, true, tamil).icons)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun aWordShrinksOnlyWhereItHasNoRoom() {
        for (scale in listOf(1f, 1.3f, 1.7f, 2f)) runSkikoComposeUiTest(size = Size(800f, 400f), density = Density(2f, scale)) {
            val seen = HashMap<Int, TextLayoutResult>()
            setContent { Column { for (room in listOf(300, 115)) Text("Speicherplatz", Modifier.width(room.dp), autoSize = WholeWords(15f / scale, 15f), onTextLayout = { seen[room] = it }) } }
            waitForIdle()
            assertEquals("$scale", 15f, seen.getValue(300).layoutInput.style.fontSize.value, 0f)
            assertEquals("$scale", 1, seen.getValue(115).lineCount)
            assertEquals("$scale", scale > 1f, seen.getValue(115).layoutInput.style.fontSize.value < 15f)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun aLongLineShrinksFirstAndThenTakesTwoLines() {
        val rooms = listOf(400, 180, 110)
        runSkikoComposeUiTest(size = Size(1000f, 600f), density = Density(2f)) {
            val seen = HashMap<Int, TextLayoutResult>()
            setContent { Column { for (room in rooms) Text("Keep a copy as a Template", Modifier.width(room.dp), maxLines = 2, autoSize = OneLineFirst(11f, 16f, 14f), onTextLayout = { seen[room] = it }) } }
            waitForIdle()
            assertEquals(16f, seen.getValue(400).layoutInput.style.fontSize.value, 0f)
            assertEquals(listOf(1, 1, 2), rooms.map { seen.getValue(it).lineCount })
            assertTrue(seen.getValue(180).layoutInput.style.fontSize.value in 11f..15.75f)
            assertEquals(14f, seen.getValue(110).layoutInput.style.fontSize.value, 0f)
        }
    }

    @Test fun aWordIsTornOnlyBetweenItsLetters() {
        assertTrue(tornAt("Voreinstellungen", 13))
        assertTrue(tornAt("டிரான்ஸ்ஃபார்ம்", 9))
        assertFalse(tornAt("Rahmen & Schatten", 9))
        assertFalse(tornAt("Bewegen/Transformieren", 8))
        assertFalse(tornAt("トランスフォーム", 4))
        assertFalse(tornAt("เทมเพลต", 3))
    }
}
