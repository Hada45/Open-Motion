package app.absentmotion.pc

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.absentmotion.ui.editor.panels.RampChip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.text.BreakIterator

@OptIn(ExperimentalTestApi::class)
class RemapButtonsTest {
    private val names = listOf("speed_curve_add_point", "speed_curve_delete_point", "remap_reverse", "remap_turn_off")

    @Test fun theButtonsUnderTheRemapGraphShowTheirWholeTextOnAPhoneInEveryLanguage() = runSkikoComposeUiTest(Size(300f, 200f), Density(3f)) {
        val roboto = FontFamily(Font(File("../shared/assets/fonts/Roboto/Roboto-Variable.ttf")))
        val languages = File("../shared/res").listFiles { f -> f.name.startsWith("values") && f.name != "values-en-rGB" && File(f, "strings.xml").exists() }!!.sorted()
        assertEquals(30, languages.size)
        var shown by mutableStateOf("")
        setContent {
            CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = roboto)) {
                Box(Modifier.size(52.dp, 32.dp)) { RampChip(shown, true, narrow = true) {} }
            }
        }
        val cut = languages.flatMap { language ->
            val xml = File(language, "strings.xml").readText()
            names.map { name -> Regex("name=\"$name\">([^<]+)<").find(xml)!!.groupValues[1].replace("\\'", "'") }.filterNot { text ->
                shown = text
                waitForIdle()
                val laid = mutableListOf<TextLayoutResult>()
                onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
                val breaks = BreakIterator.getLineInstance().apply { setText(text) }
                laid.single().run { !hasVisualOverflow && (1 until lineCount).all { breaks.isBoundary(getLineStart(it)) } }
            }.map { "${language.name}: $it" }
        }
        assertTrue(cut.joinToString("\n"), cut.isEmpty())
    }
}
