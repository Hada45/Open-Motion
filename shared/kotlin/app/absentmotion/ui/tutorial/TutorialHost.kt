package app.absentmotion.ui.tutorial

import android.content.ContentResolver
import app.absentmotion.ui.AppDialog
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.library.AppSettings
import app.absentmotion.platform.sheetDialogProperties
import app.absentmotion.ui.adaptive.AdaptiveWindow
import app.absentmotion.ui.adaptive.adaptiveWindowIsWide
import app.absentmotion.library.ProjectStore
import app.absentmotion.platform.BackHandler
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.editor.TextIcons
import app.absentmotion.ui.home.CardGap
import app.absentmotion.ui.home.LinkRow
import app.absentmotion.ui.theme.Am
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import app.absentmotion.ui.HoldName
import androidx.annotation.StringRes
import app.absentmotion.ui.home.DialogPill

@Composable
fun TutorialHost(
    editor: EditorState?,
    store: ProjectStore,
    settings: AppSettings,
    homeFree: Boolean,
    onOpen: (String) -> Unit,
    onCloseEditor: () -> Unit,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(editor)
    val open by rememberUpdatedState(onOpen)
    val closeEditor by rememberUpdatedState(onCloseEditor)
    val changed by rememberUpdatedState(onChanged)
    val flow = remember(store, settings) { TourFlow(store, settings, context, scope, { current }, { open(it) }, { closeEditor() }, { changed() }) }

    LaunchedEffect(Unit) { snapshotFlow { Tutorial.request }.collect { if (it != null) flow.answer() } }
    LaunchedEffect(flow.afterClose, editor == null) { flow.settleClose(editor != null) }
    LaunchedEffect(flow.replaced, editor?.projectId) { flow.settleReplaced(editor?.projectId) }
    LaunchedEffect(flow.deleting, editor == null) { flow.settleDeleting(editor != null) }

    val tour = Tutorial.tour
    when (flow.stage(editor, homeFree)) {
        TourStage.Run -> if (tour != null && editor != null) TourRunner(tour, editor, settings, onFinished = flow::finish, onExit = flow::askExit)
        TourStage.Paused -> PausedBanner(onContinue = flow::continueTour, onExit = flow::askExit)
        TourStage.Offer -> OfferDialog(onStart = flow::offerStart, onLater = flow::offerLater, onNever = flow::offerNever)
        TourStage.None -> Unit
    }

    val dark = editor != null
    flow.switchTo?.let {
        Question(dark, R.string.tutorial_switch_title, R.string.tutorial_switch_body, R.string.tutorial_switch_yes, R.string.cancel,
            onYes = flow::switchYes, onNo = flow::switchNo)
    }
    if (flow.exitAsk) Question(dark, R.string.tutorial_exit_title, R.string.tutorial_exit_body, R.string.tutorial_exit_leave, R.string.tutorial_exit_stay,
        onYes = flow::leave, onNo = flow::stay)
    flow.deleteAsk?.let {
        Question(dark, R.string.tutorial_delete_title, R.string.tutorial_delete_body, R.string.delete, R.string.tutorial_delete_keep,
            onYes = flow::deleteYes, onNo = flow::deleteKeep)
    }
}

@Composable
private fun TourRunner(tour: Tour, editor: EditorState, settings: AppSettings, onFinished: () -> Unit, onExit: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val finished by rememberUpdatedState(onFinished)
    val driver = remember(tour, editor) { TourDriver(tour, editor, TourHands(context, editor), settings, scope) { finished() } }
    val view = driver.view
    var collapsed by remember(view.number) { mutableStateOf(false) }

    LaunchedEffect(driver) { snapshotFlow { driver.facts() }.collect { driver.feed(it) } }
    DisposableEffect(driver, context) {
        val link = GripLink.activityOf(context)?.window?.let { GripLink.attach(it, driver.watch) }
        onDispose {
            link?.release()
            driver.watch.interrupt()
        }
    }
    DisposableEffect(driver) {
        val listener: (Boolean) -> Unit = { driver.pickerClosed(it) }
        Tutorial.listener = listener
        onDispose { if (Tutorial.listener === listener) Tutorial.listener = null }
    }

    var frame by remember { mutableStateOf<Area?>(null) }
    val desktop = app.absentmotion.platform.PlatformFeatures.desktop
    val spot = TourMarks(view, frame, desktop)
    SideEffect { Tutorial.shut = spot.shut }
    DisposableEffect(driver) { onDispose { Tutorial.shut = null } }
    BackHandler(enabled = !spot.passBack && !desktop, onBack = onExit)
    Box(Modifier.fillMaxSize().onGloballyPositioned { c -> c.positionInWindow().let { frame = Area(it.x, it.y, it.x + c.size.width, it.y + c.size.height) } }) {
        if (!view.free) InputGate(frame, spot.blocked)
        Spotlight(
            frame, spot.holes, spot.marked, spot.denied, spot.cardHole, dim = spot.dim,
            soft = spot.soft, centred = view.step.centred, reduced = rememberReducedMotion(),
        ) {
            ScaledFonts {
                if (collapsed) Pill(view) { collapsed = false }
                else CoachCard(view, onCollapse = { collapsed = true }, onExit = onExit, onNext = driver::next, onDoIt = driver::doIt)
            }
        }
    }
}

