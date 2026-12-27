package app.absentmotion.pc

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.absentmotion.desk.DeskAppState
import app.absentmotion.desk.Strings
import app.absentmotion.model.Scene
import app.absentmotion.ui.editor.LocalTablet
import app.absentmotion.ui.editor.LocalWide
import app.absentmotion.ui.home.HomeScreen
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Palette
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class HomeCardsTest {
    @get:Rule val temp = TemporaryFolder()
    private val shots = File("build/home-cards").absoluteFile.also { it.mkdirs() }
    private val saved = listOf("am.data", "am.onboarding", "am.whatsNew").associateWith { System.getProperty(it) }
    private val locale = Locale.getDefault()

    @Before fun fresh() {
        System.setProperty("am.data", temp.newFolder("data").path)
        System.setProperty("am.onboarding", "done")
        System.setProperty("am.whatsNew", "off")
    }

    @After fun restore() {
        for ((key, value) in saved) if (value == null) System.clearProperty(key) else System.setProperty(key, value)
        Am.palette = Palette.AbsentMotion
        Locale.setDefault(locale)
        speak("")
    }

    private fun speak(folder: String) {
        val load = Strings::class.java.getDeclaredMethod("load", File::class.java).apply { isAccessible = true }
        load.invoke(Strings, Strings.resDir().resolve("values/strings.xml"))
        if (folder.isNotEmpty()) load.invoke(Strings, Strings.resDir().resolve("$folder/strings.xml"))
    }

    private fun DeskAppState.add(title: String, fill: Color? = null, wide: Boolean = false): String {
        val (w, h) = if (wide) 1920 to 1080 else 1080 to 1350
        val id = store.create(Scene.create(title, w, h, 30, 0xFF000000.toInt()))
        val picture = BufferedImage(if (wide) 512 else 410, if (wide) 288 else 512, BufferedImage.TYPE_INT_RGB)
        val hue = (title.hashCode() and 0xFF) / 255f
        picture.createGraphics().apply {
            paint = fill ?: GradientPaint(0f, 0f, Color.getHSBColor(hue, .65f, .95f), picture.width.toFloat(), picture.height.toFloat(), Color.getHSBColor(hue + .15f, .8f, .55f))
            fillRect(0, 0, picture.width, picture.height)
            if (fill == null) {
                color = Color(255, 255, 255, 170)
                fillOval(picture.width / 3, picture.height / 3, picture.width / 3, picture.width / 3)
            }
            dispose()
        }
        ImageIO.write(picture, "png", store.thumbnailFile(id))
        return id
    }

    private fun filled() = DeskAppState().also { app ->
        app.add("A very long project name that never fits on one card")
        app.add("White", Color.WHITE)
        app.add("Black", Color.BLACK)
        app.add("Beach", wide = true)
        app.settings.togglePin(app.add("Pinned"))
        app.store.folders.create("Clips", assets = false, listOf("One", "Two", "Three").map { app.add(it) })
    }

    private fun ComposeUiTest.settle() { mainClock.advanceTimeBy(700); waitForIdle() }

    private fun ComposeUiTest.seen(text: String) {
        waitUntil("\"$text\" is on the screen", 10_000) { onAllNodesWithText(text).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
        settle()
    }

    private fun ComposeUiTest.place(text: String) = onAllNodesWithText(text).onFirst().fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.named(name: String) = onAllNodesWithContentDescription(name).onFirst()

    private fun ComposeUiTest.shot(name: String) {
        settle()
        ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", shots.resolve("$name.png"))
    }

    private fun home(app: DeskAppState, w: Int = 390, h: Int = 844, tablet: Boolean = false, font: Float = 1f, rtl: Boolean = false, body: ComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(size = Size(w * 2f, h * 2f), density = Density(2f)) {
            setContent {
                CompositionLocalProvider(
                    LocalWide provides tablet, LocalTablet provides tablet, LocalDensity provides Density(2f, font),
                    LocalConfiguration provides Configuration().apply { screenWidthDp = w; screenHeightDp = h; fontScale = font },
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                ) { HomeScreen(app.store, app.settings, onOpen = {}) }
            }
            settle()
            body()
        }

    @Test fun theListTurnsIntoSquaresAndBackAndKeepsItsMenuAndSelecting() {
        val app = filled()
        home(app) {
            seen("Pinned")
            assertEquals(false, app.settings.homeCards)
            shot("phone-light-list")
            named("Show as squares").performClick()
            seen("Pinned")
            assertEquals(true, app.settings.homeCards)
            assertEquals(place("Pinned").top, place("Clips").top)
            shot("phone-light")
            named("More").performClick()
            seen("Unpin")
            seen("Move to folder")
            shot("phone-light-menu")
            onAllNodesWithText("Move to folder").onFirst().performClick()
            seen("New folder")
            onNodeWithText("Cancel").performClick()
            settle()
            onNodeWithText("White").performTouchInput { longClick() }
            seen("1 selected")
            onNodeWithText("Black").performClick()
            seen("2 selected")
            shot("phone-light-select")
            named("Close").performClick()
            settle()
            onNodeWithText("Clips").performClick()
            seen("Three")
            shot("phone-light-folder")
            named("Back").performClick()
            seen("Clips")
            named("Show as list").performClick()
            seen("Pinned")
            assertEquals(false, app.settings.homeCards)
        }
    }

    @Test fun picturesOfSquares() {
        val app = filled()
        app.settings.homeCards = true
        app.settings.theme = "Dark"
        home(app) { seen("Pinned"); shot("phone-dark") }
        app.settings.theme = "AbsentMotion"
        home(app, font = 2f) { seen("Pinned"); shot("phone-large-text") }
        home(app, 320, 700) { seen("Pinned"); shot("phone-narrow") }
        home(app, 844, 390) { seen("Pinned"); shot("phone-sideways") }
        home(app, 1200, 800, tablet = true) { seen("Pinned"); shot("tablet") }
        Locale.setDefault(Locale.forLanguageTag("ar"))
        speak("values-ar")
        home(app, rtl = true) { seen("Pinned"); shot("phone-arabic") }
    }
}
