package app.absentmotion.ui.onboarding

import app.absentmotion.engine.EngineThread
import app.absentmotion.export.sizeLabel
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.absentmotion.R
import app.absentmotion.export.Codec
import app.absentmotion.i18n.AppLanguage
import app.absentmotion.i18n.applyLanguage
import app.absentmotion.i18n.currentLanguage
import app.absentmotion.library.AppSettings
import app.absentmotion.platform.BackHandler
import app.absentmotion.platform.DialogStatusBarIcons
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.sheetDialogProperties
import app.absentmotion.ui.adaptive.AdaptiveSpace
import app.absentmotion.ui.adaptive.LocalAdaptiveSpace
import app.absentmotion.ui.adaptive.WideFrom
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.editor.PhoneScreen
import app.absentmotion.ui.home.HomeIcons
import app.absentmotion.ui.home.RefSwitch
import app.absentmotion.ui.home.TitleBar
import app.absentmotion.ui.home.handCursor
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Motion
import app.absentmotion.ui.theme.Swap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale
import androidx.compose.foundation.layout.aspectRatio

const val ONBOARDING_LANGUAGE_CHOSEN = 1
const val ONBOARDING_DONE = 2

enum class OnboardingStep { Language, Look, Check }

data class FirstRun(val step: OnboardingStep) {
    companion object {
        fun start(stored: Int, lookChosen: Boolean = true): OnboardingStep? = when {
            stored >= ONBOARDING_DONE -> null
            stored >= ONBOARDING_LANGUAGE_CHOSEN -> if (lookChosen) OnboardingStep.Check else OnboardingStep.Look
            else -> OnboardingStep.Language
        }

        fun of(settings: AppSettings, forced: String?): FirstRun? {
            if (forced != null) settings.onboarding = when (forced) {
                "done" -> ONBOARDING_DONE
                "check" -> ONBOARDING_LANGUAGE_CHOSEN
                else -> 0
            }
            if (forced == "done") settings.lookChosen = true
            val step = start(settings.onboarding, settings.lookChosen) ?: (if (settings.lookChosen) return null else OnboardingStep.Look)
            return FirstRun(step)
        }
    }
}

@Composable
fun Onboarding(settings: AppSettings, first: FirstRun, engine: () -> EngineThread, includeCheck: Boolean = true, onDone: () -> Unit) {
    val context = LocalContext.current
    var step by rememberSaveable { mutableStateOf(if (!includeCheck && first.step == OnboardingStep.Check) OnboardingStep.Look else first.step) }
    val scope = rememberCoroutineScope()
    val shown = remember { Animatable(1f) }
    BackHandler(step == OnboardingStep.Check || step == OnboardingStep.Look && settings.onboarding < ONBOARDING_DONE) {
        step = if (step == OnboardingStep.Check) OnboardingStep.Look else OnboardingStep.Language
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Am.HomeBg).systemBarsPadding(), contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth > maxHeight && maxWidth >= WideFrom
        val width = minOf(maxWidth, if (wide) 1100.dp else 560.dp)
        val height = maxHeight
        Box(Modifier.width(width).fillMaxSize().graphicsLayer { alpha = shown.value }) {
            CompositionLocalProvider(LocalAdaptiveSpace provides if (wide) AdaptiveSpace(width, height) else null) {
                StepSwap(step) { when (step) {
                    OnboardingStep.Language -> LanguageStep { language ->
                        scope.launch {
                            if (android.os.Build.VERSION.SDK_INT < 33 && language != currentLanguage(context)) shown.animateTo(0f, Motion.exit())
                            settings.onboarding = ONBOARDING_LANGUAGE_CHOSEN
                            step = if (settings.lookChosen && includeCheck) OnboardingStep.Check else OnboardingStep.Look
                            applyLanguage(context, language)
                        }
                    }
                    OnboardingStep.Look -> LookStep(settings) {
                        when {
                            settings.onboarding >= ONBOARDING_DONE -> onDone()
                            !includeCheck -> {
                                settings.onboarding = ONBOARDING_DONE
                                onDone()
                            }
                            else -> step = OnboardingStep.Check
                        }
                    }
                    OnboardingStep.Check -> CheckStep(settings, engine) {
                        settings.chooseUpdates(settings.checkUpdates)
                        settings.onboarding = ONBOARDING_DONE
                        onDone()
                    }
                } }
            }
        }
    }
}

