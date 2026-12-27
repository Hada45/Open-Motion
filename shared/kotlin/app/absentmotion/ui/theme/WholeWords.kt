package app.absentmotion.ui.theme

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

internal data class WholeWords(private val least: Float, private val most: Float) : TextAutoSize {
    private val usual = TextAutoSize.StepBased(least.sp, most.sp, STEP.sp)

    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        val full = performLayout(constraints, text, most.sp)
        if (!full.hasVisualOverflow && full.keepsWords()) return most.sp
        val size = with(usual) { getFontSize(constraints, text) }
        return generateSequence(size.value) { it - STEP }.takeWhile { it >= least }.firstOrNull { performLayout(constraints, text, it.sp).keepsWords() }?.sp ?: size
    }
}

internal data class OneLineFirst(private val least: Float, private val most: Float, private val inTwo: Float) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit =
        (generateSequence(most) { it - STEP }.takeWhile { it >= least }.firstOrNull { size -> performLayout(constraints, text, size.sp).let { !it.hasVisualOverflow && it.lineCount == 1 } } ?: inTwo).sp
}

internal fun TextLayoutResult.keepsWords(): Boolean {
    val text = layoutInput.text.text
    return (1 until lineCount).none { tornAt(text, getLineStart(it)) }
}

internal fun tornAt(text: String, at: Int) = at in 1 until text.length && text[at - 1].inWord && text[at].inWord

private const val STEP = 0.25f
private val Marks = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.FORMAT)
private val Char.inWord get() = code < 0x2E80 && code !in 0x0E00..0x0EFF && (isLetterOrDigit() || category in Marks)
