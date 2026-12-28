package app.absentmotion.ui.editor.panels

import androidx.compose.ui.res.stringResource
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.R
import app.absentmotion.platform.BackHandler
import app.absentmotion.platform.readPreviewPixel
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.FullColor
import app.absentmotion.editor.KeypadField
import app.absentmotion.editor.KeypadRequest
import app.absentmotion.platform.PlatformFeatures
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.editor.deskVerticalScroll
import app.absentmotion.ui.editor.ValueKeypad
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Swap
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import app.absentmotion.ui.HoldName

private val ScreenBg get() = Am.PreviewBg
private val GridBg get() = Am.Deepest
private val CloseBg get() = Am.Panel
private val Idle get() = Am.Faint

internal const val WHEEL = 965f
private const val RING_MID = 441f
private const val RING_THICK = 84f
private const val TICK_FROM = 347f
private const val TICK_TO = 373f
private const val HUE_KNOB = 35f
internal const val SLIDER_PAD = 37f
internal const val SLIDER_SPAN = 680f

@Composable
internal fun FullColorPicker(state: EditorState, request: FullColor, modifier: Modifier = Modifier) =
    FullColorPicker(state.settings, request, { state.endGesture(); state.fullColor = null }, { state.endGesture() }, modifier) { now ->
        var picked = now
        state.endGesture()
        state.fullColor = null
        state.pickColour(request.sampled, {
            state.eyedropper = null
            state.fullColor = FullColor(picked, request.sampled, request.apply)
        }) { rgb -> picked = (now and 0xFF000000.toInt()) or (rgb and 0xFFFFFF); request.apply(picked, true) }
    }