@Composable
internal fun StepSwap(step: OnboardingStep, content: @Composable BoxScope.() -> Unit) {
    val last = remember { arrayOf(step) }
    val way = remember(step) { step.compareTo(last[0]).coerceIn(-1, 1).also { last[0] = step } }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Swap(step, Modifier.fillMaxSize(), rise = 0.dp, shift = 24.dp * if (rtl) -way else way, content = content)
}

@Composable
fun LookStep(settings: AppSettings, form: LookForm = lookForm(), onContinue: () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
    val footer: @Composable () -> Unit = {
        Footer {
            Text(
                stringResource(R.string.onboarding_language_later), Modifier.fillMaxWidth().padding(bottom = 10.dp),
                color = Am.HomeMid, fontSize = 13.sp, textAlign = TextAlign.Center,
            )
            FilledButton(stringResource(R.string.action_continue), enabled = true) {
                settings.lookChosen = true
                onContinue()
            }
        }
    }
    if (maxHeight < 440.dp && maxWidth > maxHeight) Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Heading(stringResource(R.string.theme_select), 16.dp)
            Spacer(Modifier.weight(1f))
            footer()
        }
        LookChoices(settings, Modifier.weight(1.3f).padding(16.dp), form)
    } else Column(Modifier.widthIn(max = 760.dp).fillMaxSize(), Arrangement.Center) {
        val rows = lookRows(this@BoxWithConstraints.maxWidth - 32.dp)
        Column(Modifier.weight(1f, fill = form == LookForm.Phone).then(if (rows) Modifier.verticalScroll(rememberScrollState()) else Modifier), Arrangement.Center) {
            Heading(stringResource(R.string.theme_select), 16.dp)
            LookChoices(settings, (if (rows) Modifier else Modifier.weight(1f, fill = false)).padding(horizontal = 16.dp, vertical = 18.dp), form)
        }
        footer()
    }
}

@Composable
private fun lookNames(): List<String> = listOf(stringResource(R.string.theme_system), stringResource(R.string.theme_light), stringResource(R.string.theme_dark))

@Composable
private fun widestWord(): Dp {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium)
    val words = lookNames().flatMap { it.split(' ') }.filter { it.first() < FirstScriptWithoutSpaces }
    return with(LocalDensity.current) { (words.maxOfOrNull { measurer.measure(it, style).size.width } ?: 1).toDp() }
}

@Composable
private fun lookRows(width: Dp): Boolean = width < 270.dp * LocalDensity.current.fontScale || (width - 36.dp) / 3 < widestWord() * 0.6f

internal fun lookForm(): LookForm = when {
    app.absentmotion.ui.adaptive.deskLayout -> LookForm.Computer
    app.absentmotion.ui.theme.Themes.device == "tablet" -> LookForm.Tablet
    else -> LookForm.Phone
}

