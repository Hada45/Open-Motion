package app.absentmotion.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.absentmotion.R
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Motion
import app.absentmotion.ui.theme.Scrims
import app.absentmotion.ui.theme.WindowFadeMs

val LocalDialogButtonFill = compositionLocalOf { false }

@Composable
fun AppDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    containerColor: Color = Am.Card,
    titleContentColor: Color = Am.Navy,
    textContentColor: Color = Am.HomeInk,
    properties: DialogProperties = DialogProperties(),
    onClose: (() -> Unit)? = null,
) {
    val dismiss by rememberUpdatedState(onDismissRequest)
    val outside = properties.dismissOnClickOutside
    Dialog(onDismissRequest, DialogProperties(dismissOnBackPress = properties.dismissOnBackPress, dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        app.absentmotion.ui.editor.panels.NativeOverlayLayer {
        val shown = remember { Animatable(0f) }
        LaunchedEffect(Unit) { shown.animateTo(1f, tween(WindowFadeMs, easing = Motion.EaseOut)) }
        BoxWithConstraints(
            Modifier.fillMaxSize().imePadding().pointerInput(outside) { detectTapGestures(onLongPress = {}) { if (outside && Scrims.closes) dismiss() } }.padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            val shape = RoundedCornerShape(26.dp)
            Column(
                modifier.widthIn(max = 440.dp).fillMaxWidth().heightIn(max = maxHeight)
                    .graphicsLayer { alpha = shown.value; val s = 0.94f + 0.06f * shown.value; scaleX = s; scaleY = s }
                    .shadow(18.dp, shape).clip(shape).background(containerColor)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(start = 22.dp, end = 22.dp, top = if (title != null || onClose != null) 18.dp else 22.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (title != null || onClose != null) Box(Modifier.fillMaxWidth().heightIn(min = 40.dp), contentAlignment = Alignment.Center) {
                    if (onClose != null) Box(
                        Modifier.align(Alignment.CenterStart).size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(app.absentmotion.ui.home.HomeIcons.Close, stringResource(R.string.action_close), Modifier.size(22.dp), tint = titleContentColor) }
                    if (title != null) Box(Modifier.padding(horizontal = if (onClose != null) 44.dp else 0.dp).semantics { heading() }) {
                        CompositionLocalProvider(
                            LocalContentColor provides titleContentColor,
                            LocalTextStyle provides LocalTextStyle.current.copy(fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                        ) { title() }
                    }
                }
                if (text != null) Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                    CompositionLocalProvider(
                        LocalContentColor provides textContentColor,
                        LocalTextStyle provides LocalTextStyle.current.copy(fontSize = 15.sp, lineHeight = 21.sp),
                    ) { text() }
                }
                CompositionLocalProvider(LocalDialogButtonFill provides true) { DialogButtons(dismissButton ?: {}, confirmButton) }
            }
        }
        }
    }
}

@Composable
private fun DialogButtons(dismiss: @Composable () -> Unit, confirm: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(listOf(dismiss, confirm), Modifier.fillMaxWidth()) { (back, ok), constraints ->
        val gap = 10.dp.roundToPx()
        val width = constraints.maxWidth
        val items = back + ok
        val across = items.size <= 2
        val each = if (across && items.size == 2) (width - gap) / 2 else width
        val placed = items.map { it.measure(androidx.compose.ui.unit.Constraints(minWidth = 0, maxWidth = each)) }
        val height = if (across) placed.maxOfOrNull { it.height } ?: 0 else placed.sumOf { it.height } + gap * (placed.size - 1).coerceAtLeast(0)
        layout(width, height) {
            var y = 0
            placed.forEachIndexed { i, item ->
                if (across) item.placeRelative(i * (each + gap) + (each - item.width) / 2, (height - item.height) / 2)
                else { item.placeRelative((width - item.width) / 2, y); y += item.height + gap }
            }
        }
    }
}