@Composable
internal fun FullColorPicker(settings: app.absentmotion.library.AppSettings, request: FullColor, close: () -> Unit, end: () -> Unit, modifier: Modifier = Modifier, sample: ((Int) -> Unit)? = null) {
    var tab by remember { mutableIntStateOf(0) }
    var argb by remember { mutableIntStateOf(request.start) }
    var held by remember { mutableStateOf<Hsva?>(null) }
    var keypad by remember { mutableStateOf<KeypadRequest?>(null) }
    val hsva = held?.takeIf { it.toArgb() == argb } ?: Hsva.from(argb)
    val saved = settings.savedColours
    val palettes = rememberPaletteLibrary()
    var library by remember { mutableStateOf(false) }
    if (library) PaletteSheet(argb) { library = false }
    fun keepColour() = palettes.keep(argb and 0xFFFFFF, settings)
    BackHandler(onBack = close)

    fun setArgb(c: Int, drag: Boolean) { argb = c; request.apply(c, drag) }
    fun setHsva(h: Hsva) { held = h; setArgb(h.toArgb(), true) }
    fun enterHex() {
        val shifts = intArrayOf(16, 8, 0, 24)
        keypad = KeypadRequest(listOf("R", "G", "B", "A").mapIndexed { i, l -> KeypadField(l, ((argb ushr shifts[i]) and 255).toFloat(), "", 0f, 255f) }, 0) { v ->
            setArgb(v.indices.fold(0) { out, i -> out or (v[i].roundToInt().coerceIn(0, 255) shl shifts[i]) }, false)
        }
    }

    Box(modifier.fillMaxSize().background(ScreenBg).pointerInput(Unit) {}) {
        PhoneFit(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.captionBar))) { Column(Modifier.fillMaxSize()) {
            val compactBar = deskLayout || app.absentmotion.ui.adaptive.LocalAdaptiveSpace.current?.wide == true
            Row(Modifier.fillMaxWidth().height(if (compactBar) 56.dp else 127.px)) {
                TopTab(PanelIcons.ColorWheel, stringResource(R.string.a11y_color_wheel), tab == 0, if (compactBar) Modifier.width(72.dp) else Modifier.weight(469f)) { tab = 0 }
                TopTab(PanelIcons.RgbSliders, stringResource(R.string.a11y_color_sliders), tab == 1, if (compactBar) Modifier.width(72.dp) else Modifier.weight(470f)) { tab = 1 }
                if (compactBar) Spacer(Modifier.weight(1f))
                Box((if (compactBar) Modifier.width(96.dp) else Modifier.weight(141f)).fillMaxHeight().background(CloseBg).clickable(onClick = close), Alignment.Center) {
                    PanelIcon(PanelIcons.Check, Am.OnDark, size = 27.dp, description = stringResource(R.string.done))
                    HoldName(stringResource(R.string.done))
                }
            }
            val wide = app.absentmotion.ui.adaptive.LocalAdaptiveSpace.current?.wide == true
            val wheel: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(vertical = if (deskLayout) 12.dp else 0.dp), Alignment.Center) {
                val base = LocalDensity.current
                val fit = minOf(1f, maxHeight / WHEEL.px, maxWidth / WHEEL.px).coerceAtLeast(.4f)
                if (tab == 0) CompositionLocalProvider(LocalDensity provides Density(base.density * fit, base.fontScale)) { Wheel(hsva, request.start, argb, ::setHsva, end, ::enterHex, { setArgb(it, false) }, ::keepColour, sample?.let { { it(argb) } }) }
                else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    ColourCard(request.start, argb, 394.px, 197.px, ::keepColour)
                    Spacer(Modifier.height(14.px))
                    HexText(argb, ::enterHex) { setArgb(it, false) }
                }
            }
            }
            val sliders: @Composable () -> Unit = {
            if (tab == 0) {
                SliderRow(hsva.s, listOf(Hsva(hsva.h, 0f, hsva.v, 1f).opaque(), Hsva(hsva.h, 1f, hsva.v, 1f).opaque()), false, "${(hsva.s * 100).roundToInt()}%", { setHsva(hsva.copy(s = it)) }, end, 100f, "%") {
                    PanelIcon(PanelIcons.Saturation, Idle, size = 19.dp)
                }
                SliderRow(hsva.v, listOf(Color.Black, Hsva(hsva.h, hsva.s, 1f, 1f).opaque()), false, "${(hsva.v * 100).roundToInt()}%", { setHsva(hsva.copy(v = it)) }, end, 100f, "%") {
                    PanelIcon(PanelIcons.Brightness, Idle, size = 19.dp)
                }
                SliderRow(hsva.a, alphaTrack(hsva.opaque()), true, "${(hsva.a * 100).roundToInt()}%", { setHsva(hsva.copy(a = it)) }, end, 100f, "%") {
                    PanelIcon(PanelIcons.Opacity, Idle, size = 19.dp)
                }
            } else {
                for ((i, name) in listOf("R", "G", "B").withIndex()) {
                    val shift = 16 - 8 * i
                    val value = (argb shr shift) and 255
                    val low = (argb or (255 shl 24)) and (255 shl shift).inv()
                    SliderRow(
                        value / 255f, listOf(Color(low), Color(low or (255 shl shift))), false, "$value",
                        { setArgb((argb and (255 shl shift).inv()) or ((it * 255f).roundToInt() shl shift), true) }, end, 255f,
                    ) { Text(name, color = Idle, fontSize = 20.sp) }
                }
                SliderRow((argb ushr 24) / 255f, alphaTrack(Color(argb or (255 shl 24))), true, "${argb ushr 24}", { setArgb((argb and 0xFFFFFF) or ((it * 255f).roundToInt() shl 24), true) }, end, 255f) {
                    PanelIcon(PanelIcons.Opacity, Idle, size = 19.dp)
                }
            }
            }
            val palette: @Composable () -> Unit = {
            val gridGap = if (deskLayout) 16.dp else 0.dp
            Box(Modifier.fillMaxWidth().height(315.px + gridGap).background(GridBg)) {
                PaletteChip(palettes.chosen, Am.OnDark, Modifier.offset(12.px, 16.px + gridGap / 2).size(190.px, 150.px), stacked = true) { library = true }
                Column(Modifier.offset(211.px, 5.px + gridGap / 2).size(658.px, 304.px).deskVerticalScroll().padding(5.px, 11.px), Arrangement.spacedBy(11.px)) {
                    palettes.swatches(saved).chunked(7).forEach { row ->
                        Row(Modifier.height(84.px), Arrangement.spacedBy(10.px)) {
                            row.forEach { swatch ->
                                Box(
                                    Modifier.size(84.px).clip(RoundedCornerShape(5.dp)).background(Color(swatch or 0xFF000000.toInt()))
                                        .buttonLabel(colourText(swatch or 0xFF000000.toInt())).clickable { setArgb((argb and 0xFF000000.toInt()) or swatch, false) },
                                )
                            }
                        }
                    }
                }
            }            }
            if (wide) Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight(), content = wheel)
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                    sliders()
                    palette()
                }
            } else {
                wheel()
                sliders()
                palette()
            }

        } }
        Swap(keypad, Modifier.fillMaxSize(), rise = 0.dp) { keypad?.let { ValueKeypad(it, { keypad = null }, Modifier.fillMaxSize()) } }
    }
}