@Composable
internal fun LookChoices(settings: AppSettings, modifier: Modifier = Modifier, form: LookForm = lookForm()) {
    val light = app.absentmotion.ui.theme.Palette.AbsentMotion
    val dark = app.absentmotion.ui.theme.Palette.Dark
    BoxWithConstraints(modifier) {
        val gap = if (form == LookForm.Phone) 12.dp else 18.dp
        val rows = lookRows(maxWidth)
        val size = if (rows) DpSize(96.dp, ((maxHeight - 32.dp) / 3).coerceIn(40.dp, 72.dp)) else {
            val width = minOf((maxWidth - gap * 2) / 3, ((maxHeight - 40.dp - 40.dp * LocalDensity.current.fontScale) * form.ratio).coerceAtLeast(40.dp))
            DpSize(width, width / form.ratio)
        }
        val names = lookNames()
        val room = if (rows) maxWidth - 144.dp else (maxWidth - gap * 2) / 3
        val fit = ((room - 1.dp) / widestWord()).coerceIn(0.4f, 1f)
        val letters = with(LocalDensity.current) { (15.sp.toDp() * fit).toSp() }
        val choices: @Composable (Modifier) -> Unit = { each ->
            LookChoice(settings, app.absentmotion.ui.theme.Themes.SYSTEM, names[0], each, size, rows, letters) { drawSystemLook(form, light, dark) }
            LookChoice(settings, "AbsentMotion", names[1], each, size, rows, letters) { drawLook(form, light) }
            LookChoice(settings, "Dark", names[2], each, size, rows, letters) { drawLook(form, dark) }
        }
        if (rows) Column(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(16.dp)) { choices(Modifier.fillMaxWidth()) }
        else Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(gap)) { choices(Modifier.weight(1f)) }
    }
}

private const val FirstScriptWithoutSpaces = '\u0E00'

private val PictureShape = RoundedCornerShape(12.dp)

private fun Modifier.pictureFrame(): Modifier = border(1.dp, Am.HomeLine, PictureShape).padding(0.5.dp).clip(RoundedCornerShape(11.5.dp))

@Composable
private fun LookChoice(settings: AppSettings, id: String, label: String, modifier: Modifier, size: DpSize, inRow: Boolean, letters: TextUnit, picture: DrawScope.() -> Unit) {
    val chosen = settings.theme == id
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val keys = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val ring by animateColorAsState(
        if (focused && keys) Am.HomeInk else if (chosen) Am.HomeAccent else if (hovered) Am.HomeFaint else Am.HomeFaint.copy(alpha = 0f), Motion.fast(), label = "look ring",
    )
    val on by animateFloatAsState(if (chosen) 1f else 0f, Motion.fast(), label = "look mark")
    val choose = modifier.selectable(chosen, source, null, role = Role.RadioButton) { if (!chosen) app.absentmotion.ui.theme.ThemeFade.change { settings.theme = id } }.handCursor()
    val sketch: @Composable () -> Unit = {
        Canvas(
            Modifier.size(size).drawBehind {
                val line = 2.5.dp.toPx()
                val out = 4.dp.toPx() + line / 2f
                drawRoundRect(ring, Offset(-out, -out), Size(this.size.width + 2 * out, this.size.height + 2 * out), CornerRadius(12.dp.toPx() + out), Stroke(line))
            }.shadow(3.dp, PictureShape).pictureFrame(),
        ) { if (layoutDirection == LayoutDirection.Rtl) scale(-1f, 1f) { picture() } else picture() }
    }
    val mark: @Composable (Modifier) -> Unit = { place ->
        Box(place.size(20.dp).border(1.5.dp, if (chosen) Am.HomeAccent else Am.HomeFaint, CircleShape).background(Am.HomeAccent.copy(alpha = on), CircleShape), Alignment.Center) {
            Icon(PanelIcons.Check, null, Modifier.size(13.dp).alpha(on), tint = Am.OnNavy)
        }
    }
    val name: @Composable (Modifier) -> Unit = { place ->
        Text(
            label, place, color = if (chosen) Am.HomeInk else Am.HomeMid, fontWeight = FontWeight.Medium, textAlign = if (inRow) TextAlign.Start else TextAlign.Center, maxLines = 2,
            autoSize = TextAutoSize.StepBased(6.sp, letters, 0.25.sp),
        )
    }
    if (inRow) Row(choose.height(size.height), verticalAlignment = Alignment.CenterVertically) {
        sketch()
        name(Modifier.weight(1f).padding(horizontal = 14.dp))
        mark(Modifier)
    } else Column(choose, horizontalAlignment = Alignment.CenterHorizontally) {
        sketch()
        mark(Modifier.padding(top = 14.dp))
        name(Modifier.padding(top = 6.dp))
    }
}

