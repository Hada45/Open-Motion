package app.absentmotion.ui.editor.panels

import app.absentmotion.ui.theme.withUiFont
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.absentmotion.ui.home.AtPosition
import app.absentmotion.editor.KeypadField
import app.absentmotion.editor.KeypadRequest
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun typedValues(fields: List<KeypadField>, texts: List<String>): List<Float> =
    fields.indices.map { if (texts[it] == formatPlain(fields[it].value)) fields[it].value else keypadValue(texts[it], fields[it].value, fields[it].min, fields[it].max) }

internal object ValueBoxes {
    class Slot { var rect = Rect.Zero; var rtl = false; var touch = false }

    private val slots = mutableListOf<Slot>()
    private var opened: Slot? = null
    private var openedAt = 0L
    private var bound: KeypadRequest? = null

    @Composable
    fun slot(): Slot? {
        if (app.absentmotion.ui.adaptive.DeskLayout.keys) {
            val slot = remember { Slot() }
            slot.rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            DisposableEffect(slot) { slots += slot; onDispose { slots -= slot } }
            return slot
        }
        return null
    }

    fun place(slot: Slot?): Modifier =
        if (slot == null) Modifier else Modifier.onGloballyPositioned { slot.rect = Rect(it.positionInWindow(), it.size.toSize()) }

    fun opening(slot: Slot) {
        opened = slot.takeUnless { it.touch && !app.absentmotion.ui.adaptive.DeskLayout.keyboard }
        openedAt = System.nanoTime()
        bound = null
        slot.touch = false
    }

    fun take(request: KeypadRequest): Slot? {
        val slot = opened ?: return null
        if (bound == null && System.nanoTime() - openedAt < 1_000_000_000L) bound = request
        return slot.takeIf { bound === request && it in slots }
    }

    fun group(anchor: Slot, count: Int, index: Int): List<Rect>? {
        if (count == 1) return listOf(anchor.rect)
        val a = anchor.rect
        fun span(line: List<Slot>, start: (Rect) -> Float, end: (Rect) -> Float): List<Rect>? {
            val first = line.indexOf(anchor) - index
            if (first < 0 || first + count > line.size) return null
            val rects = line.subList(first, first + count).map { it.rect }
            return rects.takeIf { rects.zipWithNext().all { (x, y) -> start(y) - end(x) in -1f..minOf(a.width, a.height) } }
        }
        val rtl = anchor.rtl
        val row = slots.filter { abs(it.rect.center.y - a.center.y) < a.height / 2 }.sortedBy { if (rtl) -it.rect.right else it.rect.left }
        val column = slots.filter { abs(it.rect.center.x - a.center.x) < a.width / 2 }.sortedBy { it.rect.top }
        return (if (rtl) span(row, { -it.right }, { -it.left }) else span(row, { it.left }, { it.right })) ?: span(column, { it.top }, { it.bottom })
    }
}

private class UnitSuffix(val unit: String) : VisualTransformation {
    override fun filter(text: AnnotatedString) = TransformedText(text + AnnotatedString(unit), object : OffsetMapping {
        override fun originalToTransformed(offset: Int) = offset
        override fun transformedToOriginal(offset: Int) = offset.coerceAtMost(text.length)
    })
}

private class Closing(var flags: BooleanArray) : Modifier.Node() {
    override fun onDetach() { flags[1] = true }
}

private class ClosingElement(val flags: BooleanArray) : ModifierNodeElement<Closing>() {
    override fun create() = Closing(flags)
    override fun update(node: Closing) { node.flags = flags }
    override fun equals(other: Any?) = other is ClosingElement && other.flags === flags
    override fun hashCode() = System.identityHashCode(flags)
}

private fun selectedAll(text: String) = TextFieldValue(text, TextRange(0, text.length))