@Composable
private fun rememberReducedMotion(): Boolean {
    if (app.absentmotion.platform.PlatformFeatures.desktop) return false
    val resolver = LocalContext.current.contentResolver
    var reduced by remember(resolver) { mutableStateOf(motionIsOff(resolver)) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = motionIsOff(resolver)
            }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return reduced
}

private fun motionIsOff(resolver: ContentResolver) = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

@Composable
private fun ScaledFonts(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val scale = Tutorial.fontScale ?: LocalConfiguration.current.fontScale
    CompositionLocalProvider(LocalDensity provides Density(density.density, scale.coerceIn(0.85f, 2f)), content = content)
}

@Composable
private fun Spotlight(
    frame: Area?, holes: List<Area>, marks: List<Mark>, denied: List<Area>, cardHole: Area?,
    dim: Boolean, soft: Boolean, centred: Boolean, reduced: Boolean, card: @Composable () -> Unit,
) {
    val insets = WindowInsets.safeDrawing
    val accent = Am.Accent
    val limit = with(LocalDensity.current) { TAP_LIMIT.toPx() }
    val tap = Guide.tapTarget(marks, limit)
    val flight = rememberPointerFlight(Guide.pointerAt(tap, frame != null), reduced)
    val phase = if (reduced || marks.isEmpty() && tap == null) null else rememberInfiniteTransition(label = "tutorial-guide").animateFloat(0f, 1f, infiniteRepeatable(tween(PULSE_MS, easing = LinearEasing)), label = "pulse")
    val ox = frame?.left ?: 0f
    val oy = frame?.top ?: 0f
    val local = cardHole?.let { Area(it.left - ox, it.top - oy, it.right - ox, it.bottom - oy) }
    val desktop = app.absentmotion.platform.PlatformFeatures.desktop
    val pointerTarget = marks.firstOrNull()?.area?.let { Rect(it.left - ox, it.top - oy, it.right - ox, it.bottom - oy) }
    val cardColor = Am.Field
    val cardLine = Am.Line
    var cardBounds by remember { mutableStateOf(Rect.Zero) }
    Layout(
        content = {
            if (desktop) Box(Modifier.onGloballyPositioned { cardBounds = it.boundsInParent() }) { card() }
            else card()
        },
        modifier = Modifier.fillMaxSize().drawBehind {
            val corner = CornerRadius(6.dp.toPx())
            fun rect(a: Area) = androidx.compose.ui.geometry.RoundRect(a.left - ox, a.top - oy, a.right - ox, a.bottom - oy, corner)
            if (dim) {
                val path = Path().apply { holes.forEach { addRoundRect(rect(it)) } }
                clipPath(path, ClipOp.Difference) { drawRect(if (soft) SCRIM_SOFT else SCRIM) }
                denied.forEach { drawRect(SCRIM, Offset(it.left - ox, it.top - oy), Size(it.width, it.height)) }
            }
            val t = phase?.value ?: 0f
            val glow = if (phase == null) 0.16f else 0.05f + 0.2f * (0.5f - 0.5f * cos(2f * PI.toFloat() * t))
            marks.forEachIndexed { i, mark ->
                val r = rect(mark.area)
                drawRoundRect(RED.copy(alpha = glow), Offset(r.left, r.top), Size(r.width, r.height), corner)
                drawRoundRect(RED.copy(alpha = (glow * 2.5f).coerceAtMost(0.7f)), Offset(r.left, r.top), Size(r.width, r.height), corner, style = Stroke(1.5.dp.toPx()))
                if (Guide.accented(marks, i)) drawRoundRect(accent, Offset(r.left, r.top), Size(r.width, r.height), corner, style = Stroke(2.5.dp.toPx()))
            }
            if (tap != null && phase != null && Guide.rings(tap)) {
                val first = tap.area
                for (lag in floatArrayOf(0f, 0.5f)) {
                    val u = (t + lag) % 1f
                    val grow = 4.dp.toPx() + 16.dp.toPx() * u
                    drawRoundRect(RED.copy(alpha = 0.9f * (1f - u)), Offset(first.left - ox - grow, first.top - oy - grow), Size(first.width + grow * 2, first.height + grow * 2), CornerRadius(8.dp.toPx() + grow), style = Stroke(3.dp.toPx()))
                }
            }
            val seen = flight.alpha.value
            if (seen > 0.01f) {
                val centre = Guide.inFrame(flight.position.value, frame)
                if (phase != null) {
                    val press = (t * 1.5f) % 1f
                    drawCircle(Color.White.copy(alpha = 0.35f * (1f - press) * seen), 8.dp.toPx() + 12.dp.toPx() * press, centre)
                    drawCircle(Color.White.copy(alpha = 0.8f * (1f - press) * seen), 8.dp.toPx() + 12.dp.toPx() * press, centre, style = Stroke(2.dp.toPx()))
                }
                drawCircle(Color.White.copy(alpha = 0.9f * seen), 5.dp.toPx(), centre)
            }
            if (desktop && pointerTarget != null && !cardBounds.isEmpty) drawCardPointer(cardBounds, pointerTarget, cardColor, cardLine)
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val margin = 12.dp.toPx()
        val area = Area(
            insets.getLeft(this, layoutDirection) + margin, insets.getTop(this) + margin,
            width - insets.getRight(this, layoutDirection) - margin, height - insets.getBottom(this) - margin,
        )
        val hole = local?.grown(6.dp.toPx())?.clampedTo(Area(0f, 0f, width, height))
        val (region, side) = CardPlacement.region(area, hole, 8.dp.toPx(), 260.dp.toPx(), 150.dp.toPx(), preferBeside = desktop)
        val cardWidth = minOf(region.width, 420.dp.toPx()).roundToInt().coerceAtLeast(0)
        val placeable = measurables.first().measure(Constraints(maxWidth = cardWidth, maxHeight = region.height.roundToInt().coerceAtLeast(0)))
        val (x, y) = CardPlacement.position(region, side, hole, placeable.width.toFloat(), placeable.height.toFloat(), centred)
        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(x.roundToInt(), y.roundToInt()) }
    }
}