@Composable
internal fun SystemLook(settings: AppSettings, modifier: Modifier) {
    val chosen = settings.theme == app.absentmotion.ui.theme.Themes.SYSTEM
    val shape = RoundedCornerShape(16.dp)
    val ring by animateColorAsState(if (chosen) Am.HomeAccent else Am.HomeLine, Motion.fast(), label = "look ring")
    Row(
        modifier.clip(shape).border(2.dp, ring, shape)
            .selectable(chosen, role = Role.RadioButton) { if (!chosen) app.absentmotion.ui.theme.ThemeFade.change { settings.theme = app.absentmotion.ui.theme.Themes.SYSTEM } }
            .heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.theme_system), Modifier.weight(1f), color = Am.HomeInk, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Box(Modifier.size(20.dp)) { if (chosen) Icon(PanelIcons.Check, null, Modifier.size(20.dp), tint = Am.HomeAccent) }
    }
}

@Composable
internal fun LookCard(settings: AppSettings, id: String, p: app.absentmotion.ui.theme.Palette, label: String, modifier: Modifier, onDelete: (() -> Unit)? = null) {
    val chosen = settings.theme == id
    val shape = RoundedCornerShape(16.dp)
    val ring by animateColorAsState(if (chosen) Am.HomeAccent else Am.HomeLine, Motion.fast(), label = "look ring")
    Column(
        modifier.clip(shape).border(2.dp, ring, shape)
            .selectable(chosen, role = Role.RadioButton) { if (!chosen) app.absentmotion.ui.theme.ThemeFade.change { settings.theme = id } }.padding(10.dp),
    ) {
        val form = lookForm()
        Canvas(Modifier.fillMaxWidth(if (form == LookForm.Phone) form.ratio else 1f).align(Alignment.CenterHorizontally).aspectRatio(form.ratio).pictureFrame()) { drawLook(form, p) }
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), color = Am.HomeInk, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Box(Modifier.size(20.dp)) { if (chosen) Icon(PanelIcons.Check, null, Modifier.size(20.dp), tint = Am.HomeAccent) }
            if (onDelete != null) Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onDelete), Alignment.Center) {
                Icon(app.absentmotion.ui.home.HomeIcons.Delete, stringResource(R.string.settings_delete_model_title, label), Modifier.size(20.dp), tint = Am.HomeMid)
            }
        }
    }
}

@Composable
private fun LanguageStep(onContinue: (AppLanguage) -> Unit) {
    val context = LocalContext.current
    val top = remember { currentLanguage(context) }
    var chosen by rememberSaveable { mutableStateOf(top) }
    Column(Modifier.fillMaxSize()) {
        Heading(stringResource(R.string.onboarding_language_title))
        LanguageList(top, chosen, Modifier.weight(1f)) { chosen = it }
        Footer {
            Text(
                stringResource(R.string.onboarding_language_later), Modifier.fillMaxWidth().padding(bottom = 10.dp),
                color = Am.HomeMid, fontSize = 13.sp, textAlign = TextAlign.Center,
            )
            FilledButton(stringResource(R.string.action_continue), enabled = true) { onContinue(chosen) }
        }
    }
}