private fun alphaTrack(colour: Color) = listOf(colour.copy(alpha = 0f), colour)

@Composable
private fun TopTab(icon: ImageVector, description: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.fillMaxHeight().clickable(onClick = onClick), Alignment.Center) { PanelIcon(icon, if (active) Am.Accent else Idle, size = 27.dp, description = description); HoldName(description) }
}

@Composable
private fun Wheel(hsva: Hsva, start: Int, argb: Int, onChange: (Hsva) -> Unit, onEnd: () -> Unit, onHex: () -> Unit, onTyped: (Int) -> Unit, onSave: () -> Unit, onSample: (() -> Unit)? = null) {
    val u = with(LocalDensity.current) { 1.px.toPx() }
    Box(Modifier.size(WHEEL.px)) {
        Canvas(Modifier.fillMaxSize()) {
            val centre = Offset(size.width / 2f, size.height / 2f)
            val hues = List(13) { Color(app.absentmotion.platform.Color.HSVToColor(floatArrayOf(it * 30f % 360f, 1f, 1f))) }
            drawCircle(Brush.sweepGradient(hues, centre), RING_MID * u, centre, style = Stroke(RING_THICK * u))
            for (i in 0 until 12) {
                val angle = Math.toRadians(i * 30.0)
                val dir = Offset(cos(angle).toFloat(), sin(angle).toFloat())
                drawLine(hues[i], centre + dir * (TICK_FROM * u), centre + dir * (TICK_TO * u), 3 * u)
            }
            val angle = Math.toRadians(hsva.h.toDouble())
            val knob = centre + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (RING_MID * u)
            drawCircle(Color.White, HUE_KNOB * u, knob)
            drawCircle(Color(app.absentmotion.platform.Color.HSVToColor(floatArrayOf(hsva.h % 360f, 1f, 1f))), (HUE_KNOB - 8) * u, knob)
        }
        val latestHsva by rememberUpdatedState(hsva)
        val latestOnChange by rememberUpdatedState(onChange)
        RelativeRingDrag(
            Modifier.fillMaxSize(),
            centre = Offset(WHEEL / 2f * u, WHEEL / 2f * u),
            hue = { latestHsva.h },
            onEnd = onEnd,
            accept = { hypot(it.x - WHEEL / 2f * u, it.y - WHEEL / 2f * u) >= 380f * u },
            minRadius = 8f * u,
        ) { nextHue ->
            latestOnChange(latestHsva.copy(h = nextHue))
        }
        val hue = (hsva.h.roundToInt() % 360).toFloat()
        TypedValue(KeypadField("", hue, "°", 0f, 360f), Modifier.offset(0.dp, 189.px).fillMaxWidth().wrapContentWidth(), onDone = { if (it != hue) { onChange(hsva.copy(h = it % 360f)); onEnd() } }) {
            Text("${hsva.h.roundToInt() % 360}°", color = Am.OnDark, fontSize = 30.sp, textAlign = TextAlign.Center)
        }
        Box(Modifier.offset(((WHEEL - 197) / 2).px, 405.px)) { ColourCard(start, argb, 197.px, 141.px, onSave) }
        Box(Modifier.offset(0.dp, 560.px)) { HexText(argb, onHex, onTyped) }
        if (onSample != null) {
            val description = stringResource(R.string.a11y_eyedropper)
            Box(Modifier.align(Alignment.TopStart).size(150.px).clip(RoundedCornerShape(30.px)).background(Am.PanelInset).semantics { contentDescription = description }.clickable(onClick = onSample), Alignment.Center) {
                PanelIcon(PanelIcons.Eyedropper, Am.OnDark, size = 27.dp)
                HoldName(description)
            }
        }
    }
}