private fun DrawScope.drawCardPointer(card: Rect, target: Rect, fill: Color, line: Color) {
    val length = 8.dp.toPx()
    val inset = 16.dp.toPx()
    if (card.width <= 2 * inset || card.height <= 2 * inset) return
    val x = target.center.x.coerceIn(card.left + inset, card.right - inset)
    val y = target.center.y.coerceIn(card.top + inset, card.bottom - inset)
    val (base, along, tip) = when {
        target.bottom <= card.top -> Triple(Offset(x, card.top), Offset(length, 0f), Offset(x, card.top - length))
        target.top >= card.bottom -> Triple(Offset(x, card.bottom), Offset(length, 0f), Offset(x, card.bottom + length))
        target.right <= card.left -> Triple(Offset(card.left, y), Offset(0f, length), Offset(card.left - length, y))
        target.left >= card.right -> Triple(Offset(card.right, y), Offset(0f, length), Offset(card.right + length, y))
        else -> return
    }
    val arrow = Path().apply {
        moveTo(base.x - along.x, base.y - along.y)
        lineTo(tip.x, tip.y)
        lineTo(base.x + along.x, base.y + along.y)
    }
    drawPath(arrow, fill)
    drawPath(arrow, line, style = Stroke(1.dp.toPx()))
}

