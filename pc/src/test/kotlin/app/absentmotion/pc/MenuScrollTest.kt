package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.ui.editor.DropOrRise
import app.absentmotion.ui.editor.MenuPopup
import app.absentmotion.ui.editor.MenuRow
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class MenuScrollTest {
    @Test fun everyRowOfALongMenuCanBeReachedOnALowScreen() = runSkikoComposeUiTest(size = Size(800f, 360f)) {
        var picked = -1
        setContent { MenuPopup(DropOrRise, {}) { repeat(25) { i -> MenuRow("Row $i") { picked = i } } } }
        onNodeWithText("Row 0").assertIsDisplayed()
        onNodeWithText("Row 24").performScrollTo().assertIsDisplayed().performClick()
        runOnIdle { assertEquals(24, picked) }
    }
}
