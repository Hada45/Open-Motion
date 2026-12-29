package app.absentmotion.ui.editor.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.model.ExpressionPresets
import app.absentmotion.model.Expressions
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.XmlNode
import app.absentmotion.model.expression
import app.absentmotion.model.formatFloats
import app.absentmotion.model.keyframes
import app.absentmotion.model.valueAt
import app.absentmotion.model.withExpression
import app.absentmotion.ui.theme.Am

@Composable
internal fun ExpressionEditorSheet(
    state: EditorState,
    layer: Layer,
    ref: PropRef,
    onDismiss: () -> Unit,
) {
    val existingNode = layer.element(ref)
    var text by remember(layer.id, ref) { mutableStateOf(existingNode?.expression().orEmpty()) }
    val error = remember(text) { Expressions.validate(text) }

    val previewText = remember(text, layer.node, ref, layer.t) {
        if (text.isBlank() || error != null) null
        else {
            val el = existingNode ?: XmlNode(ref.name, linkedMapOf("value" to "0"))
            val baseVal = el.valueAt(layer.t) ?: el["value"] ?: "0"
            Expressions.evalVector(text, baseVal, layer.t, layer.durationSec, layer.id, el.keyframes) { nt, comp ->
                val raw = el.valueAt(nt) ?: baseVal
                raw.split(',').getOrNull(comp)?.trim()?.toFloatOrNull() ?: 0f
            }
        }
    }

    fun applyExpression(code: String) {
        val trimmed = code.trim()
        state.editSelected { current ->
            val target = current.element(ref)
                ?: XmlNode(ref.name, linkedMapOf("value" to formatFloats(floatArrayOf(0f))))
            current.withElement(ref, target.withExpression(trimmed))
        }
        onDismiss()
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .widthIn(min = 290.dp, max = 460.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Am.Field)
                .border(1.dp, Am.Line, RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Am.Accent)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        Text("fx", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        "${stringResource(R.string.expr_title)} • ${ref.name}",
                        color = Am.OnDark,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    stringResource(R.string.expr_clear),
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Am.PanelInset)
                        .clickable {
                            text = ""
                            applyExpression("")
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    color = Color(0xFFFF8A8A),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            Text(
                stringResource(R.string.expr_presets),
                color = Am.Caption,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )

            // Two horizontal rows of tap-to-fill preset chips (works great on narrow phones)
            val row1 = ExpressionPresets.take(5)
            val row2 = ExpressionPresets.drop(5)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (row in listOf(row1, row2)) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (preset in row) {
                            val active = text.trim() == preset.code
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (active) Am.Accent.copy(alpha = 0.22f) else Am.PanelInset)
                                    .border(1.dp, if (active) Am.Accent else Am.Line, RoundedCornerShape(8.dp))
                                    .clickable { text = preset.code }
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    stringResource(preset.labelRes),
                                    color = if (active) Am.Accent else Am.OnDark,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Am.PanelInset)
                    .border(1.dp, if (error != null) Color(0xFFFF6B6B) else Am.Line, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 10.dp),
            ) {
                if (text.isEmpty()) {
                    Text(
                        stringResource(R.string.expr_placeholder),
                        color = Am.Caption.copy(alpha = 0.65f),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    textStyle = TextStyle(
                        color = Am.OnDark,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    cursorBrush = SolidColor(Am.Accent),
                    singleLine = false,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (error != null) {
                Text(error, color = Color(0xFFFF7A7A), fontSize = 11.sp)
            } else if (previewText != null) {
                Text(
                    "${stringResource(R.string.expr_syntax_ok)}  →  $previewText",
                    color = Am.Accent,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }

            Text(
                stringResource(R.string.expr_hint),
                color = Am.Caption,
                fontSize = 10.sp,
            )

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.cancel),
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    color = Am.OnDark,
                    fontSize = 12.sp,
                )
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (error == null) Am.Accent else Am.Button)
                        .clickable(enabled = error == null) { applyExpression(text) }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text(
                        stringResource(R.string.expr_apply),
                        color = if (error == null) Color.Black else Am.Caption,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