@Composable
private fun CoachCard(view: TourView, onCollapse: () -> Unit, onExit: () -> Unit, onNext: () -> Unit, onDoIt: () -> Unit) {
    val step = view.step
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().shadow(10.dp, shape).clip(shape).background(Am.Field).border(1.dp, Am.Line, shape)
            .pointerInput(Unit) {}.padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tutorial_step_count, view.number, view.count), Modifier.weight(1f), color = Am.OnDarkDim, fontSize = 12.sp, maxLines = 1)
            CardIcon(TextIcons.Down, stringResource(R.string.tutorial_hide), onCollapse)
            CardIcon(ChromeIcons.Close, stringResource(R.string.tutorial_exit), onExit)
        }
        Column(Modifier.padding(end = 10.dp)) {
            Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Am.Line)) {
                Box(Modifier.fillMaxWidth(view.number.toFloat() / view.count).fillMaxHeight().background(Am.Accent))
            }
            Column(Modifier.padding(top = 10.dp).weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                view.note?.let { Text(stringResource(it), Modifier.padding(bottom = 4.dp), color = Am.Accent, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium) }
                Text(stringResource(step.title), Modifier.semantics { heading() }, color = Am.OnDark, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(step.body), Modifier.padding(top = 4.dp), color = Am.OnDark, fontSize = 15.sp, lineHeight = 21.sp)
                view.hint?.let { Text(stringResource(it), Modifier.padding(top = 6.dp), color = Am.Accent, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (view.canDoIt) {
                    CardButton(stringResource(R.string.tutorial_skip_step), filled = false, Modifier.weight(1f), onNext)
                    CardButton(stringResource(R.string.tutorial_do_it), filled = true, Modifier.weight(1f), onDoIt)
                } else {
                    Spacer(Modifier.weight(1f))
                    CardButton(stringResource(if (view.last) R.string.tutorial_finish else R.string.tutorial_next), filled = true, Modifier.weight(1f), onNext)
                }
            }
        }
    }
}

@Composable
private fun Pill(view: TourView, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val label = stringResource(R.string.tutorial_pill, view.number, view.count)
    Row(
        Modifier.shadow(8.dp, shape).clip(shape).background(Am.Field).border(1.dp, Am.Accent, shape)
            .clickable(onClickLabel = stringResource(R.string.tutorial_show), role = Role.Button, onClick = onOpen).heightIn(min = 44.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Am.OnDark, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Icon(TextIcons.Up, null, Modifier.padding(start = 6.dp).size(18.dp), tint = Am.Accent)
    }
}

@Composable
private fun CardIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).clickable(onClick = onClick, role = Role.Button, onClickLabel = label), Alignment.Center) {
        Icon(icon, label, Modifier.size(20.dp), tint = Am.OnDark)
        HoldName(label)
    }
}

@Composable
private fun CardButton(label: String, filled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier.heightIn(min = 44.dp).clip(shape).then(if (filled) Modifier.background(Am.Accent) else Modifier.border(1.dp, Am.Line, shape))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
        Alignment.Center,
    ) {
        Text(label, color = if (filled) Am.OnAccent else Am.OnDark, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

@Composable
private fun PausedBanner(onContinue: () -> Unit, onExit: () -> Unit) {
    Box(Modifier.fillMaxSize().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 104.dp), Alignment.BottomCenter) {
        ScaledFonts {
            val shape = RoundedCornerShape(14.dp)
            Row(
                Modifier.widthIn(max = 480.dp).fillMaxWidth().shadow(8.dp, shape).clip(shape).background(Am.Card).border(1.dp, Am.HomeLine, shape)
                    .pointerInput(Unit) {}.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.tutorial_paused), Modifier.weight(1f), color = Am.HomeInk, fontSize = 15.sp, lineHeight = 20.sp)
                DialogPill(stringResource(R.string.tutorial_paused_exit), Modifier.padding(start = 8.dp), primary = false, onClick = onExit)
                DialogPill(stringResource(R.string.tutorial_paused_continue), Modifier.padding(start = 8.dp), onClick = onContinue)
            }
        }
    }
}