@Composable
private fun CheckStep(settings: AppSettings, engine: () -> EngineThread, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var result by remember { mutableStateOf<PhoneCheckResult?>(null) }
    var failed by remember { mutableStateOf(false) }
    val finished = result != null || failed
    val running = job != null && !finished
    fun run() {
        job = scope.launch {
            try {
                result = runPhoneCheck(context.applicationContext, engine()) { progress = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
            }
        }
    }
    fun skip() { job?.cancel(); onDone() }
    val main: @Composable () -> Unit = {
        Heading(stringResource(R.string.onboarding_check_title))
        Text(
            stringResource(R.string.onboarding_check_body), Modifier.padding(horizontal = 20.dp),
            color = Am.HomeInk, fontSize = 15.sp, lineHeight = 21.sp,
        )
        Spacer(Modifier.height(20.dp))
        Results(result, running) { progress }
        if (failed) Text(
            stringResource(R.string.onboarding_check_failed), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp),
            color = Am.HomeInk, fontSize = 14.sp, lineHeight = 20.sp,
        )
        Spacer(Modifier.height(16.dp))
    }
    val actions: @Composable () -> Unit = {
        Footer {
            UpdateChoice(settings)
            Spacer(Modifier.height(10.dp))
            val runLabel = stringResource(if (running) R.string.onboarding_check_running else R.string.onboarding_check_run)
            val skipLabel = stringResource(R.string.action_skip)
            if (finished) FilledButton(stringResource(R.string.action_continue), enabled = true, onClick = onDone)
            else FilledButton(runLabel, enabled = !running, onClick = ::run)
            Spacer(Modifier.height(6.dp))
            PlainButton(skipLabel, visible = !finished, onClick = ::skip)
        }
    }
    if (LocalAdaptiveSpace.current?.wide == true) {
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxSize().verticalScroll(rememberScrollState())) { main() }
            Column(Modifier.weight(1f).fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) { actions() }
        }
    } else Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) { main() }
        actions()
    }
}

@Composable
private fun UpdateChoice(settings: AppSettings) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Card).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.update_check_on_open), color = Am.HomeInk, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
            Text(stringResource(R.string.update_check_note), Modifier.padding(top = 2.dp), color = Am.HomeMid, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.width(8.dp))
        RefSwitch(settings.checkUpdates, enabled = true) { settings.chooseUpdates(it) }
    }
}

@Composable
private fun Results(result: PhoneCheckResult?, running: Boolean, progress: () -> Float) {
    Card {
        LinearProgressIndicator(
            progress, Modifier.fillMaxWidth().padding(bottom = 8.dp).alpha(if (running) 1f else 0f), color = Am.Navy, trackColor = Am.HomeLine,
        )
        Label(stringResource(R.string.onboarding_check_formats))
        for (format in result?.formats ?: Codec.entries.filter { it != Codec.ProRes }.map { FormatSupport(it.label, 0, false) }) {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(format.name, Modifier.weight(1f), color = Am.HomeInk, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    when {
                        result == null -> UNKNOWN
                        format.maxShortSide <= 0 -> stringResource(R.string.onboarding_check_unsupported)
                        format.hardware -> stringResource(R.string.onboarding_check_up_to_hardware, sizeLabel(format.maxShortSide))
                        else -> stringResource(R.string.onboarding_check_up_to_software, sizeLabel(format.maxShortSide))
                    },
                    color = if (format.maxShortSide > 0) Am.HomeInk else Am.HomeMid, fontSize = 14.sp, textAlign = TextAlign.End,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Label(stringResource(R.string.onboarding_check_speed))
        val (word, note) = when (result?.speed) {
            null -> null to null
            PhoneSpeed.Fast -> R.string.onboarding_speed_fast to R.string.onboarding_speed_fast_note
            PhoneSpeed.Good -> R.string.onboarding_speed_good to
                if (result.formats.any { it.maxShortSide >= 2160 }) R.string.onboarding_speed_good_note else R.string.onboarding_speed_good_note_hd
            PhoneSpeed.Basic -> R.string.onboarding_speed_basic to R.string.onboarding_speed_basic_note
        }
        Text(word?.let { stringResource(it) } ?: UNKNOWN, color = if (word != null) Am.Navy else Am.HomeMid, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        if (note != null) Text(stringResource(note), Modifier.padding(top = 2.dp), color = Am.HomeInk, fontSize = 14.sp, lineHeight = 20.sp)
    }
}

private const val UNKNOWN = "\u2013"

@Composable
fun LanguageDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val current = remember { currentLanguage(context) }
    Dialog(onClose, sheetDialogProperties()) {
        PhoneScreen {
            DialogStatusBarIcons(darkIcons = Am.Card.luminance() > 0.5f)
            Column(Modifier.fillMaxSize().background(Am.SheetBg).navigationBarsPadding()) {
                TitleBar(stringResource(R.string.settings_language), HomeIcons.Close, stringResource(R.string.action_close), onClose)
                LanguageList(current, current, Modifier.weight(1f)) { language ->
                    onClose()
                    if (language != current) applyLanguage(context, language)
                }
            }
        }
    }
}

@Composable
private fun LanguageList(top: AppLanguage, chosen: AppLanguage, modifier: Modifier, onPick: (AppLanguage) -> Unit) {
    val ui = LocalConfiguration.current.locales[0] ?: Locale.ENGLISH
    val order = remember(top) { AppLanguage.suggestedOrder(top) }
    val columns = app.absentmotion.ui.adaptive.LocalAdaptiveSpace.current?.columns ?: 1
    if (columns > 1) {
        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
            androidx.compose.foundation.lazy.grid.GridCells.Fixed(columns), modifier.fillMaxWidth().selectableGroup(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = top.tag, span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { LanguageRow(top, top == chosen, ui) { onPick(top) } }
            item(key = "others", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                Text(
                    stringResource(R.string.onboarding_language_others), Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp),
                    color = Am.HomeMid, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                )
            }
            items(order.drop(1).size, key = { order.drop(1)[it].tag }) { i -> order.drop(1)[i].let { language -> LanguageRow(language, language == chosen, ui) { onPick(language) } } }
        }
        return
    }
    LazyColumn(
        modifier.fillMaxWidth().selectableGroup(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = top.tag) { LanguageRow(top, top == chosen, ui) { onPick(top) } }
        item(key = "others") {
            Text(
                stringResource(R.string.onboarding_language_others), Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp),
                color = Am.HomeMid, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            )
        }
        items(order.drop(1), key = { it.tag }) { language -> LanguageRow(language, language == chosen, ui) { onPick(language) } }
    }
}

