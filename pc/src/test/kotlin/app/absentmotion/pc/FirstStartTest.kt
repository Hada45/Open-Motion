package app.absentmotion.pc

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.absentmotion.R
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.desk.Strings
import app.absentmotion.library.AppSettings
import app.absentmotion.platform.Context
import app.absentmotion.ui.adaptive.WideFrom
import app.absentmotion.ui.onboarding.DeskOnboarding
import app.absentmotion.ui.onboarding.FirstRun
import app.absentmotion.ui.onboarding.LookForm
import app.absentmotion.ui.onboarding.LookStep
import app.absentmotion.ui.onboarding.ONBOARDING_DONE
import app.absentmotion.ui.onboarding.Onboarding
import app.absentmotion.ui.onboarding.OnboardingStep
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.tutorial.Tutorial
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class FirstStartTest {
    private val shots = File("build/ui-shots/first-start").also { it.mkdirs() }
    private val saved = listOf("am.data", "am.onboarding").associateWith { System.getProperty(it) }
    private val names = listOf(R.string.theme_system to "system", R.string.theme_light to "AbsentMotion", R.string.theme_dark to "Dark")
    private val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    @Before fun fresh() {
        System.setProperty("am.data", File("build/first-start-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        AppSettings(Context()).apply { theme = "system"; lookChosen = false; onboarding = 0 }
    }

    @After fun restore() {
        saved.forEach { (key, value) -> if (value == null) System.clearProperty(key) else System.setProperty(key, value) }
        speak("")
        Tutorial.offerDismissed = false
        AppSettings(Context()).theme = "AbsentMotion"
    }

    private fun speak(folder: String) {
        val load = Strings::class.java.getDeclaredMethod("load", File::class.java).apply { isAccessible = true }
        load.invoke(Strings, Strings.resDir().resolve("values/strings.xml"))
        if (folder.isNotEmpty()) load.invoke(Strings, Strings.resDir().resolve("$folder/strings.xml"))
    }

    private fun ComposeUiTest.picture(): BufferedImage = onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()

    private fun ComposeUiTest.shot(name: String) = ImageIO.write(picture(), "png", shots.resolve("$name.png"))

    @Composable
    private fun Phone(settings: AppSettings, form: LookForm, font: Float = 1f, rtl: Boolean = false) = CompositionLocalProvider(
        LocalDensity provides Density(LocalDensity.current.density, font),
        LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Am.HomeBg), Alignment.TopCenter) {
            Box(Modifier.widthIn(max = if (maxWidth > maxHeight && maxWidth >= WideFrom) 1100.dp else 560.dp).fillMaxSize()) { LookStep(settings, form) {} }
        }
    }

    @Test fun threeEqualLooksStoreTheChoiceAsBefore() = runSkikoComposeUiTest(size = Size(743f, 756f)) {
        val settings = AppSettings(Context())
        var done = false
        setContent { DeskOnboarding(settings, FirstRun(OnboardingStep.Look)) { done = true } }
        onAllNodes(radio).assertCountEquals(3)
        val cards = names.map { (name, _) -> onNodeWithText(Strings.get(name)).getBoundsInRoot() }
        assertTrue("$cards", cards.all { abs((it.right - it.left - cards[0].right + cards[0].left).value) <= 1f && it.top == cards[0].top })
        assertTrue(cards[0].right < cards[1].left && cards[1].right < cards[2].left)
        for ((name, id) in names + names.first()) {
            onNodeWithText(Strings.get(name)).performClick()
            waitForIdle()
            onNodeWithText(Strings.get(name)).assertIsSelected()
            onAllNodes(radio and isSelected()).assertCountEquals(1)
            assertEquals(id, AppSettings(Context()).theme)
            assertEquals(cards, names.map { onNodeWithText(Strings.get(it.first)).getBoundsInRoot() })
        }
        assertFalse(AppSettings(Context()).lookChosen)
        onNodeWithText(Strings.get(R.string.action_continue)).performClick()
        waitForIdle()
        assertTrue(AppSettings(Context()).lookChosen)
        onNodeWithText(Strings.get(R.string.desk_welcome_updates_title)).assertExists()
        assertFalse(done)
    }

    private fun seen(picture: BufferedImage, paper: BufferedImage, where: List<Int>): Double =
        where.sumOf { at -> val x = at % picture.width; val y = at / picture.width; difference(picture.getRGB(x, y), paper.getRGB(x, y)) } / where.size

    private fun difference(a: Int, b: Int): Double = listOf(16, 8, 0).sumOf { abs((a shr it and 255) - (b shr it and 255)).toDouble() }

    private fun ComposeUiTest.fades(name: String, change: () -> Unit) {
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(1000)
        val before = picture()
        change()
        mainClock.advanceTimeByFrame()
        val steps = ArrayList<BufferedImage>()
        for (i in 0..12) { mainClock.advanceTimeBy(32); steps += picture() }
        mainClock.advanceTimeBy(1000)
        val after = picture()
        val paper = BufferedImage(before.width, before.height, BufferedImage.TYPE_INT_ARGB).also { p -> for (y in 0 until p.height) for (x in 0 until p.width) p.setRGB(x, y, before.getRGB(1, 1)) }
        val all = (0 until before.width * before.height).toList()
        fun strong(a: BufferedImage, b: BufferedImage) = all.filter { val x = it % a.width; val y = it / a.width; difference(a.getRGB(x, y), paper.getRGB(x, y)) > 90 && difference(b.getRGB(x, y), paper.getRGB(x, y)) < 6 }
        val old = strong(before, after)
        val new = strong(after, before)
        assertTrue("$name: ${old.size} ${new.size}", old.size > 500 && new.size > 500)
        val leaving = steps.map { seen(it, paper, old) / seen(before, paper, old) }
        val coming = steps.map { seen(it, paper, new) / seen(after, paper, new) }
        for ((i, s) in steps.withIndex()) if (i < 8) ImageIO.write(s, "png", shots.resolve("fade-$name-${(i + 1) * 32}.png"))
        val text = "$name leaving ${leaving.map { "%.2f".format(it) }} coming ${coming.map { "%.2f".format(it) }}"
        assertTrue(text, leaving.first() > 0.6 && leaving.zipWithNext().all { (a, b) -> b <= a + 0.02 } && leaving.last() < 0.02)
        assertTrue(text, coming.first() < 0.75 && coming.zipWithNext().all { (a, b) -> b >= a - 0.02 } && coming.last() > 0.98)
        assertTrue(text, leaving.count { it in 0.05..0.95 } >= 2 && coming.count { it in 0.05..0.95 } >= 2)
        assertTrue(text, leaving.zip(coming).all { (a, b) -> a + b > 0.8 })
        println(text)
        mainClock.autoAdvance = true
    }

    @Test fun thePagesFadeOnComputers() = runSkikoComposeUiTest(size = Size(743f, 756f)) {
        val settings = AppSettings(Context())
        setContent { DeskOnboarding(settings, FirstRun(OnboardingStep.Language)) {} }
        fades("language-look") { onNodeWithText(Strings.get(R.string.action_continue)).performClick() }
        fades("look-updates") { onNodeWithText(Strings.get(R.string.action_continue)).performClick() }
        fades("updates-look") { onNodeWithText(Strings.get(R.string.topbar_back)).performClick() }
    }

    @Test fun thePagesFadeOnPhones() = runSkikoComposeUiTest(size = Size(360f, 716f)) {
        val settings = AppSettings(Context())
        setContent { Onboarding(settings, FirstRun(OnboardingStep.Language), { error("Not started") }) {} }
        fades("phone-language-look") { onNodeWithText(Strings.get(R.string.action_continue)).performClick() }
        fades("phone-look-check") { onNodeWithText(Strings.get(R.string.action_continue)).performClick() }
    }

    @Test fun theLastPageFadesIntoTheHome() {
        System.setProperty("am.onboarding", "check")
        val app = DeskAppState()
        app.settings.lookChosen = true
        Tutorial.offerDismissed = true
        runSkikoComposeUiTest(size = Size(1024f, 700f)) {
            setContent { DeskApp(app) }
            onNodeWithText(Strings.get(R.string.desk_welcome_updates_title)).assertExists()
            fades("updates-home") { onNodeWithText(Strings.get(R.string.desk_welcome_start)).performClick() }
            assertEquals(ONBOARDING_DONE, app.settings.onboarding)
            onNodeWithText(Strings.get(R.string.desk_welcome_updates_title)).assertDoesNotExist()
            onNodeWithText(Strings.get(R.string.home_tab_projects)).assertExists()
        }
    }

    @Test fun theNamesFitInEveryLanguageAndSize() {
        val folders = listOf("") + Strings.resDir().list().orEmpty().filter { it.startsWith("values-") && Strings.resDir().resolve("$it/strings.xml").isFile }
        assertTrue("$folders", folders.size > 20)
        val settings = AppSettings(Context())
        for ((w, h, form) in listOf(Triple(320, 520, LookForm.Phone), Triple(360, 716, LookForm.Phone), Triple(640, 336, LookForm.Phone), Triple(600, 912, LookForm.Tablet))) for (font in listOf(1f, 1.3f, 2f)) {
            speak("")
            var folder by mutableStateOf("")
            runSkikoComposeUiTest(size = Size(w.toFloat(), h.toFloat())) {
                setContent { key(folder) { Phone(settings, form, font, folder in setOf("values-ar", "values-fa", "values-ur")) } }
                for (next in folders) {
                    runOnIdle { speak(next); folder = next }
                    val what = "$next $w x $h, letters $font"
                    val button = onNode(hasText(Strings.get(R.string.action_continue)) and hasClickAction()).fetchSemanticsNode().boundsInRoot
                    onAllNodes(radio).assertCountEquals(3)
                    for ((name, _) in names) {
                        val card = onNodeWithText(Strings.get(name))
                        if (onAllNodes(hasScrollAction()).fetchSemanticsNodes().isNotEmpty()) card.performScrollTo()
                        val at = card.fetchSemanticsNode().boundsInRoot
                        assertTrue("$what $at $button", at.left >= 0f && at.right <= w && at.height > 70f && (at.bottom <= button.top || at.left >= button.right || at.right <= button.left) && button.bottom <= h)
                    }
                    for ((name, _) in names) {
                        val layout = ArrayList<TextLayoutResult>()
                        onNodeWithText(Strings.get(name), useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layout)
                        val text = layout.first()
                        val words = Strings.get(name)
                        assertFalse("$what: $words", text.hasVisualOverflow)
                        if (words.first() < '\u0E00') for (line in 0 until text.lineCount - 1) assertTrue("$what: $words is cut inside a word", text.getLineEnd(line).let { words[it - 1].isWhitespace() || words[it].isWhitespace() })
                    }
                }
            }
        }
    }

    @Test fun pictures() {
        val settings = AppSettings(Context())
        for ((w, h) in listOf(743 to 756, 1280 to 800, 1920 to 1080)) for ((_, id) in names) runSkikoComposeUiTest(size = Size(w.toFloat(), h.toFloat())) {
            settings.theme = id
            setContent { DeskOnboarding(settings, FirstRun(OnboardingStep.Look)) {} }
            shot("computer-$w-$id")
        }
        for ((place, form) in listOf(Triple("phone", 360, 716) to LookForm.Phone, Triple("sideways", 780, 336) to LookForm.Phone, Triple("tablet", 1280, 752) to LookForm.Tablet, Triple("tablet-upright", 800, 1232) to LookForm.Tablet)) for ((_, id) in names) {
            val (name, w, h) = place
            runSkikoComposeUiTest(size = Size(w * 2f, h * 2f), density = Density(2f)) {
                settings.theme = id
                setContent { Phone(settings, form) }
                shot("$name-$id")
            }
        }
        settings.theme = "system"
        runSkikoComposeUiTest(size = Size(720f, 1432f), density = Density(2f)) {
            setContent { Phone(settings, LookForm.Phone, 1.6f) }
            shot("phone-large-letters")
        }
        speak("values-ar")
        runSkikoComposeUiTest(size = Size(720f, 1432f), density = Density(2f)) {
            setContent { Phone(settings, LookForm.Phone, rtl = true) }
            shot("phone-arabic")
        }
    }
}