@Composable
internal fun OfferDialog(onStart: () -> Unit, onLater: () -> Unit, onNever: () -> Unit) {
    if (adaptiveWindowIsWide()) {
        Dialog(onLater, sheetDialogProperties()) {
            AdaptiveWindow(900.dp, 380.dp, onDismiss = onLater) {
                ScaledFonts {
                    Row(Modifier.fillMaxSize().background(Am.Card).padding(24.dp), horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            Text(stringResource(R.string.tutorial_offer_title), Modifier.semantics { heading() }, color = Am.Navy, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
                            Text(stringResource(R.string.tutorial_offer_body), Modifier.padding(top = 8.dp), color = Am.HomeInk, fontSize = 15.sp, lineHeight = 21.sp)
                        }
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            OfferActions(onStart, onLater, onNever)
                        }
                    }
                }
            }
        }
        return
    }
    Dialog(onDismissRequest = onLater) {
        ScaledFonts {
            val shape = RoundedCornerShape(18.dp)
            Column(Modifier.padding(horizontal = 16.dp).widthIn(max = 420.dp).clip(shape).background(Am.Card).verticalScroll(rememberScrollState()).padding(20.dp)) {
                Text(stringResource(R.string.tutorial_offer_title), Modifier.semantics { heading() }, color = Am.Navy, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.tutorial_offer_body), Modifier.padding(top = 8.dp, bottom = 18.dp), color = Am.HomeInk, fontSize = 15.sp, lineHeight = 21.sp)
                OfferActions(onStart, onLater, onNever)
            }
        }
    }
}

@Composable
private fun OfferActions(onStart: () -> Unit, onLater: () -> Unit, onNever: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(Am.Navy).clickable(role = Role.Button, onClick = onStart).padding(10.dp), Alignment.Center) {
        Text(stringResource(R.string.tutorial_offer_start), color = Am.OnNavy, fontSize = 16.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    }
    Spacer(Modifier.height(6.dp))
    OfferLink(stringResource(R.string.tutorial_offer_later), onLater)
    OfferLink(stringResource(R.string.tutorial_offer_never), onNever)
}

@Composable
private fun OfferLink(label: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).padding(8.dp), Alignment.Center) {
        Text(label, color = Am.Navy, fontSize = 15.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Question(dark: Boolean, title: Int, body: Int, yes: Int, no: Int, onYes: () -> Unit, onNo: () -> Unit) {
    val ink = if (dark) Am.OnDark else Am.HomeInk
    AppDialog(
        onDismissRequest = onNo,
        title = { Text(stringResource(title), color = ink) },
        text = { Text(stringResource(body), color = ink) },
        confirmButton = { DialogPill(stringResource(yes), onClick = onYes) },
        dismissButton = { DialogPill(stringResource(no), primary = false, editor = dark, onClick = onNo) },
        containerColor = if (dark) Am.Field else Am.Card,
    )
}

@Composable
fun TutorialRows(settings: AppSettings) {
    var picking by remember { mutableStateOf(false) }
    LinkRow(stringResource(R.string.tutorials_title)) { picking = true }
    if (picking) TutorialPicker(settings) { picking = false }
}

@StringRes internal fun courseTitle(course: String): Int = when (course) {
    Tutorial.KEYFRAMES -> R.string.tutorial_course_keyframes
    Tutorial.SHAKES -> R.string.tutorial_course_shakes
    else -> R.string.tutorial_course_basics
}

@StringRes internal fun courseAbout(course: String): Int = when (course) {
    Tutorial.KEYFRAMES -> R.string.tutorial_course_keyframes_about
    Tutorial.SHAKES -> R.string.tutorial_course_shakes_about
    else -> R.string.tutorial_course_basics_about
}

@Composable
fun TutorialPicker(settings: AppSettings, onClose: () -> Unit) {
    AppDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.tutorials_title), color = Am.Navy) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (settings.tutorialStep != null) DialogPill(stringResource(R.string.tutorial_settings_continue), Modifier.fillMaxWidth()) { onClose(); Tutorial.start(resume = true) }
                Tutorial.courses.forEach { course ->
                    CourseChoice(stringResource(courseTitle(course)), stringResource(courseAbout(course))) { onClose(); Tutorial.start(resume = false, course = course) }
                }
            }
        },
        confirmButton = { DialogPill(stringResource(R.string.cancel), primary = false, onClick = onClose) },
        containerColor = Am.Card,
    )
}

@Composable
private fun CourseChoice(title: String, about: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).border(1.5.dp, Am.HomeLine, shape).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(title, color = Am.Navy, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(about, Modifier.padding(top = 2.dp), color = Am.HomeDim, fontSize = 13.sp, lineHeight = 17.sp)
    }
}

private val SCRIM = Color.Black.copy(alpha = 0.55f)
private val SCRIM_SOFT = Color.Black.copy(alpha = 0.3f)
private val RED = Color(0xFFFF3B30)
private const val PULSE_MS = 1600
private val TAP_LIMIT = 140.dp