@Composable
private fun LanguageRow(language: AppLanguage, chosen: Boolean, ui: Locale, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val local = remember(language, ui) { Locale.forLanguageTag(when (language.tag) { "zh-TW" -> "zh-Hant"; "zh-CN" -> "zh-Hans"; else -> language.tag }).getDisplayName(ui).replaceFirstChar { it.titlecase(ui) } }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 62.dp).clip(shape).background(Am.Card)
            .border(2.dp, if (chosen) Am.Navy else Color.Transparent, shape)
            .selectable(chosen, role = Role.RadioButton, onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(language.nativeName, color = Am.HomeInk, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            if (!local.equals(language.nativeName, ignoreCase = true)) Text(local, color = Am.HomeMid, fontSize = 13.sp, maxLines = 1)
        }
        Box(Modifier.size(24.dp)) { if (chosen) Icon(PanelIcons.Check, null, Modifier.size(24.dp), tint = Am.Navy) }
    }
}

@Composable
private fun Heading(text: String, side: Dp = 20.dp) = Text(
    text, Modifier.fillMaxWidth().padding(start = side, end = side, top = 28.dp, bottom = 10.dp),
    color = Am.Navy, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold,
)

@Composable
private fun Label(text: String) = Text(text, Modifier.padding(bottom = 4.dp), color = Am.HomeMid, fontSize = 13.sp, fontWeight = FontWeight.Medium)

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Card).padding(16.dp)) { content() }
}

@Composable
private fun Footer(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) { content() }
}

@Composable
private fun FilledButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(52.dp).alpha(if (enabled) 1f else 0.55f).clip(RoundedCornerShape(14.dp)).background(Am.Navy)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Am.OnNavy, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1) }
}

@Composable
private fun PlainButton(label: String, visible: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(46.dp).alpha(if (visible) (if (enabled) 1f else 0.45f) else 0f).clip(RoundedCornerShape(14.dp))
            .clickable(enabled = visible && enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Am.Navy, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1) }
}
