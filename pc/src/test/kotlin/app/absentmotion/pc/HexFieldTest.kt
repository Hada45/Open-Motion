package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import app.absentmotion.editor.FullColor
import app.absentmotion.ui.editor.panels.FullColorPicker
import app.absentmotion.ui.editor.panels.typedColour
import java.io.File
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

@OptIn(ExperimentalTestApi::class)
class HexFieldTest {
    @Test fun clickingTheHexCodeEditsTheHexCode() {
        System.setProperty("am.data", File("build/hexfield-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        runSkikoComposeUiTest(size = Size(540f, 960f)) {
            val settings = app.absentmotion.library.AppSettings(android.content.Context())
            var current = 0xFF6A9F65.toInt()
            setContent { FullColorPicker(settings, FullColor(current) { c, _ -> current = c }, {}, {}) }
            waitForIdle()
            onNodeWithText("#6A9F65 (100%)").performMouseInput { click() }
            waitForIdle()
            onNode(hasSetTextAction() and hasText("#6A9F65")).performTextReplacement("#102030")
            onNode(hasSetTextAction() and hasText("#102030")).performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertEquals(0xFF102030.toInt(), current)
            onNodeWithText("#102030 (100%)").assertExists()
        }
    }

    @Test fun typedHexKeepsTheAlphaUnlessItIsTyped() {
        assertEquals(0x806A9F65.toInt(), typedColour("#6A9F65", 0x80000000.toInt()))
        assertEquals(0xFF6A9F65.toInt(), typedColour(" 6a9f65 (100%)", -1))
        assertEquals(0x406A9F65, typedColour("#406A9F65", -1))
        assertNull(typedColour("#6A9F6", -1))
        assertNull(typedColour("green", -1))
    }
}