@Composable
internal fun InlineValue(request: KeypadRequest, anchor: ValueBoxes.Slot, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val fields = request.fields
    val texts = remember(request) { fields.map { formatPlain(it.value) }.toMutableStateList() }
    var active by remember(request) { mutableIntStateOf(request.active.coerceIn(0, fields.lastIndex)) }
    var edit by remember(request) { mutableStateOf(selectedAll(texts[active])) }
    var origin by remember { mutableStateOf<Offset?>(null) }
    val flags = remember(request) { BooleanArray(2) }
    var settling by remember(request) { mutableStateOf(true) }
    val settle = LocalViewConfiguration.current.doubleTapTimeoutMillis
    LaunchedEffect(request) { delay(settle); settling = false }
    val boxes = ValueBoxes.group(anchor, fields.size, request.active)
    fun finish(apply: Boolean) {
        if (flags[1]) return
        flags[1] = true
        if (apply) request.onDone(typedValues(fields, texts))
        onClose()
    }
    fun move(to: Int) {
        active = (to + fields.size) % fields.size
        edit = selectedAll(texts[active])
    }
    val press by rememberUpdatedState { at: Offset ->
        val hit = fields.indices.firstOrNull { boxes?.get(it)?.contains(at) == true }
        when {
            hit == active || (boxes == null && anchor.rect.contains(at)) -> false
            hit != null -> { move(hit); true }
            else -> { finish(!request.confirm); true }
        }
    }
    Box(modifier.then(ClosingElement(flags)).onGloballyPositioned { origin = it.positionInWindow() }.pointerInput(request) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (press(down.position + (origin ?: Offset.Zero))) down.consume()
        }
    }) {
        val at = origin ?: return@Box
        val density = LocalDensity.current
        fun Modifier.over(r: Rect) = offset { IntOffset((r.left - at.x).roundToInt(), (r.top - at.y).roundToInt()) }
            .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
        fun fontSize(r: Rect) = with(density) { (r.height.toDp().value * 0.5f).coerceIn(10f, 15f).sp }
        fun colour(i: Int) = if (keypadOutside(texts[i], fields[i].min, fields[i].max)) Am.Gold else Am.OnDark
        if (boxes != null) for (i in fields.indices) if (i != active && texts[i] != formatPlain(fields[i].value)) {
            Box(Modifier.over(boxes[i]).clip(PanelShape).background(PanelDark), Alignment.Center) {
                Text(texts[i] + fields[i].unit, color = colour(i), fontSize = fontSize(boxes[i]), maxLines = 1, softWrap = false)
            }
        }
        val here = boxes?.get(active) ?: anchor.rect
        val focus = remember { FocusRequester() }
        Box(Modifier.over(here).clip(PanelShape).background(PanelDark).border(1.dp, PanelGreen, PanelShape), Alignment.Center) {
            if (boxes == null && fields.size > 1) Text(fields[active].label, Modifier.align(Alignment.CenterStart).padding(start = 4.dp), color = PanelCaption, fontSize = fontSize(here) * 0.75f, maxLines = 1)
            BasicTextField(
                edit,
                { next -> if ((!settling || next.text != edit.text) && next.text.all { keypadChar(it) != null }) { edit = next; texts[active] = next.text } },
                Modifier.fillMaxWidth().focusRequester(focus)
                    .onFocusChanged { if (it.isFocused) flags[0] = true else if (flags[0]) finish(!request.confirm) }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.Enter, Key.NumPadEnter -> finish(true)
                            Key.Escape -> finish(false)
                            Key.Tab -> move(active + if (event.isShiftPressed) -1 else 1)
                            else -> return@onPreviewKeyEvent false
                        }
                        true
                    },
                singleLine = true,
                textStyle = TextStyle(color = colour(active), fontSize = fontSize(here), textAlign = TextAlign.Center).withUiFont(),
                cursorBrush = SolidColor(Am.OnDark),
                visualTransformation = UnitSuffix(fields[active].unit),
            )
        }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    }
}

@Composable
internal fun TypedValue(field: KeypadField, modifier: Modifier = Modifier, enabled: Boolean = true, onDone: (Float) -> Unit, content: @Composable () -> Unit) {
    if (app.absentmotion.ui.adaptive.DeskLayout.keys) DeskTypedValue(field, modifier, enabled, onDone, content) else Box(modifier, Alignment.Center) { content() }
}

@Composable
private fun DeskTypedValue(field: KeypadField, modifier: Modifier, enabled: Boolean, onDone: (Float) -> Unit, content: @Composable () -> Unit) {
    var request by remember { mutableStateOf<KeypadRequest?>(null) }
    val latest by rememberUpdatedState(field to onDone)
    Box(modifier.typeOnDoubleTap(enabled) { request = KeypadRequest(listOf(latest.first), 0) { latest.second(it[0]) } }, Alignment.Center) { content() }
    request?.let { open ->
        Popup(AtPosition(IntOffset.Zero), { request = null }, PopupProperties(focusable = true)) {
            app.absentmotion.ui.editor.ValueKeypad(open, { request = null }, Modifier.fillMaxSize())
        }
    }
}

internal fun typedColour(text: String, old: Int): Int? {
    val hex = text.trim().removePrefix("#").takeWhile { it.isLetterOrDigit() }
    val value = hex.toLongOrNull(16) ?: return null
    return when (hex.length) {
        6 -> (old and 0xFF000000.toInt()) or value.toInt()
        8 -> value.toInt()
        else -> null
    }
}

@Composable
internal fun HexField(shown: String, argb: Int, style: TextStyle, modifier: Modifier = Modifier, onColour: (Int) -> Unit, onClose: () -> Unit) {
    var edit by remember { mutableStateOf(selectedAll(shown)) }
    val focus = remember { FocusRequester() }
    val flags = remember { BooleanArray(2) }
    val latest by rememberUpdatedState {
        if (!flags[1]) {
            flags[1] = true
            if (edit.text != shown) typedColour(edit.text, argb)?.let(onColour)
        }
    }
    DisposableEffect(Unit) { onDispose { latest() } }
    BasicTextField(
        edit, { edit = it },
        modifier.clip(PanelShape).background(PanelDark).border(1.dp, PanelGreen, PanelShape).padding(2.dp)
            .focusRequester(focus)
            .onFocusChanged { if (it.isFocused) flags[0] = true else if (flags[0]) { latest(); onClose() } }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.Enter, Key.NumPadEnter -> latest()
                    Key.Escape -> flags[1] = true
                    else -> return@onPreviewKeyEvent false
                }
                onClose()
                true
            },
        singleLine = true, textStyle = style.copy(textAlign = TextAlign.Center).withUiFont(), cursorBrush = SolidColor(Am.OnDark),
    )
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}