@Composable
private fun ColourCard(start: Int, now: Int, width: Dp, height: Dp, onSave: () -> Unit) {
    Box(Modifier.size(width, height).clip(RoundedCornerShape(20.px)).buttonLabel(stringResource(R.string.palette_add)).clickable(onClick = onSave)) {
        Canvas(Modifier.matchParentSize()) { drawColourCard(start, now, 1.px.toPx()) }
        HoldName(stringResource(R.string.palette_add))
    }
}

@Composable
private fun HexText(argb: Int, onKeypad: () -> Unit, onColour: (Int) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    val keys = app.absentmotion.ui.adaptive.DeskLayout.keys
    Box(Modifier.fillMaxWidth().height(57.px).typeOnDoubleTap { if (keys) typing = true else onKeypad() }, Alignment.Center) {
        if (typing) HexField(colourText(argb).substringBefore(' '), argb, TextStyle(color = Am.OnDark, fontSize = 15.sp), Modifier.width(120.dp), onColour) { typing = false }
        else Text(colourText(argb), color = Am.OnDark, fontSize = 15.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun SliderRow(
    value: Float, track: List<Color>, checkered: Boolean, text: String, onChange: (Float) -> Unit, onEnd: () -> Unit, scale: Float, unit: String = "", label: @Composable () -> Unit,
) {
    val u = with(LocalDensity.current) { 1.px.toPx() }
    Box(Modifier.fillMaxWidth().height(124.px)) {
        Box(Modifier.width(140.px).fillMaxHeight(), Alignment.Center) { label() }
        Box(Modifier.offset(163.px, 0.dp).size(754.px, 124.px)) {
            Canvas(Modifier.fillMaxSize()) { drawSliderRow(value, track, checkered, u) }
            DragArea(Modifier.fillMaxSize().sliderSemantics(value, 0f..1f) { onChange(it); onEnd() }, onEnd) { p -> onChange(((p.x - SLIDER_PAD * u) / (SLIDER_SPAN * u)).coerceIn(0f, 1f)) }
        }
        Box(Modifier.offset(932.px, 0.dp).size(138.px, 124.px), Alignment.CenterEnd) {
            val shown = (value * scale).roundToInt().toFloat()
            TypedValue(KeypadField("", shown, unit, 0f, scale), onDone = { if (it != shown) { onChange(it / scale); onEnd() } }) {
                Text(text, Modifier.padding(end = 9.px), color = Am.OnDark, fontSize = 16.sp, maxLines = 1, softWrap = false)
            }
        }
    }
}

internal fun DrawScope.drawColourCard(start: Int, now: Int, u: Float) {
    val half = size.width / 2f
    clipPath(Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(20 * u))) }) {
        checker(Offset.Zero, size, 20 * u)
        drawRect(Color(start), Offset.Zero, Size(half, size.height))
        drawRect(Color(now), Offset(half, 0f), Size(half, size.height))
    }
}

internal fun DrawScope.drawSliderRow(value: Float, track: List<Color>, checkered: Boolean, u: Float) {
    val left = SLIDER_PAD * u
    val top = (size.height - 34 * u) / 2f
    val bar = Size(SLIDER_SPAN * u, 34 * u)
    clipPath(Path().apply { addRoundRect(RoundRect(left, top, left + bar.width, top + bar.height, CornerRadius(17 * u))) }) {
        if (checkered) checker(Offset(left, top), bar, 17 * u)
        drawRect(Brush.horizontalGradient(track, left, left + bar.width), Offset(left, top), bar)
    }
    drawCircle(Color.White, 35 * u, Offset(left + value.coerceIn(0f, 1f) * bar.width, size.height / 2f))
}

internal fun DrawScope.checker(at: Offset, area: Size, cell: Float) {
    drawRect(Color(0xFFCCCCCC), at, area)
    for (row in 0..(area.height / cell).toInt()) for (col in 0..(area.width / cell).toInt()) {
        if ((row + col) % 2 == 1) drawRect(Color(0xFF888888), at + Offset(col * cell, row * cell), Size(cell, cell))
    }
}

@Composable
internal fun EyedropperLoupe(state: EditorState, modifier: Modifier = Modifier) {
    if (state.eyedropper == null) return
    BackHandler(enabled = state.eyedropperDone != null) { state.eyedropperDone?.invoke() }
    val picker = remember(state) { PixelPicker(state) }
    Canvas(modifier.onSizeChanged { picker.box = it }.pointerInput(picker) { eyedropperGestures(picker) }) { drawLoupe(picker.at) }
}

internal class PixelPicker(private val state: EditorState) {
    var box by mutableStateOf(IntSize.Zero)
    private var moved by mutableStateOf<Offset?>(null)
    private var asked = 0
    private var answered = 0
    private var open = 0
    val at: Offset get() = moved ?: Offset(box.width / 2f, box.height / 2f)

    fun move(by: Offset) { moved = (at + by).let { Offset(it.x.coerceIn(0f, box.width.toFloat()), it.y.coerceIn(0f, box.height.toFloat())) } }

    fun sample(last: Boolean) {
        if (box.width == 0 || box.height == 0 || (open > 0 && !last)) {
            if (last) state.endGesture()
            return
        }
        val seq = ++asked
        val target = state.eyedropper
        open++
        readPreviewPixel(state.previewSurface, at.x / box.width, at.y / box.height) { colour ->
            open = (open - 1).coerceAtLeast(0)
            if (colour != null && seq > answered && state.eyedropper === target) {
                answered = seq
                target?.invoke(colour)
            }
            if (last && state.eyedropper === target) { state.endGesture(); state.eyedropperDone?.invoke() }
        }
    }
}

internal suspend fun PointerInputScope.eyedropperGestures(picker: PixelPicker) = awaitEachGesture {
    val down = awaitFirstDown()
    down.consume()
    drag(down.id) { change ->
        picker.move(change.positionChange())
        change.consume()
        picker.sample(false)
    }
    picker.sample(true)
}

internal fun DrawScope.drawLoupe(c: Offset) {
    val u = 1.dp.toPx()
    val under = Color.Black.copy(alpha = 0.5f)
    drawCircle(under, 23 * u, c, style = Stroke(3f * u))
    drawLine(under, c - Offset(6 * u, 0f), c + Offset(6 * u, 0f), 2.5f * u)
    drawLine(under, c - Offset(0f, 6 * u), c + Offset(0f, 6 * u), 2.5f * u)
    drawCircle(Color.White.copy(alpha = 0.9f), 23 * u, c, style = Stroke(1.5f * u))
    drawLine(Color.White, c - Offset(5 * u, 0f), c + Offset(5 * u, 0f), 1 * u)
    drawLine(Color.White, c - Offset(0f, 5 * u), c + Offset(0f, 5 * u), 1 * u)
}
